package app.caboose.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.mem.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The words for sync state, apart from the screen so they can be tested. */
object MemSyncText {
    const val OFFLINE = "Mem offline. Using local memory."

    fun time(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val t = Instant.ofEpochMilli(at).atZone(zone)
        val same = t.toLocalDate() == Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return t.format(DateTimeFormatter.ofPattern(if (same) "HH:mm" else "d MMM HH:mm", Locale.ENGLISH))
    }

    fun chat(id: String, st: MemSyncState, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val at = st.cursors[id]?.at ?: 0
        return when { id in st.skip -> "Sync off for this chat"; at > 0 -> "Synced to Mem ${time(at, now, zone)}"; else -> "Not synced" }
    }

    fun settings(st: MemSyncState, now: Long, zone: ZoneId = ZoneId.systemDefault()): String = when {
        st.error.isNotBlank() -> "Last sync failed. ${st.error} It tries again later."
        st.lastAt > 0 -> "Last sync ${time(st.lastAt, now, zone)} · ${st.lastChats} chat" + if (st.lastChats == 1) "" else "s"
        else -> "Nothing synced yet."
    }
}

/** The sync switch and its last result, inside the Nowledge Mem section. */
@Composable
fun MemSyncRows(prefs: Prefs, s: Settings) {
    val ctx = LocalContext.current
    val st by remember { MemSyncStore.get(ctx) }.flow.collectAsStateWithLifecycle()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Sync chats after they go quiet", style = T.body, color = C.text)
            Text("Sends the words of a chat to your Mem after ${MemSyncPlan.QUIET_MS / 60_000} quiet minutes. Older chats are sent only if you continue them. Temporary chats are never sent.", style = T.small.copy(fontSize = 13.sp), color = C.text3)
        }
        CabooseSwitch(s.memSync, "Sync chats after they go quiet") { on -> if (on) MemSync.startFromNow(ctx); prefs.update { it.copy(memSync = on) } }
    }
    if (s.memSync) Text(MemSyncText.settings(st, System.currentTimeMillis()), style = T.small, color = if (st.error.isBlank()) C.text2 else C.accentText)
}

/** Grey chips under the chat header: Mem was down when this chat started, and the chat's sync state with its opt-out. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemChatStrip(chat: String?, temporary: Boolean, s: Settings) {
    if (chat == null || temporary || !MemHub.active(s)) return
    val ctx = LocalContext.current
    val store = remember { MemSyncStore.get(ctx) }
    val st by store.flow.collectAsStateWithLifecycle()
    var open by remember(chat) { mutableStateOf(false) }
    val offline = chat in st.offline
    if (!offline && !s.memSync) return
    val line = MemSyncText.chat(chat, st, System.currentTimeMillis())
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (offline) GreyChip(MemSyncText.OFFLINE)
        if (s.memSync) GreyChip(line) { open = true }
    }
    val skipped = chat in st.skip
    if (open) AlertDialog(onDismissRequest = { open = false }, containerColor = C.surface,
        title = { Text(line, style = T.bold, color = C.text) },
        text = { Text(if (skipped) "Nothing new from this chat goes to your Mem. Turning sync on sends the whole chat." else "This chat goes to your Mem after ${MemSyncPlan.QUIET_MS / 60_000} quiet minutes. Turning sync off keeps new messages on this phone. What is already in Mem stays there.", style = T.small, color = C.text2) },
        confirmButton = { TextAction(if (skipped) "Sync this chat" else "Do not sync this chat") {
            store.update { it.copy(skip = if (skipped) it.skip - chat else it.skip + chat) }; open = false
        } },
        dismissButton = { TextAction("Close", C.text2) { open = false } })
}

@Composable
private fun GreyChip(text: String, onClick: (() -> Unit)? = null) {
    Box(Modifier.heightIn(min = if (onClick != null) 48.dp else 32.dp).then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier.padding(vertical = 8.dp)).semantics(mergeDescendants = true) {}, contentAlignment = Alignment.Center) {
        Row(Modifier.clip(PillShape).border(2.dp, C.line, PillShape).padding(horizontal = 12.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Lamp(C.text3)
            Text(text, style = T.small.copy(fontSize = 12.5.sp), color = C.text2)
        }
    }
}
