package app.caboose.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.AppLock
import app.caboose.folders.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale

/** Where the person is inside Your people, and the sheet that is open there. It outlives a turn of the phone. */
internal class PeopleNav(path: MutableState<String>, private val open: MutableState<String>, private val words: MutableState<String>, private val note: MutableState<String>) : PageNav(path) {
    /** The person whose page shows, 0 on the list. */
    val person get() = path.split('/').lastOrNull { it.startsWith("person:") }?.substringAfter(':')?.toLongOrNull() ?: 0L
    /** The person whose private notes show, 0 for none. */
    val private get() = if (at.startsWith("private:")) person else 0L
    /** What is typed as a private note. It is still there after the lock shut over it. */
    var typed by note
    /** What the sheet is for, as "next:12". Blank for none. */
    var sheet by open
    var find by words
    /** Somebody who was just added. Their page opens once the folder has them. */
    var added by mutableLongStateOf(0L)
}

@Composable
internal fun rememberPeopleNav(id: Long): PeopleNav {
    val path = rememberSaveable(id) { mutableStateOf("") }; val open = rememberSaveable(id) { mutableStateOf("") }; val words = rememberSaveable(id) { mutableStateOf("") }; val note = rememberSaveable(id) { mutableStateOf("") }
    return remember(id) { PeopleNav(path, open, words, note) }
}

/** The entry whose page a row of Your turn ("person:12"), a card ("private:12") or a notice ("e12") opens. */
internal fun personAt(at: String): Long? = (if (at.startsWith("person:") || at.startsWith("private:")) at.substringAfter(':') else if (at.startsWith("e")) at.drop(1) else "").toLongOrNull()

/** Your people as its page draws it. */
internal class PeopleView(val f: Folder, val book: People.Book, val nav: PeopleNav, private val ctx: Context, private val scope: CoroutineScope, private val snack: SnackbarHostState) {
    val closed get() = f.state != Folder.KEPT
    val person get() = nav.person.takeIf { it != 0L }?.let(book::person)
    /** The words in the bar. */
    val title get() = when { nav.at == "away" -> "Put away"; nav.at.startsWith("done:") -> "Done"; nav.private > 0 && person != null -> "Private, ${person?.let(book::short)}"; else -> person?.name ?: f.shown }

    /** Keeps what [word] writes, and says [said] with Undo. */
    fun keep(said: String, then: (FolderWork.Was) -> Unit = {}, word: suspend (PeopleWork) -> FolderWork.Was?) { scope.launch {
        val was = withContext(Dispatchers.IO) { word(PeopleWork(FolderDesk.work(ctx))) } ?: return@launch
        then(was)
        if (snack.offerUndo(ctx, said)) withContext(Dispatchers.IO) { PeopleWork(FolderDesk.work(ctx)).undo(f.id, was) }
    } }
    fun say(words: String) { scope.launch { snack.showSnackbar(words) } }
    /** Opens the contacts of the phone, set by the page. */
    var contacts: () -> Unit = {}
    /** Puts in whom the person picked from the contacts or the calendar. One alone opens their page. */
    fun take(l: List<PeopleTake.Found>) {
        val new = PeopleTake.fresh(l, book)
        if (new.isEmpty()) { l.firstOrNull()?.let { x -> say("${x.name} is here already."); book.has(x.name, x.birth)?.let { p -> nav.home(); if (p.away || book.person(p.id) != null) nav.go("person:${p.id}") } }; return }
        keep(PeopleTake.said(new), { was -> if (new.size == 1) nav.added = book.has(new[0].name, new[0].birth)?.let { book.of(it.id)?.id } ?: was.added.firstOrNull() ?: 0 }) { it.saveAll(f.id, PeopleTake.entries(new, book)) }
    }
    /** Remembers which birthdays of the calendar were left out. */
    fun leaveOut(keys: Set<String>) { if (keys.isNotEmpty()) FolderDesk.word(ctx, f.id) { w -> FolderCare(w).tell(f.id) { it.copy(leftOut = (it.leftOut + keys).distinct()) } } }
    fun takeOut(p: People.Person) = keep("Taken out: ${p.name}") { it.save(f.id, drop = p.all.map { e -> e.id }.toSet()) }

