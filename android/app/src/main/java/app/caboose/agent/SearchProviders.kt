package app.caboose.agent

import app.caboose.connections.SearchStatusKind
import app.caboose.data.SearchLogin
import app.caboose.data.SearchRest
import app.caboose.data.Settings
import app.caboose.net.Http
import app.caboose.net.KagiAuth
import app.caboose.net.KagiSignIn
import app.caboose.net.KagiSpike
import app.caboose.net.KagiSpikeReport
import app.caboose.net.KeyReason
import app.caboose.net.Reason
import app.caboose.net.McpBearer
import app.caboose.net.McpClient
import app.caboose.net.NeedsSignInException
import app.caboose.net.PrivacyHeaders
import app.caboose.net.RhException
import app.caboose.net.SpikeRowState
import app.caboose.net.sentOn
import app.caboose.net.sameHost
import app.caboose.net.whole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Who answers a web search. [base] is the usual address, blank when only the user knows it. [billed]: each search costs the user money. */
enum class SearchKind(
    val id: String,
    val label: String,
    val base: String = "",
    val needsKey: Boolean = true,
    val billed: Boolean = true,
    /** The free keyless chain services, in the shared order table. */
    val free: Boolean = false,
    /** Free with no account, and can take the person's key for more searches. */
    val keyPage: String = "",
    val keeps: String = "",
) {
    BuiltIn("", "Built in", needsKey = false, billed = false),
    Parallel("parallel", "Parallel", "https://search.parallel.ai/mcp", needsKey = false, billed = false, free = true, keyPage = "https://docs.parallel.ai/integrations/mcp/search-mcp", keeps = "Parallel may keep the words searched for and train on them."),
    Tavily("tavily", "Tavily", "https://api.tavily.com", needsKey = false, billed = true, free = true, keyPage = "https://app.tavily.com/home", keeps = "Tavily may keep the words searched for and train on them."),
    Firecrawl("firecrawl", "Firecrawl", "https://api.firecrawl.dev", needsKey = false, billed = true, free = true, keyPage = "https://www.firecrawl.dev/app/api-keys", keeps = "Firecrawl keeps the words until deletion is asked."),
    Exa("exa", "Exa", "https://mcp.exa.ai/mcp", needsKey = false, billed = true, free = true, keyPage = "https://dashboard.exa.ai/api-keys", keeps = "Exa may keep the words searched for and train on them."),
    DuckDuckGo("duckduckgo", "DuckDuckGo", needsKey = false, billed = false, free = true, keeps = "Only until the free services pass the owner's real check."),
    Wikipedia("wikipedia", "Wikipedia", needsKey = false, billed = false, keeps = "Wikimedia does not keep searches as a search company."),
    Brave("brave", "Brave", "https://api.search.brave.com", keyPage = "https://api-dashboard.search.brave.com/app/keys", keeps = "Brave keeps searches for up to 90 days."),
    Mojeek("mojeek", "Mojeek", "https://api.mojeek.com", keyPage = "https://www.mojeek.com/services/search/web-search-api/", keeps = "Mojeek never uses searches for training, up to 90 days for faults."),
    Kagi("kagi", "Kagi", "https://kagi.com/api/v1", keyPage = KagiAuth.KEY_PAGE, keeps = "Kagi bills each search to your account."),
    Staan("staan", "Staan", "https://api.staan.ai/v2", keeps = "Staan bills each search to your account."),
    Searxng("searxng", "SearXNG", needsKey = false, billed = false, keeps = "Your own instance keeps what its settings say.");

    /** A free service with the person's own key counts as the person's own. */
    val isFree: Boolean get() = free
    val canTakeKey: Boolean get() = keyPage.isNotEmpty()
    /** When the service refuses the person's key. */
    val keyed: Boolean get() = needsKey || canTakeKey

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id } ?: BuiltIn
        /** The services that may be the person's own, in the order shown under "With your own account". */
        val ownChoices: List<SearchKind> = listOf(Brave, Kagi, Mojeek, Searxng, Staan)
    }
}

/** Why a service gave no results, in words that finish the sentence "Kagi could not be used: ...". Never holds the key or the query. */
class SearchFault(
    val why: String,
    val refused: Boolean = false,
    val kind: SearchFaultKind = SearchFaultKind.Fault,
    val retryAfter: Int? = null,
    val offline: Boolean = false,
) : IOException(why)

enum class SearchFaultKind { RateLimited, Quota, Fault, TurnedAway, KeyRefused, Offline, Other }

data class SearchStatus(
    val state: SearchStatusKind = SearchStatusKind.Ok,
    val lastState: SearchStatusKind = SearchStatusKind.Ok,
    val checkedAt: Long = 0L,
)

/** What the fault card says when no search service answered. */
@Serializable
data class SearchProblem(
    val title: String,
    val words: String,
    val action: String = "Try again now",
    val why: String = "",
    val service: String = "",
    /** Asking again does not help: the key was refused or the allowance is used up. The person has to look at that service in Settings. */
    val inSettings: Boolean = false,
)

/** Kept with a hit for the line under an answer and its opened sources. */
@Serializable
data class SearchSource(val title: String, val url: String, val date: String = "", val service: String = "")

data class SearchTrace(val sources: List<SearchSource>, val note: String = "", val services: List<String> = emptyList())

/** Live status of the search chain, updated when a search runs or is checked. */
object SearchHub {
    private val _status = MutableStateFlow(SearchStatus())
    val status: StateFlow<SearchStatus> = _status
    private val _problem = MutableStateFlow<SearchProblem?>(null)
    val problem: StateFlow<SearchProblem?> = _problem

    fun checking() {
        val cur = _status.value
        val last = if (cur.state != SearchStatusKind.Checking && cur.state != SearchStatusKind.Failed) cur.state else cur.lastState
        _status.value = SearchStatus(SearchStatusKind.Checking, last, cur.checkedAt)
    }

    fun record(state: SearchStatusKind, now: Long = System.currentTimeMillis()) {
        val cur = _status.value
        val last = if (state != SearchStatusKind.Checking && state != SearchStatusKind.Failed) state else cur.lastState
        val at = if (state != SearchStatusKind.Checking && state != SearchStatusKind.Failed) now else cur.checkedAt
        _status.value = SearchStatus(state, last, at)
    }

    fun fault(p: SearchProblem?) { _problem.value = p }
    fun reset() { _status.value = SearchStatus(); _problem.value = null }
}


