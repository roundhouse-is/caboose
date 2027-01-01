package app.caboose.agent

import app.caboose.docs.DocMessage
import app.caboose.docs.DocSearch
import app.caboose.docs.DocText
import app.caboose.docs.DocTool
import app.caboose.net.RhException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * web_fetch. A page that fits is returned whole. A long one is read like a file without pages (see [DocTool]): the start comes with the
 * headings of the rest, and the model asks for a passage or for parts. The last pages stay in memory for that, and only there.
 */
object WebPages {
    const val NAME = "web_fetch"
    /** Smaller than the parts of a file, so that a small window gets whole ones. The same for every model, since a chat can change its model. */
    private const val PART = 1_000
    /** A passage, not a page: more would push out what people said. */
    private const val FOUND = 6_000
    private const val KEEP_MS = 30 * 60_000L
    private const val KEEP_CHARS = 4_000_000

    private class Seen(val page: Web.Page, val at: Long)
    private val seen = LinkedHashMap<String, Seen>()
    private fun known(url: String): Web.Page? = synchronized(seen) { seen[url]?.takeIf { System.currentTimeMillis() - it.at < KEEP_MS }?.page }
    private fun keep(url: String, p: Web.Page) = synchronized(seen) {
        val now = System.currentTimeMillis()
        // The address after a redirect is the one that the model is shown.
        listOf(url, p.url).distinct().forEach { seen.remove(it); seen[it] = Seen(p, now) }
        seen.values.removeAll { now - it.at >= KEEP_MS }
        while (seen.size > 2 && seen.values.map { it.page }.distinct().sumOf { it.text.length } > KEEP_CHARS) seen.remove(seen.keys.first())
    }

    /** A page drawn by its scripts, or one that lets only browsers in. */
    internal const val BROWSER = "If you have browser_open, it can read this page."
    internal val shut = setOf(401, 403, 429, 503)

    internal const val RESULTS = "Error: this is the results page of a search site. Use web_search. If that does not answer, say so: a results page is no source."

    /** Without the place on the page, which on a map is all there is. */
    private fun address(url: String) = if (app.caboose.place.MapPlaces.isMap(url)) url else url.substringBefore('#')

    /** Characters of one result. */
    fun room(env: ToolEnv) = if (env.chars > 0) env.chars else DocTool.cap(Budget.forCtx(env.window))
    /** Reading on is many steps of one size. A first look at a page is not. */
    fun rounds(tool: String, args: String, b: Budget) = if (tool == NAME && further.containsMatchIn(args) && absent.keys.none { "\"$it\"" in args }) stepRounds(b.ctx, DocTool.cap(b), DocTool.cap(b)) else 0
    private val further = Regex("\"(search|parts)\"\\s*:")