    /** What Add at the top offers here. With nobody on the list it goes to the form of a person at once. */
    fun ways(): Map<FolderAdd, () -> Unit> { val p = nav.person
        return if (p == 0L) mapOf(FolderAdd.PERSON to { nav.sheet = "new:0" }, FolderAdd.CONTACTS to { contacts() }, FolderAdd.BIRTHDAYS to { nav.sheet = "calendar" }, FolderAdd.DATE to { nav.sheet = "who:date" }, FolderAdd.NOTE to { nav.sheet = "who:note" })
        else mapOf(FolderAdd.NEXT to { nav.sheet = "next:$p" }, FolderAdd.OWE to { nav.sheet = "owe:$p" }, FolderAdd.CLOSE to { nav.sheet = "new:$p" }, FolderAdd.DATE to { nav.sheet = "date:$p" }, FolderAdd.ALLERGY to { nav.sheet = "allergy:$p" }, FolderAdd.LIKE to { nav.sheet = "like:$p" })
    }
    /** Whether something can be added here: on the list and on the page of a person who is not put away. */
    val adds get() = !closed && (nav.path.isEmpty() || nav.at.startsWith("person:") && person?.away == false)
    /** The menu of a person's page, null on the list. */
    fun menu(): List<MsgAction>? = person?.let { p -> if (closed) emptyList() else listOf(
        MsgAction("Change", note = "The name, who they are to you, the birthday", spoken = "Change ${p.name}") { nav.sheet = "edit:${p.id}" },
        if (p.away) MsgAction("Put back on the list") { keep("${p.name} is on the list again") { it.save(f.id, change = listOf(p.entry.copy(label = ""))) } }
        else MsgAction("Put away", note = "Off the list and out of your chats. The page stays") { keep("Put away ${p.name}") { it.save(f.id, change = listOf(p.entry.copy(label = People.AWAY))) } },
        MsgAction("Take ${p.name} out", note = "With all that is on this page", danger = true) { takeOut(p) }) }
}

/** The parts of Your people: the list, or the page of the person that is open. */
@Composable
internal fun PeopleBody(parts: List<RecipeParts.Part>, v: PeopleView) {
    val nav = v.nav; val book = v.book; val p = v.person
    // The page of somebody who was taken out has nothing left to show. An Undo brings them back on the list.
    LaunchedEffect(nav.person, p == null) { if (nav.person != 0L && book.person(nav.person) == null) nav.home() }
    LaunchedEffect(nav.added, book) { if (book.person(nav.added) != null) { nav.home(); nav.go("person:${nav.added}"); nav.added = 0 } }
    v.contacts = contactTaker(v)
    PeopleSheets(v)
    when {
        nav.at == "away" -> { LaunchedEffect(book.away.isEmpty()) { if (book.away.isEmpty()) nav.back() }
            Text("They are off the list, out of Coming up and out of your chats.", style = T.body, color = C.text2)
            Panel { book.away.forEachIndexed { i, x -> if (i > 0) Rule(); GoRow(x.name, x.role) { nav.go("person:${x.id}") } } } }
        p != null && nav.at.startsWith("done:") -> { LaunchedEffect(p.done.isEmpty()) { if (p.done.isEmpty()) nav.back() }
            Panel { p.done.forEachIndexed { i, e -> if (i > 0) Rule(); TickRow(v, People.Row(e.id, e.words, FolderCheck.date(e.value)?.let { "Ticked off ${FolderBill.day(it, app.caboose.agent.TripBuild.today())}" }.orEmpty()), true) } } }
        p != null && nav.private > 0 -> PrivatePage(p, v)
        p != null -> PersonPage(book.page(p), v)
        !finds(v) -> parts.forEach { part -> when (part) {
            RecipeParts.Empty -> FirstVisit(v)
            is RecipeParts.Coming -> Titled("Coming up") { Panel { PeopleRows(part.rows, nav) } }
            is RecipeParts.Everybody -> Everybody(part, v)
            else -> {}
        } }
    }
}

