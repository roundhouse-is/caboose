package app.caboose.ui

import androidx.compose.ui.text.style.TextOverflow
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.mail.CodeCardLife
import app.caboose.mail.CodeCards
import app.caboose.mail.MailHub
import kotlinx.coroutines.delay

/** How often the card looks whether its code has run out. */
private const val CODE_LOOK_MS = 5_000L

/**
 * The code the agent found, for the user to read. It lives in memory only: not in the message log, a log line or the
 * history sent to the model, in a temporary chat or any other. It goes when it leaves the screen or after 10 minutes.
 */
@Composable
fun MailCodeCard() {
    val ctx = LocalContext.current
    val cards = CodeCards.shared
    val card by cards.card.collectAsStateWithLifecycle()
    val offered = MailHub.offered(ctx)
    LaunchedEffect(offered) { if (!offered) cards.clear() }
    val c = card?.takeIf { offered } ?: return
    val box = remember(c.ref) { MailHub.accounts(ctx).nameOf(c.account) }
    var now by remember(c.ref) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(c.ref) {
        while (true) {
            delay(CODE_LOOK_MS); now = System.currentTimeMillis()
            if (CodeCardLife.expired(c.shownAt, now)) { cards.clear(c.ref); break }
        }
    }
    DisposableEffect(c.ref) { onDispose { cards.clear(c.ref) } }

    Column(Modifier.fillMaxWidth().background(C.surface).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // Digit by digit, as it is typed.
            Column(Modifier.weight(1f).clearAndSetSemantics { contentDescription = "Code from ${c.fromDomain.ifBlank { "your mail" }}: ${c.code.toList().joinToString(" ")}. ${CodeCardLife.ageText(CodeCardLife.ageS(c, now))}" + box?.let { ", in $it" }.orEmpty() }) {
                Text("CODE FROM ${c.fromDomain.ifBlank { "your mail" }}", style = T.label, color = C.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(c.code, style = T.monoB.copy(fontSize = 24.sp, letterSpacing = 3.sp), color = C.text)
                Text(CodeCardLife.ageText(CodeCardLife.ageS(c, now)) + box?.let { ", in $it" }.orEmpty(), style = T.small, color = C.text3)
            }
            TextAction("Copy") { copy(ctx, c.code) }
            TextAction("Dismiss", C.text3) { cards.clear(c.ref) }
        }
        Text("The model did not see this code. It holds a one-time reference, and the browser types the code for it.", style = T.small, color = C.text2)
    }
    Rule()
}

/** The clipboard is told the text is sensitive, so Android keeps it out of previews. */
private fun copy(ctx: Context, code: String) {
    val clip = ClipData.newPlainText("code", code)
    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}
