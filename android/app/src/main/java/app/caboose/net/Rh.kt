package app.caboose.net

import app.caboose.agent.Catalog
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

val Json = Json { ignoreUnknownKeys = true; encodeDefaults = true; isLenient = true }

class RhException(message: String, val code: Int = 0) : IOException(message)

/** The gateway could not be reached and nothing of an answer came back, so it is safe to send the request again later. [server] is its id. */
class Unreachable(cause: IOException, name: String = "the server", val server: String = "") : IOException("Cannot reach $name.", cause)

/** The answer stopped before its end. What came of it was passed on. */
class CutOff(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Set on a request once it has a connection. */
private class Connected { @Volatile var yes = false }

@Serializable
data class RhModel(
    val id: String, val modality: String, val name: String, val alias: Boolean,
    /** Usable prompt window in tokens, 0 when the gateway does not say. */
    val ctx: Int = 0,
    /** true / false when the model lists its parameters, null for aliases that do not. */
    val tools: Boolean? = null,
    val vision: Boolean = false,
    val local: Boolean? = null,
    val reasoning: Boolean = false,
    /** An alias that fans out to a pool of models; its caps are the gateway's promise, not a fact about one model. */
    val pool: Boolean = false,
    /** The gateway flags it as a decision model (System One wire), not a chat model. */
    val decision: Boolean = false,
    /** An image model that takes a seed, so several takes of one prompt are sure to differ. */
    val seed: Boolean = false,
)

/** What one look at an address found. */
sealed interface Checked {
    data class Listed(val list: SavedList) : Checked
    /** It answers, but has no model list. */
    data object NoList : Checked
    data object Empty : Checked
    data object Refused : Checked
    data object NeedsKey : Checked
    data object NotAServer : Checked
    /** A server that is there and has a fault of its own. */
    data class Trouble(val code: Int) : Checked
    data object NoAnswer : Checked
    data object NoName : Checked
    data object BadAddress : Checked
}

sealed interface ChatEvent {
    data class Delta(val text: String) : ChatEvent
    data class Reasoning(val text: String) : ChatEvent
    data class Calls(val calls: List<ToolCall>) : ChatEvent
    data class Done(val finish: String?, val model: String?) : ChatEvent
    /** Prompt size, how much of it the engine served from its prefix cache, and tokens generated. */
    data class Usage(val prompt: Int, val cached: Int, val completion: Int) : ChatEvent
}
data class ToolCall(val id: String, val name: String, val args: String)

/** Parses a gateway `/v1/models` body. Pure, so the payload shape can be pinned by a fixture. */
fun parseModels(body: String): List<RhModel> = parseList(body)?.models ?: throw RhException("That is not a model list.")

/** The same, with how much the list says. Null when the body is no model list, as when a web page answers. */
fun parseList(body: String): SavedList? {
    val data = (runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject)?.get("data") as? JsonArray ?: return null
    val rows = data.mapNotNull { it as? JsonObject }
    val models = rows.mapNotNull(::parseModel)
    if (models.isEmpty() && data.isNotEmpty()) return null
    return SavedList(models, if (models.isNotEmpty() && rows.none { it.text("modality") != null }) ListState.Names else ListState.Full,
        roundhouse = rows.isEmpty() || rows.any { it["roundhouse"] is JsonObject || it.text("owned_by").orEmpty().startsWith("roundhouse") })
}

private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
private fun JsonObject.texts(k: String) = (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

private fun parseModel(o: JsonObject): RhModel? {
    val id = o.text("id") ?: return null
    val params = o.texts("supported_parameters")
    val rhx = o["roundhouse"] as? JsonObject
    val decision = ((rhx?.get("caps") as? JsonObject)?.get("decision") as? JsonPrimitive)?.booleanOrNull == true
    return RhModel(
        id = id,
        // A decision model that states no kind is not a chat model. One that is also listed as text stays one.
        modality = o.text("modality") ?: if (decision) ModelJob.Decisions.kind else "text",
        name = o.text("name") ?: id,
        alias = o.text("owned_by") == "roundhouse-alias",
        // A pool alias reports its largest member; what every member can take is context_min.
        ctx = rhx?.int("context_min") ?: o.int("context_length") ?: o.int("context_window") ?: 0,
        pool = (rhx?.get("target") as? JsonObject)?.text("kind") == "pool",
        // An alias that lists only encoding_format says nothing about tools: unknown, not no.
        tools = when { params == null || params.all { it == "encoding_format" } -> null; else -> "tools" in params },
        vision = "image" in (o["architecture"] as? JsonObject)?.texts("input_modalities").orEmpty(),
        local = rhx?.text("runs")?.let { it == "local" },
        reasoning = o["reasoning"] != null,
        decision = decision,
        seed = params?.contains("seed") == true,
    )
}

object Http {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        // A network interceptor runs only once there is a connection to write to.
        .addNetworkInterceptor { c -> c.request().tag(Connected::class.java)?.yes = true; c.proceed(c.request()) }
        .build()

    /** Never reuses a connection, so it tells whether the gateway can be reached now. */
    val fresh: OkHttpClient = client.newBuilder().connectionPool(ConnectionPool(0, 1, TimeUnit.MILLISECONDS))
        .connectTimeout(5, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS).build()
}

suspend fun Call.await(): Response = suspendCancellableCoroutine { c ->
    c.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (!c.isCancelled) c.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) { c.resume(response) { _, r, _ -> Http.client.dispatcher.executorService.execute { r.close() } } }
    })
}

