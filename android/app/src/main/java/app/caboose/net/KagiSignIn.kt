package app.caboose.net

import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import app.caboose.BuildConfig
import app.caboose.agent.SearchHub
import app.caboose.agent.SearchKind
import app.caboose.data.Held
import app.caboose.data.Late
import app.caboose.data.NotStored
import app.caboose.data.Opened
import app.caboose.data.Prefs
import app.caboose.data.SecretBox
import app.caboose.data.VaultBox
import app.caboose.data.held
import app.caboose.data.keep
import app.caboose.data.words
import app.caboose.mail.Kv
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.io.IOException

@Serializable
data class KagiExtraTool(val name: String, val title: String = "", val description: String = "")

@Serializable
data class KagiSession(
    val mcpUrl: String,
    val resource: String,
    val issuer: String,
    val tokenEndpoint: String,
    val revocationEndpoint: String? = null,
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAt: Long = 0L,
    val scope: String = "",
    val extraTools: List<KagiExtraTool> = emptyList(),
    val quiet: Boolean = false,
) {
    val signedIn: Boolean get() = accessToken.isNotEmpty() || refreshToken.isNotEmpty()
    override fun toString() = "KagiSession(redacted)"
}

@Serializable
data class PendingKagiAuth(
    val state: String,
    val verifier: String,
    val port: Int,
    val at: Long,
    val discovery: KagiAuth.Discovery,
) {
    override fun toString() = "PendingKagiAuth(redacted)"
}

/** Sealed Kagi session and pending PKCE state, excluded from Android backups by file name (`kagi_auth.xml`). */
class KagiStore(private val kv: Kv, private val box: SecretBox = VaultBox) {
    private val json = Json { ignoreUnknownKeys = true }

    fun get(): KagiSession? = held().value

    fun held(): Held<KagiSession> = late.get(SESSION)?.let { Held(it) } ?: box.held(kv.get(SESSION), json)

    private val late = Late<KagiSession> { key, s -> kv.put(key, box.keep(json.encodeToString(s))) }
    fun put(s: KagiSession) = late.put(SESSION, s)
    /** [put] for what changed without the person. */
    fun renew(s: KagiSession) = late.renew(SESSION, s)
    fun again() = late.again()

    fun clear() {
        late.drop(SESSION)
        kv.remove(SESSION)
    }

    fun putPending(p: PendingKagiAuth) {
        kv.put(PENDING, box.keep(json.encodeToString(p)))
    }

    fun getPending(now: Long): PendingKagiAuth? = kv.get(PENDING)?.let {
        runCatching { json.decodeFromString<PendingKagiAuth>(box.open(it)) }.getOrNull()
    }?.takeIf { now - it.at in 0..PendingStore.TTL_MS }

    fun clearPending() {
        kv.remove(PENDING)
    }

    companion object {
        /** Named in res/xml/backup_rules.xml and data_extraction_rules.xml. */
        const val FILE = "kagi_auth"
        private const val SESSION = "session"
        private const val PENDING = "pending"
    }
}

