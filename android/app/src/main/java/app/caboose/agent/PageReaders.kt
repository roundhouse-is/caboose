package app.caboose.agent

import app.caboose.data.SearchLogin
import app.caboose.net.Http
import app.caboose.net.McpClient
import app.caboose.net.PrivacyHeaders
import app.caboose.net.whole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** The free readers of the search chain, in its order and with its clients: Parallel, Firecrawl and Exa. */
object PageReaders {
    private val http: OkHttpClient by lazy { Http.client.newBuilder().callTimeout(30, TimeUnit.SECONDS).build() }
    private val picks = ConcurrentHashMap<String, Pair<String, String>>()
    internal fun reset() = picks.clear()

    suspend fun read(kind: SearchKind, login: SearchLogin, url: String, ephemeral: Boolean = false, proxyUrl: String = ""): String {
        if (!app.caboose.net.ServerKey.fits(login.key)) throw SearchFault(app.caboose.net.ServerKey.BAD_WHY, refused = true, kind = SearchFaultKind.KeyRefused)
        val text = when (kind) {
            SearchKind.Parallel, SearchKind.Exa -> mcp(kind, login, url, ephemeral = ephemeral, proxyUrl = proxyUrl)
            SearchKind.Firecrawl -> firecrawl(login, url, ephemeral = ephemeral, proxyUrl = proxyUrl)
            else -> throw SearchFault("it cannot read pages", kind = SearchFaultKind.Other)
        }
        if (text.isBlank()) throw SearchFault("its answer had no words", kind = SearchFaultKind.Fault)
        return text.trim()
    }

    private suspend fun mcp(kind: SearchKind, login: SearchLogin, url: String, ephemeral: Boolean = false, proxyUrl: String = ""): String {
        val base = login.url.ifBlank { kind.base }.trim().trimEnd('/')
        val hasKey = login.key.isNotBlank()
        val client = McpClient(base, login.key, http = http, ephemeral = ephemeral, proxyUrl = proxyUrl)
        val (tool, field, array) = choice(kind, client)
        val args = buildJsonObject {
            val v: kotlinx.serialization.json.JsonElement = if (array) buildJsonArray { add(JsonPrimitive(url)) } else JsonPrimitive(url)
            put(field, v)
        }
        val raw = try { client.call(tool, args) } catch (e: CancellationException) { throw e } catch (e: SearchFault) { throw e } catch (e: app.caboose.net.RhException) {
            throw SearchProvider.statusFault(kind, e.code, null, e.said, hasKey) ?: SearchFault("its answer could not be read", kind = SearchFaultKind.Fault)
        } catch (e: IOException) {
            if (SearchProvider.offline(e)) throw SearchFault("it could not be reached", kind = SearchFaultKind.Offline, offline = true)
            throw SearchFault("it could not be reached", kind = SearchFaultKind.Fault)
        }
        return readText(raw)
    }

    private suspend fun choice(kind: SearchKind, client: McpClient): Triple<String, String, Boolean> {
        picks[kind.id]?.let { return Triple(it.first, it.second, false) }
        val tools = client.tools()
        val wanted = if (kind == SearchKind.Parallel) "web_fetch" else "web_fetch_exa"
        val tool = tools.firstOrNull { it.name == wanted } ?: tools.firstOrNull { it.name.contains("fetch") || it.name.contains("extract") }
            ?: throw SearchFault("its answer could not be read", kind = SearchFaultKind.Fault)
        val props = tool.schema["properties"]?.jsonObject ?: buildJsonObject { }
        val names = props.keys
        val field = listOf("urls", "url", "links", "urls_to_fetch", "url_to_fetch").firstOrNull { it in names } ?: "url"
        val array = (props[field] as? JsonObject)?.get("type")?.jsonPrimitive?.contentOrNull == "array" || field == "urls"
        picks[kind.id] = tool.name to field
        return Triple(tool.name, field, array)
    }

    private suspend fun firecrawl(login: SearchLogin, url: String, ephemeral: Boolean = false, proxyUrl: String = ""): String {
        val base = (login.url.ifBlank { SearchKind.Firecrawl.base }).trim().trimEnd('/')
        val body = buildJsonObject { put("url", url); put("formats", buildJsonArray { add(JsonPrimitive("markdown")) }) }
        val rq = Request.Builder().url(base + "/v2/scrape")
            .header("User-Agent", WebSearch.AGENT).header("Accept", "application/json")
            .apply {
                if (login.key.isNotBlank()) header("Authorization", "Bearer ${login.key}")
                PrivacyHeaders.applyTo(this, ephemeral = ephemeral, roundhouse = false)
            }
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return try {
            PrivacyHeaders.clientFor(http, proxyUrl, ephemeral).newCall(rq).whole { r ->
                val text = withContext(Dispatchers.IO) { r.body.string() }
                SearchProvider.statusFault(SearchKind.Firecrawl, r.code, r.headers, text, login.key.isNotBlank())?.let { throw it }
                val root = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: throw SearchFault("its answer could not be read", kind = SearchFaultKind.Fault)
                val data = root["data"] as? JsonObject ?: root
                fun s(k: String) = (data[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
                s("markdown").ifBlank { s("content") }.ifBlank { s("text") }
            }
        } catch (e: SearchFault) { throw e } catch (e: CancellationException) { throw e } catch (e: IOException) {
            if (SearchProvider.offline(e)) throw SearchFault("it could not be reached", kind = SearchFaultKind.Offline, offline = true)
            throw SearchFault("it could not be reached", kind = SearchFaultKind.Fault)
        }
    }

    private fun readText(raw: String): String {
        var text = raw.trim()
        repeat(3) {
            val o = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return@repeat
            val c = o["content"] as? JsonArray
            if (c != null) {
                val pieces = c.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }
                if (pieces.isNotEmpty()) { text = pieces.joinToString("\n"); return@repeat }
            }
            val r = o["result"] as? JsonObject
            if (r != null) { text = r.toString(); return@repeat }
            val markdown = (o["markdown"] as? JsonPrimitive)?.contentOrNull ?: (o["text"] as? JsonPrimitive)?.contentOrNull ?: (o["content"] as? JsonPrimitive)?.contentOrNull
            if (markdown != null) return markdown
        }
        return text
    }
}
