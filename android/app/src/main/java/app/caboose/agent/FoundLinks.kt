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
    data class Found(val url: String, val from: From, val priced: Boolean = false)
    /** A file that the person attached, with the words the chat has of it. */
    data class Paper(val name: String, val text: String)

    /** What was found, by the page that each address names. Built once for all addresses of a call. */
    class Known(found: List<Found>) {
        private val by = LinkedHashMap<String, Found>()
        init {
            for (f in found) if (f.from == From.PERSON || !PageKinds.isResults(f.url)) by.merge(key(f.url), f) { a, b -> (if (b.from < a.from) b else a).copy(priced = a.priced || b.priced) }
        }
        val all: List<Found> get() = by.values.toList()
        /** What names the same page as [link], with the address as its source wrote it, or null when nothing gave it. */
        fun pick(link: String): Found? = if (link.startsWith("https://") || link.startsWith("http://")) by[key(link)] else null
        /** Whether [link] is the first page of a site that a source gave another page of. That is enough for the words of an answer, and for nothing else. */
        fun home(link: String): Boolean = link.toHttpUrlOrNull()?.let { u -> u.encodedPath == "/" && u.query.isNullOrEmpty() && host(u) in hosts } == true
        /** Whether a source gave a page of the site [host]. */
        fun site(host: String): Boolean = host.isNotEmpty() && host.lowercase().removePrefix("www.") in hosts
        private val hosts by lazy { by.values.mapNotNullTo(HashSet()) { it.url.toHttpUrlOrNull()?.let(::host) } }
        private fun host(u: HttpUrl) = u.host.removePrefix("www.")
    }

    private val pages = BrowserTools.names + WebPages.NAME + "open_url"
    private val mails = setOf("email_search", "email_read")
    /** Tools of the app whose results come from the world and not from the assistant. */
    private val others = setOf("app_status", "app_change", "skill", "weather", "doctors", "maps_open", "calendar_read", "contacts_read", "messages_read", "folder", "bill_read", "letter_read")
    /** What stands in a memory may have been written by the assistant, whoever keeps it. */
    private val memories = setOf(MemTools.SEARCH, MemTools.SAVE)
    /** The tools of a connected server have its name in front, see [ToolLevels.toolName]. */
    private fun isOther(tool: String) = tool in others || "__" in tool && tool !in memories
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
        fun all(texts: List<String>, from: From) = texts.flatMap { ShopLinks.all(it) + typed(it) }.forEach { add(Found(it, from)) }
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
            (ShopLinks.all(said) + if (from == From.PAGE) emptyList() else typed(said)).forEach { if (key(it) !in own) add(Found(it, from)) }
        }
    }

    /** People and papers write `teehaus.example/tea` for an address. */
    private val short = Regex("(?<![\\w@/.:-])(?:[\\p{L}0-9](?:[\\p{L}0-9-]*[\\p{L}0-9])?\\.)+\\p{L}{2,24}(?![\\w@-])(?:/[^\\s<>\"']*)?")
    private fun typed(text: String): List<String> = short.findAll(text).flatMap { ShopLinks.all("https://" + it.value) }.toList()

    private fun searched(steps: List<ToolStep>, calls: List<KeptCall>): List<Found> = buildList {
        steps.filter { it.status == "done" }.flatMap { it.sources }.forEach { add(Found(it.url, From.SEARCH)) }
        for (c in calls) if (c.name == "web_search" && !c.result.startsWith(ERROR)) {
            var name = ""; var at = -1
            for (l in c.result.lineSequence().map { it.trim() }) when {
                title.containsMatchIn(l) -> { name = l; at = -1 }
                // The words of a result are those of a page, and so are the links in them.
                at >= 0 && "://" in l -> { if (!this[at].priced && prices(l) > 0) this[at] = this[at].copy(priced = true); ShopLinks.all(l).forEach { add(Found(it, From.PAGE)) } }
                at < 0 && name.isNotEmpty() && ShopLinks.all(l) == listOf(l) -> { at = size; add(Found(l, From.SEARCH, prices(name) > 0)) }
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
        return asked.flatMap { ShopLinks.all(it) + it.trim() }.map(::key).toSet() + gone(c)
    }

    /**
     * What a helper leaves for the chat: the links that its answer [said] names, as a page gave them, the pages it opened and what its
     * searches gave. An address that only its answer has is not among them.
     */
    fun left(steps: List<ToolStep>, calls: List<KeptCall>, said: String): List<Found> {
        val known = Known(of(steps, calls, emptyList(), emptyList()))
        return Known(ShopLinks.all(said).mapNotNull(known::pick) + searched(steps, calls) + read(steps, calls)).all.take(MOST)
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
        val u = link.toHttpUrlOrNull() ?: return link.trim()
        val path = u.encodedPath.replace("%28", "(").replace("%29", ")").replace("%3D", "=", true).trimEnd('/').replace(wayPiece, "$1")
        val shop = article.containsMatchIn(path)
        fun mark(name: String) = name.lowercase().let { it.startsWith("utm_") || it in marks || shop && (it in way || it.startsWith("pd_rd_") || it.startsWith("pf_rd_")) }
        // A line stands for each value, so a line break or an equals sign in one is written as it was sent.
        fun sent(s: String) = s.replace("%", "%25").replace("\n", "%0A").replace("=", "%3D")
        val asked = (0 until u.querySize).filter { u.queryParameterName(it).isNotEmpty() || !u.queryParameterValue(it).isNullOrEmpty() }.map { u.queryParameterName(it) to u.queryParameterValue(it).orEmpty() }.filter { !mark(it.first) }.sortedBy { it.first }
        // A place on the page, unless the page builds itself from it.
        val place = u.fragment.orEmpty().takeIf { f -> f.startsWith("/") || f.startsWith("!") || !f.startsWith(":~:") && f.split('&').any { '=' in it && !mark(it.substringBefore('=')) } }
        val port = if (u.port == HttpUrl.defaultPort(u.scheme)) "" else ":${u.port}"
        return u.host.removePrefix("www.") + port + path + asked.joinToString("") { "\n${sent(it.first)}=${sent(it.second)}" } + place?.let { "\n#$it" }.orEmpty()
    }

    /** What the chat of [env] has, with the calls of this turn that ran before. */
    suspend fun inChat(env: ToolEnv): Known = inChat(env.db, env.chat, env.before, env.beforeCalls)

    /** What a [chat] has, with the [now] steps and [ran] calls of the turn that runs. [read]: other words from outside that the model was given. */
    suspend fun inChat(db: AppDb, chat: String, now: List<ToolStep>, ran: List<KeptCall> = emptyList(), read: List<String> = emptyList()): Known = withContext(Dispatchers.Default) {
        val l = db.dao().messagesOnce(chat)
        val steps = l.flatMap { m -> m.toolJson?.let { runCatching { Json.decodeFromString<List<ToolStep>>(it) }.getOrNull() }.orEmpty() }
        val calls = db.turns().of(chat).flatMap { KeptTurn.decode(it.rounds)?.rounds.orEmpty() }.flatMap { it.calls }
        Known(of(steps + now, calls + ran, FolderTool.lines(l).filter { it.mine }.map { it.text },
            l.filter { it.role == "user" }.flatMap { DocMessage.sent(it.content) }.map { Paper(it.first, it.second) },
            l.filter { it.kind == ResearchJob.KIND }.flatMap { ResearchJob.decode(it.content)?.opened.orEmpty() }) + read.flatMap(ShopLinks::all).map { Found(it, From.TOOL) })
    }
}
