package app.caboose.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.historyGroup
import kotlinx.coroutines.launch

/** Destinations and the conversation list. At Expanded this is History, so Library leaves its own History tab out. */
@Composable
fun NavSidebar(current: String, live: Boolean, openId: String?, onGo: (Dest) -> Unit, onPalette: () -> Unit, onNewChat: () -> Unit, onOpen: (String) -> Unit, onDelete: (String) -> Unit) {
    val ctx = LocalContext.current
    val dao = remember { AppDb.get(ctx).dao() }
    val scope = rememberCoroutineScope()
    val convs by remember { dao.conversations() }.collectAsStateWithLifecycle(emptyList())
    var confirm by remember { mutableStateOf<Conversation?>(null) }
    // At a large font the words need the room more than the hints do.
    val keys = hasKeyboard() && !rememberWin().bigFont
    Row(Modifier.fillMaxHeight().background(C.bg)) {
        Column(Modifier.width(Adaptive.SIDEBAR_DP.dp).fillMaxHeight().statusBarsPadding().navigationBarsPadding().semantics { paneTitle = "Conversations" }) {
            @Composable fun action(icon: ImageVector, label: String, hint: String, color: Color, onClick: () -> Unit) =
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Image(rememberVectorPainter(icon), null, colorFilter = ColorFilter.tint(color), modifier = Modifier.size(24.dp))
                    Text(label, style = T.bold, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (keys) KeyHint(hint)
                }
            action(Ic.Plus, "New chat", Shortcut.NewChat.hint, C.accentText, onNewChat)
            action(Ic.Search, "Search", Shortcut.Palette.hint, C.text2, onPalette)
            Rule()
            // The list scrolls as one, so a short window or big text never squeezes the chats out.
            LazyColumn(Modifier.weight(1f)) {
                items(Dest.entries.filter { live || it != Dest.Live }, key = { it.route }) { d ->
                    val on = d.route == current
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { role = Role.Tab; selected = on }.focusRing().clickable { onGo(d) }.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.width(4.dp).height(24.dp).background(if (on) C.accent else Color.Transparent))
                        Image(rememberVectorPainter(d.icon), null, colorFilter = ColorFilter.tint(if (d == Dest.Live) C.accentText else if (on) C.text else C.text3), modifier = Modifier.size(24.dp))
                        Text(d.label, style = T.bold, color = if (on) C.text else C.text2, maxLines = 1)
                    }
                }
                item("rule") { Rule() }
                convs.groupBy { historyGroup(it.updatedAt, it.pinned) }.forEach { (group, rows) ->
                    item("g$group") { Stencil(group, modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp)) }
                    items(rows, key = { it.id }) { c ->
                        SidebarRow(c, c.id == openId, { onOpen(c.id) }, { scope.launch { dao.setPinned(c.id, !c.pinned) } }, { confirm = c })
                    }
                }
            }
        }
        Box(Modifier.width(2.dp).fillMaxHeight().background(C.text))
    }
    confirm?.let { c -> DeleteChatDialog(c, { onDelete(c.id); confirm = null }) { confirm = null } }
}

@Composable
private fun SidebarRow(c: Conversation, on: Boolean, onOpen: () -> Unit, onPin: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().background(if (on) C.surface2 else C.bg), verticalAlignment = Alignment.CenterVertically) {
        Text(c.title, style = if (on) T.bold else T.body, color = if (on) C.text else C.text2, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { selected = on }.focusRing().clickable(onClick = onOpen).padding(start = 16.dp, top = 12.dp, bottom = 12.dp))
        Box {
            IconBtn(Ic.More, "More for chat: ${c.title}", C.text3) { menu = true }
            DropdownMenu(menu, { menu = false }, containerColor = C.surface) {
                DropdownMenuItem({ Text(if (c.pinned) "Unpin chat" else "Pin chat", style = T.body, color = C.text) }, { menu = false; onPin() })
                DropdownMenuItem({ Text("Delete chat", style = T.body, color = C.accentText) }, { menu = false; onDelete() })
            }
        }
    }
}

@Composable
fun DeleteChatDialog(c: Conversation, onDelete: () -> Unit, onKeep: () -> Unit) =
    AlertDialog(onDismissRequest = onKeep, containerColor = C.surface, title = { Text("Delete this chat?", style = T.bold, color = C.text) },
        text = { Text("“${c.title}” and its messages, images and clips are removed from this phone. Backups made earlier still hold a copy.", style = T.small, color = C.text2) },
        confirmButton = { TextAction("Delete", C.accentText, onDelete) },
        dismissButton = { TextAction("Keep", C.text2, onKeep) })
