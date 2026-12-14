package app.caboose.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import app.caboose.agent.Part
import app.caboose.agent.PartWords
import app.caboose.agent.Parts
import app.caboose.agent.ToolStep
import app.caboose.ui.C
import app.caboose.ui.Display
import app.caboose.ui.Heard
import app.caboose.ui.Mark
import app.caboose.ui.Panel
import app.caboose.ui.Rule
import app.caboose.ui.StopPart
import app.caboose.ui.T
import app.caboose.ui.TextAction
import app.caboose.ui.focusRing
import app.caboose.ui.rememberWin
import app.caboose.ui.wholeSheet

/** Which part has its question on the card: the one that has it already, so that none changes under a finger, else the first that needs the person. */
internal fun asksFirst(parts: List<Part>, modes: Map<String, Mode>, now: String?): String? =
    now?.takeIf { modes[it]?.needsYou == true } ?: parts.firstOrNull { modes[it.key]?.needsYou == true }?.key

/** What the row of a part says. [ui] is its browser, when it uses it now. */
internal fun rowLine(p: Part, ui: BrowserUi?): String = when {
    ui == null || p.ended || (ui.mode == Mode.Running && p.line == PartWords.TURN) -> PartWords.line(p, true)
    ui.mode == Mode.Waiting -> "Needs your OK too"
    ui.mode == Mode.Yours -> "Needs you too"
    // The site stands above it already.
    else -> ui.doing().replace("Open: ${ui.site}", "Open page").replace(": ${ui.site}", "")
}

/** The parts of a job that uses the browser, see docs/design/browser-and-automation.md. One question is shown at a time, above the rows. */
@Composable
internal fun PartsCard(s: ToolStep) {
    val win = rememberWin(); val big = win.bigFont
    val screen = LocalConfiguration.current.screenHeightDp.dp
    val all by remember { Browser.parts }.collectAsState(emptyMap())
    val looks = all.filterValues { it.second.mode.active }
    var held by remember { mutableStateOf<String?>(null) }
    var listed by remember { mutableStateOf(false) }
    val first = asksFirst(s.parts, looks.mapValues { it.value.second.mode }, held)
    SideEffect { held = first }
    val asking = first?.let(looks::get)
    val rest = s.parts.filter { it.key != first }
    Panel(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), border = C.amber) {
        Heard(s)
        // With a question in large letters, or on a low screen, the rows have no room beside it.
        val low = win.short || win.heightDp < 600; val tight = asking != null && (big || low)
        // There only one row would be in view, and nothing would say that more follow.
        val alone = if (asking == null && (win.short || big && win.heightDp < 700)) rest.firstOrNull { it.state == Part.WORKING } else null
        if (!tight && alone == null) FlowRow(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(PartWords.title(s), style = T.bold, color = C.text); Text(PartWords.count(s), style = T.small, color = C.text2)
        }
        if (asking != null) {
            if (!tight) Rule(color = C.line)
            val line: (@Composable () -> Unit)? = if (tight && rest.isNotEmpty()) ({ Rule(color = C.line); More(rest, looks) { listed = true } }) else null
            key(first) { TaskBody(asking.first, asking.second, s.parts.first { it.key == first }.name, line) }
        }
        alone?.let { Column(Modifier.heightIn(max = screen * 0.44f).verticalScroll(rememberScrollState())) { PartLine(it, looks[it.key], big) } }
        val more = if (alone != null) rest - alone else emptyList()
        if (more.isNotEmpty()) { Rule(color = C.line); More(more, looks) { listed = true } }
        if (!tight && alone == null) Column(Modifier.heightIn(max = screen * if (asking != null) 0.25f else if (big) 0.45f else 0.4f).verticalScroll(rememberScrollState())) {
            rest.forEach { p -> key(p.key) { Rule(color = C.line); PartLine(p, looks[p.key], big) } }
        }
    }
    if (listed) Sheet(s.parts, looks, big) { listed = false }
}

/** The other parts in one line. */
@Composable
private fun More(rest: List<Part>, looks: Map<String, Pair<BrowserTask, BrowserUi>>, onShow: () -> Unit) {
    val you = rest.count { looks[it.key]?.second?.mode?.needsYou == true }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing().clickable(onClickLabel = "Show them", role = Role.Button, onClick = onShow).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("${rest.size} more part${if (rest.size == 1) "" else "s"}" + if (you > 0) ", $you need${if (you == 1) "s" else ""} you" else "", style = T.small, color = C.text, modifier = Modifier.weight(1f))
        Text("Show", style = T.bold, color = C.text, modifier = Modifier.clearAndSetSemantics { })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(parts: List<Part>, looks: Map<String, Pair<BrowserTask, BrowserUi>>, big: Boolean, onClose: () -> Unit) =
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) { Display("Parts", 24) }
            parts.forEach { p -> key(p.key) { Rule(color = C.line); PartLine(p, looks[p.key], big, onClose) } }
        }
    }

@Composable
private fun PartLine(p: Part, look: Pair<BrowserTask, BrowserUi>?, big: Boolean, onOpen: () -> Unit = {}) {
    val ui = look?.second; val line = rowLine(p, ui); val site = ui?.site?.ifBlank { null } ?: p.site
    val open = { onOpen(); look?.first?.let(Browser::show); Unit }
    val state = when { ui?.mode == Mode.Queued -> "waiting, "; ui?.mode?.needsYou == true || p.state != Part.WORKING -> ""; else -> "working, " }
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = if (big) Alignment.Top else Alignment.CenterVertically) {
        Mark(if (ui?.mode == Mode.Queued) p.copy(state = Part.WAITING) else p, true)
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 4.dp)) {
            Column(Modifier.clearAndSetSemantics { contentDescription = "${p.name}, ${if (site.isEmpty()) "" else "$site, "}$state$line" }) {
                Text(p.name, style = T.bold, color = C.text)
                if (site.isNotEmpty()) Text(site, style = T.mono, color = C.text2)
                Text(line, style = T.small, color = if (p.state == Part.FAILED || ui?.mode?.needsYou == true) C.text else C.text2)
            }
            if (big && !p.ended) FlowRow(Modifier.offset(x = (-8).dp)) {
                if (ui?.drawn == true) TextAction("Open", C.text, "Open ${p.name}", open)
                TextAction("Stop this part", C.accentText, "Stop ${p.name}") { Parts.stop(p.key) }
            }
        }
        if (!big && !p.ended) {
            if (ui?.drawn == true) TextAction("Open", C.text, "Open ${p.name}", open)
            StopPart(p.name) { Parts.stop(p.key) }
        }
    }
}
