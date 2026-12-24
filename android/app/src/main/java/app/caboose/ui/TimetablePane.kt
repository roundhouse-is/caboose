package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.caboose.calendar.CalendarText
import app.caboose.data.Automation
import app.caboose.data.AutomationRun
import app.caboose.data.needsYou
import app.caboose.surfaces.Plan
import app.caboose.surfaces.Repeat
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The next [n] times a run fires, oldest first. Empty for a paused run or a one-off that has passed. */
fun nextRuns(a: Automation, now: ZonedDateTime, n: Int = 5): List<ZonedDateTime> =
    generateSequence(Plan.nextRun(a.kind, a.hour, a.minute, a.onceAt, a.enabled, now)) { Plan.nextRun(a.kind, a.hour, a.minute, a.onceAt, a.enabled, it) }.take(n).toList()

private val Stamp = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.ENGLISH)

/** The line above a run's text: when it ran and how it ended. */
fun runLine(r: AutomationRun, zone: ZoneId = ZoneId.systemDefault()): String =
    Stamp.format(Instant.ofEpochMilli(r.at).atZone(zone)) + if (r.status == "fault") " · failed" else if (r.needsYou) " · needs you" else " · done"

/** The kept runs of a schedule, newest first. The newest shows more of its text than the rest. */
@Composable
fun RunHistoryList(runs: List<AutomationRun>, onOpenChat: (String) -> Unit) {
    Section(if (runs.size > 1) "Last ${runs.size} runs" else "Last run", modifier = Modifier.padding(top = 8.dp))
    if (runs.isEmpty()) Text("Has not run yet.", style = T.small, color = C.text2, modifier = Modifier.padding(top = 4.dp))
    runs.forEachIndexed { i, r ->
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Lamp(if (r.status == "fault") C.accent else if (r.needsYou) C.amber else C.green)
                Text(runLine(r), style = T.mono, color = C.text)
            }
            val text = remember(r.text) { CalendarText.shown(r.text) }
            if (text.isNotBlank()) { if (i == 0) Markdown(text) else Text(text, style = T.small, color = C.text2, maxLines = upTo(2), overflow = TextOverflow.Ellipsis) }
            r.conversationId?.let { id -> TextAction("Open chat", C.text2) { onOpenChat(id) } }
        }
    }
}

/** The picked run beside the board: what the dialog shows on a phone, plus the next five times. */
@Composable
fun RunPane(a: Automation, runs: List<AutomationRun>, onOpenChat: (String) -> Unit, onRun: () -> Unit, onEdit: () -> Unit, onPause: () -> Unit, onDelete: () -> Unit) {
    val now = ZonedDateTime.now()
    val next = nextRuns(a, now)
    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar(a.name)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RunActions(a, onRun = onRun, onEdit = onEdit, onPause = onPause, onDelete = onDelete)
            Rule()
            RunFacts(a, next.map { Stamp.format(it) }, runs, onOpenChat)
        }
    }
}
