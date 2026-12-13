package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import app.caboose.data.Prefs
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

/** What the run may use and whether it asks, from the settings as they are now. [names] null: no list was kept for it. */
@Composable
fun RunAccess(names: Set<String>?, choices: List<ToolDef>) {
    val ctx = LocalContext.current
    val s by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val tools = names?.let { n -> choices.filter { it.name in n } }
    val gone = names.orEmpty() - choices.map { it.name }.toSet()
    @Composable fun row(head: String, text: String) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Stencil(head, modifier = Modifier.width(70.dp)); Text(text, style = T.small, color = C.text) }
    row("Does", when { tools == null -> "No tools were chosen for this run."; tools.isEmpty() && gone.isEmpty() -> "Answers from the model, no tools."; else -> (tools.map { ToolNames.plain(it.label) } + gone.map { "${ToolNames.plain(it)} (not available)" }).joinToString(", ") })
    row("Access", RunTools.access(tools, { s.toolPerm[it.name] ?: it.defaultPerm }, s.autoMode))
}

/** The same two lines for a saved run. */
@Composable
fun RunAccess(a: Automation) {
    val ctx = LocalContext.current
    RunAccess(remember(a) { RunTools.get(ctx).of(a.id, a.prompt) }, runToolChoices())
}

/** Adds and removes tools by hand, for a draft that guessed wrong and for a run without a list. */
@Composable
fun RunToolPicker(names: Set<String>?, choices: List<ToolDef>, onChange: (Set<String>) -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextAction(if (open) "Close the tool list" else "Change tools", C.text) { open = !open }
    if (open) choices.forEach { t ->
        val on = t.name in names.orEmpty()
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Switch) { onChange(if (it) names.orEmpty() + t.name else names.orEmpty() - t.name) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) { Text(ToolNames.plain(t.label), style = T.body, color = C.text); Text(t.description.substringBefore(". ").take(120), style = T.small.copy(fontSize = 13.sp), color = C.text3, maxLines = 2) }
            SwitchMark(on)
        }
    }
}
