package app.caboose.ui

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.Builtins
import app.caboose.agent.Caps
import app.caboose.agent.Catalog
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolNames
import app.caboose.agent.ToolRegistry
import app.caboose.data.Automation
import app.caboose.data.AutomationRun
import app.caboose.data.Prefs
import app.caboose.surfaces.Repeat
import app.caboose.surfaces.RunTools

/** The tools a scheduled run can be given now. The built-in ones are there at once; a connected server's follow when it answers. */
@Composable
fun runToolChoices(): List<ToolDef> {
    val ctx = LocalContext.current
    val reg = remember { ToolRegistry(ctx) }
    val s by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    var all by remember { mutableStateOf(Builtins.all) }
    LaunchedEffect(reg) { runCatching { reg.all() }.onSuccess { all = it } }
    return remember(all, s) { RunTools.available(all, Caps.of(Catalog.models, s)) { if (reg.enabled(it)) reg.perm(it) else "off" } }
}

/** What the run may use and whether it asks, from the settings as they are now. [names] null: no list was kept for it. [stacked]: see [RunFact]. */
@Composable
fun RunAccess(names: Set<String>?, choices: List<ToolDef>, stacked: Boolean = false) {
    val ctx = LocalContext.current
    val s by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val tools = names?.let { n -> choices.filter { it.name in n } }
    val gone = names.orEmpty() - choices.map { it.name }.toSet()
    @Composable fun row(head: String, text: String) = if (stacked) RunFact(head, text) else HeadedRow(head, text)
    row("Does", when { tools == null -> "No tools were chosen for this run."; tools.isEmpty() && gone.isEmpty() -> "It answers from what the model knows, without tools."; else -> (tools.map { ToolNames.full(it.label) } + gone.map { "${ToolNames.plain(it)} (not available)" }).joinToString(", ") })
    row("Access", RunTools.access(tools, { app.caboose.agent.ToolLevels.of(s, it) }, s.autoMode))
}

/** One fact of a saved run: its heading, and the words under it. */
/** A head and what it says side by side, or one above the other when the head would break in its column. */
@Composable
fun HeadedRow(head: String, text: String, color: Color = C.text) = if (bigText()) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { Stencil(head); Text(text, style = T.small, color = color) } else
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Stencil(head, modifier = Modifier.width(70.dp)); Text(text, style = T.small, color = color) }

@Composable
fun RunFact(head: String, vararg lines: String) = Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Stencil(head); lines.forEach { Text(it, style = T.small, color = C.text) }
}

/** All that is known of a saved run, the same on a phone and beside the board. */
@Composable
fun RunFacts(a: Automation, next: List<String>, runs: List<AutomationRun>, onOpenChat: (String) -> Unit) {
    val ctx = LocalContext.current
    RunFact("Repeats", Repeat.label(a.kind) + " at %02d:%02d".format(a.hour, a.minute))
    RunFact(if (next.size > 1) "Next ${next.size} runs" else "Next run", *next.ifEmpty { listOf(if (a.enabled) "None. That time has passed." else "None while paused.") }.toTypedArray())
    RunFact("What to do", a.prompt)
    RunAccess(remember(a) { RunTools.get(ctx).of(a.id, a.prompt) }, runToolChoices(), stacked = true)
    RunHistoryList(runs, onOpenChat)
}

/** What can be done with a saved run, in one row that wraps when the text is large. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RunActions(a: Automation, modifier: Modifier = Modifier, onRun: () -> Unit, onEdit: () -> Unit, onPause: () -> Unit, onDelete: () -> Unit) = FlowRow(modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    TextAction("Run now", onClick = onRun); TextAction("Edit", C.text, onEdit)
    if (!Repeat.finished(a.kind, a.onceAt, a.lastRun, System.currentTimeMillis())) TextAction(if (a.enabled) "Pause" else "Resume", C.text, onPause)
    TextAction("Delete", C.accentText, onDelete)
}

/** Adds and removes tools by hand, for a draft that guessed wrong and for a run without a list. */
@Composable
fun RunToolPicker(names: Set<String>?, choices: List<ToolDef>, onChange: (Set<String>) -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextAction(if (open) "Close the tool list" else "Change tools", C.text) { open = !open }
    if (open) choices.forEach { t ->
        val on = t.name in names.orEmpty()
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Switch) { onChange(if (it) names.orEmpty() + t.name else names.orEmpty() - t.name) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) { Text(ToolNames.full(t.label), style = T.body, color = C.text); Text(app.caboose.agent.shorten(t.description.substringBefore(". "), 120), style = T.small.copy(fontSize = 13.sp), color = C.text3, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            SwitchMark(on)
        }
    }
}
