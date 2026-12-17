package app.caboose.agent

import app.caboose.connections.SearchStatusKind
import app.caboose.data.SearchLogin
import app.caboose.data.Settings
import app.caboose.net.Http
import app.caboose.net.RhException
import app.caboose.net.whole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Who answers a web search. [base] is the usual address, blank when only the user knows it. [billed]: each search costs the user money. */
enum class SearchKind(val id: String, val label: String, val base: String = "", val needsKey: Boolean = true, val billed: Boolean = true) {
    BuiltIn("", "Built in", needsKey = false, billed = false),
    Kagi("kagi", "Kagi", "https://kagi.com/api/v1"),
    Tavily("tavily", "Tavily", "https://api.tavily.com"),
    Staan("staan", "Staan", "https://api.staan.ai/v2"),
    Searxng("searxng", "SearXNG", needsKey = false, billed = false);

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } ?: BuiltIn }
}

/** Why a service gave no results, in words that finish the sentence "Kagi could not be used: ...". Never holds the key or the query. */
class SearchFault(val why: String, val refused: Boolean = false) : IOException(why)

data class SearchStatus(
    val state: SearchStatusKind = SearchStatusKind.Ok,
    val lastState: SearchStatusKind = SearchStatusKind.Ok,
    val checkedAt: Long = 0L,
)

/** Live status of the active non-built-in search service, updated when a search runs or is checked. */
object SearchHub {
    private val _status = MutableStateFlow(SearchStatus())
    val status: StateFlow<SearchStatus> = _status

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

    fun reset() { _status.value = SearchStatus() }
}

/** One way to ask each service. Formats, read in December 2026: help.kagi.com/kagi/api, docs.tavily.com, docs.staan.ai, docs.searxng.org. */
class SearchProvider(val kind: SearchKind, login: SearchLogin, private val http: OkHttpClient = client) {
    private val base: HttpUrl? = login.url.ifBlank { kind.base }.trim().trimEnd('/').toHttpUrlOrNull()
    private val key = login.key.trim()

    suspend fun hits(query: String): List<Builtins.Hit> {
        val q = query.trim().take(MAX_QUERY)
        val base = base ?: throw SearchFault("its address is not valid")
        if (kind.needsKey && key.isEmpty()) throw SearchFault("it needs a key")
        if (key.any { it.code !in 33..126 }) throw SearchFault("the key has characters that cannot be sent")
        val rq = when (kind) {
            SearchKind.Kagi -> post(base, buildJsonObject { put("query", q); put("limit", MAX) })
            SearchKind.Tavily -> post(base, buildJsonObject { put("query", q); put("max_results", MAX); put("search_depth", "basic"); put("topic", "general") })
            SearchKind.Staan -> get(base, "search/web", "q" to q, "market" to market(Locale.getDefault().language), "offset" to "0")
            SearchKind.Searxng -> get(base, "search", "q" to q, "format" to "json", "categories" to "general")
            SearchKind.BuiltIn -> throw SearchFault("it has no service")
        }
        return try { http.newCall(rq).whole { r ->
            if (!r.isSuccessful) throw SearchFault(reason(kind, r.code), refused = (r.code == 401 || r.code == 403) && kind.needsKey)
            parse(kind, withContext(Dispatchers.IO) { r.body.string() })
        } } catch (e: SearchFault) { throw e
        } catch (e: java.io.InterruptedIOException) { throw SearchFault("it did not answer in time")
        } catch (e: IOException) { throw SearchFault("it could not be reached") }
    }

    private fun Request.Builder.signed() = apply { header("Accept", "application/json"); if (key.isNotEmpty()) header("Authorization", "Bearer $key") }
    private fun post(base: HttpUrl, body: JsonObject) = Request.Builder().url(base.newBuilder().addPathSegment("search").build()).signed()
        .post(body.toString().toRequestBody("application/json".toMediaType())).build()
    private fun get(base: HttpUrl, path: String, vararg query: Pair<String, String>) = Request.Builder()
        .url(base.newBuilder().addPathSegments(path).apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()).signed().build()

    companion object {
        private const val MAX = 6
        /** The shortest limit of the four. */
        private const val MAX_QUERY = 400
        private val client by lazy { Http.client.newBuilder().callTimeout(20, TimeUnit.SECONDS).build() }

        /** Staan searches one market at a time, and its own choice is the French one. */
        internal fun market(language: String) = when (language) { "de" -> "de-de"; "fr" -> "fr-fr"; else -> "en-gb" }

        internal fun reason(kind: SearchKind, code: Int): String = when {
            code == 403 && kind == SearchKind.Searxng -> "it does not give JSON answers. Add json to search.formats in its settings.yml"
            code == 401 || code == 403 -> if (kind.needsKey) "it did not accept the key" else "it wants a key, or another one"
            code == 402 || code == 432 || code == 433 -> "there is no credit left"
            code == 404 -> "nothing is at this address"
            code == 429 -> "there were too many searches at once"
            code >= 500 -> "it has a fault of its own ($code)"
            else -> "it refused the search ($code)"
        }

        /** An answer without its list is a changed format or another kind of server, which must not read as "nothing found". */
        internal fun parse(kind: SearchKind, json: String): List<Builtins.Hit> {
            val o = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: throw SearchFault("its answer could not be read")
            val (path, words) = when (kind) {
                SearchKind.Kagi -> listOf("data", "search") to "snippet"
                SearchKind.Staan -> listOf("web", "results") to "snippet"
                else -> listOf("results") to "content"
            }
            val list = path.fold<String, JsonElement?>(o) { n, k -> (n as? JsonObject)?.get(k) } as? JsonArray ?: throw SearchFault("its answer had no results list")
            fun text(e: JsonObject, k: String) = (e[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
            return list.mapNotNull { it as? JsonObject }.map { Builtins.Hit(Builtins.stripHtml(text(it, "title")), text(it, "url").trim(), Builtins.stripHtml(text(it, words)).take(600)) }
                .filter { it.url.startsWith("http://") || it.url.startsWith("https://") }.distinctBy { it.url }.take(MAX)
        }
    }
}

/** The searches of one answer or report: through the service the user chose, and through the built-in search once that one fails. */
class Searching(private val label: String, private val chosen: (suspend (String) -> List<Builtins.Hit>)?, private val usual: suspend (String) -> List<Builtins.Hit> = WebSearch::hits) {
    @Volatile var failure: String? = null

    suspend fun hits(q: String): List<Builtins.Hit> {
        if (chosen == null || failure != null) return usual(q)
        return try {
            chosen.invoke(q).also { SearchHub.record(SearchStatusKind.Ok) }
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            val sf = e as? SearchFault
            SearchHub.record(if (sf?.refused == true) SearchStatusKind.KeyRefused else SearchStatusKind.Failed)
            failure = sf?.why ?: "it gave an error"
            usual(q)
        }
    }

    fun notes(): List<String> = listOfNotNull(failure?.let { "$label could not be used: $it. The built-in search answered instead." })

    companion object {
        fun of(s: Settings): Searching = s.searchKind.let { k -> Searching(k.label, if (k == SearchKind.BuiltIn) null else SearchProvider(k, s.searchLogin(k))::hits, { WebSearch.hits(it, s.language) }) }
    }
}
