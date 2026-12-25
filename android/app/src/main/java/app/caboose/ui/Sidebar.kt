package app.caboose.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Prefs
import app.caboose.data.Conversation
import app.caboose.data.historyGroup
import kotlinx.coroutines.launch

/** Destinations and the conversation list. At Expanded this is History, so Library leaves its own History tab out. */
@Composable
fun NavSidebar(current: String, live: Boolean, openId: String?, timetableCount: Int = 0, timetableOverdue: Int = 0, onGo: (Dest) -> Unit, onPalette: () -> Unit, onNewChat: () -> Unit, onOpen: (String) -> Unit, /** Null when no folder can be made. */ onTrack: ((String) -> Unit)?, onDelete: (String) -> Unit, onNews: () -> Unit = {}) {
    val ctx = LocalContext.current
    val dao = remember { AppDb.get(ctx).dao() }
    val documents = remember { AppDb.get(ctx).documents() }
    val scope = rememberCoroutineScope()
    val convs by remember { dao.conversations() }.collectAsStateWithLifecycle(emptyList())
    val snack = remember { SnackbarHostState() }
    var going by remember { mutableStateOf(setOf<String>()) }
    // The same as in Library: the row goes at once, the chat when the offer to undo ends or the sidebar does.
    fun remove(c: Conversation) = scope.launch {
        val open = c.id == openId
        going = going + c.id
        if (open) onNewChat()
        var undo = false
        try { undo = snack.offerUndo(ctx, DocWords.deleted(chatShownTitle(ctx, c), documents.count(c.id))) }
        finally { if (undo) { going = going - c.id; if (open) onOpen(c.id) } else onDelete(c.id) }
    }
    // At a large font the words need the room more than the hints do.
    val keys = hasKeyboard() && !rememberWin().bigFont
    Row(Modifier.fillMaxHeight().background(C.bg)) {
        Column(Modifier.width(Adaptive.SIDEBAR_DP.dp).fillMaxHeight().statusBarsPadding().navigationBarsPadding().pane("Conversations")) {
            @Composable fun action(icon: ImageVector, label: String, hint: String, color: Color, onClick: () -> Unit) =
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Image(rememberVectorPainter(icon), null, colorFilter = ColorFilter.tint(color), modifier = Modifier.size(24.dp))
                    Text(label, style = T.bold, color = color, maxLines = upTo(1), overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (keys) KeyHint(hint)
                }
            action(Ic.Plus, "New chat", Shortcut.NewChat.hint, C.accentText, onNewChat)
            action(Ic.Search, "Search", Shortcut.Palette.hint, C.text2, onPalette)
            Rule()
            // The list scrolls as one, so a short window or big text never squeezes the chats out.
            // The keyboard of the chat beside it reaches under here, and would hide Undo.
            UnderMessage(Modifier.weight(1f), Modifier.imePadding(), message = { PassingMessage(snack, Modifier.fillMaxWidth()) }) { room ->
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = room)) {
                items(Dest.entries.filter { live || it != Dest.Live }, key = { it.route }) { d ->
                    val on = d.route == current || (d == Dest.Chat && current == "chat")
                    val badge = if (d == Dest.Timetable) timetableCount else 0
                    val spoken = if (badge > 0) "${d.label}, $badge for today" + (if (timetableOverdue > 0) ", $timetableOverdue overdue" else "") else d.label
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { role = Role.Tab; selected = on; contentDescription = spoken }.focusRing().clickable { onGo(d) }.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.width(4.dp).height(24.dp).background(if (on) C.accent else Color.Transparent))
                        Image(rememberVectorPainter(d.icon), null, colorFilter = ColorFilter.tint(if (d == Dest.Live) C.accentText else if (on) C.text else C.text3), modifier = Modifier.size(24.dp))
                        Text(d.label, style = T.bold, color = if (on) C.text else C.text2, maxLines = 1, modifier = Modifier.weight(1f))
                        if (badge > 0) TabBadge(badge)
                    }
                }
                item("rule") { Rule() }
                convs.filter { it.id !in going }.groupBy { historyGroup(it.updatedAt, it.pinned) }.forEach { (group, rows) ->
                    item("g$group") { Section(group, modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp)) }
                    items(rows, key = { it.id }) { c ->
                        SidebarRow(c, c.id == openId, { onOpen(c.id) }, { scope.launch { dao.setPinned(c.id, !c.pinned) } }, onTrack?.let { run -> { run(c.id) } }, { remove(c) })
                    }
                }
            }
            }
            // Under the list: nothing in it moves when the line goes, and it is seen wherever the list stands.
            NewsLine(inset = 16.dp, keepsRoom = false, onOpen = onNews)
        }
        Box(Modifier.width(2.dp).fillMaxHeight().background(C.text))
    }
}

@Composable
private fun SidebarRow(c: Conversation, on: Boolean, onOpen: () -> Unit, onPin: () -> Unit, onTrack: (() -> Unit)?, onDelete: () -> Unit) {
    val ctx = LocalContext.current
    val lockRevision = AppLock.revision
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val shownTitle = chatShownTitle(ctx, c)
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().background(if (on) C.surface2 else C.bg), verticalAlignment = Alignment.CenterVertically) {
        Text(shownTitle, style = if (on) T.bold else T.body, color = if (on) C.text else C.text2, maxLines = if (on) Int.MAX_VALUE else upTo(1), overflow = TextOverflow.Ellipsis, // The open chat has its whole title here.
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { if (on) selected = true }.focusRing().clickable(onClick = onOpen).padding(start = 16.dp, top = 12.dp, bottom = 12.dp))
        Box {
            IconBtn(Ic.More, "More for chat: $shownTitle", C.text3) { menu = true }
            DropdownMenu(menu, { menu = false }, containerColor = C.surface) {
                DropdownMenuItem({ Text(if (c.pinned) "Unpin chat" else "Pin chat", style = T.body, color = C.text) }, { menu = false; onPin() })
                onTrack?.let { run -> DropdownMenuItem({ Text("Keep track of this", style = T.body, color = C.text) }, { menu = false; run() }) }
                DropdownMenuItem({ Text("Delete chat", style = T.body, color = C.accentText) }, { menu = false; onDelete() })
            }
        }
    }
}
