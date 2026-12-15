package app.caboose.messages

import androidx.compose.foundation.layout.*
import app.caboose.ui.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.caboose.ui.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.UUID

/** The message that led to adding someone, so that their page can draft a reply to it at once. Gone with the process. */
internal object JustAdded { var id = ""; var key = "" }

private const val ASK_MS = 3_600_000L
/** The shade tells the app of a message but not of one that went away, so the open page reads who wrote this often. */
private const val WRITERS_LOOK_MS = 2_000L

/** Who to add: people whose message is in the shade now, the next person who writes, or a name typed by hand. */
@Composable
internal fun AddPage(st: MsgState, granted: Boolean, edit: Edit, open: (String) -> Unit) {
    var found by remember { mutableStateOf<List<Writer>?>(null) }
    var looked by remember { mutableStateOf(false) }
    // Read while this page is open and at no other time.
    LaunchedEffect(granted) { while (granted) { found = MessageListener.writers(); looked = true; delay(WRITERS_LOOK_MS) } }
    val now = System.currentTimeMillis()
    var note by remember { mutableStateOf("") }
    fun add(c: Contact, key: String = "") {
        val id = Writers.same(st.contacts, c)?.id ?: c.id
        JustAdded.id = id; JustAdded.key = key
        edit { it.copy(contacts = Writers.add(it.contacts, c), askUntil = 0) }; open(id)
    }
    val pick = contactPicker({ note = it }) { name, _ -> add(Contact(UUID.randomUUID().toString().take(8), name, apps = if (Apps.readsSms) MsgApp.entries.toSet() else setOf(MsgApp.WhatsApp))) }

    PrimaryButton("Pick from contacts", Modifier.fillMaxWidth().padding(top = 16.dp)) { note = ""; pick() }
    Note("Caboose gets that one contact and no other.")
    if (note.isNotBlank()) Note(note)

    Group("In your notifications now") {
        val offer = Writers.offer(found.orEmpty(), st.contacts)
        offer.forEach { w -> Line(w.name, "${Say.app(w.app)}${if (w.group) " group" else ""}, ${Writers.ago(now, w.at)}") { add(w.contact(), w.key) } }
        if (offer.isEmpty()) Note(when {
            !granted -> "Turn on access to notifications first."
            !looked -> "Looking."
            found == null -> "Android has not connected Caboose to your notifications yet. Wait a moment."
            else -> "No message from someone new. When one comes in, the name shows here."
        })
        Hidden.today(if (st.hiddenDay == MsgStore.day(now)) st.hidden else 0, "message")?.let { Note("$it If the number has no name, save it as a contact.") }
    }
    Group("When the next message comes") {
        if (st.askUntil > now) {
            Note("Caboose asks in a notification when someone new writes, until ${SimpleDateFormat("H:mm", LocalLocale.current.platformLocale).format(Date(st.askUntil))}.")
            OutlineButton("Stop asking", Modifier.fillMaxWidth()) { edit { it.copy(askUntil = 0) } }
        } else {
            Note("Get a notification with the name of whoever writes next, and an Add button.")
            OutlineButton("Ask me for 1 hour", Modifier.fillMaxWidth(), enabled = granted) { edit { it.copy(askUntil = System.currentTimeMillis() + ASK_MS) } }
        }
    }
    var name by rememberSaveable { mutableStateOf("") }
    var app by rememberSaveable { mutableStateOf("WhatsApp") }
    var group by rememberSaveable { mutableStateOf(false) }
    Group("Type a name") {
        Note("Exactly as the notification shows it.")
        Field(name, if (Hidden.here) "Name" else "Name or number") { name = it }
        NumberWarning(name)
        if (Apps.readsSms) Segmented(listOf("WhatsApp", "SMS"), app, Modifier.padding(top = 8.dp)) { app = it }
        SwitchRow("This is a group", group) { group = it }
        OutlineButton(if (Hidden.warns(name)) "Add anyway" else "Add", Modifier.fillMaxWidth(), enabled = name.isNotBlank()) {
            add(Contact(UUID.randomUUID().toString().take(8), name.trim(), apps = setOf(if (app == "SMS") MsgApp.Sms else MsgApp.WhatsApp), group = group))
        }
    }
}

/** Said before a number is saved as a name, because such a person would never be noticed. */
@Composable
internal fun NumberWarning(name: String) {
    if (!Hidden.warns(name)) return
    val ctx = LocalContext.current
    Text(Hidden.NUMBER, style = T.small, color = C.accentText, modifier = Modifier.padding(vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite })
    OutlineButton("Save as a contact", Modifier.fillMaxWidth().padding(bottom = 8.dp)) { saveContact(ctx, name) }
}

