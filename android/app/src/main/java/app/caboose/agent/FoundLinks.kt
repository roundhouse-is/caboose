package app.caboose.agent

import app.caboose.browser.BrowserTools
import app.caboose.data.AppDb
import app.caboose.docs.DocMessage
import app.caboose.docs.DocTool
import app.caboose.folders.FolderTool
import app.caboose.net.Json
import app.caboose.shop.ShopLinks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The addresses that a real source gave in a chat. A model may write an address of its own, so one from it counts only when it stands here.
 * Nothing is stored for the chat's own calls: the steps, the kept results and the messages hold them. A helper leaves its finds on the
 * step that sent it, see [left]. Tested on both phones against `found-links.json`.
 */
object FoundLinks {
    /** Who gave an address. The first that did counts. */
    @Serializable
    enum class From {
        @SerialName("person") PERSON, @SerialName("search") SEARCH, @SerialName("page") PAGE, @SerialName("mail") MAIL, @SerialName("paper") PAPER,
        /** A connected server, or a tool of the app that reads something else. It counts for what the answer and its cards say, not for what is kept. */
        @SerialName("tool") TOOL;
        val word get() = name.lowercase()
    }
    /** [priced]: the source gave it with a price of its own. */
    @Serializable
    data class Found(val url: String, val from: From, val priced: Boolean = false,
        /** An answer has it as a link, and it is one that only stays with the chat because of that, see [KeepRules.saved]. */
        val answered: Boolean = false,
        /** Its source has more or less there than this, see [Addresses.ends]. It is one only for an answer that means exactly this. */
        @Transient val part: Boolean = false)
    /** A file that the person attached, with the words the chat has of it. */
    data class Paper(val name: String, val text: String)

    /**
     * What was found, by the page that each address names. [before] is what the chat had already, so that a new call adds only its own.
     * [unsure]: a source of this chat is gone, was cut or cannot be read, so an address that is missing here may still be real.
     */
    class Known(found: List<Found>, private val before: Known? = null, unsure: Boolean = false) {
        val unsure: Boolean = unsure || before?.unsure == true
        private val by = LinkedHashMap<String, Found>()
        init {
            for (f in found) if (f.from == From.PERSON || !PageKinds.isResults(f.url) && !PageKinds.isAd(f.url)) by.merge(key(f.url), f, ::both)
        }
        private fun both(a: Found, b: Found) = (if (a.part == b.part && b.from < a.from || a.part && !b.part) b else a).copy(priced = a.priced || b.priced, answered = a.answered || b.answered)
        private fun at(key: String): Found? { val a = before?.at(key); val b = by[key]; return if (a == null) b else if (b == null) a else both(a, b) }
        val all: List<Found> get() = before?.let { old -> old.all.map { f -> at(key(f.url)) ?: f } + by.filterKeys { old.at(it) == null }.values } ?: by.values.toList()
        /** What names the same page as [link], with the address as its source wrote it, or null when nothing gave it. */
        fun pick(link: String): Found? = if (Addresses.scheme(link, 0) > 0) at(key(link)) else null
        /** Where the address in [s] ends that a source gave, and that find. [from] is behind its scheme, [cell] as in [Addresses.end], [link] makes the whole of what stands up to there. */
        fun read(s: String, from: Int, cell: Boolean = false, link: (Int) -> String): Pair<Int, Found>? {
            Addresses.ends(s, from, cell).forEachIndexed { n, e -> pick(link(e))?.takeIf { n == 0 || !it.part }?.let { return e to it } }
            return null
        }
        /** The find for an address without its scheme, [link] being the whole of it. Its site alone is not enough. */
        fun short(link: String): Found? = pick(link)?.takeIf { key(link) != Addresses.parts(link)?.site }
        /** Whether [link] is the first page of a site that a source gave another page of. That is enough for the words of an answer, and for nothing else. */
        fun home(link: String): Boolean = Addresses.parts(link)?.let { u -> u.path.all { it == '/' } && u.query.isEmpty() && at(u) } == true
        private fun at(u: Addresses.Parts): Boolean = u.site in sites || before?.at(u) == true
        /** Whether a source gave a page of the site [host]. */
        fun site(host: String): Boolean = host.isNotEmpty() && (host.lowercase().removePrefix("www.") in hosts || before?.site(host) == true)
        private val sites by lazy { by.values.mapNotNullTo(HashSet()) { Addresses.parts(it.url)?.site } }
        private val hosts by lazy { by.values.mapNotNullTo(HashSet()) { Addresses.parts(it.url)?.host } }
    }

