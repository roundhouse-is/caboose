package app.caboose.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.buffer
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class McpTool(val name: String, val description: String, val schema: JsonObject, val readOnly: Boolean = false, val destructive: Boolean = false, val title: String = "")

/** What a tool answer said: its text and the files of the pictures in it, as they came. */
class McpReply(val text: String, val pictures: List<ByteArray>)

/** One file of a served skill, as its listing promises it. */
data class McpFile(val uri: String, val digest: String, val size: Long)

/** A skill a server serves. [files] is null when the server makes them as asked and so promises no digest. */
data class McpSkill(val uri: String, val name: String, val description: String, val frontmatter: JsonObject, val files: List<McpFile>?)

/**
 * What one look at a server finds: the version it speaks (null when it wants a sign-in first), whether it wants one, and whether it
 * serves skills. [challenge] is the `WWW-Authenticate` of a 401, which says where its sign-in is.
 */
data class McpProbe(val version: String?, val signIn: Boolean, val skills: Boolean, val challenge: List<String> = emptyList())

/**
 * Minimal MCP client over Streamable HTTP (JSON or SSE replies). It speaks [MODERN], which has no session and carries the version
 * in every request, and falls back to [LEGACY] with its session for a server that does not know the newer one.
 */
class McpClient(
    private val url: String,
    private val token: String,
    private val auth: McpBearer? = null,
    private val http: okhttp3.OkHttpClient = Http.client,
    /** The version the server's saved entry says it spoke last time, blank when none. */
    private val speaks: String = "",
    /** Told the version when it differs from [speaks], to keep it with the saved entry. */
    private val heard: (suspend (String) -> Unit)? = null,
    /** True for temporary chats: sends ephemeral/no-log preference headers and applies [proxyUrl] when configured. */
    private val ephemeral: Boolean = false,
    private val proxyUrl: String = "",
) {
    /** The version this server speaks and what it offers, as [MODERN]'s `server/discover` said. [caps] is null when the version came from the saved entry. */
    private class Seen(val version: String, val caps: JsonObject?)
    @Volatile private var seen: Seen? = spoken[url] ?: speaks.takeIf { it == MODERN || it == LEGACY }?.let { Seen(it, null) }
    @Volatile private var told = speaks
    /** The `WWW-Authenticate` of the last 401 that no sign-in of ours could answer. */
    @Volatile var challenge: List<String> = emptyList()
        private set
    @Volatile private var session: String? = null
    private val ids = AtomicInteger(1)
    /** What the server said of itself when it was first asked: its `serverInfo` and `instructions`. Null before that. */
    @Volatile var said: JsonObject? = null
        private set
    @Volatile private var ready = false
    /** Calls from several chats share one session, so only one of them may open it. */
    private val opening = Mutex()
    /** Per tool: the header and the path of each argument that [MODERN] wants mirrored into a header. */
    private val mirrors = ConcurrentHashMap<String, List<Pair<String, List<String>>>>()

    private class Reply(val code: Int, val msg: JsonObject?, val text: String)

    private suspend fun post(body: JsonObject, version: String, heads: List<Pair<String, String>>, wantReply: Boolean): Reply {
        var rejected: String? = null
        // A 401 earns one refresh and one retry; a second 401 means the server will not take this sign-in.
        for (attempt in 0..1) {
            val signedIn = auth?.token(rejected)
            val key = if (signedIn != null) ServerKey("Authorization", "Bearer $signedIn") else ServerKey.of(token)
            if (key != null && !ServerKey.fits(key.value)) throw RhException(ServerKey.BAD)
            val rb = Request.Builder().also { b ->
                try { b.url(url) } catch (e: IllegalArgumentException) { throw RhException("The address of this service is not valid.") }
            }
                .header("Accept", "application/json, text/event-stream")
                .header("MCP-Protocol-Version", version)
                .header("User-Agent", app.caboose.agent.WebSearch.AGENT)
                .apply {
                    heads.forEach { (k, v) -> header(k, v) }
                    if (key != null) header(key.header, key.value)
                    if (version == LEGACY) session?.let { header("Mcp-Session-Id", it) }
                    PrivacyHeaders.applyTo(this, ephemeral = ephemeral, roundhouse = false)
                }
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            // OkHttp drops Authorization when a redirect leaves the host, but not a custom header, so a custom key follows no redirect.
            val custom = key != null && !key.header.equals("Authorization", true)
            val out = PrivacyHeaders.clientFor(http, proxyUrl, ephemeral).newBuilder().readTimeout(60, java.util.concurrent.TimeUnit.SECONDS).followRedirects(!custom).build().newCall(rb).whole { r ->
                if (r.code == 401) challenge = r.headers("WWW-Authenticate")
                if (r.code == 401 && auth != null && signedIn != null) {
                    if (attempt == 1) { auth.refused(); throw NeedsSignInException() }
                    rejected = signedIn
                    return@whole null
                }
                read(r, body, wantReply, version)
            }
            if (out != null) return out
        }
        throw NeedsSignInException()
    }

    private suspend fun read(r: okhttp3.Response, body: JsonObject, wantReply: Boolean, version: String): Reply {
        fun parse(t: String) = runCatching { Json.parseToJsonElement(t.trim()).jsonObject }.getOrNull()
        if (!r.isSuccessful) {
            r.sentOn(url, "connect that one")?.let { throw RhException("This service sends Caboose on to $it.", r.code) }
            val text = withContext(Dispatchers.IO) { r.peekBody(2_000).string() }
            return Reply(r.code, parse(text), text)
        }
        if (version == LEGACY) r.header("Mcp-Session-Id")?.let { session = it }
        if (!wantReply) return Reply(r.code, null, "")
        val ct = r.header("Content-Type").orEmpty()
        val want = body["id"]?.jsonPrimitive?.intOrNull
        val hit = withContext(Dispatchers.IO) {
            val src = bounded(r.body.source())
            if (!ct.contains("event-stream")) return@withContext parse(src.readUtf8())
            // Stops at the reply: a server may keep the stream open after it.
            var last: JsonObject? = null
            while (true) {
                val o = parse((src.readUtf8Line() ?: break).takeIf { it.startsWith("data:") }?.removePrefix("data:") ?: continue) ?: continue
                last = o
                if (o["id"]?.jsonPrimitive?.intOrNull == want) break
            }
            last
        } ?: throw RhException("This service sent no reply.")
        return Reply(r.code, hit, "")
    }

    /** An answer is held whole, so one that is larger than any picture it may bring ends here and not with the memory of the phone. */
    private fun bounded(from: okio.BufferedSource): okio.BufferedSource = object : okio.ForwardingSource(from) {
        private var had = 0L
        override fun read(sink: okio.Buffer, byteCount: Long): Long = super.read(sink, byteCount).also { if (it > 0) had += it; if (had > MAX_ANSWER) throw RhException("This service sent more than Caboose can read at once.") }
    }.buffer()

    private class SessionGone(val code: Int) : java.io.IOException()
    /** A JSON-RPC error of a [MODERN] server, with its [rpc] code. */
    private class Refused(message: String, code: Int, val rpc: Int) : RhException(message, code)

    private suspend fun rpc(method: String, params: JsonObject = buildJsonObject { }, name: String? = null, extra: List<Pair<String, String>> = emptyList()): JsonObject {
        val v = seen?.version ?: LEGACY
        val id = ids.getAndIncrement()
        val p = if (v == MODERN) JsonObject(params + ("_meta" to META)) else params
        val heads = if (v == MODERN) listOf("Mcp-Method" to method) + listOfNotNull(name?.let { "Mcp-Name" to header(it) }) + extra else emptyList()
        val r = post(buildJsonObject { put("jsonrpc", "2.0"); put("id", id); put("method", method); put("params", p) }, v, heads, true)
        val err = r.msg?.get("error") as? JsonObject
        val why = (err?.get("message") as? JsonPrimitive)?.contentOrNull
        val rpc = (err?.get("code") as? JsonPrimitive)?.intOrNull
        if (r.code !in 200..299) {
            // 404 is the rule for a session the server no longer knows. Some servers say it with a 400.
            if (v == LEGACY && session != null && (r.code == 404 || r.code == 400 && r.text.contains("session", true))) throw SessionGone(r.code)
            if (v == MODERN && rpc != null) throw Refused(why ?: "This service answered with an error (${r.code}).", r.code, rpc)
            // The words are the app's own.
            throw RhException("This service answered with an error (${r.code}).", r.code, "")
        }
        val o = r.msg ?: throw RhException("This service sent no reply.")
        if (err != null) {
            if (v == MODERN && rpc != null) throw Refused(why ?: "This service gave an error without a reason.", 0, rpc)
            throw RhException(why ?: "This service gave an error without a reason.")
        }
        val result = o["result"] as? JsonObject ?: buildJsonObject { }
        // The app offers the server nothing to ask back with, so a server that still asks cannot be answered.
        if ((result["resultType"] as? JsonPrimitive)?.contentOrNull == "input_required") throw RhException("This service asks for more than Caboose can give it.")
        return result
    }

    /**
     * Runs [block] once the server is known. A server that restarted has lost a [LEGACY] session, so it gets a new one and the request
     * once more; a server that no longer takes the version it spoke, or that fails on the version its saved entry gave, is asked
     * again what it speaks.
     */
    private suspend fun <T> steady(block: suspend () -> T): T {
        var mine: String? = null; var was: Seen? = null
        try { open(); mine = session; was = seen; return block() }
        catch (e: SessionGone) { opening.withLock { if (session == mine) { session = null; ready = false } } }
        catch (e: Refused) { if (e.rpc != UNSUPPORTED && was?.caps != null) throw e; again(was) }
        catch (e: RhException) { val w = was ?: seen; if (e.code == 401 || w == null || w.caps != null) throw e; again(w) }
        try { open(); return block() } catch (e: SessionGone) { throw RhException("This service answered with an error (${e.code}).", e.code) }
    }

    private suspend fun again(was: Seen?) = opening.withLock { if (seen === was) { seen = null; ready = false; session = null; spoken.remove(url) } }

    private suspend fun open() = opening.withLock {
        if (seen == null) learn(discover())
        if (seen?.version != LEGACY || ready) return@withLock
        said = rpc("initialize", buildJsonObject {
            put("protocolVersion", LEGACY)
            put("capabilities", buildJsonObject { })
            put("clientInfo", INFO)
        })
        val r = post(buildJsonObject { put("jsonrpc", "2.0"); put("method", "notifications/initialized") }, LEGACY, emptyList(), false)
        if (r.code !in 200..299) throw RhException("This service answered with an error (${r.code}).", r.code)
        ready = true
    }

    private suspend fun learn(s: Seen) {
        seen = s; spoken[url] = s
        if (s.version != told) { told = s.version; heard?.invoke(s.version) }
    }

    /** Asks in [MODERN] what the server speaks. A server that does not understand the question speaks [LEGACY]. */
    private suspend fun discover(): Seen {
        val body = buildJsonObject { put("jsonrpc", "2.0"); put("id", ids.getAndIncrement()); put("method", "server/discover"); put("params", buildJsonObject { put("_meta", META) }) }
        val r = post(body, MODERN, listOf("Mcp-Method" to "server/discover"), true)
        // Only an answer or a refusal tells the version; a redirect not followed, a ban or a fault says nothing about it.
        if (r.code == 401 || r.code == 403 || r.code !in 200..299 && r.code !in 400..499) throw RhException("This service answered with an error (${r.code}).", r.code)
        val v = era(r.code, r.msg) ?: throw RhException(NEWER)
        if (v == MODERN) said = r.msg?.get("result") as? JsonObject
        val caps = ((r.msg?.get("result") as? JsonObject)?.get("capabilities") as? JsonObject).takeIf { v == MODERN }
        return Seen(v, caps ?: buildJsonObject { })
    }

    suspend fun tools(): List<McpTool> {
        val all = mutableListOf<JsonElement>()
        var next: String? = null; val cursors = mutableSetOf<String>()
        do {
            val r = steady { rpc("tools/list", buildJsonObject { next?.let { put("cursor", it) } }) }
            r["tools"]?.jsonArray?.let { all.addAll(it) }
            next = r["nextCursor"]?.jsonPrimitive?.contentOrNull?.ifEmpty { null }
        } while (next != null && cursors.add(next) && cursors.size < MAX_PAGES)
        val modern = seen?.version == MODERN
        return all.mapNotNull {
            val o = it.jsonObject
            val name = o["name"]!!.jsonPrimitive.content
            val schema = o["inputSchema"]?.jsonObject ?: buildJsonObject { put("type", "object") }
            if (modern) mirrors[name] = mirrored(schema) ?: return@mapNotNull null
            McpTool(
                name,
                o["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                schema,
                readOnly = o["annotations"]?.jsonObject?.get("readOnlyHint")?.jsonPrimitive?.booleanOrNull == true,
                destructive = o["annotations"]?.jsonObject?.get("destructiveHint")?.jsonPrimitive?.booleanOrNull == true,
                title = listOf(o["title"], (o["annotations"] as? JsonObject)?.get("title")).firstNotNullOfOrNull { t -> (t as? JsonPrimitive)?.contentOrNull?.ifBlank { null } }.orEmpty(),
            )
        }
    }

    suspend fun call(name: String, args: JsonObject): String = callWithPictures(name, args).text

    /**
     * Runs [name]. A picture of the answer is in [McpReply.pictures]. One that cannot be kept is left out and the text says why.
     */
    suspend fun callWithPictures(name: String, args: JsonObject): McpReply {
        val ask = suspend { rpc("tools/call", buildJsonObject { put("name", name); put("arguments", args) }, name, params(name, args)) }
        val r = steady {
            // A server that wants a header the tool list did not name has a newer list.
            try { ask() } catch (e: Refused) { if (e.rpc != MISMATCH) throw e; tools(); ask() }
        }
        val lines = mutableListOf<String>()
        val pictures = mutableListOf<ByteArray>()
        for (c in r["content"]?.jsonArray.orEmpty()) {
            val o = c.jsonObject
            when (o["type"]?.jsonPrimitive?.contentOrNull) {
                "text" -> lines += o["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                "image" -> {
                    val mime = o["mimeType"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase().orEmpty()
                    val data = o["data"]?.jsonPrimitive?.contentOrNull
                    if (!mime.startsWith("image/")) { lines += NOT_PICTURE; continue }
                    if (data.isNullOrEmpty()) { lines += BAD_PICTURE; continue }
                    // Check the encoded length first so a large answer is not decoded only to be dropped.
                    if (data.length.toLong() * 3 / 4 > app.caboose.documents.WebPicture.MAX_BYTES + 3) { lines += TOO_LARGE; continue }
                    val bytes = runCatching { java.util.Base64.getDecoder().decode(data) }.getOrNull()
                    if (bytes == null || bytes.isEmpty()) { lines += BAD_PICTURE; continue }
                    if (bytes.size.toLong() > app.caboose.documents.WebPicture.MAX_BYTES) { lines += TOO_LARGE; continue }
                    if (pictures.size >= app.caboose.agent.Tiles.MAX) { lines += TOO_MANY; continue }
                    pictures += bytes
                }
                else -> lines += "[${o["type"]?.jsonPrimitive?.contentOrNull}]"
            }
        }
        val text = lines.joinToString("\n")
        if (r["isError"]?.jsonPrimitive?.booleanOrNull == true) throw RhException(text.ifBlank { "Tool failed" })
        return McpReply(text, pictures)
    }

    private fun params(tool: String, args: JsonObject) = mirrors[tool].orEmpty().mapNotNull { (h, path) ->
        val v = path.fold(args as JsonElement?) { at, k -> (at as? JsonObject)?.get(k) } as? JsonPrimitive
        if (v == null || v is JsonNull) null else "Mcp-Param-$h" to header(v.content)
    }

    private fun skillsOffered() = seen?.version == MODERN && (seen?.caps?.get("extensions") as? JsonObject)?.containsKey(SKILLS) == true

    /** Opens, and asks what a [MODERN] server offers when only its saved entry said what it speaks. */
    private suspend fun offers() {
        open()
        if (seen?.version == MODERN && seen?.caps == null) opening.withLock { if (seen?.caps == null) learn(discover()) }
    }

    /** The skills the server lists, every page. Empty for a server that serves none. */
    suspend fun skills(): List<McpSkill> {
        offers()
        if (!skillsOffered()) return emptyList()
        val all = mutableListOf<McpSkill>()
        var next: String? = null; val cursors = mutableSetOf<String>()
        do {
            val r = steady { rpc("skills/list", buildJsonObject { next?.let { put("cursor", it) } }) }
            (r["skills"] as? JsonArray)?.mapNotNullTo(all) { skill(it as? JsonObject) }
            next = (r["nextCursor"] as? JsonPrimitive)?.contentOrNull?.ifEmpty { null }
        } while (next != null && cursors.add(next) && cursors.size < MAX_PAGES)
        return all
    }

    /** One skill by its URI, also one the list leaves out. */
    suspend fun skill(uri: String): McpSkill {
        offers()
        if (!skillsOffered()) throw RhException("This service serves no skills.")
        return skill(steady { rpc("skills/get", buildJsonObject { put("uri", uri) }) }["skill"] as? JsonObject) ?: throw RhException("This service sent a skill Caboose cannot read.")
    }

    /** The bytes of one file of a skill, only when they are what the listing promised. */
    suspend fun file(f: McpFile): ByteArray {
        val r = steady { rpc("resources/read", buildJsonObject { put("uri", f.uri) }, f.uri) }
        val c = (r["contents"] as? JsonArray)?.firstOrNull { ((it as? JsonObject)?.get("uri") as? JsonPrimitive)?.contentOrNull == f.uri } as? JsonObject
            ?: throw RhException("This service did not send the file.")
        val bytes = (c["text"] as? JsonPrimitive)?.contentOrNull?.toByteArray()
            ?: (c["blob"] as? JsonPrimitive)?.contentOrNull?.let { runCatching { java.util.Base64.getDecoder().decode(it) }.getOrNull() }
            ?: throw RhException("This service sent a file Caboose cannot read.")
        if (!matches(f, bytes)) throw RhException("This file is not what the service listed. Ask for the skill again.")
        return bytes
    }

    /** One look at the server, for setting it up. It lists the tools and calls none. */
    suspend fun probe(): McpProbe = try {
        offers()
        tools()
        McpProbe(seen?.version, false, skillsOffered())
    } catch (e: RhException) {
        if (e.code != 401) throw e
        McpProbe(seen?.version, true, skillsOffered(), challenge)
    }

    companion object {
        const val MODERN = "2026-07-28"
        const val LEGACY = "2025-03-26"
        private const val MAX_PAGES = 50
        /** Room for the largest picture in Base64, and for others beside it. */
        const val MAX_ANSWER = 24_000_000L
        private const val NOT_PICTURE = "[A picture came from the service but it is not a picture.]"
        const val BAD_PICTURE = "[A picture came from the service but it cannot be kept.]"
        private const val TOO_LARGE = "[A picture came from the service but it is too large to keep.]"
        private const val TOO_MANY = "[A picture came from the service but it was left out.]"
        private const val SKILLS = "io.modelcontextprotocol/skills"
        private const val MISMATCH = -32020
        private const val UNSUPPORTED = -32022
        /** What a server that speaks only a newer version than this app is told with. */
        const val NEWER = "This service speaks a newer kind of MCP than Caboose knows."
        /** The older versions a server may name: each still opens with `initialize`, which [LEGACY] does. */
        private val OLDER = setOf("2024-11-05", "2025-03-26", "2025-06-18", "2025-11-25")
        private val INFO = buildJsonObject { put("name", "caboose"); put("version", "0.1") }
        private val META = buildJsonObject {
            put("io.modelcontextprotocol/protocolVersion", MODERN)
            put("io.modelcontextprotocol/clientInfo", INFO)
            put("io.modelcontextprotocol/clientCapabilities", buildJsonObject { })
        }
        /** What each server address speaks, so a client made again does not ask again while the app runs. A saved server also keeps it in its entry. */
        private val spoken = ConcurrentHashMap<String, Seen>()

        /**
         * The version a server speaks, from its answer to a [MODERN] `server/discover`. Any answer that is not a [MODERN] one means
         * [LEGACY]; null means a newer server that names no version this app speaks.
         */
        internal fun era(code: Int, msg: JsonObject?): String? {
            val result = msg?.get("result") as? JsonObject
            if (code in 200..299 && result != null) {
                val versions = (result["supportedVersions"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: return LEGACY
                return if (MODERN in versions) MODERN else if (versions.any { it in OLDER }) LEGACY else null
            }
            val err = msg?.get("error") as? JsonObject ?: return LEGACY
            val rpc = (err["code"] as? JsonPrimitive)?.intOrNull ?: return LEGACY
            // The specification keeps -32020 to -32099 for its own errors, so only a newer server answers with one.
            if (rpc !in -32099..-32020) return LEGACY
            if (rpc != UNSUPPORTED) return MODERN
            val versions = ((err["data"] as? JsonObject)?.get("supported") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            return if (MODERN in versions) MODERN else if (versions.any { it in OLDER }) LEGACY else null
        }

        /** A value as an HTTP header carries it: as it is when it is plain visible ASCII, else as UTF-8 in Base64. */
        internal fun header(v: String): String {
            if (v.isEmpty()) return v
            val plain = v.all { it == ' ' || it == '\t' || it in '!'..'~' } && v.first() !in " \t" && v.last() !in " \t" &&
                !(v.startsWith("=?base64?") && v.endsWith("?="))
            return if (plain) v else "=?base64?" + java.util.Base64.getEncoder().encodeToString(v.toByteArray()) + "?="
        }

        private val TOKEN = Regex("^[!#$%&'*+.^_`|~0-9A-Za-z-]+$")

        /**
         * The arguments of a tool to mirror into headers, as (header, path). Null when an `x-mcp-header` breaks a rule of the
         * specification, which then wants the tool left out.
         */
        internal fun mirrored(schema: JsonObject): List<Pair<String, List<String>>>? {
            val out = mutableListOf<Pair<String, List<String>>>()
            fun walk(node: JsonElement, path: List<String>?): Boolean = when (node) {
                is JsonArray -> node.all { walk(it, null) }
                is JsonObject -> {
                    val mark = node["x-mcp-header"]
                    val fine = mark == null || run {
                        val h = (mark as? JsonPrimitive)?.takeIf { it.isString }?.content
                        val type = (node["type"] as? JsonPrimitive)?.contentOrNull
                        if (h == null || path.isNullOrEmpty() || !TOKEN.matches(h) || type !in setOf("string", "integer", "boolean") || out.any { it.first.equals(h, true) }) false
                        else { out += h to path; true }
                    }
                    // Only a chain of `properties` reaches an argument; a mark under anything else breaks the tool.
                    fine && node.all { (k, v) -> if (k == "properties" && v is JsonObject) v.all { (p, s) -> walk(s, path?.plus(p)) } else walk(v, null) }
                }
                else -> true
            }
            return if (walk(schema, emptyList())) out else null
        }

        /** Whether [bytes] are the file the listing promised: its size and its SHA-256. */
        internal fun matches(f: McpFile, bytes: ByteArray): Boolean {
            if (bytes.size.toLong() != f.size) return false
            val hex = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            return MessageDigest.isEqual("sha256:$hex".toByteArray(), f.digest.toByteArray())
        }

        /** One entry of `skills/list` or `skills/get`. Null for an entry the extension says no host may load. */
        internal fun skill(o: JsonObject?): McpSkill? {
            o ?: return null
            val uri = (o["uri"] as? JsonPrimitive)?.contentOrNull ?: return null
            val front = o["frontmatter"] as? JsonObject ?: return null
            val files = when (val r = o["resources"]) {
                is JsonArray -> r.map { e ->
                    val f = e as? JsonObject ?: return null
                    McpFile(
                        (f["uri"] as? JsonPrimitive)?.contentOrNull ?: return null,
                        (f["digest"] as? JsonPrimitive)?.contentOrNull ?: return null,
                        (f["size"] as? JsonPrimitive)?.longOrNull ?: return null,
                    )
                }
                is JsonPrimitive -> if (r.contentOrNull == "dynamic") null else return null
                else -> return null
            }
            fun str(k: String) = (front[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
            return McpSkill(uri, str("name"), str("description"), front, files)
        }
    }
}