@Composable
internal fun PersonPage(c: Contact, st: MsgState, edit: Edit, done: () -> Unit) {
    val scope = rememberCoroutineScope()
    var asked by remember(c.id) { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    fun set(f: (Contact) -> Contact) = edit { s -> s.copy(contacts = s.contacts.map { if (it.id == c.id) f(it) else it }) }

    Note(c.apps.joinToString(" and ", transform = Say::app) + if (c.group) " group" else "", Modifier.padding(top = 8.dp))
    if (c.group) Note("Groups get no drafts and nothing is ever sent to them. Caboose only tells you when a message there looks private.")
    else {
        if (asked) Note("On its way. The draft comes as a notification.")
        else if (JustAdded.id == c.id && JustAdded.key.isNotEmpty()) {
            PrimaryButton("Draft a reply to the last message", Modifier.fillMaxWidth().padding(vertical = 8.dp)) { asked = true; val k = JustAdded.key; JustAdded.key = ""; scope.launch { MessageListener.again(k) } }
        }
        val ruled = Rules.hasAny(st.rules, c.id)
        SwitchRow("Draft replies", c.draft, if (ruled) "Your rules for ${c.name} decide instead." else if (c.draft) "Every message that needs a reply gets a draft. You press Send." else "No drafts for ${c.name}.") { v -> set { it.copy(draft = v) } }
        Group("How it should sound") {
            var style by remember(c.id) { mutableStateOf(c.style) }
            Field(style, "Short and friendly, no emoji", singleLine = false, label = "How to write") { t -> style = t.take(Limits.STYLE_MAX); set { it.copy(style = style) } }
            Note("In your own words. Leave it empty for short and plain.")
        }
        Auto(c) { f -> set { it.copy(auto = f(it.auto)) } }
    }
    Group("Remove") {
        OutlineButton("Remove ${c.name}", Modifier.fillMaxWidth().padding(top = 4.dp), C.accentText) { removing = true }
    }
    if (removing) AlertDialog(onDismissRequest = { removing = false }, containerColor = C.surface, title = { Text("Remove ${c.name}?", style = T.bold, color = C.text) },
        text = { Text("Caboose stops reading their messages. Their rules go too.", style = T.small, color = C.text2) },
        confirmButton = { TextAction("Remove", C.accentText) { removing = false; done(); edit { s -> s.copy(contacts = s.contacts.filter { it.id != c.id }, rules = s.rules.filter { it.contactId != c.id }) } } },
        dismissButton = { TextAction("Cancel", C.text2) { removing = false } })
}

@Composable
private fun Auto(c: Contact, set: ((AutoSend) -> AutoSend) -> Unit) = Group("Send without asking") {
    if (MsgApp.WhatsApp !in c.apps) { Note("Not for SMS yet. You press Send on each draft."); return@Group }
    if (MsgApp.Sms in c.apps) Note("For WhatsApp only. An SMS always waits for you.")
    val a = c.auto
    val now = System.currentTimeMillis()
    var what by remember(c.id) { mutableStateOf(a.instruction) }
    var gate by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val exact = canExact()
    val used = MsgStore.get(ctx).counters(c.id, now, emptyList(), false).contactToday
    Note("First say what Caboose may answer by itself. Anything else still waits for you.")
    Field(what, "Confirm pickup times and say thanks. Nothing about money.", singleLine = false, label = "What to answer") { t -> what = t.take(Limits.INSTRUCTION_MAX); set { it.copy(instruction = what, on = it.on && what.isNotBlank()) } }
    SwitchRow("Send by itself", a.on, when {
        what.isBlank() -> "Fill in the line above first."
        !a.on -> "Off. You press Send."
        !exact -> "Not working yet. Allow alarms first."
        a.pausedDay == MsgStore.day(now) -> "Stopped for today because you undid two in a row. It goes on tomorrow."
        used >= a.dailyCap -> "Done for today, with $used sent. New drafts wait for you until tomorrow."
        now - a.enabledAt < Limits.COOLING_MS -> "Starts ${SimpleDateFormat("EEEE H:mm", LocalLocale.current.platformLocale).format(Date(a.enabledAt + Limits.COOLING_MS))}. Until then you get drafts."
        else -> "On. " + Say.limits(a)
    }) { v -> if (!v) set { it.copy(on = false, enabledAt = 0) } else if (what.isNotBlank()) gate = true }
    if (a.on && !exact) {
        Note("Caboose sends when the time to undo is over. Android has to allow it to keep that time. Until then every draft waits for you.")
        PrimaryButton("Allow alarms", Modifier.fillMaxWidth().padding(bottom = 8.dp)) { openAlarms(ctx) }
    }
    if (a.on) {
        Note("Most replies in a day")
        Segmented(listOf("1", "3", "5", "10"), a.dailyCap.toString()) { o -> set { it.copy(dailyCap = o.toInt()) } }
        Note("Time to undo")
        Segmented(listOf("10 s", "30 s", "2 min", "10 min"), when (a.undoSecs) { 10 -> "10 s"; 120 -> "2 min"; 600 -> "10 min"; else -> "30 s" }) { o -> set { it.copy(undoSecs = when (o) { "10 s" -> 10; "2 min" -> 120; "10 min" -> 600; else -> 30 }) } }
        SwitchRow("Quiet at night", a.quiet != null, "From 22:00 to 07:00 a reply waits for you.") { v -> set { it.copy(quiet = if (v) Quiet() else null) } }
        Note("It needs a model for quick decisions, see Settings, then Models. Without one every draft waits for you. A message that looks private is never answered by itself.")
    }
    if (gate) AlertDialog(onDismissRequest = { gate = false }, containerColor = C.surface, title = { Text("Let Caboose answer ${c.name}?", style = T.bold, color = C.text) },
        text = { Text("For the first 24 hours you still get drafts. After that it sends by itself when the message fits what you wrote. ${Say.limits(a)} You can turn it off at any time.", style = T.small, color = C.text2) },
        confirmButton = { TextAction("Turn on", C.accentText) { set { it.copy(on = true, instruction = what, enabledAt = System.currentTimeMillis(), pausedDay = "") }; gate = false } },
        dismissButton = { TextAction("Not now", C.text2) { gate = false } })
}

// ----- rules -----

@Composable
internal fun RuleList(st: MsgState, edit: Edit, add: () -> Unit) {
    val people = Apps.readable(st.contacts).filter { !it.group }
    var deleting by remember { mutableStateOf<Rule?>(null) }
    if (st.rules.isEmpty()) Note("A rule narrows it down: drafts only when a message holds a word, or a notice without a draft.")
    st.rules.forEach { r ->
        val c = people.firstOrNull { it.id == r.contactId } ?: return@forEach
        SwitchRow(Say.rule(c.name, r.keyword, r.action), !r.paused) { v -> edit { s -> s.copy(rules = s.rules.map { if (it.id == r.id) it.copy(paused = !v) else it }) } }
        TextAction("Delete this rule", C.text2) { deleting = r }
    }
    if (st.rules.size < Limits.MAX_RULES) OutlineButton("Add a rule", Modifier.fillMaxWidth().padding(top = 4.dp), onClick = add) else Note("${Limits.MAX_RULES} rules is the most.")
    deleting?.let { r ->
        AlertDialog(onDismissRequest = { deleting = null }, containerColor = C.surface, title = { Text("Delete this rule?", style = T.bold, color = C.text) },
            text = { Text(Say.rule(people.firstOrNull { it.id == r.contactId }?.name.orEmpty(), r.keyword, r.action) + ".", style = T.small, color = C.text2) },
            confirmButton = { TextAction("Delete", C.accentText) { edit { s -> s.copy(rules = s.rules.filter { it.id != r.id }) }; deleting = null } },
            dismissButton = { TextAction("Cancel", C.text2) { deleting = null } })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RulePage(st: MsgState, edit: Edit, done: () -> Unit) {
    val people = Apps.readable(st.contacts).filter { !it.group }
    var who by rememberSaveable { mutableStateOf(people.singleOrNull()?.id.orEmpty()) }
    var word by rememberSaveable { mutableStateOf("") }
    var act by rememberSaveable { mutableStateOf("Draft a reply") }
    val action = if (act == "Draft a reply") RuleAction.Draft else RuleAction.TellMe
    Group("When") { FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) { people.forEach { p -> Chip(p.name, who == p.id) { who = p.id } } } }
    Group("Writes about") { Field(word, "A word, or empty for anything", Modifier.padding(top = 4.dp), label = "Writes about") { word = it } }
    Group("Then") { Segmented(listOf("Draft a reply", "Only tell me"), act, Modifier.padding(top = 4.dp)) { act = it } }
    val c = people.firstOrNull { it.id == who }
    Spacer(Modifier.height(20.dp))
    if (c != null) {
        Text(Say.rule(c.name, word, action) + ".", style = T.bold, color = C.text)
        Note("Once ${c.name} has a rule, messages that fit no rule get no draft. A rule never sends.")
    }
    PrimaryButton("Add rule", Modifier.fillMaxWidth().padding(top = 8.dp), enabled = c != null) {
        edit { s -> s.copy(rules = s.rules + Rule(UUID.randomUUID().toString().take(8), who, word.trim(), action)) }; done()
    }
}
