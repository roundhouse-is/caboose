package app.caboose.net

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import app.caboose.data.*
import app.caboose.data.NotStored
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

enum class McpState { Added, Discovering, NeedsSignIn, Connected, Degraded, Failed, Disabled }

/** [detail] is a short line the UI may show; it never holds a token. */
data class ServerStatus(
    val state: McpState,
    val detail: String = "",
    val checkedAt: Long = 0L,
    val lastState: McpState = state,
)

sealed interface BeginResult {
    /** The browser was opened. The answer arrives through [McpAuth.complete]. */
    data object Launched : BeginResult
    /** The server answered without a token. Nothing to sign in to. */
    data object NoAuthRequired : BeginResult
    /** The server cannot register Caboose itself. Ask the user for a client id and call begin again with it. */
    data class NeedsClientId(val reason: String) : BeginResult
    data class Failed(val reason: String) : BeginResult
}

sealed interface CompleteResult {
    data class SignedIn(val serverUrl: String) : CompleteResult
    data class Rejected(val reason: String) : CompleteResult
}

/** What the MCP client asks for before each request. */
interface McpBearer {
    /** Null when this server has no sign-in. Pass the token that just got a 401 as [rejected] to force a refresh. */
    suspend fun token(rejected: String? = null): String?
    /** The server refused a fresh token too. */
    fun refused()
}

/** Code 401 is how the tool registry and the Tools screen tell "sign in" from a plain failure. */
fun NeedsSignInException() = RhException("Sign in again to use this service.", 401)

/**
 * OAuth sign-in for MCP servers: discovery, registration, PKCE authorization code flow, refresh with rotation.
 * Tokens live only in [store]. Nothing in this class logs.
 */
