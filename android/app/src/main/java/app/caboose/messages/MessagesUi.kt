package app.caboose.messages

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as Sys
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import app.caboose.ui.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.calls.CallLane
import app.caboose.data.Prefs
import app.caboose.ui.*
import app.caboose.work.Scheduler
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The store, the drafts and the grant tell nobody when they change, so the open page reads them again this often. */
private const val MESSAGES_LOOK_MS = 1_500L

fun listenerGranted(ctx: Context) = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

/** False in a build that does not declare the notification listener, where reply help could only fail. */
fun canListen(ctx: Context): Boolean =
    runCatching { ctx.packageManager.getServiceInfo(ComponentName(ctx, MessageListener::class.java), 0) }.isSuccess
fun messagesState(ctx: Context): String {
    val st = MsgStore.get(ctx).state()
    return when { !st.on -> "Off"; !listenerGranted(ctx) -> "Needs access"; st.pausedUntil > System.currentTimeMillis() -> "Paused"; Apps.readable(st.contacts).isEmpty() -> "No one added"; else -> "On" }
}

fun openMessages(ctx: Context) = ctx.startActivity(Intent(ctx, MessagesActivity::class.java))

/** Caboose's own page in system settings where Android has one, else the list of apps. */
internal fun openAccess(ctx: Context) {
    val own = Intent(Sys.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Sys.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(ctx, MessageListener::class.java).flattenToString())
    val ok = Build.VERSION.SDK_INT >= 30 && runCatching { ctx.startActivity(own) }.isSuccess
    if (!ok) runCatching { ctx.startActivity(Intent(Sys.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
}

/** Android's page with the switch for exact alarms, for this app. Used by Calls. */
internal fun openAlarms(ctx: Context) { if (Build.VERSION.SDK_INT >= 31) runCatching { ctx.startActivity(Intent(Sys.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${ctx.packageName}"))) } }

/** Whether Caboose may act at a set time. Read again after coming back from that page. Used by Calls. */
@Composable
internal fun canExact(): Boolean {
    val ctx = LocalContext.current
    var ok by remember { mutableStateOf(Scheduler.canExact(ctx)) }
    LifecycleResumeEffect(Unit) { ok = Scheduler.canExact(ctx); onPauseOrDispose { } }
    return ok
}

/** The Settings entry, on a wide screen where the section draws itself beside the list. */
@Composable
fun MessagesEntry() {
    val ctx = LocalContext.current
    Line("Reply help", messagesState(ctx)) { openMessages(ctx) }
}

class MessagesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val startPage = if (app.caboose.BuildConfig.DEBUG) intent?.getStringExtra("seed_page").orEmpty() else ""
        setContent {
            val s by Prefs.get(this).flow.collectAsStateWithLifecycle()
            CabooseTheme(s.theme) { MessagesScreen(startPage) { finish() } }
        }
    }
}

// ----- parts every page is made of -----

@Composable
internal fun Group(title: String, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().padding(top = 24.dp)) { Section(title, Modifier.padding(bottom = 4.dp)); content() }

@Composable
internal fun Note(text: String, modifier: Modifier = Modifier) = Text(text, style = T.small, color = C.text2, modifier = modifier.padding(vertical = 6.dp))

/** A row that leads somewhere, as in the Settings list, with what is set now under its name. */
@Composable
internal fun Line(title: String, sub: String = "", onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).focusRing(CardShape).clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TitleAndDetail(title, sub, Modifier.weight(1f))
        Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp))
    }

/** One thing that happened. A screen reader hears it as one. */
@Composable
internal fun HistoryRow(title: String, what: String, time: String, lamp: Color) =
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 6.dp).semantics(mergeDescendants = true) { }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Lamp(lamp)
        Column(Modifier.weight(1f)) { Text(title, style = T.body, color = C.text); Text(what, style = T.small, color = C.text2) }
        Text(time, style = T.small, color = C.text2)
    }

internal typealias Edit = ((MsgState) -> MsgState) -> Unit

/** The pages of this screen. A person is named by its id behind the colon. */
private object Page { const val HOME = ""; const val ADD = "add"; const val HISTORY = "history"; const val PRIVACY = "privacy"; const val PERSON = "person:"; const val CHAT = "chat:" }