@Composable
private fun PeopleRows(rows: List<People.Row>, nav: PeopleNav) = rows.forEachIndexed { i, r -> if (i > 0) Rule(); GoRow(r.title, listOf(r.line, r.extra).filter { it.isNotEmpty() }.joinToString("\n") { days(it) }) { nav.go("person:${r.id}") } }

@Composable
private fun FirstVisit(v: PeopleView) = Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
    Text("Nobody here yet", style = headText(), color = C.text)
    Text("Keep what you want to remember about the people in your life: names of their children, birthdays, what to ask next time.", style = T.body, color = C.text)
    if (!v.closed) PrimaryButton("Add a person", Modifier.fillMaxWidth()) { v.nav.sheet = "new:0" }
    if (!v.closed) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { for ((row, to) in listOf(FolderAdd.CONTACTS to { v.contacts() }, FolderAdd.BIRTHDAYS to { v.nav.sheet = "calendar" })) SheetRow(row.label, row.note, onClick = to) }
    Text("What you write in Your people is kept on your phone. When you ask from that folder, name it in a chat, or the assistant looks into it, your server gets what is written there. People you put away are left out. Only a backup that you lock with a passphrase contains Your people.", style = T.small, color = C.text2)
}

/** The field that finds somebody, on a list that is long or has somebody put away. True while whom it found stand in place of the list. */
@Composable
private fun finds(v: PeopleView): Boolean {
    val nav = v.nav
    if (v.book.people.size > People.MANY || v.book.away.isNotEmpty() || nav.find.isNotEmpty()) Field(nav.find, "Find someone", label = "Find someone by name, or by what you wrote") { nav.find = it.replace("\n", " ") }
    if (nav.find.isBlank()) return false
    val found = remember(v.book, nav.find) { v.book.find(nav.find) }
    if (found.isEmpty()) Text("Nobody fits “${nav.find.trim()}”.", style = T.body, color = C.text2, modifier = Told) else Panel { PeopleRows(found, nav) }
    return true
}

@Composable
private fun Everybody(part: RecipeParts.Everybody, v: PeopleView) {
    val nav = v.nav
    if (!v.closed) CalendarOffer(v)
    if (part.rows.isNotEmpty()) Titled("A to Z", "${part.rows.size}") { Panel { PeopleRows(part.rows, nav) } }
    if (part.away > 0) Panel { GoRow("Put away", "${part.away}") { nav.go("away") } }
    if (!v.closed && v.book.birthdays.isNotEmpty()) { AskForNotices("May Caboose show you a notice on the evening before a birthday?"); ReminderSwitch(v.f, null, "The evening before a birthday, with whose it is.") }
}

