package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.AgentEvent
import app.caboose.agent.ToolEnv
import app.caboose.calendar.CalendarAdd
import app.caboose.calendar.EventCard
import app.caboose.calendar.NothingToDo
import app.caboose.calendar.Written
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.folders.Stop
import app.caboose.folders.TripEvents
import app.caboose.net.told
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** False when the person switched the calendar tool off. */
@Composable
internal fun tripCalendarOn(): Boolean { val ctx = LocalContext.current; return Prefs.get(ctx).flow.collectAsStateWithLifecycle().value.toolOn[CalendarAdd.NAME] ?: true }

/** The question of the calendar tool for [stops], with the same checks and the same one OK as in a chat. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TripCalendar(stops: List<Stop>, onClose: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var call by remember { mutableStateOf<JsonObject?>(null) }; var card by remember { mutableStateOf<EventCard?>(null) }; var fault by remember { mutableStateOf("") }
    var made by remember { mutableStateOf<AgentEvent.Events?>(null) }; var busy by remember { mutableStateOf(false) }; var out by remember { mutableStateOf("") }
    var wait by remember { mutableStateOf("") }
    // Without a calendar that Caboose may write to, the calendar app takes them one at a time.
    var handed by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        try { val a = CalendarAdd.pin(ctx, CalendarAdd.NAME, TripEvents.call(stops), attended = true); card = CalendarAdd.cardOf(ctx, a); call = a }
        catch (e: CancellationException) { throw e } catch (e: NothingToDo) { fault = "${CalendarAdd.THERE}." } catch (e: Exception) { fault = e.told("The calendar could not be asked.") }
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val done = made
                when {
                    out.isNotEmpty() -> Text(out, style = T.body, color = C.text, modifier = Told)
                    fault.isNotEmpty() -> Text(fault, style = T.body, color = C.text, modifier = Told)
                    done != null -> {
                        EventsChip(done.text) { if (!busy) { busy = true; scope.launch { try {
                            val later = ArrayList<Written>(); val n = CalendarAdd.takeOut(ctx, done.made, later = later)
                            if (later.isNotEmpty()) { val stands = CalendarAdd.left(CalendarAdd.written(done.made), n.orEmpty(), later); made = done.copy(made = Json.encodeToString(stands)); wait = CalendarAdd.offline(n.orEmpty(), stands) }
                            else out = if (n == null) "Caboose may not change the calendar any more. Take them out there." else CalendarAdd.undone(CalendarAdd.written(done.made), n)
                        } finally { busy = false } } } }
                        if (wait.isNotEmpty()) Text(wait, style = T.body, color = C.text, modifier = Told)
                    }
                    call == null -> TaskLine("Looking at your calendar")
                    else -> { if (handed > 0) Text("$handed of ${(call!!["events"] as JsonArray).size} opened in your calendar app.", style = T.body, color = C.text, modifier = Told); card?.let { c -> val s = c.state.collectAsStateWithLifecycle().value; Text(EventCardWords.title(c, s), style = T.bold, color = C.text); EventCardBody(c) } }
                }
                Spacer(Modifier.height(8.dp))
            }
            val a = call
            if (a != null && made == null && fault.isEmpty() && out.isEmpty()) ButtonPair(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                OutlineButton("Not now", Modifier.heightIn(min = 52.dp), onClick = onClose)
                val c = card ?: return@ButtonPair; val s = c.state.collectAsStateWithLifecycle().value; val all = s.kept.size
                PrimaryButton(if (handed == 0) EventCardWords.yes(c, s) else "Open the next one", enabled = !busy && s.ready) { val a = c.add() ?: return@PrimaryButton; call = a; busy = true; scope.launch {
                    try {
                        var got: AgentEvent.Events? = null
                        val one = JsonObject(a + ("events" to JsonArray((a["events"] as JsonArray).drop(handed))))
                        CalendarAdd.run(one, ToolEnv(ctx, AppDb.get(ctx), Prefs.get(ctx), { if (it is AgentEvent.Events) got = it }))
                        if (got != null) made = got else if (++handed >= all) onClose()
                    } catch (e: CancellationException) { throw e } catch (e: Exception) { fault = e.told("The calendar did not take it.") } finally { busy = false }
                } }
            } else OutlineButton(if (call == null && fault.isEmpty()) "Cancel" else "Done", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), onClick = onClose)
        }
    }
}
