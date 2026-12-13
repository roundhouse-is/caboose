package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.mail.*

/** The OAuth client for one provider: an id, and for Microsoft an optional tenant. Folded away where the app has its own, open where it is [needed]. */
@Composable
private fun OAuthClientFields(p: OAuthProvider, c: MailClients, needed: Boolean = false, onChange: (MailClients) -> Unit) {
    var open by remember(p) { mutableStateOf(needed || c.of(p).isNotBlank() || c.tenant.isNotBlank() && p == OAuthProvider.Microsoft) }
    if (!open) { TextAction("Use my own ${p.label} client", C.text2) { open = true }; return }
    Stencil("My own ${p.label} client")
    Field(c.of(p), if (needed) "Client id" else "Client id (blank for the built-in one)", mono = true) { v -> onChange(c.with(p, v.trim())) }
    if (p == OAuthProvider.Microsoft) Field(c.tenant, "Tenant (blank for common)", mono = true) { v -> onChange(c.copy(tenant = v.trim())) }
    Text(
        if (p == OAuthProvider.Google) "A Google Cloud OAuth client of type Android with package is.roundhouse.caboose, custom URI scheme turned on, and no secret."
        else "A Microsoft Entra app registration with a mobile and desktop redirect, public client flows on, and no secret.",
        style = T.small.copy(fontSize = 12.5.sp), color = C.text3)
    Text("Redirect: ${MailOAuth.redirect(p)}. The id stays on this phone, in the mail settings that backups leave out.", style = T.small.copy(fontSize = 12.5.sp), color = C.text3)
}

/** The client of an account that is there. Its tokens work only with the client that got them, so each account has its own. */
@Composable
fun AccountClientFields(p: OAuthProvider, core: MailCore, needed: Boolean = false) {
    val s by core.store.flow.collectAsStateWithLifecycle()
    OAuthClientFields(p, MailClients(s.googleClientId, s.microsoftClientId, s.microsoftTenant), needed) { n ->
        core.store.update { it.copy(googleClientId = n.google, microsoftClientId = n.microsoft, microsoftTenant = n.tenant) }
    }
}

/** Sign in with Google or Microsoft: again for [core], or for a new account when it is null. [onDone] gets the account that was checked and saved. */
@Composable
fun MailOAuthStep(p: OAuthProvider, address: String, core: MailCore?, onBack: () -> Unit, onDone: (String) -> Unit) {
    val ctx = LocalContext.current
    val accounts = remember { MailHub.accounts(ctx) }
    val status by MailSignIn.status.collectAsStateWithLifecycle()
    var send by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var admin by remember { mutableStateOf(false) }
    val connected = core?.auth?.who()?.oauth == p.id
    LaunchedEffect(status) { (status as? MailSignIn.Status.Done)?.let { onDone(it.account) } }

    Display("Sign in with ${p.label}", 24)
    Text(
        if (p == OAuthProvider.Google) "Google has one permission for mail, and it covers reading and sending. Caboose still asks before it sends." +
            if (connected) "" else " For a new account this needs a client that you made in Google Cloud. If you do not have one, go back and use an app password."
        else "Caboose asks Microsoft to read your mail over IMAP. It asks for the sending scope only if you switch on sending below.",
        style = T.small, color = C.text2)
    if (core != null) AccountClientFields(p, core, needed = p == OAuthProvider.Google && !connected)
    else { val c by accounts.clients.collectAsStateWithLifecycle(); OAuthClientFields(p, c, needed = p == OAuthProvider.Google) { accounts.setClients(it) } }
    if (p == OAuthProvider.Microsoft) SwitchRow("Allow sending", send, strong = true) { send = it }
    when (val st = status) {
        MailSignIn.Status.Waiting -> Text("Waiting for the browser to come back.", style = T.small, color = C.text2)
        MailSignIn.Status.Working -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Lamp(C.amber, 10.dp, pulse = true); Text("Checking the account", style = T.body, color = C.text) }
        is MailSignIn.Status.Failed -> Text(st.line, style = T.small, color = C.accentText)
        else -> {}
    }
    if (note.isNotBlank()) Text(note, style = T.small, color = C.accentText)
    if (p == OAuthProvider.Microsoft && (admin || status == MailSignIn.Status.NeedsAdmin)) AdminCard(MailSignIn.client(ctx, p, core?.id.orEmpty()), address, send)
    // Microsoft may stop at its own page and send nothing back, so the person can say so.
    else if (p == OAuthProvider.Microsoft && AdminApproval.possible(address) && (status == MailSignIn.Status.Waiting || status is MailSignIn.Status.Failed)) TextAction("Microsoft asks for an administrator") { admin = true }
    ButtonPair {
        OutlineButton("Back") { MailSignIn.reset(); onBack() }
        PrimaryButton("Sign in", enabled = status != MailSignIn.Status.Working) { note = MailSignIn.begin(ctx, p, address, send, core?.id.orEmpty()).orEmpty() }
    }
}
