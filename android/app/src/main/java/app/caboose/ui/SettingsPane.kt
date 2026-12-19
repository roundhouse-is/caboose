package app.caboose.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** What the list says about a section: its state in a word or two, whether that needs attention, and where it leads when it has a screen of its own. */
data class SectionInfo(val state: String = "", val alert: Boolean = false, val amber: Boolean = false, val green: Boolean = false, val open: (() -> Unit)? = null)

/**
 * The list of Settings sections: the first page on a phone, beside the section when there is room. Each section reports its
 * own title and state here and draws itself only when picked, so a new section turns up in the list by itself.
 */
class SettingsIndex(selected: String) {
    internal val found = mutableStateListOf<String>()
    internal val info = mutableStateMapOf<String, SectionInfo>()
    var selected by mutableStateOf(selected)
    /** Beside the list one section is always open. On a phone none is until the user picks it. */
    var beside by mutableStateOf(true)
    val titles: List<String> get() = order(found)
    /** The picked section, or the first non-pointer one when the picked one is not offered by this server. Blank while a phone shows the list. */
    val shown: String get() = titles.let { l ->
        val first = l.firstOrNull { info[it]?.open == null }
        if (selected in l && (!beside || info[selected]?.open == null)) selected else if (!beside) "" else first ?: selected
    }

    companion object {
        private val groups = listOf(
            "" to listOf("Tools", "Models", "Voice", "Your instructions", "Skills"),
            "On this phone" to listOf("Bank app", "Lock", "Reply help", "Calls", "Browser", "Screen control", "Python"),
            "App" to listOf("Suggestions", "Look", "Backup", "About"),
        )
        private val known = groups.flatMap { it.second }
        /** Screen order. A title this list does not know goes before the closing section. */
        fun order(titles: List<String>): List<String> = titles.distinct().sortedBy { t -> known.indexOf(t).takeIf { it >= 0 } ?: (known.lastIndex - 1) }
        fun group(title: String): String = groups.firstOrNull { title in it.second }?.first ?: groups.last().first
    }
}

val LocalSettingsIndex = staticCompositionLocalOf<SettingsIndex?> { null }

/** Puts [title] in the list with its state, and says whether the section draws itself now. */
@Composable
fun sectionShown(title: String, info: SectionInfo = SectionInfo()): Boolean {
    val ix = LocalSettingsIndex.current ?: return true
    DisposableEffect(ix, title) { ix.found += title; onDispose { ix.found -= title; ix.info -= title } }
    SideEffect {
        if (ix.info[title]?.let { it.state == info.state && it.alert == info.alert && it.amber == info.amber && it.green == info.green && (it.open != null) == (info.open != null) } != true) {
            ix.info[title] = info
        }
    }
    return ix.shown == title
}

/** A Settings row title and its state: side by side when both fit, otherwise the state stands below as one unit. No word is broken. */
@Composable
private fun SettingsRowMain(title: String, info: SectionInfo, modifier: Modifier = Modifier) =
    androidx.compose.ui.layout.Layout(content = {
        Text(title, style = T.body, color = C.text)
        if (info.state.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (info.alert) Lamp(C.accent) else if (info.amber) Lamp(C.amber) else if (info.green) Lamp(C.green)
            Text(info.state, style = T.small, color = if (info.alert) C.accentText else if (info.amber) C.amberText else C.text2)
        }
    }, modifier = modifier) { measurables, constraints ->
        val gap = 10.dp.roundToPx()
        val children = measurables.map { it.measure(androidx.compose.ui.unit.Constraints(maxWidth = constraints.maxWidth)) }
        if (children.size == 1) {
            layout(constraints.maxWidth, children[0].height) { children[0].placeRelative(0, 0) }
        } else {
            val (head, state) = children
            if (head.width + gap + state.width <= constraints.maxWidth) {
                val h = maxOf(head.height, state.height)
                layout(constraints.maxWidth, h) {
                    head.placeRelative(0, (h - head.height) / 2)
                    state.placeRelative(constraints.maxWidth - state.width, (h - state.height) / 2)
                }
            } else {
                val space = 4.dp.roundToPx()
                layout(constraints.maxWidth, head.height + space + state.height) {
                    head.placeRelative(0, 0)
                    state.placeRelative(0, head.height + space)
                }
            }
        }
    }

/** The first page on a phone: every section on one line with its state. */
@Composable
fun SettingsList(ix: SettingsIndex, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        ix.titles.forEachIndexed { i, t ->
            val group = SettingsIndex.group(t)
            if (group.isNotEmpty() && (i == 0 || SettingsIndex.group(ix.titles[i - 1]) != group)) Section(group, Modifier.padding(top = 20.dp, bottom = 4.dp))
            val info = ix.info[t] ?: SectionInfo()
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).focusRing(CardShape).clickable(role = Role.Button) { info.open?.invoke() ?: onPick(t) }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SettingsRowMain(t, info, Modifier.weight(1f))
                Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp))
            }
        }
    }
}

private const val LIST_DP = 240

/** [start] names the section another screen asked for. Back from it leaves Settings, because that is where the user came from. */
@Composable
fun SettingsPanes(win: Win, app: AppVm, start: String = "", onBack: () -> Unit, onServer: (String) -> Unit, onConnections: () -> Unit = {}) {
    val from = rememberSaveable { start }
    var picked by rememberSaveable { mutableStateOf(from) }
    val ix = remember { SettingsIndex(picked) }
    ix.beside = win.split
    fun pick(t: String) { ix.selected = t; picked = t }
    val inSection = !win.split && ix.shown.isNotEmpty()
    val up = { if (inSection && ix.shown != from) pick("") else onBack() }
    BackHandler(inSection && ix.shown != from) { pick("") }
    Row(Modifier.fillMaxSize()) {
        if (win.split) {
            Column(Modifier.width(LIST_DP.dp).fillMaxHeight().background(C.bg).pane("Settings")) {
                ScreenBar("Settings", leading = { IconBtn(Ic.Back, "Back", onClick = onBack) })
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                    ix.titles.forEach { t ->
                        val on = t == ix.shown
                        val open = ix.info[t]?.open
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { selected = on }.focusRing().clickable(role = Role.Tab) { if (open != null) open() else pick(t) }.padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.width(4.dp).height(24.dp).background(if (on) C.accent else C.bg))
                            Text(t, style = if (on) T.bold else T.body, color = if (on) C.text else C.text2)
                        }
                    }
                }
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(C.line))
        }
        Box(Modifier.weight(1f).fillMaxHeight().semantics { isTraversalGroup = true }) {
            CompositionLocalProvider(LocalSettingsIndex provides ix) { Constrained(win) { SettingsScreen(app, up, onServer, onPick = ::pick, onConnections = onConnections) } }
        }
    }
}