@Composable
private fun PersonPage(page: People.Page, v: PeopleView) {
    val nav = v.nav; val p = v.person ?: return
    if (page.role.isNotEmpty()) Text(page.role, style = T.body, color = C.text)
    page.moment?.let { m -> Panel(border = C.text) { Column(Modifier.opens("see it") { nav.sheet = "line:${m.id}" }.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(m.title, style = headText(), color = C.text); Text(days(m.line), style = T.body, color = C.text)
        if (m.extra.isNotEmpty()) Text(days(m.extra), style = T.small, color = C.text2)
    } } }
    page.parts.forEach { part ->
        val body = @Composable { Panel { part.rows.forEachIndexed { i, r -> if (i > 0) Rule()
            if (part.ticks) TickRow(v, r, false) else GoRow(r.title, days(r.line), if (r.id == 0L) "open" else "see it") { if (r.id == 0L) nav.go("done:${p.id}") else nav.sheet = "line:${r.id}" }
        } } }
        if (part.head.isEmpty()) body() else Titled(part.head) { body() }
    }
    if (p.all.all { it.id == p.id || it.id == p.birthday?.id }) {
        Text("Nothing else is written here yet.", style = T.body, color = C.text2)
        if (!v.closed && !p.away) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (p.birthday == null) SheetRow("Birthday", "The day, with or without the year") { nav.sheet = "edit:${p.id}" }
            SheetRow(FolderAdd.NEXT.label, FolderAdd.NEXT.note) { nav.sheet = "next:${p.id}" }
            SheetRow(FolderAdd.CLOSE.label, FolderAdd.CLOSE.note) { nav.sheet = "new:${p.id}" }
            SheetRow(FolderAdd.DATE.label, FolderAdd.DATE.note) { nav.sheet = "date:${p.id}" }
            SheetRow(FolderAdd.ALLERGY.label, FolderAdd.ALLERGY.note) { nav.sheet = "allergy:${p.id}" }
            SheetRow(FolderAdd.LIKE.label, FolderAdd.LIKE.note) { nav.sheet = "like:${p.id}" }
        }
    }
    // It is there for everybody, so that it does not tell of whom something is written.
    if (p.away) Text("Private notes are hidden while ${p.name} is put away.", style = T.small, color = C.text2)
    else Panel { GoRow(PrivateNotes.NAME, if (AppLock.revision.let { AppLock.applies(LocalContext.current) }) "Behind your screen lock" else "Not locked now") { nav.go("private:${p.id}") } }
    if (!v.closed && !p.away && (p.birthday != null || p.likes.isNotEmpty())) Panel { GoRow("Gift ideas", if (p.likes.isEmpty()) "In a new chat" else "In a new chat, with what you wrote that they like") { app.caboose.shop.GiftDesk.startIdea.value = app.caboose.shop.GiftDays.target(p, v.book) } }
}

/** The private notes about [p]. [FolderPage] draws it only while the lock is open. */
@Composable
private fun PrivatePage(p: People.Person, v: PeopleView) {
    val ctx = LocalContext.current; val nav = v.nav; val locked = AppLock.revision.let { AppLock.applies(ctx) }
    LaunchedEffect(p.away) { if (p.away) nav.back() }
    val all = remember(v.f.id) { FolderDesk.dao(ctx).privateNotes(v.f.id) }.collectAsStateWithLifecycle(null).value ?: return
    val notes = PrivateNotes.about(p, all)
    if (notes.isEmpty()) Text(PrivateNotes.EMPTY, style = T.body, color = C.text2)
    else Panel { notes.forEachIndexed { i, n -> if (i > 0) Rule(); GoRow(n.words, v.book.wrote(n), "see it") { nav.sheet = "secret:${n.id}" } } }
    if (!v.closed) PrimaryButton("Write a note", Modifier.fillMaxWidth()) { nav.typed = ""; nav.sheet = "secretnew:${p.id}" }
    if (locked) Text(PrivateNotes.FOOT, style = T.small, color = C.text2)
    else if (AppLock.hasScreenLock(ctx)) Text(PrivateNotes.OFF, style = T.small, color = C.text2)
    else Panel { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { Text(PrivateNotes.OPEN, style = T.body, color = C.text)
        OutlineButton(HealthWords.OPEN_SETTINGS, Modifier.fillMaxWidth()) { runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)) } } } }
    val what = nav.sheet.substringBefore(':'); val held = notes.firstOrNull { "${it.id}" == nav.sheet.substringAfter(':') }
    fun close() { nav.sheet = "" }
    when (what) {
        "secretnew" -> PrivateForm("A private note about ${v.book.short(p)}", v, ::close) { w -> close(); v.keep("Kept") { it.keepPrivate(v.f.id, p.id, w) } }
        "secretchange" -> held?.let { n -> PrivateForm("Change it", v, ::close) { w -> close(); v.keep("Changed") { it.keepPrivate(v.f.id, p.id, w, n) } } }
        "secret" -> held?.let { n -> PickSheet("Private note", ::close, caps = false) {
            Text(n.words, style = T.body, color = C.text); Text(days(v.book.wrote(n)), style = T.small, color = C.text2)
            if (!v.closed) { Spacer(Modifier.height(6.dp)); ButtonPair { OutlineButton("Take it out") { close(); v.keep("Taken out") { it.dropPrivate(v.f.id, n.id) } }; PrimaryButton("Change it") { nav.typed = n.words; nav.sheet = "secretchange:${n.id}" } } }
        } }
    }
}

