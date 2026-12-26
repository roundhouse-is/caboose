package app.caboose.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Prefs
import app.caboose.folders.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext

/** What is being moved, and the words for the sheet and the line afterwards. */
internal data class MoveTarget(val mails: List<Long> = emptyList(), val entries: List<Long> = emptyList(), val title: String, val note: String, val suggested: String) {
    val subtitle: String get() = if (mails.size > 1) "Moving ${FolderWords.mails(mails.size)}" else "Moving: $title"
    fun movedLine(toName: String, isHealth: Boolean): String =
        (if (mails.size > 1) "Moved ${FolderWords.mails(mails.size)} to $toName" else "Moved to $toName") +
            if (isHealth) ". It will be locked with Your health." else ""
}

internal fun moveTargetFor(mails: List<FolderMail>, entries: List<FolderEntry> = emptyList(), title: String = ""): MoveTarget {
    val first = mails.filter { !it.isPaper }.maxByOrNull { it.at } ?: mails.maxByOrNull { it.at }
    val e = entries.maxByOrNull { it.at }
    val name = when {
        title.isNotBlank() -> title
        first != null -> Conversations.subject(first.subject).ifBlank { first.subject.ifBlank { "Mail" } }
        e != null -> e.words.ifBlank { FolderWords.label(e) }
        else -> "Mail"
    }
    val note = when {
        first != null && mails.size == 1 -> "${FolderWords.from(first)}, ${FolderWords.day(first.at)}"
        first != null -> "${FolderWords.mails(mails.size)}, ${FolderWords.day(first.at)}"
        e != null -> FolderWords.said(e).take(80)
        else -> ""
    }
    return MoveTarget(mails.map { it.id }, entries.map { it.id }, name, note, FolderName.of(mails, entries))
}

private data class MoveFolderRow(val folder: Folder, val line: String, val needs: Boolean, val latest: Long)

/**
 * The one sheet for a move: open folders in the order of the Folders page, then the closed ones folded. The folder that the item is in is
 * left out, and so are Your shopping and its order pages. Your health is there only while it is unlocked.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MoveSheet(fromId: Long, target: MoveTarget, onClose: () -> Unit, onMove: (Folder) -> Unit, onNew: (String) -> Unit) {
    val ctx = LocalContext.current
    val dao = remember { FolderDesk.dao(ctx) }
    val shop = remember { AppDb.get(ctx).shop() }
    val shelf by remember { dao.shelf() }.collectAsStateWithLifecycle(emptyList())
    val lockRevision = AppLock.revision
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<List<MoveFolderRow>>(emptyList()) }
    var closed by remember { mutableStateOf<List<MoveFolderRow>>(emptyList()) }
    var showClosed by rememberSaveable { mutableStateOf(false) }
    var naming by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(shelf, lockRevision, settings) {
        val excluded = withContext(Dispatchers.IO) { shop.allPages().map { it.folderId }.toSet() }
        val usable = shelf.filter {
            it.id != fromId && it.id !in excluded && !it.isPeople && (it.state == Folder.KEPT || it.state == Folder.CLOSED) &&
                !(it.kind == Folder.HEALTH && AppLock.applies(ctx) && AppLock.shut(ctx))
        }
        val loaded = withContext(Dispatchers.IO) {
            usable.map { f ->
                val mails = dao.mailsOnce(f.id); val entries = dao.entriesOnce(f.id)
                val state = FolderState(mails, entries)
                MoveFolderRow(f, FolderWords.standsShort(f, state), state.next != null, mails.maxOfOrNull { it.at } ?: 0L)
            }
        }
        open = loaded.filter { it.folder.state == Folder.KEPT }.sortedWith(compareByDescending<MoveFolderRow> { it.needs }.thenByDescending { it.latest })
        closed = loaded.filter { it.folder.state == Folder.CLOSED }.sortedByDescending { it.latest }
    }
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val others = remember(shelf) { shelf.filter { it.state == Folder.KEPT || it.state == Folder.CLOSED }.map { it.shown } }
    val problem = if (!naming || FolderName.normalized(name).isEmpty()) null else FolderName.problem(name, others)
    val canCreate = FolderName.normalized(name).isNotEmpty() && problem == null
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var field by remember(naming) { mutableStateOf(TextFieldValue(name, TextRange(0, name.length))) }
    LaunchedEffect(naming) {
        if (naming) {
            field = TextFieldValue(name, TextRange(0, name.length))
            withFrameNanos { }
            runCatching { focus.requestFocus() }
        }
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.surface, contentColor = C.text, scrimColor = Color.Black.copy(alpha = if (C.dark) 0.65f else 0.45f), shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        CompositionLocalProvider(LocalDensity provides density, LocalConfiguration provides configuration) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SheetTitle(if (naming) "New folder" else "Move to") }
                    IconBtn(Ic.Close, "Close", C.text, onClick = onClose)
                }
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(target.subtitle, style = T.small, color = C.text2)
                    if (naming) {
                        Stencil("Folder name")
                        BasicTextField(
                            value = field,
                            onValueChange = { v ->
                                val clean = FolderName.typed(v.text)
                                name = clean
                                field = if (clean == v.text) v else v.copy(text = clean, selection = TextRange(v.selection.start.coerceAtMost(clean.length), v.selection.end.coerceAtMost(clean.length)))
                            },
                            textStyle = T.body.copy(color = C.text),
                            cursorBrush = SolidColor(C.accent),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { keyboard?.hide() }),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).background(C.bg).border(2.dp, C.edge, RoundedCornerShape(10.dp))
                                .padding(horizontal = 12.dp, vertical = 12.dp).focusRequester(focus).semantics { contentDescription = "Folder name" },
                        )
                        if (FolderName.counter(name) != null) Text(FolderName.counter(name)!!, style = T.small, color = C.text2)
                        if (problem != null) Row(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Image(rememberVectorPainter(Ic.Warn), null, colorFilter = ColorFilter.tint(C.accentText), modifier = Modifier.size(18.dp))
                            Text(problem, style = T.small, color = C.accentText)
                        }
                        PrimaryButton("Create folder", Modifier.fillMaxWidth(), enabled = canCreate) { onNew(FolderName.normalized(name)) }
                        OutlineButton("Pick another folder", Modifier.fillMaxWidth()) { naming = false }
                    } else {
                        SheetRow("A new folder", "Named from what you move") { name = target.suggested; naming = true }
                        open.forEach { row -> key(row.folder.id) {
                            val extra = if (row.folder.kind == Folder.HEALTH) " It will be locked with Your health." else ""
                            SheetRow(row.folder.shown, row.line + extra) { onMove(row.folder) }
                        } }
                        if (closed.isNotEmpty()) {
                            Rule()
                            SheetRow("Closed folders", "${closed.size} closed") { showClosed = !showClosed }
                            if (showClosed) closed.forEach { row -> key(row.folder.id) {
                                val extra = if (row.folder.kind == Folder.HEALTH) " It will be locked with Your health." else ""
                                SheetRow(row.folder.shown, row.line + extra) { onMove(row.folder) }
                            } }
                        }
                    }
                }
            }
        }
    }
}

/** The sentence-case heading of a sheet, as the iPhone shows it. */
@Composable
internal fun SheetTitle(text: String) =
    Text(text, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.semantics { heading() })

