package app.caboose.agent

import android.content.Context
import android.util.Base64
import app.caboose.browser.PageBrowser
import app.caboose.data.ModelJob
import app.caboose.data.SearchRest
import app.caboose.data.Settings
import app.caboose.net.Http
import app.caboose.net.Rh
import app.caboose.net.RhException
import app.caboose.net.Decide
import app.caboose.net.Scored
import app.caboose.docs.DocText
import app.caboose.net.whole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.util.Base64 as JBase64

/** The server has no model that looks at pictures, or the list has not said yet. */
enum class VisionAvail { Yes, No, Unknown }

/** What a model that looks at pictures answered for one picture. */
data class PictureLook(val kind: String, val say: String, val detail: String) {
    val skip get() = kind.equals("skip", true)
}

/** One picture that is kept in memory for the chat answer that shows it. */
data class KeptPicture(val address: String, val host: String, val kind: String, val say: String, val detail: String, val jpeg: ByteArray, val at: Long)

/** The own browser's one answer about a page: words (however short, or a sign-in or form page), no words after it ran, or it did not run. */
sealed interface BrowserOutcome {
    data class Words(val page: Web.Page) : BrowserOutcome
    data object Nothing : BrowserOutcome
    data object DidNotRun : BrowserOutcome
}

/**
 * Where the words of a web page come from, and where its pictures go. The phone reads first, its own browser reads a page drawn by
 * scripts, and only a public address that turned the phone away goes on to Kagi (when its sign-in exists) and the free readers of the
 * search chain. See docs/design/page-reading.md.
 */
object PageReading {
    const val KAGI_LINE = "Read through Kagi · about 0.4 cents"
    const val NO_VISION_TAIL = "No model on this server looks at pictures, so only their captions are given."
    const val MORE_PICTURES = "Ask to see more of the pictures"
    const val LOOK_SYSTEM = "Look at one picture from a web page. Answer in JSON: kind (chart, diagram, photo, screenshot, table, map, other, skip), say (one sentence, at most 25 words, in the language of the page, that starts by naming the kind, for a listener), detail (up to 80 words for a reader: what it shows, axis and units, the values the picture states). Give only numbers that the picture shows. skip for a picture that adds nothing to the text."
    /**
     * Asked of the decision model before the words of a read count. A page that opens with a sign-up form, a
     * cookie notice or a dialog has words too, and they are not the page's main content.
     */
    const val ARTICLE = "Are these words the main content of the page at this address under this title? Answer yes for the main content of a home page, opening hours, a price list, a product page, a forecast or an article when it has real content. Answer no when the text is mostly a sign-up or newsletter form, a cookie notice, a dialog, a menu, an error page or unrelated to this address, even when some words of the main content are there too. A short main content counts as yes."
    /** From here on the answer is that the words are the article. */
    const val ARTICLE_AT = 0.5
    private const val ARTICLE_CHARS = 4_000
    /** So much running text is an article's length. It goes to the model with a note when the check says no: the check can be wrong, and the model sees the question. */
    private const val ARTICLE_LENGTH = 1_000
    /** A page with a form and less running text than this holds only the form. */
    private const val FORM_LENGTH = 400
    /** Said with words that the check did not take for the main part. */
    const val DOUBT = "Note: a check did not take these words for the main part of this page. They may be a notice, a sign-in or another page. Use them only as far as they fit what was asked, and say so when the page itself is not here."
    const val DOUBT_SPOKEN = "This may not be the main part of the page."
    /** Said when the page tells that it is not free. */
    const val PAID = "Note: this page says that it is not free to read. The words above may be only its start. If they are, say so."
    const val PAID_SPOKEN = "This page is not free to read. What follows may be only its start."
    const val BESIDE = "This page has more words beside its main part, such as comments or a notice. To look there, call web_fetch with this url and search."
    private const val ARTICLE_WAIT_MS = 1_500L

