package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.caboose.remind.PlainReminder
import app.caboose.remind.Reminders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The plain reminders in the Timetable. One that came and has no answer yet stands first, with the buttons of its notice. */
@Composable
fun ReminderList(all: List<PlainReminder>, anyReminders: Boolean = all.isNotEmpty(), onDelete: (PlainReminder) -> Unit) {
    if (all.isEmpty() && !anyReminders) return
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var shows by remember { mutableStateOf(Reminders.canShow(ctx)) }
    LifecycleResumeEffect(Unit) { shows = Reminders.canShow(ctx); onPauseOrDispose { } }
    if (all.isEmpty() && shows) return
    // The row itself names no payee, because it is in a backup.
    val named by produceState(emptyMap<Long, String>(), all) { value = withContext(Dispatchers.IO) { app.caboose.bills.BillTold.words(ctx, all.map { it.id }.toSet(), java.time.LocalDate.now()) } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (all.isNotEmpty()) {
        Section("Reminders")
        Panel {
            all.forEachIndexed { i, r ->
                if (i > 0) Rule()
                val due = r.shownAt > 0; val words = named[r.id] ?: r.text
                Column(Modifier.fillMaxWidth().padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(words, style = T.bold, color = C.text)
                            Text((if (due) "Due since " else "") + Reminders.time(r.at), style = T.small, color = if (due) C.amberText else C.text2)
                        }
                        if (!due) IconBtn(Ic.Trash, "Delete the reminder $words", C.text2) { onDelete(r) }
                    }
                    if (due) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextAction("Later", C.text, "Later, in an hour, $words") { scope.launch { Reminders.later(ctx, r.id) } }
                        TextAction("Done", C.accentText, "Done, $words") { scope.launch { Reminders.finish(ctx, r.id) } }
                    }
                }
            }
        }
        }
        if (!shows) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
            Lamp(C.amber)
            Text("Notices are off. Reminders only show here.", style = T.small, color = C.text2)
        }
    }
}
