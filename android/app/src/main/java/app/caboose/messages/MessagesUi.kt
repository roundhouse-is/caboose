package app.caboose.messages

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings as Sys
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.calls.CallLane
import app.caboose.data.Prefs
import app.caboose.ui.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun listenerGranted(ctx: Context) = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

/** The Settings entry. Shown only when the gateway lists a model that can draft. */
/** False in a build that does not declare the notification listener, where reply help could only fail. */
fun canListen(ctx: android.content.Context): Boolean =
    runCatching { ctx.packageManager.getServiceInfo(android.content.ComponentName(ctx, MessageListener::class.java), 0) }.isSuccess
fun messagesState(ctx: Context): String {
    val st = MsgStore.get(ctx).state()
    return when { !st.on -> "Off"; !listenerGranted(ctx) -> "Needs access"; st.pausedUntil > System.currentTimeMillis() -> "Paused"; else -> "Listening" }
}

fun openMessages(ctx: Context) = ctx.startActivity(Intent(ctx, MessagesActivity::class.java))

@Composable
fun MessagesEntry() {
    val ctx = LocalContext.current
    val label = messagesState(ctx).uppercase()
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { openMessages(ctx) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Lamp(when (label) { "LISTENING" -> C.green; "OFF" -> C.line; else -> C.amber })
        Text("Reply help", style = T.body, color = C.text, modifier = Modifier.weight(1f))
        Text(label, style = T.monoB, color = C.text2)
    }
}

class MessagesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val s by Prefs.get(this).flow.collectAsStateWithLifecycle()
            CabooseTheme(s.theme) { MessagesScreen { finish() } }
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { Stencil(title); content() }

@Composable
fun MessagesScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { MsgStore.get(ctx) }
    var st by remember { mutableStateOf(store.state()) }
    var log by remember { mutableStateOf(store.log()) }
    var granted by remember { mutableStateOf(listenerGranted(ctx)) }
    fun edit(f: (MsgState) -> MsgState) { store.update(f); st = store.state() }
    LaunchedEffect(Unit) { while (true) { granted = listenerGranted(ctx); st = store.state(); log = store.log(); kotlinx.coroutines.delay(1500) } }
    var step by remember { mutableStateOf(0) }
    var clearAsk by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()

    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar("Reply help", leading = { IconBtn(Ic.Back, "Back", onClick = onBack) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).imePadding()) {
            if (!st.consented) Onboarding(step, granted, { step = it }, onBack) { edit { s -> s.copy(consented = true, on = true) } }
            else {
                val label = when { !st.on -> "OFF"; !granted -> "NEEDS ACCESS"; st.pausedUntil > now -> "PAUSED"; else -> "LISTENING" }
                Group("STATE") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Lamp(when (label) { "LISTENING" -> C.green; "OFF" -> C.line; else -> C.amber })
                        Text(label, style = T.monoB, color = C.text)
                        Text(when (label) {
                            "OFF" -> "Caboose is not reading messages."
                            "NEEDS ACCESS" -> "Notification access is off. Drafts are paused."
                            "PAUSED" -> "Paused. No drafts."
                            else -> "Reading ${Apps.readable(st.contacts).size} senders. Everyone else is ignored."
                        }, style = T.small, color = C.text2, modifier = Modifier.weight(1f))
                    }
                    SwitchRow("Read messages from allowed senders", st.on) { v -> edit { it.copy(on = v) } }
                    if (!granted) OutlineButton("Open system settings", Modifier.fillMaxWidth()) { ctx.startActivity(Intent(Sys.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                    if (st.on && st.pausedUntil <= now) Segmented(listOf("1 hour", "Until tomorrow"), "") { o ->
                        edit { it.copy(pausedUntil = now + if (o == "1 hour") 3_600_000L else 86_400_000L) }; Drafts.all().forEach { it.window?.cancel() }
                    } else if (st.pausedUntil > now) OutlineButton("Resume", Modifier.fillMaxWidth()) { edit { it.copy(pausedUntil = 0) } }
                    Text("Android gives this permission as all or nothing. Caboose reads only the senders you allow.", style = T.small, color = C.text3)
                }
                Senders(st, ::edit)
                Rules(st, ::edit)
                Group("ACTIVITY") {
                    val today = store.today(now)
                    val t = log.filter { store.today(it.at) == today }
                    Text("Read ${t.count { it.event == Event.Read }}, Drafted ${t.count { it.event == Event.Drafted }}, Sent by you ${t.count { it.event == Event.SentByYou }}, Sent by Caboose ${t.count { it.event == Event.SentByCaboose }}", style = T.mono, color = C.text2)
                    Text("Ignored since midnight: ${if (st.ignoredDay == today) st.ignored else 0} notifications. Nothing was kept.", style = T.small, color = C.text3)
                    Segmented(listOf("7 days", "30 days", "90 days"), "${st.retentionDays} days") { o -> edit { it.copy(retentionDays = o.substringBefore(' ').toInt()) }; store.prune(now) }
                    val fmt = remember { SimpleDateFormat("d MMM HH:mm", Locale.getDefault()) }
                    log.asReversed().take(60).forEach { e ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Lamp(when (e.event) { Event.Read -> C.line; Event.Drafted, Event.Expired, Event.Cancelled, Event.Dismissed -> C.amber; Event.SentByYou, Event.SentByCaboose -> C.green; else -> C.accent })
                            Column(Modifier.weight(1f)) {
                                Text("${fmt.format(Date(e.at))} ${e.contact}, ${e.app.name}", style = T.mono, color = C.text)
                                Text(listOf(eventWord(e.event), e.note).filter { it.isNotBlank() }.joinToString(". "), style = T.small, color = C.text2)
                            }
                        }
                    }
                    if (log.isEmpty()) Text("Nothing yet.", style = T.small, color = C.text3)
                    else OutlineButton("Clear log", Modifier.fillMaxWidth()) { clearAsk = true }
                }
                if (Apps.readsSms) Group("SMS ROLE") {
                    Text("Not yet. Caboose can draft an SMS reply. You send it from the notification.", style = T.small, color = C.text3)
                }
                Text("The log keeps no message text. Drafts live in the notification and end with it. Nothing here is included in backups.", style = T.small, color = C.text3, modifier = Modifier.padding(vertical = 24.dp))
            }
        }
    }
    if (clearAsk) AlertDialog(onDismissRequest = { clearAsk = false }, containerColor = C.surface, title = { Text("Clear ${log.size} entries?", style = T.bold, color = C.text) },
        text = { Text("This cannot be undone.", style = T.small, color = C.text2) },
        confirmButton = { TextAction("Clear log", C.accentText) { store.clearLog(); log = store.log(); clearAsk = false } },
        dismissButton = { TextAction("Cancel", C.text2) { clearAsk = false } })
}

