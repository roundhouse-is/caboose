package app.caboose.drive

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import app.caboose.data.NotStored
import app.caboose.data.Prefs
import app.caboose.mail.MailOAuth
import app.caboose.mail.TokenOutcome
import app.caboose.net.Http
import app.caboose.net.Pkce
import app.caboose.work.Scheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The round trip to Google's sign-in page in a Custom Tab, back through the shared redirect activity. */
object DriveSignIn {
    sealed interface Status {
        data object Idle : Status
        data object Waiting : Status
        data object Working : Status
        data class Failed(val line: String) : Status
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status

    fun reset() { _status.value = Status.Idle }

    /** [hint]: the account to offer first, when one was signed in before. */
    fun begin(ctx: Context, hint: String = "") {
        val client = DriveAuth.client(DriveStore.get(ctx).account())
        val verifier = Pkce.verifier(); val state = Pkce.state()
        try { DriveStore.get(ctx).putPending(DrivePending(state, verifier, client, System.currentTimeMillis())) } catch (e: NotStored) { _status.value = Status.Failed(e.message.orEmpty()); return }
        _status.value = Status.Waiting
        try {
            val i = CustomTabsIntent.Builder().build()
            i.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            i.launchUrl(ctx, Uri.parse(DriveAuth.url(DriveBuild.hosts(ctx), client, Pkce.challenge(verifier), state, hint)))
        } catch (e: Exception) { _status.value = Status.Failed("No browser could open the sign-in page.") }
    }

    /** True when the redirect belongs to a Drive sign-in, so that mail and MCP do not see it. */
    fun handle(ctx: Context, redirect: String, now: Long = System.currentTimeMillis()): Boolean {
        val r = MailOAuth.parseRedirect(redirect)
        if (r.state.isBlank()) return false
        val app = ctx.applicationContext
        val p = DriveStore.get(app).takePending(r.state) ?: return false
        when {
            now - p.at > MailOAuth.PENDING_MS -> _status.value = Status.Failed("The sign-in took too long. Start again.")
            r.error == "access_denied" -> _status.value = Status.Failed("Sign-in was cancelled.")
            r.error.isNotBlank() || r.code.isBlank() -> _status.value = Status.Failed("The sign-in did not finish. Start again.")
            else -> { _status.value = Status.Working; scope.launch { _status.value = finish(app, p, r.code) } }
        }
        return true
    }

    private suspend fun finish(ctx: Context, p: DrivePending, code: String): Status {
        val hosts = DriveBuild.hosts(ctx)
        val ok = when (val o = DriveAuth.exchange(Http.client, hosts, p.client, code, p.verifier, System.currentTimeMillis())) {
            is TokenOutcome.Ok -> o
            TokenOutcome.SignInAgain, TokenOutcome.NeedsAdmin -> return Status.Failed("The sign-in was refused. Start again.")
            is TokenOutcome.Config -> return Status.Failed(o.line)
            is TokenOutcome.Transient -> return Status.Failed(o.line)
        }
        if (!DriveAuth.allows(ok.scope)) return Status.Failed(DriveErrors.NO_SCOPE)
        if (ok.refresh.isBlank()) return Status.Failed("Google gave no way to stay signed in. Start again.")
        // Asking for the address is also the first call, so a switched-off API shows here and not at the first backup.
        val email = try { DriveApi(Http.client, hosts, { refused -> if (refused.isEmpty()) ok.access else throw DriveException(DriveFault.SignIn) }).email() } catch (e: DriveException) { return Status.Failed(e.message.orEmpty()) }
        val store = DriveStore.get(ctx)
        if (store.account()?.email != email) store.putUpload(null)
        try { store.put(DriveAccount(email, p.client, ok.access, ok.refresh, ok.expiresAt, ok.scope)) } catch (e: NotStored) { return Status.Failed(e.message.orEmpty()) }
        DriveBackup.clearStatus()
        Prefs.get(ctx).update { it.copy(backupDrive = true, backupFailedAt = 0, backupFault = "") }
        Scheduler.scheduleBackup(ctx, soon = true)
        return Status.Idle
    }
}