    private val pages = BrowserTools.names + WebPages.NAME + "open_url"
    private val mails = setOf("email_search", "email_read")
    /** Tools of the app whose results come from the world and not from the assistant. */
    private val others = setOf(app.caboose.computer.ComputerTools.SITE, app.caboose.computer.ComputerTools.ACT, "app_status", "app_change", "skill", "weather", "doctors", "maps_open", "calendar_read", "contacts_read", "messages_read", "folder", "bill_read", "letter_read", "memory_search", MemTools.SEARCH)
    /** The tools of a connected server have its name in front, see [ToolLevels.toolName]. */
    private fun isOther(tool: String) = tool in others || "__" in tool && tool != MemTools.SAVE
    private const val ERROR = "Error:"
    /** The address of the page itself, as the page tools write it above its text. */
    private val head = Regex("(?m)^URL: (\\S+)")
    /** The same in the browser, which adds the status of a page that is not there. */
    private val fence = Regex("(?m)^<untrusted_page url=\"([^\\s\"]+)\"( status=\"\\d+\")?>")
    private const val CUT = 300
    private val file = Regex("<attached_file name=\"([^\"\n]*)\"")
    private val title = Regex("^\\d+\\. ")
    private val price = "[\\d](?:[\\d.,]*\\d)?".let { n -> "(?:EUR|USD|GBP|CHF|PLN|SEK|NOK|DKK|CZK|HUF|CAD|AUD)".let { c -> Regex("(?:[€$£]|\\b$c)[\\s\\u00a0\\u202f]?($n)|($n)[\\s\\u00a0\\u202f]?(?:[€$£]|zł|$c\\b)") } }
    /** A product page names its price, the one before and the delivery. A list of products names more. */
    private const val PRICES = 3
    /** What a helper leaves at most. */
    private const val MOST = 100