/** One field for as many words as the person wants. */
@Composable
private fun PrivateForm(title: String, v: PeopleView, onClose: () -> Unit, onKeep: (String) -> Unit) = FormSheet(title, v.nav.typed.isNotBlank(), onClose, { onKeep(v.nav.typed) }) {
    val focus = remember { FocusRequester() }; LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Stencil("Note"); Field(v.nav.typed, "What only you should read", Modifier.focusRequester(focus), singleLine = false, label = "Note") { v.nav.typed = it }
}

/** Something to tick off. The box ticks it, the words open it. */
@Composable
private fun TickRow(v: PeopleView, r: People.Row, done: Boolean) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    if (!v.closed) Box(Modifier.size(if (bigText()) 60.dp else 52.dp).toggleable(done, role = Role.Checkbox) { v.keep(if (done) "Open again" else "Done") { it.tick(v.f.id, r.id, !done) } }.semantics { contentDescription = "Done: ${r.title}" }, contentAlignment = Alignment.Center) {
        Checkbox(done, null, colors = CheckboxDefaults.colors(checkedColor = C.text, checkmarkColor = C.bg, uncheckedColor = C.text))
    }
    Column(Modifier.weight(1f).opens("see it") { v.nav.sheet = "line:${r.id}" }.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
        Text(r.title, style = T.bold, color = C.text); if (r.line.isNotEmpty()) Text(days(r.line), style = T.small, color = C.text2)
    }
}

// The sheets