private fun eventWord(e: Event) = when (e) {
    Event.Read -> "Read"; Event.Drafted -> "Drafted"; Event.SentByYou -> "Sent by you"; Event.SentByCaboose -> "Sent by Caboose"; Event.Cancelled -> "Cancelled"
    Event.Dismissed -> "Dismissed"; Event.Expired -> "Expired"; Event.NeedsYou -> "Needs you"; Event.Dropped -> "Dropped"; Event.Fault -> "Fault"
}

@Composable
private fun Onboarding(step: Int, granted: Boolean, go: (Int) -> Unit, cancel: () -> Unit, finish: () -> Unit) {
    val ctx = LocalContext.current
    Group("STEP ${step + 1} OF 3") {
        when (step) {
            0 -> {
                Text("Caboose reads messages from people you choose and writes a draft reply.", style = T.body, color = C.text)
                Text("You send it. Caboose never sends on its own unless you turn that on for one person.", style = T.body, color = C.text)
                Text("Message text goes to your gateway and nowhere else.", style = T.body, color = C.text)
            }
            1 -> {
                Stencil("CABOOSE CAN SEE")
                Text("Notifications from ${if (Apps.readsSms) "WhatsApp and SMS apps" else "WhatsApp"}, with sender name and preview. Whether a notification has a reply action.", style = T.small, color = C.text2)
                Stencil("CABOOSE CANNOT SEE")
                Text("Your chats, history or media. Messages that never made a notification. ${if (CallLane.available) "Calls, unless you turn on Calls. Contacts." else "Calls and contacts."} Other apps: their notifications are dropped on arrival. A code never goes into a draft.", style = T.small, color = C.text2)
                Text("Android gives this permission as all or nothing. Caboose reads only the senders you allow. You can switch it off here or in system settings at any time.", style = T.small, color = C.text3)
            }
            else -> {
                Text("Android calls this notification access. It is all or nothing, and Caboose ignores every sender you have not allowed.", style = T.body, color = C.text)
                Text("1. Tap Open system settings.\n2. Tap Caboose and switch on notification access.\n3. Android shows a warning that Caboose can read all notifications. This is true.\n4. Come back to Caboose.", style = T.small, color = C.text2)
                Text("If the switch is grey, open App info for Caboose, tap the three dots, then Allow restricted settings. Then try again.", style = T.small, color = C.text3)
                OutlineButton("Open system settings", Modifier.fillMaxWidth()) { ctx.startActivity(Intent(Sys.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                OutlineButton("App info", Modifier.fillMaxWidth()) { ctx.startActivity(Intent(Sys.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Lamp(if (granted) C.green else C.amber); Text(if (granted) "ACCESS ON" else "NEEDS ACCESS", style = T.monoB, color = C.text)
                }
                Text("Nothing is read until you allow one sender.", style = T.small, color = C.text3)
            }
        }
        if (step < 2) PrimaryButton("Continue", Modifier.fillMaxWidth()) { go(step + 1) } else PrimaryButton("Turn on", Modifier.fillMaxWidth(), enabled = granted) { finish() }
        TextAction("Not now", C.text2) { if (step == 0) cancel() else go(step - 1) }
    }
}

@Composable
private fun Senders(st: MsgState, edit: ((MsgState) -> MsgState) -> Unit) {
    var name by remember { mutableStateOf("") }
    var app by remember { mutableStateOf("WhatsApp") }
    var kind by remember { mutableStateOf("1 to 1") }
    var open by remember { mutableStateOf<String?>(null) }
    val contacts = Apps.readable(st.contacts)
    Group("ALLOWED SENDERS") {
        Text("Everyone not on this list is ignored.", style = T.small, color = C.text3)
        if (contacts.isEmpty()) Text("No one is allowed yet. Caboose reads nothing.", style = T.body, color = C.text)
        contacts.forEach { c ->
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { open = if (open == c.id) null else c.id }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(c.name, style = T.body, color = c.name.let { C.text }); Text(c.apps.joinToString(" ") { it.name } + if (c.group) " (group, no drafts)" else "", style = T.small, color = C.text3) }
                if (!c.group) CabooseSwitch(c.draft, "Draft replies for ${c.name}") { v -> edit { s -> s.copy(contacts = s.contacts.map { if (it.id == c.id) it.copy(draft = v) else it }) } }
            }
            if (open == c.id) ContactPage(c, edit)
        }
        Field(name, "Name as shown in the notification") { name = it }
        if (Apps.readsSms) Segmented(listOf("WhatsApp", "SMS"), app) { app = it }
        Segmented(listOf("1 to 1", "Group"), kind) { kind = it }
        OutlineButton("Allow sender", Modifier.fillMaxWidth(), enabled = name.isNotBlank()) {
            val a = if (app == "SMS") MsgApp.Sms else MsgApp.WhatsApp
            edit { s -> s.copy(contacts = s.contacts + Contact(java.util.UUID.randomUUID().toString().take(8), name.trim(), apps = setOf(a), group = kind == "Group")) }
            name = ""
        }
    }
}

@Composable
private fun ContactPage(c: Contact, edit: ((MsgState) -> MsgState) -> Unit) {
    var gate by remember { mutableStateOf(false) }
    var instr by remember(c.id) { mutableStateOf(c.auto.instruction) }
    fun setAuto(f: (AutoSend) -> AutoSend) = edit { s -> s.copy(contacts = s.contacts.map { if (it.id == c.id) it.copy(auto = f(it.auto)) else it }) }
    Column(Modifier.fillMaxWidth().padding(start = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (c.group) Text("Groups get no drafts and no auto-send.", style = T.small, color = C.text3)
        else if (MsgApp.Sms in c.apps) Text("Not yet. Auto-send for SMS needs the default SMS role. Caboose can draft an SMS reply. You send it from the notification.", style = T.small, color = C.text3)
        else {
            SwitchRow("Send replies to ${c.name} without asking", c.auto.on, "Needs a server with decision models. Without one, drafts wait for you.") { v -> if (!v) setAuto { it.copy(on = false, enabledAt = 0) } else if (instr.isNotBlank()) gate = true }
            Text("What it may reply to, in plain words. Required.", style = T.small, color = C.text3)
            Field(instr, "Confirm pickup times and say thanks. Nothing about money.", singleLine = false) { instr = it.take(Limits.INSTRUCTION_MAX); setAuto { a -> a.copy(instruction = instr, on = a.on && instr.isNotBlank()) } }
            Text("Daily cap ${c.auto.dailyCap}. Also 20 a day across everyone.", style = T.small, color = C.text2)
            Segmented(listOf("1", "3", "5", "10"), c.auto.dailyCap.toString()) { o -> setAuto { it.copy(dailyCap = o.toInt()) } }
            Text("Undo window", style = T.small, color = C.text2)
            Segmented(listOf("10 s", "30 s", "2 min", "10 min"), when (c.auto.undoSecs) { 10 -> "10 s"; 120 -> "2 min"; 600 -> "10 min"; else -> "30 s" }) { o -> setAuto { it.copy(undoSecs = when (o) { "10 s" -> 10; "2 min" -> 120; "10 min" -> 600; else -> 30 }) } }
            SwitchRow("No auto-send 22:00 to 07:00", c.auto.quiet != null) { v -> setAuto { it.copy(quiet = if (v) Quiet() else null) } }
            if (c.auto.on && c.auto.pausedDay.isNotBlank()) Text("Auto-send is paused after two undos. It resumes tomorrow.", style = T.small, color = C.text3)
            Text("Drafts only for the first 24 hours after you turn this on.", style = T.small, color = C.text3)
        }
        TextAction("Remove ${c.name}", C.accentText) { edit { s -> s.copy(contacts = s.contacts.filter { it.id != c.id }, rules = s.rules.filter { it.contactId != c.id }) } }
    }
    if (gate) AlertDialog(onDismissRequest = { gate = false }, containerColor = C.surface, title = { Text("Confirm ${c.name}", style = T.bold, color = C.text) },
        text = { Text("Caboose will reply to ${c.name} by itself, within these limits. You can stop it any time.", style = T.small, color = C.text2) },
        confirmButton = { TextAction("Turn on", C.accentText) { setAuto { it.copy(on = true, instruction = instr, enabledAt = System.currentTimeMillis(), pausedDay = "") }; gate = false } },
        dismissButton = { TextAction("Not now", C.text2) { gate = false } })
}

@Composable
private fun Rules(st: MsgState, edit: ((MsgState) -> MsgState) -> Unit) {
    var who by remember { mutableStateOf("") }
    var word by remember { mutableStateOf("") }
    var act by remember { mutableStateOf("Draft") }
    var preview by remember { mutableStateOf<Rule?>(null) }
    val people = Apps.readable(st.contacts).filter { !it.group }
    if (people.isEmpty()) return
    Group("RULES") {
        st.rules.forEach { r ->
            val c = people.firstOrNull { it.id == r.contactId } ?: return@forEach
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${c.name.uppercase()}  ${if (r.keyword.isBlank()) "any message" else r.keyword}  ${r.action.name.lowercase()}", style = T.mono, color = C.text, modifier = Modifier.weight(1f))
                CabooseSwitch(!r.paused, "Rule on") { v -> edit { s -> s.copy(rules = s.rules.map { if (it.id == r.id) it.copy(paused = !v) else it }) } }
                TextAction("Delete", C.text2) { edit { s -> s.copy(rules = s.rules.filter { it.id != r.id }) } }
            }
        }
        Text("A rule can draft or tell you. It never sends.", style = T.small, color = C.text3)
        Segmented(people.map { it.name }, who) { who = it }
        Field(word, "Keyword, or blank for any message") { word = it }
        Segmented(listOf("Draft", "Tell me"), act) { act = it }
        OutlineButton("Review rule", Modifier.fillMaxWidth(), enabled = who.isNotBlank() && st.rules.size < Limits.MAX_RULES) {
            people.firstOrNull { it.name == who }?.let { preview = Rule(java.util.UUID.randomUUID().toString().take(8), it.id, word.trim(), if (act == "Draft") RuleAction.Draft else RuleAction.TellMe) }
        }
    }
    preview?.let { r ->
        AlertDialog(onDismissRequest = { preview = null }, containerColor = C.surface, title = { Text("DRAFT RULE, NOT ACTIVE", style = T.label, color = C.amber) },
            text = { Text("When $who writes ${if (r.keyword.isBlank()) "anything" else "about \"${r.keyword}\""}, ${if (r.action == RuleAction.Draft) "draft a reply" else "tell me"}.\nAccess: no sending.\nNo past messages to test. The first match will ask you.", style = T.small, color = C.text2) },
            confirmButton = { TextAction("Add rule", C.accentText) { edit { s -> s.copy(rules = s.rules + r) }; preview = null; word = "" } },
            dismissButton = { TextAction("Discard", C.text2) { preview = null } })
    }
}
