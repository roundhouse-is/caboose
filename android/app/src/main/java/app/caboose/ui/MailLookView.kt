package app.caboose.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.caboose.folders.FolderCheck
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderMail
import app.caboose.mail.MailBody
import app.caboose.mail.MailCard
import app.caboose.mail.MailLook
import app.caboose.mail.MailTidy

/**
 * A kept mail as a person reads it: the card of what it adds, then the mail in its shape (its stored look, or the tidy text of a mail kept
 * before looks were saved), the small print folded, and the whole mail one tap away in [whole]. No link is ever followed.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MailLookView(m: FolderMail, entries: List<FolderEntry>, quote: String, modifier: Modifier = Modifier, own: String = m.text, quoted: String = "", whole: @Composable (String) -> Unit) {
    val ctx = LocalContext.current
    val card = remember(entries) { MailCard.of(entries) }
    val stored = remember(m.look) { MailLook.decode(m.look) }
    val usingOwn = stored.blocks.isEmpty() && stored.smallPrint.isEmpty()
    val look = remember(stored, own) { stored.takeIf { !usingOwn } ?: MailTidy.look(MailTidy.of(own)) }
    var mark by rememberSaveable(m.id, quote) { mutableStateOf(quote) }
    fun inFold(q: String) = q.isNotEmpty() && look.smallPrint.any { FolderCheck.find(it, q) != null }
    var fold by rememberSaveable(m.id, quote) { mutableStateOf(inFold(quote)) }
    var all by rememberSaveable(m.id) { mutableStateOf(false) }
    val quoteInHistory = quoted.isNotBlank() && quote.isNotEmpty() && FolderCheck.find(own, quote) == null && FolderCheck.find(quoted, quote) != null
    var more by rememberSaveable(m.id, quote) { mutableStateOf(quoteInHistory) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!card.empty) CardPanel(card, onRow = { q -> if (q.isNotEmpty()) { all = false; if (inFold(q)) fold = true; mark = q } }, onCopy = { copyText(ctx, card.copy) }, onMap = { openMap(ctx, card.map) }, onCall = { dial(ctx, card.call) })
        if (all) { Section("The whole mail"); whole(mark) } else {
            Section("The mail")
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (look.blocks.isEmpty() && look.smallPrint.isEmpty()) Text("This mail has no text.", style = T.body, color = C.text)
                look.blocks.forEach { b -> Marked(blockText(b), mark) { LookBlock(b) } }
                if (look.smallPrint.isNotEmpty()) {
                    // The action has 8 dp of padding for its touch target; pulled back so the words line up with the mail.
                    Box(Modifier.offset(x = (-8).dp)) { TextAction(if (fold) "Hide small print" else "Small print and links, ${look.smallPrint.size} ${if (look.smallPrint.size == 1) "line" else "lines"}", C.text,
                        if (fold) "Hide small print" else "Small print and links, ${look.smallPrint.size} lines, closed") { fold = !fold } }
                    if (fold) SelectionContainer { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { look.smallPrint.forEach { Marked(it, mark) { Text(it, style = T.small, color = C.text2) } } } }
                }
                if (usingOwn && quoted.isNotBlank()) {
                    TextAction(if (more) "Hide quoted text" else "Show quoted text", C.text) { more = !more }
                    if (more) Blocks(MailBody.reflow(quoted), mark)
                }
            }
        }
        OutlineButton(if (all) "Hide the whole mail" else "Show the whole mail", Modifier.fillMaxWidth()) { all = !all }
    }
}

/** The block that holds [mark] is on an amber ground and brought into view. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Marked(text: String, mark: String, content: @Composable () -> Unit) {
    val hit = mark.isNotEmpty() && FolderCheck.find(text, mark) != null
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(hit, mark) { if (hit) view.bringIntoView() }
    Box(Modifier.fillMaxWidth().bringIntoViewRequester(view).then(if (hit) Modifier.background(C.amberBg) else Modifier)) { content() }
}

private fun blockText(b: MailLook.Block) = when (b) {
    is MailLook.Block.Heading -> b.text
    is MailLook.Block.Para -> b.text
    is MailLook.Block.Row -> b.label + ": " + b.value
    is MailLook.Block.Table -> (b.headers + b.rows.flatten()).joinToString("\n")
    is MailLook.Block.ListBlock -> b.items.joinToString("\n")
}

@Composable
private fun big() = LocalDensity.current.fontScale > 1.3f

@Composable
private fun LookBlock(b: MailLook.Block) = when (b) {
    is MailLook.Block.Heading -> Text(b.text, style = T.bold, color = C.text, modifier = Modifier.semantics { heading() })
    is MailLook.Block.Para -> Text(b.text, style = T.body, color = C.text)
    is MailLook.Block.Row -> Pair(b.label, b.value).let { (l, v) -> LabelValue(l, v) }
    is MailLook.Block.ListBlock -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        b.items.forEach { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Text("•", style = T.body, color = C.text); Text(it, style = T.body, color = C.text, modifier = Modifier.weight(1f)) } }
    }
    is MailLook.Block.Table -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!big()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { b.headers.forEach { Text(it, style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.text2, modifier = Modifier.weight(1f)) } }
            b.rows.forEach { r -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { r.forEach { Text(it, style = T.body, color = C.text, modifier = Modifier.weight(1f)) } } }
        } else b.rows.forEach { r ->
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                r.forEachIndexed { i, v -> LabelValue(b.headers.getOrElse(i) { "" }, v) }
            }
        }
    }
}

/** Label in `text2`, value in `text`: side by side, and at the largest text the label above the value, both in full. */
@Composable
private fun LabelValue(label: String, value: String, modifier: Modifier = Modifier) {
    val said = if (label.isEmpty()) value else "$label, $value"
    if (big()) Column(modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = said }) {
        if (label.isNotEmpty()) Text(label, style = T.small, color = C.text2)
        Text(value, style = T.body, color = C.text)
    } else Row(modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = said }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = T.small, color = C.text2, modifier = Modifier.weight(0.38f))
        Text(value, style = T.body, color = C.text, modifier = Modifier.weight(0.62f))
    }
}