/** The words of the source line under an answer and of its button for a screen reader. */
object SearchLine {
    fun services(sources: List<SearchSource>): List<String> = sources.map { it.service }.filter { it.isNotBlank() }.distinct()
    fun joined(names: List<String>): String = when (names.size) {
        0 -> ""
        1 -> names[0]
        2 -> "${names[0]} and ${names[1]}"
        else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
    }
    /**
     * The one source line under an answer. [reads] are the hosts of the pages read for it, in read order; [readNote] says
     * when another reader read them. Reads alone name the site, or two; three or more are counted.
     */
    fun text(sources: List<SearchSource>, note: String = "", reads: List<String> = emptyList(), readNote: String = "", failed: Int = 0): String {
        val searched = searchPart(sources, note)?.let { if (failed > 0 && sources.isNotEmpty()) "$it · ${if (failed == 1) WebSearch.ONE_DID_NOT_WORK else WebSearch.SOME_DID_NOT_WORK}" else it }
        if (reads.isEmpty()) return searched ?: readNote.trim()
        val through = through(readNote)
        if (searched != null) return if (searched.endsWith('.')) "$searched Read ${pages(reads.size)}$through." else "$searched · read ${pages(reads.size)}$through"
        val hosts = reads.map { it.removePrefix("www.") }.distinct()
        return when {
            reads.size == 1 -> "Read ${hosts[0]}$through"
            reads.size == 2 -> "Read 2 pages: ${hosts.joinToString(", ")}$through"
            else -> "Read ${pages(reads.size)}$through"
        }
    }
    fun spoken(sources: List<SearchSource>, note: String = "", reads: List<String> = emptyList(), readNote: String = "", failed: Int = 0): String {
        if (note.isNotBlank() && reads.isEmpty() && failed == 0) return note
        if (sources.isEmpty() && note.isBlank() && reads.isEmpty()) return readNote.trim()
        return text(sources, note, reads, readNote, failed).replace(" · ", ", ").removeSuffix(".") + ", opens the sources"
    }
    /**
     * How many searches of one answer did not work: they found nothing and either have a card or say so. Beside one that found something,
     * the line says it in a few words, and the card stays out.
     */
    fun failed(searches: List<ToolStep>): Int = searches.count { it.sources.isEmpty() && (it.searchProblem != null || WebSearch.isDidNotWork(it.searchNote)) }
    /** The note of the line: what a search that worked said. The note of one that did not work only stands where nothing else was found. */
    fun noteOf(searches: List<ToolStep>): String {
        val found = searches.any { it.sources.isNotEmpty() }
        return searches.map { it.searchNote }.firstOrNull { it.isNotBlank() && (!found || !WebSearch.isDidNotWork(it)) }.orEmpty()
    }
    private fun searchPart(sources: List<SearchSource>, note: String): String? {
        if (note.isNotBlank()) return note
        if (sources.isEmpty()) return null
        val names = services(sources)
        if (names.isEmpty()) return "Searched the web"
        val n = sources.size
        return "Searched with ${joined(names)} · $n ${if (n == 1) "result" else "results"}"
    }
    private fun pages(n: Int) = if (n == 1) "1 page" else "$n pages"
    /** "Read through Kagi · about 0.4 cents" joins the line as " through Kagi · about 0.4 cents". */
    private fun through(readNote: String): String {
        val n = readNote.trim()
        return when {
            n.isEmpty() -> ""
            n.startsWith("Read through ") -> " " + n.removePrefix("Read ")
            else -> " · $n"
        }
    }
}

/** The shared order of the free services. The owner's real check sets it; until then the order of the mock stands. */
object SearchTable {
    /** Empty until the owner's real check has set the order. */
    const val CHECK_DATE = ""
    val freeOrder: List<SearchKind> = listOf(SearchKind.Parallel, SearchKind.Tavily, SearchKind.Firecrawl, SearchKind.Exa, SearchKind.DuckDuckGo)
    val order: List<SearchKind> = freeOrder + SearchKind.Wikipedia
    val questions: List<String> = listOf(
        "weather in Vienna tomorrow", "Wetter in Wien morgen",
        "opening hours of the city library today", "Öffnungszeiten der Stadtbibliothek heute",
        "who won the football match last night", "wer hat gestern das Fußballspiel gewonnen",
        "price of a new bicycle helmet", "Preis für einen neuen Fahrradhelm",
        "how to remove a red wine stain", "wie entfernt man einen Rotweinfleck",
        "who is the mayor of Linz", "wer ist der Bürgermeister von Linz",
        "law on returning online orders", "Gesetz zur Rückgabe von Online-Bestellungen",
        "best rated electric kettle", "am besten bewerteter Wasserkocher",
        "train connection Berlin to Hamburg", "Zugverbindung Berlin nach Hamburg",
        "what time does the pharmacy close", "wann schließt die Apotheke",
    )
}

internal object SearchNormal {
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    /** Kept as a day (yyyy-MM-dd), left empty when there is none or it cannot be read. Never guessed. */
    fun day(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty()) return ""
        if (Regex("""^\d{4}-\d{2}-\d{2}""").containsMatchIn(s)) return s.take(10)
        if (Regex("""^\d{4}/\d{2}/\d{2}""").containsMatchIn(s)) return s.take(10).replace('/', '-')
        val iso = runCatching { OffsetDateTime.parse(s).toLocalDate().toString() }.getOrNull()
            ?: runCatching { LocalDateTime.parse(s).toLocalDate().toString() }.getOrNull()
        if (iso != null) return iso
        val rfc = runCatching { ZonedDateTime.parse(s, DateTimeFormatter.RFC_1123_DATE_TIME).toLocalDate().toString() }.getOrNull()
        if (rfc != null) return rfc
        val epoch = s.toLongOrNull()?.takeIf { it in 100_000_000L..4_000_000_000L }
        if (epoch != null) return java.time.Instant.ofEpochSecond(epoch).atZone(ZoneOffset.UTC).toLocalDate().toString()
        // 2 Dec 2026, 2 December 2026, Dec 2, 2026
        val m = Regex("""^(?:[A-Za-z]{3},?\s+)?(\d{1,2})\s+([A-Za-z]{3,9})\s+(\d{4})$""").matchEntire(s)
        if (m != null) return dayParts(m.groupValues[3], m.groupValues[2], m.groupValues[1])
        val m2 = Regex("""^([A-Za-z]{3,9})\s+(\d{1,2}),?\s+(\d{4})$""").matchEntire(s)
        if (m2 != null) return dayParts(m2.groupValues[3], m2.groupValues[1], m2.groupValues[2])
        return ""
    }

    private fun dayParts(year: String, month: String, d: String): String {
        val idx = MONTHS.indexOf(month.take(3).lowercase(Locale.ROOT))
        if (idx < 0) return ""
        return runCatching { LocalDate.of(year.toInt(), idx + 1, d.toInt()).toString() }.getOrDefault("")
    }

    fun hits(service: String, rows: List<Row>): List<Builtins.Hit> {
        val seen = LinkedHashSet<String>()
        return rows.mapNotNull { r ->
            val u = r.url.trim()
            if (!u.startsWith("http://") && !u.startsWith("https://")) return@mapNotNull null
            if (!seen.add(u)) return@mapNotNull null
            Builtins.Hit(
                title = Builtins.stripHtml(r.title).take(300),
                url = u,
                snippet = Builtins.stripHtml(r.snippet).take(600),
                date = day(r.date),
                service = service,
            )
        }.take(6)
    }

    data class Row(val title: String, val url: String, val snippet: String, val date: String = "")
}

