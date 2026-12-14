package app.caboose.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.caboose.folders.*
import app.caboose.share.ShareFiles
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Lives as long as the page can be gone back to. A folder deleted on it is gone for good after that. */
class FolderVm(app: Application) : AndroidViewModel(app) {
    var id = 0L
    override fun onCleared() = FolderDesk.purge(getApplication(), id)
}

@Composable
fun FolderPage(id: Long, onBack: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val vm: FolderVm = viewModel(); vm.id = id
    val dao = remember { FolderDesk.dao(ctx) }
    val read by remember(id) { dao.flow(id) }.collectAsStateWithLifecycle(Folder(name = "", createdAt = -1))
    val mails by remember(id) { dao.mails(id) }.collectAsStateWithLifecycle(emptyList())
    val entries by remember(id) { dao.entries(id) }.collectAsStateWithLifecycle(emptyList())
    val busy by FolderDesk.busy.collectAsStateWithLifecycle()
    LaunchedEffect(id) { FolderDesk.resume(ctx, id) }
    /** The mail that is open, with the sentence to show in it. */
    var open by rememberSaveable { mutableStateOf<Pair<Long, String>?>(null) }
    BackHandler(open != null) { open = null }
    val state = remember(mails, entries) { FolderState(mails, entries) }
    val scroll = rememberScrollState()
    val f = read
    if (f?.createdAt == -1L) return
    mails.firstOrNull { it.id == open?.first }?.let { MailPage(it, open?.second.orEmpty()) { open = null }; return }
    Column(Modifier.fillMaxSize().background(C.bg)) {
        val gone = f == null || f.state == Folder.REMOVED
        ScreenBar(f?.name ?: "Folder", calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onBack) }) {
            if (!gone) MoreMenu(listOf(MsgAction("Delete folder", note = "Your mailbox and chats stay as they are") { scope.launch { dao.setState(id, Folder.REMOVED) } }), C.text, "More for this folder")
        }
        Column(Modifier.weight(1f).verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            if (f == null) { Text("This folder is no longer here.", style = T.body, color = C.text); return@Column }
            if (gone) {
                Text("This folder is deleted, with its copies of the mails. The mails in your mailbox and your chats stay.", style = T.body, color = C.text, modifier = Told)
                Text("You can undo it until you leave this page.", style = T.small, color = C.text2)
                PrimaryButton("Undo") { scope.launch { dao.setState(id, Folder.KEPT) } }
                return@Column
            }
            val now = busy[id]
            if (now?.running == true) TaskLine(if (now.of == 0) "Writing down where it stands" else "Read ${now.done} of ${FolderWords.mails(now.of)}", told = now.of == 0)
            else if (now != null) Panel(border = C.amber, fill = C.amberBg) { Column(Modifier.padding(14.dp)) { Text(now.fault, style = T.body, color = C.text, modifier = Told); TextAction("Try again", C.text) { FolderDesk.run(ctx, id) } } }
            if (entries.isNotEmpty()) Text(f.said.ifBlank { state.own() }, style = T.body.copy(fontSize = 19.sp, lineHeight = 26.sp), color = C.text)
            state.next?.let { Next(it) { e -> open = e.sourceId to e.quote } }
            val old = System.currentTimeMillis() - f.checkedAt > 86_400_000L
            Text(FolderWords.checked(f.checkedAt), style = T.small, color = if (old) C.amberText else C.text2)
            val sure = { e: FolderEntry -> FolderDesk.run(ctx, id) { it.confirm(id, e.id) } }
            val show = { e: FolderEntry -> open = e.sourceId to e.quote }
            if (state.numbers.isNotEmpty()) Part("Numbers and people") { state.numbers.forEachIndexed { i, e -> if (i > 0) Rule(); NumberRow(state, e, { show(e) }) { sure(e) } } }
            if (state.timeline.isNotEmpty()) Part("Timeline") { Some(state.timeline) { e -> TimelineRow(state, e, { show(e) }) { sure(e) } } }
            if (state.inside.isNotEmpty()) Part("Mails") { Some(state.inside) { m -> MailLines(m, "", Modifier.fillMaxWidth().clickable(onClickLabel = "open this mail", role = Role.Button) { open = m.id to "" }.heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp)) } }
            if (state.waiting.isNotEmpty()) Part("Not sure about") {
                Some(state.waiting) { m ->
                    Column(Modifier.fillMaxWidth()) {
                        MailLines(m, FolderWords.why(m), Modifier.fillMaxWidth().clickable(onClickLabel = "open this mail", role = Role.Button) { open = m.id to "" }.heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp))
                        ButtonPair(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
                            OutlineButton("Not this", spoken = "Not this: ${m.subject}") { FolderDesk.run(ctx, id) { it.decide(id, m.id, false) } }
                            OutlineButton("Belongs here", spoken = "Belongs here: ${m.subject}") { FolderDesk.run(ctx, id) { it.decide(id, m.id, true) } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Part(title: String, rows: @Composable ColumnScope.() -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Section(title); Panel(content = rows) }

@Composable
private fun Next(n: NextStep, onOpen: (FolderEntry) -> Unit) =
    Panel(Modifier.then(if (n.entry == null) Modifier else Modifier.focusRing(CardShape).clickable(onClickLabel = "open its mail", role = Role.Button) { onOpen(n.entry) }), border = if (n.yours) C.amber else C.line, fill = if (n.yours) C.amberBg else C.surface) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Stencil(if (n.yours) "Your turn" else "Their turn", color = if (n.yours) C.text else C.text2)
            Text(n.words, style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text)
            n.by?.let { Text((if (it < LocalDate.now()) "It was due by " else "By ") + FolderState.on(it), style = T.body, color = C.text) }
        }
    }

/** What is wrong with a doubtful entry, what to do about it, and the person's word that it is right. */
@Composable
private fun Doubt(state: FolderState, e: FolderEntry, onSure: () -> Unit) {
    if (e.sure) return
    val new = e.doubt == FolderEntry.NEW
    Text(if (new) "New. Check it" else "Compare", style = T.small.copy(fontWeight = FontWeight.Bold), color = C.amberText)
    Text(if (!new) "It does not agree with its sentence in the mail." else state.known(e)?.let { "Anybody can ask for this in a mail. Call them on the number from ${FolderWords.day(it.at)}: ${it.value}" } ?: "Anybody can ask for this in a mail. Ask them in a way you know.", style = T.small, color = C.text2)
    TextAction("This is right", C.text, "This is right: ${e.words} ${FolderState.shown(e)}", onSure)
}

@Composable
private fun NumberRow(state: FolderState, e: FolderEntry, onOpen: () -> Unit, onSure: () -> Unit) {
    val ctx = LocalContext.current
    val call = e.label == "phone" && e.sure
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (!e.sure) "open its mail" else if (call) "call" else "copy") { if (!e.sure) onOpen() else if (call) dial(ctx, e.value) else copy(ctx, e.value) }
        .heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(FolderWords.label(e), style = T.small, color = C.text2)
        Text(e.value, style = T.bold, color = C.text)
        if (e.sure) Text(if (call) "Tap to call" else "Tap to copy", style = T.small, color = C.text3)
        Doubt(state, e, onSure)
    }
}