@Composable
fun MessagesScreen(initialPage: String = "", onBack: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { MsgStore.get(ctx) }
    val chats = remember { ChatStore.get(ctx) }
    var st by remember { mutableStateOf(store.state()) }
    var log by remember { mutableStateOf(store.log()) }
    var granted by remember { mutableStateOf(listenerGranted(ctx)) }
    var waiting by remember { mutableStateOf(emptyList<Pending>()) }
    var kept by remember { mutableStateOf(chats.data()) }
    fun edit(f: (MsgState) -> MsgState) { store.update(f); st = store.state() }
    fun reread() { kept = chats.data(); log = store.log(); st = store.state() }
    LaunchedEffect(Unit) { while (true) { granted = listenerGranted(ctx); st = store.state(); log = store.log(); waiting = Drafts.waiting(); kept = chats.data(); delay(MESSAGES_LOOK_MS) } }
    var page by rememberSaveable { mutableStateOf(initialPage.ifBlank { Page.HOME }) }
    var step by rememberSaveable { mutableIntStateOf(0) }
    val person = if (page.startsWith(Page.PERSON)) Apps.readable(st.contacts).firstOrNull { it.id == page.removePrefix(Page.PERSON) } else null
    val chatTarget = parseChatPage(page, Apps.readable(st.contacts))
    val pageName = when {
        !st.consented -> "Reply help"
        person != null -> person.name
        chatTarget != null -> chatTarget.first.name
        page == Page.ADD -> "Add a chat"
        page == Page.HISTORY -> "History"
        page == Page.PRIVACY -> "What it reads"
        else -> if (Apps.readsSms) "WhatsApp and SMS" else "WhatsApp"
    }
    val back: () -> Unit = { if (!st.consented) { if (step > 0) step-- else onBack() } else if (page != Page.HOME) page = Page.HOME else onBack() }
    BackHandler(page != Page.HOME || (!st.consented && step > 0)) { back() }

    Column(Modifier.fillMaxSize().background(C.bg).navigationBarsPadding().imePadding()) {
        ScreenBar(pageName, leading = { IconBtn(Ic.Back, "Back", onClick = back) })
        // A new page starts at its top.
        key(page, step) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
                when {
                    !st.consented -> Onboarding(step, granted, { step = it }, back) { edit { it.copy(consented = true, on = true) }; page = Page.ADD }
                    person != null -> PersonPage(person, ::edit) { page = Page.HOME }
                    chatTarget != null -> ChatPage(chatTarget.first, chatTarget.second, kept, { kept = it }, { page = Page.PERSON + chatTarget.first.id }, page.substringAfterLast(':').let { if (it == "summarise" || it == "draft") it else "" }) { page = Page.HOME }
                    page == Page.ADD -> AddPage(st, granted, ::edit) { page = Page.PERSON + it }
                    page == Page.HISTORY -> HistoryPage(st, log, store, ::edit) { log = store.log() }
                    page == Page.PRIVACY -> { Sees(); Note("You can turn access off at any time, here or in system settings."); OutlineButton("Open system settings", Modifier.fillMaxWidth()) { openAccess(ctx) } }
                    else -> Home(st, log, granted, waiting, kept, ::edit, ::reread) { page = it }
                }
            }
        }
    }
}

/** A chat page is named by contact id and app behind the prefix. */
internal fun parseChatPage(page: String, contacts: List<Contact>): Pair<Contact, MsgApp>? {
    if (!page.startsWith(Page.CHAT)) return null
    val parts = page.removePrefix(Page.CHAT).split(':')
    val c = contacts.firstOrNull { it.id == parts.getOrNull(0) } ?: return null
    val app = MsgApp.entries.firstOrNull { it.name == parts.getOrNull(1) } ?: c.apps.firstOrNull() ?: return null
    return c to app
}

