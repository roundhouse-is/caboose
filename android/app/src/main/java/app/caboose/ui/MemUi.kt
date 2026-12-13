package app.caboose.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.MemTools
import app.caboose.agent.ToolLevels
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.mem.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Settings, Nowledge Mem. The global switch is the only thing that picks the memory source. */
@Composable
fun MemSection(prefs: Prefs, s: Settings) {
    val scope = rememberCoroutineScope()
    var url by remember(s.memUrl) { mutableStateOf(s.memUrl) }
    var key by remember { mutableStateOf("") }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val status by MemHub.status.collectAsStateWithLifecycle()
    val (tone, line) = ConnectionsLogic.memLine(if (s.memOn || status != MemStatus.NotChecked) status else MemStatus.NotChecked)
    Panel {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Use Nowledge Mem", style = T.bold, color = C.text)
                    Text("Memory and context come from your Mem. When off, Caboose uses its own memory.", style = T.small.copy(fontSize = 13.sp), color = C.text3)
                }
                CabooseSwitch(s.memOn, "Use Nowledge Mem") { on -> if (on) MemSync.startFromNow(ctx); prefs.update { it.copy(memOn = on) } }
            }
            Rule()
            Stencil("Address"); Field(url, "https://", mono = true) { url = it }
            Stencil("API key"); Field(key, if (s.memKey.isNotEmpty()) "Key saved. Paste a new one to replace." else "Key", secret = true, mono = true) { key = it }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlineButton("Save and check") {
                    prefs.update { it.copy(memUrl = url, memKey = key.ifBlank { it.memKey }) }; key = ""
                    scope.launch { if (MemHub.check(prefs.value) == MemStatus.Connected) MemSync.kick(ctx) }
                }
                Lamp(tone(tone), 10.dp, pulse = status == MemStatus.Checking)
                Text(line, style = T.small, color = C.text2, modifier = Modifier.weight(1f))
            }
            Text("Works on your tailnet or with an Access Anywhere address. Chats you save go to your own Mem. Nothing goes to Roundhouse for this.", style = T.small.copy(fontSize = 12.5.sp), color = C.text3)
            if (s.memOn) {
                Rule()
                MemSyncRows(prefs, s)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Show Working Memory in new chats", style = T.body, color = C.text, modifier = Modifier.weight(1f))
                    CabooseSwitch(s.memCard, "Show Working Memory in new chats") { on -> prefs.update { it.copy(memCard = on) } }
                }
                MemTools.names.forEach { n ->
                    val lv = if (s.toolOn[n] == false) "off" else s.toolPerm[n] ?: MemTools.defs().first { d -> d.name == n }.defaultPerm
                    Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (n == MemTools.SEARCH) "Search memory" else "Save memory", style = T.monoB, color = C.text, modifier = Modifier.weight(1f))
                        PermTag(lv) { prefs.update { st -> ToolLevels.set(st, n, ToolLevels.next(lv)) } }
                    }
                }
                Text("Space: Default", style = T.small.copy(fontSize = 12.5.sp), color = C.text3)
            }
        }
    }
}

@Composable private fun tone(t: LampTone) = when (t) { LampTone.Green -> C.green; LampTone.Amber -> C.amber; LampTone.Red -> C.accent; LampTone.Grey -> C.text3 }

/** The card on an empty chat. It reads Mem once and draws nothing unless Mem is on, reachable and has content. */
@Composable
fun WorkingMemoryCard(prefs: Prefs, s: Settings, onUse: (String) -> Unit) {
    val today = remember { LocalDate.now().toString() }
    var lines by remember { mutableStateOf<List<String>>(emptyList()) }
    var full by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf(false) }
    val on = MemHub.active(s) && s.memCard && s.memHideDay != today
    LaunchedEffect(on, s.memUrl) {
        lines = if (on) MemHub.card(prefs.value) else emptyList()
        full = if (on && lines.isNotEmpty()) runCatching { MemHub.client(prefs.value).workingMemory() }.getOrNull()?.take(1_500) else null
    }
    if (!on || lines.isEmpty()) return
    Panel(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics(mergeDescendants = true) { contentDescription = "Working Memory, ${lines.size} items" }) {
        Column(Modifier.clickable { expanded = !expanded }.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row { Stencil("Working memory", modifier = Modifier.weight(1f)); Stencil("Nowledge Mem") }
            if (expanded && full != null) Text(full!!.replace("**", ""), style = T.small, color = C.text) else lines.forEach { Text(it, style = T.small, color = C.text, maxLines = 2) }
            Row {
                TextAction("Use as context") { onUse(lines.first()) }
                TextAction("Hide today", C.text2) { prefs.update { it.copy(memHideDay = today) } }
            }
        }
    }
}

/** Save as decision: prefilled, editable, and nothing leaves the phone until "Save to Mem". */
@Composable
fun SaveDecisionDialog(s: Settings, text: String, onClose: () -> Unit, onSaved: (id: String) -> Unit, onFailed: () -> Unit) {
    var title by remember { mutableStateOf(MemParse.decisionTitle(text)) }
    var body by remember { mutableStateOf(text) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = onClose, containerColor = C.surface, title = { Text("Save as decision", style = T.bold, color = C.text) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Stencil("Title"); Field(title, "Title") { title = it }
            Stencil("What was decided"); Field(body, "Decision", singleLine = false) { body = it }
            Text("This sends the text to your Mem at the address in Settings.", style = T.small.copy(fontSize = 12.5.sp), color = C.text3)
        } },
        confirmButton = { TextAction(if (busy) "Saving" else "Save to Mem") {
            if (busy || body.isBlank()) return@TextAction
            busy = true
            scope.launch {
                runCatching { MemHub.client(s).saveDecision(title.trim().ifBlank { MemParse.decisionTitle(body) }, body.trim()) }.onSuccess(onSaved).onFailure { onFailed() }
                onClose()
            }
        } },
        dismissButton = { TextAction("Cancel", C.text2, onClose) })
}

/** The line under the message after a save, with Undo for ten seconds when Mem gave an id back. */
@Composable
fun DecisionReceipt(s: Settings, id: String?, failed: Boolean, onRetry: () -> Unit, onGone: () -> Unit) {
    var undoable by remember(id) { mutableStateOf(!id.isNullOrEmpty()) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(id) { if (!id.isNullOrEmpty()) { delay(10_000); undoable = false } }
    if (failed) Row(verticalAlignment = Alignment.CenterVertically) { Text("Not saved. Mem did not answer.", style = T.small, color = C.accentText); TextAction("Retry", onClick = onRetry) }
    else Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Saved to Mem as a decision.", style = T.small, color = C.green)
        if (undoable) TextAction("Undo", C.text2) { scope.launch { runCatching { MemHub.client(s).delete(id!!) }; onGone() } }
    }
}
