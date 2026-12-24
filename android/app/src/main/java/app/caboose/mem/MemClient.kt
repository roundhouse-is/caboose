package app.caboose.mem

import app.caboose.data.Opened
import app.caboose.data.words
import app.caboose.net.Http
import app.caboose.net.ServerKey
import app.caboose.net.await
import app.caboose.net.elsewhere
import app.caboose.net.sameHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** [kind] decides the line the user reads. [lost] means that the request went out and only its answer is missing. A message never carries the key, a header or a response body. */
class MemException(val kind: Kind, message: String, val code: Int = 0, val lost: Boolean = false) : Exception(message) {
    enum class Kind { Unreachable, KeyRefused, Failed }
    /** True when no other request would do better now. */
    val stops get() = kind != Kind.Failed || code == 403
    /** What a chat says about it. */
    val shown get() = when (kind) { Kind.KeyRefused -> "Mem refused the key."; Kind.Unreachable -> "Mem did not answer."; Kind.Failed -> message.orEmpty() }
    companion object {
        const val UNSAVED = "Mem gave no sign that it saved this. Look there before you try again."
        /** What Mem said no with. Only a 401 is about the key. [to]: the address it sends to, see [elsewhere]. */
        fun of(code: Int, to: String? = null) = when {
            to != null -> MemException(Kind.Failed, "Mem sends Caboose on to $to. If that is its address now, enter it in Settings.", code)
            code == 401 -> MemException(Kind.KeyRefused, "Mem refused the key.")
            code == 403 -> MemException(Kind.Failed, "Mem does not allow this.", code)
            code >= 500 -> MemException(Kind.Failed, "Mem has a fault ($code).", code)
            else -> MemException(Kind.Failed, "Mem answered $code.", code)
        }
    }
}

data class MemHit(val id: String, val title: String, val content: String)

/**
 * Client for the Nowledge Mem REST API at the address the user set. The key goes out both as a bearer token and as
 * X-NMEM-API-Key, the two forms the server accepts, and nowhere else. A blank [space] is not sent, so the default one applies.
 */
