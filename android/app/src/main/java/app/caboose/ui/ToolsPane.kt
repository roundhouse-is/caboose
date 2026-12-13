package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolNames
import app.caboose.agent.ToolLevels
import app.caboose.data.McpServer
import app.caboose.data.Settings

/** Level of a built-in tool: the user's choice, or the tool's own default. */
fun builtinLevel(s: Settings, t: ToolDef) = if (s.toolOn[t.name] == false) "off" else s.toolPerm[t.name] ?: t.defaultPerm

/** Every tool by what it may do: label lists for auto, ask and off, in that order. Tools of a server are known only once it has answered. */
fun permissionAudit(s: Settings, builtins: List<ToolDef>, servers: List<Pair<McpServer, List<String>>>): Map<String, List<String>> {
    val all = builtins.map { it.label to builtinLevel(s, it) } + servers.flatMap { (sv, tools) ->
        tools.map { "${sv.name}/$it" to (if (!sv.enabled || sv.permission == "off") "off" else ToolLevels.level(s, ToolLevels.toolName(sv.name, it), sv.permission)) }
    }
    return ToolLevels.levels.associateWith { lv -> all.filter { it.second == lv }.map { it.first } }
}

/** Beside the tool list when nothing is picked: what may run alone, what asks, and what is off. */
@Composable
fun AuditPane(audit: Map<String, List<String>>, unknown: List<String>, autoMode: Boolean) {
    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar("Permissions")
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (autoMode) Panel(border = C.amber) { Text("Auto mode is on. Everything under Asks first runs without asking.", style = T.small, color = C.text, modifier = Modifier.padding(12.dp)) }
            listOf("auto" to "Runs by itself", "ask" to "Asks first", "off" to "Off").forEach { (lv, title) ->
                val names = audit[lv].orEmpty()
                Stencil("$title · ${names.size}", modifier = Modifier.padding(top = 10.dp))
                if (names.isEmpty()) Text("None", style = T.small, color = C.text3)
                names.forEach { Text(ToolNames.full(it), style = T.small, color = if (lv == "off") C.text3 else C.text) }
            }
            if (unknown.isNotEmpty()) {
                Stencil("Not known yet", modifier = Modifier.padding(top = 10.dp))
                Text("${unknown.joinToString()}: the tools show once the server has answered.", style = T.small, color = C.text2)
            }
        }
    }
}

/** What a level means, in the words of the list and the detail page. */
fun levelWord(level: String) = when (level) { "auto" -> "Runs by itself"; "ask" -> "Asks first"; else -> "Off" }

/** One built-in tool: what it may do, and its level. Beside the list when there is room, else a page of its own. */
@Composable
fun BuiltinPane(t: ToolDef, level: String, beside: Boolean, onLevel: (String) -> Unit, more: @Composable () -> Unit = {}, onBack: () -> Unit) {
    val name = ToolNames.plain(t.label)
    val levels = listOf("auto", "ask", "off")
    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar(name, leading = if (beside) null else ({ IconBtn(Ic.Back, "Back", onClick = onBack) })) { if (beside) IconBtn(Ic.Close, "Close $name", onClick = onBack) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Segmented(levels.map(::levelWord), levelWord(level)) { w -> onLevel(levels.first { levelWord(it) == w }) }
            Text(when (level) { "auto" -> "The agent uses it without asking."; "ask" -> "The agent asks in the chat each time."; else -> "The agent does not know about it." }, style = T.small, color = C.text2)
            Text(when (t.risk) { "read" -> "It only reads."; "local" -> "It saves to this phone."; "phone" -> "It opens something on this phone."; else -> "It talks to another service." }, style = T.small, color = C.text2)
            more()
            Stencil("What the agent is told", modifier = Modifier.padding(top = 14.dp))
            Text(t.label, style = T.mono, color = C.text3)
            Text(t.description, style = T.small, color = C.text2)
        }
    }
}
