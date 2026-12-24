package app.caboose.net

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.caboose.MainActivity
import app.caboose.R
import app.caboose.agent.Catalog
import app.caboose.data.Address
import app.caboose.data.NotStored
import app.caboose.data.Prefs
import app.caboose.data.SecretBox
import app.caboose.data.VaultBox
import app.caboose.data.keep
import app.caboose.mail.Kv
import app.caboose.mail.PrefsKv
import app.caboose.ui.GatewayLink
import app.caboose.ui.Link
import app.caboose.work.Notif
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** A sign-in that waits for the browser. [port] is 0 when the page ends with a code to copy. */
@Serializable
data class PendingModelSignIn(val state: String, val verifier: String, val port: Int, val limit: Int, val at: Long) {
    override fun toString() = "PendingModelSignIn(redacted)"
}

/** Kept sealed, so that a sign-in still ends well when Android closed the app behind the browser. It holds no key. */
class PendingStore(private val kv: Kv, private val box: SecretBox = VaultBox) {
    fun put(p: PendingModelSignIn) = kv.put(KEY, box.keep(Json.encodeToString(p)))
    fun get(now: Long): PendingModelSignIn? = kv.get(KEY)?.let { runCatching { Json.decodeFromString<PendingModelSignIn>(box.open(it)) }.getOrNull() }?.takeIf { now - it.at in 0..TTL_MS }
    fun clear() = kv.remove(KEY)

    companion object {
        /** Named in res/xml/backup_rules.xml and data_extraction_rules.xml. */
        const val FILE = "model_sign_in"
        private const val KEY = "pending"
        /** Time to make an account and come back. The code itself lives ten minutes from the moment it is given. */
        const val TTL_MS = 20 * 60_000L
    }
}

/** The round trip to OpenRouter's sign-in page: PKCE in a browser tab, back through [Loopback] or a code to paste. */
object ModelSignIn {
    sealed interface Status {
        data object Idle : Status
        /** The browser is or was open. [code]: the page ends with a code. [again]: the app was closed meanwhile. [limit]: what was chosen. */
        data class Waiting(val code: Boolean, val limit: Int, val again: Boolean = false) : Status
        data object Working : Status
        data class Done(val server: String) : Status
        data class Failed(val title: String, val line: String) : Status
    }

    const val NOT_SIGNED_IN = "Not signed in"
    const val NOTHING_CHANGED = "Nothing was changed."

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status
    /** The account behind the last sign-in, as the service described it. */
    val account = MutableStateFlow<OpenRouter.Account?>(null)
    private var ear: Loopback? = null
    private var wait: Job? = null
    private var resumed = false

    private fun store(ctx: Context) = PendingStore(PrefsKv(ctx.applicationContext, PendingStore.FILE))

    /** Opens the page with [limit] dollars filled in. With [code] it ends with a code to copy, which is also the way when the phone lets no app listen. [ctx] is the screen, so that the browser tab lies over it. */
    fun begin(ctx: Context, limit: Int, code: Boolean = false) {
        stop()
        val verifier = Pkce.verifier(); val state = Pkce.state()
        val l = if (code || !ServiceBuild.listens) null else Loopback.open()
        val p = PendingModelSignIn(state, verifier, l?.port ?: 0, limit, System.currentTimeMillis())
        try { store(ctx).put(p) } catch (e: NotStored) { l?.close(); _status.value = Status.Failed(NOT_SIGNED_IN, e.message.orEmpty()); return }
        _status.value = Status.Waiting(code = l == null, limit)
        if (l != null) { SignInService.start(ctx); listen(ctx.applicationContext, l, p) }
        try { CustomTabsIntent.Builder().build().launchUrl(ctx, Uri.parse(OpenRouter.page(Pkce.challenge(verifier), limit, l?.callback, state))) }
        catch (_: Exception) { cancel(ctx); _status.value = Status.Failed(NOT_SIGNED_IN, "No browser could open the page.") }
    }

    /** Takes up a sign-in that began before Android closed the app. It listens on the same port, so loading the page in the browser again still works. */
    fun resume(ctx: Context) {
        if (resumed) return
        resumed = true
        if (_status.value != Status.Idle) return
        val p = store(ctx).get(System.currentTimeMillis()) ?: return store(ctx).clear()
        _status.value = Status.Waiting(code = p.port == 0, p.limit, again = true)
        if (p.port > 0) Loopback.open(p.port)?.let { listen(ctx.applicationContext, it, p) }
    }