class MemClient(
    baseUrl: String,
    private val key: String,
    private val space: String = "",
    http: OkHttpClient = Http.client,
    /** Why [key] is blank although there is one. Mem is not asked without it then. */
    private val shut: Opened? = null,
) {
    private val base = baseUrl.trim().trimEnd('/')
    private val http = http.newBuilder().callTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).apply { if (key.isNotBlank()) sameHost() }.build()
    private val json = "application/json".toMediaType()

    private fun req(path: String) = Request.Builder().also { b ->
        try { b.url(base + path) } catch (e: IllegalArgumentException) { throw MemException(MemException.Kind.Unreachable, "Not a valid address.") }
    }.apply {
        if (key.isEmpty()) shut.words("key for Nowledge Mem", "Paste it again.")?.let { throw MemException(if (shut == Opened.Gone) MemException.Kind.KeyRefused else MemException.Kind.Unreachable, it) }
        if (!ServerKey.fits(key)) throw MemException(MemException.Kind.KeyRefused, ServerKey.BAD)
        if (key.isNotBlank()) { header("Authorization", "Bearer $key"); header("X-NMEM-API-Key", key) }
    }

    /** Threads carry chat text and can be large, so they get more time and are never sent on to a redirect target. */
    private val bulk = this.http.newBuilder().callTimeout(60, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).followRedirects(false).build()

    private suspend fun run(r: Request, http: OkHttpClient = this.http): String = withContext(Dispatchers.IO) {
        try {
            http.newCall(r).await().use { res ->
                if (res.isSuccessful) res.body.string() else throw MemException.of(res.code, res.elsewhere(base))
            }
        } catch (e: MemException) { throw e
        } catch (e: IOException) { throw MemException(MemException.Kind.Unreachable, "Cannot reach Mem.", lost = !(e is ConnectException || e is UnknownHostException || e is NoRouteToHostException || e.message.orEmpty().startsWith("failed to connect", true)))
        } catch (e: IllegalArgumentException) { throw MemException(MemException.Kind.Unreachable, "Not a valid address.") }
    }

    /** Health answers without a key on some setups, so Working Memory, which needs one, is read too. */
    suspend fun check() {
        run(req("/health").get().build())
        readWorkingMemory()
    }

    private suspend fun readWorkingMemory() = run(req("/agent/working-memory" + if (space.isEmpty()) "" else "?space_id=" + enc(space)).get().build())

    suspend fun workingMemory(): String? = MemParse.workingMemory(readWorkingMemory())

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
    private fun JsonObjectBuilder.space(id: String = space) { if (id.isNotEmpty()) put("space_id", id) }

    /** The spaces of this Mem. A server without the call, or with another answer, has no list. */
    suspend fun spaces(): SpaceList = try { MemParse.spaces(run(req("/spaces").get().build()))?.let { SpaceList.Known(it) } ?: SpaceList.None } catch (e: MemException) {
        if (e.code in setOf(404, 405, 501)) SpaceList.None else SpaceList.Unknown
    }

    suspend fun search(query: String, limit: Int = 5): List<MemHit> {
        val body = buildJsonObject { put("query", query); put("limit", limit); space() }
        return MemParse.hits(run(req("/memories/search").post(body.toString().toRequestBody(json)).build()))
    }

    /** Writes one memory of type decision and returns its id, which the undo uses. */
    suspend fun saveDecision(title: String, content: String): String {
        val body = buildJsonObject {
            put("title", title); put("content", content); put("unit_type", "decision"); put("source", "caboose")
            put("labels", JsonArray(listOf(JsonPrimitive("caboose")))); space()
        }
        return create(body)
    }
    /** Without an id nothing says that the memory is there. */
    private suspend fun create(body: JsonObject): String = MemParse.createdId(run(req("/memories").post(body.toString().toRequestBody(json)).build()))?.ifBlank { null }
        ?: throw MemException(MemException.Kind.Failed, MemException.UNSAVED)

    suspend fun save(content: String): String {
        val body = buildJsonObject { put("content", content); put("source", "caboose"); put("labels", JsonArray(listOf(JsonPrimitive("caboose")))); space() }
        return create(body)
    }

    /** Imports a thread or a part of one and returns how many messages Mem now holds. Mem skips messages it already has. */
    suspend fun importThread(p: ThreadPush): Long {
        val body = buildJsonObject {
            put("thread_id", p.threadId); put("title", p.title); put("source", "caboose"); space(p.space)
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

    // An id is enough for these two. Naming a space would only make Mem refuse a memory that is in another one.

    /** One memory by its id, for a link in the text of Mem. */
    suspend fun memory(id: String): MemHit? = MemParse.memory(run(req("/memories/" + enc(id)).get().build()))

    suspend fun delete(id: String) { run(req("/memories/" + enc(id)).delete().build()) }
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
        return arr.mapNotNull { e -> ((e as? JsonObject)?.get("memory") as? JsonObject)?.let(::hit) }
    }

    /** Null when the answer is no list of spaces. An entry without an id or a name cannot be chosen. */
    fun spaces(body: String): List<MemSpace>? {
        val arr = (runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject)?.get("spaces") as? JsonArray ?: return null
        return arr.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            fun text(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
            val others = (o["aliases"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull } + text("key")
            MemSpace(text("id"), text("name"), others.filter { it.isNotBlank() }).takeIf { it.id.isNotEmpty() && it.name.isNotEmpty() }
        }
    }

    fun memory(body: String): MemHit? = (runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject)?.let(::hit)

    private fun hit(m: JsonObject): MemHit? {
        fun text(k: String) = (m[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        return if (text("content").isBlank()) null else MemHit(text("id"), text("title"), text("content"))
    }

    fun createdId(body: String): String? =
        ((runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject)?.get("memory") as? JsonObject)?.get("id")?.let { it as? JsonPrimitive }?.contentOrNull

    /** Import answers 200 even when it refused the thread, so the one result row must say it worked. */
    fun importCount(body: String): Long? {
        val o = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
        val row = (o["results"] as? JsonArray)?.singleOrNull() as? JsonObject ?: return null
        fun ok(x: JsonObject) = (x["success"] as? JsonPrimitive)?.booleanOrNull == true
        return if (ok(o) && ok(row)) (row["message_count"] as? JsonPrimitive)?.longOrNull else null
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