/**
 * `use` for an answer. Closing one that was not read to its end reads the rest from the network, and Android ends the app when that
 * happens on the main thread. So it is closed on another one, also after a stop.
 */
suspend inline fun <T> Response.reading(read: (Response) -> T): T =
    try { read(this) } finally { withContext(NonCancellable + Dispatchers.IO) { runCatching { close() } } }

/**
 * Sends the call and reads its answer in [read]. A stop ends both: a read blocks its thread, so only ending the call gets it out.
 * [await] alone covers the wait for the first byte and nothing after it.
 */
suspend fun <T> Call.whole(read: suspend (Response) -> T): T = coroutineScope {
    val done = AtomicBoolean(false)
    val guard = launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { if (!done.get()) cancel() } }
    try { await().reading { read(it) } }
    catch (e: IOException) { currentCoroutineContext().ensureActive(); throw e }
    finally { done.set(true); guard.cancel() }
}

/** Client for one server, a Roundhouse gateway or another with OpenAI-compatible paths. [label] names it in errors, and is blank while there is only one. */
class Rh(private val sv: ModelServer, label: String = "", private val quietMs: Long = 5_000) {
    /** The server that does [job]. Work that names no job is chat work. */
    constructor(s: Settings, job: ModelJob = ModelJob.Chat, quietMs: Long = 5_000) : this(s.of(job), s.label(job), quietMs)

    private val base get() = sv.url.trimEnd('/')
    private val named = label.isNotBlank()
    private val the = label.ifBlank { "the server" }
    private val The = label.ifBlank { "The server" }
    private fun unreachable(e: IOException) = Unreachable(e, the, sv.id)

    private fun req(job: ModelJob) = req(sv.path(job))
    private fun req(path: String) = Request.Builder().also { b ->
        if (sv.needsKey) throw RhException((if (named) The else "Your server") + " needs its key. Enter it in Settings.", 401)
        try { b.url("$base$path") } catch (e: IllegalArgumentException) { throw RhException(if (named) "The address of $the is not valid. Check it in Settings." else "The server address is not valid. Check it in Settings.") }
        if (sv.key.isNotBlank()) b.header("Authorization", "Bearer ${sv.key}")
    }.own("intent", "interactive")

    /** A header only a Roundhouse reads. Left out once the list showed that this is another kind of server. */
    private fun Request.Builder.own(name: String, value: String) =
        if (Catalog.lists.value[sv.id]?.roundhouse == false) this else header("x-roundhouse-$name", value)

