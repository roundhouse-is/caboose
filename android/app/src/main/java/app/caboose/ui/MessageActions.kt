package app.caboose.ui

import androidx.compose.ui.layout.layout
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.AnswerTag
import app.caboose.cards.CardsAside
import app.caboose.agent.Fault
import app.caboose.agent.ImageChange
import app.caboose.computer.ComputerAsServer
import app.caboose.data.Message
import app.caboose.mem.MemHub
import app.caboose.share.ShareSheet

/** One thing a message offers. Without an [icon] it is only ever in the menu. */
class MsgAction(val label: String, val icon: ImageVector? = null, val lit: Boolean = false, val more: List<MsgAction> = emptyList(), /** Small, under the label. */ val note: String = "", /** What a screen reader says, when the label alone lacks its object. */ val spoken: String = "", /** It deletes or takes away: a sheet shows it in red. */ val danger: Boolean = false, val run: () -> Unit)

/** What keeps a message inside Caboose. Two or more of them share one line of the menu, so that it stays short. */
fun keepActions(l: List<MsgAction>): List<MsgAction> = if (l.size < 2) l else listOf(MsgAction("Keep in Caboose", more = l) {})

/** How many icons fit on the one line, next to the menu, when [width] dp are free. */
fun iconsThatFit(width: Float, icons: Int): Int = ((width / 48).toInt() - 1).coerceIn(0, icons)

/**
 * The newest answer shows the few common actions on one line and keeps the rest under More. Older messages show only a
 * quiet More, so a long chat is mostly words.
 */
@Composable
fun MessageActions(m: Message, vm: ChatVm, last: Boolean, canSpeak: Boolean, speaking: Boolean, skills: Boolean, canDraw: Boolean = false, another: List<MsgAction> = emptyList()) {
    val assistant = m.role == "assistant"
    val words = assistant && m.kind == "text"
    val clip = LocalClipboardManager.current; val ctx = LocalContext.current
    val text = Quote.split(splitDocs(m.content).first).second
    val mem by vm.prefs.flow.collectAsStateWithLifecycle()
    // Pinning and saving a decision both write to memory, so a temporary chat does not offer them.
    val temporary by vm.temporary.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var receipt by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var wrote by remember { mutableStateOf<String?>(null) }
    if (text.isBlank()) return
    val all = buildList {
        add(MsgAction("Copy", Ic.Copy) {
            val raw = listOf(app.caboose.agent.PastChats.plain(text), CardsAside.lines(m, CardsAside.look(ctx))).filter { it.isNotEmpty() }.joinToString("\n\n")
            val copied = if (temporary && assistant) vm.restoreTempDisplayText(raw) else raw
            app.caboose.agent.TempResidue.requestCopyShareWarning(app.caboose.agent.TempResidue.ExportKind.COPY, temporary) {
                clip.setText(AnnotatedString(copied))
            }
        })
        if (words && canSpeak) add(MsgAction(if (speaking) "Stop reading" else "Read aloud", if (speaking) Ic.Stop else Ic.Speaker, speaking) { vm.speak(m) })
        if (words && canSpeak) add(MsgAction("Keep as audio", note = "Read it aloud and keep the sound in the chat") { vm.keepAsAudio(m) })
        // Regenerating an added answer would drop the first one, which stays by promise. A failed turn has Try again.
        if (assistant && m.kind != "image" && AnswerTag.added(m.mediaPath) == null && Fault.asked(m) == null && !(last && m.kind == "error")) add(MsgAction("Regenerate from here", Ic.Refresh) { vm.regenerateFrom(m) })
        // An image is drawn again below and the first one stays.
        if (assistant && m.kind == "image" && canDraw) {
            add(MsgAction("Regenerate", Ic.Refresh) { vm.drawAgain(m) })
            ImageChange.first(m)?.let { src -> add(MsgAction("Change this image", Ic.Edit) { vm.change(src.path) }) }
            add(MsgAction("Edit the description") { vm.editPrompt(m) })
        }
        addAll(another)
        if (words) add(MsgAction("Share or save") { sharing = true })
        addAll(keepActions(buildList {
            if (words) add(MsgAction("Make it a document") { vm.papers.make(m, vm.title.value) })
            if (words && last && !temporary && vm.tracks()) add(MsgAction("Keep track of this", note = "A folder for what this chat is about") { vm.keepTrack() })
            if (m.kind != "error" && !temporary) add(MsgAction("Keep in About me") { vm.saveToMemory(m) })
            if (words && !temporary && MemHub.active(mem)) add(MsgAction("Save as decision") { sheet = true })
            if (words && skills && !temporary) {
                add(MsgAction("Save this answer as a skill") { vm.send("Save this as a skill.", emptyList(), "Text") })
                if (last) add(MsgAction("Save the whole chat as a skill") { vm.send("Save the steps of this chat as a skill.", emptyList(), "Text") })
            }
        }))
        if (words) m.model?.takeUnless { it.isBlank() || ComputerAsServer.row(it) }?.let { add(MsgAction("Who wrote this") { wrote = AnswerTag.about(m.mediaPath, it) }) }
        if (Report.offered(m)) add(MsgAction(Report.LABEL) { ReportDesk.target.value = ReportDesk.Target(m, temporary) })
    }
    if (last && m.kind != "error") BoxWithConstraints {
        val shown = all.filter { it.icon != null }.let { it.take(iconsThatFit(maxWidth.value, it.size)) }
        // The first icon lines up with the words above, not its 48dp box.
        Row(Modifier.offset(x = (-12).dp), verticalAlignment = Alignment.CenterVertically) {
            shown.forEach { a -> IconBtn(a.icon!!, a.label, if (a.lit) C.accentText else C.text2, a.run) }
            MoreMenu(all - shown.toSet(), C.text2)
        }
    } else Row(if (assistant) Modifier.offset(x = (-12).dp).slim(28.dp) else Modifier) {
        // A reading in progress can be stopped without opening a menu.
        all.firstOrNull { it.lit }?.let { IconBtn(it.icon!!, it.label, C.accentText, it.run) }
        MoreMenu(all, C.text3, if (assistant) "More actions" else "More for your message")
    }
    if (sharing) ShareSheet(m, vm) { sharing = false }
    wrote?.let { AlertDialog(onDismissRequest = { wrote = null }, containerColor = C.surface, text = { Text(it, style = T.body, color = C.text) }, confirmButton = { TextAction("Close") { wrote = null } }) }
    if (sheet) SaveDecisionDialog(mem, text, { sheet = false }, { id -> receipt = id; failed = null }, { failed = it })
    if (receipt != null || failed != null) DecisionReceipt(mem, receipt, failed, { sheet = true }) { receipt = null; failed = null }
}