/** The actions of a row on a sheet, as the iPhone shows them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ActionSheet(title: String, actions: List<MsgAction>, onClose: () -> Unit, onRun: (MsgAction) -> Unit) {
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.surface, contentColor = C.text, scrimColor = Color.Black.copy(alpha = if (C.dark) 0.65f else 0.45f), shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        CompositionLocalProvider(LocalDensity provides density, LocalConfiguration provides configuration) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SheetTitle(title) }
                    IconBtn(Ic.Close, "Close", C.text, onClick = onClose)
                }
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Panel {
                        actions.forEachIndexed { i, a ->
                            if (i > 0) Rule()
                            Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(CardShape).clickable(role = Role.Button) { onRun(a) }.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(a.label, style = T.bold, color = if (a.danger) C.accentText else C.text)
                                if (a.note.isNotEmpty()) Text(a.note, style = T.small, color = C.text2)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Runs the action that was [picked] on an [ActionSheet] once the sheet is gone and this window has the focus again, so that a sheet or a
 * keyboard it opens is not lost to the one that closes. The window tells both, and [FOCUS_MS] only bounds a focus that never comes back.
 */
@Composable
internal fun RunPicked(open: Boolean, picked: MutableState<MsgAction?>) {
    val window = LocalWindowInfo.current
    LaunchedEffect(open) {
        if (open) { picked.value = null; return@LaunchedEffect }
        val a = picked.value ?: return@LaunchedEffect
        withTimeoutOrNull(FOCUS_MS) { snapshotFlow { window.isWindowFocused }.first { it } }
        picked.value = null
        a.run()
    }
}
private const val FOCUS_MS = 2_000L