@Composable
private fun CardPanel(card: MailCard.Card, onRow: (String) -> Unit, onCopy: () -> Unit, onMap: () -> Unit, onCall: () -> Unit) =
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Section("What this mail adds")
        Panel {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                card.rows.forEach { r ->
                    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClickLabel = "show it in the mail", role = Role.Button) { onRow(r.quote) }.padding(vertical = 8.dp)
                        .semantics(mergeDescendants = true) { contentDescription = listOf(r.label, r.value, r.note).filter { it.isNotEmpty() }.joinToString(", ") + if (r.quote.isNotEmpty()) ", opens its place in the mail" else "" },
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LabelValue(r.label, r.value)
                        if (r.compare) Text("Compare", style = T.small, color = C.amberText)
                        if (r.note.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                            Box(Modifier.padding(top = 6.dp)) { Lamp(C.amber) }
                            Text(r.note, style = T.small, color = C.text, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        val buttons = listOfNotNull<Pair<String, () -> Unit>>(
            card.copy.takeIf { it.isNotEmpty() && card.copyLabel.isNotEmpty() }?.let { card.copyLabel to onCopy },
            if (card.map.isNotEmpty()) "Map" to onMap else if (card.call.isNotEmpty()) "Call" to onCall else null,
        )
        if (buttons.isNotEmpty()) ButtonPair { buttons.forEach { (t, f) -> OutlineButton(t, onClick = f) } }
    }

/** The map of the phone opens at the address. */
internal fun openMap(ctx: android.content.Context, address: String) {
    val geo = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0?q=" + android.net.Uri.encode(address)))
    if (!app.caboose.share.ShareFiles.start(ctx, geo, false)) copyText(ctx, address)
}
