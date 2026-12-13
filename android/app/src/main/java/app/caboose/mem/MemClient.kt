package app.caboose.mem

import app.caboose.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** [kind] decides the line the user reads. A message never carries the key, a header or a response body. */
class MemException(val kind: Kind, message: String) : Exception(message) {
    enum class Kind { Unreachable, KeyRefused, Failed }
}

data class MemHit(val id: String, val title: String, val content: String)

/**
 * Client for the Nowledge Mem REST API at the address the user set. The key goes out both as a bearer token and as
 * X-NMEM-API-Key, the two forms the server accepts, and nowhere else. Default space only: no space id is sent.
 */
class MemClient(
    baseUrl: String,
    private val key: String,
    http: OkHttpClient = Http.client,
) {
    private val base = baseUrl.trim().trimEnd('/')
    private val http = http.newBuilder().callTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
    private val json = "application/json".toMediaType()

    private fun req(path: String) = Request.Builder().url(base + path).apply {
        if (key.isNotBlank()) { header("Authorization", "Bearer $key"); header("X-NMEM-API-Key", key) }
    }

    private suspend fun run(r: Request): String = withContext(Dispatchers.IO) {
        try {
            http.newCall(r).execute().use { res ->
                when {
                    res.code == 401 || res.code == 403 -> throw MemException(MemException.Kind.KeyRefused, "Mem refused the key.")
                    !res.isSuccessful -> throw MemException(MemException.Kind.Failed, "Mem answered ${res.code}.")
                    else -> res.body?.string().orEmpty()
                }
            }
        } catch (e: MemException) { throw e
        } catch (e: IOException) { throw MemException(MemException.Kind.Unreachable, "Cannot reach Mem.")
        } catch (e: IllegalArgumentException) { throw MemException(MemException.Kind.Unreachable, "Not a valid address.") }
    }

    /** Health answers without a key on some setups, so Working Memory, which needs one, is read too. */
    suspend fun check() {
        run(req("/health").get().build())
        run(req("/agent/working-memory").get().build())
    }

    suspend fun workingMemory(): String? = MemParse.workingMemory(run(req("/agent/working-memory").get().build()))

    suspend fun search(query: String, limit: Int = 5): List<MemHit> {
        val body = buildJsonObject { put("query", query); put("limit", limit) }
        return MemParse.hits(run(req("/memories/search").post(body.toString().toRequestBody(json)).build()))
    }

    /** Writes one memory of type decision and returns its id, which the undo uses. */
    suspend fun saveDecision(title: String, content: String): String {
        val body = buildJsonObject {
            put("title", title); put("content", content); put("unit_type", "decision"); put("source", "caboose")
            put("labels", JsonArray(listOf(JsonPrimitive("caboose"))))
        }
        val out = run(req("/memories").post(body.toString().toRequestBody(json)).build())
        return MemParse.createdId(out) ?: ""
    }

    suspend fun save(content: String): String {
        val body = buildJsonObject { put("content", content); put("source", "caboose"); put("labels", JsonArray(listOf(JsonPrimitive("caboose")))) }
        return MemParse.createdId(run(req("/memories").post(body.toString().toRequestBody(json)).build())) ?: ""
    }

    suspend fun delete(id: String) { run(req("/memories/" + java.net.URLEncoder.encode(id, "UTF-8")).delete().build()) }
}

/** Reads Mem answers. Lenient on purpose: an unknown shape yields nothing rather than an error. */
object MemParse {
    private val textKeys = listOf("content", "briefing", "markdown", "text", "summary")

    fun workingMemory(body: String): String? {
        val root = runCatching { Json.parseToJsonElement(body) }.getOrNull() ?: return null
        if (root is JsonPrimitive) return root.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        fun dig(o: JsonObject, depth: Int): String? {
            textKeys.forEach { k -> (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }?.let { return it } }
            if (depth > 0) o.values.forEach { v -> (v as? JsonObject)?.let { dig(it, depth - 1)?.let { s -> return s } } }
            return null
        }
        return (root as? JsonObject)?.let { dig(it, 1) }
    }

    fun hits(body: String): List<MemHit> {
        val arr = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonArray ?: return emptyList()
        return arr.mapNotNull { e ->
            val m = (e as? JsonObject)?.get("memory") as? JsonObject ?: return@mapNotNull null
            val content = (m["content"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            if (content.isBlank()) return@mapNotNull null
            MemHit((m["id"] as? JsonPrimitive)?.contentOrNull.orEmpty(), (m["title"] as? JsonPrimitive)?.contentOrNull.orEmpty(), content)
        }
    }

    fun createdId(body: String): String? =
        ((runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject)?.get("memory") as? JsonObject)?.get("id")?.jsonPrimitive?.contentOrNull

    /** Up to [max] short lines for the card: markdown marks and blank lines are dropped. */
    fun cardLines(text: String, max: Int = 3): List<String> =
        text.lines().map { it.trim().trimStart('#', '-', '*', '>', ' ').trim() }.filter { it.length > 2 }.take(max).map { it.take(160) }

    /** First sentence of [text], cut at 80 characters, for the decision title. */
    fun decisionTitle(text: String): String {
        val flat = text.trim().replace(Regex("\\s+"), " ")
        val first = Regex("^.*?[.!?](?=\\s|$)").find(flat)?.value ?: flat
        return first.take(80).trim()
    }
}