    /** What the app gives this code. Tests put their own. */
    interface Host {
        val settings: Settings
        fun saveRests(rests: Map<String, SearchRest>, last: Map<String, Long>) {}
        fun now(): Long = System.currentTimeMillis()
        val caps: Caps get() = Caps.of(settings)
        fun looker(): String = Router.looker(settings, settings.chatModel)
        suspend fun look(model: String, system: String, user: String, jpeg: ByteArray): String
        fun refusedPhoto(model: String) {}
        suspend fun image(url: String): ByteArray?
        suspend fun prepareImage(bytes: ByteArray): ByteArray? = PageReading.encodeJpeg(bytes)
        fun kagiSignedIn(): Boolean = KagiExtract.signedIn(settings)
        suspend fun kagiRead(url: String): String? = KagiExtract.read(url, settings)
        suspend fun freeRead(kind: SearchKind, url: String): String? = PageReaders.read(kind, settings.searchLogin(kind), url)
        suspend fun freeRead(kind: SearchKind, url: String, ephemeral: Boolean, proxyUrl: String): String? = freeRead(kind, url)
        suspend fun phone(url: String): Web.Page = Web.page(url)
        suspend fun phone(url: String, ephemeral: Boolean, proxyUrl: String): Web.Page = phone(url)
        /** The address of a point on a map, from the phone. */
        suspend fun near(spot: app.caboose.place.Spot): app.caboose.place.Place? = null
        suspend fun browser(url: String): BrowserOutcome = BrowserOutcome.Nothing
        fun isPublic(url: String): Boolean = PageReading.isPublic(url)
        /** Whether [text], read from [url] under [title], is the article. A doubt is a yes: only a clear no sends the address on. */
        suspend fun article(url: String, title: String, text: String): Boolean = PageReading.article(Decide.of(settings), url, title, text)
    }

    @Volatile var host: Host? = null
    fun install(ctx: Context) { host = AndroidHost(ctx.applicationContext) }

    private class AndroidHost(private val ctx: Context) : Host {
        override val settings: Settings get() = app.caboose.data.Prefs.get(ctx).value
        override fun saveRests(rests: Map<String, SearchRest>, last: Map<String, Long>) { app.caboose.data.Prefs.get(ctx).update { it.copy(searchRests = rests, searchLast = last) } }
        override suspend fun freeRead(kind: SearchKind, url: String, ephemeral: Boolean, proxyUrl: String): String? =
            PageReaders.read(kind, settings.searchLogin(kind), url, ephemeral = ephemeral, proxyUrl = proxyUrl)
        override suspend fun phone(url: String, ephemeral: Boolean, proxyUrl: String): Web.Page =
            Web.page(url, ephemeral = ephemeral, proxyUrl = proxyUrl)
        override suspend fun near(spot: app.caboose.place.Spot) = app.caboose.place.Position.place(ctx, spot)
        override suspend fun look(model: String, system: String, user: String, jpeg: ByteArray): String {
            val msgs = JsonArray(listOf(
                buildJsonObject { put("role", "system"); put("content", system) },
                userImageMessage(user, Base64.encodeToString(jpeg, Base64.NO_WRAP)),
            ))
            return Rh(settings).converse(model, msgs, null, "page-picture", "interactive", 600, Tally(4_000)).first
        }
        override fun refusedPhoto(model: String) { Catalog.photo(settings.pick(ModelJob.Chat).server, model, true) }
        override suspend fun image(url: String): ByteArray? = runCatching {
            val u = url.toHttpUrlOrNull() ?: return@runCatching null
            Http.client.newCall(Request.Builder().url(u).header("User-Agent", "Mozilla/5.0").header("Accept", "image/*").build()).whole { r ->
                if (!r.isSuccessful) return@whole null
                val b = okio.Buffer(); val src = r.body.source()
                while (src.read(b, 8192) >= 0) if (b.size > PagePictures.MAX_BYTES) return@whole null
                b.readByteArray()
            }
        }.getOrNull()
        override suspend fun browser(url: String): BrowserOutcome = PageBrowser.read(url)
    }

    /** A Kagi person. Its MCP sign-in is not built yet (docs/design/kagi-search.md), so this hook stays closed until it is. */
    object KagiExtract {
        const val LABEL = "Kagi"
        fun signedIn(s: Settings): Boolean = false
        /** When the Kagi MCP sign-in exists, call its `kagi_extract` tool here with the sign-in's token. */
        suspend fun read(url: String, s: Settings): String? = null
    }

    private val kept = java.util.concurrent.ConcurrentHashMap<String, KeptPicture>()
    private const val KEEP_MS = 30 * 60_000L
    private fun now() = System.currentTimeMillis()

    fun picture(url: String): KeptPicture? = kept[url]?.takeIf { now() - it.at < KEEP_MS }
    fun forgetPictures() = kept.clear()
    internal fun keepPicture(p: KeptPicture) { kept[p.address] = p; if (kept.size > 60) kept.entries.removeIf { now() - it.value.at >= KEEP_MS } }

