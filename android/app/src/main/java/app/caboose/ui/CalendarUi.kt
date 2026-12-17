package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import app.caboose.calendar.DayPicks
import kotlinx.coroutines.launch
import java.time.ZoneId
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.caboose.calendar.CalendarAccess
import app.caboose.calendar.CalendarAdd
import app.caboose.calendar.CalendarHub
import app.caboose.calendar.CalendarRead
import app.caboose.calendar.PhoneCalendar
import app.caboose.calendar.ProtonLinks
import app.caboose.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Whether Caboose may read the calendar, or with [write] add to it, looked up again each time the screen comes back. */
@Composable
private fun calendarAllowed(write: Boolean = false): Boolean {
    val ctx = LocalContext.current
    var ok by remember { mutableStateOf(CalendarAccess.has(ctx, write)) }
    LifecycleResumeEffect(Unit) { ok = CalendarAccess.has(ctx, write); onPauseOrDispose { } }
    return ok
}

/** The row under Android access. */
@Composable
fun CalendarAccessRow() {
    val ctx = LocalContext.current
    val ok = calendarAllowed(); val adds = calendarAllowed(write = true)
    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Lamp(if (ok) C.green else C.text3, 10.dp)
        Column(Modifier.weight(1f)) {
            Text("Calendar", style = T.bold, color = C.text)
            Text(if (adds) "Allowed, to read your events and add new ones" else if (ok) "Allowed, to read your events. New ones open in your calendar app" else "Not allowed, so Caboose cannot see your events", style = T.small, color = C.text3)
        }
        if (!ok) TextAction("Allow") { CalendarAccess.show(ctx) } else if (!adds) TextAction("Allow adding") { CalendarAccess.show(ctx, write = true) }
    }
}

/** The events on the card that asks, see [CalendarAdd.card]: a title, then its lines. With [picks], an event in doubt shows its days to pick from. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EventLines(shown: String, picks: DayPicks? = null) {
    val state = picks?.state?.collectAsState()?.value
    val scope = rememberCoroutineScope()
    val now = remember { System.currentTimeMillis() }; val here = remember { ZoneId.systemDefault() }
    (state?.summary ?: shown).split("\n\n").forEachIndexed { i, part ->
    val lines = part.lines().filter { it.isNotBlank() }
    if (lines.isEmpty()) return@forEachIndexed
    // What comes before the first event is the question, which stands over this, and a word about all of them.
    if (i == 0) { lines.drop(1).forEach { Text(it, style = T.small, color = C.text, modifier = Modifier.padding(top = 4.dp)) }; return@forEachIndexed }
    Column(Modifier.fillMaxWidth().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Rule(); Spacer(Modifier.height(6.dp))
        Text(lines[0], style = T.bold, color = C.text)
        lines.drop(1).forEach { l -> Text(l, style = T.small, color = if (l.startsWith(CalendarAdd.CHECK) || l.startsWith(CalendarAdd.SAME)) C.amberText else C.text) }
        val days = picks?.choices?.getOrNull(i - 1).orEmpty()
        if (days.isNotEmpty()) FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            days.forEach { d ->
                val on = state?.picks?.get(i - 1) == d
                Chip(DayPicks.name(d, now, here), on, Modifier.semantics { contentDescription = DayPicks.spoken(d) }) { scope.launch { picks?.pick(i - 1, d) } }
            }
        }
    }
    }
    if (state != null && state.open > 0) Text(DayPicks.asks(state.open), style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text, modifier = Modifier.padding(top = 10.dp))
}

/** Events that were added in the chat, with the way back. [text]: what was done, then one line for each. */
@Composable
fun EventsChip(text: String, modifier: Modifier = Modifier, onUndo: () -> Unit) {
    val lines = text.lines(); val bar = C.green
    val some = if (lines.size > 8) 6 else 7
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(topEnd = 14.dp, bottomEnd = 14.dp)).background(C.surface).drawBehind { drawRect(bar, size = Size(4.dp.toPx(), size.height)) }.padding(start = 14.dp, top = 10.dp, end = 8.dp)) {
        Text(lines.first(), style = T.bold, color = C.text)
        lines.drop(1).take(some).forEach { Text(it, style = T.small, color = C.text, modifier = Modifier.padding(top = 4.dp)) }
        if (lines.size - 1 > some) Text("And ${lines.size - 1 - some} more", style = T.small, color = C.text2, modifier = Modifier.padding(top = 4.dp))
        TextAction("Undo", C.accentText, "Undo, take them out of the calendar", onUndo)
    }
}

/** Which calendars are read. [off] holds the phone ids that are not, [remoteOff] the keys of account and Proton calendars. */
@Composable
fun CalendarChoices(off: Set<Long>, onChange: (Set<Long>) -> Unit, remoteOff: Set<String> = emptySet(), onRemoteChange: (Set<String>) -> Unit = {}) {
    val ctx = LocalContext.current
    val ok = calendarAllowed()
    var list by remember { mutableStateOf<List<PhoneCalendar>?>(null) }
    LaunchedEffect(ok) { list = if (ok) withContext(Dispatchers.IO) { runCatching { CalendarRead.calendars(ctx) }.getOrDefault(emptyList()) } else null }
    val remotes = CalendarHub.all(ctx)
    val protons = CalendarHub.allProton(ctx)
    Section("Calendars", modifier = Modifier.padding(top = 14.dp))
    if (!ok) {
        Text("Android has not allowed Caboose to read the calendar on this phone.", style = T.small, color = C.text2)
        TextAction("Allow") { CalendarAccess.show(ctx) }
    } else {
        val l = list
        if (l != null) {
            if (l.isEmpty() && remotes.isEmpty() && protons.isEmpty()) Text("No calendar to show yet. Add one with a mail account or a Proton link.", style = T.small, color = C.text2)
            l.forEach { c -> SwitchRow(c.name, c.id !in off, c.account.takeIf { it != c.name }.orEmpty()) { on -> onChange(if (on) off - c.id else off + c.id) } }
            if (l.isNotEmpty()) Text("A calendar that is hidden in your calendar app is not read and not listed.", style = T.small, color = C.text2)
        }
    }
    remotes.forEach { r ->
        val on = r.key !in remoteOff
        SwitchRow(r.calendar.name, on, (r.accountLabel.takeIf { it.isNotBlank() } ?: "Mail account") + if (r.calendar.writable) "" else ", read only") { v ->
            onRemoteChange(if (v) remoteOff - r.key else remoteOff + r.key)
        }
    }
    protons.forEach { p ->
        val on = p.key !in remoteOff
        SwitchRow(p.link.name, on, if (p.link.fault.isNotBlank()) p.link.fault else "Read only, by its link") { v ->
            onRemoteChange(if (v) remoteOff - p.key else remoteOff + p.key)
        }
    }
}

/** The Proton calendars in the Connections list, each read only by its sealed link. */
@Composable
fun ProtonLinkRows(showAdd: Boolean = false, onAdd: () -> Unit = {}) {
    val ctx = LocalContext.current
    val links = CalendarHub.allProton(ctx)
    links.forEach { p ->
        val line = if (p.link.fault.isNotBlank()) p.link.fault else "Read only, by its link"
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lamp(if (p.link.fault.isNotBlank()) C.accent else C.green, 10.dp)
            Column(Modifier.weight(1f)) {
                Text(p.link.name, style = T.bold, color = C.text)
                Text(line, style = T.small, color = if (p.link.fault.isNotBlank()) C.accentText else C.text2)
            }
            TextAction("Remove", C.accentText) { ProtonLinks.of(ctx).remove(p.link.id) }
        }
        Rule()
    }
}
