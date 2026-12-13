package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.caboose.calendar.CalendarAccess
import app.caboose.calendar.CalendarRead
import app.caboose.calendar.PhoneCalendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Whether Caboose may read the calendar, looked up again each time the screen comes back. */
@Composable
private fun calendarAllowed(): Boolean {
    val ctx = LocalContext.current
    var ok by remember { mutableStateOf(CalendarAccess.has(ctx)) }
    LifecycleResumeEffect(Unit) { ok = CalendarAccess.has(ctx); onPauseOrDispose { } }
    return ok
}

/** The row under Android access. */
@Composable
fun CalendarAccessRow() {
    val ctx = LocalContext.current
    val ok = calendarAllowed()
    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Lamp(if (ok) C.green else C.text3, 10.dp)
        Column(Modifier.weight(1f)) {
            Text("Calendar", style = T.bold, color = C.text)
            Text(if (ok) "Allowed, to read your events" else "Not allowed, so Caboose cannot see your events", style = T.small, color = C.text3)
        }
        if (!ok) TextAction("Allow") { CalendarAccess.show(ctx) }
    }
}

/** Which calendars are read. [off] holds the ids of those that are not. */
@Composable
fun CalendarChoices(off: Set<Long>, onChange: (Set<Long>) -> Unit) {
    val ctx = LocalContext.current
    val ok = calendarAllowed()
    var list by remember { mutableStateOf<List<PhoneCalendar>?>(null) }
    LaunchedEffect(ok) { list = if (ok) withContext(Dispatchers.IO) { runCatching { CalendarRead.calendars(ctx) }.getOrDefault(emptyList()) } else null }
    Stencil("Calendars", modifier = Modifier.padding(top = 14.dp))
    if (!ok) {
        Text("Android has not allowed Caboose to read the calendar.", style = T.small, color = C.text2)
        TextAction("Allow") { CalendarAccess.show(ctx) }
        return
    }
    val l = list ?: return
    if (l.isEmpty()) Text("No account on this phone has a calendar to show.", style = T.small, color = C.text2)
    l.forEach { c -> SwitchRow(c.name, c.id !in off, c.account.takeIf { it != c.name }.orEmpty()) { on -> onChange(if (on) off - c.id else off + c.id) } }
    if (l.isNotEmpty()) Text("A calendar that is hidden in your calendar app is not read and not listed.", style = T.small, color = C.text2)
}
