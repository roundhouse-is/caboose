package app.caboose.ui

import androidx.compose.ui.layout.layout
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.AnswerTag
import app.caboose.agent.Fault
import app.caboose.agent.ImageChange
import app.caboose.data.Message
import app.caboose.mem.MemHub
import app.caboose.share.ShareSheet

/** One thing a message offers. Without an [icon] it is only ever in the menu. */
class MsgAction(val label: String, val icon: ImageVector? = null, val lit: Boolean = false, val more: List<MsgAction> = emptyList(), val run: () -> Unit)

/** What keeps a message inside Caboose. Two or more of them share one line of the menu, so that it stays short. */
fun keepActions(l: List<MsgAction>): List<MsgAction> = if (l.size < 2) l else listOf(MsgAction("Keep in Caboose", more = l) {})

/** How many icons fit on the one line, next to the menu and Think harder, when [width] dp are free. */
fun iconsThatFit(width: Float, fontScale: Float, think: Boolean, icons: Int): Int =
    (((width - if (think) 108 * fontScale else 0f) / 48).toInt() - 1).coerceIn(0, icons)

/**
 * The newest answer shows the few common actions on one line and keeps the rest under More. Older messages show only a
 * quiet More, so a long chat is mostly words.
 */
@Composable
fun MessageActions(m: Message, vm: ChatVm, last: Boolean, canSpeak: Boolean, speaking: Boolean, skills: Boolean, canDraw: Boolean = false, another: (() -> Unit)? = null, think: (@Composable () -> Unit)? = null) {
    val assistant = m.role == "assistant"
    val words = assistant && m.kind == "text"
    val clip = LocalClipboardManager.current
    val text = Quote.split(splitDocs(m.content).first).second
    val mem by vm.prefs.flow.collectAsStateWithLifecycle()
    // Pinning and saving a decision both write to memory, so a temporary chat does not offer them.
    val temporary by vm.temporary.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var receipt by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var wrote by remember { mutableStateOf<String?>(null) }
    if (text.isBlank()) return
    val all = buildList {
        add(MsgAction("Copy", Ic.Copy) { clip.setText(AnnotatedString(text)) })
        if (words && canSpeak) add(MsgAction(if (speaking) "Stop reading" else "Read aloud", if (speaking) Ic.Stop else Ic.Speaker, speaking) { vm.speak(m) })
        // Regenerating an added answer would drop the first one, which stays by promise. A failed turn has Try again.
        if (assistant && m.kind != "image" && AnswerTag.added(m.mediaPath) == null && Fault.asked(m) == null && !(last && m.kind == "error")) add(MsgAction("Regenerate from here", Ic.Refresh) { vm.regenerateFrom(m) })
        // An image is drawn again below and the first one stays.
        if (assistant && m.kind == "image" && canDraw) {
            add(MsgAction("Regenerate", Ic.Refresh) { vm.drawAgain(m) })
            ImageChange.first(m)?.let { src -> add(MsgAction("Change this image", Ic.Edit) { vm.change(src.path) }) }
            add(MsgAction("Edit the description") { vm.editPrompt(m) })
        }
        another?.let { add(MsgAction("Ask another model", run = it)) }
        if (words) add(MsgAction("Share or save") { sharing = true })
        addAll(keepActions(buildList {
            if (m.kind != "error" && !temporary) add(MsgAction("Pin to memory") { vm.saveToMemory(m) })
            if (words && !temporary && MemHub.active(mem)) add(MsgAction("Save as decision") { sheet = true })
            if (words && skills && !temporary) {
                add(MsgAction("Save this answer as a skill") { vm.send("Save this as a skill.", emptyList(), "Text") })
                if (last) add(MsgAction("Save the whole chat as a skill") { vm.send("Save the steps of this chat as a skill.", emptyList(), "Text") })
            }
        }))
        if (words) AnswerTag.about(m.mediaPath, m.model.orEmpty())?.takeIf { !m.model.isNullOrBlank() }?.let { add(MsgAction("Who wrote this") { wrote = it }) }
        if (Report.offered(m)) add(MsgAction(Report.LABEL) { report = true })
    }
    if (last && m.kind != "error") BoxWithConstraints {
        val shown = all.filter { it.icon != null }.let { it.take(iconsThatFit(maxWidth.value, LocalDensity.current.fontScale, think != null, it.size)) }
        // The first icon lines up with the words above, not its 48dp box.
        Row(Modifier.offset(x = (-12).dp), verticalAlignment = Alignment.CenterVertically) {
            shown.forEach { a -> IconBtn(a.icon!!, a.label, if (a.lit) C.accentText else C.text2, a.run) }
            MoreMenu(all - shown.toSet(), C.text2)
            think?.invoke()
        }
    } else Row(if (assistant) Modifier.offset(x = (-12).dp).slim(28.dp) else Modifier) {
        // A reading in progress can be stopped without opening a menu.
        all.firstOrNull { it.lit }?.let { IconBtn(it.icon!!, it.label, C.accentText, it.run) }
        MoreMenu(all, C.text3, if (assistant) "More actions" else "More for your message")
    }
    if (sharing) ShareSheet(m, vm) { sharing = false }
    wrote?.let { AlertDialog(onDismissRequest = { wrote = null }, containerColor = C.surface, text = { Text(it, style = T.body, color = C.text) }, confirmButton = { TextAction("Close") { wrote = null } }) }
    if (report) ReportDialog(m) { report = false }
    if (sheet) SaveDecisionDialog(mem, text, { sheet = false }, { id -> receipt = id; failed = false }, { failed = true })
    if (receipt != null || failed) DecisionReceipt(mem, receipt, failed, { sheet = true }) { receipt = null; failed = false }
}

@Composable
private fun MenuMark(icon: ImageVector) = Image(rememberVectorPainter(icon), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp))

/** Takes [height] in the layout while the buttons keep their full touch size, so a lone button does not open a gap. */
private fun Modifier.slim(height: androidx.compose.ui.unit.Dp) = layout { m, c ->
    val p = m.measure(c); val h = height.roundToPx().coerceAtMost(p.height)
    layout(p.width, h) { p.place(0, (h - p.height) / 2) }
}

/** The rest of the actions on something, behind one button. */
@Composable
fun MoreMenu(actions: List<MsgAction>, tint: Color, label: String = "More actions", state: MutableState<Boolean> = remember { mutableStateOf(false) }) {
    if (actions.isEmpty()) return
    var open by state
    var inside by remember(open) { mutableStateOf<MsgAction?>(null) }
    Box {
        IconBtn(Ic.More, label, tint) { open = true }
        DropdownMenu(open, { open = false }, shape = CardShape, containerColor = C.surface, tonalElevation = 0.dp, shadowElevation = 0.dp, border = BorderStroke(2.dp, C.line)) {
            val group = inside
            if (group != null) DropdownMenuItem(text = { Text(group.label, style = T.body, color = C.text2) }, onClick = { inside = null }, leadingIcon = { MenuMark(Ic.Back) }, modifier = Modifier.semantics { onClick("Back", null) })
            (group?.more ?: actions).forEach { a ->
                DropdownMenuItem(text = { Text(a.label, style = T.body, color = C.text) }, onClick = { if (a.more.isEmpty()) { open = false; a.run() } else inside = a }, trailingIcon = if (a.more.isEmpty()) null else ({ MenuMark(Ic.Chevron) }))
            }
        }
    }
}
