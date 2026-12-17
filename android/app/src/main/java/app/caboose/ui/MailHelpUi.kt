package app.caboose.ui

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.caboose.mail.AdminApproval
import app.caboose.mail.AppPassword
import app.caboose.mail.OAuthClient

/**
 * 2-Step Verification, Google's page, then back with the password. [went]: the person was on that page, so what is left to do is in the middle.
 * The clipboard is read once, on the tap, and what it held is checked at once by [onSecret].
 */
@Composable
fun GmailStep(address: String, went: Boolean, onWent: (Boolean) -> Unit, onBack: () -> Unit, onOwnClient: () -> Unit, onSecret: (String) -> Unit) {
    val ctx = LocalContext.current
    var typed by remember { mutableStateOf("") }
    var bad by remember { mutableStateOf(false) }
    var other by remember { mutableStateOf(false) }
    if (!went) {
        Text(MailLogic.GMAIL_STEP, style = T.small, color = C.text2)
        Step(1, "Check 2-Step Verification") {
            Text("Google gives app passwords only when it is on. Not sure? Look first.", style = T.small, color = C.text)
            OutlineButton("Open 2-Step Verification", Modifier.fillMaxWidth()) { browse(ctx, MailLogic.TWO_STEP_URL) }
        }
        Step(2, "Make the password") {
            Text("Sign in to Google as $address. Type Caboose as the name, tap Create, copy the 16 letters and come back.", style = T.small, color = C.text)
            PrimaryButton("Open Google app passwords", Modifier.fillMaxWidth()) { browse(ctx, MailLogic.APP_PASSWORDS_URL); onWent(true) }
        }
        TextAction("I have one already") { onWent(true) }
    } else {
        Column(Modifier.fillMaxWidth().heightIn(min = (LocalConfiguration.current.screenHeightDp * .55f).dp), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
            Display("Have you copied it?", 26)
            Text("Caboose looks at the clipboard only when you tap.", style = T.body, color = C.text)
            if (bad) CheckCard(ServerLogic.Card(LampTone.Red, "That is not an app password", "Google shows 16 letters. Copy all of them, then tap again."))
            PrimaryButton("Paste and connect", Modifier.fillMaxWidth()) { val p = AppPassword.of(clipboard(ctx)); bad = p == null; if (p != null) onSecret(p) }
            OutlineButton("Open Google again", Modifier.fillMaxWidth()) { browse(ctx, MailLogic.APP_PASSWORDS_URL) }
        }
        Field(typed, "Or type it here", secret = true, mono = true, label = "App password") { typed = it; bad = false }
        if (typed.isNotBlank()) OutlineButton("Connect", Modifier.fillMaxWidth()) { onSecret(typed) }
    }
    NoAppPassword()
    if (!other) TextAction("Other ways to sign in", C.text2) { other = true } else Panel {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("For organisations whose IT requires their own app registration, or a Caboose you built yourself. Most people do not need this.", style = T.small, color = C.text2)
            OutlineButton("Sign in with your own app registration", Modifier.fillMaxWidth(), onClick = onOwnClient)
        }
    }
    OutlineButton("Back", Modifier.fillMaxWidth()) { if (went) onWent(false) else onBack() }
}

/** What to do when Google's page has no app passwords. Folded, because most people do not need it. */
@Composable
fun NoAppPassword() {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    if (!open) { TextAction("Google does not offer app passwords") { open = true }; return }
    Panel {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Case("2-Step Verification is off", "Google gives app passwords only when it is on. Turn it on, then open app passwords again. If it uses only security keys, add another way, such as a prompt on your phone.")
            TextAction("Open 2-Step Verification") { browse(ctx, MailLogic.TWO_STEP_URL) }
            Case("A work or school account", "An administrator decides. Ask them to allow app passwords and IMAP for your account.")
            Case("Advanced Protection", "Google gives no app passwords while it is on. Keep it on and add another mailbox. It protects more than mail in Caboose is worth.")
        }
    }
}

@Composable
private fun Case(title: String, line: String) = Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
    Text(title, style = T.bold, color = C.text)
    Text(line, style = T.small, color = C.text2)
}

/** A ready message for whoever can approve the app. Caboose sends nothing: the person copies it or picks an app. */
@Composable
fun AdminCard(client: OAuthClient, address: String, send: Boolean) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val text = AdminApproval.message(client, address, send)
    Panel(border = C.amber) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Your organisation has to approve Caboose", style = T.bold, color = C.text)
            Text("Only an administrator there can do it. Send them this message. Caboose sends nothing by itself.", style = T.small, color = C.text2)
            Panel(fill = C.bg) { SelectionContainer(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(12.dp)) { Text(text, style = T.small, color = C.text) } }
            PrimaryButton("Share message", Modifier.fillMaxWidth()) {
                val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, AdminApproval.SUBJECT).putExtra(Intent.EXTRA_TEXT, text)
                runCatching { ctx.startActivity(Intent.createChooser(i, "Share message")) }
            }
            OutlineButton("Copy message", Modifier.fillMaxWidth()) { clip.setText(AnnotatedString(text)) }
            Text("When they have approved it, come back and sign in again.", style = T.small, color = C.text2)
        }
    }
}
