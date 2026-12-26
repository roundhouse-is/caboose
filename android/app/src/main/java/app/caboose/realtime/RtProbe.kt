package app.caboose.realtime

import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.net.Http
import app.caboose.net.RhModel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

/** What one realtime probe found. [UNKNOWN] is a timeout or a connection that did not answer: ask again with the next list. */
enum class RtProbeAnswer { YES, NO, REFUSED, UNKNOWN }

/** How long a refused session counts: not at all, until the list of the server loads again, a day, or until the key is another one. */
enum class RtNo { PASSES, LIST, DAY, KEY }

/**
 * The rules shared by both phones for finding realtime voice on any OpenAI-compatible server. Stated facts need no probe, names
 * only order the probed models, and the probe result is the fact.
 */
object RtProbe {
    /** How many models one list may probe. */
    const val MAX_PROBES = 6
    /** The gap between model probes, so a list does not burst a small server. */
    const val SPREAD_MS = 200L
    /** A failure bound for a server that never answers. */
    const val TIMEOUT_MS = 3_000L
    const val DAY_MS = 86_400_000L

    private val hint = Regex("(realtime|real-time|audio|voice|live|speech|talk|omni)")

    /**
     * Whether the model list [body] says that [model] is not loaded yet: Roundhouse states it for a model, and for an alias by its members,
     * others in the row. False where nothing is said.
     */
    fun loads(body: String, model: String): Boolean {
        fun JsonObject.text(k: String) = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
        val rows = ((runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject)?.get("data") as? kotlinx.serialization.json.JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty().associateBy { it.text("id") }
        fun state(id: String): String? = rows[id]?.let { r -> (r["roundhouse"] as? JsonObject)?.text("state") ?: (r["status"] as? JsonObject)?.text("value") ?: r.text("state") }
        val own = state(model); if (own != null) return own in LOADS
        val to = (rows[model]?.get("roundhouse") as? JsonObject)?.get("target") as? JsonObject ?: return false
        val behind = ((to["members"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } ?: listOfNotNull(to.text("model"))).mapNotNull(::state)
        return behind.isNotEmpty() && behind.all { it in LOADS }
    }
    private val LOADS = setOf("on_demand", "loading", "unloaded", "not-loaded")

    /** A server that says nothing until the bound of the opening. */
    const val SILENT = "timeout"
    /** A server that took the socket and closed it before the session opened, see [app.caboose.agent.RtRoutes.refuse]. */
    const val CLOSED = "closed"
    /** Codes and types of the realtime API's error event: a refused key, what passes though the request is called invalid, and what the server cannot do. Any other one may pass. */
    private val keys = setOf("invalid_api_key", "authentication_error")
    private val passing = setOf("rate_limit_exceeded", "rate_limit_error", "insufficient_quota")
    private val cannot = setOf("invalid_request_error", "not_found_error", "not_implemented", "unsupported_model", "model_not_found", RtTalk.TURNS_OFF, RtTalk.NO_SOUND)

    /**
     * The one rule for what a refusal is worth. [status] is that of a refused upgrade, 0 without one; [code] is that of an error event, see
     * [code]. A 403 says nothing of the key: it may be the model's, or that of something between.
     */
    fun no(status: Int, code: String = ""): RtNo = when {
        status == 401 || status == 0 && code in keys -> RtNo.KEY
        status == 402 || status == 408 || status == 429 || status >= 500 && status != 501 -> RtNo.PASSES
        status > 0 || code in cannot -> RtNo.DAY
        code == SILENT -> RtNo.LIST
        else -> RtNo.PASSES
    }

    /**
     * What an error event is judged by: its code or its type, whichever [no] knows, the key and what passes first. Servers send many codes
     * with the type `invalid_request_error`, such as `invalid_value`, which only the type tells to last.
     */
    fun code(e: JsonObject): String {
        val said = listOf("code", "type").mapNotNull { e.obj("error")?.str(it)?.ifEmpty { null } }
        return said.firstOrNull { it in keys || it in passing } ?: said.firstOrNull { it in cannot } ?: said.firstOrNull() ?: "error"
    }

    /** What the person reads when an answer was lost to the error [code], in the words a chat has for it. */
    fun lostLine(code: String): String = when (code) { "" -> ""; in passing -> app.caboose.net.Rh.BUSY; else -> app.caboose.net.Rh.FAULT }

    private fun kept(no: RtNo) = when (no) { RtNo.KEY -> RtProbeAnswer.REFUSED; RtNo.DAY -> RtProbeAnswer.NO; RtNo.LIST, RtNo.PASSES -> RtProbeAnswer.UNKNOWN }

    /** An upgrade, or an error that names the model or the session: yes. Without one the refusal counts as [no] says. */
    fun endpointAnswer(upgraded: Boolean, status: Int, said: String, timedOut: Boolean = false): RtProbeAnswer = when {
        timedOut -> RtProbeAnswer.UNKNOWN
        upgraded -> RtProbeAnswer.YES
        status == 401 -> RtProbeAnswer.REFUSED
        status == 404 || status == 405 -> RtProbeAnswer.NO
        said.contains("model", ignoreCase = true) || said.contains("session", ignoreCase = true) -> RtProbeAnswer.YES
        else -> kept(no(status))
    }

    /** A model probe is yes only when the session opened at `session.created`; a timeout is unknown and a refusal counts as [no] says. */
    fun modelAnswer(sessionCreated: Boolean, status: Int, timedOut: Boolean = false, code: String = ""): RtProbeAnswer = when {
        timedOut -> RtProbeAnswer.UNKNOWN
        sessionCreated -> RtProbeAnswer.YES
        else -> kept(no(status, code))
    }

    /** The chat prefix of a server is the realtime prefix: `/v1/chat/completions` gives `/v1/realtime`, `/chat/completions` gives `/realtime`. */
    fun realtimePath(chatPath: String): String {
        val c = chatPath.trimEnd('/')
        return when {
            c.endsWith("/chat/completions") -> c.removeSuffix("/chat/completions") + "/realtime"
            c.endsWith("/completions") -> c.removeSuffix("/completions") + "/realtime"
            c.endsWith("/chat") -> c.removeSuffix("/chat") + "/realtime"
            else -> c.substringBeforeLast('/', "") + "/realtime"
        }
    }

    /** Rows that state audio come first, then names only order the rest. A name is never the fact. */
    fun order(models: List<RhModel>): List<RhModel> {
        fun rank(m: RhModel) = when {
            m.audio -> 0
            hint.containsMatchIn(m.id) || hint.containsMatchIn(m.name) -> 1
            else -> 2
        }
        return models.filter { it.modality == ModelJob.Chat.kind || it.audio }
            .mapIndexed { i, m -> Triple(rank(m), i, m) }.sortedWith(compareBy({ it.first }, { it.second })).map { it.third }.take(MAX_PROBES)
    }

    fun realtimeUrl(sv: ModelServer, model: String? = null): String {
        val path = realtimePath(sv.path(ModelJob.Chat))
        val base = sv.url.trimEnd('/') + path
        return if (model.isNullOrEmpty()) base else base + "?model=" + java.net.URLEncoder.encode(model, "UTF-8")
    }
}

/** One probe on the wire: a WebSocket upgrade that closes at once, never sending audio or session.update. */
internal object RtProbeWire {
    suspend fun endpoint(sv: ModelServer, timeoutMs: Long = RtProbe.TIMEOUT_MS): RtProbeAnswer = if (!app.caboose.net.ServerKey.fits(sv.key)) RtProbeAnswer.UNKNOWN else withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { cont ->
            val done = AtomicBoolean(false)
            val ws = AtomicReference<WebSocket?>()
            fun finish(a: RtProbeAnswer) {
                if (done.compareAndSet(false, true)) {
                    ws.get()?.close(1000, null)
                    if (cont.isActive) cont.resume(a)
                }
            }
            val rq = Request.Builder().url(RtProbe.realtimeUrl(sv)).apply { if (sv.key.isNotBlank()) header("Authorization", "Bearer ${sv.key}") }.build()
            val socket = Http.client.newWebSocket(rq, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) = finish(RtProbeAnswer.YES)
                override fun onMessage(webSocket: WebSocket, text: String) = finish(RtProbeAnswer.YES)
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = finish(RtProbeAnswer.UNKNOWN)
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = finish(RtProbeAnswer.UNKNOWN)
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val status = response?.code ?: 0
                    val body = try { response?.body?.string().orEmpty() } catch (_: Throwable) { "" }
                    finish(RtProbe.endpointAnswer(false, status, body, t is java.net.SocketTimeoutException))
                }
            })
            ws.set(socket)
            cont.invokeOnCancellation { socket.cancel() }
        }
    } ?: RtProbeAnswer.UNKNOWN

    suspend fun model(sv: ModelServer, id: String, timeoutMs: Long = RtProbe.TIMEOUT_MS): RtProbeAnswer = if (!app.caboose.net.ServerKey.fits(sv.key)) RtProbeAnswer.UNKNOWN else withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { cont ->
            val done = AtomicBoolean(false)
            val ws = AtomicReference<WebSocket?>()
            fun finish(a: RtProbeAnswer) {
                if (done.compareAndSet(false, true)) {
                    ws.get()?.close(1000, null)
                    if (cont.isActive) cont.resume(a)
                }
            }
            val rq = Request.Builder().url(RtProbe.realtimeUrl(sv, id)).apply { if (sv.key.isNotBlank()) header("Authorization", "Bearer ${sv.key}") }.build()
            val socket = Http.client.newWebSocket(rq, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {}
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val e = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return
                    when (e.str("type")) {
                        "session.created" -> finish(RtProbeAnswer.YES)
                        "error" -> finish(RtProbe.modelAnswer(false, 0, code = RtProbe.code(e)))
                    }
                }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = finish(RtProbe.modelAnswer(false, 0))
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = finish(RtProbe.modelAnswer(false, 0))
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val status = response?.code ?: 0
                    finish(RtProbe.modelAnswer(false, status, t is java.net.SocketTimeoutException))
                }
            })
            ws.set(socket)
            cont.invokeOnCancellation { socket.cancel() }
        }
    } ?: RtProbeAnswer.UNKNOWN
}
