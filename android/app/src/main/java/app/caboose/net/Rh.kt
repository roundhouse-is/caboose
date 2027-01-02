package app.caboose.net

import app.caboose.computer.AskFor
import app.caboose.computer.Asked
import app.caboose.computer.ComputerDesk
import app.caboose.computer.ComputerId
import app.caboose.computer.ComputerAsServer
import app.caboose.computer.ComputerWords
import app.caboose.computer.RequestId
import app.caboose.agent.Catalog
import app.caboose.agent.Jobs
import app.caboose.agent.ListState
import app.caboose.agent.Overflow
import app.caboose.agent.PhotoRefusal
import app.caboose.agent.SavedList
import app.caboose.data.KeyShut
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.data.keyWords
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
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

val Json = Json { ignoreUnknownKeys = true; encodeDefaults = true; isLenient = true }

/** [said] is what the server wrote, also when [message] puts it in plainer words. */
open class RhException(message: String, val code: Int = 0, val said: String = message) : IOException(message), Told

/** The model reached its limit before it said a word, mostly because it thought first. That is no answer, and never the answer "nothing". */
class Unspoken : RhException("The model used all of its room before it said anything. Try again, or pick another model.")

/** [model] was sent a photo and the server said that it takes none. */
class PhotoRefused(val model: String, code: Int) : RhException("This model could not read the photo.", code)

/** The gateway could not be reached and nothing of an answer came back, so it is safe to send the request again later. [server] is its id. */
class Unreachable(cause: IOException?, name: String = "the server", val server: String = "", said: String = "Cannot reach $name.") : IOException(said, cause), Told

/** The answer stopped before its end. What came of it was passed on. [again] is true when the request has been sent twice by then. */
class CutOff(message: String, cause: Throwable? = null, val again: Boolean = false) : IOException(message, cause), Told

/**
 * The server began to answer and then reported a fault of its own in the stream. [again] is true when the request has been sent twice by
 * then. A refusal, such as a key that is not known, is a plain [RhException].
 */
class Broke(message: String, code: Int, said: String, val again: Boolean) : RhException(message, code, said)

/** Set on a request once it has a connection. */
private class Connected { @Volatile var yes = false }

/** What one look at an address found. */
sealed interface Checked {
    /** [paths]: where this server has its endpoints, when the look found that they differ from the usual ones. */
    data class Listed(val list: SavedList, val paths: Map<String, String> = emptyMap()) : Checked
    /** It answers, but has no model list. */
    data object NoList : Checked
    data object Empty : Checked
    data object Refused : Checked
    /**
     * It said no with a 403: a plan, a place or a network can be why, or the key itself, and then [key] is true. [said] is its reason in
     * " It said: x", or blank.
     */
    data class NotAllowed(val said: String = "", val key: Boolean = false) : Checked
    /** No header can carry the key, so nothing was asked. */
    data object BadKey : Checked
    /** The service knows the key, and it has no plan there. */
    data object NoPlan : Checked
    data object NeedsKey : Checked
    data object NotAServer : Checked
    /** A server that is there and has a fault of its own. */
    data class Trouble(val code: Int) : Checked
    data object NoAnswer : Checked
    /** The computer answers, and has nothing at this port that other devices may use. */
    data object Shut : Checked
    data object NoName : Checked
    data object BadAddress : Checked
    /** A computer of the person that answers nobody just now, in its own words. A question to it is kept. */
    data class Waits(val said: String) : Checked

    /** The server does not take the key. */
    val keyRefused get() = this == Refused || this is NotAllowed && key
}

sealed interface ChatEvent {
    data class Delta(val text: String) : ChatEvent
    /** [echo]: it came as reasoning_content, which a server may want back, see [app.caboose.agent.callMessage]. */
    data class Reasoning(val text: String, val echo: Boolean = false) : ChatEvent
    /** All text of this answer so far was thinking. See [Thinking]. */
    data object Unsaid : ChatEvent
    data class Calls(val calls: List<ToolCall>) : ChatEvent
    /** More of the arguments of a call that is being written. [index] is its place among those of this answer. */
    data class Writing(val index: Int, val name: String, val delta: String) : ChatEvent
    data class Done(val finish: String?, val model: String?) : ChatEvent
    /** Prompt size, how much of it the engine served from its prefix cache, and tokens generated. [told]: it said something about the cache. */
    data class Usage(val prompt: Int, val cached: Int, val completion: Int, val told: Boolean = true) : ChatEvent
}
data class ToolCall(val id: String, val name: String, val args: String, /** The tool whose call the app swapped for this one, so its stricter setting still counts. */ val guardTool: String? = null)

object Http {
    /** A name of its own. A library's name can get a request refused by a service that tells its clients apart. */
    val agent = "Caboose/${app.caboose.BuildConfig.VERSION_NAME} (Android app; https://caboose.roundhouse.is/)"
    val client: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { c -> c.proceed(if (c.request().header("User-Agent") == null) c.request().newBuilder().header("User-Agent", agent).build() else c.request()) }
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        // A network interceptor runs only once there is a connection to write to.
        .addNetworkInterceptor { c -> c.request().tag(Connected::class.java)?.yes = true; SameHost.pass(c, strict = false) }
        .build()

    /** Never reuses a connection, so it tells whether the gateway can be reached now. */
    val fresh: OkHttpClient = client.newBuilder().connectionPool(ConnectionPool(0, 1, TimeUnit.MILLISECONDS))
        .connectTimeout(5, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS).build()
}

/**
 * For a request with a key that OkHttp does not know as one, in a header of its own or in the body: OkHttp takes both along when a server
 * sends it elsewhere. A redirect is followed only to the same host and never from https to http, else its answer is the answer, and
 * [elsewhere] says where it led. The iPhone has the same rule in `SameHost`.
 */
fun OkHttpClient.Builder.sameHost(): OkHttpClient.Builder = addNetworkInterceptor { SameHost.pass(it, strict = true) }

object SameHost {
    /** A new name in each run, so no server can write it. */
    val ELSEWHERE = "X-Caboose-${java.util.UUID.randomUUID()}"
    private val ASKS = setOf("GET", "HEAD", "PROPFIND")