@Composable
private fun Home(st: MsgState, log: List<LogEntry>, granted: Boolean, waiting: List<Pending>, kept: ChatData, edit: Edit, reread: () -> Unit, go: (String) -> Unit) {
    val ctx = LocalContext.current
    val now = System.currentTimeMillis()
    val people = Apps.readable(st.contacts)
    val paused = st.pausedUntil > now
    var pausing by remember { mutableStateOf(false) }
    val chats = remember(kept, people) { ChatKeep.summaries(kept, people, now) }

    Spacer(Modifier.height(8.dp))
    SwitchRow("Reply help", st.on, when {
        !st.on -> "Off. Caboose is not reading messages."
        !granted -> "Caboose has no access to notifications."
        paused -> "Paused until ${at(st.pausedUntil, now)}."
        people.isEmpty() -> "On, but no one is added yet. Caboose reads nothing."
        else -> "Quietly watching ${if (people.size == 1) people.single().name else "${people.size} chats"}. No notifications on arrival."
    }) { v -> edit { it.copy(on = v, pausedUntil = 0) } }
    if (st.on && !granted) PrimaryButton("Turn on access", Modifier.fillMaxWidth().padding(top = 4.dp)) { openAccess(ctx) }
    if (st.on && granted) {
        if (paused) OutlineButton("Resume now", Modifier.fillMaxWidth().padding(top = 4.dp)) { edit { it.copy(pausedUntil = 0) } }
        else if (people.isNotEmpty()) Line("Pause", "Stop reading for a while") { pausing = true }
    }

    Group("Chats") {
        if (chats.isEmpty()) Note("Pick someone who wrote to you. Caboose keeps only the chats on this list.")
        chats.forEach { s ->
            key(s.contact.id, s.app.name) {
                ChatRow(s, now,
                    onOpen = { go(Page.CHAT + s.contact.id + ":" + s.app.name) },
                    onSummarise = { go(Page.CHAT + s.contact.id + ":" + s.app.name + ":summarise") },
                    onDraft = { go(Page.CHAT + s.contact.id + ":" + s.app.name + ":draft") },
                )
            }
        }
        Hidden.today(if (st.hiddenDay == MsgStore.day(now)) st.hidden else 0, "message")?.let { Note("$it It does so with numbers that are not in your contacts and with codes.") }
        if (chats.isEmpty()) PrimaryButton("Add a chat", Modifier.fillMaxWidth().padding(top = 4.dp)) { go(Page.ADD) } else OutlineButton("Add a chat", Modifier.fillMaxWidth().padding(top = 4.dp)) { go(Page.ADD) }
        if (chats.isNotEmpty()) Note("Caboose keeps what ${if (Apps.readsSms) "WhatsApp and SMS" else "WhatsApp"} shows in its notifications for these chats, on this phone, for 7 days. It posts nothing of its own.")
    }
    if (waiting.isNotEmpty()) Group("Waiting for you") { waiting.forEach { key(it.id) { Waiting(it) } } }
    Group("More") {
        val day = MsgStore.get(ctx).today(now)
        Line("History", Say.today(log.filter { MsgStore.get(ctx).today(it.at) == day })) { go(Page.HISTORY) }
        Line("What it reads", "And what it never sees") { go(Page.PRIVACY) }
    }

    if (pausing) AlertDialog(onDismissRequest = { pausing = false }, containerColor = C.surface, title = { Text("Pause", style = T.bold, color = C.text) },
        text = {
            Column {
                fun until(t: Long) { edit { it.copy(pausedUntil = t) }; pausing = false }
                Line("For 1 hour") { until(System.currentTimeMillis() + 3_600_000L) }
                Line("Until tomorrow at 7:00") { until(Pause.tomorrow(System.currentTimeMillis())) }
            }
        },
        confirmButton = { TextAction("Cancel", C.text2) { pausing = false } })
}

private fun at(t: Long, now: Long): String = SimpleDateFormat(if (t - now < 12 * 3_600_000L) "H:mm" else "EEEE H:mm", Locale.getDefault()).format(Date(t))

/** A draft that can still be answered from here. The buttons do what the ones in the notification do. */
@Composable
private fun Waiting(p: Pending) {
    val ctx = LocalContext.current
    var editing by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf(p.draft) }
    Panel(Modifier.padding(top = 8.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text("Reply to ${p.contact.name}", style = T.bold, color = C.text)
            if (p.incoming.isNotBlank()) Text(p.incoming.take(300), style = T.small, color = C.text2, modifier = Modifier.padding(top = 4.dp))
            if (editing) Box(Modifier.padding(top = 8.dp)) { Field(text, "Your reply", singleLine = false) { text = it.take(Limits.MAX_DRAFT) } }
            else Text(p.draft, style = T.body, color = C.text, modifier = Modifier.padding(top = 8.dp))
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextAction("Send") { MsgNotif.press(ctx, p, if (editing) MsgNotif.A_EDIT else MsgNotif.A_SEND, text) }
                if (!editing) TextAction("Edit", C.text) { editing = true }
                TextAction("Dismiss", C.text2) { MsgNotif.press(ctx, p, MsgNotif.A_DISMISS) }
            }
        }
    }
}

// ----- consent -----

