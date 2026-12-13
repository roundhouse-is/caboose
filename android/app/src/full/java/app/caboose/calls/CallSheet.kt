package app.caboose.calls

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.Prefs
import app.caboose.messages.Limits
import app.caboose.ui.*
import app.caboose.work.Scheduler
import kotlinx.coroutines.launch
import java.time.ZonedDateTime

/** The follow-up for one missed call: a draft, a reminder, and buttons that open the user's own apps. */
class CallSheetActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val id = intent.data?.schemeSpecificPart.orEmpty()
        val p = CallStore.get(this).person(id)
        CallCards.endMissed(this, id)
        if (p == null) { CallActions.toast(this, "This person is no longer picked."); finish(); return }
        setContent {
            val s by Prefs.get(this).flow.collectAsStateWithLifecycle()
            CabooseTheme(s.theme) { CallSheet(p, intent) { finish() } }
        }
    }
}

@Composable
internal fun CallGroup(title: String, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { Stencil(title); content() }

@Composable
private fun CallSheet(p: CallPerson, i: Intent, close: () -> Unit) {
    val ctx = LocalContext.current
    val app = CallActions.appOf(i)
    val count = i.getIntExtra(CallActions.X_COUNT, 1)
    val at = clock(i.getLongExtra(CallActions.X_AT, 0))
    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar(p.name, leading = { IconBtn(Ic.Back, "Back", onClick = close) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().imePadding()) {
            Text("Missed $at, ${app.word}${if (count > 1) ", $count calls" else ""}", style = T.mono, color = C.text2, modifier = Modifier.padding(top = 16.dp))
            val first = i.action == CallActions.REMIND
            if (first) RemindRow(p, close)
            if (p.number.isBlank()) CallGroup("NO NUMBER") {
                Text("Add a number for ${p.name} to text or call back.", style = T.small, color = C.text2)
                OutlineButton("Add number", Modifier.fillMaxWidth()) { ctx.startActivity(Intent(ctx, CallsActivity::class.java).putExtra(CallsActivity.X_PERSON, p.id)); close() }
                CallActions.openOf(i)?.let { o -> OutlineButton(CallCards.openLabel(app), Modifier.fillMaxWidth()) { CallActions.original(ctx, o); close() } }
            } else Draft(p, app, at, close)
            if (!first) RemindRow(p, close)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Draft(p: CallPerson, app: CallApp, at: String, close: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    var text by remember { mutableStateOf(Templates.first) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val installed = remember { CallActions.whatsAppPackage(ctx) != null }
    val canWhatsApp = installed && CallLinks.whatsApp(p.number, "") != null
    var via by remember { mutableStateOf(if (app == CallApp.WhatsApp && canWhatsApp) "WhatsApp" else "SMS") }
    CallGroup("DRAFT") {
        Field(text, "Your text to ${p.name}", singleLine = false) { text = it.take(Limits.MAX_DRAFT) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Templates.all.forEach { (label, full) -> Chip(label, text == full) { text = full; note = "" } }
        }
        if (CallPrompt.offered(s)) {
            OutlineButton(if (busy) "Writing" else "Write one for me", Modifier.fillMaxWidth(), enabled = !busy) {
                busy = true; note = ""
                scope.launch {
                    val w = CallPrompt.write(s, p.name, at)
                    if (w != null) text = w else note = "No draft from your gateway. The short version is ready."
                    busy = false
                }
            }
            Text(note.ifBlank { "Sends ${p.name}'s name and the time of the call to your gateway. Not the number." }, style = T.small, color = C.text3)
        }
    }
    CallGroup("SEND WITH") {
        if (canWhatsApp) Segmented(listOf("SMS", "WhatsApp"), via) { via = it }
        else if (installed) Text("SMS. Add the country code to use WhatsApp.", style = T.small, color = C.text3)
        PrimaryButton(if (via == "WhatsApp") "Open in WhatsApp" else "Open in Messages", Modifier.fillMaxWidth(), enabled = text.isNotBlank()) { if (CallActions.text(ctx, p, text, via == "WhatsApp")) close() }
        OutlineButton("Call back", Modifier.fillMaxWidth()) { if (CallActions.callBack(ctx, p)) close() }
        Text("Caboose opens the other app. You press Send or Call there.", style = T.small, color = C.text3)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RemindRow(p: CallPerson, close: () -> Unit) {
    val ctx = LocalContext.current
    CallGroup("REMIND ME") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RemindAt.choices(ZonedDateTime.now()).forEachIndexed { n, (label, _) ->
                Chip(label, false) {
                    // The sheet may have been open for a while, so the time counts from the tap.
                    val at = RemindAt.choices(ZonedDateTime.now())[n].second.toInstant().toEpochMilli()
                    Reminders.set(ctx, p, at); CallActions.toast(ctx, "Reminder set for ${clock(at)}."); close()
                }
            }
        }
        if (!Scheduler.canExact(ctx)) Text("Exact alarms are off for Caboose, so a reminder can come late.", style = T.small, color = C.text3)
    }
}