    /** The calls whose POST was sent on once. What saves or costs something goes again once for the whole chain, as on the iPhone. */
    private val again: MutableSet<Call> = java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(java.util.WeakHashMap()))

    fun pass(c: Interceptor.Chain, strict: Boolean): Response {
        val was = c.call().request()
        // Asked before the answer: a client can have this twice for one hop, and the inner one must not stop the outer one.
        val second = c.call() in again
        val r = led(was.url, c.proceed(keyed(was, c.request())), strict, second)
        if (r.request.method == "POST" && r.code in KEEPS && r.header("Location") != null) again += c.call()
        return r
    }
    /** After these the method and the body stay. */
    private val KEEPS = 307..308
    /**
     * [r] as OkHttp should see it. After a 301 or 302 OkHttp sends a POST on as a GET without its body, and the answer to that looks like
     * success. So it goes again as it was when only http became https, and else it is not sent on. After a 307 or 308 the body would go
     * along, so it does not leave its host. [strict]: nothing leaves the host of [was]. [second]: this call sent its POST on before.
     */
    fun led(was: HttpUrl, r: Response, strict: Boolean, second: Boolean = false): Response {
        val at = r.request.url; val to = (if (r.isRedirect) r.header("Location")?.let(at::resolve) else null) ?: return r
        val body = r.request.method !in ASKS
        val lost = r.code in 300..302 && body
        val up = at.host == to.host && !at.isHttps && to.isHttps
        val out = body && r.code in KEEPS && !stays(at, to)
        val twice = second && r.request.method == "POST" && (lost || r.code in KEEPS)
        return when {
            lost && !up || out || twice || strict && !stays(was, to) -> r.newBuilder().removeHeader("Location").header(ELSEWHERE, to.toString()).build()
            // OkHttp keeps the method and the body after this code.
            lost -> r.newBuilder().code(308).build()
            else -> r
        }
    }
    fun stays(from: HttpUrl, to: HttpUrl) = from.host == to.host && (from.scheme == to.scheme && from.port == to.port || !from.isHttps && to.isHttps)
    /** OkHttp drops this header on the way from http to https, also of one host. */
    fun keyed(was: Request, now: Request): Request =
        was.header("Authorization")?.takeIf { now.header("Authorization") == null && stays(was.url, now.url) }?.let { now.newBuilder().header("Authorization", it).build() } ?: now
}

/**
 * Where a server sent a request that was not followed, as the person would enter it in place of [base]. Null for an answer that sends
 * nowhere, and for one that leads from https to http, which nobody should enter.
 */
fun Response.elsewhere(base: String): String? {
    if (code !in 300..399) return null
    val asked = request.url; val to = (header(SameHost.ELSEWHERE) ?: header("Location"))?.let(asked::resolve) ?: return null
    if (asked.isHttps && !to.isHttps) return null
    val added = asked.encodedPath.removePrefix(base.toHttpUrlOrNull()?.encodedPath.orEmpty().trimEnd('/'))
    val same = to.encodedPath.endsWith(added)
    // Another page of the server that the person has: its root is no new address.
    if (!same && base.toHttpUrlOrNull()?.let { it.scheme == to.scheme && it.host == to.host && it.port == to.port } == true) return null
    val path = if (same) to.encodedPath.removeSuffix(added) else ""
    return to.newBuilder().username("").password("").encodedPath(path.ifEmpty { "/" }).query(null).fragment(null).build().toString().trimEnd('/').takeIf { it != base.trimEnd('/') }
}

/**
 * What stands after "sends Caboose on to" when a request was not followed, without a full stop. Null for an answer that sends nowhere. [enter]:
 * what the person can do with a new address, see [elsewhere].
 */