@Composable
private fun PeopleSheets(v: PeopleView) {
    val nav = v.nav; val what = nav.sheet.substringBefore(':'); val id = nav.sheet.substringAfter(':').toLongOrNull() ?: 0L; val book = v.book
    fun close() { nav.sheet = "" }
    fun save(said: String, then: (FolderWork.Was) -> Unit = {}, change: List<FolderEntry> = emptyList(), add: List<FolderEntry> = emptyList(), drop: Set<Long> = emptySet()) { close(); v.keep(said, then) { it.save(v.f.id, change, add, drop) } }
    // What was added from the list shows on the page of the person.
    fun open(p: Long): (FolderWork.Was) -> Unit = { if (nav.person == 0L) nav.added = p }
    fun entry(id: Long) = book.of(id)?.all?.firstOrNull { it.id == id }
    fun holder(id: Long): People.Person? = book.of(id)?.let { p -> if (p.id == id) p else p.close.firstOrNull { it.id == id } }
    when (what) {
        "calendar" -> CalendarSheet(v, ::close)
        "who" -> PickSheet(if (nav.sheet == "who:date") "Whose date is it?" else "Who is it about?", ::close, caps = false) {
            if (book.people.isEmpty()) Text("Nobody is on the list yet. Add a person first.", style = T.body, color = C.text)
            book.people.forEach { p -> SheetRow(p.name, p.role) { nav.sheet = (if (nav.sheet == "who:date") "date:" else "note:") + p.id } }
        }
        "note" -> book.person(id)?.let { p -> PickSheet("A note about ${book.short(p)}", ::close, caps = false) {
            for ((row, to) in listOf(FolderAdd.NEXT to "next", FolderAdd.OWE to "owe", FolderAdd.ALLERGY to "allergy", FolderAdd.LIKE to "like")) SheetRow(row.label, row.note) { nav.sheet = "$to:$id" }
        } }
        "new" -> { val about = book.person(id)
            PersonForm(about?.let { "Someone close to ${book.short(it)}" } ?: "Someone new", null, about?.let(book::short), ::close) { name, role, birth ->
                save(if (about == null) "Added $name" else "Added ${name.ifEmpty { role }}", { if (about == null) nav.added = it.added.firstOrNull() ?: 0 },
                    add = listOfNotNull(FolderEntry(kind = People.PERSON, value = name, words = role, about = id, quote = ""), birth?.let { FolderEntry(kind = People.DATE, label = People.BIRTHDAY, value = it, about = PeopleWork.FIRST, quote = "") }))
            } }
        "edit" -> holder(id)?.let { p -> val about = book.of(id)?.takeIf { it.id != id }
            PersonForm("Change ${p.name}", p, about?.let(book::short), ::close) { name, role, birth ->
                val b = p.birthday; val same = b?.value == birth
                save("Changed", change = listOfNotNull(p.entry.copy(value = name, words = role), if (b != null && birth != null && !same) b.copy(value = birth, at = 0) else null),
                    add = if (b == null && birth != null) listOf(FolderEntry(kind = People.DATE, label = People.BIRTHDAY, value = birth, about = id, quote = "")) else emptyList(), drop = if (b != null && birth == null) setOf(b.id) else emptySet())
            } }
        "date" -> book.person(id)?.let { p -> DateForm("A date for ${book.short(p)}", null, ::close) { e -> save("Added ${e.words}", open(id), add = listOf(e.copy(about = id))) } }
        "next", "owe" -> book.person(id)?.let { p -> StepForm(if (what == "next") "For next time with ${book.short(p)}" else "Open between you and ${book.short(p)}", what, null, ::close) { e -> save("Added", open(id), add = listOf(e.copy(about = id))) } }
        "allergy" -> book.person(id)?.let { p -> AllergyForm("An allergy for ${book.short(p)}", null, ::close) { e -> save("Added", open(id), add = listOf(e.copy(about = id))) } }
        "like" -> book.person(id)?.let { p -> LikeForm("What ${book.short(p)} likes", null, ::close) { e -> save("Added", open(id), add = listOf(e.copy(about = id))) } }
        "change" -> entry(id)?.let { e -> when (e.kind) {
            People.DATE -> DateForm("Change the date", e, ::close) { save("Changed", change = listOf(it)) }
            People.ALLERGY -> AllergyForm("Change it", e, ::close) { save("Changed", change = listOf(it)) }
            People.LIKE -> LikeForm("Change it", e, ::close) { save("Changed", change = listOf(it)) }
            else -> StepForm("Change it", e.kind, e, ::close) { save("Changed", change = listOf(it)) }
        } }
        "line" -> entry(id)?.let { e -> val c = holder(if (e.kind == People.PERSON) e.id else e.about)?.takeIf { e.kind == People.PERSON || e.label == People.BIRTHDAY }
            LineSheet(e, c, v, ::close, onChange = { nav.sheet = if (c != null) "edit:${c.id}" else "change:${e.id}" }) {
                if (e.kind == People.PERSON) { close(); c?.let(v::takeOut) } else save("Taken out", drop = setOf(e.id)) } }
    }
}

/** What is known of one line, with Change it and Take it out. */
@Composable
private fun LineSheet(e: FolderEntry, person: People.Person?, v: PeopleView, onClose: () -> Unit, onChange: () -> Unit, onOut: () -> Unit) = PickSheet(if (e.label == People.BIRTHDAY) "Birthday" else if (e.kind == People.PERSON) person?.name.orEmpty() else e.words, onClose, caps = false) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { v.book.details(e).forEach { Text(days(it), style = T.body, color = C.text) }; Text(days(v.book.wrote(e)), style = T.small, color = C.text2) }
    if (!v.closed) { Spacer(Modifier.height(6.dp)); ButtonPair { OutlineButton("Take it out", onClick = onOut); PrimaryButton("Change it", onClick = onChange) } }
}