class McpAuth(
    private val store: TokenStore,
    private val engine: OAuthEngine,
    private val browser: (String) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val _states = MutableStateFlow<Map<String, ServerStatus>>(emptyMap())
    /** Status per server, keyed by [key] of its URL. Servers never seen here are Added. */
    val states: StateFlow<Map<String, ServerStatus>> = _states
    private val _lost = MutableStateFlow<Set<String>>(emptySet())
    private class Turned(val tool: String, val challenge: List<String>)
    /** Servers, by [key], whose list was open but whose call answered 401: the tool, and what the service said of its sign-in. */
    private val callAuth = ConcurrentHashMap<String, Turned>()
    /** Servers, by [key], whose sign-in ended by itself. A chat says so until it is back or the user has had enough, see [dismiss]. Signing out is not in here. */
    val lost: StateFlow<Set<String>> = _lost
    fun dismiss(serverUrl: String) {
        val k = key(serverUrl)
        store.get(k)?.let { if (!it.signedIn) store.renew(k, it.copy(quiet = true)) }
        _lost.update { it - k }
    }
    private val locks = ConcurrentHashMap<String, Mutex>()
    /** Told of each failure and each success, for the last fault that the state report keeps. */
    var note: ((String, Throwable?) -> Unit)? = null

    init {
        store.keys().forEach { k ->
            val h = store.held(k); val r = h.value
            if (r != null && !r.signedIn && !r.quiet) _lost.update { it + k }
            set(k, if (h.shut == Opened.NotNow) ServerStatus(McpState.Failed, words(h)) else if (r == null || !r.signedIn) ServerStatus(McpState.NeedsSignIn, words(h).ifEmpty { "Sign in" }) else ServerStatus(McpState.Added))
        }
    }

    private fun words(h: Held<OAuthRecord>) = h.shut.words("sign-in to this service", "Sign in again.").orEmpty()
    private fun set(k: String, s: ServerStatus) = _states.update { cur ->
        val prev = cur[k]
        val last = if (s.state != McpState.Discovering && s.state != McpState.Added && s.state != McpState.Failed) s.state else prev?.lastState ?: s.state
        val at = if (s.state != McpState.Discovering && s.state != McpState.Added && s.state != McpState.Failed) now() else prev?.checkedAt ?: 0L
        cur + (k to s.copy(checkedAt = at, lastState = last))
    }
    /** Writes what the Keystore did not take before. */
    fun reopen() = store.again()
    fun key(serverUrl: String) = runCatching { OAuthUrls.canonical(serverUrl) }.getOrDefault(serverUrl.trim())

    fun status(server: McpServer): ServerStatus =
        if (!server.enabled || server.permission == "off") ServerStatus(McpState.Disabled)
        else _states.value[key(server.url)] ?: ServerStatus(McpState.Added)

    /** The map the Tools screen renders: one status per server row, updated as sign-in and refresh happen. */
    fun statuses(servers: Flow<List<McpServer>>): Flow<Map<Long, ServerStatus>> =
        combine(servers, _states) { list, _ -> list.associate { it.id to status(it) } }

    /** True when there is a sign-in to give up: an open server has none. */
    fun signedIn(serverUrl: String) = store.held(key(serverUrl)).let { it.value?.signedIn == true || it.shut == Opened.NotNow }

    /** True when nothing of the server can be used before a sign-in. One tool that wants it does not take the open ones away. */
    fun needsSignIn(serverUrl: String) = key(serverUrl).let { k -> _states.value[k]?.state == McpState.NeedsSignIn && (!callAuth.containsKey(k) || k in _lost.value) }

    /** Called by the tool registry after listing tools or when a request fails. */
    fun report(serverUrl: String, e: Throwable?) {
        val k = key(serverUrl)
        note?.invoke(k, e)
        when {
            e == null -> { _lost.update { it - k }; if (_states.value[k]?.state != McpState.Degraded && !callAuth.containsKey(k)) set(k, ServerStatus(McpState.Connected)) }
            // The reason a lost sign-in gave is worth more than the 401 that follows it.
            e is RhException && e.code == 401 -> if (k !in _lost.value) set(k, ServerStatus(McpState.NeedsSignIn, "Sign in"))
            else -> set(k, ServerStatus(McpState.Failed, e.unreached().take(120)))
        }
    }

    /** A call answered 401 although the list was open: the server wants a sign-in all the same. */
    fun callRefused(serverUrl: String, tool: String, challenge: List<String>, e: RhException) { callAuth[key(serverUrl)] = Turned(tool, challenge); report(serverUrl, e) }
    /** The tool that was refused works again, as after a key was mended at the service. */
    fun callWorked(serverUrl: String, tool: String) { val k = key(serverUrl); if (callAuth[k]?.tool == tool) { callAuth.remove(k); report(serverUrl, null) } }
    /** The person changed or refreshed the server, so what an earlier call said no longer counts. */
    fun callForgotten(serverUrl: String) { callAuth.remove(key(serverUrl)) }

    /** Opens the browser for [serverUrl]. Pass [clientId] only after NeedsClientId came back. */
    suspend fun begin(serverUrl: String, clientId: String? = null, clientSecret: String = ""): BeginResult {
        val k = key(serverUrl)
        val prev = _states.value[k]
        set(k, ServerStatus(McpState.Discovering))
        try {
            val d = when (val p = engine.probe(serverUrl, refused = callAuth[k]?.challenge)) {
                Probe.Open -> { set(k, ServerStatus(McpState.Added)); return BeginResult.NoAuthRequired }
                is Probe.Protected -> p.discovery
            }
            val old = store.get(k)?.takeIf { it.issuer == d.issuer && it.clientId.isNotEmpty() }
            val reg = when {
                !clientId.isNullOrBlank() -> Registered(clientId.trim(), clientSecret)
                old != null -> Registered(old.clientId, old.clientSecret)
                d.registrationEndpoint == null -> return needsClientId(k, "")
                else -> try { engine.register(d.registrationEndpoint) } catch (e: OAuthException) {
                    if (e.kind == OAuthException.Kind.Network) throw e
                    return needsClientId(k, e.message.orEmpty())
                }
            }
            val rec = OAuthRecord(key(serverUrl), d.resource, d.issuer, d.authorizationEndpoint, d.tokenEndpoint, reg.clientId, reg.clientSecret, d.scope)
            val verifier = Pkce.verifier(); val state = Pkce.state()
            store.putPending(PendingAuth(state, verifier, now(), rec))
            set(k, ServerStatus(McpState.NeedsSignIn, "Waiting for the browser"))
            browser(engine.authorizationUrl(rec, Pkce.challenge(verifier), state))
            return BeginResult.Launched
        } catch (e: OAuthException) {
            set(k, prev?.takeIf { it.state == McpState.NeedsSignIn } ?: ServerStatus(McpState.Failed, e.unreached()))
            return BeginResult.Failed(e.unreached())
        } catch (e: NotStored) {
            set(k, prev ?: ServerStatus(McpState.Failed, e.message.orEmpty()))
            return BeginResult.Failed(e.message.orEmpty())
        } catch (e: IllegalArgumentException) {
            set(k, ServerStatus(McpState.Failed, "Not a valid address"))
            return BeginResult.Failed("Not a valid address")
        }
    }

    private fun needsClientId(k: String, why: String): BeginResult {
        set(k, ServerStatus(McpState.NeedsSignIn, "Needs a client id"))
        return BeginResult.NeedsClientId(why)
    }

    /** Takes the redirect the browser sent back to `is.roundhouse.caboose:/oauth`. Safe to call with anything. */
    suspend fun complete(redirectUri: String): CompleteResult {
        val q = runCatching { parseQuery(URI(redirectUri)) }.getOrNull() ?: return CompleteResult.Rejected("That was not a sign-in reply.")
        val p = store.takePending(q["state"].orEmpty())
        // Lookup by state is the check: a reply whose state we did not issue, or already used, finds nothing.
        if (p == null || !MessageDigest.isEqual(p.state.toByteArray(), q["state"].orEmpty().toByteArray()) || now() - p.createdAt > SealedTokenStore.PENDING_MS)
            return CompleteResult.Rejected("This sign-in reply does not match a request from Caboose.")
        val k = key(p.record.serverUrl)
        q["iss"]?.let { if (OAuthUrls.trimSlash(it) != OAuthUrls.trimSlash(p.record.issuer)) return fail(k, "The sign-in reply came from a different service.") }
        q["error"]?.let { return fail(k, if (it == "access_denied") "Sign-in was cancelled." else "The service refused the sign-in.") }
        val code = q["code"]?.takeIf { it.isNotEmpty() } ?: return fail(k, "The sign-in reply had no code.")
        return try {
            val t = engine.exchange(p.record, code, p.verifier)
            store.put(k, p.record.copy(accessToken = t.access, refreshToken = t.refresh, expiresAt = expiry(t), scope = t.scope.ifEmpty { p.record.scope }))
            callAuth.remove(k)
            set(k, ServerStatus(McpState.Connected)); _lost.update { it - k }
            CompleteResult.SignedIn(p.record.serverUrl)
        } catch (e: OAuthException) { fail(k, e.message.orEmpty()) } catch (e: NotStored) { fail(k, e.message.orEmpty()) }
    }

    /** For the redirect activity, which cannot wait on the network. */
    fun completeInBackground(redirectUri: String) { scope.launch { complete(redirectUri) } }

    private fun fail(k: String, why: String): CompleteResult {
        set(k, ServerStatus(McpState.NeedsSignIn, why)); return CompleteResult.Rejected(why)
    }

    private fun expiry(t: Tokens) = if (t.expiresInSec > 0) now() + t.expiresInSec * 1000 else 0L

    suspend fun signOut(serverUrl: String) {
        val k = key(serverUrl)
        locks.computeIfAbsent(k) { Mutex() }.withLock { store.remove(k) }
        callAuth.remove(k); _states.update { it - k }; _lost.update { it - k }
    }
    suspend fun signOut(server: McpServer) = signOut(server.url)

    fun bearer(serverUrl: String): McpBearer {
        val k = key(serverUrl)
        return object : McpBearer {
            override suspend fun token(rejected: String?) = accessToken(k, rejected)
            override fun refused() { hold(k, "The service did not accept the new sign-in.") }
        }
    }

    /** Two refusals can be a bad hour of the service. What renews the sign-in stays, so that a later try needs no new one. */
    private fun hold(k: String, why: String) {
        val r = store.get(k)?.takeIf { it.refreshToken.isNotEmpty() } ?: return lose(k, why)
        store.renew(k, r.copy(accessToken = "", expiresAt = 0))
        _lost.update { it + k }
        set(k, ServerStatus(McpState.NeedsSignIn, why))
    }

    private fun lose(k: String, why: String) {
        store.get(k)?.let { store.renew(k, it.copy(accessToken = "", refreshToken = "", expiresAt = 0)) }
        _lost.update { it + k }
        set(k, ServerStatus(McpState.NeedsSignIn, why))
    }

    /** One refresh at a time per server: with rotation, a second use of the old refresh token would end the grant. */
    private suspend fun accessToken(k: String, rejected: String?): String? = locks.computeIfAbsent(k) { Mutex() }.withLock {
        val h = store.held(k)
        // Without a token the service would answer that nobody is signed in.
        if (h.shut == Opened.NotNow) throw KeyShut(words(h))
        val r = h.value ?: return@withLock null
        if (!r.signedIn) throw NeedsSignInException()
        val fresh = r.accessToken.isNotEmpty() && r.accessToken != rejected && (r.expiresAt == 0L || r.expiresAt - EARLY_MS > now())
        if (fresh) return@withLock r.accessToken
        if (r.refreshToken.isEmpty()) { lose(k, "The sign-in expired."); throw NeedsSignInException() }
        try {
            val t = engine.refresh(r, r.refreshToken)
            // A server that rotates sends a new refresh token; one that does not keeps the old one valid.
            store.renew(k, r.copy(accessToken = t.access, refreshToken = t.refresh.ifEmpty { r.refreshToken }, expiresAt = expiry(t)))
            callAuth.remove(k)
            if (_states.value[k]?.state == McpState.Degraded) set(k, ServerStatus(McpState.Connected))
            t.access
        } catch (e: OAuthException) {
            when {
                e.kind == OAuthException.Kind.InvalidGrant -> { lose(k, "The sign-in expired."); throw NeedsSignInException() }
                e.kind == OAuthException.Kind.Network && r.accessToken.isNotEmpty() && r.accessToken != rejected && (r.expiresAt == 0L || r.expiresAt > now()) -> {
                    set(k, ServerStatus(McpState.Degraded, "Could not refresh the sign-in")); r.accessToken
                }
                else -> { set(k, ServerStatus(McpState.Failed, e.unreached())); throw RhException(e.unreached()) }
            }
        }
    }

    private fun parseQuery(u: URI): Map<String, String> =
        (u.rawQuery ?: "").split('&').filter { it.contains('=') }.associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }

    companion object {
        const val EARLY_MS = 60_000L
        @Volatile private var inst: McpAuth? = null

        fun get(ctx: Context): McpAuth = inst ?: synchronized(this) {
            inst ?: McpAuth(SealedTokenStore(ctx.applicationContext), OAuthEngine(Http.client.newBuilder().callTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build()), customTab(ctx.applicationContext)).also { a ->
                a.note = { k, e -> if (e == null) app.caboose.agent.SelfHelpFaults.clear(ctx, "services", k) else app.caboose.agent.SelfHelpFaults.record(ctx, "services", k, e.message.orEmpty().ifBlank { e.javaClass.simpleName }) }
                inst = a
            }
        }

        private fun customTab(app: Context): (String) -> Unit = { url ->
            val i = CustomTabsIntent.Builder().build()
            i.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            i.launchUrl(app, Uri.parse(url))
        }
    }
}