fun Response.sentOn(base: String, enter: String = "enter it in Settings"): String? {
    elsewhere(base)?.let { return "$it. If that is its address now, $enter" }
    val to = (header(SameHost.ELSEWHERE) ?: header("Location"))?.takeIf { code in 300..399 }?.let(request.url::resolve) ?: return null
    val at = to.newBuilder().username("").password("").query(null).fragment(null).build()
    return if (request.url.isHttps && !to.isHttps) "$at, which is not encrypted, so Caboose does not go there" else "$at and gives no answer. Its settings need a look"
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
class Rh(
    private val sv: ModelServer,
    label: String = "",
    private val quietMs: Long = 5_000,
    /** How long to wait before each new try with a service that has no room now. */
    private val waits: List<Long> = listOf(1_000, 4_000),
    /** True for temporary chats: sends ephemeral/no-log preference headers and applies [proxyUrl] when configured. */
    private val ephemeral: Boolean = false,
    private val proxyUrl: String = "",
) {
    /** The server that does [job]. Work that names no job is chat work. */
    constructor(
        s: Settings,
        job: ModelJob = ModelJob.Chat,
        quietMs: Long = 5_000,
        ephemeral: Boolean = false,
        proxyUrl: String = "",
    ) : this(s.of(job), s.label(job), quietMs, ephemeral = ephemeral, proxyUrl = proxyUrl)

    private val httpClient: OkHttpClient get() = PrivacyHeaders.clientFor(Http.client, proxyUrl, ephemeral)
    private val freshClient: OkHttpClient get() = PrivacyHeaders.clientFor(Http.fresh, proxyUrl, ephemeral)

    private val base get() = sv.url.trimEnd('/')
    /** The limit for a short answer of [model], see [app.caboose.agent.roomy]. */
    fun roomy(model: String, words: Int) = app.caboose.agent.roomy(words, Catalog.lists.value[sv.id]?.models?.firstOrNull { it.id == model }?.ctx ?: 0)
    private val named = label.isNotBlank()
    private val shut = sv.keyWords(label)
    private val the = label.ifBlank { "the server" }
    private val The = label.ifBlank { "The server" }
    private fun unreachable(e: IOException) = Unreachable(e, the, sv.id)

    /** Signed in to, with tokens that end, see [ChatGptAccounts]. */
    private val login = sv.login.isNotEmpty()

    private suspend fun req(job: ModelJob) = req(sv.path(job))
    private suspend fun req(path: String, token: String? = null) = Request.Builder().also { b ->
        if (sv.needsKey && login) throw ChatGptFault.signedOut(sv.id)
        shut?.let { throw KeyShut(it) }
        if (sv.needsKey) throw sv.service?.let { ServiceFault(ServiceFault.Why.SignedOut, sv.id, if (it == Service.OpenRouter) "Sign in to ${it.name} again. Your chats are safe, and your message is kept." else "${it.name} needs its key again. Your message is kept.", 401, "") } ?: RhException((if (named) The else "Your server") + " needs its key. Enter it in Settings.", 401)
        if (sv.computer != null) throw RhException("${sv.name} does not do this yet.")
        try { b.url("$base$path") } catch (e: IllegalArgumentException) { throw RhException(if (named) "The address of $the is not valid. Check it in Settings." else "The server address is not valid. Check it in Settings.") }
        val key = if (login) token ?: ChatGptAccounts.here.token(sv.id) else sv.key
        if (!ServerKey.fits(key)) throw RhException(ServerKey.BAD, 401)
        if (key.isNotBlank()) b.header("Authorization", "Bearer $key")
    }.own("intent", "interactive").session(NO_CHAT).also {
        PrivacyHeaders.applyTo(it, ephemeral = ephemeral, roundhouse = sv.service == null && !login && Catalog.lists.value[sv.id]?.roundhouse != false)
    }

    /** The header of a service that wants one stable id per chat. A chat sets its own; what belongs to no chat has one fixed id. */
    private fun Request.Builder.session(id: String) = sv.service?.session?.ifEmpty { null }?.let { header(it, id) } ?: this

    /** A header only a Roundhouse reads. Left out once the list showed that this is another kind of server. */
    private fun Request.Builder.own(name: String, value: String) =
        if (login || Catalog.lists.value[sv.id]?.roundhouse == false) this else header("x-roundhouse-$name", value)

    /** For the calls that are not streamed: what never got a connection reads the same for all of them. */
    private suspend fun <T> send(client: OkHttpClient, rq: Request.Builder, read: suspend (Response) -> T): T {
        val conn = Connected()
        return try { client.newCall(rq.tag(Connected::class.java, conn).build()).whole(read) } catch (e: IOException) { throw if (conn.yes) e else unreachable(e) }
    }

    private suspend fun fail(r: Response): Nothing {
        if (sv.service == null) r.sentOn(base)?.let { throw RhException("$The sends Caboose on to $it.", r.code) }
        val body = withContext(Dispatchers.IO) { r.body.string() }
        val error = Reason.error(body); val said = Reason.of(body)
        throw if (login) ChatGptFault.of(sv.id, r.code, error, said, r.header("x-request-id")) else refused(r.code, error, said)
    }

    /** A known service has reasons of its own. */
    private suspend fun refused(code: Int, error: JsonElement?, msg: String): RhException =
        sv.service?.let { ServiceFault.of(it, sv.id, code, error, msg) { OpenRouter.account(Http.fresh, sv.url, sv.key) } } ?: refusal(code, msg)

    private suspend fun notAllowed(r: Response): Checked = withContext(Dispatchers.IO) { r.body.string() }.let { Checked.NotAllowed(Reason.quote(Reason.of(it)), KeyReason.named(it)) }

    private fun refusal(code: Int, msg: String) = RhException(when (code) {
        401 -> "$The refused this key. Check it in Settings."
        403 -> "$The does not allow this." + Reason.quote(msg)
        402 -> "You are out of credit on ${if (named) the else "this server"}." + Reason.quote(msg)
        404 -> if (named) "That model or path is not on $the." else "That model or path is not on this server."
        429 -> BUSY
        else -> msg.takeUnless(Reason::machine) ?: run { if (code > 0) (if (named) "$the error $code" else "Server error $code") else "$The reported an error." }
    }, code, msg)

    /** The model list as the server writes it. */
    suspend fun page(): String = freshClient.newCall(req(sv.listPath).get().build()).await().reading { if (!it.isSuccessful) fail(it); withContext(Dispatchers.IO) { it.body.string() } }
    suspend fun models(): List<RhModel> {
        val r = freshClient.newCall(req(sv.listPath).get().build()).await()
        r.reading {
            if (!it.isSuccessful) fail(it)
            return parseModels(withContext(Dispatchers.IO) { it.body.string() })
        }
    }

    /**
     * Asks for the model list on a new connection and says what came back. It throws only when it is cancelled. A typed server with no
     * list at the usual place is asked once more without `/v1`, since some keep their endpoints right under the address.
     */
    suspend fun look(): Checked = if (sv.computer != null) ComputerAsServer.look(sv) else if (login) account() else if (!ServerKey.fits(sv.key)) Checked.BadKey else listed().let { c ->
        if ((c == Checked.NoList || c == Checked.NotAServer) && sv.service == null && ModelServer.LIST !in sv.paths)
            (Rh(sv.copy(paths = ModelServer.BARE + sv.paths)).listed() as? Checked.Listed)?.copy(paths = ModelServer.BARE) ?: c
        else c
    }

    private suspend fun listed(): Checked = try {
        freshClient.newCall(req(sv.listPath).get().build()).await().reading { r ->
            when {
                // Ollama says this to anyone who does not use the name of its own computer. A server that wants a key says so.
                r.code == 403 && sv.key.isBlank() && withContext(Dispatchers.IO) { r.body.string() }.isBlank() -> Checked.Shut
                (r.code == 401 || r.code == 403) && sv.key.isBlank() -> Checked.NeedsKey
                r.code == 401 -> Checked.Refused
                r.code == 403 -> notAllowed(r)
                r.code == 404 || r.code == 405 -> Checked.NoList
                // Google says this about a key it does not know.
                r.code == 400 && withContext(Dispatchers.IO) { r.body.string() }.contains("API key not valid", true) -> Checked.Refused
                !r.isSuccessful -> Checked.Trouble(r.code)
                else -> parseList(withContext(Dispatchers.IO) { r.body.string() })?.let { if (it.models.isEmpty()) Checked.Empty else Checked.Listed(if (sv.service != null) it.needing(if (it.models.any { m -> m.modality == ModelJob.Images.kind }) needPicture() else null) else HomeReader.read(it, { p, b -> page(p, b) }) { p -> page(p) }) } ?: Checked.NotAServer
            }
        }.let { if (it is Checked.Listed && sv.service?.openList == true) keyCheck() ?: it else it }
    } catch (e: CancellationException) { throw e
    } catch (e: java.net.UnknownHostException) { Checked.NoName
    } catch (e: RhException) { Checked.BadAddress
    } catch (e: Exception) { currentCoroutineContext().ensureActive(); if (shut(e)) Checked.Shut else Checked.NoAnswer }

    /** [look] for a server that was signed in to. */
    private suspend fun account(): Checked = try {
        signed { freshClient.newCall(req(sv.listPath, it).get().build()).await() }.reading { r ->
            when {
                r.code == 401 -> Checked.Refused
                r.code == 403 -> notAllowed(r)
                !r.isSuccessful -> Checked.Trouble(r.code)
                else -> ChatGpt.list(withContext(Dispatchers.IO) { r.body.string() })?.let { if (it.models.isEmpty()) Checked.Empty else Checked.Listed(it) } ?: Checked.NotAServer
            }
        }
    } catch (e: CancellationException) { throw e
    } catch (e: ServiceFault) { if (e.why == ServiceFault.Why.Later) Checked.Trouble(e.code) else Checked.NeedsKey
    } catch (e: Exception) { currentCoroutineContext().ensureActive(); Checked.NoAnswer }

    /** Sends a request with the token of the sign-in, and once more with a new one when the first is refused: it can have ended on the way. */
    private suspend fun signed(send: suspend (token: String) -> Response): Response {
        val token = ChatGptAccounts.here.token(sv.id)
        val r = send(token)
        if (r.code != 401) return r
        val next = try { ChatGptAccounts.here.other(sv.id, token) } catch (e: Throwable) { r.reading {}; throw e } ?: return r
        r.reading {}
        return send(next)
    }

    /**
     * The computer is there and said that nothing listens at this port, or took the call and hung up, as a container does whose program
     * only answers itself. A firewall or a computer that is off says nothing at all.
     */
    private fun shut(e: Throwable) = generateSequence(e) { it.cause }.take(5).any { x -> x.message.orEmpty().lowercase().let { m -> SHUT.any { it in m } } }

    /** A page beside the API, or null when it is not there. */
    private suspend fun page(path: String, body: JsonObject? = null): String? = try {
        freshClient.newCall(req(path).apply { if (body == null) get() else post(body.toString().toRequestBody("application/json".toMediaType())) }.build()).whole { r -> if (r.isSuccessful) withContext(Dispatchers.IO) { r.body.string() } else null }
    } catch (e: CancellationException) { throw e } catch (e: IOException) { currentCoroutineContext().ensureActive(); null }

    /** Which image models cannot draw from words, or null when this server does not say. The answer is free and nothing waits long for it. */
    suspend fun needPicture(): Map<String, TakesPictures>? = sv.service?.pictures?.ifBlank { null }?.let { path -> withTimeoutOrNull(5_000) { page(path) } }?.let(::needPicture)

    /** The program behind a server that lists no models yet. */
    suspend fun program(): HomeProgram? = HomeReader.empty { page(it) }

    /** The models [p] has loaded and the window of each, or null when it does not say. */
    suspend fun running(p: HomeProgram): Map<String, Int>? = page(HomeReader.status(p))?.let(HomeReader::loaded)

    /** Loads [model]. It is sent only as part of a message, because it can take minutes and all the memory of the computer. */
    suspend fun start(p: HomeProgram, model: String, ctx: Int = 0) {
        val (path, body) = HomeReader.load(p, model, ctx)
        try { ask(path, body) } catch (e: RhException) {
            throw if (e.code in setOf(0, 401, 403)) e else RhException("${p.label} could not start $model. It said: ${e.said}", e.code, e.said)
        }
    }

    /** See [HomeReader.weight]. */
    suspend fun weight(model: String): Long? = page(HomeReader.status(HomeProgram.Ollama))?.let { HomeReader.weight(it, model) }
    suspend fun shape(model: String): HomeReader.Shape? = page("/api/show", buildJsonObject { put("model", model) })?.let(HomeReader::shape)

    /** One of the questions above, which may have to wait for a model. */
    private suspend fun ask(path: String, body: JsonObject) {
        val conn = Connected()
        val call = httpClient.newCall(req(path).tag(Connected::class.java, conn).post(body.toString().toRequestBody("application/json".toMediaType())).build())
        watched(call) { heard, lost ->
            val r = try { call.await() } catch (e: IOException) { throw if (conn.yes && !lost()) e else unreachable(e) }
            r.reading { heard(); if (!it.isSuccessful) fail(it); withContext(Dispatchers.IO) { it.body.string() } }
        }
    }

    /**
     * For a service whose list says nothing about the key: null when the key is good, else what is wrong with it. It asks for what costs
     * nothing: the account at OpenRouter, the usage page of a plan, elsewhere an answer from no model at all. Only a clear no counts.
     */
    private suspend fun keyCheck(): Checked? {
        if (sv.key.isBlank()) return Checked.NeedsKey
        val usage = sv.service?.usage.orEmpty()
        val code = when {
            sv.service == Service.OpenRouter -> if (OpenRouter.account(freshClient, sv.url, sv.key).signedOut) 401 else 200
            usage.isNotEmpty() -> freshClient.newCall(req(usage).get().build()).await().reading { r ->
                if (r.code == 403) return withContext(Dispatchers.IO) { r.body.string() }.let { if (KeyReason.placed(it)) Checked.NotAllowed(Reason.quote(Reason.of(it))) else Checked.NoPlan }
                r.code
            }
            else -> freshClient.newCall(req(ModelJob.Chat).post("""{"model":"","messages":[]}""".toRequestBody("application/json".toMediaType())).build()).await().reading { it.code }
        }
        return if (code == 401) Checked.Refused else null
    }

    /**
     * The smallest real request of [job], sent only when a person asks for it. Null when it worked, else why not. An image costs one picture.
     */
    suspend fun test(job: ModelJob, model: String, voice: String = ""): String? = try {
        when (job) {
            ModelJob.Chat, ModelJob.Second, ModelJob.Research -> test(model)
            ModelJob.Images -> if (Catalog.lists.value[sv.id]?.draws(model) == false) NeedsPicture.why(model) else if (image(model, "A red circle on a white background").isEmpty()) "Its answer held no picture." else null
            // Half a second of silence. Any transcript will do, also an empty one.
            ModelJob.Stt -> { transcribe(app.caboose.audio.AudioStore.wav(ByteArray(16_000), 16_000), model); null }
            ModelJob.Tts -> if (speech("OK", model, voice).first.isEmpty()) "Its answer held no sound." else null
            ModelJob.Decisions -> if (Decide(sv, model).works()) null else "It gave no decision answer."
            ModelJob.Live -> null
        }
    } catch (e: CancellationException) { throw e } catch (e: IOException) { e.told("It did not answer.") } catch (_: Exception) { "Its answer was not what this job needs." }

    enum class Probe { Ok, Refused, Failed }

    /** One short word to [model], saying only whether it answered, the key was refused, or it failed. */
    suspend fun probe(model: String): Probe {
        var said = false
        return try {
            send(model, JsonArray(listOf(buildJsonObject { put("role", "user"); put("content", "OK") })), null, "test", maxTokens = 16) { if (it is ChatEvent.Delta || it is ChatEvent.Reasoning) said = true }
            if (said) Probe.Ok else Probe.Failed
        } catch (e: CancellationException) { throw e
        } catch (e: RhException) { if (e.code == 401) Probe.Refused else Probe.Failed
        } catch (e: Exception) { if (e is CutOff && !said) Probe.Failed else Probe.Failed }
    }

    /** Sends one fixed line to [model]. It runs only when a person asks for it. Null when the model answered, else why not. */
    suspend fun test(model: String): String? {
        var said = false
        return try {
            send(model, JsonArray(listOf(buildJsonObject { put("role", "user"); put("content", "OK") })), null, "test", maxTokens = 16) { if (it is ChatEvent.Delta || it is ChatEvent.Reasoning) said = true }
            if (said) null else noReply
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) { if (e is CutOff && !said) noReply else e.told("It did not answer.") }
    }
    private val noReply = "Its answer was not a chat reply."

    /**
     * Streams a chat completion. Emits text deltas, then any tool calls, then Done. A fault that came before anything of an answer is
     * tried once more by itself, so no caller needs a retry of its own for that: a connection that was lost before the first byte, and a
     * server that reports a fault of its own before the first word.
     */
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
        if (login && model == ModelJob.Chat.usual && Catalog.lists.value[sv.id] == null) (look() as? Checked.Listed)?.let { Catalog.put(sv.id, it.list.copy(url = sv.url, at = System.currentTimeMillis())) }
        val intent = if (intent == WARM && sv.computer == null) "interactive" else intent
        val named = if (login && model == ModelJob.Chat.usual) Jobs.stand(sv, Catalog.lists.value[sv.id]) ?: model else model
        if (Jobs.unnamed(sv, Catalog.lists.value[sv.id], named)) throw RhException("No model for chat is chosen. Choose one in Settings, Chat model.")
        send(named, messages, tools, session, intent, maxTokens, toolChoice, onEvent)
    }

    /** A model that its service keeps for its own app is closed here, so nobody is offered it again. */
    private suspend fun send(model: String, messages: JsonArray, tools: JsonArray?, session: String, intent: String = "interactive", maxTokens: Int? = null, toolChoice: String = "auto", onEvent: suspend (ChatEvent) -> Unit) =
        try { tried(model, messages, tools, session, intent, maxTokens, toolChoice, onEvent) }
        catch (e: ServiceFault) { if (e.why == ServiceFault.Why.Closed) Catalog.close(sv.id, model); throw e }

    private suspend fun tried(model: String, messages: JsonArray, tools: JsonArray?, session: String, intent: String, maxTokens: Int?, toolChoice: String, onEvent: suspend (ChatEvent) -> Unit) {
        var started = false; var answered = false
        var guard = SameSignGuard()
        val hear: suspend (ChatEvent) -> Unit = {
            started = true
            // What a model thinks is shown nowhere, and what it read is only a number.
            if (it !is ChatEvent.Reasoning && it !is ChatEvent.Usage) answered = true
            if (it is ChatEvent.Unsaid) guard = SameSignGuard()
            val trips = when (it) {
                is ChatEvent.Delta -> guard.add(it.text)
                is ChatEvent.Done, is ChatEvent.Calls -> guard.end()
                else -> false
            }
            if (trips) {
                onEvent(ChatEvent.Unsaid)
                throw SameSign()
            }
            onEvent(it)
        }
        try {
            chatOnce(model, messages, tools, session, intent, maxTokens, toolChoice, hear)
        } catch (e: Broke) {
            if (answered || sv.computer != null) throw broke(e, if (answered) "in the middle of the answer" else "before it had an answer", sv.computer != null)
            try { chatOnce(model, messages, tools, session, intent, maxTokens, toolChoice, hear) }
            catch (e: Broke) { throw broke(e, if (answered) "in the middle of the answer" else "twice before it had an answer", true) }
        } catch (e: IOException) {
            // A connect that timed out has already cost 15 seconds and would again.
            if (started || sv.computer != null || e is RhException || e.cause is java.net.SocketTimeoutException) throw e
            try { chatOnce(model, messages, tools, session, intent, maxTokens, toolChoice, hear) }
            catch (e: Broke) { throw broke(e, if (answered) "in the middle of the answer" else "before it had an answer", true) }
            catch (e: CutOff) { throw CutOff(e.message!!, e.cause, again = true) }
        }
    }

    private fun broke(e: Broke, where: String, again: Boolean) = Broke("$The failed $where. Try again, or pick another model." +
        (if (Reason.machine(e.said)) "" else " It said: ${e.said.trim().take(300)}"), e.code, e.said, again)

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
        if (login) return responses(model, messages, tools, session, intent, toolChoice, onEvent)
        if (Wire.onlyResponses(Catalog.lists.value[sv.id]?.takeIf { it.url == sv.url }?.models?.firstOrNull { it.id == model }?.wires)) return answers(model, messages, tools, session, intent, toolChoice, onEvent)
        val ollama = Catalog.lists.value[sv.id]?.takeIf { it.url == sv.url && it.program == HomeProgram.Ollama }
        val marks = CacheMarks.wanted(sv.service, model)
        val body = if (ollama != null) OllamaChat.body(model, messages, tools, ollama.models.firstOrNull { it.id == model && it.loaded == true }?.ctx ?: 0, maxTokens) else buildJsonObject {
            put("model", model)
            put("messages", if (marks) CacheMarks.mark(messages) else messages)
            if (marks && CacheMarks.rounds(messages)) put("cache_control", CacheMarks.EPHEMERAL)
            put("stream", true)
            put("stream_options", buildJsonObject { put("include_usage", true) })
            if (maxTokens != null) put("max_tokens", maxTokens)
            if (tools != null && tools.isNotEmpty()) { put("tools", tools); put("tool_choice", toolChoice) }
        }
        trace(model, messages, tools, session, intent)
        sv.computer?.let { return computer(it, body, model, intent, onEvent) }
        val conn = Connected()
        val rq = (if (ollama != null) req(OllamaChat.PATH) else req(ModelJob.Chat)).tag(Connected::class.java, conn).own("session", session)
            .own("intent", intent).session(session)
            .header("Accept", "text/event-stream")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val call = httpClient.newCall(rq)
        watched(call) { heard, lost ->
        val resp = try { call.await() } catch (e: IOException) { throw if (conn.yes && !lost()) e else unreachable(e) }
        resp.reading { r ->
            heard()
            if (!r.isSuccessful) fail(r)
            val src = r.body.source()
            val hears = Hears(model, ollama != null, r.header("x-roundhouse-served-model"), onEvent)
            while (true) {
                val line = try { withContext(Dispatchers.IO) { src.readUtf8Line() } } catch (e: IOException) { hears.rest(); throw CutOff("The connection to $the was lost.", if (lost()) java.net.SocketTimeoutException() else e) }
                heard()
                if (line == null || !hears.line(line)) break
            }
            hears.end()
        }
        }
    }

    /** Reads one streamed answer, line by line, from wherever it comes. */
    private inner class Hears(private val model: String, private val ollama: Boolean, private var served: String?, private val onEvent: suspend (ChatEvent) -> Unit) {
        private val acc = linkedMapOf<Int, Triple<String, StringBuilder, StringBuilder>>()
        private var finish: String? = null
        private var whole = false
        // llama.cpp may say which file on the server it is, and not what it is called.
        private val file = Regex("^(/|~|[A-Za-z]:\\\\)")
        private val think = Thinking()

        /** False when that was the last one. */
        suspend fun line(line: String): Boolean {
            val o = if (ollama) OllamaChat.chunk(line, acc.size) ?: return true else {
                if (!line.startsWith("data:")) return true
                val data = line.removePrefix("data:").trim()
                if (data == "[DONE]") { whole = true; return false }
                runCatching { Json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return true
            }
            // Once the answer has begun, a fault can only come as a chunk of it.
            o["error"]?.takeIf { it !is JsonNull }?.let { e ->
                val why = refused((e as? JsonObject)?.get("code")?.let { it as? JsonPrimitive }?.intOrNull ?: 0, e, Reason.text(e))
                // Only what may pass by itself. A refusal, also of a photo, and a chat that is too long would be the same the second time.
                throw if (final(why)) why else Broke(why.message!!, why.code, why.said, false)
            }
            // Null in a field, or in a list, means the same as nothing there: some servers send every field.
            (o["model"] as? JsonPrimitive)?.contentOrNull?.let { served = if (file.containsMatchIn(it)) model else it }
            (o["usage"] as? JsonObject)?.let { u ->
                currentCoroutineContext()[CostMeter]?.add(u)
                val pt = u["prompt_tokens"]?.jsonPrimitive?.intOrNull ?: 0
                val ct = (u["prompt_tokens_details"] as? JsonObject)?.get("cached_tokens")?.jsonPrimitive?.intOrNull
                onEvent(ChatEvent.Usage(pt, ct ?: 0, u["completion_tokens"]?.jsonPrimitive?.intOrNull ?: 0, told = ct != null))
            }
            (o["timings"] as? JsonObject)?.let { t ->
                val n = t["prompt_n"]?.jsonPrimitive?.intOrNull ?: 0; val c = t["cache_n"]?.jsonPrimitive?.intOrNull ?: 0
                if (n + c > 0) onEvent(ChatEvent.Usage(n + c, c, t["predicted_n"]?.jsonPrimitive?.intOrNull ?: 0))
            }
            val ch = (o["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return true
            (ch["finish_reason"] as? JsonPrimitive)?.contentOrNull?.let { finish = it }
            val d = ch["delta"] as? JsonObject ?: return true
            sequenceOf("reasoning_content", "reasoning").firstNotNullOfOrNull { k -> (d[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { k to it } }?.let { (k, t) -> onEvent(ChatEvent.Reasoning(t, echo = k == "reasoning_content")) }
            (d["content"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { think.take(it).forEach { e -> onEvent(e) } }
            (d["tool_calls"] as? JsonArray)?.filterIsInstance<JsonObject>()?.forEach { t ->
                val idx = (t["index"] as? JsonPrimitive)?.intOrNull ?: 0
                val cur = acc.getOrPut(idx) { Triple("", StringBuilder(), StringBuilder()) }
                val id = (t["id"] as? JsonPrimitive)?.contentOrNull ?: cur.first
                val fn = t["function"] as? JsonObject
                (fn?.get("name") as? JsonPrimitive)?.contentOrNull?.let { cur.second.append(it) }
                (fn?.get("arguments") as? JsonPrimitive)?.contentOrNull?.let { cur.third.append(it); if (it.isNotEmpty()) onEvent(ChatEvent.Writing(idx, cur.second.toString(), it)) }
                acc[idx] = Triple(id, cur.second, cur.third)
            }
            return true
        }
        /** The line broke. What was still held back is shown. */
        suspend fun rest() = think.end(false).forEach { onEvent(it) }
        suspend fun end() {
            think.end(acc.isEmpty() && finish != "length" && (whole || finish != null)).forEach { onEvent(it) }
            if (!whole && finish == null) throw CutOff("The connection to $the was lost.")
            if (acc.isNotEmpty()) {
                onEvent(ChatEvent.Calls(acc.entries.sortedBy { it.key }.map { (i, v) ->
                    ToolCall(v.first.ifBlank { "call_$i" }, v.second.toString(), v.third.toString().ifBlank { "{}" })
                }))
            }
            onEvent(ChatEvent.Done(finish, served))
        }
    }

    /** What a question is for, in the words of a computer. */
    private fun use(intent: String) = when (intent) { "batch" -> AskFor.Task; "background" -> AskFor.Small; WARM -> AskFor.Warm; else -> AskFor.Question }

    /**
     * A question to a computer of the person. This is the one place where one leaves, so here it gets its id, and [ComputerDesk.ask] takes up what
     * a lost line left behind. Nothing above sends it again by itself: an [Unreachable] says that nobody had it, and every other end that the
     * caller could take for passing says that it was tried again already.
     */
    private suspend fun computer(id: ComputerId, body: JsonObject, model: String, intent: String, onEvent: suspend (ChatEvent) -> Unit) = coroutineScope {
        val desk = ComputerAsServer.desk(id) ?: throw unreachable(IOException("This phone does not know it."))
        var words = false
        val hears = Hears(model, false, null) { if (it !is ChatEvent.Usage && it !is ChatEvent.Done) words = true; onEvent(if (it is ChatEvent.Done) it.copy(model = ComputerAsServer.signed(it.model, ComputerAsServer.currentName(desk, sv.name))) else it) }
        val heardAt = kotlinx.coroutines.flow.MutableStateFlow(System.nanoTime() / 1_000_000)
        val silence = currentCoroutineContext()[Silence]?.let { s -> launch { s.watch(heardAt) } }
        // What is wrong with an answer is no fault of the line.
        class Through(val why: IOException) : RuntimeException(why)
        val came = okio.Buffer(); var more = true
        try {
            val end = desk.ask(RequestId.new(), body, use(intent)) { piece ->
                heardAt.value = System.nanoTime() / 1_000_000
                came.write(piece)
                while (more && came.indexOf('\n'.code.toByte()) >= 0) more = try { hears.line(came.readUtf8Line()!!) } catch (e: IOException) { throw Through(e) }
            }
            when (end) {
                Asked.Whole -> { if (more && !came.exhausted()) hears.line(came.readUtf8()); hears.end() }
                is Asked.Fault -> throw refused(end.status, Reason.error(end.body), Reason.of(end.body))
                is Asked.Not -> {
                    val end = if (words) end.copy(again = false) else end
                    val why = ComputerAsServer.not(end, sv.name)
                    if (ComputerAsServer.waits(end)) throw Unreachable(null, server = sv.id, said = why)
                    if (end.said == ComputerDesk.Said.TooLarge) throw RhException(why, 413)
                    hears.rest(); throw CutOff(why)
                }
                is Asked.NotSeen -> throw Unreachable(null, server = sv.id, said = ComputerWords.answers(end.by.service, sv.name).title)
                Asked.Nobody -> throw Unreachable(null, server = sv.id, said = ComputerWords.nobody(sv.name))
            }
        } catch (e: Through) { throw once(e.why) } catch (e: IOException) { throw once(e) } finally { silence?.cancel() }
    }
    private fun once(e: IOException) = when {
        e is CutOff -> CutOff(e.message!!, e.cause, again = true)
        e is RhException && e !is SameSign && (e is Broke || e.code == 429 || e.code >= 500) -> Broke(e.message!!, e.code, e.said, again = true)
        else -> e
    }

    private fun final(why: RhException) = why is ServiceFault || why.code in 1..499 || Overflow.parse(why.code, why.said) != null || PhotoRefusal.told(why.code, why.said)

    private fun trace(model: String, messages: JsonArray, tools: JsonArray?, session: String, intent: String) {
        if (app.caboose.BuildConfig.DEBUG) {
            // Hashes and sizes only, never content: enough to see where two turns stop sharing a prefix.
            fun h(x: Any) = java.security.MessageDigest.getInstance("SHA-1").digest(x.toString().toByteArray()).joinToString("") { "%02x".format(it) }.take(8)
            val parts = messages.mapIndexed { i, m -> "$i:${m.jsonObject["role"]?.jsonPrimitive?.contentOrNull?.take(1)}${h(m)}/${m.toString().length}" }
            android.util.Log.d("CabooseReq", "model=$model session=$session intent=$intent tools=${tools?.let { h(it) + "/" + it.size }} msgs=${parts.joinToString(" ")}")
        }
    }

    /** [chatOnce] for a server that takes the Responses format, see [ResponsesBody]. While it has no room and nothing was heard, it is asked again after [waits]. */
    private suspend fun responses(model: String, messages: JsonArray, tools: JsonArray?, session: String, intent: String, toolChoice: String, onEvent: suspend (ChatEvent) -> Unit) {
        if (intent != "interactive") paused[sv.id]?.let { (at, why) -> if (System.currentTimeMillis() - at in 0..PAUSE_MS) throw why }
        trace(model, messages, tools, session, intent)
        val body = ResponsesBody.of(model, messages, tools, toolChoice).toString().toRequestBody("application/json".toMediaType())
        var begun = false
        for (wait in waits + null) try {
            return signed { token ->
                val conn = Connected()
                val call = httpClient.newCall(req(sv.path(ModelJob.Chat), token).tag(Connected::class.java, conn).header("Accept", "text/event-stream").post(body).build())
                watched(call) { heard, lost ->
                    val r = try { call.await() } catch (e: IOException) { throw if (conn.yes && !lost()) e else unreachable(e) }
                    heard()
                    if (r.code != 401) r.reading { read(it, heard, lost) { e -> begun = true; onEvent(e) } }
                    r
                }
            }.let { if (it.code == 401) it.reading { r -> fail(r) } }
                .also { paused.remove(sv.id) }
        } catch (e: ServiceFault) {
            if (e.why == ServiceFault.Why.Usage) paused[sv.id] = System.currentTimeMillis() to e
            if (begun || wait == null || e.why != ServiceFault.Why.Later) throw e
            delay(wait)
        }
    }

    /** [chatOnce] for a model that its server's list says it serves only in the Responses format, with a key. */
    private suspend fun answers(model: String, messages: JsonArray, tools: JsonArray?, session: String, intent: String, toolChoice: String, onEvent: suspend (ChatEvent) -> Unit) {
        trace(model, messages, tools, session, intent)
        val body = ResponsesBody.of(model, messages, tools, toolChoice, grouped = false).toString().toRequestBody("application/json".toMediaType())
        val conn = Connected()
        val call = httpClient.newCall(req(sv.responsesPath).tag(Connected::class.java, conn).own("session", session).own("intent", intent).session(session).header("Accept", "text/event-stream").post(body).build())
        watched(call) { heard, lost ->
            val r = try { call.await() } catch (e: IOException) { throw if (conn.yes && !lost()) e else unreachable(e) }
            r.reading { heard(); read(it, heard, lost, onEvent) }
        }
    }

    private suspend fun read(r: Response, heard: () -> Unit, lost: () -> Boolean, onEvent: suspend (ChatEvent) -> Unit) {
        if (!r.isSuccessful) fail(r)
        val src = r.body.source(); val reader = ResponsesReader()
        while (reader.end == null) {
            val line = try { withContext(Dispatchers.IO) { src.readUtf8Line() } } catch (e: IOException) { throw CutOff("The connection to $the was lost.", if (lost()) java.net.SocketTimeoutException() else e) }
            heard()
            reader.take(line ?: break).forEach { onEvent(it) }
        }
        when (val end = reader.end) {
            is ResponsesReader.End.Failed -> (if (login) ChatGptFault.of(sv.id, 0, end.error, end.said, r.header("x-request-id")) else refused(0, end.error, end.said.ifEmpty { end.error?.let(Reason::text).orEmpty() }))
                .let { throw if (final(it)) it else Broke(it.message!!, it.code, it.said, false) }
            null, is ResponsesReader.End.Broken -> throw CutOff("$The ended the answer before it was complete.")
            else -> {}
        }
    }

    /**
     * Runs [block] on [call] and ends the call when the gateway has gone away under it. A reused connection behind a VPN reports no
     * loss, so a quiet call would otherwise wait for good. Silence alone is never a fault, because a model may think for minutes:
     * after [quietMs] of it a new connection is tried, and only two that fail in a row end the call.
     */
    private suspend fun <T> watched(call: Call, block: suspend (heard: () -> Unit, lost: () -> Boolean) -> T): T = coroutineScope {
        val last = AtomicLong(System.nanoTime()); val gone = AtomicBoolean(false); val done = AtomicBoolean(false)
        val heardAt = kotlinx.coroutines.flow.MutableStateFlow(System.nanoTime() / 1_000_000)
        val silence = currentCoroutineContext()[Silence]?.let { s -> launch { s.watch(heardAt) } }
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
        try { block({ last.set(System.nanoTime()); heardAt.value = System.nanoTime() / 1_000_000 }, gone::get) }
        // A read cut short by Stop is a stop, not a fault to show.
        catch (e: IOException) { currentCoroutineContext().ensureActive(); throw e }
        finally { done.set(true); watch.cancel(); silence?.cancel() }
    }

    /** True when a new connection to the gateway can be made, whatever it answers and however slowly. */
    suspend fun reachable(): Boolean {
        if (sv.computer != null) return ComputerAsServer.look(sv) is Checked.Listed
        val conn = Connected()
        // No token for this: any answer will do.
        if (login) return try { freshClient.newCall(Request.Builder().url(base + sv.listPath).tag(Connected::class.java, conn).get().build()).await().reading { true } } catch (e: IOException) { conn.yes }
        return try { freshClient.newCall(req(sv.listPath).tag(Connected::class.java, conn).get().build()).await().reading { true } } catch (e: IOException) { conn.yes }
    }

    /**
     * Like [reachable], but a proxy or a tunnel that takes the call in place of a server that is off does not count: it answers 502 to 504, or
     * hangs up. One that only takes long does.
     */
    suspend fun answers(): Boolean {
        if (sv.computer != null) return reachable()
        val conn = Connected()
        val ask = if (login) Request.Builder().url(base + sv.listPath) else req(sv.listPath)
        return try { freshClient.newCall(ask.tag(Connected::class.java, conn).get().build()).await().reading { it.code !in 502..504 } }
        catch (e: IOException) { conn.yes && e is java.io.InterruptedIOException }
    }

    suspend fun image(model: String, prompt: String, size: String = "1024x1024", seed: Long? = null): ByteArray {
        val body = buildJsonObject { put("model", model); put("prompt", prompt); /* Which sizes OpenRouter takes depends on the model, and it answers with the picture itself. */ if (sv.service != Service.OpenRouter) { put("size", size); put("n", 1); put("response_format", "b64_json") }; if (seed != null) put("seed", seed) }
        val c = httpClient.newBuilder().readTimeout(10, TimeUnit.MINUTES).build()
        return send(c, req(ModelJob.Images).post(body.toString().toRequestBody("application/json".toMediaType()))) { picture(it) }
    }

    private suspend fun picture(r: Response): ByteArray {
        if (!r.isSuccessful) fail(r)
        val j = withContext(Dispatchers.IO) { Json.parseToJsonElement(r.body.string()).jsonObject }
        currentCoroutineContext()[CostMeter]?.add(j["usage"] as? JsonObject)
        val b64 = j["data"]!!.jsonArray[0].jsonObject["b64_json"]!!.jsonPrimitive.content
        return java.util.Base64.getMimeDecoder().decode(b64)
    }

    private fun editForm(model: String) = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("model", model)

    private fun kind(image: ByteArray) = if (image.size > 1 && image[0] == 0xFF.toByte() && image[1] == 0xD8.toByte()) "image.jpg" to "image/jpeg" else "image.png" to "image/png"

    /** Changes the first of [images] as [words] say, with the others used for it. The size is left out, so the server keeps the shape of the picture. */
    suspend fun edit(model: String, images: List<ByteArray>, words: String, seed: Long? = null): ByteArray {
        val c = httpClient.newBuilder().readTimeout(10, TimeUnit.MINUTES).build()
        if (sv.service == Service.OpenRouter) {
            val body = buildJsonObject {
                put("model", model); put("prompt", words); if (seed != null) put("seed", seed)
                putJsonArray("input_references") { images.forEach { addJsonObject { put("type", "image_url"); putJsonObject("image_url") { put("url", "data:${kind(it).second};base64," + java.util.Base64.getEncoder().encodeToString(it)) } } } }
            }
            return send(c, req(sv.edits).post(body.toString().toRequestBody("application/json".toMediaType()))) { picture(it) }
        }
        val form = editForm(model).addFormDataPart("prompt", words).addFormDataPart("n", "1").addFormDataPart("response_format", "b64_json")
            .apply { if (seed != null) addFormDataPart("seed", "$seed") }
            .apply { images.forEach { val (name, mime) = kind(it); addFormDataPart(if (images.size > 1) "image[]" else "image", name, it.toRequestBody(mime.toMediaType())) } }.build()
        return send(c, req(sv.edits).post(form)) { picture(it) }
    }

    /** What the edits path answers to a request that holds no picture. */
    suspend fun editProbe(model: String): Int {
        val c = httpClient.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
        return send(c, req(sv.edits).post(editForm(model).build())) { it.code }
    }

    suspend fun transcribe(wav: ByteArray, model: String, language: String = ""): String {
        val lang = app.caboose.speech.WhoHears.primaryLanguage(language)
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", model).addFormDataPart("response_format", "json")
            .apply { if (lang.isNotEmpty()) addFormDataPart("language", lang) }
            .addFormDataPart("file", "speech.wav", wav.toRequestBody("audio/wav".toMediaType())).build()
        val c = httpClient.newBuilder().readTimeout(2, TimeUnit.MINUTES).build()
        return send(c, req(ModelJob.Stt).post(form)) {
            if (!it.isSuccessful) fail(it)
            val j = withContext(Dispatchers.IO) { Json.parseToJsonElement(it.body.string()).jsonObject }
            j["text"]?.jsonPrimitive?.contentOrNull.orEmpty().replace(NO_SPEECH, "").trim()
        }
    }

    /** What whisper.cpp writes for silence. */
    private val NO_SPEECH = "[BLANK_AUDIO]"
    private val SHUT = listOf("refused", "connection reset", "unexpected end of stream")

    /** Opens a 16-bit mono PCM stream and its sample rate. Closes the call on error or when the returned stream is closed. */
    suspend fun speechStream(text: String, model: String, voice: String): app.caboose.audio.PcmStream {
        // At OpenRouter every model has voices of its own, and not every model says which.
        val entry = row(model)
        val talks = entry?.speaks == true
        val llama = entry?.llamaCpp == true
        val knownVoices = entry?.voices.orEmpty()
        val by = when {
            talks || sv.service == Service.OpenRouter -> knownVoices.let { if (voice in it) voice else it.firstOrNull() }
            llama -> knownVoices.takeIf { it.isNotEmpty() }?.let { if (voice in it) voice else it.firstOrNull() }
            else -> voice
        }
        val body = buildJsonObject { put("model", model); put("input", text); if (by != null) put("voice", by); put("response_format", "pcm")
            // llama.cpp makes the whole sound first unless it is asked for a stream.
            if (talks) { put("stream", true); put("stream_format", "audio") } }
        val c = httpClient.newBuilder().readTimeout(2, TimeUnit.MINUTES).build()
        val conn = Connected()
        val rq = req(ModelJob.Tts).post(body.toString().toRequestBody("application/json".toMediaType()))
        val call = c.newCall(rq.tag(Connected::class.java, conn).build())
        val resp = coroutineScope {
            val got = AtomicBoolean(false)
            val guard = launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { if (!got.get()) call.cancel() }
            }
            try { call.await() }
            catch (e: IOException) { currentCoroutineContext().ensureActive(); throw if (conn.yes) e else unreachable(e) }
            finally { got.set(true); guard.cancel() }
        }
        if (!resp.isSuccessful) {
            coroutineScope {
                val done = AtomicBoolean(false)
                val guard = launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) {
                    try { awaitCancellation() } finally { if (!done.get()) call.cancel() }
                }
                try { resp.reading { fail(it) } }
                finally { done.set(true); guard.cancel() }
            }
            error("unreachable")
        }
        val rate = resp.header("x-roundhouse-sample-rate")?.toIntOrNull()
            ?: Regex("rate=(\\d+)").find(resp.header("Content-Type").orEmpty())?.groupValues?.get(1)?.toIntOrNull()
            ?: 24000
        return app.caboose.audio.PcmStream(
            rate = rate,
            source = resp.body.byteStream(),
            cancel = { c.dispatcher.executorService.execute { call.cancel() } },
            closeSource = { runCatching { resp.close() } },
        )
    }

    /** Returns 16-bit mono PCM and its sample rate. */
    suspend fun speech(text: String, model: String, voice: String): Pair<ByteArray, Int> = coroutineScope {
        val stream = speechStream(text, model, voice)
        val done = AtomicBoolean(false)
        val guard = launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { if (!done.get()) stream.cancel() }
        }
        try {
            val bytes = withContext(Dispatchers.IO) { stream.use { it.readBytes() } }
            bytes to stream.rate
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw e
        } finally {
            done.set(true); guard.cancel()
            withContext(NonCancellable + Dispatchers.IO) { runCatching { stream.close() } }
        }
    }

    private fun row(model: String) = Catalog.lists.value[sv.id]?.models?.firstOrNull { it.id == model }
    private fun voicesOf(model: String) = row(model)?.voices.orEmpty()

    /** The voices that llama.cpp names for a model that speaks, which its list of models leaves out. Empty when it names none. */
    suspend fun propsVoices(model: String): List<String> = named("/props?model=" + java.net.URLEncoder.encode(model, "UTF-8")).map { it.id }

    /** The voices of [model]. Most servers have one list for all models, a known service or a llama.cpp row with `/props` voices lists them with each one. Empty when there is no such list or no answer. */
    suspend fun voices(model: String = ""): List<Voice> {
        val entry = row(model)
        return if (sv.service != null || entry?.speaks == true || entry?.let { it.llamaCpp && it.voices.isNotEmpty() } == true) voicesOf(model).map { Voice(it) } else named("/v1/audio/voices")
    }
    private suspend fun named(path: String): List<Voice> = try {
        freshClient.newCall(req(path).get().build()).await().reading { if (it.isSuccessful) Voices.parse(withContext(Dispatchers.IO) { it.body.string() }) else emptyList() }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }

    internal companion object {
        /** Only so that a computer has read the beginning before the person asks. */
        const val WARM = "warm"
        const val BUSY = "Too many requests at once, or a budget is used up. Try again later."
        const val FAULT = "The server reported a fault."
        /** When the plan behind a server was used up, and what was said. What nobody is waiting for leaves it alone for a while. */
        private val paused = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, ServiceFault>>()
        /** The session of what belongs to no chat: a look, a key check. */
        private const val NO_CHAT = "caboose"
        private const val PAUSE_MS = 10 * 60_000L
    }
}