/** A sheet with fields, and Cancel and Keep that stay in reach above the keyboard. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FormSheet(title: String, ready: Boolean, onClose: () -> Unit, onKeep: () -> Unit, fields: @Composable ColumnScope.() -> Unit) {
    val density = LocalDensity.current; val configuration = LocalConfiguration.current
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        // The sheet is a window of its own, which drops the density of the rest of the app.
        CompositionLocalProvider(LocalDensity provides density, LocalConfiguration provides configuration) { Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { Display(title, 28, caps = false); fields(); Spacer(Modifier.height(4.dp)) }
            ButtonPair(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) { OutlineButton("Cancel", onClick = onClose); PrimaryButton("Keep", enabled = ready, onClick = onKeep) }
        } }
    }
}

@Composable
private fun Labelled(label: String, value: String, hint: String, note: String = "", /** The first field of a form, which is ready to type in. */ first: Boolean = false, onChange: (String) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val focus = remember { FocusRequester() }; if (first) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Stencil(label); Field(value, hint, if (first) Modifier.focusRequester(focus) else Modifier, label = label) { onChange(it.replace("\n", " ")) }
    if (note.isNotEmpty()) Text(note, style = T.small, color = C.text2, modifier = Told)
}

/** A person, or with [about] somebody close to them. A name is enough, and for somebody close what they are. */
@Composable
private fun PersonForm(title: String, old: People.Person?, about: String?, onClose: () -> Unit, onKeep: (name: String, role: String, birth: String?) -> Unit) {
    var name by rememberSaveable { mutableStateOf(old?.entry?.value.orEmpty()) }; var role by rememberSaveable { mutableStateOf(old?.entry?.words.orEmpty()) }
    val held = old?.birthday?.value.orEmpty(); val typed = People.typed(held); var birth by rememberSaveable { mutableStateOf(typed) }
    val today = app.caboose.agent.TripBuild.today(); val read = remember(birth) { People.birth(birth, today, monthFirst()) }
    // What was not touched stays as it is: an age that was written long ago is no age of today.
    val value = if (birth == typed && held.isNotEmpty()) held else read?.value
    FormSheet(title, (name.isNotBlank() || about != null && role.isNotBlank()) && (birth.isBlank() || value != null), onClose, { onKeep(name.trim(), role.trim(), value.takeIf { birth.isNotBlank() }) }) {
        Labelled("Name", name, if (about == null) "Sam Okafor" else "Mira", first = true) { name = it }
        Labelled(if (about == null) "Who is this to you?" else "Who is this to $about?", role, if (about == null) "A friend from school" else "Daughter") { role = it }
        Labelled("Birthday or age", birth, "14 June, May 2021 or 5", when { birth.isBlank() -> "Leave it empty if you do not know it."; birth == typed -> ""; read != null -> read.echo; else -> "Write it like 14 June, 14 June 1950, May 2021, 2021 or 5." }) { birth = it }
    }
}