    /** A host name with a public suffix: no IP literal, no local or tailnet name and no sign-in in the link. */
    fun isPublic(raw: String): Boolean {
        val u = raw.toHttpUrlOrNull() ?: return false
        if (u.scheme != "http" && u.scheme != "https") return false
        if (u.username.isNotEmpty() || u.password.isNotEmpty()) return false
        val host = u.host.lowercase().trimEnd('.')
        if (host.isEmpty() || host.contains(':') || host.endsWith("]") || host.startsWith("[")) return false
        if (!host.contains('.')) return false
        val labels = host.split('.')
        if (labels.all { it.toIntOrNull() != null || it.startsWith("0x") }) return false
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".home") ||
            host.endsWith(".lan") || host.endsWith(".internal") || host.endsWith(".home.arpa")) return false
        val tld = labels.last()
        return tld.length >= 2 && !tld.all { it.isDigit() }
    }

    /** A query value long enough to be a token. */
    fun hasLongToken(raw: String): Boolean {
        val u = raw.toHttpUrlOrNull() ?: return false
        for (n in u.queryParameterNames) if (u.queryParameterValues(n).any { (it?.length ?: 0) >= 24 }) return true
        return false
    }

    fun withoutQuery(raw: String): String? {
        if (!hasLongToken(raw)) return null
        val u = raw.toHttpUrlOrNull() ?: return null
        return u.newBuilder().query(null).build().toString().takeIf { it != raw }
    }

    fun sourceLine(readBy: String): String = when {
        readBy.isBlank() -> ""
        readBy == KagiExtract.LABEL -> KAGI_LINE
        else -> "Read through $readBy"
    }

    private fun readerKinds(): List<SearchKind> = SearchTable.order.filter { it == SearchKind.Parallel || it == SearchKind.Firecrawl || it == SearchKind.Exa }
    internal fun readers(): List<SearchKind> = readerKinds()

    private fun restOf(f: SearchFault, now: Long): SearchRest = when (f.kind) {
        SearchFaultKind.RateLimited -> SearchRest(now + ((f.retryAfter ?: 60).coerceAtLeast(1) * 1000L), "too_many")
        SearchFaultKind.Quota -> SearchRest(now + 15 * 60_000L, "no_more")
        SearchFaultKind.TurnedAway -> SearchRest(now + 15 * 60_000L, "turned_away")
        SearchFaultKind.Offline -> SearchRest(now, "fault")
        else -> SearchRest(now + 15 * 60_000L, "fault")
    }

    private fun faultOf(e: Throwable): SearchFault = when (e) {
        is SearchFault -> e
        is java.io.InterruptedIOException -> SearchFault("it did not answer in time", kind = SearchFaultKind.Fault)
        is RhException -> SearchFault(e.message ?: "it gave an error", kind = SearchFaultKind.Fault)
        is java.io.IOException -> if (SearchProvider.offline(e)) SearchFault("it could not be reached", kind = SearchFaultKind.Offline, offline = true) else SearchFault("it could not be reached", kind = SearchFaultKind.Fault)
        else -> SearchFault(e.message ?: "it gave an error", kind = SearchFaultKind.Fault)
    }

    private fun titleOf(raw: String, url: String): String = raw.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("# ") }
        ?.removePrefix("# ")?.trim()?.take(200).orEmpty().ifBlank { url.toHttpUrlOrNull()?.host.orEmpty() }

    internal data class AddressSpan(val start: Int, val end: Int, val address: String)

    private val addressScan = Regex("(?i)(?:https?://|(?<![A-Za-z0-9])www\\.)[^\\s<>\"'`]+")

    /** Every http or https address in [text], also inside quotes, markdown links or after a colon. */
    internal fun addressSpans(text: String): List<AddressSpan> {
        val out = mutableListOf<AddressSpan>()
        for (m in addressScan.findAll(text)) {
            var s = m.value
            var end = m.range.last + 1
            while (s.isNotEmpty()) {
                val c = s.last()
                if (c in ".,;:!?'\"`\u201c\u201d\u201e\u2018\u2019") { s = s.dropLast(1); end--; continue }
                val open = when (c) { ')' -> '('; ']' -> '['; '}' -> '{'; '>' -> '<'; else -> null }
                if (open != null && s.count { it == c } > s.count { it == open }) { s = s.dropLast(1); end--; continue }
                break
            }
            if (s.isEmpty()) continue
            val url = if (s.startsWith("www.", true)) "https://$s" else s
            if (url.toHttpUrlOrNull() != null) out += AddressSpan(m.range.first, end, url)
        }
        return out
    }

    /** Whether both addresses name the same page: host case and a final slash do not change it. */
    fun samePage(a: String, b: String): Boolean {
        fun key(raw: String): String? {
            val u = raw.trim().substringBefore('#').toHttpUrlOrNull() ?: return null
            val path = u.encodedPath.trimEnd('/').ifEmpty { "/" }
            return u.newBuilder().scheme(u.scheme.lowercase()).host(u.host.lowercase()).encodedPath(path).build().toString()
        }
        return key(a)?.let { it == key(b) } == true
    }

    /** The address a question names, if it names one: the first web address. Empty when it names none. */
    fun address(text: String): String = addressSpans(text).firstOrNull()?.address.orEmpty()

    /** Up to three distinct http or https addresses in [text], in the order they appear. */
    fun addresses(text: String): List<String> {
        val seen = HashSet<String>()
        val out = mutableListOf<String>()
        for (span in addressSpans(text)) {
            if (seen.add(Citations.key(span.address))) out += span.address
            if (out.size >= 3) break
        }
        return out
    }

    /** [text] with every web address removed, also one joined to other characters. */
    fun withoutAddresses(text: String): String {
        val spans = addressSpans(text)
        if (spans.isEmpty()) return text.trim()
        val out = StringBuilder()
        var at = 0
        for (span in spans) {
            if (span.start > at) out.append(text, at, span.start)
            at = span.end
        }
        if (at < text.length) out.append(text, at, text.length)
        return out.toString().lineSequence().map { it.replace(Regex("[ \\t]+"), " ").trim() }
            .filter { it.isNotEmpty() }.joinToString("\n")
    }

    /** Cuts [text] at [limit], or before an address that would cross the cut, so no address is cut in two. */
    fun cutWithoutSplit(text: String, limit: Int): String {
        if (text.length <= limit) return text
        val crossing = addressSpans(text).firstOrNull { it.start < limit && it.end > limit }
        return if (crossing != null) text.substring(0, crossing.start).trimEnd() else text.substring(0, limit)
    }

    /** Whether [text], read from [url] under [title], is the article: the decision model's answer, and a yes when it has none. */
    suspend fun article(decide: Decide, url: String, title: String, text: String): Boolean {
        val state = buildJsonObject { put("url", url); put("title", title); put("text", RunningText.best(text, ARTICLE_CHARS)) }
        val said = decide.score(ARTICLE, state, ARTICLE_WAIT_MS, "interactive")
        val p = (said as? Scored.Of)?.p() ?: return true
        return p >= ARTICLE_AT
    }

    /** The page at [url], read by the phone first, then its browser, then the public readers. A page that gave words stops the chain when its words are not the article: long running text is then given with [Web.Page.doubt], anything else is unread. At most two judge calls are made. */
    suspend fun read(
        url: String,
        h: Host? = null,
        judge: Boolean = true,
        allowReaderFallbacks: Boolean = true,
        ephemeral: Boolean = false,
        proxyUrl: String = "",
    ): Web.Page {
        app.caboose.place.MapPlaces.page(url) { (h ?: host)?.near(it) }?.let { return it }
        val host = h ?: host ?: return Web.page(url, ephemeral = ephemeral, proxyUrl = proxyUrl)
        var refusal: PageAnswered? = null
        var emptyPage: Web.Page? = null
        var rejected = false
        var signInSeen = false
        var formSeen = false
        var wordsSeen = false
        var browserDidNotRun = false
        var judgeCalls = 0
        var held: Web.Page? = null
        var heldLength = ARTICLE_LENGTH - 1
        fun note(p: Web.Page) {
            if (p.signIn) signInSeen = true
            if (p.form && RunningText.of(p.text) < FORM_LENGTH) formSeen = true
        }
        fun unread(): PageUnread = PageUnread(when {
            refusal?.status == 401 -> PageUnread.SIGN_IN
            refusal != null -> PageUnread.REFUSED
            signInSeen -> PageUnread.SIGN_IN
            formSeen && !(rejected && browserDidNotRun) -> PageUnread.FORM
            browserDidNotRun -> PageUnread.NO_BROWSER
            rejected -> PageUnread.NOT_ARTICLE
            else -> PageUnread.NOTHING
        })
        fun end(): Web.Page = held ?: throw unread()
        suspend fun judged(p: Web.Page): Boolean {
            if (!judge) return true
            if (judgeCalls >= 2) return false
            judgeCalls++
            val ok = host.article(url, p.title, p.text)
            if (!ok) {
                rejected = true
                val length = RunningText.of(p.text)
                if (length > heldLength) { held = p.copy(doubt = true); heldLength = length }
            }
            return ok
        }
        fun spent() = judge && judgeCalls >= 2
        try {
            val p = host.phone(url, ephemeral = ephemeral, proxyUrl = proxyUrl)
            note(p)
            if (Web.hasWords(p.text) || p.cut) {
                wordsSeen = true
                if (judged(p)) return p
            } else emptyPage = p
        } catch (e: PageAnswered) {
            if (e.status !in WebPages.shut) throw e
            refusal = e
        } catch (e: java.net.UnknownHostException) {
            throw RhException("There is no site at this address, or the phone has no connection.")
        }
        // A page drawn by its scripts is read by the app's own browser before any service sees the address.
        if (refusal == null) {
            val tried = try { host.browser(url) } catch (e: CancellationException) { throw e } catch (_: Exception) { BrowserOutcome.DidNotRun }
            when (tried) {
                is BrowserOutcome.Words -> {
                    val drawn = tried.page
                    note(drawn)
                    if (Web.hasWords(drawn.text) || drawn.cut) {
                        wordsSeen = true
                        if (judged(drawn)) return drawn
                    } else if (drawn.signIn || drawn.form) {
                        wordsSeen = true
                        return end()
                    } else if (emptyPage == null) emptyPage = drawn
                }
                BrowserOutcome.Nothing -> {}
                BrowserOutcome.DidNotRun -> browserDidNotRun = true
            }
        }
        if (refusal == null && signInSeen && !wordsSeen && emptyPage != null) return emptyPage
        if (refusal == null && formSeen && !signInSeen && !wordsSeen && emptyPage != null) throw unread()
        if (!host.isPublic(url)) {
            if (refusal != null) throw refusal
            if (rejected) return end()
            if (browserDidNotRun) throw unread()
            return emptyPage ?: Web.Page(url, titleOf("", url), "", emptyList(), false)
        }
        // Words that were found stay on the phone, also when they are not the article. Without the browser's try, an empty page does too.
        if (wordsSeen) return end()
        if (refusal == null && browserDidNotRun) throw unread()
        if (spent()) return end()
        // A link with a long token in its query goes on without the query only if the page still opens; else it stays on the phone.
        withoutQuery(url)?.let { clean ->
            val p = try { host.phone(clean, ephemeral = ephemeral, proxyUrl = proxyUrl) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            if (p != null) {
                note(p)
                if (Web.hasWords(p.text) || p.cut) {
                    if (judged(p)) return p
                }
            }
            return end()
        }
        if (!allowReaderFallbacks) return end()
        val s = host.settings
        var rests = s.searchRests.filterValues { it.until > host.now() }.toMutableMap()
        val last = s.searchLast.toMutableMap()
        if (host.kagiSignedIn()) {
            val text = try { host.kagiRead(url) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            if (!text.isNullOrBlank()) {
                val p = Web.Page(url, titleOf(text, url), text.trim(), emptyList(), false, readBy = KagiExtract.LABEL)
                if (judged(p)) return p
                if (spent()) return end()
            }
        }
        for (kind in readerKinds()) {
            if (kind.id in s.searchOff) continue
            val r = rests[kind.id]
            if (r != null && r.until > host.now()) continue
            try {
                val text = host.freeRead(kind, url, ephemeral = ephemeral, proxyUrl = proxyUrl) ?: throw SearchFault("its answer could not be read", kind = SearchFaultKind.Fault)
                if (text.isBlank()) throw SearchFault("its answer had no words", kind = SearchFaultKind.Fault)
                rests.remove(kind.id); last[kind.id] = host.now(); host.saveRests(rests.toMap(), last.toMap())
                val p = Web.Page(url, titleOf(text, url), text.trim(), emptyList(), false, readBy = kind.label)
                if (judged(p)) return p
                if (spent()) return end()
            } catch (e: CancellationException) { throw e
            } catch (e: PageUnread) { throw e
            } catch (e: Exception) {
                val f = faultOf(e)
                if (f.offline) throw RhException("The web cannot be reached from this phone right now. Check the connection.")
                rests[kind.id] = restOf(f, host.now()); host.saveRests(rests.toMap(), last.toMap())
            }
        }
        return end()
    }

    // ---- the pictures ----

    fun visionAvail(caps: Caps): VisionAvail = when {
        caps.visionKnown && !caps.vision -> VisionAvail.No
        caps.visionKnown && caps.vision -> VisionAvail.Yes
        caps.vision -> VisionAvail.Unknown
        else -> VisionAvail.Unknown
    }

    /** The JSON answer of a model that looks. Null when it cannot be read. */
    fun parseLook(raw: String): PictureLook? {
        val text = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = text.indexOf('{'); val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val o = runCatching { Json.parseToJsonElement(text.substring(start, end + 1)) as? JsonObject }.getOrNull() ?: return null
        fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        val kind = s("kind").lowercase().ifBlank { "other" }
        return PictureLook(kind, s("say"), s("detail"))
    }

    fun lookPrompt(title: String, picture: HtmlText.Picture, before: String): String = buildString {
        append("Page: ").append(title.trim().ifBlank { "Untitled" }).append('\n')
        append("Caption: ").append(picture.caption.ifBlank { "none" }).append('\n')
        append("Alt text: ").append(picture.alt.ifBlank { "none" }).append('\n')
        append("Text before it: ").append(before.replace(Regex("\\s+"), " ").trim().take(300))
    }

    /** The line the chat model reads in place of one picture. */
    fun toolLine(index: Int, picture: HtmlText.Picture, look: PictureLook?): String {
        if (look != null && look.skip) return ""
        val cap = picture.caption.ifBlank { "none" }
        return if (look != null && !look.skip) {
            val detail = look.detail.ifBlank { look.say }.trim()
            val withDot = if (detail.endsWith(".") || detail.endsWith("!") || detail.endsWith("?")) detail else "$detail."
            "[Picture $index, a ${look.kind}, described by your server: $withDot Caption on the page: $cap. Address: ${picture.address}]"
        } else {
            val words = picture.words.ifBlank { "a picture" }
            "[Picture $index, $words. Address: ${picture.address}]"
        }
    }

    fun cardLine(kinds: List<String>, total: Int, avail: VisionAvail, looked: Int = kinds.size): String = when {
        total <= 0 -> ""
        avail == VisionAvail.No -> "$total ${if (total == 1) "picture" else "pictures"} not described: your server has no model that looks at pictures"
        looked <= 0 -> ""
        kinds.isNotEmpty() && kinds.all { it == "chart" } -> "$looked ${if (looked == 1) "chart" else "charts"} described by your server"
        else -> "$looked ${if (looked == 1) "picture" else "pictures"} described by your server"
    }

    fun noVisionLine(count: Int): String =
        "This page has $count ${if (count == 1) "picture" else "pictures"}. $NO_VISION_TAIL"


    private fun textBefore(text: String, address: String): String {
        val at = text.indexOf("]($address)")
        return if (at < 0) "" else text.substring(0, (at - 200).coerceAtLeast(0)).takeLast(300)
    }

    fun encodeJpeg(bytes: ByteArray): ByteArray? {
        if (bytes.size > PagePictures.MAX_BYTES) return null
        val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        var sample = 1
        while (maxOf(opts.outWidth, opts.outHeight) / (sample * 2) >= PagePictures.LONG_EDGE) sample *= 2
        val decoded = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val bmp = app.caboose.vision.ImageMeta.applyExifOrientation(bytes, decoded)
        val long = maxOf(bmp.width, bmp.height)
        val scale = PagePictures.LONG_EDGE.toFloat() / long
        val outBmp = if (scale < 1f) android.graphics.Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true) else bmp
        return java.io.ByteArrayOutputStream().also { outBmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }

    /** One picture looked at, or null when it is too large, cannot be fetched, or the look failed. */
    suspend fun lookOne(h: Host, page: Web.Page, pic: HtmlText.Picture, model: String): PictureLook? {
        val cached = PageReading.picture(pic.address)
        if (cached != null) return PictureLook(cached.kind, cached.say, cached.detail)
        val bytes = try { h.image(pic.address) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } ?: return null
        val jpeg = h.prepareImage(bytes) ?: return null
        val raw = try { h.look(model, LOOK_SYSTEM, lookPrompt(page.title, pic, textBefore(page.text, pic.address)), jpeg) } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (e is RhException && PhotoRefusal.told(e.code, e.said)) h.refusedPhoto(model)
            return null
        }
        val look = parseLook(raw) ?: return null
        if (!look.skip) {
            val hostName = pic.address.toHttpUrlOrNull()?.host?.removePrefix("www.").orEmpty()
            keepPicture(KeptPicture(pic.address, hostName, look.kind, look.say, look.detail, jpeg, System.currentTimeMillis()))
        }
        return look
    }

    /** The markdown pictures of one text, with their addresses in page order. */
    private val mdPicture = Regex("!\\[[^\\]]*\\]\\(([^\\s)]+)\\)")
    fun markdownPictures(text: String): List<String> = mdPicture.findAll(text).map { it.groupValues[1] }.toList()

    /** The pictures of the part or parts read. Null parts means the whole page as one read. */
    fun chosen(pictures: List<HtmlText.Picture>, text: String, parts: Set<Int>?): List<HtmlText.Picture> {
        if (pictures.isEmpty()) return emptyList()
        fun rank(p: HtmlText.Picture) = when { p.figure -> 2; p.caption.isNotBlank() -> 1; else -> 0 }
        fun order(list: List<HtmlText.Picture>) = list.withIndex().sortedWith(compareByDescending<IndexedValue<HtmlText.Picture>> { rank(it.value) }.thenBy { it.index }).map { it.value }
        if (parts == null || parts.isEmpty() || parts.size == 1 && parts.first() == 0) return order(pictures).take(PagePictures.LIMIT)
        val pages = DocText.ofLines(text, false, 1_000).pages
        val out = mutableListOf<HtmlText.Picture>()
        for (part in parts.sorted()) {
            if (part !in pages.indices) continue
            val partText = pages[part].replace(" ", "")
            val inPart = pictures.filter { "](${it.address.replace(" ", "")})" in partText }
            out += order(if (inPart.isEmpty() && part == parts.minOrNull()) pictures else inPart).take(PagePictures.LIMIT)
        }
        return out.distinctBy { it.address }
    }

    /** Which part of a text each picture stands in, counted from 0. */
    fun partOf(pictures: List<HtmlText.Picture>, text: String, rawPart: Int): Set<Int> = setOf(rawPart)
}

