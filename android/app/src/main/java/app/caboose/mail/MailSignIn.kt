package app.caboose.mail

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import app.caboose.net.Http
import app.caboose.net.Pkce
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Google and Microsoft sign-in for mail: PKCE in a Custom Tab, back through the shared redirect activity. */
object MailSignIn {
    sealed interface Status {
        data object Idle : Status
        data object Waiting : Status
        data object Working : Status
        data object Done : Status
        data class Failed(val line: String) : Status
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> get() = _status

    fun reset() { _status.value = Status.Idle }

    /** Opens the browser. Returns a line to show when it cannot, or null when the browser is open. */
    fun begin(ctx: Context, p: OAuthProvider, address: String, send: Boolean): String? {
        val core = MailHub.get(ctx)
        val client = MailTokens(core).clientFor(p) ?: return "Add your OAuth client id for ${p.label} first."
        if (!Providers.valid(address)) return "Type your address first."
        if (p == OAuthProvider.Microsoft && !MailOAuth.validTenant(client.tenant)) return "The tenant can hold only letters, digits, dots and hyphens."
        val verifier = Pkce.verifier(); val state = Pkce.state()
        core.auth.putPending(PendingSignIn(state, verifier, p.id, address.trim(), send, System.currentTimeMillis()))
        val url = MailOAuth.authUrl(client, Pkce.challenge(verifier), state, send, address)
        _status.value = Status.Waiting
        return try {
            val i = CustomTabsIntent.Builder().build()
            i.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            i.launchUrl(ctx, Uri.parse(url)); null
        } catch (e: Exception) { _status.value = Status.Idle; "No browser could open the sign-in page." }
    }

    /** The redirect came back. True when it belongs to a mail sign-in, so the MCP sign-in does not see it. */
    fun handle(ctx: Context, redirect: String, now: Long = System.currentTimeMillis()): Boolean {
        val r = MailOAuth.parseRedirect(redirect)
        if (r.state.isBlank()) return false
        val app = ctx.applicationContext
        val core = MailHub.get(app)
        val p = core.auth.takePending(r.state) ?: return false
        if (now - p.at > MailOAuth.PENDING_MS) { _status.value = Status.Failed("The sign-in took too long. Start again."); return true }
        val provider = OAuthProvider.of(p.provider) ?: return true
        if (r.error.isNotBlank() || r.code.isBlank()) {
            _status.value = Status.Failed(if (r.error == "access_denied") "Sign-in was cancelled." else "The sign-in did not finish. Start again.")
            return true
        }
        _status.value = Status.Working
        scope.launch { finish(app, core, provider, p, r.code) }
        return true
    }

    private suspend fun finish(ctx: Context, core: MailCore, p: OAuthProvider, pend: PendingSignIn, code: String) {
        val client = MailTokens(core).clientFor(p) ?: run { _status.value = Status.Failed("The OAuth client id is missing."); return }
        val now = System.currentTimeMillis()
        val ok = when (val o = MailOAuth.exchange(Http.client, client, code, pend.verifier, pend.send, now)) {
            is TokenOutcome.Ok -> o
            TokenOutcome.SignInAgain -> { _status.value = Status.Failed("The sign-in was refused. Start again."); return }
            is TokenOutcome.Config -> { _status.value = Status.Failed(o.line); return }
            is TokenOutcome.Transient -> { _status.value = Status.Failed(o.line); return }
        }
        if (ok.refresh.isBlank()) { _status.value = Status.Failed("The sign-in gave no way to renew itself. Remove Caboose from your account's apps and try again."); return }
        val srv = if (p == OAuthProvider.Google) Providers.table.first { it.name == "Gmail" } else Providers.outlook
        val acct = MailAccount(
            kind = AccountKind.imap_oauth, address = pend.address, imapHost = srv.imap, smtpHost = srv.smtp, smtpPort = srv.smtpPort, smtpStarttls = srv.starttls,
            secret = ok.access, provider = srv.name, oauth = p.id, refresh = ok.refresh, expiresAt = ok.expiresAt, scope = ok.scope,
        )
        try {
            val n = MailHub.verify(acct)
            if (core.state() == null) core.connect(acct) else core.reauth(acct, now)
            core.store.update { it.copy(inbox = n, checkedAt = now, send = it.send || pend.send) }
            MailWatch.schedule(ctx)
            _status.value = Status.Done
        } catch (e: MailException) { _status.value = Status.Failed(e.message.orEmpty()) }
    }
}