@Composable
private fun DateForm(title: String, old: FolderEntry?, onClose: () -> Unit, onKeep: (FolderEntry) -> Unit) {
    val ctx = LocalContext.current; val today = app.caboose.agent.TripBuild.today()
    var words by rememberSaveable { mutableStateOf(old?.words.orEmpty()) }; var day by rememberSaveable { mutableStateOf(old?.let { FolderCheck.date(it.value) }?.toString().orEmpty()) }
    var time by rememberSaveable { mutableStateOf(old?.let { FolderCheck.time(it.value) }?.toString().orEmpty()) }; var yearly by rememberSaveable { mutableStateOf(old?.label == People.YEARLY) }
    FormSheet(title, words.isNotBlank() && day.isNotEmpty(), onClose, {
        onKeep((old ?: FolderEntry(kind = People.DATE, quote = "")).copy(words = words.trim(), label = if (yearly) People.YEARLY else People.ONCE, value = day + if (time.isEmpty() || yearly) "" else "T$time"))
    }) {
        Labelled("What is it?", words, "Moving, or your wedding day", first = true) { words = it }
        Stencil("Day"); DayButton(day, "Choose a day", today) { day = it }
        SwitchRow("Every year", yearly) { yearly = it }
        if (!yearly) { Stencil("Time"); ButtonPair {
            if (time.isNotEmpty()) OutlineButton("No time") { time = "" }
            OutlineButton(time.ifEmpty { "Add a time" }) { val t = runCatching { LocalTime.parse(time) }.getOrDefault(LocalTime.of(10, 0)); TimePickerDialog(ctx, { _, h, m -> time = LocalTime.of(h, m).toString() }, t.hour, t.minute, DateFormat.is24HourFormat(ctx)).show() }
        } }
    }
}

@Composable
private fun StepForm(title: String, kind: String, old: FolderEntry?, onClose: () -> Unit, onKeep: (FolderEntry) -> Unit) {
    var words by rememberSaveable { mutableStateOf(old?.words.orEmpty()) }; var due by rememberSaveable { mutableStateOf(old?.due.orEmpty()) }
    FormSheet(title, words.isNotBlank(), onClose, { onKeep((old ?: FolderEntry(kind = kind, quote = "")).copy(words = words.trim(), due = due)) }) {
        Labelled(if (kind == People.NEXT) "What to ask or tell" else "What is open", words, if (kind == People.NEXT) "Ask how the interview went" else "I lent them my drill", first = true) { words = it }
        Stencil("By a day"); ButtonPair { if (due.isNotEmpty()) OutlineButton("No day") { due = "" }; DayButton(due, "Add a day", app.caboose.agent.TripBuild.today(), wide = false) { due = it } }
        Text("With a day it comes to Your turn as well.", style = T.small, color = C.text2)
    }
}

@Composable
private fun AllergyForm(title: String, old: FolderEntry?, onClose: () -> Unit, onKeep: (FolderEntry) -> Unit) {
    var words by rememberSaveable { mutableStateOf(old?.words.orEmpty()) }
    FormSheet(title, words.isNotBlank(), onClose, { onKeep((old ?: FolderEntry(kind = People.ALLERGY, quote = "")).copy(words = words.trim())) }) { Labelled("Allergy or cannot eat", words, "Peanuts, lactose", first = true) { words = it } }
}

@Composable
private fun LikeForm(title: String, old: FolderEntry?, onClose: () -> Unit, onKeep: (FolderEntry) -> Unit) {
    var words by rememberSaveable { mutableStateOf(old?.words.orEmpty()) }
    FormSheet(title, words.isNotBlank(), onClose, { onKeep((old ?: FolderEntry(kind = People.LIKE, quote = "")).copy(words = words.trim())) }) { Labelled("What they like, or do not", words, "Dark chocolate, no nuts", first = true) { words = it } }
}

@Composable
private fun DayButton(day: String, empty: String, today: LocalDate, wide: Boolean = true, onPick: (String) -> Unit) {
    val ctx = LocalContext.current; val at = FolderCheck.date(day)
    OutlineButton(at?.let(FolderState::on) ?: empty, if (wide) Modifier.fillMaxWidth() else Modifier) { val d = at ?: today
        DatePickerDialog(ctx, { _, y, m, x -> onPick(LocalDate.of(y, m + 1, x).toString()) }, d.year, d.monthValue - 1, d.dayOfMonth).show() }
}

/** The region writes the month before the day, as 6/14/2019. */
private fun monthFirst(): Boolean = DateFormat.getBestDateTimePattern(Locale.getDefault(), "Md").let { it.indexOf('M') in 0 until it.indexOf('d') && '/' in it }