@Composable
private fun TimelineRow(state: FolderState, e: FolderEntry, onOpen: () -> Unit, onSure: () -> Unit) {
    val changed = state.changed(e)
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "open its mail", onClick = onOpen).heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(FolderWords.day(e.at), style = T.small, color = C.text2)
        Text(e.words, style = T.bold, color = if (changed != null) C.text2 else C.text)
        val value = if (e.kind == "step") FolderCheck.date(e.due)?.let { "By ${FolderState.on(it)}" }.orEmpty() else FolderState.shown(e)
        val over = changed != null && e.kind != "step"; val ink = if (changed != null) C.text2 else C.text
        if (value.isNotEmpty()) Text(value, style = T.body, color = ink, textDecoration = if (over) TextDecoration.LineThrough else null, modifier = if (over) Modifier.semantics { contentDescription = "No longer: $value" } else Modifier)
        if (changed != null) Text("Now: ${if (over) FolderState.shown(changed) else changed.words}", style = T.small, color = C.text2)
        Doubt(state, e, onSure)
    }
}

private fun copy(ctx: Context, text: String) {
    ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("", text))
    // Newer versions of Android say it themselves.
    if (android.os.Build.VERSION.SDK_INT < 33) android.widget.Toast.makeText(ctx, "Copied", android.widget.Toast.LENGTH_SHORT).show()
}

/** The dialer opens with the number, and the person taps Call there. */
private fun dial(ctx: Context, number: String) { if (!ShareFiles.start(ctx, Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)), false)) copy(ctx, number) }

/** The copy of a mail, at [quote]. Its links are words here and lead nowhere. */
@Composable
private fun MailPage(m: FolderMail, quote: String, onBack: () -> Unit) {
    val scroll = rememberScrollState(); val mark = C.amberBg
    val at = remember(m.id, quote) { FolderCheck.find(m.text, quote) }
    var laid by remember { mutableStateOf<TextLayoutResult?>(null) }; var top by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(laid != null, at) { val l = laid; if (l != null && at != null) scroll.scrollTo((top + l.getLineTop(l.getLineForOffset(at.first)) - l.size.width / 4).toInt().coerceAtLeast(0)) }
    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar(m.subject.ifBlank { "Mail" }, calm = true, leading = { IconBtn(Ic.Back, "Back to the folder", onClick = onBack) })
        Column(Modifier.weight(1f).verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                Text(FolderWords.from(m), style = T.bold, color = C.text)
                Text(m.sender, style = T.small, color = C.text2)
                Text(FolderWords.day(m.at), style = T.small, color = C.text2)
                if (m.place == FolderMail.WAITS) Text(FolderWords.why(m), style = T.small, color = C.amberText)
            }
            if (quote.isNotEmpty() && at == null) Text("The sentence of this entry is not in the mail: \"$quote\"", style = T.body, color = C.amberText)
            SelectionContainer(Modifier.onGloballyPositioned { top = it.positionInParent().y }) {
                Text(buildAnnotatedString { append(m.text.ifBlank { "This mail has no text." }); at?.let { addStyle(SpanStyle(background = mark, fontWeight = FontWeight.Bold), it.first, it.last + 1) } }, style = T.body, color = C.text, onTextLayout = { laid = it })
            }
        }
    }
}
