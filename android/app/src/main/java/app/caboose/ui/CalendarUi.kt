package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.calendar.CalendarAccess
import app.caboose.calendar.CalendarAdd
import app.caboose.calendar.CalendarHub
import app.caboose.calendar.CalendarLabels
import app.caboose.calendar.CalDav
import app.caboose.calendar.CalDavFault
import app.caboose.calendar.CalendarRead
import app.caboose.calendar.PhoneCalendar
import app.caboose.calendar.ProtonLinks
import app.caboose.data.Prefs
import app.caboose.mail.MailHub
import app.caboose.mail.MailName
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
            Text(if (adds) "Allowed, to read, add and change events" else if (ok) "Allowed, to read your events. New ones open in your calendar app" else "Not allowed, so Caboose cannot see your events", style = T.small, color = C.text3)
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

/** Events that were added in the chat, with the way back. [onUndo] is null when there is none. [text]: what was done, then one line for each. */
@Composable
fun EventsChip(text: String, modifier: Modifier = Modifier, extraLabel: String = "", undo: String = "Undo, take them out of the calendar", onExtra: (() -> Unit)? = null, onUndo: (() -> Unit)?) {
    val lines = text.lines(); val bar = C.green
    val some = if (lines.size > 8) 6 else 7
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(topEnd = 14.dp, bottomEnd = 14.dp)).background(C.surface).drawBehind { drawRect(bar, size = Size(4.dp.toPx(), size.height)) }.padding(start = 14.dp, top = 10.dp, end = 8.dp)) {
        Text(lines.first(), style = T.bold, color = C.text)
        lines.drop(1).take(some).forEach { Text(it, style = T.small, color = C.text, modifier = Modifier.padding(top = 4.dp)) }
        if (lines.size - 1 > some) Text("And ${lines.size - 1 - some} more", style = T.small, color = C.text2, modifier = Modifier.padding(top = 4.dp))
        val extra = extraLabel.isNotEmpty() && onExtra != null
        if (onUndo == null && !extra) Spacer(Modifier.height(12.dp)) else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (onUndo != null) TextAction("Undo", C.accentText, undo, onUndo)
            if (extraLabel.isNotEmpty() && onExtra != null) TextAction(extraLabel, C.accentText, extraLabel, onExtra)
        }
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
    val mailAccounts by remember(ctx) { MailHub.accounts(ctx).flow }.collectAsStateWithLifecycle()
    val mailBoxes = remember(mailAccounts) { mailAccounts.map { MailName.Box(it.address, it.auth.who()?.provider ?: "Other") } }
    Section("Calendars", modifier = Modifier.padding(top = 14.dp))
    if (!ok) {
        Text("Android has not allowed Caboose to read the calendar on this phone.", style = T.small, color = C.text2)
        TextAction("Allow") { CalendarAccess.show(ctx) }
    } else {
        val l = list
        if (l != null) {
            if (l.isEmpty() && remotes.isEmpty() && protons.isEmpty()) Text("No calendar to show yet. Add one with a mail account or a Proton link.", style = T.small, color = C.text2)
            l.forEach { c -> SwitchRow(c.name, c.id !in off, CalendarLabels.phone(c, l, mailBoxes)) { on -> onChange(if (on) off - c.id else off + c.id) } }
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
        val line = if (p.link.fault.isNotBlank()) p.link.fault else ProtonLinks.LABEL
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(on, role = Role.Switch) { v ->
                onRemoteChange(if (v) remoteOff - p.key else remoteOff + p.key)
            }.semantics { stateDescription = if (on) "On" else "Off" }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TitleAndDetail(p.link.name, line, Modifier.weight(1f), alert = p.link.fault.isNotBlank())
                SwitchMark(on)
            }
            TextAction("Remove", C.accentText, "Remove ${p.link.name}") { ProtonLinks.of(ctx).remove(p.link.id) }
        }
    }
    var adding by remember { mutableStateOf(false) }
    TextAction("Paste calendar link", C.text) { adding = true }
    if (adding) ProtonLinkSheet(onClose = { adding = false })
}

/** Adds a read-only Proton calendar from a share link. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProtonLinkSheet(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("Proton calendar") }
    var link by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var fault by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Display("Proton calendar", 24)
            Text("Paste the link that Proton Calendar made when you chose Share with anyone. It is read only and kept sealed on this phone.", style = T.small, color = C.text2)
            Field(name, "Calendar name", singleLine = true, label = "Calendar name") { name = it }
            Field(link, "https://calendar.proton.me/...", secret = true, mono = true, label = "Calendar link") { link = it.trim() }
            if (fault.isNotBlank()) Text(fault, style = T.small, color = C.accentText)
            ButtonPair {
                OutlineButton("Cancel") { onClose() }
                PrimaryButton(if (busy) "Checking the link" else "Add calendar", enabled = !busy && link.startsWith("http")) {
                    busy = true; fault = ""
                    scope.launch {
                        try {
                            val ics = withContext(Dispatchers.IO) { CalDav().fetchIcs(link) }
                            if (!ics.contains("BEGIN:VCALENDAR")) throw CalDavFault("That link is not a calendar.")
                            ProtonLinks.of(ctx).add(name, link, System.currentTimeMillis())
                            busy = false; onClose()
                        } catch (e: CalDavFault) {
                            busy = false
                            fault = if (e.refused) "Proton no longer shares this calendar, or the link is not for a calendar." else e.message ?: "That link did not answer."
                        } catch (e: Exception) {
                            busy = false
                            fault = e.message ?: "That link is not a calendar."
                        }
                    }
                }
            }
        }
    }
}