    private fun listen(app: Context, l: Loopback, p: PendingModelSignIn) {
        ear = l
        wait = scope.launch {
            try {
                val target = withTimeoutOrNull(PendingStore.TTL_MS) { l.one(PAGE) } ?: return@launch
                when (val r = SignInReply.of(target, p.state)) {
                    is SignInReply.Code -> { _status.value = Status.Working; front(app); finish(app, p, r.code) }
                    SignInReply.Denied -> { store(app).clear(); _status.value = Status.Failed(NOT_SIGNED_IN, NOTHING_CHANGED); front(app) }
                    SignInReply.Stranger -> { store(app).clear(); _status.value = Status.Failed(NOT_SIGNED_IN, "The answer did not belong to this sign-in, so it was not used. $NOTHING_CHANGED"); front(app) }
                }
            } finally { l.close(); SignInService.stop(app) }
        }
    }

    /** Takes what a person pasted. False when it holds no code. */
    fun paste(ctx: Context, text: String): Boolean {
        val code = OpenRouter.pasted(text) ?: return false
        val app = ctx.applicationContext
        val p = store(app).get(System.currentTimeMillis())
        stop()
        if (p == null) { store(app).clear(); _status.value = Status.Failed(NOT_SIGNED_IN, "The sign-in took too long. Start again."); return true }
        _status.value = Status.Working
        scope.launch { finish(app, p, code) }
        return true
    }

    /** Ends the wait. Nothing that was saved changes. */
    fun cancel(ctx: Context) { stop(); store(ctx).clear(); SignInService.stop(ctx); _status.value = Status.Idle }
    fun reset() { if (_status.value is Status.Done || _status.value is Status.Failed) _status.value = Status.Idle }
    private fun stop() { wait?.cancel(); wait = null; ear?.close(); ear = null }

    private suspend fun finish(app: Context, p: PendingModelSignIn, code: String) {
        val api = Service.OpenRouter.api
        _status.value = try {
            val key = OpenRouter.key(Http.client, api, code, p.verifier)
            val prefs = Prefs.get(app)
            prefs.update { it.signedIn(api, key, OpenRouter.NAME, java.util.UUID.randomUUID().toString().take(8)) }
            val sv = prefs.value.servers.first { it.isAt(api) }
            // Asked now, so the next page can say what there is instead of showing a wait.
            account.value = OpenRouter.account(Http.client, api, key).account
            (Rh(sv).look() as? Checked.Listed)?.let { Catalog.forget(sv.id); Catalog.put(sv.id, it.list.copy(url = sv.url, at = System.currentTimeMillis())); GatewayLink.set(sv.id, Link.Ok, "${it.list.models.size} models") }
            Status.Done(sv.id)
        } catch (e: OAuthException) { Status.Failed(NOT_SIGNED_IN, e.message.orEmpty()) } catch (e: NotStored) { Status.Failed(NOT_SIGNED_IN, e.message.orEmpty()) }
        store(app).clear()
    }

    /** Closes the browser tab, which lies over the app in the same task. Where Android does not allow it, the page has a button. */
    internal fun front(app: Context) { runCatching { app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)) } }

    internal const val PAGE = """<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Caboose</title>
<style>:root{color-scheme:light dark}body{font:18px/1.5 system-ui,sans-serif;margin:0;min-height:90vh;display:grid;place-content:center;text-align:center;padding:24px}a{display:inline-block;margin-top:16px;padding:14px 28px;border-radius:999px;background:#e23a22;color:#fffbf2;font-weight:800;text-decoration:none}</style>
<h1>Back to Caboose</h1><p>This page has done its part. Caboose does the rest.</p><p><a href="is.roundhouse.caboose:/oauth">Open Caboose</a></p></html>"""
}

/**
 * Runs while the browser is in front and [Loopback] waits. It does nothing itself. Android gives it about three minutes. After that the
 * sign-in may still come back, and if it does not there is the code to paste.
 */
// Lint in the full flavor reports a missing type although the merged manifest has one (shortService).
@android.annotation.SuppressLint("ForegroundServiceType")
class SignInService : android.app.Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, Notif.CH_SIGN_IN).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle("Signing in to ${intent?.getStringExtra(NAME) ?: OpenRouter.NAME}").setContentText("Tap to go back to Caboose.").setGroup(Notif.CH_SIGN_IN).setContentIntent(open).setOngoing(true).build()
        try { ServiceCompat.startForeground(this, ID, n, if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE else 0) } catch (_: Exception) { stopSelf() }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) { stopSelf() }

    companion object {
        private const val ID = 4107
        private const val NAME = "name"
        /** Called with a screen in front. Without the service the sign-in still works, only less surely. */
        fun start(ctx: Context, name: String = OpenRouter.NAME) { runCatching { ctx.startForegroundService(Intent(ctx, SignInService::class.java).putExtra(NAME, name)) } }
        fun stop(ctx: Context) { runCatching { ctx.stopService(Intent(ctx, SignInService::class.java)) } }
    }
}
