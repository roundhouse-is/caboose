package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.caboose.data.Automation
import app.caboose.data.AutomationRun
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
    Stamp.format(Instant.ofEpochMilli(r.at).atZone(zone)) + if (r.status == "fault") " · fault" else " · done"

/** The kept runs of a schedule, newest first. The newest shows more of its text than the rest. */
@Composable
fun RunHistoryList(runs: List<AutomationRun>, onOpenChat: (String) -> Unit) {
    Stencil(if (runs.size > 1) "Last ${runs.size} runs" else "Last run", modifier = Modifier.padding(top = 8.dp))
    if (runs.isEmpty()) Text("Has not run yet.", style = T.small, color = C.text2)
    runs.forEachIndexed { i, r ->
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Lamp(if (r.status == "fault") C.accent else C.green)
                Text(runLine(r), style = T.mono, color = C.text)
            }
            if (r.text.isNotBlank()) { if (i == 0) Markdown(r.text) else Text(r.text, style = T.small, color = C.text2, maxLines = 2, overflow = TextOverflow.Ellipsis) }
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
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextAction("Run now", onClick = onRun); TextAction("Edit", C.text, onEdit)
                if (!Repeat.finished(a.kind, a.onceAt, a.lastRun, System.currentTimeMillis())) TextAction(if (a.enabled) "Pause" else "Resume", C.text, onPause)
                TextAction("Delete", C.accentText, onDelete)
            }
            Rule()
            Stencil("Repeats"); Text(Repeat.label(a.kind) + " at %02d:%02d".format(a.hour, a.minute), style = T.body, color = C.text)
            Stencil(if (next.size > 1) "Next ${next.size} runs" else "Next run", modifier = Modifier.padding(top = 8.dp))
            if (next.isEmpty()) Text(if (a.enabled) "None. That time has passed." else "None while paused.", style = T.small, color = C.text2)
            next.forEach { Text(Stamp.format(it), style = T.mono, color = C.text) }
            Stencil("Prompt", modifier = Modifier.padding(top = 8.dp)); Text(a.prompt, style = T.body, color = C.text)
            RunAccess(a)
            RunHistoryList(runs, onOpenChat)
        }
    }
}
