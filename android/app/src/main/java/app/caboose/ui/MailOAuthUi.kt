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

/** The user's own OAuth client for one provider: an id, and for Microsoft an optional tenant. Folded away, because the app has its own. */
@Composable
fun OAuthClientFields(p: OAuthProvider, core: MailCore) {
    val s by core.store.flow.collectAsStateWithLifecycle()
    var open by remember(p) { mutableStateOf((if (p == OAuthProvider.Google) s.googleClientId else s.microsoftClientId).isNotBlank() || s.microsoftTenant.isNotBlank() && p == OAuthProvider.Microsoft) }
    if (!open) { TextAction("Use my own OAuth client", C.text2) { open = true }; return }
    Stencil("Use my own OAuth client")
    Field(if (p == OAuthProvider.Google) s.googleClientId else s.microsoftClientId, "${p.label} client id (blank for the built-in one)", mono = true) { v ->
        core.store.update { if (p == OAuthProvider.Google) it.copy(googleClientId = v.trim()) else it.copy(microsoftClientId = v.trim()) }
    }
    if (p == OAuthProvider.Microsoft) Field(s.microsoftTenant, "Tenant (blank for common)", mono = true) { v -> core.store.update { it.copy(microsoftTenant = v.trim()) } }
    Text(
        if (p == OAuthProvider.Google) "A Google Cloud OAuth client of type Android with package is.roundhouse.caboose, custom URI scheme turned on, and no secret."
        else "A Microsoft Entra app registration with a mobile and desktop redirect, public client flows on, and no secret.",
        style = T.small.copy(fontSize = 12.5.sp), color = C.text3)
    Text("Redirect: ${MailOAuth.redirect(p)}. The id stays on this phone, in the mail settings that backups leave out.", style = T.small.copy(fontSize = 12.5.sp), color = C.text3)
}

/** Sign in with Google or Microsoft. [onDone] runs when the account was checked and saved. */
@Composable
fun MailOAuthStep(p: OAuthProvider, address: String, onBack: () -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val core = remember { MailHub.get(ctx) }
    val status by MailSignIn.status.collectAsStateWithLifecycle()
    var send by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    LaunchedEffect(status) { if (status == MailSignIn.Status.Done) onDone() }

    Display("Sign in with ${p.label}", 24)
    Text(
        if (p == OAuthProvider.Google) "Caboose asks Google for access to your mail (https://mail.google.com/). Google has one scope for reading and sending, and marks it restricted, so until Google has verified Caboose only accounts on its test list can sign in. Caboose still asks before every send."
        else "Caboose asks Microsoft to read your mail over IMAP. It asks for the sending scope only if you switch on sending below.",
        style = T.small, color = C.text2)
    OAuthClientFields(p, core)
    if (p == OAuthProvider.Microsoft) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Allow sending", style = T.bold, color = C.text, modifier = Modifier.weight(1f)); CabooseSwitch(send, "Allow sending") { send = it }
    }
    when (val st = status) {
        MailSignIn.Status.Waiting -> Text("Waiting for the browser to come back.", style = T.small, color = C.text2)
        MailSignIn.Status.Working -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Lamp(C.amber, 10.dp, pulse = true); Text("Checking the account", style = T.body, color = C.text) }
        is MailSignIn.Status.Failed -> Text(st.line, style = T.small, color = C.accentText)
        else -> {}
    }
    if (note.isNotBlank()) Text(note, style = T.small, color = C.accentText)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlineButton("Back", Modifier.weight(1f)) { MailSignIn.reset(); onBack() }
        PrimaryButton("Sign in", Modifier.weight(1f), enabled = status != MailSignIn.Status.Working) { note = MailSignIn.begin(ctx, p, address, send).orEmpty() }
    }
}
