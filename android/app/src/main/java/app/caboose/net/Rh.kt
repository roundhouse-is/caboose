package app.caboose.net

import app.caboose.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

val Json = Json { ignoreUnknownKeys = true; encodeDefaults = true; isLenient = true }

class RhException(message: String, val code: Int = 0) : IOException(message)

/** No connection was made, so the gateway never saw the request and it is safe to send later. */
class Unreachable(cause: IOException) : IOException("Cannot reach the gateway.", cause)

/** Set on a request once it has a connection. */
private class Connected { @Volatile var yes = false }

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
fun parseModels(body: String): List<RhModel> =
    Json.parseToJsonElement(body).jsonObject["data"]!!.jsonArray.map { m ->
        val o = m.jsonObject
        val id = o["id"]!!.jsonPrimitive.content
        val params = o["supported_parameters"]?.jsonArray?.map { it.jsonPrimitive.content }
        val inputs = o["architecture"]?.jsonObject?.get("input_modalities")?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        val rhx = o["roundhouse"] as? JsonObject
        RhModel(
            id = id,
            modality = o["modality"]?.jsonPrimitive?.contentOrNull ?: "text",
            name = o["name"]?.jsonPrimitive?.contentOrNull ?: id,
            alias = o["owned_by"]?.jsonPrimitive?.contentOrNull == "roundhouse-alias",
            // A pool alias reports its largest member; what every member can take is context_min.
            ctx = (rhx?.get("context_min")?.jsonPrimitive?.intOrNull) ?: o["context_length"]?.jsonPrimitive?.intOrNull ?: o["context_window"]?.jsonPrimitive?.intOrNull ?: 0,
            pool = (rhx?.get("target") as? JsonObject)?.get("kind")?.jsonPrimitive?.contentOrNull == "pool",
            // An alias that lists only encoding_format says nothing about tools: unknown, not no.
            tools = when { params == null || params.all { it == "encoding_format" } -> null; else -> "tools" in params },
            vision = "image" in inputs,
            local = rhx?.get("runs")?.jsonPrimitive?.contentOrNull?.let { it == "local" },
            reasoning = o["reasoning"] != null,
            decision = ((rhx?.get("caps") as? JsonObject)?.get("decision") as? JsonPrimitive)?.booleanOrNull == true,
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
}

suspend fun Call.await(): Response = suspendCancellableCoroutine { c ->
    c.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (!c.isCancelled) c.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) { c.resume(response) }
    })
}

/** Client for a Roundhouse gateway: OpenAI-compatible paths on one listener. */
class Rh(private val s: Settings) {
    private val base get() = s.url.trimEnd('/')
    private fun req(path: String) = Request.Builder().also { b ->
        try { b.url("$base$path") } catch (e: IllegalArgumentException) { throw RhException("The gateway address is not valid. Check it in Settings.") }
    }
        .header("Authorization", "Bearer ${s.key}")
        .header("x-roundhouse-intent", "interactive")

    private suspend fun fail(r: Response): Nothing {
        val body = withContext(Dispatchers.IO) { r.body?.string().orEmpty() }
        val msg = runCatching {
            Json.parseToJsonElement(body).jsonObject["error"]?.let { e ->
                (e as? JsonObject)?.get("message")?.jsonPrimitive?.content ?: e.toString()
            }
        }.getOrNull() ?: body.take(200)
        val human = when (r.code) {
            401, 403 -> "The gateway refused this key. Check it in Settings."
            404 -> "That model or path is not on this gateway."
            429 -> "Rate limit or budget reached for this key."
            else -> msg.ifBlank { "Gateway error ${r.code}" }
        }
        throw RhException(human, r.code)
    }

    suspend fun models(): List<RhModel> {
        val r = Http.client.newCall(req("/v1/models").get().build()).await()
        r.use {
            if (!it.isSuccessful) fail(it)
            return parseModels(withContext(Dispatchers.IO) { it.body!!.string() })
        }
    }

    /** Streams a chat completion. Emits text deltas, then any tool calls, then Done. */
    suspend fun chat(
        model: String,
        messages: JsonArray,
        tools: JsonArray?,
        session: String,
        intent: String = "interactive",
        maxTokens: Int? = null,
        onEvent: suspend (ChatEvent) -> Unit,
    ) {
        // A dropped or stale connection before the first byte is retried once; after output starts it is the caller's to handle.
        var started = false
        try {
            chatOnce(model, messages, tools, session, intent, maxTokens) { started = true; onEvent(it) }
        } catch (e: IOException) {
            // A connect that timed out has already cost 15 seconds and would again.
            if (started || e is RhException || e.cause is java.net.SocketTimeoutException) throw e
            chatOnce(model, messages, tools, session, intent, maxTokens, onEvent)
        }
    }

