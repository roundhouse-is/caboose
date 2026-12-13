package app.caboose.mem

import app.caboose.net.Http
import app.caboose.net.await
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

    private fun req(path: String) = Request.Builder().also { b ->
        try { b.url(base + path) } catch (e: IllegalArgumentException) { throw MemException(MemException.Kind.Unreachable, "Not a valid address.") }
    }.apply {
        if (key.isNotBlank()) { header("Authorization", "Bearer $key"); header("X-NMEM-API-Key", key) }
    }

    /** Threads carry chat text and can be large, so they get more time and are never sent on to a redirect target. */
    private val bulk = this.http.newBuilder().callTimeout(60, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).followRedirects(false).build()

    private suspend fun run(r: Request, http: OkHttpClient = this.http): String = withContext(Dispatchers.IO) {
        try {
            http.newCall(r).await().use { res ->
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

    /** Imports a thread or a part of one and returns how many messages Mem now holds. Mem skips messages it already has. */
    suspend fun importThread(p: ThreadPush): Long {
        val body = buildJsonObject {
            put("thread_id", p.threadId); put("title", p.title); put("source", "caboose")
            put("metadata", buildJsonObject { put("source_app", "caboose") })
            if (p.expected != null) { put("expected_message_count", p.expected); put("idempotency_key", p.retryKey) }
            put("messages", JsonArray(p.lines.map { l -> buildJsonObject {
                put("role", l.role); put("content", l.content); put("timestamp", MemSyncPlan.iso(l.at))
                put("metadata", buildJsonObject { put("external_id", l.externalId) })
            } }))
        }
        val r = req("/threads/import").header("X-Nmem-Space-Protocol", "exact-v1").post(body.toString().toRequestBody(json)).build()
        return MemParse.importCount(run(r, bulk)) ?: throw MemException(MemException.Kind.Failed, "Mem did not take the chat.")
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

    /** Import answers 200 even when it refused the thread, so the one result row must say it worked. */
    fun importCount(body: String): Long? {
        val o = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
        val row = (o["results"] as? JsonArray)?.singleOrNull() as? JsonObject ?: return null
        fun ok(x: JsonObject) = (x["success"] as? JsonPrimitive)?.booleanOrNull == true
        return if (ok(o) && ok(row)) (row["message_count"] as? JsonPrimitive)?.longOrNull else null
    }

    private val LINK = Regex("""\[([^\]]+)]\([^)\s]*\)""")
    private val REFERENCE = Regex("""^[\s\-*>]*(See|Refs?|Sources?):""", RegexOption.IGNORE_CASE)

    /** Up to [max] short lines for the card: markdown marks and blank lines are dropped, and so are headings while there is more to show. */
    fun cardLines(text: String, max: Int = 3): List<String> {
        val all = untitled(text).lines().filter { it.isNotBlank() }.map { it.replace(LINK, "$1") }
        // A line that only points at a memory says nothing here, where it cannot be opened.
        return all.filterNot { it.trim().startsWith("#") || REFERENCE.containsMatchIn(it) }.ifEmpty { all }.map { it.trim().trimStart('#', '-', '*', '>', ' ').replace("**", "").replace("`", "").trim() }.filter { it.length > 2 }.take(max).map { it.take(160) }
    }
    /** [text] without its first line when that is the title of the document and more follows. */
    fun untitled(text: String): String = text.trim().let { t ->
        val first = t.substringBefore('\n').trim()
        if ('\n' in t && (first.startsWith("# ") || first.startsWith("Working Memory", true))) t.substringAfter('\n').trim() else t
    }

    /** First sentence of [text], cut at 80 characters, for the decision title. */
    fun decisionTitle(text: String): String {
        val flat = text.trim().replace(Regex("\\s+"), " ")
        val first = Regex("^.*?[.!?](?=\\s|$)").find(flat)?.value ?: flat
        return first.take(80).trim()
    }
}
