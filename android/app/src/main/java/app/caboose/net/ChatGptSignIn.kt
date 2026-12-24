package app.caboose.net

import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import app.caboose.agent.Catalog
import app.caboose.data.ModelServer
import app.caboose.data.NotStored
import app.caboose.data.Prefs
import app.caboose.ui.GatewayLink
import app.caboose.ui.Link
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/** The round trip to OpenAI's sign-in page and back through [Loopback], and the way out again. What is checked is in [ChatGpt] and [IdToken]. */
object ChatGptSignIn {
    sealed interface Status {
        data object Idle : Status
        /** The browser is or was open. [again]: the app was closed meanwhile. [client] and [server] are what it was begun with. */
        data class Waiting(val client: String, val server: String, val again: Boolean = false) : Status
        data object Working : Status
        /** [first]: no account on this phone has used its plan before. */
        data class Done(val server: String, val first: Boolean) : Status
        /** Signed in with [client], and its plan may not be used. */
        data class NoPlan(val client: String) : Status
        data class Failed(val line: String, /** See [OAuthException.fine]. */ val fine: String = "") : Status
    }

    /** OpenAI answers the same when a person says no and when they left a page that did not let them go on. */
    const val DENIED = "${ModelSignIn.NOTHING_CHANGED} If ChatGPT did not let you go on, the reason can be the plan: this needs ChatGPT Plus or Pro."

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status
    /** A sign-out that OpenAI did not confirm, until the person has read it. */
    val unsure = MutableStateFlow(false)
    private var ear: Loopback? = null
    private var wait: Job? = null
    private var resumed = false
    private val accounts get() = ChatGptAccounts.here

    fun attach(ctx: Context) {
        val app = ctx.applicationContext
        ChatGptAccounts.attach(app) { id -> Prefs.get(app).update { it.signedOut(id) } }
        accounts.sweep { if (!it) unsure.value = true }
    }

    /**
     * Opens the page. [client] is the registration of an account that was signed in before, blank for another account. [server] is the row
     * of Settings that it is for, blank for a new one. [consent] asks for the plan again, after a person said no to it.
     */
    fun begin(ctx: Context, client: String, server: String, consent: Boolean = false) {
        stop()
        val known = accounts.by(client)?.takeUnless { it.gone }
        val id = known?.client ?: accounts.issued.takeIf { client.isEmpty() }.orEmpty()
        val l = (if (ServiceBuild.listens) Loopback.open(path = ChatGpt.PATH) else null) ?: run { _status.value = Status.Failed("This phone did not let Caboose wait for the answer of the browser. Restart the phone and try again."); return }
        val p = PendingChatGpt(Pkce.state(), Pkce.state(), Pkce.verifier(), l.port, id, server, System.currentTimeMillis())
        try { accounts.pending = p } catch (e: NotStored) { l.close(); _status.value = Status.Failed(e.message.orEmpty()); return }
        _status.value = Status.Waiting(client, server)
        SignInService.start(ctx, ChatGpt.NAME); listen(ctx.applicationContext, l, p)
        val page = ChatGpt.page(ChatGptAccounts.callback(l.port), accounts.host(), p.state, p.nonce, Pkce.challenge(p.verifier), id.ifEmpty { null }, known?.idToken.orEmpty(), known?.email.orEmpty(), consent)
        try { CustomTabsIntent.Builder().build().launchUrl(ctx, Uri.parse(page)) }
        catch (_: Exception) { cancel(ctx); _status.value = Status.Failed("No browser could open the page.") }
    }

    /** Takes up a sign-in that began before Android closed the app, on the same port: a browser that loads the page again still comes back. */
    fun resume(ctx: Context) {
        if (resumed) return
        resumed = true
        if (_status.value != Status.Idle) return
        val p = accounts.pending ?: run { accounts.pending = null; return }
        _status.value = Status.Waiting(p.client, p.server, again = true)
        Loopback.open(p.port, ChatGpt.PATH)?.let { listen(ctx.applicationContext, it, p) }
    }

