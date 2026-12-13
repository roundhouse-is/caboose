package app.caboose.calls

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.Settings as Sys
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.Prefs
import app.caboose.messages.listenerGranted
import app.caboose.ui.*
import app.caboose.work.Notif
import app.caboose.work.Scheduler
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

@Composable
internal fun lamp(l: CallsLabel): Color = when (l) {
    CallsLabel.Off -> C.line
    CallsLabel.Watching -> C.green
    CallsLabel.Fault -> C.accent
    else -> C.amber
}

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

@Composable
private fun CallsScreen(openId: String?, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { CallStore.get(ctx) }
    var st by remember { mutableStateOf(store.state()) }
    var log by remember { mutableStateOf(store.log()) }
    var granted by remember { mutableStateOf(listenerGranted(ctx)) }
    var dialer by remember { mutableStateOf(dialerOf(ctx)) }
    fun edit(f: (CallsState) -> CallsState) { store.update(f); st = store.state() }
    LaunchedEffect(Unit) {
        store.prune(System.currentTimeMillis())
        while (true) { granted = listenerGranted(ctx); dialer = dialerOf(ctx); st = store.state(); log = store.log(); kotlinx.coroutines.delay(1500) }
    }
    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar("Calls", leading = { IconBtn(Ic.Back, "Back", onClick = onBack) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().imePadding()) {
            if (!st.consented) Consent(onBack) { edit { it.copy(consented = true, on = true) } }
            else {
                StateGroup(st, granted, dialer, ::edit)
                if (st.on) EvidenceGroup(st, dialer)
                PeopleGroup(st, openId, ::edit)
                ActivityGroup(log) { store.clearLog(); log = store.log() }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Consent(cancel: () -> Unit, agree: () -> Unit) = CallGroup("MISSED CALLS") {
    Text("When someone you pick calls and you miss it, Caboose offers a text.", style = T.body, color = C.text)
    Text("Caboose reads the notice your phone app shows: the name and the time. It cannot hear, answer or record a call.", style = T.body, color = C.text)
    Text("For 2 minutes after a missed call it also checks whether that person wrote to you, by the sender's name only.", style = T.body, color = C.text)
    Text("Nothing about a call leaves this phone unless you tap Write one for me.", style = T.body, color = C.text)
    PrimaryButton("Continue", Modifier.fillMaxWidth(), onClick = agree)
    TextAction("Not now", C.text2, cancel)
}

@Composable
private fun StateGroup(st: CallsState, granted: Boolean, dialer: String?, edit: ((CallsState) -> CallsState) -> Unit) {
    val ctx = LocalContext.current
    val now = System.currentTimeMillis()
    val label = st.label(granted, dialer, now)
    CallGroup("STATE") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lamp(lamp(label))
            Text(label.word, style = T.monoB, color = C.text)
            Text(CallsCopy.state(label, st.watched, clock(st.pausedUntil)), style = T.small, color = C.text2, modifier = Modifier.weight(1f))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Follow up missed calls", style = T.body, color = C.text, modifier = Modifier.weight(1f))
            CabooseSwitch(st.on, "Follow up missed calls") { v -> edit { it.copy(on = v) }; if (!v) FollowUps.clear(ctx) }
        }
        if (!granted) {
            OutlineButton("Open system settings", Modifier.fillMaxWidth()) { ctx.startActivity(Intent(Sys.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            Text("Android calls this notification access. If the switch is grey, open App info for Caboose, tap the three dots, then Allow restricted settings.", style = T.small, color = C.text3)
        }
        if (st.on && !Notif.canPost(ctx)) Text("Notifications are off for Caboose, so no card can show. Turn them on in App info.", style = T.small, color = C.accentText)
        if (st.on && !Scheduler.canExact(ctx)) Text("Exact alarms are off for Caboose. Cards come at once, not after 2 minutes.", style = T.small, color = C.text3)
        if (st.pausedUntil > now) OutlineButton("Resume", Modifier.fillMaxWidth()) { edit { it.copy(pausedUntil = 0) } }
        else if (st.on && st.watched > 0) {
            Text("Pause", style = T.small, color = C.text2)
            Segmented(listOf("1 hour", "24 hours"), "") { o -> edit { it.copy(pausedUntil = now + if (o == "1 hour") 3_600_000L else 86_400_000L) }; FollowUps.clear(ctx) }
        }
    }
}

/** What has really been seen on this phone. Until a missed call was recognised, the screen says so. */
@Composable
private fun EvidenceGroup(st: CallsState, dialer: String?) {
    val fmt = remember { SimpleDateFormat("d MMM HH:mm", Locale.getDefault()) }
    var details by remember { mutableStateOf(false) }
    val phone = st.phoneSeen(dialer)
    val whatsApp = listOfNotNull(st.recognised["com.whatsapp"], st.recognised["com.whatsapp.w4b"]).maxOrNull()
    CallGroup("SEEN ON THIS PHONE") {
        Text(CallsCopy.evidence("Phone app", phone?.let { fmt.format(Date(it)) }), style = T.small, color = C.text)
        Text(CallsCopy.evidence("WhatsApp", whatsApp?.let { fmt.format(Date(it)) }), style = T.small, color = C.text)
        if ((phone != null || whatsApp != null) && st.matchedAt == 0L) Text("None has named a person you picked yet.", style = T.small, color = C.text)
        Text("Caboose depends on how your phone app writes its notices. Miss a call from someone you picked to check.", style = T.small, color = C.text3)
        val odd = st.oddOf(dialer)
        if (phone == null && odd.isNotEmpty()) {
            TextAction(if (details) "Hide details" else "Show details") { details = !details }
            if (details) odd.forEach { Text("${it.pkg}\ncategory ${it.category}, channel ${it.channelId}", style = T.mono, color = C.text2) }
        }
    }
}

@Composable
private fun PeopleGroup(st: CallsState, openId: String?, edit: ((CallsState) -> CallsState) -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf("") }
    var number by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var open by remember { mutableStateOf(openId) }
    fun add(n: String, tel: String) {
        if (st.people.any { MissedCalls.sameName(it.name, n) }) { note = "$n is already on the list."; return }
        edit { s -> s.copy(people = s.people + CallPerson(UUID.randomUUID().toString().take(8), n.trim(), tel.trim())) }
        name = ""; number = ""; note = ""
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data ?: return@rememberLauncherForActivityResult
        val c = contact(ctx, uri)
        if (c == null) note = "That contact could not be read." else add(c.first, c.second)
    }
    CallGroup("PEOPLE") {
        Text("Calls from everyone else are ignored.", style = T.small, color = C.text3)
        st.people.forEach { p ->
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { open = if (open == p.id) null else p.id }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(p.name, style = T.body, color = C.text)
                    Text(p.number.ifBlank { "No number. No text and no call back." }, style = T.small, color = C.text3)
                }
                CabooseSwitch(p.followUp, "Follow up missed calls from ${p.name}") { v -> edit { s -> s.copy(people = s.people.map { if (it.id == p.id) it.copy(followUp = v) else it }) } }
            }
            if (open == p.id) Column(Modifier.fillMaxWidth().padding(start = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(p.number, "Number with country code") { v -> edit { s -> s.copy(people = s.people.map { if (it.id == p.id) it.copy(number = v) else it }) } }
                st.reminders[p.id]?.let { at ->
                    Text("Reminder at ${clock(at)}", style = T.small, color = C.text2)
                    TextAction("Remove reminder", C.text2) { Reminders.remove(ctx, p.id); edit { it } }
                }
                TextAction("Remove ${p.name}", C.accentText) { Reminders.remove(ctx, p.id); CallCards.endMissed(ctx, p.id); CallCards.endReminder(ctx, p.id); edit { s -> s.copy(people = s.people.filter { it.id != p.id }) } }
            }
        }
        OutlineButton("Pick from contacts", Modifier.fillMaxWidth()) {
            note = ""
            runCatching { pick.launch(Intent(Intent.ACTION_PICK).setType(Phone.CONTENT_TYPE)) }.onFailure { note = "No contacts app found. Type the name." }
        }
        Text("Caboose gets that one contact and no other. Or type the name as your phone app shows it.", style = T.small, color = C.text3)
        Field(name, "Name") { name = it }
        Field(number, "Number with country code, optional") { number = it }
        OutlineButton("Add person", Modifier.fillMaxWidth(), enabled = name.isNotBlank()) { add(name, number) }
        if (note.isNotBlank()) Text(note, style = T.small, color = C.accentText)
    }
}

/** Name and number of the picked entry. The picker grants access to that one entry, so no contacts permission is asked. */
private fun contact(ctx: Context, uri: Uri): Pair<String, String>? = runCatching {
    ctx.contentResolver.query(uri, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() }?.let { it to c.getString(1).orEmpty() } else null
    }
}.getOrNull()

@Composable
private fun ActivityGroup(log: List<CallLog>, clear: () -> Unit) {
    val fmt = remember { SimpleDateFormat("d MMM HH:mm", Locale.getDefault()) }
    CallGroup("ACTIVITY") {
        if (log.isEmpty()) Text("Nothing yet.", style = T.small, color = C.text3)
        log.asReversed().take(60).forEach { Text("${fmt.format(Date(it.at))} ${it.name}, ${it.event.word.lowercase()}", style = T.mono, color = C.text2) }
        if (log.isNotEmpty()) OutlineButton("Clear log", Modifier.fillMaxWidth(), onClick = clear)
        Text("Time, name and event only, kept as long as the Reply help log. Nothing here is included in backups.", style = T.small, color = C.text3)
    }
}