    /** For the calls that are not streamed: what never got a connection reads the same for all of them. */
    private suspend fun <T> send(client: OkHttpClient, rq: Request.Builder, read: suspend (Response) -> T): T {
        val conn = Connected()
        return try { client.newCall(rq.tag(Connected::class.java, conn).build()).whole(read) } catch (e: IOException) { throw if (conn.yes) e else unreachable(e) }
    }

    private suspend fun fail(r: Response): Nothing {
        val body = withContext(Dispatchers.IO) { r.body?.string().orEmpty() }
        val msg = runCatching { Json.parseToJsonElement(body).jsonObject["error"]?.let(::errorText) }.getOrNull() ?: body.take(200)
        throw refusal(r.code, msg)
    }

    private fun errorText(e: JsonElement): String = (e as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull ?: (e as? JsonPrimitive)?.contentOrNull ?: e.toString()

    private fun refusal(code: Int, msg: String) = RhException(when (code) {
        401, 403 -> "$The refused this key. Check it in Settings."
        404 -> if (named) "That model or path is not on $the." else "That model or path is not on this server."
        429 -> "Rate limit or budget reached for this key."
        else -> msg.ifBlank { if (code > 0) (if (named) "$the error $code" else "Server error $code") else "$The reported an error." }
    }, code)

    suspend fun models(): List<RhModel> {
        val r = Http.fresh.newCall(req("/v1/models").get().build()).await()
        r.reading {
            if (!it.isSuccessful) fail(it)
            return parseModels(withContext(Dispatchers.IO) { it.body!!.string() })
        }
    }

    /** Asks for the model list on a new connection and says what came back. It throws only when it is cancelled. */
    suspend fun look(): Checked = try {
        Http.fresh.newCall(req("/v1/models").get().build()).await().reading { r ->
            when {
                r.code == 401 || r.code == 403 -> if (sv.key.isBlank()) Checked.NeedsKey else Checked.Refused
                r.code == 404 || r.code == 405 -> Checked.NoList
                !r.isSuccessful -> Checked.Trouble(r.code)
                else -> parseList(withContext(Dispatchers.IO) { r.body!!.string() })?.let { if (it.models.isEmpty()) Checked.Empty else Checked.Listed(it) } ?: Checked.NotAServer
            }
        }
    } catch (e: CancellationException) { throw e
    } catch (e: java.net.UnknownHostException) { Checked.NoName
    } catch (e: RhException) { Checked.BadAddress
    } catch (e: Exception) { currentCoroutineContext().ensureActive(); Checked.NoAnswer }

    /**
     * The smallest real request of [job], sent only when a person asks for it. Null when it worked, else why not. An image costs one picture.
     */
    suspend fun test(job: ModelJob, model: String, voice: String = ""): String? = try {
        when (job) {
            ModelJob.Chat -> test(model)
            ModelJob.Images -> if (image(model, "A red circle on a white background").isEmpty()) "Its answer held no picture." else null
            // Half a second of silence. Any transcript will do, also an empty one.
            ModelJob.Stt -> { transcribe(app.caboose.audio.AudioStore.wav(ByteArray(16_000), 16_000), model); null }
            ModelJob.Tts -> if (speech("OK", model, voice).first.isEmpty()) "Its answer held no sound." else null
            ModelJob.Decisions -> if (Decide(sv, model).works()) null else "It gave no decision answer."
        }
    } catch (e: CancellationException) { throw e } catch (e: IOException) { e.message ?: "It did not answer." } catch (_: Exception) { "Its answer was not what this job needs." }

    /** Sends one fixed line to [model]. It runs only when a person asks for it. Null when the model answered, else why not. */
    suspend fun test(model: String): String? {
        var said = false
        return try {
            chat(model, JsonArray(listOf(buildJsonObject { put("role", "user"); put("content", "Reply with OK") })), null, "test", maxTokens = 16) { if (it is ChatEvent.Delta || it is ChatEvent.Reasoning) said = true }
            if (said) null else noReply
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) { if (e is CutOff && !said) noReply else e.message ?: "It did not answer." }
    }
    private val noReply = "Its answer was not a chat reply."

    /** Streams a chat completion. Emits text deltas, then any tool calls, then Done. */
    suspend fun chat(
        model: String,
        messages: JsonArray,
        tools: JsonArray?,
        session: String,
        intent: String = "interactive",
        maxTokens: Int? = null,
        toolChoice: String = "auto",
        onEvent: suspend (ChatEvent) -> Unit,
    ) {
        // A dropped or stale connection before the first byte is retried once; after output starts it is the caller's to handle.
        var started = false
        try {
            chatOnce(model, messages, tools, session, intent, maxTokens, toolChoice) { started = true; onEvent(it) }
        } catch (e: IOException) {
            // A connect that timed out has already cost 15 seconds and would again.
            if (started || e is RhException || e.cause is java.net.SocketTimeoutException) throw e
            chatOnce(model, messages, tools, session, intent, maxTokens, toolChoice, onEvent)
        }
    }

    private suspend fun chatOnce(
        model: String,
        messages: JsonArray,
        tools: JsonArray?,
        session: String,
        intent: String,
        maxTokens: Int?,
        toolChoice: String,
        onEvent: suspend (ChatEvent) -> Unit,
    ) {
        val body = buildJsonObject {
            put("model", model)
            put("messages", messages)
            put("stream", true)
            put("stream_options", buildJsonObject { put("include_usage", true) })
            if (maxTokens != null) put("max_tokens", maxTokens)
            if (tools != null && tools.isNotEmpty()) { put("tools", tools); put("tool_choice", toolChoice) }
        }
        if (app.caboose.BuildConfig.DEBUG) {
            // Hashes and sizes only, never content: enough to see where two turns stop sharing a prefix.
            fun h(x: Any) = java.security.MessageDigest.getInstance("SHA-1").digest(x.toString().toByteArray()).joinToString("") { "%02x".format(it) }.take(8)
            val parts = messages.mapIndexed { i, m -> "$i:${m.jsonObject["role"]?.jsonPrimitive?.contentOrNull?.take(1)}${h(m)}/${m.toString().length}" }
            android.util.Log.d("CabooseReq", "model=$model session=$session intent=$intent tools=${tools?.let { h(it) + "/" + it.size }} msgs=${parts.joinToString(" ")}")
        }
        val conn = Connected()
        val rq = req(ModelJob.Chat).tag(Connected::class.java, conn).own("session", session)
            .own("intent", intent)
            .header("Accept", "text/event-stream")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val call = Http.client.newCall(rq)
        watched(call) { heard, lost ->
        val resp = try { call.await() } catch (e: IOException) { throw if (conn.yes && !lost()) e else unreachable(e) }
        resp.reading { r ->
            heard()
            if (!r.isSuccessful) fail(r)
            val src = r.body!!.source()
            val acc = linkedMapOf<Int, Triple<String, StringBuilder, StringBuilder>>()
            var finish: String? = null
            var whole = false
            var served: String? = r.header("x-roundhouse-served-model")
            while (true) {
                val line = try { withContext(Dispatchers.IO) { src.readUtf8Line() } }
                    catch (e: IOException) { throw CutOff("The connection to $the was lost.", if (lost()) java.net.SocketTimeoutException() else e) }
                heard()
                if (line == null) break
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data == "[DONE]") { whole = true; break }
                val o = runCatching { Json.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
                // Once the answer has begun, a fault can only come as a chunk of it.
                o["error"]?.takeIf { it !is JsonNull }?.let { e -> throw refusal((e as? JsonObject)?.get("code")?.let { it as? JsonPrimitive }?.intOrNull ?: 0, errorText(e)) }
                o["model"]?.jsonPrimitive?.contentOrNull?.let { served = it }
                (o["usage"] as? JsonObject)?.let { u ->
                    val pt = u["prompt_tokens"]?.jsonPrimitive?.intOrNull ?: 0
                    val ct = (u["prompt_tokens_details"] as? JsonObject)?.get("cached_tokens")?.jsonPrimitive?.intOrNull ?: 0
                    onEvent(ChatEvent.Usage(pt, ct, u["completion_tokens"]?.jsonPrimitive?.intOrNull ?: 0))
                }
                (o["timings"] as? JsonObject)?.let { t ->
                    val n = t["prompt_n"]?.jsonPrimitive?.intOrNull ?: 0; val c = t["cache_n"]?.jsonPrimitive?.intOrNull ?: 0
                    if (n + c > 0) onEvent(ChatEvent.Usage(n + c, c, t["predicted_n"]?.jsonPrimitive?.intOrNull ?: 0))
                }
                val ch = o["choices"]?.jsonArray?.firstOrNull()?.jsonObject ?: continue
                ch["finish_reason"]?.jsonPrimitive?.contentOrNull?.let { finish = it }
                val d = ch["delta"]?.jsonObject ?: continue
                d["reasoning_content"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { onEvent(ChatEvent.Reasoning(it)) }
                d["content"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { onEvent(ChatEvent.Delta(it)) }
                d["tool_calls"]?.jsonArray?.forEach { tc ->
                    val t = tc.jsonObject
                    val idx = t["index"]?.jsonPrimitive?.intOrNull ?: 0
                    val cur = acc.getOrPut(idx) { Triple("", StringBuilder(), StringBuilder()) }
                    val id = t["id"]?.jsonPrimitive?.contentOrNull ?: cur.first
                    val fn = t["function"]?.jsonObject
                    fn?.get("name")?.jsonPrimitive?.contentOrNull?.let { cur.second.append(it) }
                    fn?.get("arguments")?.jsonPrimitive?.contentOrNull?.let { cur.third.append(it) }
                    acc[idx] = Triple(id, cur.second, cur.third)
                }
            }
            if (!whole && finish == null) throw CutOff("The connection to $the was lost.")
            if (acc.isNotEmpty()) {
                onEvent(ChatEvent.Calls(acc.entries.sortedBy { it.key }.map { (i, v) ->
                    ToolCall(v.first.ifBlank { "call_$i" }, v.second.toString(), v.third.toString().ifBlank { "{}" })
                }))
            }
            onEvent(ChatEvent.Done(finish, served))
        }
        }
    }

    /**
     * Runs [block] on [call] and ends the call when the gateway has gone away under it. A reused connection behind a VPN reports no
     * loss, so a quiet call would otherwise wait for good. Silence alone is never a fault, because a model may think for minutes:
     * after [quietMs] of it a new connection is tried, and only two that fail in a row end the call.
     */
    private suspend fun <T> watched(call: Call, block: suspend (heard: () -> Unit, lost: () -> Boolean) -> T): T = coroutineScope {
        val last = AtomicLong(System.nanoTime()); val gone = AtomicBoolean(false); val done = AtomicBoolean(false)
        val watch = launch(Dispatchers.Default) {
            try {
                var failed = 0
                while (failed < 2) {
                    val left = quietMs - (System.nanoTime() - last.get()) / 1_000_000
                    if (left > 0) { failed = 0; delay(left); continue }
                    val at = last.get(); val ok = reachable()
                    if (ok || last.get() != at) { failed = 0; delay(quietMs) } else if (++failed < 2) delay(quietMs / 5)
                }
                gone.set(true); Http.client.connectionPool.evictAll()
            } finally {
                // Also when the user stops the answer: a read that waits on a silent connection only ends when the call does.
                if (!done.get()) call.cancel()
            }
        }
        try { block({ last.set(System.nanoTime()) }, gone::get) }
        // A read cut short by Stop is a stop, not a fault to show.
        catch (e: IOException) { currentCoroutineContext().ensureActive(); throw e }
        finally { done.set(true); watch.cancel() }
    }

    /** True when a new connection to the gateway can be made, whatever it answers and however slowly. */
    suspend fun reachable(): Boolean {
        val conn = Connected()
        return try { Http.fresh.newCall(req("/v1/models").tag(Connected::class.java, conn).get().build()).await().reading { true } } catch (e: IOException) { conn.yes }
    }

    suspend fun image(model: String, prompt: String, size: String = "1024x1024", seed: Long? = null): ByteArray {
        val body = buildJsonObject { put("model", model); put("prompt", prompt); put("size", size); put("n", 1); put("response_format", "b64_json"); if (seed != null) put("seed", seed) }
        val c = Http.client.newBuilder().readTimeout(10, TimeUnit.MINUTES).build()
        return send(c, req(ModelJob.Images).post(body.toString().toRequestBody("application/json".toMediaType()))) { picture(it) }
    }

    private suspend fun picture(r: Response): ByteArray {
        if (!r.isSuccessful) fail(r)
        val j = withContext(Dispatchers.IO) { Json.parseToJsonElement(r.body!!.string()).jsonObject }
        val b64 = j["data"]!!.jsonArray[0].jsonObject["b64_json"]!!.jsonPrimitive.content
        return java.util.Base64.getMimeDecoder().decode(b64)
    }

    private fun editForm(model: String) = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("model", model)

    /** Changes [image] as [words] say. The size is left out, so the server keeps the shape of the picture. */
    suspend fun edit(model: String, image: ByteArray, words: String, seed: Long? = null): ByteArray {
        val (name, mime) = if (image.size > 1 && image[0] == 0xFF.toByte() && image[1] == 0xD8.toByte()) "image.jpg" to "image/jpeg" else "image.png" to "image/png"
        val form = editForm(model).addFormDataPart("prompt", words).addFormDataPart("n", "1").addFormDataPart("response_format", "b64_json")
            .apply { if (seed != null) addFormDataPart("seed", "$seed") }
            .addFormDataPart("image", name, image.toRequestBody(mime.toMediaType())).build()
        val c = Http.client.newBuilder().readTimeout(10, TimeUnit.MINUTES).build()
        return send(c, req(sv.edits).post(form)) { picture(it) }
    }

    /** What the edits path answers to a request that holds no picture. */
    suspend fun editProbe(model: String): Int {
        val c = Http.client.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
        return send(c, req(sv.edits).post(editForm(model).build())) { it.code }
    }

    suspend fun transcribe(wav: ByteArray, model: String): String {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", model).addFormDataPart("response_format", "json")
            .addFormDataPart("file", "speech.wav", wav.toRequestBody("audio/wav".toMediaType())).build()
        val c = Http.client.newBuilder().readTimeout(2, TimeUnit.MINUTES).build()
        return send(c, req(ModelJob.Stt).post(form)) {
            if (!it.isSuccessful) fail(it)
            val j = withContext(Dispatchers.IO) { Json.parseToJsonElement(it.body!!.string()).jsonObject }
            j["text"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        }
    }

    /** Returns 16-bit mono PCM and its sample rate. */
    suspend fun speech(text: String, model: String, voice: String): Pair<ByteArray, Int> {
        val body = buildJsonObject { put("model", model); put("input", text); put("voice", voice); put("response_format", "pcm") }
        val c = Http.client.newBuilder().readTimeout(2, TimeUnit.MINUTES).build()
        return send(c, req(ModelJob.Tts).post(body.toString().toRequestBody("application/json".toMediaType()))) {
            if (!it.isSuccessful) fail(it)
            val rate = it.header("x-roundhouse-sample-rate")?.toIntOrNull() ?: 24000
            val bytes = withContext(Dispatchers.IO) { it.body!!.bytes() }
            bytes to rate
        }
    }

    suspend fun voices(): List<String> = runCatching {
        Http.client.newCall(req("/v1/audio/voices").get().build()).await().reading {
            if (!it.isSuccessful) return emptyList()
            val j = withContext(Dispatchers.IO) { Json.parseToJsonElement(it.body!!.string()) }
            val arr = (j as? JsonObject)?.get("voices") ?: (j as? JsonObject)?.get("data") ?: j
            (arr as? JsonArray)?.mapNotNull { e ->
                (e as? JsonPrimitive)?.contentOrNull ?: (e as? JsonObject)?.get("id")?.jsonPrimitive?.contentOrNull
                    ?: (e as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull
            } ?: emptyList()
        }
    }.getOrDefault(emptyList())
}
