package app.caboose.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.atomic.AtomicInteger

data class McpTool(val name: String, val description: String, val schema: JsonObject, val readOnly: Boolean = false, val destructive: Boolean = false, val title: String = "")

/** Minimal MCP client over Streamable HTTP (JSON or SSE replies). */
class McpClient(
    private val url: String,
    private val token: String,
    private val auth: McpBearer? = null,
    private val http: okhttp3.OkHttpClient = Http.client,
) {
    @Volatile private var session: String? = null
    private val ids = AtomicInteger(1)
    @Volatile private var ready = false
    /** Calls from several chats share one session, so only one of them may open it. */
    private val opening = Mutex()

    private suspend fun post(body: JsonObject, wantReply: Boolean): JsonObject? {
        var rejected: String? = null
        // A 401 earns one refresh and one retry; a second 401 means the server will not take this sign-in.
        for (attempt in 0..1) {
            val signedIn = auth?.token(rejected)
            val key = if (signedIn != null) ServerKey("Authorization", "Bearer $signedIn") else ServerKey.of(token)
            val rb = Request.Builder().also { b ->
                try { b.url(url) } catch (e: IllegalArgumentException) { throw RhException("The address of this service is not valid.") }
            }
                .header("Accept", "application/json, text/event-stream")
                .header("MCP-Protocol-Version", "2025-03-26")
                .header("User-Agent", app.caboose.agent.WebSearch.AGENT)
                .apply { if (key != null) header(key.header, key.value); session?.let { header("Mcp-Session-Id", it) } }
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            // OkHttp drops Authorization when a redirect leaves the host, but not a custom header, so a custom key follows no redirect.
            val custom = key != null && !key.header.equals("Authorization", true)
            val out = http.newBuilder().readTimeout(60, java.util.concurrent.TimeUnit.SECONDS).followRedirects(!custom).build().newCall(rb).whole { r ->
                if (r.code == 401 && auth != null && signedIn != null) {
                    if (attempt == 1) { auth.refused(); throw NeedsSignInException() }
                    rejected = signedIn
                    return@whole RETRY
                }
                read(r, body, wantReply)
            }
            if (out !== RETRY) return out
        }
        throw NeedsSignInException()
    }

    private suspend fun read(r: okhttp3.Response, body: JsonObject, wantReply: Boolean): JsonObject? {
        if (!r.isSuccessful) {
            // 404 is the rule for a session the server no longer knows. Some servers say it with a 400.
            if (session != null && (r.code == 404 || r.code == 400 && withContext(Dispatchers.IO) { r.peekBody(2_000).string() }.contains("session", true))) throw SessionGone(r.code)
            throw RhException("This service answered with an error (${r.code}).", r.code)
        }
        r.header("Mcp-Session-Id")?.let { session = it }
        if (!wantReply) return null
        val ct = r.header("Content-Type").orEmpty()
        val want = body["id"]?.jsonPrimitive?.intOrNull
        fun parse(t: String) = runCatching { Json.parseToJsonElement(t.trim()).jsonObject }.getOrNull()
        val hit = withContext(Dispatchers.IO) {
            if (!ct.contains("event-stream")) return@withContext parse(r.body.string())
            // Stops at the reply: a server may keep the stream open after it.
            val src = r.body.source(); var last: JsonObject? = null
            while (true) {
                val o = parse((src.readUtf8Line() ?: break).takeIf { it.startsWith("data:") }?.removePrefix("data:") ?: continue) ?: continue
                last = o
                if (o["id"]?.jsonPrimitive?.intOrNull == want) break
            }
            last
        } ?: throw RhException("This service sent no reply.")
        hit["error"]?.let { throw RhException(it.jsonObject["message"]?.jsonPrimitive?.contentOrNull ?: "This service gave an error without a reason.") }
        return hit["result"]?.jsonObject
    }

    private companion object { val RETRY = JsonObject(emptyMap()); const val MAX_PAGES = 50 }
    private class SessionGone(val code: Int) : java.io.IOException()

    private suspend fun rpc(method: String, params: JsonObject = buildJsonObject { }): JsonObject {
        val id = ids.getAndIncrement()
        return post(buildJsonObject { put("jsonrpc", "2.0"); put("id", id); put("method", method); put("params", params) }, true) ?: buildJsonObject { }
    }

    /** Runs [block] in an open session. A server that restarted has lost ours, so it gets a new one and the request once more. */
    private suspend fun <T> inSession(block: suspend () -> T): T {
        init()
        val mine = session
        try { return block() } catch (e: SessionGone) { opening.withLock { if (session == mine) { session = null; ready = false } } }
        try { init(); return block() } catch (e: SessionGone) { throw RhException("This service answered with an error (${e.code}).", e.code) }
    }

    private suspend fun init() = opening.withLock {
        if (ready) return@withLock
        rpc("initialize", buildJsonObject {
            put("protocolVersion", "2025-03-26")
            put("capabilities", buildJsonObject { })
            put("clientInfo", buildJsonObject { put("name", "caboose"); put("version", "0.1") })
        })
        post(buildJsonObject { put("jsonrpc", "2.0"); put("method", "notifications/initialized") }, false)
        ready = true
    }

    suspend fun tools(): List<McpTool> {
        val all = mutableListOf<JsonElement>()
        var next: String? = null; val seen = mutableSetOf<String>()
        do {
            val r = inSession { rpc("tools/list", buildJsonObject { next?.let { put("cursor", it) } }) }
            r["tools"]?.jsonArray?.let { all.addAll(it) }
            next = r["nextCursor"]?.jsonPrimitive?.contentOrNull?.ifEmpty { null }
        } while (next != null && seen.add(next) && seen.size < MAX_PAGES)
        return all.map {
            val o = it.jsonObject
            McpTool(
                o["name"]!!.jsonPrimitive.content,
                o["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                o["inputSchema"]?.jsonObject ?: buildJsonObject { put("type", "object") },
                readOnly = o["annotations"]?.jsonObject?.get("readOnlyHint")?.jsonPrimitive?.booleanOrNull == true,
                destructive = o["annotations"]?.jsonObject?.get("destructiveHint")?.jsonPrimitive?.booleanOrNull == true,
                title = listOf(o["title"], (o["annotations"] as? JsonObject)?.get("title")).firstNotNullOfOrNull { t -> (t as? JsonPrimitive)?.contentOrNull?.ifBlank { null } }.orEmpty(),
            )
        }
    }

    suspend fun call(name: String, args: JsonObject): String {
        val r = inSession { rpc("tools/call", buildJsonObject { put("name", name); put("arguments", args) }) }
        val parts = r["content"]?.jsonArray?.mapNotNull { c ->
            val o = c.jsonObject
            if (o["type"]?.jsonPrimitive?.contentOrNull == "text") o["text"]?.jsonPrimitive?.contentOrNull else "[${o["type"]?.jsonPrimitive?.contentOrNull}]"
        }.orEmpty()
        val text = parts.joinToString("\n")
        if (r["isError"]?.jsonPrimitive?.booleanOrNull == true) throw RhException(text.ifBlank { "Tool failed" })
        return text
    }
}
