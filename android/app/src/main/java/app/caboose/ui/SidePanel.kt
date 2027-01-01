package app.caboose.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.StepText
import app.caboose.agent.CutStep
import app.caboose.agent.ToolNames
import app.caboose.agent.ToolStep
import app.caboose.browser.ReadPageCard
import app.caboose.browser.ReadStepActions
import app.caboose.data.AppDb
import app.caboose.folders.PrivatePapers
import app.caboose.share.ShareFiles
import kotlinx.coroutines.launch
import java.io.File

/** What the user chose about the side panel. Saved, so it survives rotation, folding and resizing. */
@Stable
class PanelState(docked: Boolean? = null, sheet: Boolean = false, tab: String = PanelLogic.STEPS, step: String = "") {
    var docked by mutableStateOf(docked)
    var sheet by mutableStateOf(sheet)
    var tab by mutableStateOf(tab)
    /** The picked step, see [PanelLogic.key]. Empty follows the newest turn. */
    var step by mutableStateOf(step)

    fun toggle(win: Win, hasMessages: Boolean) {
        if (PanelRules.docks(win)) docked = !PanelRules.shown(win, docked, hasMessages) else sheet = !sheet
    }
    fun pick(win: Win, s: ToolStep) {
        step = PanelLogic.key(s); tab = PanelLogic.STEPS
        if (PanelRules.docks(win)) docked = true else sheet = true
    }

    companion object {
        val Saver: Saver<PanelState, Any> = androidx.compose.runtime.saveable.listSaver(
            save = { listOf(it.docked, it.sheet, it.tab, it.step) },
            restore = { PanelState(it[0] as Boolean?, it[1] as Boolean, it[2] as String, it[3] as String) })
    }
}

/** How the thread reaches the panel: [pick] opens a step, [toggle] is null where the window has no room to advertise it. */
class PanelLink(val open: Boolean, val toggle: (() -> Unit)?, val pick: (ToolStep) -> Unit)
val LocalPanel = staticCompositionLocalOf<PanelLink?> { null }

@Composable
fun PanelToggle() {
    val p = LocalPanel.current ?: return
    p.toggle?.let { IconBtn(Ic.Panel, if (p.open) "Hide details" else "Show details", if (p.open) C.accentText else C.text, it) }
}

