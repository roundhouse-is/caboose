package app.caboose.calls

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings as Sys
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import app.caboose.ui.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.Prefs
import app.caboose.messages.*
import app.caboose.ui.*
import app.caboose.work.Notif
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** The store and the grants tell nobody when they change, so the open page reads them again this often. */
private const val CALLS_LOOK_MS = 1_500L

class CallsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val open = intent.getStringExtra(X_PERSON)
        setContent {
            val s by Prefs.get(this).flow.collectAsStateWithLifecycle()
            CabooseTheme(s.theme) { CallsScreen(open) { finish() } }
        }
    }
    companion object { const val X_PERSON = "person" }
}

private typealias EditCalls = ((CallsState) -> CallsState) -> Unit

private object CallPage { const val HOME = ""; const val ADD = "add"; const val HISTORY = "history"; const val PERSON = "person:" }

/** The same order as Reply help: on or paused, people, whether it works here, history. */
@Composable
private fun CallsScreen(openId: String?, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { CallStore.get(ctx) }
    var st by remember { mutableStateOf(store.state()) }
    var log by remember { mutableStateOf(store.log()) }
    var granted by remember { mutableStateOf(listenerGranted(ctx)) }
    var dialer by remember { mutableStateOf(dialerOf(ctx)) }
    val exact = canExact()
    fun edit(f: (CallsState) -> CallsState) { store.update(f); st = store.state() }
    LaunchedEffect(Unit) {
        store.prune(System.currentTimeMillis())
        while (true) { granted = listenerGranted(ctx); dialer = dialerOf(ctx); st = store.state(); log = store.log(); kotlinx.coroutines.delay(CALLS_LOOK_MS) }
    }
    var page by rememberSaveable { mutableStateOf(if (openId != null) CallPage.PERSON + openId else CallPage.HOME) }
    val person = if (page.startsWith(CallPage.PERSON)) st.people.firstOrNull { it.id == page.removePrefix(CallPage.PERSON) } else null
    val inner = st.consented && page != CallPage.HOME
    val back: () -> Unit = { if (inner) page = CallPage.HOME else onBack() }
    BackHandler(inner, back)
    Column(Modifier.fillMaxSize().background(C.bg).navigationBarsPadding().imePadding()) {
        ScreenBar(when { !st.consented -> "Calls"; person != null -> person.name; page == CallPage.ADD -> "Add a person"; page == CallPage.HISTORY -> "History"; else -> "Calls" }, leading = { IconBtn(Ic.Back, "Back", onClick = back) })
        key(page) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
                when {
                    !st.consented -> Consent(onBack) { edit { it.copy(consented = true, on = true) } }
                    person != null -> CallerPage(person, st, ::edit) { page = CallPage.HOME }
                    page == CallPage.ADD -> AddCaller(st, ::edit) { page = CallPage.PERSON + it }
                    page == CallPage.HISTORY -> CallHistory(log) { store.clearLog(); log = store.log() }
                    else -> CallsHome(st, log, granted, dialer, exact, ::edit) { page = it }
                }
            }
        }
    }
}

@Composable
private fun Consent(cancel: () -> Unit, agree: () -> Unit) {
    Spacer(Modifier.height(24.dp))
    Display("A text when you miss a call", 34, modifier = Modifier.semantics { heading() })
    Spacer(Modifier.height(12.dp))
    Text("When someone you add calls and you miss it, Caboose offers a text. You press Send.", style = T.body, color = C.text)
    Group("Caboose sees") {
        Note("The notice of your phone app: the name and the time.")
        Note("For 2 minutes after a missed call, the name of anyone who writes to you, so that it can stay quiet if that person did.")
    }
    Group("Caboose does not") { Note("Hear, answer or record a call.") }
    Group("What leaves this phone") { Note("Nothing about a call, unless you tap Write one for me.") }
    Spacer(Modifier.height(16.dp))
    PrimaryButton("Turn on", Modifier.fillMaxWidth(), onClick = agree)
    TextAction("Not now", C.text2, cancel)
}