@Composable
private fun Onboarding(step: Int, granted: Boolean, go: (Int) -> Unit, cancel: () -> Unit, finish: () -> Unit) {
    val ctx = LocalContext.current
    Spacer(Modifier.height(24.dp))
    Stencil("Step ${step + 1} of 3")
    Spacer(Modifier.height(8.dp))
    Display(when (step) { 0 -> "You send, not Caboose"; 1 -> "Only people you add"; else -> "Turn on access" }, 34)
    Spacer(Modifier.height(12.dp))
    when (step) {
        0 -> {
            Text("Caboose stays quiet when messages arrive. It posts no notification of its own and sends nothing without you.", style = T.body, color = C.text)
            Note("You press Send on every reply. Message text goes to your server and nowhere else.")
        }
        1 -> {
            Text("Android has one switch for all notifications. Caboose looks only at the people you add and drops the rest.", style = T.body, color = C.text)
            Sees()
        }
        else -> {
            Text("Android will warn that Caboose can read all notifications. That is true. Nothing is read until you add a person.", style = T.body, color = C.text)
            Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Lamp(if (granted) C.green else C.amber); Text(if (granted) "Access is on" else "Access is off", style = T.bold, color = C.text)
            }
            if (!granted) Note("Press the button, then turn on the switch for Caboose and come back.")
        }
    }
    Spacer(Modifier.height(16.dp))
    when {
        step < 2 -> PrimaryButton("Continue", Modifier.fillMaxWidth()) { go(step + 1) }
        granted -> PrimaryButton("Add the first person", Modifier.fillMaxWidth(), onClick = finish)
        else -> {
            PrimaryButton("Open system settings", Modifier.fillMaxWidth()) { openAccess(ctx) }
            Group("Is the switch grey?") {
                Note("Android locks it for apps that did not come from a store. Open App info, press the three dots, then Allow restricted settings.")
                OutlineButton("App info", Modifier.fillMaxWidth()) { ctx.startActivity(Intent(Sys.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }
            }
        }
    }
    TextAction(if (step == 0) "Not now" else "Back", C.text2, cancel)
}

/** What the feature reads and what it cannot, said the same way before and after it is turned on. */
@Composable
private fun Sees() {
    Group("Caboose sees") {
        Note("Messages from ${if (Apps.readsSms) "WhatsApp and SMS" else "WhatsApp"} as the notification shows them: the name, the text, the time, and that a photo or voice note came. It keeps them sealed on this phone for 7 days, for the chats you added.")
    }
    Group("Caboose does not see") {
        Note("Photos or voice notes themselves, older messages that never made a notification, or your contacts.")
        Note("Messages that never made a notification.")
        Note("Other apps. Their notifications are dropped on arrival.")
        Note(if (CallLane.available) "Calls, unless you turn on Calls." else "Calls.")
    }
    Group("Codes") {
        Note("A code or a password from a message never goes into a draft.")
        if (Hidden.here) Note("Android itself hides messages with codes, and messages from numbers that are not in your contacts.")
    }
}

// ----- history -----

@Composable
private fun HistoryPage(st: MsgState, log: List<LogEntry>, store: MsgStore, edit: Edit, changed: () -> Unit) {
    val now = System.currentTimeMillis()
    var ask by remember { mutableStateOf(false) }
    Note("Who wrote and what happened. Message text and drafts are never in this history.", Modifier.padding(top = 8.dp))
    val day = remember { SimpleDateFormat("EEEE d MMMM", Locale.getDefault()) }
    val time = remember { SimpleDateFormat("H:mm", Locale.getDefault()) }
    if (log.isEmpty()) Text("Nothing yet.", style = T.body, color = C.text, modifier = Modifier.padding(vertical = 12.dp))
    Say.history(log).take(60).groupBy { day.format(Date(it.at)) }.forEach { (d, rows) ->
        Group(d) {
            rows.forEach { e ->
                HistoryRow("${e.contact}, ${Say.app(e.app)}", Say.event(e), time.format(Date(e.at)),
                    when (e.event) { Event.Read -> C.edge; Event.Drafted, Event.Expired, Event.Cancelled, Event.Dismissed -> C.amber; Event.SentByYou -> C.green; else -> C.accent })
            }
        }
    }
    Group("Keep history for") {
        Segmented(listOf("7 days", "30 days", "90 days"), "${st.retentionDays} days", Modifier.padding(vertical = 4.dp)) { o -> edit { it.copy(retentionDays = o.substringBefore(' ').toInt()) }; store.prune(now); changed() }
        val ignored = if (st.ignoredDay == store.today(now)) st.ignored else 0
        Note("Ignored today: ${if (ignored == 1) "1 notification" else "$ignored notifications"} from people not on your list. Only this number is kept.")
        Note("Reply help is not part of a backup.")
        if (log.isNotEmpty()) OutlineButton("Clear history", Modifier.fillMaxWidth().padding(top = 4.dp)) { ask = true }
    }
    if (ask) AlertDialog(onDismissRequest = { ask = false }, containerColor = C.surface, title = { Text("Clear ${if (log.size == 1) "1 entry" else "${log.size} entries"}?", style = T.bold, color = C.text) },
        text = { Text("This cannot be undone.", style = T.small, color = C.text2) },
        confirmButton = { TextAction("Clear history", C.accentText) { store.clearLog(); changed(); ask = false } },
        dismissButton = { TextAction("Cancel", C.text2) { ask = false } })
}