/** The thread with its details: beside it when there is room, over it as a sheet when there is not. [thread] has one call site at every size. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThreadWithPanel(win: Win, chat: ChatVm, state: PanelState, document: DocPage? = null, canAsk: Boolean = false, onModels: () -> Unit = {}, thread: @Composable () -> Unit) {
    val messages by chat.messages.collectAsStateWithLifecycle()
    // A document beside the chat takes the place of the details.
    val page = document?.takeIf { DocRules.beside(win) }
    // The document and the details of a chat on a health folder go with the chat, whose page has the Unlock.
    val behind = AppLockUi.behind(chat.convId.collectAsStateWithLifecycle().value); val health = behind?.folder != null
    val docked = page == null && PanelRules.shown(win, state.docked, messages.isNotEmpty())
    val toggle: (() -> Unit)? = if (win.size == SizeClass.Compact || page != null) null else ({ state.toggle(win, messages.isNotEmpty()) })
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxHeight().then(if (docked || page != null) Modifier.pane("Thread") else Modifier)) {
            CompositionLocalProvider(LocalPanel provides PanelLink(docked || state.sheet, toggle) { state.pick(win, it) }) { Constrained(win) { thread() } }
        }
        if (page != null && behind != null) AppLockUi.UnderLock(health) {
            Box(Modifier.width(1.dp).fillMaxHeight().background(C.line))
            Box(Modifier.width(DocRules.widthDp(win).dp).fillMaxHeight()) { DocumentReader(chat, page, beside = true, canAsk, onModels = onModels) }
        }
        if (docked && behind != null) AppLockUi.UnderLock(health) {
            Box(Modifier.width(1.dp).fillMaxHeight().background(C.line))
            Column(Modifier.width(PanelRules.widthDp(win.size).dp).fillMaxHeight().background(C.bg).statusBarsPadding().pane("Details")) {
                Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Display("Details", 24, modifier = Modifier.weight(1f), maxLines = 1)
                    IconBtn(Ic.Close, "Close details") { state.docked = false }
                }
                PanelBody(chat, state)
            }
        }
    }
    if (state.sheet && !PanelRules.docks(win) && behind != null) AppLockUi.UnderLock(health) {
        val half = Adaptive.heightClass(win.heightDp) != SizeClass.Compact && !Adaptive.tight(win.heightDp, win.fontScale)
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = !half)
        LaunchedEffect(half) { if (!half && sheetState.currentValue == SheetValue.PartiallyExpanded) sheetState.expand() }
        SteadyModalBottomSheet(
            onDismissRequest = { state.sheet = false },
            sheetState = sheetState,
            halfway = half,
            modifier = Modifier.closeOnKeys(Shortcut.Escape, Shortcut.Details) { state.sheet = false }.semantics { paneTitle = "Details" },
        ) { bottomCut ->
            PanelBody(chat, state, bottomCut)
        }
    }
}

@Composable
private fun ColumnScope.PanelBody(chat: ChatVm, state: PanelState, bottomCut: () -> Float = { 0f }) {
    val messages by chat.messages.collectAsStateWithLifecycle()
    val live by chat.live.collectAsStateWithLifecycle()
    val convId by chat.convId.collectAsStateWithLifecycle()
    val temporary by chat.temporary.collectAsStateWithLifecycle()
    val running = live?.steps.orEmpty()
    val turns = remember(messages, running) { PanelLogic.turns(messages, running) }
    val at = if (turns.isEmpty()) 0 else PanelLogic.turnOf(turns, state.step)
    val turn = turns.getOrNull(at)
    Segmented(PanelLogic.tabs, state.tab, Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { state.tab = it }
    if (state.tab == PanelLogic.STEPS && turns.size > 1) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = if (bigText()) Alignment.Top else Alignment.CenterVertically,
        ) {
            Text("Answer ${at + 1} of ${turns.size}", style = T.bold, color = C.text, minLines = if (bigText()) 2 else 1, modifier = Modifier.weight(1f))
            fun go(i: Int) { state.step = turns.getOrNull(i)?.steps?.firstOrNull()?.let { PanelLogic.key(it) } ?: state.step }
            IconBtn(Ic.Back, "Earlier answer", if (at > 0) C.text else C.edge) { go(at - 1) }
            IconBtn(Ic.Chevron, "Later answer", if (at < turns.lastIndex) C.text else C.edge) { go(at + 1) }
        }
    }
    // Over what scrolls, so that it is seen wherever the tab stands and also when the last thing of it went.
    val snack = remember { androidx.compose.material3.SnackbarHostState() }
    val scrollKey = if (state.tab == PanelLogic.STEPS) "steps:${turn?.id}" else state.tab
    val scroll = key(scrollKey) { rememberScrollState() }
    UnderMessage(Modifier.weight(1f).fillMaxWidth().cutBottom(bottomCut), Modifier.navigationBarsPadding(), message = { PassingMessage(snack, Modifier.fillMaxWidth()) }) { room -> Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(16.dp).padding(bottom = room).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (state.tab) {
            PanelLogic.STEPS -> StepsTab(turn, state, convId, temporary)
            PanelLogic.MEMORY -> MemoryTab(chat, snack)
            else -> FilesTab(chat, remember(messages) { PanelLogic.files(messages) }) { chat.papers.open(it); state.sheet = false }
        }
    } }
}

@Composable private fun Note(text: String) = Text(text, style = T.small, color = C.text2)

@Composable
private fun StepsTab(turn: PanelLogic.Turn?, state: PanelState, chatId: String?, temporary: Boolean) {
    if (turn == null) { Note("No tools used in this chat yet. Each one shows here, with what was sent and what came back."); return }
    Track(Modifier.fillMaxWidth()) { turn.steps.forEach { s -> key(turn.id, PanelLogic.key(s)) { StepStop(s, picked = PanelLogic.key(s) == state.step, chatId = chatId, temporary = temporary) } } }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun StepStop(s: ToolStep, picked: Boolean, chatId: String?, temporary: Boolean) {
    var open by rememberSaveable { mutableStateOf(false) }
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(picked) { if (picked) { open = true; view.bringIntoView() } }
    val failedRead = remember(s) { ReadPageCard.failedCard(s) }
    val (warns, shown) = remember(s.name, s.result, s.corrected) { StepText.warned(StepText.shown(s.name, s.result, s.corrected)) }
    val (color, word) = when {
        failedRead != null -> C.accent to "failed"
        s.status == "done" -> C.green to "done"
        s.status == "failed" -> C.accent to "failed"
        s.status == "denied" -> C.text3 to "declined"
        s.status == "waiting" -> C.amber to "needs your OK"
        s.status == CutStep.UNSURE -> C.amber to "may have been done already"
        else -> C.amber to "running"
    }
    TrackStop(color, pulse = s.status == "running" || s.status == "waiting") {
        Column(Modifier.fillMaxWidth().bringIntoViewRequester(view).clip(RoundedCornerShape(8.dp)).background(if (picked) C.surface2 else C.bg).padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(RoundedCornerShape(8.dp)).clickable(onClickLabel = if (open) "Hide details" else "Show details") { open = !open }
                .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }) {
                Text(ToolNames.plain(s.name), style = T.bold, color = C.text)
                if (ToolNames.plain(s.name) != s.name) Text(s.name, style = T.mono, color = C.text3)
                Text(listOfNotNull(word, took(s.ms), s.decision.ifBlank { null }).joinToString(" · "), style = T.small.copy(fontSize = 13.sp), color = C.text3)
                if (!open && failedRead != null) {
                    Text(failedRead.host, style = T.mono.copy(fontSize = 12.sp), color = C.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(failedRead.reason.ifBlank { "Could not read this page." }, style = T.small.copy(fontSize = 13.sp), color = C.text2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                } else {
                    if (!open && s.args.length > 2) Text(s.args, style = T.mono.copy(fontSize = 12.sp), color = C.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (warns) MailWarning()
                    if (!open && shown.isNotBlank()) Text(shown, style = T.small.copy(fontSize = 13.sp), color = C.text2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (open) {
                if (failedRead != null) {
                    Text(failedRead.reason.ifBlank { "Could not read this page." }, style = T.small, color = C.text2)
                    ReadStepActions(failedRead, chatId, temporary)
                }
                SelectionContainer {
                    Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Stencil("Sent"); Text(s.args.ifBlank { "{}" }, style = T.mono.copy(fontSize = 12.sp), color = C.text)
                        if (shown.isNotBlank()) { Stencil("Came back", modifier = Modifier.padding(top = 4.dp)); Text(shown, style = T.mono.copy(fontSize = 12.sp), color = C.text) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryTab(chat: ChatVm, snack: androidx.compose.material3.SnackbarHostState) {
    val ctx = LocalContext.current
    val temporary by chat.temporary.collectAsStateWithLifecycle()
    if (temporary) { Note("A temporary chat uses nothing from About me and keeps nothing."); return }
    val dao = remember { AppDb.get(ctx).dao() }
    val mems by dao.memories().collectAsStateWithLifecycle(emptyList())
    val messages by chat.messages.collectAsStateWithLifecycle()
    val live by chat.live.collectAsStateWithLifecycle()
    val conv by chat.conv.collectAsStateWithLifecycle()
    val use = remember(messages, live?.steps, mems, conv?.sys) { PanelLogic.memoryUse(messages, live?.steps.orEmpty(), mems, conv?.sys.orEmpty()) }
    val open = rememberAboutThing(snack) { chat.open(it) }
    @Composable fun row(m: app.caboose.data.Memory) { AboutRow(m) { open(m) }; Rule() }
    if (use.isEmpty) { Note("Nothing from About me was used or kept in this chat. All of it is under Chats, About me."); return }
    if (use.written.isNotEmpty()) {
        Section("Kept from this chat")
        use.written.forEach { (text, m) -> key("w$text") { if (m != null) row(m) else Text("$text (deleted)", style = T.small, color = C.text3) } }
    }
    if (use.used.isNotEmpty()) { Section("Used in this chat"); use.used.forEach { m -> key(m.id) { row(m) } } }
    if (use.remote.isNotEmpty()) { Section("From Nowledge Mem"); use.remote.forEach { Text(it, style = T.small, color = C.text) } }
}

@Composable
private fun FilesTab(chat: ChatVm, files: List<PanelLogic.ChatFile>, onDocument: (Long) -> Unit) {
    val ctx = LocalContext.current
    val temporary by chat.temporary.collectAsStateWithLifecycle()
    var view by rememberSaveable { mutableStateOf<String?>(null) }
    val papers = chat.papers.list.collectAsStateWithLifecycle().value.orEmpty()
    if (files.isEmpty() && papers.isEmpty()) { Note("No files in this chat. Documents, photos, text files, images and clips show here."); return }
    papers.forEach { d -> key("d${d.id}") { DocumentCard(d.name, d.about) { onDocument(d.id) } } }
    files.forEach { f ->
        key(f.key) {
            var open by rememberSaveable { mutableStateOf(false) }
            val private = f.path?.let { asks(File(it)) } ?: (f.doc.isNotEmpty() && PrivatePapers.asks(ctx, chat.filesDir().resolve(f.doc), f.said))
            // Its words close when the lock shuts, as its viewer does.
            if (AppLockUi.hides(private && open)) LaunchedEffect(Unit) { open = false }
            Column {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (f.kind == "Image" && f.path != null) Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp))) { FileImage(f.path, Modifier.fillMaxSize(), 200, desc = f.name, fill = true) { view = f.path } }
                    Column(Modifier.weight(1f)) {
                        Text(f.name, style = T.small, color = C.text, maxLines = upTo(2), overflow = TextOverflow.Ellipsis)
                        Text("${f.kind} · ${f.from}", style = T.small, color = C.text3)
                    }
                }
                Row {
                    if (f.kind == "Image") TextAction("Open") { AppLockUi.unlocked(ctx, private, PrivateWords.UNLOCK) { view = f.path } }
                    if (f.kind == "Text") TextAction(if (open) "Close" else "Open") { if (open) open = false else AppLockUi.unlocked(ctx, private, PrivateWords.UNLOCK) { open = true } }
                    if (f.path == null || uriOf(ctx, f.path) != null) TextAction("Share", C.text) { AppLockUi.unlocked(ctx, private, PrivateWords.UNLOCK) { shareFile(ctx, f, chat.sharing()) } }
                }
                if (open && !AppLockUi.hides(private)) SelectionContainer { Text(f.text, style = T.mono.copy(fontSize = 12.sp), color = C.text) }
            }
            Rule()
        }
    }
    view?.let { ImageViewer(Viewing(listOf(it)), canSave = !temporary, tempShareDir = chat.sharing()) { view = null } }
}

/** Null when the file is gone or lies outside the folders the app shares from. */
internal fun uriOf(ctx: Context, path: String) = runCatching { File(path).takeIf { it.exists() }?.let { FileProvider.getUriForFile(ctx, ctx.packageName + ".files", it) } }.getOrNull()

internal fun shareFile(ctx: Context, f: PanelLogic.ChatFile, tempDir: File? = null) {
    val send = Intent(Intent.ACTION_SEND)
    if (f.path == null) send.setType("text/plain").putExtra(Intent.EXTRA_TEXT, f.text).putExtra(Intent.EXTRA_SUBJECT, f.name)
    else {
        val src = File(f.path)
        val uri = if (f.kind == "Image" && src.isFile) {
            runCatching { ShareFiles.copyStripped(ctx, ShareFiles.folder(ctx, tempDir), src.name, "image/*", src).uri }.getOrNull()
        } else {
            uriOf(ctx, f.path)
        } ?: return ShareFiles.tell(ctx, ShareFiles.Sent.NO_FILE.why)
        send.setType(if (f.kind == "Image") "image/*" else "audio/*").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    if (tempDir != null) app.caboose.agent.TempResidue.recordExport(app.caboose.agent.TempResidue.ExportKind.SHARE, true)
    ShareFiles.startOrSay(ctx, Intent.createChooser(send, "Share ${f.kind.lowercase()}"), false)
}