@Composable
private fun CallsHome(st: CallsState, log: List<CallLog>, granted: Boolean, dialer: String?, exact: Boolean, edit: EditCalls, go: (String) -> Unit) {
    val ctx = LocalContext.current
    val now = System.currentTimeMillis()
    val label = st.label(granted, dialer, now)
    val paused = st.pausedUntil > now
    var pausing by remember { mutableStateOf(false) }
    Spacer(Modifier.height(8.dp))
    SwitchRow("Follow up missed calls", st.on, CallsCopy.state(label, st.watched, clock(st.pausedUntil))) { v -> edit { it.copy(on = v, pausedUntil = 0) }; if (!v) FollowUps.clear(ctx) }
    if (st.on && !granted) {
        PrimaryButton("Turn on access", Modifier.fillMaxWidth().padding(top = 4.dp)) { openAccess(ctx) }
        Note("If the switch there is grey, open App info for Caboose, press the three dots, then Allow restricted settings.")
    }
    if (st.on && !Notif.canPost(ctx)) {
        Note("Notifications are off for Caboose, so no card can show.")
        OutlineButton("Turn on notifications", Modifier.fillMaxWidth()) { ctx.startActivity(Intent(Sys.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Sys.EXTRA_APP_PACKAGE, ctx.packageName)) }
    }
    if (st.on && granted) {
        if (paused) OutlineButton("Resume now", Modifier.fillMaxWidth().padding(top = 4.dp)) { edit { it.copy(pausedUntil = 0) } }
        else if (st.watched > 0) Line("Pause", "No cards for a while") { pausing = true }
    }

    Group("People") {
        if (st.people.isEmpty()) Note("Pick whose missed calls matter. Calls from everyone else are ignored.")
        st.people.forEach { p -> Line(p.name, when { !p.followUp -> "No cards"; p.number.isBlank() -> "No number, so no text and no call back"; else -> p.number }) { go(CallPage.PERSON + p.id) } }
        if (st.people.isEmpty()) PrimaryButton("Add a person", Modifier.fillMaxWidth().padding(top = 4.dp)) { go(CallPage.ADD) } else OutlineButton("Add a person", Modifier.fillMaxWidth().padding(top = 4.dp)) { go(CallPage.ADD) }
    }

    if (st.on && !exact && Build.VERSION.SDK_INT >= 31) Group("When the card comes") {
        Note("Caboose wants to wait 2 minutes, in case the person writes to you. Android does not let it keep the time, so the card comes at once and reminders can be late.")
        OutlineButton("Allow alarms", Modifier.fillMaxWidth().padding(top = 4.dp)) { openAlarms(ctx) }
    }
    if (st.on && st.people.isNotEmpty()) Evidence(st, dialer)
    Group("More") { Line("History", log.lastOrNull()?.let { "${it.name}, ${it.event.word.lowercase()}" } ?: "Nothing yet") { go(CallPage.HISTORY) } }

    if (pausing) AlertDialog(onDismissRequest = { pausing = false }, containerColor = C.surface, title = { Text("Pause cards", style = T.bold, color = C.text) },
        text = {
            Column {
                fun until(t: Long) { edit { it.copy(pausedUntil = t) }; FollowUps.clear(ctx); pausing = false }
                Line("For 1 hour") { until(System.currentTimeMillis() + 3_600_000L) }
                Line("Until tomorrow at 7:00") { until(Pause.tomorrow(System.currentTimeMillis())) }
            }
        },
        confirmButton = { TextAction("Cancel", C.text2) { pausing = false } })
}

/** What has really been seen on this phone. Until a missed call was recognised, the screen says so. */
@Composable
private fun Evidence(st: CallsState, dialer: String?) = Group("Does it work here?") {
    val fmt = remember { SimpleDateFormat("d MMM H:mm", Locale.getDefault()) }
    var details by remember { mutableStateOf(false) }
    val phone = st.phoneSeen(dialer)
    val whatsApp = listOfNotNull(st.recognised["com.whatsapp"], st.recognised["com.whatsapp.w4b"]).maxOrNull()
    val hidden = st.hiddenToday(MsgStore.day(System.currentTimeMillis()))
    Note(CallsCopy.evidence("Phone app", phone?.let { fmt.format(Date(it)) }))
    Note(CallsCopy.evidence("WhatsApp", whatsApp?.let { fmt.format(Date(it)) }))
    Hidden.today(hidden, "missed call")?.let { Note("$it It does so with numbers that have no name. Save the number as a contact, then add that person.") }
    CallsCopy.proof(phone != null || whatsApp != null, st.matchedAt != 0L, hidden)?.let { Note(it) }
    if (st.matchedAt == 0L) Note("To try it, let someone on your list call you and do not answer.")
    val odd = st.oddOf(dialer)
    if (phone == null && odd.isNotEmpty()) {
        TextAction(if (details) "Hide details" else "Show details") { details = !details }
        if (details) odd.forEach { Text("${it.pkg}\ncategory ${it.category}, channel ${it.channelId}", style = T.mono, color = C.text2) }
    }
}

