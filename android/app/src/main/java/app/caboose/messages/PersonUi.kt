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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.UUID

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
    fun add(c: Contact) {
        val id = Writers.same(st.contacts, c)?.id ?: c.id
        edit { it.copy(contacts = Writers.add(it.contacts, c), askUntil = 0) }; open(id)
    }
    val pick = contactPicker({ note = it }) { name, _ -> add(Contact(UUID.randomUUID().toString().take(8), name, apps = if (Apps.readsSms) MsgApp.entries.toSet() else setOf(MsgApp.WhatsApp))) }

    PrimaryButton("Pick from contacts", Modifier.fillMaxWidth().padding(top = 16.dp)) { note = ""; pick() }
    Note("Caboose gets that one contact and no other.")
    if (note.isNotBlank()) Note(note)

    Group("In your notifications now") {
        val offer = Writers.offer(found.orEmpty(), st.contacts)
        offer.forEach { w -> Line(w.name, "${Say.app(w.app)}${if (w.group) " group" else ""}, ${Writers.ago(now, w.at)}") { add(w.contact()) } }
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
    OutlineButton("Save as a contact", Modifier.fillMaxWidth().padding(bottom = 8.dp)) { if (!saveContact(ctx, name)) app.caboose.share.ShareFiles.tell(ctx, app.caboose.share.ShareFiles.NO_APP) }
}

@Composable
internal fun PersonPage(c: Contact, edit: Edit, done: () -> Unit) {
    var removing by remember { mutableStateOf(false) }
    fun set(f: (Contact) -> Contact) = edit { s -> s.copy(contacts = s.contacts.map { if (it.id == c.id) f(it) else it }) }

    Note(c.apps.joinToString(" and ", transform = Say::app) + if (c.group) " group" else "", Modifier.padding(top = 8.dp))
    Note("Caboose stays quiet when messages arrive here. Nothing is sent without you.")
    Group("How it should sound") {
        var style by remember(c.id) { mutableStateOf(c.style) }
        Field(style, "Short and friendly, no emoji", singleLine = false, label = "How to write") { t -> style = t.take(Limits.STYLE_MAX); set { it.copy(style = style) } }
        Note("In your own words. Leave it empty for short and plain.")
    }
    Group("Remove") {
        OutlineButton("Remove ${c.name}", Modifier.fillMaxWidth().padding(top = 4.dp), C.accentText) { removing = true }
    }
    if (removing) AlertDialog(onDismissRequest = { removing = false }, containerColor = C.surface, title = { Text("Remove ${c.name}?", style = T.bold, color = C.text) },
        text = { Text("Caboose stops reading their messages.", style = T.small, color = C.text2) },
        confirmButton = { TextAction("Remove", C.accentText) { removing = false; done(); edit { s -> s.copy(contacts = s.contacts.filter { it.id != c.id }) } } },
        dismissButton = { TextAction("Cancel", C.text2) { removing = false } })
}