    private fun listen(app: Context, l: Loopback, p: PendingChatGpt) {
        ear = l
        wait = scope.launch {
            try {
                val target = withTimeoutOrNull(PendingStore.TTL_MS) { l.one(ModelSignIn.PAGE) } ?: return@launch
                // Whatever came, this attempt is over: its code and its state are good for once.
                accounts.pending = null
                _status.value = Status.Working
                ModelSignIn.front(app)
                val r = ChatGpt.reply(target, p.state, p.client.ifEmpty { null })
                // An id that never got a token fits one account only. The next try may be with another one.
                if (r !is ChatGpt.Reply.Code && p.client.isNotEmpty() && p.client == accounts.issued) accounts.issued = ""
                _status.value = when (r) {
                    is ChatGpt.Reply.Code -> finish(app, p, r)
                    ChatGpt.Reply.Denied -> Status.Failed(DENIED, ChatGpt.fine("access_denied"))
                    ChatGpt.Reply.Stranger -> Status.Failed("The answer did not belong to this sign-in, so it was not used. ${ModelSignIn.NOTHING_CHANGED}")
                    is ChatGpt.Reply.Broken -> Status.Failed(if (r.missing.isEmpty()) "ChatGPT ended the sign-in. $DENIED" else "The answer of ChatGPT was not complete. Start again.", if (r.missing.isEmpty()) ChatGpt.fine(r.error) else "Missing: ${r.missing}")
                }
            } finally { l.close(); SignInService.stop(app) }
        }
    }

    /** Ends the wait. Nothing that was saved changes. */
    fun cancel(ctx: Context) { stop(); accounts.pending = null; SignInService.stop(ctx); _status.value = Status.Idle }
    fun reset() { if (_status.value !is Status.Waiting && _status.value != Status.Working) _status.value = Status.Idle }
    private fun stop() { wait?.cancel(); wait = null; ear?.close(); ear = null }

    private suspend fun finish(app: Context, p: PendingChatGpt, r: ChatGpt.Reply.Code): Status = try {
        val a = accounts.take(p, r.code, r.client)
        val prefs = Prefs.get(app)
        val row = listOf(p.server, a.server).firstOrNull { prefs.value.server(it)?.login == ChatGpt.LOGIN }
        if (!a.mayChat) { row?.let { accounts.bind(a.client, it) }; Status.NoPlan(a.client) }
        else {
            val id = row ?: if (prefs.value.servers.isEmpty()) ModelServer.FIRST else UUID.randomUUID().toString().take(8)
            // The account that had this row before is signed out, not left behind with a token.
            val old = accounts.of(id)?.client?.takeIf { it != a.client }
            accounts.bind(a.client, id)
            old?.let { scope.launch { if (!accounts.leave(it, forget = false)) unsure.value = true } }
            prefs.update { it.signedIn(Service.ChatGpt.api, "", Service.ChatGpt.name, id, login = ChatGpt.LOGIN) }
            val sv = prefs.value.server(id)!!
            // Another account can have other models.
            Catalog.forget(id)
            (Rh(sv).look() as? Checked.Listed)?.let { Catalog.put(id, it.list.copy(url = sv.url, at = System.currentTimeMillis())); GatewayLink.set(id, Link.Ok, "${it.list.models.size} models") }
            Status.Done(id, accounts.firstTime())
        }
    } catch (e: OAuthException) { Status.Failed(e.message.orEmpty(), e.fine) } catch (e: NotStored) { Status.Failed(e.message.orEmpty()) }

    /** Signs the server [id] out, at OpenAI too. With [forget] its registration goes as well, because the server was removed. The settings are changed by who calls. */
    fun leave(id: String, forget: Boolean) {
        val a = accounts.of(id) ?: return
        scope.launch { if (!accounts.leave(a.client, forget)) unsure.value = true }
    }
}