class KagiController(
    private val store: KagiStore,
    private val http: OkHttpClient = Http.fresh,
    private val now: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val onSearchBy: (String) -> Unit = {},
) {
    sealed interface Status {
        data object Idle : Status
        data class Waiting(val again: Boolean = false, val deviceOffered: Boolean = false) : Status
        data class DeviceCode(val uri: String, val code: String, val expiresAt: Long) : Status
        data object Working : Status
        data object SignedIn : Status
        data object FamilyMember : Status
        data object NoCredit : Status
        data object Cancelled : Status
        data object ClientRefused : Status
        data object Offline : Status
        data class Failed(val title: String, val line: String) : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status

    private val first = store.held()
    private val _session = MutableStateFlow(first.value)
    val session: StateFlow<KagiSession?> = _session

    private val _shut = MutableStateFlow(first.shut)
    /** Why there is no [session] although one is saved. */
    val shut: StateFlow<Opened?> = _shut

    private val _lost = MutableStateFlow(first.value?.let { !it.signedIn && !it.quiet } == true)
    val lost: StateFlow<Boolean> = _lost

    private val _signOutNote = MutableStateFlow(false)
    val signOutNote: StateFlow<Boolean> = _signOutNote

    private val refreshLock = Mutex()
    private var ear: Loopback? = null
    private var waitJob: Job? = null
    private var deviceJob: Job? = null
    private var lastDiscovery: KagiAuth.Discovery? = null
    private var resumed = false

    val isSignedIn: Boolean get() = _session.value?.signedIn == true

    private fun show(s: KagiSession?) {
        _session.value = s
        _shut.value = null
    }

    /** Looks again at a session that did not open. */
    fun reopen() {
        store.again()
        if (_shut.value != Opened.NotNow) return
        val h = store.held()
        _session.value = h.value
        _shut.value = h.shut
        _lost.value = h.value?.let { !it.signedIn && !it.quiet } == true
    }

    fun begin(
        mcpUrl: String = KagiAuth.mcpUrl(),
        openBrowser: (String) -> Boolean,
        startForeground: () -> Unit = {},
        stopForeground: () -> Unit = {},
        bringToFront: () -> Unit = {},
        canListen: Boolean = ServiceBuild.listens,
    ) {
        stopWait()
        _signOutNote.value = false
        _status.value = Status.Working
        scope.launch {
            val d = try {
                KagiAuth.discover(mcpUrl, http)
            } catch (e: OAuthException) {
                if (e.kind == OAuthException.Kind.Network) {
                    _status.value = Status.Offline
                } else {
                    _status.value = Status.Failed("Not signed in", e.message ?: "Could not start Kagi sign-in.")
                }
                return@launch
            }
            lastDiscovery = d
            val l = if (canListen) Loopback.open(path = KagiAuth.PATH) else null
            if (l == null) {
                if (d.deviceAuthorizationEndpoint != null) {
                    startDeviceCodeInternal(d)
                } else {
                    _status.value = Status.Failed(
                        "Not signed in",
                        "This phone did not let Caboose wait for the browser. Use a key instead.",
                    )
                }
                return@launch
            }
            val verifier = Pkce.verifier()
            val state = Pkce.state()
            val pending = PendingKagiAuth(state, verifier, l.port, now(), d)
            try { store.putPending(pending) } catch (e: NotStored) { l.close(); _status.value = Status.Failed("Not signed in", e.message.orEmpty()); return@launch }
            _status.value = Status.Waiting(again = false, deviceOffered = d.deviceAuthorizationEndpoint != null)
            startForeground()
            listen(l, pending, bringToFront, stopForeground)
            val page = KagiAuth.authorizationUrl(d, l.callback, Pkce.challenge(verifier), state)
            if (!openBrowser(page)) {
                cancel(stopForeground)
                _status.value = Status.Failed("Not signed in", "No browser could open the page.")
            }
        }
    }

    fun resume(bringToFront: () -> Unit = {}, stopForeground: () -> Unit = {}) {
        if (resumed) return
        resumed = true
        if (_status.value != Status.Idle) return
        val p = store.getPending(now()) ?: run { store.clearPending(); return }
        lastDiscovery = p.discovery
        _status.value = Status.Waiting(again = true, deviceOffered = p.discovery.deviceAuthorizationEndpoint != null)
        Loopback.open(p.port, KagiAuth.PATH)?.let { listen(it, p, bringToFront, stopForeground) }
    }

    private fun listen(
        l: Loopback,
        p: PendingKagiAuth,
        bringToFront: () -> Unit,
        stopForeground: () -> Unit,
    ) {
        ear = l
        waitJob = scope.launch {
            try {
                val target = withTimeoutOrNull(PendingStore.TTL_MS) { l.one(ModelSignIn.PAGE) }
                    ?: return@launch
                bringToFront()
                handleCallback(target, l.callback, p)
            } finally {
                l.close()
                stopForeground()
            }
        }
    }

    suspend fun handleCallback(
        target: String,
        redirectUri: String,
        pendingOverride: PendingKagiAuth? = null,
    ) {
        val p = pendingOverride ?: store.getPending(now())
        store.clearPending()
        if (p == null) {
            _status.value = Status.Failed("Not signed in", "The sign-in took too long. Start again.")
            return
        }
        when (val reply = KagiAuth.parseReply(target, p.state, p.discovery.issuer)) {
            KagiAuth.Reply.Stranger -> {
                KagiSpike.record(KagiSpikeReport.LOOPBACK, SpikeRowState.Failed, note = "stranger_state")
                _status.value = Status.Failed(
                    "Not signed in",
                    "The answer did not belong to this sign-in, so it was not used. Nothing was changed.",
                )
            }
            KagiAuth.Reply.Denied -> {
                KagiSpike.record(KagiSpikeReport.LOOPBACK, SpikeRowState.Passed, note = "cancelled")
                _status.value = Status.Cancelled
            }
            is KagiAuth.Reply.Refused -> {
                KagiSpike.record(KagiSpikeReport.LOOPBACK, SpikeRowState.Failed, note = "auth_${reply.code}")
                _status.value = Status.ClientRefused
            }
            is KagiAuth.Reply.Code -> {
                _status.value = Status.Working
                finishWithCode(p.discovery, reply.code, p.verifier, redirectUri)
            }
        }
    }

    private suspend fun finishWithCode(
        d: KagiAuth.Discovery,
        code: String,
        verifier: String,
        redirectUri: String,
        viaDeviceCode: Boolean = false,
    ) {
        try {
            val (httpStatus, tokens) = KagiAuth.exchange(d, code, verifier, redirectUri, http)
            KagiSpike.record(
                KagiSpikeReport.LOOPBACK,
                if (viaDeviceCode) SpikeRowState.Fallback else SpikeRowState.Passed,
                httpStatus = httpStatus,
                note = if (viaDeviceCode) "device_code_ok" else "loopback_ok",
            )
            finishWithTokens(d, tokens)
        } catch (e: OAuthException) {
            KagiSpike.record(
                KagiSpikeReport.LOOPBACK,
                SpikeRowState.Failed,
                note = e.fine.ifBlank { e.kind.name.lowercase() },
            )
            _status.value = when {
                e.kind == OAuthException.Kind.Network -> Status.Offline
                e.fine == "invalid_client" || e.fine == "unauthorized_client" -> Status.ClientRefused
                else -> Status.Failed("Not signed in", e.message ?: "Could not finish Kagi sign-in.")
            }
        }
    }

    private suspend fun finishWithTokens(d: KagiAuth.Discovery, tokens: Tokens) {
        when (val check = KagiAuth.checkMcpAccess(tokens.access, d.mcpUrl, http)) {
            is KagiAuth.McpCheck.Ok -> {
                val extra = check.extraTools.map { KagiExtraTool(it.name, it.title, it.description) }
                val saved = KagiSession(
                    mcpUrl = d.mcpUrl,
                    resource = d.resource,
                    issuer = d.issuer,
                    tokenEndpoint = d.tokenEndpoint,
                    revocationEndpoint = d.revocationEndpoint,
                    accessToken = tokens.access,
                    refreshToken = tokens.refresh,
                    expiresAt = expiry(tokens),
                    scope = tokens.scope.ifBlank { d.scope },
                    extraTools = extra,
                    quiet = false,
                )
                try { store.put(saved) } catch (e: NotStored) { _status.value = Status.Failed("Not signed in", e.message.orEmpty()); return }
                show(saved)
                _lost.value = false
                onSearchBy(SearchKind.Kagi.id)
                SearchHub.reset()
                _status.value = Status.SignedIn
            }
            // The new sign-in was never kept, so one from before stays and goes on working.
            is KagiAuth.McpCheck.FamilyMember -> {
                KagiSpike.record(
                    KagiSpikeReport.ERROR_SHAPE,
                    SpikeRowState.Passed,
                    httpStatus = check.httpStatus,
                    note = "family_${check.stage}_${check.safeCode}".trimEnd('_'),
                )
                _status.value = Status.FamilyMember
            }
            is KagiAuth.McpCheck.Refused -> {
                KagiSpike.record(
                    KagiSpikeReport.ERROR_SHAPE,
                    SpikeRowState.Passed,
                    httpStatus = check.httpStatus,
                    note = "refused_${check.stage}_${check.safeCode}".trimEnd('_'),
                )
                _status.value = Status.Failed("Not signed in", "Kagi did not accept the new sign-in. Try again.")
            }
            is KagiAuth.McpCheck.NoCredit -> {
                KagiSpike.record(
                    KagiSpikeReport.ERROR_SHAPE,
                    SpikeRowState.Passed,
                    httpStatus = check.httpStatus,
                    note = "nocredit_${check.stage}",
                )
                _status.value = Status.NoCredit
            }
            is KagiAuth.McpCheck.Failed -> {
                KagiSpike.record(
                    KagiSpikeReport.ERROR_SHAPE,
                    SpikeRowState.Failed,
                    httpStatus = check.httpStatus.takeIf { it > 0 },
                    note = "check_${check.stage}",
                )
                _status.value = if (check.why == "No connection") Status.Offline else Status.Failed("Not signed in", check.why)
            }
        }
    }

    fun startDeviceCode(mcpUrl: String = KagiAuth.mcpUrl(), stopForeground: () -> Unit = {}) {
        stopWait()
        stopForeground()
        _status.value = Status.Working
        scope.launch {
            val d = lastDiscovery ?: try {
                KagiAuth.discover(mcpUrl, http).also { lastDiscovery = it }
            } catch (e: OAuthException) {
                _status.value = if (e.kind == OAuthException.Kind.Network) Status.Offline else Status.Failed("Not signed in", e.message ?: "Could not reach Kagi.")
                return@launch
            }
            startDeviceCodeInternal(d)
        }
    }

    private suspend fun startDeviceCodeInternal(d: KagiAuth.Discovery) {
        if (d.deviceAuthorizationEndpoint == null) {
            _status.value = Status.Failed("Not signed in", "Kagi did not offer a device code. Use a key instead.")
            return
        }
        val grant = try {
            KagiAuth.startDeviceCode(d, http)
        } catch (e: OAuthException) {
            _status.value = if (e.kind == OAuthException.Kind.Network) Status.Offline else Status.Failed("Not signed in", e.message ?: "Could not get a device code.")
            return
        }
        val deadline = now() + grant.expiresInSec * 1000L
        _status.value = Status.DeviceCode(grant.verificationUri, grant.userCode, deadline)
        deviceJob = scope.launch {
            var waitSec = grant.intervalSec
            while (now() < deadline) {
                delay(waitSec * 1000L)
                when (val poll = KagiAuth.pollDeviceCode(d, grant.deviceCode, http)) {
                    KagiAuth.DevicePoll.Pending -> {}
                    KagiAuth.DevicePoll.SlowDown -> waitSec += 5L
                    KagiAuth.DevicePoll.Expired -> {
                        _status.value = Status.Failed("Code expired", "The 5-minute code expired. Try again.")
                        return@launch
                    }
                    KagiAuth.DevicePoll.Denied -> {
                        _status.value = Status.Cancelled
                        return@launch
                    }
                    is KagiAuth.DevicePoll.Ready -> {
                        KagiSpike.record(KagiSpikeReport.LOOPBACK, SpikeRowState.Fallback, 200, "device_code_ok")
                        _status.value = Status.Working
                        finishWithTokens(d, poll.tokens)
                        return@launch
                    }
                    is KagiAuth.DevicePoll.Failed -> {
                        _status.value = Status.Failed("Not signed in", "Kagi refused the code (${poll.httpStatus}).")
                        return@launch
                    }
                }
            }
            _status.value = Status.Failed("Code expired", "The 5-minute code expired. Try again.")
        }
    }

    fun cancel(stopForeground: () -> Unit = {}) {
        stopWait()
        store.clearPending()
        stopForeground()
        _status.value = Status.Idle
    }

    fun resetStatus() {
        val st = _status.value
        if (st !is Status.Waiting && st !is Status.Working && st !is Status.DeviceCode) {
            _status.value = Status.Idle
        }
    }

    fun dismissSignOutNote() {
        _signOutNote.value = false
    }

    fun dismissLost() {
        store.get()?.let {
            if (!it.signedIn) {
                val updated = it.copy(quiet = true)
                store.renew(updated)
                show(updated)
            }
        }
        _lost.value = false
    }

    suspend fun signOut(clearChoice: Boolean = true) {
        stopWait()
        store.clearPending()
        val cur = refreshLock.withLock {
            val s = store.get()
            store.clear()
            show(null)
            _lost.value = false
            s
        }
        if (cur != null && cur.refreshToken.isNotEmpty()) {
            KagiAuth.revoke(cur.revocationEndpoint, cur.refreshToken, http)
        }
        if (clearChoice) onSearchBy("")
        SearchHub.reset()
        _signOutNote.value = true
        _status.value = Status.Idle
    }

    fun bearerIfSignedIn(): McpBearer? = if (isSignedIn || _shut.value == Opened.NotNow) bearer() else null

    fun bearer(): McpBearer = object : McpBearer {
        override suspend fun token(rejected: String?): String? = accessToken(rejected)
        override fun refused() {
            lose("Kagi did not accept the sign-in.", renews = true)
        }
    }

    /** [renews]: two refusals can be a bad hour of Kagi. What renews the sign-in stays, so that the next search tries it by itself. */
    private fun lose(why: String, renews: Boolean = false) {
        val cur = store.get()
        if (cur != null) {
            val cleared = cur.copy(accessToken = "", refreshToken = if (renews) cur.refreshToken else "", expiresAt = 0L, quiet = false)
            store.renew(cleared)
            show(cleared)
        }
        _lost.value = true
        _status.value = Status.Failed("Kagi signed out", why)
    }

    private suspend fun accessToken(rejected: String?): String? = refreshLock.withLock {
        reopen()
        val h = store.held()
        if (h.shut == Opened.NotNow) throw app.caboose.data.KeyShut(words(h.shut).orEmpty())
        val s = h.value ?: return@withLock null
        if (!s.signedIn) throw NeedsSignInException()
        val fresh = s.accessToken.isNotEmpty() && s.accessToken != rejected && (s.expiresAt == 0L || s.expiresAt - EARLY_MS > now())
        if (fresh) return@withLock s.accessToken
        if (s.refreshToken.isEmpty()) {
            lose("Kagi signed out. Sign in again.")
            throw NeedsSignInException()
        }
        try {
            val (_, t) = KagiAuth.refresh(s.tokenEndpoint, s.resource, s.refreshToken, http)
            val updated = s.copy(
                accessToken = t.access,
                refreshToken = t.refresh.ifEmpty { s.refreshToken },
                expiresAt = expiry(t),
                scope = t.scope.ifBlank { s.scope },
                quiet = false,
            )
            store.renew(updated)
            show(updated)
            if (_lost.value) { _lost.value = false; if (_status.value is Status.Failed) _status.value = Status.Idle }
            t.access
        } catch (e: OAuthException) {
            when {
                e.kind == OAuthException.Kind.InvalidGrant -> {
                    lose("Kagi signed out. Sign in again.")
                    throw NeedsSignInException()
                }
                e.kind == OAuthException.Kind.Network && s.accessToken.isNotEmpty() && s.accessToken != rejected && (s.expiresAt == 0L || s.expiresAt > now()) -> s.accessToken
                else -> throw RhException(e.message ?: "Could not reach Kagi.")
            }
        }
    }

    /** Debug spike probe #2: checks whether the current signed-in token also works on Kagi's v1 REST search endpoint. */
    suspend fun runSpikeRestProbe(): Int? {
        val token = runCatching { accessToken(null) }.getOrNull() ?: return null
        return try {
            val code = KagiAuth.probeRestWithToken(token, KagiAuth.restBase(), http)
            val state = if (code in 200..299) SpikeRowState.Passed else SpikeRowState.Fallback
            val note = if (code in 200..299) "rest_accepted" else "mcp_only"
            KagiSpike.record(KagiSpikeReport.REST_TOKEN, state, httpStatus = code, note = note)
            code
        } catch (e: IOException) {
            KagiSpike.record(KagiSpikeReport.REST_TOKEN, SpikeRowState.Failed, note = "network")
            null
        }
    }

    /** Debug spike probe #5: checks whether a refused key fails at initialize or tools/list. */
    suspend fun runSpikeRefusedKeyProbe(): KagiAuth.McpCheck {
        val res = KagiAuth.probeRefusedKeyInit(KagiAuth.mcpUrl(), http)
        when (res) {
            is KagiAuth.McpCheck.FamilyMember -> KagiSpike.record(
                KagiSpikeReport.REFUSED_KEY_INIT,
                SpikeRowState.Passed,
                httpStatus = res.httpStatus,
                note = "refused_at_${res.stage}",
            )
            is KagiAuth.McpCheck.Refused -> KagiSpike.record(
                KagiSpikeReport.REFUSED_KEY_INIT,
                SpikeRowState.Passed,
                httpStatus = res.httpStatus,
                note = "refused_at_${res.stage}",
            )
            is KagiAuth.McpCheck.Failed -> KagiSpike.record(
                KagiSpikeReport.REFUSED_KEY_INIT,
                SpikeRowState.Fallback,
                httpStatus = res.httpStatus.takeIf { it > 0 },
                note = "failed_at_${res.stage}",
            )
            else -> KagiSpike.record(KagiSpikeReport.REFUSED_KEY_INIT, SpikeRowState.Fallback, note = "unexpected_ok")
        }
        return res
    }

    internal fun seedDebug(session: KagiSession?, status: Status, lost: Boolean = false, signOutNote: Boolean = false) {
        if (!BuildConfig.DEBUG) return
        stopWait()
        if (session == null) store.clear() else store.put(session)
        show(session)
        _lost.value = lost
        _signOutNote.value = signOutNote
        _status.value = status
    }

    private fun stopWait() {
        waitJob?.cancel(); waitJob = null
        deviceJob?.cancel(); deviceJob = null
        ear?.close(); ear = null
    }

    private fun expiry(t: Tokens): Long = if (t.expiresInSec > 0) now() + t.expiresInSec * 1000L else 0L

    companion object {
        const val EARLY_MS = 60_000L
        fun words(shut: Opened?): String? = shut.words("sign-in to Kagi", "Sign in again.")
    }
}

/** App-wide Kagi sign-in controller, backed by Keystore-sealed preferences (`kagi_auth.xml`). */
object KagiSignIn {
    @Volatile private var inst: KagiController? = null

    fun attach(ctx: Context): KagiController = inst ?: synchronized(this) {
        inst ?: run {
            val app = ctx.applicationContext
            KagiController(
                store = KagiStore(SureKv(app, KagiStore.FILE)),
                onSearchBy = { by -> Prefs.get(app).update { it.copy(searchBy = by) } },
            ).also { inst = it }
        }
    }

    private fun req(ctx: Context): KagiController = attach(ctx)

    val status: StateFlow<KagiController.Status>? get() = inst?.status
    val session: StateFlow<KagiSession?>? get() = inst?.session
    val lost: StateFlow<Boolean>? get() = inst?.lost

    fun controller(ctx: Context): KagiController = req(ctx)
    fun isSignedIn(): Boolean = inst?.isSignedIn == true
    fun shut(): Opened? = inst?.shut?.value
    fun words(): String? = KagiController.words(shut())
    fun isLost(): Boolean = inst?.lost?.value == true
    fun bearerIfSignedIn(): McpBearer? = inst?.bearerIfSignedIn()
    fun extraTools(): List<KagiExtraTool> = inst?.session?.value?.extraTools.orEmpty()

    fun begin(ctx: Context) {
        val c = req(ctx)
        val app = ctx.applicationContext
        c.begin(
            openBrowser = { url ->
                runCatching {
                    val i = CustomTabsIntent.Builder().build()
                    if (ctx !is android.app.Activity) i.intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    i.launchUrl(ctx, Uri.parse(url))
                }.isSuccess
            },
            startForeground = { SignInService.start(app, "Kagi") },
            stopForeground = { SignInService.stop(app) },
            bringToFront = { ModelSignIn.front(app) },
        )
    }

    fun resume(ctx: Context): Boolean {
        val c = req(ctx)
        val app = ctx.applicationContext
        c.resume(
            bringToFront = { ModelSignIn.front(app) },
            stopForeground = { SignInService.stop(app) },
        )
        return (c.status.value as? KagiController.Status.Waiting)?.again == true
    }

    fun startDeviceCode(ctx: Context) = req(ctx).startDeviceCode(stopForeground = { SignInService.stop(ctx.applicationContext) })
    fun cancel(ctx: Context) = req(ctx).cancel { SignInService.stop(ctx.applicationContext) }
    suspend fun signOut(ctx: Context, clearChoice: Boolean = true) = req(ctx).signOut(clearChoice)
    fun resetStatus(ctx: Context) = req(ctx).resetStatus()
    fun dismissLost(ctx: Context) = req(ctx).dismissLost()
    fun dismissSignOutNote(ctx: Context) = req(ctx).dismissSignOutNote()
}
