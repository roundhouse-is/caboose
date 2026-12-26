package app.caboose.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.caboose.agent.Builtins
import app.caboose.agent.Caps
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolNames
import app.caboose.agent.ToolLevels
import app.caboose.data.McpServer
import app.caboose.data.Settings

/** Built-in tools shown on the Tools screen and in its audit pane: everything except `skill` that [caps] offers. */
fun visibleBuiltins(caps: Caps, /** Those of the connected computers. */ computer: List<ToolDef> = emptyList()): List<ToolDef> = Builtins.all.filter { it.name != "skill" && caps.offers(it.name) } + computer

/** True when a tool group page holds calendar reading and should show calendar choices. */
fun showsCalendars(tools: List<ToolDef>): Boolean = tools.any { it.name == app.caboose.calendar.CalendarRead.NAME }

/** Level of a built-in tool: the user's choice, or the tool's own default. */
fun builtinLevel(s: Settings, t: ToolDef) = if (s.toolOn[t.name] == false) "off" else app.caboose.agent.ToolLevels.of(s, t)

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
        ScreenBar("Permissions", calm = true)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (autoMode) Panel(border = C.amber) { Text("Auto mode is on. Everything under Asks first runs without asking.", style = T.small, color = C.text, modifier = Modifier.padding(12.dp)) }
            listOf("auto" to "Acts without asking", "ask" to "Asks first", "off" to "Off").forEach { (lv, title) ->
                val names = audit[lv].orEmpty()
                Section("$title · ${names.size}", modifier = Modifier.padding(top = 10.dp))
                if (names.isEmpty()) Text("None", style = T.small, color = C.text3)
                names.forEach { Text(ToolNames.full(it), style = T.small, color = if (lv == "off") C.text3 else C.text) }
            }
            if (unknown.isNotEmpty()) {
                Section("Not known yet", modifier = Modifier.padding(top = 10.dp))
                Text("${unknown.joinToString()}: the tools show once the service has answered.", style = T.small, color = C.text2)
            }
        }
    }
}

/** What a level means, in the words of the list and the detail page. Null: the tools of a group differ. */
fun levelWord(level: String?) = when (level) { null -> "Some on, some off"; "auto" -> "Acts without asking"; "ask" -> "Asks first"; else -> "Off" }

/** One choice for [count] tools. With null nothing is picked, and each tool keeps what it has until something is. */
@Composable
fun LevelPicker(level: String?, count: Int, onLevel: (String) -> Unit) {
    val them = if (count == 1) "it" else "them"
    Segmented(ToolLevels.levels.map(::levelWord), level?.let(::levelWord).orEmpty()) { w -> onLevel(ToolLevels.levels.first { levelWord(it) == w }) }
    Text(when (level) { null -> "Some are on and some are off. Each one keeps its own setting until you pick one here for all."; "auto" -> "Caboose uses $them without asking."; "ask" -> "Caboose asks in the chat each time."; else -> "Caboose does not use $them." }, style = T.small, color = C.text2)
}

/** What each single tool is set to, behind one line, for those who want them apart. */
@Composable
fun EachTool(state: MutableState<Boolean> = rememberSaveable { mutableStateOf(false) }, content: @Composable ColumnScope.() -> Unit) {
    var open by state
    Box(Modifier.offset(x = (-8).dp)) { TextAction(if (open) "Less" else "More", C.text) { open = !open } }
    if (open) Column(content = content)
}

private val LEVEL_BESIDE = 270.dp

/** A line for one tool or one group: what it is set to, and the way to its page. */
@Composable
fun LevelRow(name: String, level: String?, picked: Boolean = false, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).background(if (picked) C.surface2 else C.bg).focusRing(CardShape).clickable(onClick = onOpen).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // Under the name and aligned right where the row is narrow or text is large.
        BoxWithConstraints(Modifier.weight(1f)) {
            val under = bigText() || maxWidth < LEVEL_BESIDE
            if (under) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(name, style = T.body, color = if (level != "off") C.text else C.text3)
                    Text(levelWord(level), style = T.small, color = C.text2, textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth())
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(name, style = T.body, color = if (level != "off") C.text else C.text3, modifier = Modifier.weight(1f))
                    Text(levelWord(level), style = T.small, color = C.text2, textAlign = TextAlign.End)
                }
            }
        }
        Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp))
    }
    Rule()
}

/** Some built-in tools with one level. [more] is what else can be set for them. */
@Composable
fun GroupPane(name: String, tools: List<ToolDef>, s: Settings, beside: Boolean, each: MutableState<Boolean>, onLevel: (String) -> Unit, onTool: (ToolDef) -> Unit, header: @Composable () -> Unit = {}, more: @Composable () -> Unit = {}, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar(name, fit = true, calm = true, leading = if (beside) null else ({ IconBtn(Ic.Back, "Back", onClick = onBack) })) { if (beside) IconBtn(Ic.Close, "Close $name", onClick = onBack) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            header()
            LevelPicker(ToolLevels.one(tools.map { builtinLevel(s, it) }), tools.size, onLevel)
            Text(tools.joinToString(", ") { ToolNames.plain(it.label) } + ".", style = T.small, color = C.text2)
            more()
            EachTool(each) { tools.forEach { t -> LevelRow(ToolNames.plain(t.label), builtinLevel(s, t)) { onTool(t) } } }
        }
    }
}

/** One built-in tool: what it may do, and its level. Beside the list when there is room, else a page of its own. */
@Composable
fun BuiltinPane(t: ToolDef, level: String, beside: Boolean, onLevel: (String) -> Unit, onBack: () -> Unit) {
    val name = ToolNames.plain(t.label)
    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar(name, calm = true, leading = if (beside) null else ({ IconBtn(Ic.Back, "Back", onClick = onBack) })) { if (beside) IconBtn(Ic.Close, "Close $name", onClick = onBack) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LevelPicker(level, 1, onLevel)
            Text(when (t.risk) { "read" -> "It only reads."; "local" -> "It saves to this phone."; "phone" -> "It opens something on this phone."; else -> "It talks to another service." }, style = T.small, color = C.text2)
            Section("What the model is told about it", modifier = Modifier.padding(top = 14.dp))
            Text(t.label, style = T.mono, color = C.text3)
            Text(t.description, style = T.small, color = C.text2)
        }
    }
}
