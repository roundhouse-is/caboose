package app.caboose.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.MemTools
import app.caboose.agent.ToolLevels
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.data.memWords
import app.caboose.mem.*
import app.caboose.net.ServerKey
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Settings, Nowledge Mem. The global switch is the only thing that picks the memory source. */
@Composable
fun MemSection(prefs: Prefs, s: Settings) {
    val scope = rememberCoroutineScope()
    var url by remember(s.memUrl) { mutableStateOf(s.memUrl) }
    var key by remember { mutableStateOf("") }; var fault by remember { mutableStateOf<String?>(null) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val spaces by MemHub.spaces.collectAsStateWithLifecycle()
    val choice = MemSpaces.choice(spaces, s)
    var space by remember(s.memSpace) { mutableStateOf(s.memSpace) }
    LaunchedEffect(s.memOn, s.memUrl) { MemHub.settled(prefs.value) }
    val status by MemHub.status.collectAsStateWithLifecycle()
    val (tone, line) = ConnectionsLogic.memLine(if (s.memOn || status != MemStatus.NotChecked) status else MemStatus.NotChecked)
    Panel {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SwitchRow("Use Nowledge Mem", s.memOn, "Memory and context come from your Mem. When off, Caboose uses About me on this phone.", strong = true) { on -> if (on) MemSync.startFromNow(ctx); prefs.update { it.copy(memOn = on) } }
            Rule()
            Stencil("Address"); Field(url, "https://", mono = true, label = "Address") { url = it }
            Stencil("API key"); Field(key, if (s.memKey.isNotEmpty()) "Key saved. Paste a new one to replace." else "Key", secret = true, mono = true, label = "API key") { key = it; fault = null }
            val bad = ServerKey.problem("", key)
            (bad ?: fault ?: s.memWords())?.let { Text(it, style = T.small, color = C.accentText) }
            if (s.memOn && choice == MemSpaces.Choice.Type) { Stencil("Space"); Field(space, MemSpaces.DEFAULT, label = "Space") { space = it } }
            ButtonWithStatus("Save and check", if (s.memShut != null) "" else line, tone(tone), enabled = bad == null, pulse = status == MemStatus.Checking) {
                fault = prefs.save { st -> MemSpaces.moved(if (choice == MemSpaces.Choice.Type) MemSpaces.typed(st, space) else st, url).let { it.copy(memKey = ServerKey.clean(key).ifEmpty { it.memKey }) } }
                if (fault == null) { key = ""; scope.launch { if (MemHub.check(prefs.value) == MemStatus.Connected) MemSync.kick(ctx) } }
            }
            Text("Works on your tailnet or with an Access Anywhere address. Chats you save go to your own Mem.", style = T.small, color = C.text3)
            if (s.memOn) {
                Rule()
                Column {
                MemSpaceRow(prefs, s, choice)
                MemSyncRows(prefs, s)
                SwitchRow("Show Working Memory in new chats", s.memCard) { on -> prefs.update { it.copy(memCard = on) } }
                MemTools.names.forEach { n ->
                    val lv = if (s.toolOn[n] == false) "off" else s.toolPerm[n] ?: MemTools.defs().first { d -> d.name == n }.defaultPerm
                    Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (n == MemTools.SEARCH) "Search memory" else "Save memory", style = T.body, color = C.text, modifier = Modifier.weight(1f))
                        PermTag(lv) { prefs.update { st -> ToolLevels.set(st, n, ToolLevels.next(lv)) } }
                    }
                }
                }
            }
        }
    }
}

@Composable private fun tone(t: LampTone) = when (t) { LampTone.Green -> C.green; LampTone.Amber -> C.amber; LampTone.Red -> C.accent; LampTone.Grey -> C.text3 }

/** Save as decision: prefilled, editable, and nothing leaves the phone until "Save to Mem". */
@Composable
fun SaveDecisionDialog(s: Settings, text: String, onClose: () -> Unit, onSaved: (id: String) -> Unit, onFailed: (why: String) -> Unit) {
    var title by remember { mutableStateOf(MemParse.decisionTitle(text)) }
    var body by remember { mutableStateOf(text) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = onClose, containerColor = C.surface, title = { Text("Save as decision", style = T.bold, color = C.text) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Stencil("Title"); Field(title, "Title") { title = it }
            Stencil("What was decided"); Field(body, "Decision", singleLine = false, label = "What was decided") { body = it }
            Text("This sends the text to your Mem at the address under Memory.", style = T.small, color = C.text3)
        } },
        confirmButton = { TextAction(if (busy) "Saving" else "Save to Mem") {
            if (busy || body.isBlank()) return@TextAction
            busy = true
            scope.launch {
                runCatching { MemHub.call(s) { it.saveDecision(title.trim().ifBlank { MemParse.decisionTitle(body) }, body.trim()) } }.onSuccess(onSaved).onFailure { onFailed("Not saved. " + ((it as? MemException)?.shown ?: "Mem did not answer.")) }
                onClose()
            }
        } },
        dismissButton = { TextAction("Cancel", C.text2, onClose) })
}

/** The line under the message after a save, with Undo for a while when Mem gave an id back. */
@Composable
fun DecisionReceipt(s: Settings, id: String?, failed: String?, onRetry: () -> Unit, onGone: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var undoable by remember(id) { mutableStateOf(!id.isNullOrEmpty()) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(id) { if (!id.isNullOrEmpty()) { delay(offerMs(ctx)); undoable = false } }
    if (failed != null) Row(verticalAlignment = Alignment.CenterVertically) { Text(failed, Modifier.weight(1f, fill = false), style = T.small, color = C.accentText); TextAction("Retry", onClick = onRetry) }
    else Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Saved to Mem as a decision.", style = T.small, color = C.green)
        if (undoable) TextAction("Undo", C.text2) { scope.launch { runCatching { MemHub.client(s).delete(id!!) }; onGone() } }
    }
}
