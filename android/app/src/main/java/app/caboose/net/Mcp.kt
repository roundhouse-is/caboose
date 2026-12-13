package app.caboose.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.atomic.AtomicInteger

data class McpTool(val name: String, val description: String, val schema: JsonObject, val readOnly: Boolean = false, val destructive: Boolean = false)

/** Minimal MCP client over Streamable HTTP (JSON or SSE replies). */
class McpClient(
    private val url: String,
    private val token: String,
    private val auth: McpBearer? = null,
    private val http: okhttp3.OkHttpClient = Http.client,
) {
    private var session: String? = null
    private val ids = AtomicInteger(1)
    private var ready = false

    private suspend fun post(body: JsonObject, wantReply: Boolean): JsonObject? {
        var rejected: String? = null
        // A 401 earns one refresh and one retry; a second 401 means the server will not take this sign-in.
        for (attempt in 0..1) {
            val signedIn = auth?.token(rejected)
            val key = if (signedIn != null) ServerKey("Authorization", "Bearer $signedIn") else ServerKey.of(token)
            val rb = Request.Builder().also { b ->
                try { b.url(url) } catch (e: IllegalArgumentException) { throw RhException("The address of this MCP server is not valid.") }
            }
                .header("Accept", "application/json, text/event-stream")
                .header("MCP-Protocol-Version", "2025-03-26")
                .apply { if (key != null) header(key.header, key.value); session?.let { header("Mcp-Session-Id", it) } }
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            // OkHttp drops Authorization when a redirect leaves the host, but not a custom header, so a custom key follows no redirect.
            val custom = key != null && !key.header.equals("Authorization", true)
            val out = http.newBuilder().readTimeout(60, java.util.concurrent.TimeUnit.SECONDS).followRedirects(!custom).build().newCall(rb).await().use { r ->
                if (r.code == 401 && auth != null && signedIn != null) {
                    if (attempt == 1) { auth.refused(); throw NeedsSignInException() }
                    rejected = signedIn
                    return@use RETRY
                }
                read(r, body, wantReply)
            }
            if (out !== RETRY) return out
        }
        throw NeedsSignInException()
    }

    private suspend fun read(r: okhttp3.Response, body: JsonObject, wantReply: Boolean): JsonObject? {
        r.header("Mcp-Session-Id")?.let { session = it }
        if (!r.isSuccessful) throw RhException("MCP server answered ${r.code}", r.code)
        if (!wantReply) return null
        val ct = r.header("Content-Type").orEmpty()
        val text = withContext(Dispatchers.IO) { r.body!!.string() }
        val want = body["id"]?.jsonPrimitive?.intOrNull
        val candidates = if (ct.contains("event-stream")) {
            text.split("\n").filter { it.startsWith("data:") }.mapNotNull { runCatching { Json.parseToJsonElement(it.removePrefix("data:").trim()).jsonObject }.getOrNull() }
        } else listOfNotNull(runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull())
        val hit = candidates.firstOrNull { it["id"]?.jsonPrimitive?.intOrNull == want } ?: candidates.lastOrNull()
            ?: throw RhException("MCP server sent no reply")
        hit["error"]?.let { throw RhException(it.jsonObject["message"]?.jsonPrimitive?.contentOrNull ?: "MCP error") }
        return hit["result"]?.jsonObject
    }

    private companion object { val RETRY = JsonObject(emptyMap()) }

    private suspend fun rpc(method: String, params: JsonObject = buildJsonObject { }): JsonObject {
        val id = ids.getAndIncrement()
        return post(buildJsonObject { put("jsonrpc", "2.0"); put("id", id); put("method", method); put("params", params) }, true) ?: buildJsonObject { }
    }

    private suspend fun init() {
        if (ready) return
        rpc("initialize", buildJsonObject {
            put("protocolVersion", "2025-03-26")
            put("capabilities", buildJsonObject { })
            put("clientInfo", buildJsonObject { put("name", "caboose"); put("version", "0.1") })
        })
        post(buildJsonObject { put("jsonrpc", "2.0"); put("method", "notifications/initialized") }, false)
        ready = true
    }

    suspend fun tools(): List<McpTool> {
        init()
        val r = rpc("tools/list")
        return r["tools"]?.jsonArray?.map {
            val o = it.jsonObject
            McpTool(
                o["name"]!!.jsonPrimitive.content,
                o["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                o["inputSchema"]?.jsonObject ?: buildJsonObject { put("type", "object") },
                readOnly = o["annotations"]?.jsonObject?.get("readOnlyHint")?.jsonPrimitive?.booleanOrNull == true,
                destructive = o["annotations"]?.jsonObject?.get("destructiveHint")?.jsonPrimitive?.booleanOrNull == true,
            )
        } ?: emptyList()
    }

    suspend fun call(name: String, args: JsonObject): String {
        init()
        val r = rpc("tools/call", buildJsonObject { put("name", name); put("arguments", args) })
        val parts = r["content"]?.jsonArray?.mapNotNull { c ->
            val o = c.jsonObject
            if (o["type"]?.jsonPrimitive?.contentOrNull == "text") o["text"]?.jsonPrimitive?.contentOrNull else "[${o["type"]?.jsonPrimitive?.contentOrNull}]"
        }.orEmpty()
        val text = parts.joinToString("\n")
        if (r["isError"]?.jsonPrimitive?.booleanOrNull == true) throw RhException(text.ifBlank { "Tool failed" })
        return text
    }
}