    suspend fun read(a: JsonObject, room: Int, env: ToolEnv? = null): String {
        if (env?.tempSwitches != null && (!env.tempSwitches.pageReading || env.tempSwitches.localOnly)) {
            return "Error: Page reading is off for this temporary chat."
        }
        fun s(k: String) = (a[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        val url = address(Ssrf.whole(s("url"))); val search = s("search"); val parts = s("parts")
        if (PageKinds.isResults(url)) return RESULTS
        if (isAbsent(url)) return "Error: $AGAIN"
        val priv = env != null && (env.temporary || env.prefs.value.privateBrowser)
        val allowReaders = env?.tempSwitches?.readerFallbacks ?: true
        val ephemeral = env?.temporary == true
        val proxyUrl = if (ephemeral) env?.prefs?.value?.tempProxyUrl.orEmpty() else ""
        // Without a place to look for, the page is wanted as it is now.
        val p = (if (search.isEmpty() && parts.isEmpty()) null else known(url)) ?: try {
            page(url, allowReaderFallbacks = allowReaders, ephemeral = ephemeral, proxyUrl = proxyUrl)
        } catch (e: PageAnswered) {
            if (env != null && url.isNotBlank()) env.step { it.copy(readPage = app.caboose.browser.ReadPageCard.failed(url, e.status, e.message.orEmpty(), privateTask = priv)) }
            if (e.page != null) return missing(e, url, search, room, allowReaderFallbacks = allowReaders, ephemeral = ephemeral, proxyUrl = proxyUrl)
            throw if (e.status in shut) RhException("${e.message} $BROWSER") else e
        } catch (e: PageUnread) {
            if (env != null && url.isNotBlank()) env.step { it.copy(readPage = app.caboose.browser.ReadPageCard.failed(url, detail = e.reason, privateTask = priv)) }
            return couldNot(url, e.reason)
        }
        if (env != null) {
            val sourceLine = PageReading.sourceLine(p.readBy)
            val card = if (search.isEmpty() && parts.isEmpty()) app.caboose.browser.ReadPageCard.done(p, readBy = sourceLine, privateTask = priv) else null
            env.step { it.copy(readNote = sourceLine.ifBlank { it.readNote }, readPage = card ?: it.readPage) }
        }
        val host = PageReading.host
        val h = host
        val caps = h?.caps ?: Caps.of(app.caboose.data.Settings())
        val avail = PageReading.visionAvail(caps)
        val selected = if (search.isNotEmpty() || parts.isNotEmpty() || p.cut) selectedParts(p, search, parts) else null
        val picks = PageReading.chosen(p.pictures, p.text, selected)
        val looks = ConcurrentHashMap<String, PictureLook>()
        val described = ConcurrentHashMap.newKeySet<String>()
        if (picks.isNotEmpty() && avail != VisionAvail.No && h != null) {
            val model = h.looker()
            val sem = Semaphore(PagePictures.AT_ONCE)
            withTimeoutOrNull(PagePictures.BOUND_MS) {
                coroutineScope {
                    picks.take(PagePictures.LIMIT).map { pic ->
                        async {
                            sem.withPermit {
                                val look = PageReading.lookOne(h, p, pic, model) ?: return@withPermit
                                looks[pic.address] = look
                                if (!look.skip) described += pic.address
                            }
                        }
                    }.awaitAll()
                }
            }
        }
        val effective = if (avail == VisionAvail.No || (avail == VisionAvail.Unknown && picks.isNotEmpty() && described.isEmpty())) VisionAvail.No else avail
        val skill = search.isEmpty() && parts.isEmpty() && app.caboose.skills.SetUpLink.skillName(p.text) != null
        return show(p, search, parts, room, looks, described, effective, picks.size) + if (skill) "\n\n" + app.caboose.skills.SetUpLink.PAGE_LINE else ""
    }

    private fun selectedParts(p: Web.Page, search: String, parts: String): Set<Int> {
        val d = DocText.ofLines(p.text, p.cut, PART)
        if (search.isNotEmpty()) {
            val hits = DocSearch.find(d, search, 12).map { it.page }.distinct()
            if (hits.isEmpty()) return emptySet()
            return (listOf(hits[0], hits[0] + 1) + hits.drop(1)).filter { it in d.pages.indices }.toSet()
        }
        if (parts.isNotEmpty()) return DocTool.pages(parts, d.pages.size).map { it - 1 }.toSet()
        return emptySet()
    }

    /** The page as it is now. It stays for the passages a model asks for next. Without [judge] its words are used as they are (the front page of a missing address). */
    internal suspend fun page(
        url: String,
        judge: Boolean = true,
        allowReaderFallbacks: Boolean = true,
        ephemeral: Boolean = false,
        proxyUrl: String = "",
    ): Web.Page = address(url).let { u ->
        try {
            PageReading.read(u, judge = judge, allowReaderFallbacks = allowReaderFallbacks, ephemeral = ephemeral, proxyUrl = proxyUrl).also { keep(u, it) }
        } catch (e: RhException) { throw e } catch (e: java.io.IOException) {
            // A request that was cancelled ends as an IOException too.
            currentCoroutineContext().ensureActive()
            throw RhException(unreached(e))
        }
    }

    /** Why no answer came from a site, for the person: the message of the exception itself is for a developer. */
    internal fun unreached(e: java.io.IOException): String = when (e) {
        is java.net.UnknownHostException -> "There is no site at this address, or the phone has no connection."
        is java.io.InterruptedIOException -> "The site did not answer in time."
        is javax.net.ssl.SSLException -> "The site has no safe connection."
        else -> "The site could not be reached."
    }

    /**
     * An address that does not exist, mostly one the model made up. The site says more than a number: such a page often has the opening hours
     * or the search of the site on it, and the menu of the front page has the address that was meant.
     */
    internal suspend fun missing(
        e: PageAnswered,
        url: String,
        search: String,
        room: Int,
        allowReaderFallbacks: Boolean = true,
        ephemeral: Boolean = false,
        proxyUrl: String = "",
    ): String {
        if (absent.size > 200) absent.clear()
        absent[url] = System.currentTimeMillis()
        val p = e.page!!; val root = url.toHttpUrlOrNull()?.resolve("/")?.toString()
        val front = if (root == null || root == url) null else known(root) ?: try {
            page(root, judge = false, allowReaderFallbacks = allowReaderFallbacks, ephemeral = ephemeral, proxyUrl = proxyUrl)
        } catch (c: CancellationException) { throw c } catch (_: Exception) { null }
        val said = p.text.take(room / 4).let { if (it.isBlank()) "" else "\n\nThe site shows this instead:\n$it" }
        val links = SiteLinks.best((front?.every.orEmpty() + p.every).filterNot { isAbsent(it.url) }, SiteLinks.words(search + " " + url.substringAfter("://").substringAfter('/', "")), room / 3)
        return "Error: ${e.message} $GUESS" + if (said.isEmpty() && links.isEmpty()) "" else "\n" + WebText.wrap(NAME, (said + SiteLinks.text(links, "Addresses that this site has:")).trim())
    }
    /** The page could not be read, and no reader could get it. One line for the model: search results are not this page. */
    fun couldNot(url: String, why: String = ""): String = "Error: Could not read the page at $url${if (why.isBlank()) "" else ": ${why.trimEnd('.')}"}. Search results are not this page and must not be presented as it. Say one short sentence; the card offers Open in browser."
    /** Addresses that did not exist a moment ago. A page for errors often links to itself, and a model that is shown it opens it again and again. */
    private val absent = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun isAbsent(url: String) = absent[url]?.let { System.currentTimeMillis() - it < 10 * 60_000 } == true
    private const val AGAIN = "You opened this address before, and it does not exist. Do not open it again. Open another one that you were shown, or say what you could not find. Never give a number or a fact that no page showed you."
    private const val GUESS = "This address does not exist, so do not try others like it."

    internal fun show(p: Web.Page, search: String, parts: String, room: Int, looks: Map<String, PictureLook> = emptyMap(),
                       described: Set<String> = emptySet(), vision: VisionAvail = VisionAvail.Unknown, chosen: Int = p.pictures.size): String {
        val shownText = if ("![" in p.text) PagePictures.modelText(p.text, p.pictures, looks, described) else p.text
        val page = p.copy(text = HtmlText.withContact(shownText, p.contact))
        val note = when {
            p.pictures.isEmpty() -> ""
            vision == VisionAvail.No -> "\n\n" + PageReading.noVisionLine(if (chosen > 0) chosen else p.pictures.size)
            p.pictures.size > PagePictures.LIMIT || (chosen > 0 && p.pictures.size > chosen) -> "\n\n${PageReading.MORE_PICTURES}."
            else -> ""
        } + (if (p.doubt) "\n\n" + PageReading.DOUBT else "") + (if (p.paid) "\n\n" + PageReading.PAID else "")
        val beside = beside(p, search, room / 5)
        if (page.text.isBlank() && !page.cut) return Web.render(page) + "\n\nThis page has no text of its own. $BROWSER" + note
        val words = SiteLinks.words(search)
        Web.render(page).let { if (!page.cut && it.length <= room) return it + beside + note + more(p, words, minOf(room / 5, room - it.length - beside.length - 40)) }
        val d = DocText.ofLines(page.text, page.cut, PART)
        val head = (if (page.title.isBlank()) "" else "Title: ${page.title.take(200)}\n") + "URL: ${page.url}\n\n"
        if (search.isNotEmpty()) {
            val hits = DocSearch.find(d, search, 12).map { it.page }.distinct()
            if (hits.isEmpty() && beside.isNotEmpty()) return head + beside.trim() + fitting(p, words, room / 5) + note
            if (hits.isEmpty()) return head + "Nothing found for these words. Try other words in the language of the page, or read parts of it. It has ${d.total}." + headings(d, 0, room / 2) + fitting(p, words, room / 5) + note
            // What follows the best place belongs to it more often than the next best place does.
            return head + fill(d, listOf(hits[0], hits[0] + 1) + hits.drop(1), minOf(room, FOUND) - head.length).let { it + fitting(p, words, minOf(room / 5, room - head.length - it.length)) + note }
        }
        if (parts.isNotEmpty()) {
            val want = DocTool.pages(parts, d.pages.size).ifEmpty { return "Error: this page has parts 1 to ${d.pages.size}." }
            return head + fill(d, want.map { it - 1 }, room - head.length) + note
        }
        val links = Web.links(p).takeIf { it.length <= room / 5 }.orEmpty().let { it + more(p, words, room / 5 - it.length) }
        return head + fill(d, d.pages.indices.toList(), room - head.length - links.length, room / 5) + links + beside + note
    }

    /** What of the words outside the main part speaks of [search], or, without one, that there are such words. */
    private fun beside(p: Web.Page, search: String, room: Int): String {
        if (search.isEmpty()) return if (RunningText.of(p.beside) >= BESIDE_LEAST) "\n\n" + PageReading.BESIDE else ""
        val d = DocText.ofLines(p.beside, false, PART)
        val hits = DocSearch.find(d, search, 12).map { it.page }.distinct().take(2)
        return if (hits.isEmpty()) "" else "\n\nBeside the main part of the page:\n" + hits.sorted().joinToString("\n") { d.pages[it] }.take(room)
    }
    /** Shorter than this it is a line of a footer. */
    private const val BESIDE_LEAST = 400

    private const val LINKS = "More links of this page:"
    private fun more(p: Web.Page, words: List<String>, room: Int) = SiteLinks.text(SiteLinks.best(p.more, words, room - LINKS.length - 2), LINKS)
    /** A passage was asked for. A link is of use there only when it speaks of the same, and the page may only point to the answer. */
    private fun fitting(p: Web.Page, words: List<String>, room: Int) = if (p.more.isEmpty()) "" else SiteLinks.text(SiteLinks.fitting(p.every, words, room - LINKS.length - 2), LINKS)

    private const val GO_ON = " The rest is left out. To go on, call $NAME with this url and search (words to find) or parts (like 5 or 3-9)."

    /** As many of the parts [want], the first ones first, as fit in [room], in the order of the page. [ahead] is the room for the headings of what comes after them. */
    private fun fill(d: DocText, want: List<Int>, room: Int, ahead: Int = 0): String {
        val left = room - GO_ON.length - 80 - ahead
        val got = sortedMapOf<Int, String>(); var used = 0
        for (i in want.distinct().filter { it in d.pages.indices }) {
            val t = DocMessage.page(d, i)
            if (used + t.length + 1 > left) { if (got.isEmpty()) got[i] = t.take(left.coerceAtLeast(200)) + "…"; break }
            got[i] = t; used += t.length + 1
        }
        val at = DocTool.list(got.keys.map { it + 1 }, d.unit).replaceFirstChar { it.uppercase() }
        return "$at of ${d.total}." + (if (got.size < d.total) GO_ON else "") + (if (ahead > 0) headings(d, got.lastKey() + 1, ahead) else "") + "\n\n" + got.values.joinToString("\n")
    }

    /** The headings from part [from] on, with their parts. The small ones are left out first, then every second one, and so on. */
    private fun headings(d: DocText, from: Int, max: Int): String {
        val all = d.pages.flatMapIndexed { i, p -> if (i < from) emptyList() else p.lineSequence().filter { it.startsWith('#') }.map { (i + 1) to it }.toList() }
        val big = all.filter { !it.second.startsWith("###") }.ifEmpty { all }
        val tries = sequenceOf(all, big) + generateSequence(2) { it + 1 }.take(40).map { n -> big.filterIndexed { i, _ -> i % n == 0 } }
        return tries.map { l -> l.joinToString("") { (n, t) -> "\n$n: " + DocMessage.escape(t.trimStart('#', ' ')).take(60) } }
            .firstOrNull { it.length + 30 <= max }?.takeIf { it.isNotEmpty() }?.let { "\n\nHeadings, with their part:$it" }.orEmpty()
    }
}
