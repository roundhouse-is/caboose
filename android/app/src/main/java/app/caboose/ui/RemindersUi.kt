package app.caboose.ui

import android.content.Intent
import android.provider.Settings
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
import kotlinx.coroutines.launch

/** The plain reminders in the Timetable. One that came and has no answer yet stands first, with the buttons of its notice. */
@Composable
fun ReminderList(all: List<PlainReminder>, anyReminders: Boolean = all.isNotEmpty()) {
    if (all.isEmpty() && !anyReminders) return
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var shows by remember { mutableStateOf(Reminders.canShow(ctx)) }
    LifecycleResumeEffect(Unit) { shows = Reminders.canShow(ctx); onPauseOrDispose { } }
    if (all.isEmpty() && shows) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (all.isNotEmpty()) {
        Section("Reminders")
        Panel {
            all.forEachIndexed { i, r ->
                if (i > 0) Rule()
                val due = r.shownAt > 0
                Column(Modifier.fillMaxWidth().padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.text, style = T.bold, color = C.text)
                            Text((if (due) "Due since " else "") + Reminders.time(r.at), style = T.small, color = if (due) C.amberText else C.text2)
                        }
                        if (!due) IconBtn(Ic.Trash, "Delete the reminder ${r.text}", C.text2) { scope.launch { Reminders.done(ctx, r.id) } }
                    }
                    if (due) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextAction("Done", C.accentText, "Done, ${r.text}") { scope.launch { Reminders.finish(ctx, r.id) } }
                        TextAction("Later", C.text, "Later, in an hour, ${r.text}") { scope.launch { Reminders.later(ctx, r.id) } }
                    }
                }
            }
        }
        }
        if (!shows) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
            Lamp(C.amber)
            Column {
                Text("Android hides the notices of Caboose, so a reminder only shows here.", style = T.small, color = C.text2)
                TextAction("Allow notices", C.amberText) { runCatching { ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)) } }
            }
        }
    }
}
