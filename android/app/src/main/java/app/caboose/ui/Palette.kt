package app.caboose.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.matchScore

/** One line of the palette. [hint] is its shortcut, if it has one. */
data class PaletteItem(val id: String, val label: String, val group: String, val hint: String = "")

object PaletteLogic {
    const val GO = "Go to"
    const val ACTIONS = "Actions"
    const val CHATS = "Chats"
    const val SETTINGS = "settings"
    const val SKILLS = "skills"
    const val TEMPORARY = "temporary"
    const val CHAT_PREFIX = "chat:"

    /** Everything that can be run. Nothing is listed that this server or this screen cannot do. */
    fun commands(live: Boolean, skills: Boolean): List<PaletteItem> =
        Shortcut.entries.filter { it.dest != null && (live || it.dest != Dest.Live) }.map { PaletteItem(it.name, it.label, GO, it.hint) } +
            listOfNotNull(PaletteItem(SETTINGS, "Settings", GO), if (skills) PaletteItem(SKILLS, "Skills", GO) else null) +
            listOf(Shortcut.NewChat, Shortcut.Composer, Shortcut.Details).map { PaletteItem(it.name, it.label, ACTIONS, it.hint) } +
            PaletteItem(TEMPORARY, "New temporary chat", ACTIONS)

    /** With no words: the commands, then the newest chats. With words: the best match first, whatever kind it is. */
    fun find(query: String, commands: List<PaletteItem>, chats: List<Conversation>, locked: Set<String> = emptySet(), title: (Conversation) -> String = { it.title }): List<PaletteItem> {
        val q = query.trim()
        // As in Chats: a locked chat stands in the list and no search finds it.
        val rows = chats.filter { q.isEmpty() || it.id !in locked }.map { PaletteItem(CHAT_PREFIX + it.id, title(it), CHATS) }
        if (q.isEmpty()) return commands + rows.take(RECENT)
        return (commands + rows).map { it to matchScore(it.label, q) }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }.take(MAX)
    }

    private const val RECENT = 8
    private const val MAX = 30
}

@Composable
internal fun KeyHint(text: String) {
    Text(text, style = T.mono.copy(fontSize = 12.sp), color = C.text3, maxLines = 1, modifier = Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(4.dp)).border(1.dp, C.line, androidx.compose.foundation.shape.RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
}

/** Destinations, recent chats and actions in one list. Works by touch too; the keys only make it faster. */
@Composable
fun Palette(live: Boolean, skills: Boolean, onRun: (String) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val convs by remember { AppDb.get(ctx).dao().conversations() }.collectAsStateWithLifecycle(emptyList())
    var q by rememberSaveable { mutableStateOf("") }
    var at by rememberSaveable { mutableIntStateOf(0) }
    val locked = AppLockUi.hiddenChats(convs)
    val rows = remember(q, convs, live, skills, locked) { PaletteLogic.find(q, PaletteLogic.commands(live, skills), convs, locked) { chatShownTitle(ctx, it) } }
    val sel = at.coerceIn(0, maxOf(rows.lastIndex, 0))
    val list = rememberLazyListState()
    val field = remember { FocusRequester() }
    val keys = hasKeyboard()
    LaunchedEffect(Unit) { field.requestFocus() }
    LaunchedEffect(sel) { if (list.layoutInfo.visibleItemsInfo.let { v -> v.isNotEmpty() && (sel <= v.first().index || sel >= v.last().index) }) list.scrollToItem(maxOf(sel - 2, 0)) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // The box fills the window to place the card near the top, so it takes the tap outside that closes the dialog. It is no button: a screen reader would stop on it.
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onClose() } }.safeDrawingPadding().padding(16.dp), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 560.dp).heightIn(max = 520.dp).clip(CardShape).background(C.surface).border(2.dp, C.text, CardShape).pointerInput(Unit) { detectTapGestures {} }
                .semantics { paneTitle = "Search or jump to" }.onPreviewKeyEvent { e ->
                    val n = e.nativeKeyEvent
                    if (n.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                    when {
                        n.keyCode == KeyEvent.KEYCODE_DPAD_DOWN -> { at = minOf(sel + 1, rows.lastIndex); true }
                        n.keyCode == KeyEvent.KEYCODE_DPAD_UP -> { at = maxOf(sel - 1, 0); true }
                        n.keyCode == KeyEvent.KEYCODE_ENTER || n.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER -> { rows.getOrNull(sel)?.let { onRun(it.id) }; true }
                        Shortcut.of(n).let { it == Shortcut.Palette || it == Shortcut.Escape } -> { onClose(); true }
                        else -> false
                    }
                }) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        if (q.isEmpty()) Text("Go to, open a chat, or run an action", style = T.body, color = C.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        BasicTextField(q, { q = it; at = 0 }, singleLine = true, textStyle = T.body.copy(color = C.text), cursorBrush = SolidColor(C.accent),
                            modifier = Modifier.fillMaxWidth().focusRequester(field).semantics { contentDescription = "Search chats and actions" })
                    }
                    if (keys) KeyHint("Esc") else IconBtn(Ic.Close, "Close", C.text3, onClose)
                }
                Rule(thick = true)
                if (rows.isEmpty()) Text("Nothing matches.", style = T.small, color = C.text2, modifier = Modifier.padding(16.dp))
                LazyColumn(Modifier.weight(1f, fill = false), state = list) {
                    itemsIndexed(rows, key = { _, r -> r.id }) { i, r ->
                        Column {
                            if (q.isBlank() && (i == 0 || rows[i - 1].group != r.group)) Section(r.group, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp))
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).background(if (i == sel) C.surface2 else C.surface).semantics { if (i == sel) selected = true }
                                .clickable(role = Role.Button) { onRun(r.id) }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(r.label, style = if (i == sel) T.bold else T.body, color = C.text, maxLines = upTo(1), overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                if (keys && r.hint.isNotEmpty()) KeyHint(r.hint) else if (q.isNotBlank()) Text(r.group, style = T.small, color = C.text3)
                            }
                        }
                    }
                }
            }
        }
    }
}