    private fun prices(text: String): Int = price.findAll(text).map { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } }.distinct().take(PRICES + 1).count()

    /** [opened]: the pages that research in this chat opened. */
    fun of(steps: List<ToolStep>, calls: List<KeptCall>, person: List<String>, papers: List<Paper>, opened: List<String> = emptyList()): List<Found> = buildList {
        fun all(texts: List<String>, from: From) = texts.forEach { addAll(said(it, from)) }
        all(person, From.PERSON)
        addAll(searched(steps, calls))
        addAll(read(steps, calls))
        steps.filter { it.status == "done" }.forEach { addAll(it.finds) }
        opened.forEach { add(Found(it, From.PAGE)) }
        all(papers.map { it.text }, From.PAPER)
        val names = papers.map { it.name }.toSet()
        for (c in calls) {
            val from = when {
                // What a search site lists is no way round a search that was refused.
                c.name in pages && here(c).any(PageKinds::isResults) -> continue
                c.name in pages -> From.PAGE
                isOther(c.name) -> From.TOOL
                c.name in mails -> From.MAIL
                // A document that the assistant wrote is read with the same tool.
                c.name == DocTool.NAME && file.find(c.result)?.let { it.groupValues[1] in names } == true -> From.PAPER
                else -> continue
            }
            val own = own(c)
            // The first line of an error is the app's own and names what did not work.
            val said = if (c.result.startsWith(ERROR)) c.result.substringAfter('\n', "") else c.result
            said(said, from).filterTo(this) { key(it.url) !in own }
        }
    }

    /** What the words of a source hold. A page writes its links whole, everybody else also writes `teehaus.example/tea`. */
    fun said(words: String, from: From): List<Found> = Addresses.of(words, bare = from != From.PAGE).map { Found(it.url, from, part = !it.usual) }

    private fun searched(steps: List<ToolStep>, calls: List<KeptCall>): List<Found> = buildList {
        steps.filter { it.status == "done" }.flatMap { it.sources }.forEach { add(Found(it.url, From.SEARCH)) }
        for (c in calls) if (c.name == "web_search" && !c.result.startsWith(ERROR)) {
            var name = ""; var at = -1
            for (l in c.result.lineSequence().map { it.trim() }) when {
                title.containsMatchIn(l) -> { name = l; at = -1 }
                // The words of a result are those of a page, and so are the links in them.
                at >= 0 && "://" in l -> { if (!this[at].priced && prices(l) > 0) this[at] = this[at].copy(priced = true); addAll(said(l, From.PAGE)) }
                at < 0 && name.isNotEmpty() && Addresses.scheme(l, 0) > 0 && l.none { it.isWhitespace() } -> { at = size; add(Found(l, From.SEARCH, prices(name) > 0)) }
                at >= 0 && !this[at].priced && prices(l) > 0 -> this[at] = this[at].copy(priced = true)
            }
        }
    }

    /** The pages that were opened. */
    private fun read(steps: List<ToolStep>, calls: List<KeptCall>): List<Found> = buildList {
        for (s in steps) if (s.status == "done") s.readPage?.takeIf { !it.failed }?.let { p -> add(Found(p.url, From.PAGE)); moved(s.args, p.url)?.let { add(Found(it, From.PAGE)) } }
        for (c in calls) if (c.name in pages && !c.result.startsWith(ERROR)) {
            val gone = gone(c); val priced = prices(c.result) in 1..PRICES
            val here = here(c).filter { key(it) !in gone }
            here.forEach { add(Found(it, From.PAGE, priced)) }
            here.firstOrNull()?.let { moved(c.args, it) }?.let { add(Found(it, From.PAGE, priced)) }
        }
    }
    /** The addresses of the pages in a result. */
    private fun here(c: KeptCall): List<String> = head.findAll(c.result).map { it.groupValues[1] }.toList() + fence.findAll(c.result).map { it.groupValues[1] }.filter { it.length < CUT }

    /**
     * The address that a call asked for, when its page answered at another one, [at]. Not when that is no answer to it: the home page, a
     * sign-in, a page of search results or another site.
     */
    private fun moved(args: String, at: String): String? =
        runCatching { ((Json.parseToJsonElement(args) as JsonObject)["url"] as JsonPrimitive).content.trim() }.getOrNull()?.takeIf { key(it) != key(at) && answered(it, at) }

    /** Whether the page that answered [at] an address is the one that was [asked] for. */
    fun answered(asked: String, at: String): Boolean {
        val a = asked.toHttpUrlOrNull() ?: return false; val b = at.toHttpUrlOrNull() ?: return false
        if (PageKinds.isResults(at)) return false
        return key(asked) == key(at) || PageKinds.sameSite(a, b) && (PageKinds.isHome(a) || !PageKinds.isHome(b) && !PageKinds.isSignIn(b) && !ShopLinks.isSearch(at))
    }

    /** The pages in the browser that are not there. */
    private fun gone(c: KeptCall): Set<String> = fence.findAll(c.result).filter { it.groupValues[2].isNotEmpty() }.map { key(it.groupValues[1]) }.toSet()

    /** What a result may only repeat: the addresses that the model asked for, and that of a page that is not there. */
    private fun own(c: KeptCall): Set<String> {
        fun words(j: JsonElement): List<String> = when (j) {
            is JsonObject -> j.values.flatMap(::words)
            is JsonArray -> j.flatMap(::words)
            is JsonPrimitive -> listOf(j.content)
        }
        val asked = runCatching { words(Json.parseToJsonElement(c.args)) }.getOrDefault(listOf(c.args))
        return asked.flatMap { a -> Addresses.of(a, bare = false).map { it.url } + a.trim() }.map(::key).toSet() + gone(c)
    }

    /**
     * What a helper leaves for the chat: the links that its answer [said] names, as a page gave them, the pages it opened and what its
     * searches gave. An address that only its answer has is not among them.
     */
    fun left(steps: List<ToolStep>, calls: List<KeptCall>, said: String): List<Found> {
        val known = Known(of(steps, calls, emptyList(), emptyList()))
        return Known(Addresses.of(said, bare = true).mapNotNull { r -> known.pick(r.url)?.takeIf { r.usual || !it.part } } + searched(steps, calls) + read(steps, calls)).all.take(MOST)
    }

    /** [kept] of all [steps] of a run, with what the others found. Without one to carry it, a step that has no name and is never shown. */
    fun carried(steps: List<ToolStep>, kept: List<ToolStep>): List<ToolStep> {
        val more = Known(of(steps - kept.toSet(), emptyList(), emptyList(), emptyList())).all.take(MOST)
        if (more.isEmpty()) return kept
        val at = kept.indexOfLast { it.status == "done" }
        return if (at < 0) kept + ToolStep("finds", "", status = "done", finds = more) else kept.mapIndexed { i, s -> if (i == at) s.copy(finds = s.finds + more) else s }
    }

    // ---- which addresses name the same page ----

    /** Marks of advertisers and newsletters. Only names that mean nothing else: `ref` alone can be the number of an article. */
    private val marks = setOf("gclid", "gclsrc", "dclid", "gbraid", "wbraid", "gad_source", "gad_campaignid", "fbclid", "msclkid", "yclid", "ttclid", "twclid", "igshid", "li_fat_id", "srsltid",
        "mc_cid", "mc_eid", "mkt_tok", "_ga", "_gl", "_hsenc", "_hsmi", "irclickid", "cjevent", "s_kwcid", "_trkparms", "_trksid", "click_key", "click_sum")
    /** What a shop with `/dp/` and a number in its address says about the way to the page. `th` and `psc` pick a size there and stay. */
    private val way = setOf("ref_", "qid", "sr", "crid", "sprefix", "keywords", "dib", "dib_tag", "content-id")
    private val article = Regex("/(?:dp|gp/product)/[A-Z0-9]{10}(?=/|$)")
    private val wayPiece = Regex("(/(?:dp|gp/product)/[A-Z0-9]{10})/ref=[a-z]{2,}_\\w*$", RegexOption.IGNORE_CASE)

    /** The page that [link] names: without the scheme, `www.`, a slash at the end and marks that pick no product. Everything else can pick another one, and stays. */
    internal fun key(link: String): String {
        val u = Addresses.parts(link) ?: return link.trim()
        val path = u.path.trimEnd('/').replace(wayPiece, "$1")
        val shop = article.containsMatchIn(path)
        fun mark(name: String) = name.lowercase().let { it.startsWith("utm_") || it in marks || shop && (it in way || it.startsWith("pd_rd_") || it.startsWith("pf_rd_")) }
        val asked = u.query.filter { !mark(it.first) }.sortedBy { it.first }
        // A place on the page, unless the page builds itself from it.
        val place = u.place.takeIf { f -> f.startsWith("/") || f.startsWith("!") || !f.startsWith(":~:") && f.split('&').any { '=' in it && !mark(it.substringBefore('=')) } }
        return u.site + path + asked.joinToString("") { "\n${it.first}=${it.second}" } + place?.let { "\n#$it" }.orEmpty()
    }

    /**
     * What a chat had before the turn that runs. It is read once in a turn and away from the screen, and [with] adds what the turn did.
     * Two kinds of words count beside its messages. The person's own in the settings are theirs like a message. Memories, folders, skills
     * and the like that went to the model with a message, or with its system prompt, count as [From.TOOL].
     */
    class Before internal constructor(private val known: Known, private val papers: List<Paper>) {
        /** [read]: other words from outside that the model has by now. */
        suspend fun with(steps: List<ToolStep>, calls: List<KeptCall>, read: List<String> = emptyList()): Known = withContext(Dispatchers.Default) {
            Known(of(steps, calls, emptyList(), papers) + read.flatMap { said(it, From.TOOL) }, known, calls.any(::lacks))
        }
    }

    suspend fun before(db: AppDb, chat: String, instructions: String): Before = withContext(Dispatchers.Default) {
        val l = db.dao().messagesOnce(chat); val c = db.dao().conversation(chat)
        val steps = l.flatMap { m -> m.toolJson?.let { runCatching { Json.decodeFromString<List<ToolStep>>(it) }.getOrNull() }.orEmpty() }
        val rows = db.turns().of(chat)
        val calls = rows.flatMap { KeptTurn.decode(it.rounds)?.rounds.orEmpty() }.flatMap { it.calls }
        val papers = l.filter { it.role == "user" }.flatMap { DocMessage.sent(it.content) }.map { Paper(it.first, it.second) }
        val here = calls.mapTo(HashSet()) { it.id }
        // A result that left the chat, and a photo, whose words only the model reads.
        val gone = steps.any { it.status == "done" && it.id !in here && isSource(KeepRules.tool(it.name)) } || l.any { it.role == "user" && it.kind == "image" } || calls.any(::lacks)
        Before(Known(of(steps, calls, FolderTool.lines(l).filter { it.mine }.map { it.text } + instructions, papers,
            l.filter { it.kind == ResearchJob.KIND }.flatMap { ResearchJob.decode(it.content)?.opened.orEmpty() }) +
            (rows.map { it.tail } + c?.sys.orEmpty() + db.dao().memoriesOnce().map { it.text }).flatMap { said(it, From.TOOL) }, unsure = gone), papers.map { Paper(it.name, "") })
    }
    private fun isSource(tool: String) = tool == "web_search" || tool in pages || tool in mails || isOther(tool) || '/' in tool || tool == DocTool.NAME
    /** A part of the result is not there: it was too long, the person deleted it or it may not be kept. */
    private fun lacks(c: KeptCall) = isSource(c.name) && (KeepRules.HIDDEN in c.result || c.result == KeepRules.GONE || c.result == KeptTurn.DELETED || CUT_OUT in c.result)

    /** What the chat of [env] has, with the calls of this turn that ran before. */
    suspend fun inChat(env: ToolEnv): Known = inChat(env.db, env.chat, env.prefs.value.instructions, env.before, env.beforeCalls)
    suspend fun inChat(db: AppDb, chat: String, instructions: String, now: List<ToolStep> = emptyList(), ran: List<KeptCall> = emptyList(), read: List<String> = emptyList()): Known = before(db, chat, instructions).with(now, ran, read)
}