@Composable
private fun AddCaller(st: CallsState, edit: EditCalls, open: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var number by rememberSaveable { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    fun add(n: String, tel: String) {
        st.people.firstOrNull { MissedCalls.sameName(it.name, n) }?.let { open(it.id); return }
        val p = CallPerson(UUID.randomUUID().toString().take(8), n.trim(), tel.trim())
        edit { s -> s.copy(people = s.people + p) }; open(p.id)
    }
    val pick = contactPicker({ note = it }, ::add)
    PrimaryButton("Pick from contacts", Modifier.fillMaxWidth().padding(top = 16.dp)) { note = ""; pick() }
    Note("Caboose gets that one contact and no other.")
    if (note.isNotBlank()) Note(note)
    Group("Type a name") {
        Note("Exactly as your phone app shows it when they call.")
        Field(name, "Name") { name = it }
        NumberWarning(name)
        Spacer(Modifier.height(8.dp))
        Field(number, "Number with country code, optional") { number = it }
        OutlineButton(if (Hidden.warns(name)) "Add anyway" else "Add", Modifier.fillMaxWidth().padding(top = 8.dp), enabled = name.isNotBlank()) { add(name, number) }
    }
}

@Composable
private fun CallerPage(p: CallPerson, st: CallsState, edit: EditCalls, done: () -> Unit) {
    val ctx = LocalContext.current
    var removing by remember { mutableStateOf(false) }
    fun set(f: (CallPerson) -> CallPerson) = edit { s -> s.copy(people = s.people.map { if (it.id == p.id) f(it) else it }) }
    NumberWarning(p.name)
    SwitchRow("Show a card", p.followUp, if (p.followUp) "When you miss a call from ${p.name}." else "No cards for ${p.name}.") { v -> set { it.copy(followUp = v) } }
    Group("Number") {
        Note("For the text and the call back. WhatsApp needs the country code.")
        Field(p.number, "Number with country code") { v -> set { it.copy(number = v) } }
    }
    st.reminders[p.id]?.let { at ->
        Group("Reminder") {
            Note("To call back at ${clock(at)}.")
            OutlineButton("Remove reminder", Modifier.fillMaxWidth()) { Reminders.remove(ctx, p.id); edit { it } }
        }
    }
    Group("Remove") { OutlineButton("Remove ${p.name}", Modifier.fillMaxWidth().padding(top = 4.dp), C.accentText) { removing = true } }
    if (removing) AlertDialog(onDismissRequest = { removing = false }, containerColor = C.surface, title = { Text("Remove ${p.name}?", style = T.bold, color = C.text) },
        text = { Text("Caboose ignores their calls from then on.", style = T.small, color = C.text2) },
        confirmButton = { TextAction("Remove", C.accentText) {
            removing = false; Reminders.remove(ctx, p.id); CallCards.endMissed(ctx, p.id); CallCards.endReminder(ctx, p.id); done()
            edit { s -> s.copy(people = s.people.filter { it.id != p.id }) }
        } },
        dismissButton = { TextAction("Cancel", C.text2) { removing = false } })
}

@Composable
private fun CallHistory(log: List<CallLog>, clear: () -> Unit) {
    val day = remember { SimpleDateFormat("EEEE d MMMM", Locale.getDefault()) }
    Note("The name, the time and what happened, kept as long as the Reply help history. Not part of a backup.")
    if (log.isEmpty()) Text("Nothing yet.", style = T.body, color = C.text, modifier = Modifier.padding(vertical = 12.dp))
    log.asReversed().take(60).groupBy { day.format(Date(it.at)) }.forEach { (d, rows) ->
        Group(d) { rows.forEach { e -> HistoryRow(e.name, e.event.word, clock(e.at), if (e.event == CallEvent.Missed) C.amber else C.green) } }
    }
    if (log.isNotEmpty()) OutlineButton("Clear history", Modifier.fillMaxWidth().padding(top = 16.dp), onClick = clear)
}