@Composable
private fun MenuMark(icon: ImageVector) = Image(rememberVectorPainter(icon), null, colorFilter = ColorFilter.tint(C.text2), modifier = Modifier.size(iconSize(18)))

/** Takes [height] in the layout while the buttons keep their full touch size, so a lone button does not open a gap. */
private fun Modifier.slim(height: androidx.compose.ui.unit.Dp) = layout { m, c ->
    val p = m.measure(c); val h = height.roundToPx().coerceAtMost(p.height)
    layout(p.width, h) { p.place(0, (h - p.height) / 2) }
}

/** The rest of the actions on something, behind one button. */
@Composable
fun MoreMenu(actions: List<MsgAction>, tint: Color, label: String = "More actions", state: MutableState<Boolean> = remember { mutableStateOf(false) }, /** Not blank: the actions open in a sheet with this title, in page-sized rows, as on the iPhone. */ title: String = "", visible: String? = null) {
    if (actions.isEmpty()) return
    var open by state
    var inside by remember(open) { mutableStateOf<MsgAction?>(null) }
    if (title.isNotBlank()) {
        IconBtn(Ic.More, label, tint) { open = true }
        if (open) MenuSheet(title, inside?.more ?: actions, inside, { inside = null }, { open = false }) { a -> if (a.more.isEmpty()) { open = false; a.run() } else inside = a }
        return
    }
    Box {
        if (visible != null) OutlineButton(visible, spoken = label, onClick = { open = true })
        else IconBtn(Ic.More, label, tint) { open = true }
        DropdownMenu(open, { open = false }, shape = CardShape, containerColor = C.surface, tonalElevation = 0.dp, shadowElevation = 0.dp, border = BorderStroke(2.dp, C.edge)) {
            val group = inside
            if (group != null) DropdownMenuItem(text = { Text(group.label, style = T.body, color = C.text2) }, onClick = { inside = null }, leadingIcon = { MenuMark(Ic.Back) }, modifier = Modifier.semantics { onClick("Back", null) })
            (group?.more ?: actions).forEach { a ->
                DropdownMenuItem(text = { if (a.note.isEmpty()) Text(a.label, style = T.body, color = if (a.danger) C.accentText else C.text) else Column { Text(a.label, style = T.body, color = if (a.danger) C.accentText else C.text); Text(a.note, style = T.small, color = C.text2) } }, onClick = { if (a.more.isEmpty()) { open = false; a.run() } else inside = a }, trailingIcon = if (a.more.isEmpty()) null else ({ MenuMark(Ic.Chevron) }), modifier = if (a.spoken.isEmpty()) Modifier else Modifier.semantics { contentDescription = a.spoken })
            }
        }
    }
}

/** The actions of [MoreMenu] as a sheet: one row each, the label and its note at page size, a line between them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MenuSheet(title: String, actions: List<MsgAction>, group: MsgAction?, onBack: () -> Unit, onClose: () -> Unit, onPick: (MsgAction) -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.surface, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(group?.label ?: title, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.weight(1f).semantics { heading() })
                IconBtn(Ic.Close, "Close", C.text, onClick = onClose)
            }
            if (group != null) MenuRow(MsgAction("Back") {}, Ic.Back) { onBack() }
            actions.forEachIndexed { i, a ->
                if (i > 0 || group != null) Rule()
                MenuRow(a, if (a.more.isEmpty()) null else Ic.Chevron) { onPick(a) }
            }
        }
    }
}

@Composable
private fun MenuRow(a: MsgAction, mark: ImageVector?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).then(if (a.spoken.isEmpty()) Modifier else Modifier.semantics { contentDescription = a.spoken }).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(a.label, style = T.body, color = if (a.danger) C.accentText else C.text)
            if (a.note.isNotEmpty()) Text(a.note, style = T.body, color = C.text2)
        }
        if (mark != null) MenuMark(mark)
    }
}
