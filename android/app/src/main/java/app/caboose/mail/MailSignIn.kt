package app.caboose.mail

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import app.caboose.data.NotStored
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
        data class Done(val account: String) : Status
        data class Failed(val line: String) : Status
        /** Microsoft wants an administrator to approve the app first. */
        data object NeedsAdmin : Status
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> get() = _status

    private fun client(p: OAuthProvider, c: MailClients) = OAuthClient(p, MailOAuth.clientId(p, c.of(p)), c.tenant)

    /** The client a sign-in uses: that of the account, or for a new one what is typed, else ours. */
    fun client(ctx: Context, p: OAuthProvider, account: String): OAuthClient {
        val accounts = MailHub.accounts(ctx)
        return accounts.get(account)?.let { MailTokens(it).clientFor(p) } ?: client(p, accounts.clients.value)
    }

    fun reset() { _status.value = Status.Idle }

    /** Opens the browser. [account] is the one to sign in again, blank for a new one. Returns a line to show when it cannot, or null when the browser is open. */
    fun begin(ctx: Context, p: OAuthProvider, address: String, send: Boolean, account: String = ""): String? {
        val accounts = MailHub.accounts(ctx)
        val typed = accounts.clients.value
        val client = client(ctx, p, account)
        if (!Providers.valid(address)) return "Type your address first."
        if (p == OAuthProvider.Microsoft && !MailOAuth.validTenant(client.tenant)) return "The tenant can hold only letters, digits, dots and hyphens."
        if (!MailOAuth.mayAsk(client, connected = accounts.get(account)?.auth?.who()?.oauth == p.id)) return "Type the id of your own Google client first."
        val verifier = Pkce.verifier(); val state = Pkce.state()
        try { accounts.pending().put(PendingSignIn(state, verifier, p.id, address.trim(), send, System.currentTimeMillis(), account, typed)) } catch (e: NotStored) { return e.message }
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
        val accounts = MailHub.accounts(app)
        val p = accounts.pending().take(r.state) ?: return false
        if (now - p.at > MailOAuth.PENDING_MS) { _status.value = Status.Failed("The sign-in took too long. Start again."); return true }
        val provider = OAuthProvider.of(p.provider) ?: return true
        if (r.error.isNotBlank() || r.code.isBlank()) {
            _status.value = if (AdminApproval.needed(provider, r.error, r.detail)) Status.NeedsAdmin else Status.Failed(if (r.error == "access_denied") "Sign-in was cancelled." else "The sign-in did not finish. Start again.")
            return true
        }
        _status.value = Status.Working
        scope.launch { finish(app, accounts, provider, p, r.code) }
        return true
    }

    private suspend fun finish(ctx: Context, accounts: MailAccounts, p: OAuthProvider, pend: PendingSignIn, code: String) {
        // A sign-in that began before an update names no account, but may be for one that is there.
        val known = accounts.get(pend.account) ?: accounts.find(pend.address).takeIf { pend.account.isBlank() }
        val client = known?.let { MailTokens(it).clientFor(p) } ?: client(p, pend.clients)
        val now = System.currentTimeMillis()
        val ok = when (val o = MailOAuth.exchange(Http.client, client, code, pend.verifier, pend.send, now)) {
            is TokenOutcome.Ok -> o
            TokenOutcome.SignInAgain -> { _status.value = Status.Failed("The sign-in was refused. Start again."); return }
            TokenOutcome.NeedsAdmin -> { _status.value = Status.NeedsAdmin; return }
            is TokenOutcome.Config -> { _status.value = Status.Failed(o.line); return }
            is TokenOutcome.Transient -> { _status.value = Status.Failed(o.line); return }
        }
        if (ok.refresh.isBlank()) { _status.value = Status.Failed("The sign-in gave no way to renew itself. Remove Caboose from your account's apps and try again."); return }
        val srv = if (p == OAuthProvider.Google) Providers.gmail else Providers.outlook
        val acct = MailAccount(
            kind = AccountKind.imap_oauth, address = pend.address, imapHost = srv.imap, smtpHost = srv.smtp, smtpPort = srv.smtpPort, smtpStarttls = srv.starttls,
            secret = ok.access, provider = srv.name, oauth = p.id, refresh = ok.refresh, expiresAt = ok.expiresAt, scope = ok.scope,
        )
        try {
            val n = MailHub.verify(acct)
            val core = accounts.save(acct, pend.account, now, pend.clients)
            core.store.update { it.copy(inbox = n, checkedAt = now, send = it.send || pend.send) }
            MailHub.sync(ctx)
            _status.value = Status.Done(core.id)
        } catch (e: MailException) {
            // The token is a minute old, so a refusal means it belongs to somebody else than the address that was typed.
            _status.value = Status.Failed(if (e.fault == Fault.SignInAgain) "${p.label} did not accept this sign-in for ${pend.address}. Choose that account in the browser." else e.message.orEmpty())
        } catch (e: NotStored) { _status.value = Status.Failed(e.message.orEmpty()) }
    }
}