/** A page whose words are only a form or a dialog, or that turned the phone away, and no reader gave its main content. */
class PageUnread(val reason: String = NOTHING) : RhException(reason) {
    companion object {
        const val REFUSED = "The page turned the phone away."
        const val SIGN_IN = "It needs a sign-in."
        const val NOTHING = "The page had no readable text."
        const val FORM = "The page holds only a form, not the article."
        const val NOT_ARTICLE = "The page had words, but they did not look like its main content."
        const val NO_BROWSER = "The page needs a browser, and the phone could not open it just now."
    }
}

/** The pictures of a page that are described for a part read. */
object PagePictures {
    const val LIMIT = 6
    const val AT_ONCE = 3
    const val MAX_BYTES = 8_000_000L
    const val BOUND_MS = 30_000L
    const val LONG_EDGE = 1280

    /** Tool text with each picture line replaced by what the model reads in its place. */
    fun modelText(text: String, pictures: List<HtmlText.Picture>, looks: Map<String, PictureLook>, described: Set<String>): String {
        var i = 0
        return text.replace(Regex("(?m)^\\s*!\\[[^\\]]*\\]\\(([^\\s)]+)\\)\\s*$")) { m ->
            val addr = m.groupValues[1]
            val pic = pictures.firstOrNull { it.address == addr }
            if (pic == null) return@replace m.value
            i++
            val look = looks[addr]
            if (look != null && look.skip) "" else PageReading.toolLine(i, pic, if (addr in described) look else null)
        }.replace(Regex("\\n{3,}"), "\n\n").trim()
    }

    /** The spoken words of one picture, from a look that is ready, else its caption, else nothing. */
    fun speech(picture: HtmlText.Picture, look: PictureLook?): String = when {
        look != null && look.skip -> ""
        look != null && look.say.isNotBlank() -> look.say
        look != null && look.detail.isNotBlank() -> look.detail
        picture.words.isNotBlank() -> "A picture, with the caption: ${picture.words.trimEnd('.')}."
        else -> ""
    }
}