    private suspend fun chatOnce(
        model: String,
        messages: JsonArray,
        tools: JsonArray?,
        session: String,
        intent: String = "interactive",
        maxTokens: Int? = null,
        onEvent: suspend (ChatEvent) -> Unit,
    ) {
        val body = buildJsonObject {
            put("model", model)
            put("messages", messages)
            put("stream", true)
            put("stream_options", buildJsonObject { put("include_usage", true) })
            if (maxTokens != null) put("max_tokens", maxTokens)
            if (tools != null && tools.isNotEmpty()) { put("tools", tools); put("tool_choice", "auto") }
        }
        if (app.caboose.BuildConfig.DEBUG) {
            // Hashes and sizes only, never content: enough to see where two turns stop sharing a prefix.
            fun h(x: Any) = java.security.MessageDigest.getInstance("SHA-1").digest(x.toString().toByteArray()).joinToString("") { "%02x".format(it) }.take(8)
            val parts = messages.mapIndexed { i, m -> "$i:${m.jsonObject["role"]?.jsonPrimitive?.contentOrNull?.take(1)}${h(m)}/${m.toString().length}" }
            android.util.Log.d("CabooseReq", "model=$model session=$session intent=$intent tools=${tools?.let { h(it) + "/" + it.size }} msgs=${parts.joinToString(" ")}")
        }
        val conn = Connected()
        val rq = req("/v1/chat/completions").tag(Connected::class.java, conn).header("x-roundhouse-session", session)
            .header("x-roundhouse-intent", intent)
            .header("Accept", "text/event-stream")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val resp = try { Http.client.newCall(rq).await() } catch (e: IOException) { throw if (conn.yes) e else Unreachable(e) }
        resp.use { r ->
            if (!r.isSuccessful) fail(r)
            val src = r.body!!.source()
            val acc = linkedMapOf<Int, Triple<String, StringBuilder, StringBuilder>>()
            var finish: String? = null
            var served: String? = r.header("x-roundhouse-served-model")
            while (true) {
                val line = withContext(Dispatchers.IO) { src.readUtf8Line() } ?: break
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data == "[DONE]") break
                val o = runCatching { Json.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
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
            if (acc.isNotEmpty()) {
                onEvent(ChatEvent.Calls(acc.entries.sortedBy { it.key }.map { (i, v) ->
                    ToolCall(v.first.ifBlank { "call_$i" }, v.second.toString(), v.third.toString().ifBlank { "{}" })
                }))
            }
            onEvent(ChatEvent.Done(finish, served))
        }
    }

    suspend fun image(model: String, prompt: String, size: String = "1024x1024", seed: Long? = null): ByteArray {
        val body = buildJsonObject { put("model", model); put("prompt", prompt); put("size", size); put("n", 1); put("response_format", "b64_json"); if (seed != null) put("seed", seed) }
        val c = Http.client.newBuilder().readTimeout(10, TimeUnit.MINUTES).build()
        val r = c.newCall(req("/v1/images/generations").post(body.toString().toRequestBody("application/json".toMediaType())).build()).await()
        r.use {
            if (!it.isSuccessful) fail(it)
            val j = withContext(Dispatchers.IO) { Json.parseToJsonElement(it.body!!.string()).jsonObject }
            val b64 = j["data"]!!.jsonArray[0].jsonObject["b64_json"]!!.jsonPrimitive.content
            return android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
        }
    }

    suspend fun transcribe(wav: ByteArray, model: String): String {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", model).addFormDataPart("response_format", "json")
            .addFormDataPart("file", "speech.wav", wav.toRequestBody("audio/wav".toMediaType())).build()
        val c = Http.client.newBuilder().readTimeout(2, TimeUnit.MINUTES).build()
        c.newCall(req("/v1/audio/transcriptions").post(form).build()).await().use {
            if (!it.isSuccessful) fail(it)
            val j = withContext(Dispatchers.IO) { Json.parseToJsonElement(it.body!!.string()).jsonObject }
            return j["text"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        }
    }

    /** Returns 16-bit mono PCM and its sample rate. */
    suspend fun speech(text: String, model: String, voice: String): Pair<ByteArray, Int> {
        val body = buildJsonObject { put("model", model); put("input", text); put("voice", voice); put("response_format", "pcm") }
        val c = Http.client.newBuilder().readTimeout(2, TimeUnit.MINUTES).build()
        c.newCall(req("/v1/audio/speech").post(body.toString().toRequestBody("application/json".toMediaType())).build()).await().use {
            if (!it.isSuccessful) fail(it)
            val rate = it.header("x-roundhouse-sample-rate")?.toIntOrNull() ?: 24000
            val bytes = withContext(Dispatchers.IO) { it.body!!.bytes() }
            return bytes to rate
        }
    }

    suspend fun voices(): List<String> = runCatching {
        Http.client.newCall(req("/v1/audio/voices").get().build()).await().use {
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