/** One way to ask each service. Formats, read in December 2026: help.kagi.com/kagi/api, docs.tavily.com, docs.staan.ai, docs.searxng.org. */
class SearchProvider(
    val kind: SearchKind,
    val login: SearchLogin,
    http: OkHttpClient = client,
    private val bearer: McpBearer? = null,
    private val kagiMcpUrl: String = "",
    /** True for temporary chats: sends ephemeral/no-log preference headers and applies [proxyUrl] when configured. */
    private val ephemeral: Boolean = false,
    private val proxyUrl: String = "",
) {
    private val baseText = login.url.ifBlank { kind.base }.trim().trimEnd('/')
    private val base: HttpUrl? = baseText.toHttpUrlOrNull()
    private val key = app.caboose.net.ServerKey.clean(login.key)
    private val baseHttp = if (key.isEmpty()) http else http.newBuilder().sameHost().build()
    private val netHttp: OkHttpClient get() = PrivacyHeaders.clientFor(baseHttp, proxyUrl, ephemeral)

    /** [where]: the country and language the search leans to, by default the phone's. */
    suspend fun hits(query: String, where: SearchWhere = SearchWhere.phone()): List<Builtins.Hit> {
        val q = query.trim().take(MAX_QUERY)
        if (kind == SearchKind.Kagi && key.isEmpty() && bearer != null) return kagiMcp(q)
        if (kind.needsKey && key.isEmpty()) throw SearchFault("it needs a key", kind = SearchFaultKind.Other)
        if (key.any { it.code !in 33..126 }) throw SearchFault(app.caboose.net.ServerKey.BAD_WHY, refused = true, kind = SearchFaultKind.KeyRefused)
        if (kind == SearchKind.DuckDuckGo) return duck(q, where)
        if (kind == SearchKind.Wikipedia) return wiki(q, where.language)
        if (kind == SearchKind.Parallel || kind == SearchKind.Exa) return mcp(q)
        val rq = request(q, where)
        return try {
            netHttp.newCall(rq).whole { r ->
                val body = withContext(Dispatchers.IO) { r.body.string() }
                val hasKey = key.isNotEmpty()
                // The other services have one address, which nobody enters.
                if (kind == SearchKind.Searxng) r.sentOn(baseText)?.let { throw SearchFault("it sends Caboose on to $it", kind = SearchFaultKind.Fault) }
                statusFault(kind, r.code, r.headers, body, hasKey)?.let { throw it }
                if (kind == SearchKind.Tavily && !hasKey && keylessLimit(body)) throw SearchFault("it reached its keyless limit", kind = SearchFaultKind.RateLimited)
                parse(kind, body)
            }
        } catch (e: SearchFault) { throw e
        } catch (e: CancellationException) { throw e
        } catch (e: InterruptedIOException) { throw SearchFault("it did not answer in time", kind = SearchFaultKind.Fault)
        } catch (e: IOException) { throw if (offline(e)) SearchFault("it could not be reached", kind = SearchFaultKind.Offline, offline = true) else SearchFault("it could not be reached", kind = SearchFaultKind.Fault) }
    }

    /** The request to a service with a plain web interface. Country and language as each takes them, see [SearchParams]. */
    internal fun request(q: String, where: SearchWhere): Request {
        val b = base ?: throw SearchFault("its address is not valid", kind = SearchFaultKind.Other)
        if (kind == SearchKind.Searxng && login.url.isBlank()) throw SearchFault("it needs an address", kind = SearchFaultKind.Other)
        return when (kind) {
            SearchKind.Kagi -> post(b, buildJsonObject {
                put("query", q); put("limit", MAX)
                if (where.country.isNotEmpty()) putJsonObject("filters") { put("region", where.country) }
            })
            SearchKind.Tavily -> post(b, buildJsonObject {
                put("query", q); put("max_results", MAX); put("search_depth", "basic"); put("topic", "general")
                SearchParams.tavilyCountry(where).takeIf { it.isNotEmpty() }?.let { put("country", it) }
                if (where.language.isNotEmpty()) put("language", where.language)
            })
            SearchKind.Firecrawl -> post(b, buildJsonObject {
                put("query", q); put("limit", MAX)
                if (where.country.isNotEmpty()) put("country", where.country)
                where.countryName.takeIf { it.isNotEmpty() }?.let { put("location", it) }
            }, path = "/v2/search")
            SearchKind.Staan -> get(b, "search/web", "q" to q, "market" to SearchParams.staan(where), "offset" to "0")
            SearchKind.Searxng -> get(b, "search", "q" to q, "format" to "json", "categories" to "general", *listOfNotNull(SearchParams.searxng(where).takeIf { it.isNotEmpty() }?.let { "language" to it }).toTypedArray())
            SearchKind.Brave -> get(b, "res/v1/web/search", "q" to q, "count" to "$MAX", *SearchParams.brave(where).toTypedArray())
            SearchKind.Mojeek -> get(b, "search", "q" to q, "fmt" to "json", *SearchParams.mojeek(where).toTypedArray())
            else -> throw SearchFault("it has no service", kind = SearchFaultKind.Other)
        }
    }

    private suspend fun duck(q: String, where: SearchWhere): List<Builtins.Hit> = try {
        WebSearch.web(q, where, ephemeral = ephemeral, proxyUrl = proxyUrl).map { it.copy(service = SearchKind.DuckDuckGo.label) }
    } catch (e: SearchRefused) { throw SearchFault("it turned the phone away", kind = SearchFaultKind.TurnedAway)
    } catch (e: CancellationException) { throw e
    } catch (e: InterruptedIOException) { throw SearchFault("it did not answer in time", kind = SearchFaultKind.Fault)
    } catch (e: IOException) { throw if (offline(e)) SearchFault("it could not be reached", kind = SearchFaultKind.Offline, offline = true) else SearchFault("it could not be reached", kind = SearchFaultKind.Fault) }

    private suspend fun wiki(q: String, language: String): List<Builtins.Hit> = try {
        WebSearch.wikipedia(q.take(300), WebSearch.wikiLanguage(language), ephemeral = ephemeral, proxyUrl = proxyUrl).map { it.copy(service = SearchKind.Wikipedia.label) }
    } catch (e: CancellationException) { throw e
    } catch (e: InterruptedIOException) { throw SearchFault("it did not answer in time", kind = SearchFaultKind.Fault)
    } catch (e: RhException) {
        val code = e.code
        throw when {
            code == 429 -> SearchFault("there were too many searches at once", kind = SearchFaultKind.RateLimited)
            code >= 500 || code == 0 -> SearchFault("it has a fault of its own", kind = SearchFaultKind.Fault)
            else -> SearchFault("it refused the search ($code)", kind = SearchFaultKind.Fault)
        }
    } catch (e: IOException) { throw if (offline(e)) SearchFault("it could not be reached", kind = SearchFaultKind.Offline, offline = true) else SearchFault("it could not be reached", kind = SearchFaultKind.Fault) }

    private suspend fun kagiMcp(q: String): List<Builtins.Hit> {
        val url = kagiMcpUrl.ifBlank { KagiAuth.mcpUrl() }
        if (!url.startsWith("http://") && !url.startsWith("https://")) throw SearchFault("its address is not valid", kind = SearchFaultKind.Other)
        val auth = bearer ?: throw SearchFault("it needs a key", kind = SearchFaultKind.Other)
        return try {
            val client = McpClient(url, "", auth = auth, http = baseHttp, ephemeral = ephemeral, proxyUrl = proxyUrl)
            val choice = mcpChoice(SearchKind.Kagi, client)
            val args = buildJsonObject {
                if (choice.array) put(choice.field, buildJsonArray { add(q) }) else put(choice.field, q)
                if (choice.props.isEmpty() || "limit" in choice.props) put("limit", MAX)
            }
            val text = client.call(choice.tool, args)
            val (hits, metaNote) = parseKagiMcp(text)
            KagiSpike.record(KagiSpikeReport.MCP_SEARCH, SpikeRowState.Passed, 200, "hits=${hits.size}${if (metaNote.isNotEmpty()) ";$metaNote" else ""}")
            hits
        } catch (e: SearchFault) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: InterruptedIOException) {
            KagiSpike.record(KagiSpikeReport.MCP_SEARCH, SpikeRowState.Failed, note = "timeout")
            throw SearchFault("it did not answer in time", kind = SearchFaultKind.Fault)
        } catch (e: app.caboose.data.KeyShut) { throw SearchFault(e.message.orEmpty(), kind = SearchFaultKind.Fault)
        } catch (e: RhException) {
            if (e.code == 401) {
                KagiSpike.record(KagiSpikeReport.MCP_SEARCH, SpikeRowState.Failed, e.code, "sign_in_ended")
                throw SearchFault("Kagi signed out", refused = true, kind = SearchFaultKind.KeyRefused)
            }
            if (e.code == 429 || e.code == 402) {
                KagiSpike.record(KagiSpikeReport.ERROR_SHAPE, SpikeRowState.Passed, e.code, "kagi_limit")
                throw SearchFault(
                    "Kagi took no more searches. Your limit at Kagi may be reached, or Kagi needs a card on file: Settings, API, Billing.",
                    kind = SearchFaultKind.Quota,
                )
            }
            KagiSpike.record(KagiSpikeReport.MCP_SEARCH, SpikeRowState.Failed, e.code.takeIf { it > 0 }, "mcp_error")
            throw statusFault(kind, e.code, null, e.said, hasKey = true)
                ?: SearchFault("its answer could not be read", kind = SearchFaultKind.Fault)
        } catch (e: IOException) {
            if (offline(e)) throw SearchFault("it could not be reached", kind = SearchFaultKind.Offline, offline = true)
            KagiSpike.record(KagiSpikeReport.MCP_SEARCH, SpikeRowState.Failed, note = "io_error")
            throw SearchFault("it could not be reached", kind = SearchFaultKind.Fault)
        }
    }

    private suspend fun mcp(q: String): List<Builtins.Hit> {
        val url = baseText.ifBlank { kind.base }
        if (!url.startsWith("http://") && !url.startsWith("https://")) throw SearchFault("its address is not valid", kind = SearchFaultKind.Other)
        val hasKey = key.isNotEmpty()
        return try {
            val client = McpClient(url, key, http = baseHttp, ephemeral = ephemeral, proxyUrl = proxyUrl)
            val choice = mcpChoice(SearchKind.of(kind.id), client)
            val args = buildJsonObject {
                if (choice.array) put(choice.field, buildJsonArray { add(q) }) else put(choice.field, q)
                if (kind == SearchKind.Exa) {
                    if (choice.props.contains("numResults")) put("numResults", MAX)
                    if (choice.props.contains("num_results")) put("num_results", MAX)
                }
            }
            val text = client.call(choice.tool, args)
            parseMcp(kind, text)
        } catch (e: SearchFault) { throw e
        } catch (e: CancellationException) { throw e
        } catch (e: InterruptedIOException) { throw SearchFault("it did not answer in time", kind = SearchFaultKind.Fault)
        } catch (e: RhException) {
            throw statusFault(kind, e.code, null, e.said, hasKey) ?: SearchFault("its answer could not be read", kind = SearchFaultKind.Fault)
        } catch (e: IOException) {
            if (offline(e)) throw SearchFault("it could not be reached", kind = SearchFaultKind.Offline, offline = true)
            throw SearchFault("it could not be reached", kind = SearchFaultKind.Fault)
        }
    }

    private data class McpPick(val day: String, val tool: String, val field: String, val array: Boolean, val props: Set<String>)

    private suspend fun mcpChoice(kind: SearchKind, client: McpClient): McpPick {
        val today = LocalDate.now().toString()
        mcpCache[kind.id]?.takeIf { it.day == today }?.let { return it }
        val tools = client.tools()
        val tool = when (kind) {
            SearchKind.Kagi -> tools.firstOrNull { it.name == KagiAuth.SEARCH_TOOL } ?: tools.firstOrNull { it.name.contains("search") }
            SearchKind.Exa -> tools.firstOrNull { it.name == "web_search_exa" } ?: tools.firstOrNull { it.name.contains("search") }
            else -> tools.firstOrNull { it.name == "web_search" } ?: tools.firstOrNull { it.name.contains("search") }
        } ?: throw SearchFault("its answer could not be read", kind = SearchFaultKind.Fault)
        val props = tool.schema["properties"]?.jsonObject ?: buildJsonObject { }
        val names = props.keys
        val field = listOf("queries", "query", "objective", "q", "search_queries").let { preferred ->
            if (kind == SearchKind.Kagi) preferred else listOf("query", "objective", "q", "search_queries")
        }.firstOrNull { it in names }
            ?: (tool.schema["required"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull?.takeIf { it in names })
            ?: names.firstOrNull { (props[it] as? JsonObject)?.get("type")?.jsonPrimitive?.contentOrNull == "string" }
            ?: if (kind == SearchKind.Kagi) "queries" else "query"
        val array = (props[field] as? JsonObject)?.get("type")?.jsonPrimitive?.contentOrNull == "array"
        return McpPick(today, tool.name, field, array, names).also { mcpCache[kind.id] = it }
    }

    private fun Request.Builder.signed(): Request.Builder {
        header("User-Agent", WebSearch.AGENT)
        header("Accept", "application/json")
        if (key.isNotEmpty()) header("Authorization", "Bearer $key")
        if (kind == SearchKind.Tavily) { if (key.isEmpty()) header("X-Tavily-Access-Mode", "keyless") else removeHeader("X-Tavily-Access-Mode") }
        if (kind == SearchKind.Brave && key.isNotEmpty()) { header("X-Subscription-Token", key); removeHeader("Authorization") }
        PrivacyHeaders.applyTo(this, ephemeral = ephemeral, roundhouse = false)
        return this
    }
    private fun post(base: HttpUrl, body: JsonObject, path: String = "/search") = Request.Builder().url(base.newBuilder().addPathSegments(path.trim('/')).build()).signed()
        .post(body.toString().toRequestBody("application/json".toMediaType())).build()
    private fun get(base: HttpUrl, path: String, vararg query: Pair<String, String>) = Request.Builder()
        .url(base.newBuilder().addPathSegments(path.trim('/')).apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()).signed().build()

    companion object {
        private const val MAX = 6
        /** The shortest limit of the four. */
        private const val MAX_QUERY = 400
        private val client by lazy { Http.client.newBuilder().callTimeout(20, TimeUnit.SECONDS).build() }
        private val mcpCache = ConcurrentHashMap<String, McpPick>()

        internal fun resetCache() { mcpCache.clear() }

        /** Staan searches one market at a time, and its own choice is the French one. */
        internal fun market(language: String) = SearchParams.staan(SearchWhere("", language))

        internal fun offline(e: IOException): Boolean = e is UnknownHostException || e is ConnectException || e is NoRouteToHostException

        internal fun reason(kind: SearchKind, code: Int): String = when {
            code == 403 && kind == SearchKind.Searxng -> "it does not give JSON answers. Add json to search.formats in its settings.yml"
            code == 403 -> "it did not allow the search"
            code == 401 -> if (kind.needsKey || kind.canTakeKey) "it did not accept the key" else "it wants a key, or another one"
            code == 402 || code == 432 || code == 433 -> "there is no credit left"
            code == 404 -> "nothing is at this address"
            code == 429 -> "there were too many searches at once"
            code >= 500 -> "it has a fault of its own ($code)"
            else -> "it refused the search ($code)"
        }

        internal fun retryAfterSeconds(value: String?): Int? {
            val s = value?.trim().orEmpty()
            if (s.isEmpty()) return null
            s.toIntOrNull()?.let { return it.coerceAtLeast(1).coerceAtMost(3600) }
            return runCatching {
                val at = ZonedDateTime.parse(s, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
                ((at - System.currentTimeMillis()) / 1000).toInt().coerceAtLeast(1).coerceAtMost(3600)
            }.getOrNull()
        }

        private val QUOTA_WORDS = listOf("quota", "plan limit", "no credit", "insufficient credit", "billing", "payment required", "usage limit", "credit left", "credits left")
        private val LIMIT_WORDS = listOf("too many", "rate limit", "limit reached", "free limit", "keyless limit", "limit exceeded")

        internal fun statusFault(kind: SearchKind, code: Int, headers: okhttp3.Headers?, body: String, hasKey: Boolean): SearchFault? {
            if (code in 200..299) return null
            val lower = body.lowercase(Locale.ROOT)
            val retry = retryAfterSeconds(headers?.get("Retry-After"))
            if (code == 429) return SearchFault("there were too many searches at once", kind = SearchFaultKind.RateLimited, retryAfter = retry)
            if (code == 401 || code == 403) {
                if (code == 403 && kind == SearchKind.Searxng) return SearchFault(reason(kind, code), kind = SearchFaultKind.Fault)
                val said = if (code == 403) Reason.quote(Reason.of(body)).trimEnd('.').ifEmpty { null }?.let { ".$it" }.orEmpty() else ""
                if (hasKey) return if (code == 401 || KeyReason.named(body)) SearchFault("it did not accept the key$said", refused = true, kind = SearchFaultKind.KeyRefused) else SearchFault(reason(kind, code) + said, kind = SearchFaultKind.Fault)
                return SearchFault("it turned the phone away$said", kind = SearchFaultKind.TurnedAway)
            }
            if (code == 402 || code == 432 || code == 433) return SearchFault("there is no credit left", kind = SearchFaultKind.Quota)
            if (kind == SearchKind.Tavily && !hasKey && (QUOTA_WORDS + LIMIT_WORDS).any { it in lower }) return SearchFault("it reached its keyless limit", kind = SearchFaultKind.RateLimited)
            if (QUOTA_WORDS.any { it in lower }) return SearchFault("there is no credit left", kind = SearchFaultKind.Quota)
            if (LIMIT_WORDS.any { it in lower }) return SearchFault("there were too many searches at once", kind = SearchFaultKind.RateLimited, retryAfter = retry)
            if (code >= 500) return SearchFault("it has a fault of its own ($code)", kind = SearchFaultKind.Fault)
            if (code == 404) return SearchFault("nothing is at this address", kind = SearchFaultKind.Fault)
            return SearchFault("it refused the search ($code)", kind = SearchFaultKind.Fault)
        }

        private fun keylessLimit(body: String): Boolean {
            val lower = body.lowercase(Locale.ROOT)
            if ("\"results\"" in lower) return false
            return (LIMIT_WORDS + listOf("api key", "upgrade", "sign up", "add a key", "limit")).any { it in lower }
        }

        internal fun parse(kind: SearchKind, json: String): List<Builtins.Hit> {
            val root = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: throw SearchFault("its answer could not be read")
            fun text(e: JsonObject, vararg keys: String): String = keys.firstNotNullOfOrNull { k -> (e[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } }.orEmpty()
            fun arr(path: List<String>): JsonArray? = path.fold<String, JsonElement?>(root) { n, k -> (n as? JsonObject)?.get(k) } as? JsonArray
            val list: JsonArray = when (kind) {
                SearchKind.Kagi -> arr(listOf("data", "search")) ?: throw SearchFault("its answer had no results list")
                SearchKind.Staan -> arr(listOf("web", "results")) ?: throw SearchFault("its answer had no results list")
                SearchKind.Firecrawl -> arr(listOf("data", "web")) ?: arr(listOf("data")) ?: arr(listOf("results")) ?: throw SearchFault("its answer could not be read")
                SearchKind.Brave -> arr(listOf("web", "results")) ?: throw SearchFault("its answer could not be read")
                else -> arr(listOf("results")) ?: arr(listOf("data")) ?: throw SearchFault("its answer had no results list")
            }
            val rows = list.mapNotNull { it as? JsonObject }.map { e ->
                val snipField = when (kind) {
                    SearchKind.Kagi, SearchKind.Staan -> "snippet"
                    SearchKind.Firecrawl -> "description"
                    SearchKind.Brave -> "description"
                    SearchKind.Mojeek -> "desc"
                    SearchKind.Tavily -> "content"
                    else -> "content"
                }
                val snip = if (snipField == "content" && kind != SearchKind.Tavily) text(e, "content", "snippet", "description", "desc") else text(e, snipField, "content", "snippet", "description", "desc")
                val date = text(e, "published_date", "publishedDate", "publish_date", "page_age", "age", "date")
                SearchNormal.Row(text(e, "title"), text(e, "url"), snip, date)
            }
            return SearchNormal.hits(kind.label, rows)
        }

        /** Reads the JSON text that an MCP search tool returns. */
        internal fun parseMcp(kind: SearchKind, text: String): List<Builtins.Hit> {
            var raw = text.trim()
            // Some MCP servers send a JSON-RPC envelope or a content list as text.
            repeat(3) {
                val o = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return@repeat
                val c = o["content"] as? JsonArray
                if (c != null) {
                    val pieces = c.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }
                    if (pieces.isNotEmpty()) { raw = pieces.joinToString("\n"); return@repeat }
                }
                val r = o["result"] as? JsonObject
                if (r != null) { raw = r.toString(); return@repeat }
            }
            val root = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: throw SearchFault("its answer could not be read")
            fun text(e: JsonObject, vararg keys: String): String = keys.firstNotNullOfOrNull { k ->
                val v = e[k] ?: return@firstNotNullOfOrNull null
                when (v) {
                    is JsonPrimitive -> v.contentOrNull
                    is JsonArray -> v.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(" ")
                    else -> null
                }?.takeIf { it.isNotBlank() }
            }.orEmpty()
            fun listOf(root: JsonObject): JsonArray? {
                for (k in listOf("results", "web_results", "search_results", "items", "data")) {
                    when (val v = root[k]) {
                        is JsonArray -> return v
                        is JsonObject -> { (v["results"] ?: v["web"])?.let { if (it is JsonArray) return it } }
                        else -> {}
                    }
                }
                return null
            }
            val list = listOf(root) ?: throw SearchFault("its answer could not be read")
            val rows = list.mapNotNull { it as? JsonObject }.map { e ->
                SearchNormal.Row(
                    title = text(e, "title", "name"),
                    url = text(e, "url", "link"),
                    snippet = text(e, if (kind == SearchKind.Parallel) "excerpts" else "text", "highlights", "snippet", "excerpt", "description"),
                    date = text(e, "published_date", "publishedDate", "publish_date", "date", "age"),
                )
            }
            return SearchNormal.hits(kind.label, rows)
        }

        /** Reads JSON or structured text returned by Kagi's `kagi_search_fetch` MCP tool. Returns hits and safe key metadata. */
        internal fun parseKagiMcp(text: String): Pair<List<Builtins.Hit>, String> {
            var raw = text.trim()
            repeat(3) {
                val o = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return@repeat
                val c = o["content"] as? JsonArray
                if (c != null) {
                    val pieces = c.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }
                    if (pieces.isNotEmpty()) { raw = pieces.joinToString("\n"); return@repeat }
                }
                val r = o["result"] as? JsonObject
                if (r != null) { raw = r.toString(); return@repeat }
            }
            val rootObj = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            if (rootObj != null) {
                val metaKeys = buildList {
                    if ("meta" in rootObj) add("meta")
                    (rootObj["meta"] as? JsonObject)?.keys?.filter { it in setOf("api_balance", "balance", "cost", "node", "ms") }?.forEach { add("meta.$it") }
                    if ("balance" in rootObj) add("balance")
                    if ("cost" in rootObj) add("cost")
                }.distinct().joinToString(",")
                fun arrAt(vararg path: String): JsonArray? = path.fold<String, JsonElement?>(rootObj) { n, k -> (n as? JsonObject)?.get(k) } as? JsonArray
                val list = arrAt("data", "search") ?: arrAt("results") ?: arrAt("web_results") ?: arrAt("search_results") ?: arrAt("items") ?: arrAt("data")
                if (list != null) {
                    fun str(e: JsonObject, vararg keys: String): String = keys.firstNotNullOfOrNull { k ->
                        val v = e[k] ?: return@firstNotNullOfOrNull null
                        when (v) {
                            is JsonPrimitive -> v.contentOrNull
                            is JsonArray -> v.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(" ")
                            else -> null
                        }?.takeIf { it.isNotBlank() }
                    }.orEmpty()
                    val rows = list.mapNotNull { it as? JsonObject }.map { e ->
                        SearchNormal.Row(
                            title = str(e, "title", "name"),
                            url = str(e, "url", "link"),
                            snippet = str(e, "snippet", "text", "content", "description", "excerpt"),
                            date = str(e, "published", "published_date", "publishedDate", "publish_date", "date", "age"),
                        )
                    }
                    return SearchNormal.hits(SearchKind.Kagi.label, rows) to metaKeys
                }
            }
            val rootArr = runCatching { Json.parseToJsonElement(raw) as? JsonArray }.getOrNull()
            if (rootArr != null) {
                val rows = rootArr.mapNotNull { it as? JsonObject }.map { e ->
                    SearchNormal.Row(
                        title = (e["title"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                        url = (e["url"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                        snippet = (e["snippet"] as? JsonPrimitive)?.contentOrNull
                            ?: (e["text"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                        date = (e["published"] as? JsonPrimitive)?.contentOrNull
                            ?: (e["date"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    )
                }
                return SearchNormal.hits(SearchKind.Kagi.label, rows) to "array"
            }
            // Kagi's MCP server may also return text blocks containing markdown links or URLs.
            val hits = parseKagiTextBlocks(raw)
            if (hits.isNotEmpty()) return hits to "text"
            if (raw.contains("no results", ignoreCase = true) || raw.isBlank()) return emptyList<Builtins.Hit>() to "empty"
            throw SearchFault("its answer could not be read")
        }

        private fun parseKagiTextBlocks(raw: String): List<Builtins.Hit> {
            val urlRegex = Regex("""https?://[^\s)>\]]+""")
            val mdLink = Regex("""\[([^\]]+)\]\((https?://[^)\s]+)\)""")
            val blocks = raw.split(Regex("""\n\s*\n+""")).map { it.trim() }.filter { it.isNotEmpty() }
            val rows = mutableListOf<SearchNormal.Row>()
            for (block in blocks) {
                val md = mdLink.find(block)
                val url = md?.groupValues?.get(2) ?: urlRegex.find(block)?.value ?: continue
                val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
                val title = md?.groupValues?.get(1)
                    ?: lines.firstOrNull { !it.startsWith("http") && !it.startsWith("URL:", true) }
                        ?.replace(Regex("""^\d+[.)]\s*"""), "")
                        ?.removePrefix("Title:")?.trim()
                    ?: url
                val snip = lines.filter { !it.contains(url) && !it.contains(title) }
                    .joinToString(" ")
                    .removePrefix("Snippet:").trim()
                rows += SearchNormal.Row(title = title, url = url, snippet = snip)
            }
            return SearchNormal.hits(SearchKind.Kagi.label, rows)
        }
    }
}

/** The searches of one answer or report: own service first, then the free chain, rests, and never another paid one. */
class Searching(
    private val s: Settings,
    private val save: (Map<String, SearchRest>, Map<String, Long>) -> Unit = { _, _ -> },
    private val now: () -> Long = System::currentTimeMillis,
    private val call: (suspend (SearchKind, SearchLogin, String, SearchWhere) -> List<Builtins.Hit>)? = null,
    private val kagiBearer: McpBearer? = null,
    private val kagiMcpUrl: String = "",
    private val ephemeral: Boolean = false,
    private val proxyUrl: String = "",
) {
    @Volatile var failure: String? = null
    @Volatile var trace: SearchTrace? = null
    @Volatile private var ownFault: SearchProblem? = null
    private var rests: MutableMap<String, SearchRest> = s.searchRests.filterValues { it.until > now() }.toMutableMap()
    private var last: MutableMap<String, Long> = s.searchLast.toMutableMap()
    private var answeredBy: String = ""

    private suspend fun ask(k: SearchKind, q: String, where: SearchWhere): List<Builtins.Hit> {
        val login = s.searchLogin(k)
        return (call?.invoke(k, login, q, where)
            ?: SearchProvider(k, login, bearer = if (k == SearchKind.Kagi) kagiBearer else null, kagiMcpUrl = kagiMcpUrl, ephemeral = ephemeral, proxyUrl = proxyUrl).hits(q, where)).filterNot { PageKinds.isAd(it.url) }
    }

    /** [where]: by default the phone's region and the person's language. */
    suspend fun hits(q: String, where: SearchWhere = SearchWhere.phone(s.language)): List<Builtins.Hit> {
        trace = null; answeredBy = ""
        val own = s.searchKind
        val lang = where
        val query = q.trim().take(400)
        var ownFail: SearchFault? = null
        if (own != SearchKind.BuiltIn) {
            try {
                val h = ask(own, query, lang)
                last[own.id] = now(); rests.remove(own.id)
                save(rests.toMap(), last.toMap())
                SearchHub.record(SearchStatusKind.Ok)
                trace = SearchTrace(h.map { SearchSource(it.title, it.url, it.date, it.service) }, services = listOf(own.label))
                answeredBy = own.label
                return h
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                val f = faultOf(e)
                failure = f.why
                ownFail = f
                if (f.kind == SearchFaultKind.KeyRefused) SearchHub.record(SearchStatusKind.KeyRefused)
                else if (f.offline) {
                    val p = SearchProblem("No connection", "This phone cannot reach the web. Nothing was searched.", action = "", why = "offline")
                    SearchHub.record(SearchStatusKind.Failed); SearchHub.fault(p)
                    throw SearchRefused(problem = p)
                } else SearchHub.record(SearchStatusKind.Failed)
                if (!s.searchFreeFallback) {
                    val key = f.kind == SearchFaultKind.KeyRefused || f.refused
                    val fix = key || f.kind == SearchFaultKind.Quota
                    // Asking again cannot help a key that was refused or an allowance that is used up: the card says where to look, and the key has its button.
                    val p = SearchProblem("${own.label} could not be used", "${own.label} could not be used: ${plain(f.why)}. Nothing else was asked, as you set." + if (fix) " ${WebSearch.IN_SETTINGS}" else "",
                        action = if (key) "Paste key" else if (fix) "" else "Try again", why = WebSearch.withoutQuote(f.why), service = own.id, inSettings = fix)
                    SearchHub.fault(p); throw SearchRefused(problem = p)
                }
            }
        }
        var wikiEmpty = false
        var lastFreeRest: SearchRest? = null
        val order = SearchTable.order
        for (k in order) {
            if (k.isFree && k.id in s.searchOff) continue
            val r = rests[k.id]
            if (r != null && r.until > now()) { lastFreeRest = r; continue }
            try {
                val h = ask(k, query, lang)
                if (k == SearchKind.Wikipedia) {
                    if (h.isEmpty()) { wikiEmpty = true; continue }
                    val marked = h.map { it.copy(wikipediaOnly = true, service = SearchKind.Wikipedia.label) }
                    last[k.id] = now(); rests.remove(k.id)
                    save(rests.toMap(), last.toMap())
                    SearchHub.record(SearchStatusKind.Ok); SearchHub.fault(null)
                    val note = when {
                        ownFail != null -> ownNote(own, ownFail, k, language = true)
                        else -> "Only Wikipedia answered. The web searches are resting."
                    }
                    trace = SearchTrace(marked.map { SearchSource(it.title, it.url, it.date, it.service) }, note = note, services = listOf(k.label))
                    answeredBy = k.label
                    // The model still needs the Wikipedia-only mark in its text, which WebSearch.text adds from hits.
                    return marked
                }
                last[k.id] = now(); rests.remove(k.id)
                save(rests.toMap(), last.toMap())
                SearchHub.record(SearchStatusKind.Ok); SearchHub.fault(null)
                val note = if (ownFail != null) ownNote(own, ownFail, k) else ""
                trace = SearchTrace(h.map { SearchSource(it.title, it.url, it.date, it.service) }, note = note, services = listOf(k.label))
                answeredBy = k.label
                return h
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                val f = faultOf(e)
                if (f.offline) {
                    val p = SearchProblem("No connection", "This phone cannot reach the web. Nothing was searched.", action = "", why = "offline")
                    SearchHub.record(SearchStatusKind.Failed); SearchHub.fault(p)
                    throw SearchRefused(problem = p)
                }
                val rest = restOf(f)
                rests[k.id] = rest; lastFreeRest = rest
            }
        }
        save(rests.toMap(), last.toMap())
        val home = java.util.TimeZone.getDefault()
        fun clock(ms: Long) = java.time.format.DateTimeFormatter.ofPattern("HH:mm").format(java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()))
        val restingFree = SearchTable.freeOrder.filter { it.id in rests || it.id in s.searchOff }
        val felt = restingFree.filter { it.id !in s.searchOff }
        val names = felt.map { it.label }
        val reasons = felt.mapNotNull { rests[it.id]?.reason }.toSet()
        val why = when {
            reasons == setOf("too_many") && felt.isNotEmpty() -> "${joinNames(names)} took too many searches"
            reasons == setOf("no_more") && felt.isNotEmpty() -> "${joinNames(names)} took no more searches"
            reasons == setOf("turned_away") && felt.isNotEmpty() -> "${joinNames(names)} turned the phone away"
            reasons.size == 1 && reasons.first() == "fault" -> "${joinNames(names)} had a fault"
            else -> "${joinNames(names.ifEmpty { listOf("The web services") })} did not answer"
        }
        val until = felt.mapNotNull { rests[it.id]?.until }.minOrNull() ?: lastFreeRest?.until
        val restText = if (until != null) " and rest until ${clock(until)}" else ""
        val wikiRest = rests[SearchKind.Wikipedia.id]?.until
        val tail = when {
            wikiEmpty -> " Wikipedia had nothing on it. Pages can still be opened by their address."
            wikiRest != null -> " Wikipedia rests until ${clock(wikiRest)}."
            else -> " Wikipedia had nothing on it. Pages can still be opened by their address."
        }
        val words = "$why$restText.$tail"
        val p = SearchProblem("No web search answers right now", words, action = "Try again now", why = "all_resting")
        SearchHub.record(SearchStatusKind.Failed); SearchHub.fault(p)
        throw SearchRefused(problem = p)
    }

    private fun joinNames(names: List<String>) = when (names.size) {
        0 -> "The web services"
        1 -> names[0]
        2 -> "${names[0]} and ${names[1]}"
        else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
    }

    private fun ownNote(own: SearchKind, f: SearchFault, by: SearchKind, language: Boolean = false): String {
        val reason = when {
            f.kind == SearchFaultKind.Quota || f.why.contains("credit", true) -> "had no credit left"
            f.kind == SearchFaultKind.RateLimited || f.why.contains("too many", true) -> "had too many searches"
            f.kind == SearchFaultKind.KeyRefused || f.refused -> "did not accept the key"
            f.kind == SearchFaultKind.TurnedAway || f.why.contains("turned", true) -> "turned the phone away"
            f.why.contains("in time", true) -> "did not answer in time"
            else -> "could not be used"
        }
        if (language) return "Only Wikipedia answered. The web searches are resting."
        return "${own.label} $reason, so ${by.label} answered."
    }

    private fun faultOf(e: Exception): SearchFault = when (e) {
        is SearchFault -> e
        is InterruptedIOException -> SearchFault("it did not answer in time", kind = SearchFaultKind.Fault)
        is IOException -> if (SearchProvider.offline(e)) SearchFault("it could not be reached", kind = SearchFaultKind.Offline, offline = true) else SearchFault("it could not be reached", kind = SearchFaultKind.Fault)
        else -> SearchFault(e.message ?: "it gave an error", kind = SearchFaultKind.Fault)
    }

    private fun plain(why: String): String = WebSearch.withoutQuote(why).let { w ->
        when {
            w.contains("in time", true) -> "it did not answer in time"
            w.contains("accept the key", true) -> "it did not accept the key"
            w.contains("credit", true) -> "there is no credit left"
            else -> w.removeSuffix(".")
        }
    }

    private fun restOf(f: SearchFault): SearchRest {
        val t = now()
        return when (f.kind) {
            SearchFaultKind.RateLimited -> SearchRest(t + ((f.retryAfter ?: 60).coerceAtLeast(1) * 1000L), "too_many")
            SearchFaultKind.Quota -> SearchRest(t + 15 * 60_000L, "no_more")
            SearchFaultKind.TurnedAway -> SearchRest(t + 15 * 60_000L, "turned_away")
            SearchFaultKind.Offline -> SearchRest(t, "fault")
            else -> SearchRest(t + 15 * 60_000L, "fault")
        }
    }

    /** What the source line and settings say about the service that answered. */
    fun sourceNote(): String = trace?.note.orEmpty()

    /** Kept for research: the fallback note, if any. The tool itself does not put service names in the model's words. */
    fun notes(): List<String> = listOfNotNull(failure?.takeIf { trace != null }?.let { w ->
        val own = s.searchKind
        val by = answeredBy.ifEmpty { "the free search" }
        "${own.label} could not be used: $w. $by answered instead."
    })

    fun tryAgainNow() {
        rests.clear(); last.clear(); save(emptyMap(), emptyMap()); SearchHub.fault(null)
    }

    companion object {
        fun of(
            s: Settings,
            save: (Map<String, SearchRest>, Map<String, Long>) -> Unit = { _, _ -> },
            now: () -> Long = System::currentTimeMillis,
            ephemeral: Boolean = false,
            proxyUrl: String = "",
        ): Searching = Searching(s, save, now, kagiBearer = KagiSignIn.bearerIfSignedIn(), ephemeral = ephemeral, proxyUrl = proxyUrl)
    }
}