/** The rest of a page's actions, behind one button, on the same sheet as the iPhone. */
@Composable
internal fun SheetMoreMenu(actions: List<MsgAction>, tint: Color, label: String, title: String) {
    var open by remember { mutableStateOf(false) }
    val picked = remember { mutableStateOf<MsgAction?>(null) }
    RunPicked(open, picked)
    if (actions.isEmpty()) return
    Box {
        IconBtn(Ic.More, label, tint) { open = true }
        if (open) ActionSheet(title, actions, onClose = { open = false }, onRun = { a -> open = false; picked.value = a })
    }
}

/** The line after a move, with Undo and Open. At the largest text the buttons stand under the words on a solid ground. */
@Composable
internal fun MovedBar(said: String, onUndo: () -> Unit, onOpen: () -> Unit) {
    val large = bigText() || LocalDensity.current.fontScale > 1.3f
    Panel(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), border = C.inv, fill = C.inv) {
        if (large) Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(said, style = T.body, color = C.onInv)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TextAction("Undo", C.onInv) { onUndo() }
                TextAction("Open", C.onInv) { onOpen() }
            }
        } else Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(said, style = T.body, color = C.onInv, modifier = Modifier.weight(1f).padding(start = 4.dp, end = 6.dp))
            TextAction("Undo", C.onInv) { onUndo() }
            TextAction("Open", C.onInv) { onOpen() }
        }
    }
}

/** A check mark drawn with round strokes, clear at any size. */
@Composable
internal fun CheckMark(on: Boolean, modifier: Modifier = Modifier, box: Dp = 22.dp) {
    val ink = C.bg
    Box(modifier.size(box).clip(RoundedCornerShape(5.dp)).background(if (on) C.text else C.bg).border(2.dp, if (on) C.text else C.edge, RoundedCornerShape(5.dp)), contentAlignment = Alignment.Center) {
        if (on) Canvas(Modifier.size(box * 0.64f)) {
            val w = size.width; val h = size.height; val stroke = 2.4.dp.toPx()
            drawLine(ink, androidx.compose.ui.geometry.Offset(w * 0.16f, h * 0.52f), androidx.compose.ui.geometry.Offset(w * 0.42f, h * 0.78f), strokeWidth = stroke, cap = StrokeCap.Round)
            drawLine(ink, androidx.compose.ui.geometry.Offset(w * 0.42f, h * 0.78f), androidx.compose.ui.geometry.Offset(w * 0.86f, h * 0.22f), strokeWidth = stroke, cap = StrokeCap.Round)
        }
    }
}

/** A tick at the left of a row in pick mode. */
@Composable
internal fun PickTick(on: Boolean, onClick: () -> Unit) {
    val label = if (on) "picked" else "not picked"
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Checkbox, onClick = onClick).semantics { contentDescription = label }.padding(13.dp), contentAlignment = Alignment.Center) {
        CheckMark(on)
    }
}

/** The bar at the foot of a folder while some rows are picked. */
@Composable
internal fun PickBar(count: Int, onMove: () -> Unit, onOut: () -> Unit, onCancel: () -> Unit) {
    val large = bigText() || LocalDensity.current.fontScale > 1.3f
    Column(Modifier.fillMaxWidth().background(C.bg).navigationBarsPadding()) {
        Rule(thick = true)
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (large) 8.dp else 10.dp), verticalArrangement = Arrangement.spacedBy(if (large) 6.dp else 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("$count picked", style = T.bold, color = C.text, modifier = Modifier.weight(1f))
                if (count > 0) TextAction("Cancel", C.text, onClick = onCancel)
            }
            if (count == 0) Text("Tap rows to pick.", style = T.small, color = C.text2)
            val secondaryLabel = if (count == 0) "Cancel" else "Not these"
            val secondaryAction = if (count == 0) onCancel else onOut
            if (large) {
                PrimaryButton("Move", Modifier.fillMaxWidth(), enabled = count > 0) { onMove() }
                OutlineButton(secondaryLabel, Modifier.fillMaxWidth()) { secondaryAction() }
            } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton(secondaryLabel, Modifier.weight(1f)) { secondaryAction() }
                PrimaryButton("Move", Modifier.weight(1f), enabled = count > 0) { onMove() }
            }
        }
    }
}

/** The folders that two folders can be put together with. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun JoinPickSheet(fromId: Long, fromName: String, onClose: () -> Unit, onPick: (Folder) -> Unit) {
    val ctx = LocalContext.current
    val dao = remember { FolderDesk.dao(ctx) }
    val shop = remember { AppDb.get(ctx).shop() }
    val shelf by remember { dao.shelf() }.collectAsStateWithLifecycle(emptyList())
    val lockRevision = AppLock.revision
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<List<MoveFolderRow>>(emptyList()) }
    var closed by remember { mutableStateOf<List<MoveFolderRow>>(emptyList()) }
    LaunchedEffect(shelf, lockRevision, settings) {
        val excluded = withContext(Dispatchers.IO) { shop.allPages().map { it.folderId }.toSet() }
        val usable = shelf.filter {
            it.id != fromId && it.id !in excluded && !it.apart && (it.state == Folder.KEPT || it.state == Folder.CLOSED)
        }
        val loaded = withContext(Dispatchers.IO) {
            usable.map { f ->
                val mails = dao.mailsOnce(f.id); val entries = dao.entriesOnce(f.id)
                val state = FolderState(mails, entries)
                MoveFolderRow(f, FolderWords.standsShort(f, state), state.next != null, mails.maxOfOrNull { it.at } ?: 0L)
            }
        }
        open = loaded.filter { it.folder.state == Folder.KEPT }.sortedWith(compareByDescending<MoveFolderRow> { it.needs }.thenByDescending { it.latest })
        closed = loaded.filter { it.folder.state == Folder.CLOSED }.sortedByDescending { it.latest }
    }
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.surface, contentColor = C.text, scrimColor = Color.Black.copy(alpha = if (C.dark) 0.65f else 0.45f), shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        CompositionLocalProvider(LocalDensity provides density, LocalConfiguration provides configuration) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SheetTitle("Put together with") }
                    IconBtn(Ic.Close, "Close", C.text, onClick = onClose)
                }
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (fromName.isNotBlank()) Text("Joining $fromName", style = T.small, color = C.text2)
                    open.forEach { row -> key(row.folder.id) { SheetRow(row.folder.shown, row.line) { onPick(row.folder) } } }
                    closed.forEach { row -> key(row.folder.id) { SheetRow(row.folder.shown, row.line) { onPick(row.folder) } } }
                }
            }
        }
    }
}

/** The sheet that puts two folders together, with the name that wins and can be changed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun JoinSheet(keep: Folder, other: Folder, onClose: () -> Unit, onBack: () -> Unit, onConfirm: (String) -> Unit) {
    val ctx = LocalContext.current
    val dao = remember { FolderDesk.dao(ctx) }
    val shelf by remember { dao.shelf() }.collectAsStateWithLifecycle(emptyList())
    val others = remember(shelf, keep.id, other.id) { shelf.filter { it.id != keep.id && it.id != other.id }.map { it.shown } }
    val start = FolderJoin.name(keep, other)
    var name by rememberSaveable(keep.id, other.id) { mutableStateOf(start) }
    var field by remember(keep.id, other.id) { mutableStateOf(TextFieldValue(name, TextRange(name.length))) }
    val problem = if (FolderName.normalized(name).isEmpty()) null else FolderName.problem(name, others)
    val canGo = FolderName.normalized(name).isNotEmpty() && problem == null
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(name) {
        if (field.text != name) field = TextFieldValue(name, TextRange(name.length))
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.surface, contentColor = C.text, scrimColor = Color.Black.copy(alpha = if (C.dark) 0.65f else 0.45f), shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        CompositionLocalProvider(LocalDensity provides density, LocalConfiguration provides configuration) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SheetTitle("Put together") }
                    IconBtn(Ic.Close, "Close", C.text, onClick = onClose)
                }
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${keep.shown} and ${other.shown} become one folder.", style = T.body, color = C.text)
                    Stencil("Name")
                    BasicTextField(
                        value = field,
                        onValueChange = { v ->
                            val clean = FolderName.typed(v.text)
                            name = clean
                            field = if (clean == v.text) v else v.copy(text = clean, selection = TextRange(v.selection.start.coerceAtMost(clean.length), v.selection.end.coerceAtMost(clean.length)))
                        },
                        textStyle = T.body.copy(color = C.text),
                        cursorBrush = SolidColor(C.accent),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { keyboard?.hide() }),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).background(C.bg).border(2.dp, C.edge, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 12.dp).semantics { contentDescription = "Name" },
                    )
                    FolderName.counter(name)?.let { Text(it, style = T.small, color = C.text2) }
                    if (problem != null) Row(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Image(rememberVectorPainter(Ic.Warn), null, colorFilter = ColorFilter.tint(C.accentText), modifier = Modifier.size(18.dp))
                        Text(problem, style = T.small, color = C.accentText)
                    }
                    PrimaryButton("Put together", Modifier.fillMaxWidth(), enabled = canGo) { onConfirm(FolderName.normalized(name)) }
                    OutlineButton("Pick another folder", Modifier.fillMaxWidth()) { onBack() }
                    Text("Steps, dates, expenses and reminders of both stay. A mail in both is kept once.", style = T.small, color = C.text2)
                }
            }
        }
    }
}
