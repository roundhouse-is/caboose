package app.caboose.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.folders.*
import app.caboose.data.AppLock
import app.caboose.data.Prefs
import app.caboose.shop.OrderStep
import app.caboose.shop.ShopText
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch
import java.util.Locale

/** The words on the card and the page of a folder. */
object FolderWords {
    fun mails(n: Int) = if (n == 1) "1 mail" else "$n mails"
    /** A mail that was too large or too strange to read. */
    const val UNREADABLE = "Caboose could not read this mail, so nothing in the folder comes from it. Open it in your mail app."
    fun why(m: FolderMail): String = when (m.why) {
        FolderFit.FAILED -> "Your mail provider says this sender may be forged"
        FolderFit.SENDER -> "From a sender that is new to this folder"
        FolderFit.NUMBER -> "It has another number: ${m.number}"
        FolderFit.TWO -> "You have two folders with this sender"
        else -> if (m.why.startsWith(FolderFit.OTHER)) m.why.removePrefix(FolderFit.OTHER) else "It does not say clearly what it is about"
    }
    fun label(e: FolderEntry): String {
        fun own(other: String) = e.words.ifBlank { other }
        if (e.kind == "number" || e.kind == "person") return if (e.kind == "person") own("Contact") else kinds[e.label] ?: own("Number")
        return entryLabel(e.kind)?.let(::own) ?: own("Number")
    }
    /** What the model may call a number, as the person reads it. */
    val kinds = mapOf("case" to "Case number", "order" to "Order number", "booking" to "Booking number", "serial" to "Serial number", "tracking" to "Parcel number", "phone" to "Phone", "account" to "Account", "address" to "Address")
    /** The plain label of an entry that is not a number or a person. */
    private fun entryLabel(kind: String): String? = when (kind) {
        "stage" -> "Step"
        "expect" -> "Expected"
        "returns" -> "Return"
        "item" -> "Item"
        "money" -> "Paid"
        "act" -> "The carrier asks"
        "invoice" -> "Invoice"
        else -> null
    }
    /** The day, amount or last day of an entry. */
    fun value(e: FolderEntry): String = when (e.kind) {
        "step" -> FolderCheck.date(e.due)?.let { "By ${FolderState.on(it)}" }.orEmpty()
        "expect" -> {
            val from = FolderCheck.date(e.value)
            if (from == null) e.value else {
                val to = FolderCheck.date(e.due)
                if (to != null && to != from) ShopText.rangeTo(e.value, e.due) else FolderState.on(from)
            }
        }
        "returns" -> if (e.label == "none") "None" else {
            val days = e.value.toIntOrNull() ?: 0
            if (days > 0) "$days days after ${if (e.label == "order") "the order" else "delivery"}" else e.value
        }
        "stage" -> OrderStep.name(e.value)
        "act" -> FolderCheck.date(e.due)?.let { "By ${FolderState.on(it)}" }.orEmpty()
        else -> Leg.of(e)?.let { l -> FolderState.day(e.value) + if (l.cancelled) ", cancelled" else "" } ?: FolderState.shown(e)
    }
    /** The struck line under [e] for the entry [old] that it took the place of, or null when that would only say again what [e] says. */
    fun struck(old: FolderEntry?, e: FolderEntry): String? = old?.let { new(it, e) }
    /** The "Now:" line under [e] for the entry [now] that took its place, or null when that would only say again what [e] says. */
    fun now(now: FolderEntry?, e: FolderEntry): String? = now?.let { new(it, e) }
    /** What [x] says that [e] does not: the words of another step, else the day or amount. */
    private fun new(x: FolderEntry, e: FolderEntry): String? =
        (if (x.kind == "step" && !alike(x.words, e.words)) x.words else value(x)).takeIf { it.isNotBlank() && !alike(it, e.words) && !alike(it, value(e)) }
    private fun alike(a: String, b: String) = a.filter(Char::isLetterOrDigit).equals(b.filter(Char::isLetterOrDigit), true)
    /** What gave an entry, and on which day, so that the day is not taken for the day that the entry is about. */
    fun came(e: FolderEntry, paper: Boolean, now: Long = System.currentTimeMillis()) = when { e.said -> "Said on"; e.source == FolderEntry.LETTER -> "Letter of"; paper -> "Paper of"; else -> "Mail of" } + " " + day(e.at, now)
    /** Where an entry comes from that the person said in a chat. */
    fun said(e: FolderEntry) = "You said this on ${day(e.at)}: \"${e.quote}\""
    private val short = DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH)
    private val long = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)
    private val time = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    private fun at(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    fun day(ms: Long, now: Long = System.currentTimeMillis()): String = at(ms).let { it.format(if (it.year == at(now).year) short else long) }
    fun checked(ms: Long, now: Long = System.currentTimeMillis()): String = "Mail checked " + when (at(now).toLocalDate().toEpochDay() - at(ms).toLocalDate().toEpochDay()) { 0L -> "today"; 1L -> "yesterday"; else -> "on ${day(ms, now)}" } + " at ${at(ms).format(time)}"
    fun from(m: FolderMail) = if (m.own) "You" else m.senderName.ifBlank { m.sender }
    /** Where a folder stands, in one line for Library: whose turn and by when, else the day of the last mail. */
    fun stands(f: Folder, s: FolderState): String = when {
        f.state == Folder.CLOSED -> if (f.kind == Folder.TRIP && TripData.of(f.trip).closed) "Closed after the trip" else "Closed folder"
        s.next != null -> s.next.let { n -> (if (n.yours) "Your turn" else "Their turn") + (n.by?.let { ", by ${FolderState.on(it)}" } ?: "") }
        else -> s.inside.maxByOrNull { it.at }?.let { "Last mail ${day(it.at)}" } ?: "Folder"
    }
}

internal const val ROWS_SHOWN = 6
private const val CLOSED = 2

/** Opens the page of a folder, from anywhere in the app. */
private val toPage: (Long) -> Unit = { Links.wanted.value = Place.Folder(it) }

/**
 * The card in a chat: what was found, and the one button that keeps it. After that it leads to the page. [card] is what [FolderTool.card]
 * gave, and with entries in it the card says what was noted, with a way back.
 */
@Composable
fun FolderCard(card: String, onUndo: () -> Unit = {}, onPage: (Long) -> Unit = toPage) {
    val ctx = LocalContext.current
    val receipt = remember(card) { FolderTool.receipt(card) }
    val id = remember(card) { FolderTool.folder(card) }; val noted = remember(card) { FolderTool.noted(card) }
    val dao = remember { FolderDesk.dao(ctx) }
    val read by remember(id) { dao.flow(id) }.collectAsStateWithLifecycle(Folder(name = "", createdAt = -1))
    val mails by remember(id) { dao.mails(id) }.collectAsStateWithLifecycle(emptyList())
    val held by remember(id) { dao.entries(id) }.collectAsStateWithLifecycle(null)
    val entries = held
    if (read?.createdAt == -1L || entries == null) return
    val f = read?.takeIf { FolderTool.of(card, it) && it.state != Folder.REMOVED }
    if (f == null) { DocumentCard("Folder", "No longer here", onClick = null); return }
    if (receipt != null) { ReceiptCard(f, receipt, mails, entries, onUndo, onPage); return }
    if (noted.isNotEmpty()) { Noted(f, mails, entries.filter { it.id in noted && !it.gone }.sortedBy { it.id }, entries, onUndo, onPage); return }
    if (f.state != Folder.OFFER) { FolderRow(f, mails, entries, onPage); return }
    val (sure, doubt) = mails.partition { it.place == FolderMail.IN }
    var changed by rememberSaveable(id) { mutableStateOf(listOf<Long>()) }
    val ticked = mails.filter { (it.place == FolderMail.IN) != (it.id in changed) }.map { it.id }.toSet()
    fun turn(x: Long) { changed = if (x in changed) changed - x else changed + x }
    var without by rememberSaveable(id) { mutableStateOf(listOf<Long>()) }
    Panel {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (mails.isEmpty()) f.shown else "${f.shown}, ${FolderWords.mails(ticked.size)}", style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text)
            if (sure.isNotEmpty()) Column { Some(sure, 3) { x -> Tick(x.id in ticked, { turn(x.id) }) { MailLines(x, "", it) } } }
            if (doubt.isNotEmpty()) {
                Section("Not sure about")
                Column { Some(doubt) { x -> Tick(x.id in ticked, { turn(x.id) }) { MailLines(x, FolderWords.why(x), it) } } }
            }
            if (entries.isNotEmpty()) {
                Section("What you said")
                Column { Some(entries.sortedBy { it.at }, 3) { e -> Tick(e.id !in without, { without = if (e.id in without) without - e.id else without + e.id }) { SaidLines(e, it) } } }
            }
            if (mails.isEmpty()) Text("No mail about it was found yet.", style = T.small, color = C.text)
            Text("Caboose keeps copies of these mails on this phone, and your server reads the ticked ones. Caboose looks for new mails in the background, about every 15 minutes. Those that fit are copied and read too, until you close or delete the folder. PDF files, pictures and tickets in these mails are kept too. The phone reads the words in them, and your server reads those words. Deleting the folder also deletes the copies.", style = T.small, color = C.text2)
            PrimaryButton("Keep this folder", Modifier.fillMaxWidth(), enabled = ticked.isNotEmpty() || entries.any { it.id !in without }) {
                FolderDesk.word(ctx, id) { it.keep(id, ticked, without.toSet()) }
                onPage(id)
            }
        }
    }
}

/** Resolves the open folder that the chat is bound to, or null when the person did not begin it about one. */
@Composable
internal fun activeChatFolder(ctx: android.content.Context, convId: String?, about: String, messages: List<app.caboose.data.Message>): Folder? {
    val ownCard = remember(convId, about) { about.ifEmpty { convId?.let { FolderChats.of(ctx, it) }.orEmpty() } }
    val candidateId = remember(ownCard) { if (ownCard.isNotEmpty()) FolderTool.folder(ownCard) else 0L }
    if (candidateId <= 0L) return null
    val dao = remember { FolderDesk.dao(ctx) }
    val f by remember(candidateId) { dao.flow(candidateId) }.collectAsStateWithLifecycle(null)
    return f?.takeIf { it.state == Folder.KEPT && FolderTool.of(ownCard, it) }
}

private fun calendarStopFor(e: FolderEntry): Stop? {
    FolderCheck.date(e.value) ?: return null
    val leg = Leg.of(e) ?: if (e.kind == "appointment") Leg(type = Leg.OTHER, name = e.words) else return null
    return Stop(e, leg, e.value).takeIf { it.time != null }
}

@Composable
private fun ReceiptCard(f: Folder, r: FolderReceipt, mails: List<FolderMail>, all: List<FolderEntry>, onUndo: () -> Unit, onPage: (Long) -> Unit) =
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ReceiptPanel(f, r, all, onUndo)
        FolderRow(f, mails, all, onPage)
    }

@Composable
internal fun ReceiptPanel(f: Folder, r: FolderReceipt, all: List<FolderEntry>, onUndo: () -> Unit) {
    val liveEntries = remember(r.entries, all) { all.filter { it.id in r.entries && !it.gone }.sortedBy { it.id } }
    val calStops = remember(liveEntries, r.undone) { if (r.undone) emptyList() else liveEntries.mapNotNull(::calendarStopFor) }
    val canCalendar = !r.undone && r.action in setOf("add", "note", "change") && calStops.isNotEmpty() && tripCalendarOn()
    var showCal by remember { mutableStateOf(false) }
    if (showCal) TripCalendar(calStops) { showCal = false }
    Panel {
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = if (r.undone) 12.dp else 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                r.undone -> {
                    Text("Taken out again", style = T.small, color = C.text2, modifier = Told)
                    if (r.mailTitle.isNotEmpty()) Text(r.mailTitle, style = T.small.copy(textDecoration = TextDecoration.LineThrough), color = C.text2)
                }
                r.action == "add" -> {
                    Text("Added to ${f.shown}", style = T.small, color = C.text2, modifier = Told)
                    if (r.mailTitle.isNotEmpty()) {
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(C.bg).border(1.dp, C.line, RoundedCornerShape(8.dp)).padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(r.mailTitle, style = T.bold, color = C.text)
                            if (r.mailMeta.isNotEmpty()) Text(r.mailMeta, style = T.small, color = C.text2)
                        }
                    }
                    if (r.reading) {
                        Text("Reading it when your server answers", style = T.small, color = C.text2)
                    } else {
                        liveEntries.forEach { e -> ReceiptEntryLines(e) }
                    }
                }
                r.action == "change" -> {
                    val target = liveEntries.firstOrNull()
                    val oldE = r.oldEntries.firstOrNull()
                    Text("Changed in ${f.shown}", style = T.small, color = C.text2, modifier = Told)
                    if (target != null) {
                        Text(target.words, style = T.bold, color = C.text)
                        val oldShown = oldE?.let { FolderWords.value(it).ifEmpty { it.value.ifEmpty { it.words } } }.orEmpty()
                        val newShown = FolderWords.value(target).ifEmpty { target.value.ifEmpty { target.words } }
                        if (oldShown.isNotEmpty() && oldShown != newShown) {
                            Text(oldShown, style = T.small.copy(textDecoration = TextDecoration.LineThrough), color = C.text2)
                        }
                        if (newShown.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("New", style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.accentText)
                                Text(newShown, style = T.body, color = C.text)
                            }
                        }
                    }
                }
                r.action == "remove" -> {
                    Text("Taken out of ${f.shown}", style = T.small, color = C.text2, modifier = Told)
                    val removedLabel = r.mailTitle.ifEmpty { r.oldEntries.firstOrNull()?.let { listOf(it.words, FolderState.shown(it)).filter(String::isNotBlank).joinToString(", ") }.orEmpty() }
                    if (removedLabel.isNotEmpty()) {
                        Text(removedLabel, style = T.body.copy(textDecoration = TextDecoration.LineThrough), color = C.text2)
                    }
                }
                r.action == "keep_order" -> {
                    Text(r.mailTitle.ifBlank { "Kept in Your shopping" }, style = T.body, color = C.text, modifier = Told)
                }
                else -> {
                    Text(if (liveEntries.isEmpty()) "Taken out again" else "Noted", style = T.small, color = C.text2, modifier = Told)
                    liveEntries.forEach { SaidLines(it) }
                }
            }
            if (!r.undone && f.state == Folder.KEPT) {
                ReceiptActions(f.shown, canCalendar, onUndo) { showCal = true }
            }
        }
    }
}

@Composable
private fun ReceiptEntryLines(e: FolderEntry) = Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    val leg = Leg.of(e)
    Text(leg?.title(e.words) ?: e.words, style = T.bold, color = C.text)
    val v = FolderWords.value(e)
    if (v.isNotEmpty()) Text(v, style = T.small, color = C.text)
    val addr = leg?.from?.address?.takeIf { it.isNotBlank() } ?: leg?.to?.address?.takeIf { it.isNotBlank() }
    if (!addr.isNullOrBlank()) Text(addr, style = T.small, color = C.text2)
}

@Composable
private fun ReceiptActions(folderName: String, canCalendar: Boolean, onUndo: () -> Unit, onCalendar: () -> Unit) {
    if (bigText() && canCalendar) {
        Column(Modifier.offset(x = (-8).dp)) {
            TextAction("Undo", C.text, "Undo, take this back from $folderName", onUndo)
            TextAction("Add to calendar", C.accentText, "Add to calendar", onCalendar)
        }
    } else {
        Row(Modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextAction("Undo", C.text, "Undo, take this back from $folderName", onUndo)
            if (canCalendar) TextAction("Add to calendar", C.accentText, "Add to calendar", onCalendar)
        }
    }
}

/** What the person said and the folder now holds. Undo takes it out again, as if it had not been said. */
@Composable
private fun Noted(f: Folder, mails: List<FolderMail>, entries: List<FolderEntry>, all: List<FolderEntry>, onUndo: () -> Unit, onPage: (Long) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { NotedPanel(f, entries, onUndo); FolderRow(f, mails, all, onPage) }

@Composable
internal fun NotedPanel(f: Folder, entries: List<FolderEntry>, onUndo: () -> Unit, quotes: Boolean = true) {
    val calStops = remember(entries) { entries.mapNotNull(::calendarStopFor) }
    val canCalendar = calStops.isNotEmpty() && tripCalendarOn()
    var showCal by remember { mutableStateOf(false) }
    if (showCal) TripCalendar(calStops) { showCal = false }
    Panel {
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = if (entries.isEmpty()) 12.dp else 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (entries.isEmpty()) "Taken out again" else "Noted", style = T.small, color = C.text2, modifier = Told)
            entries.forEach { SaidLines(it, quote = quotes) }
            if (entries.isNotEmpty() && f.state == Folder.KEPT) ReceiptActions(f.shown, canCalendar, onUndo) { showCal = true }
        }
    }
}

/** An entry that the person said, with the sentence it is from. */
@Composable
private fun SaidLines(e: FolderEntry, modifier: Modifier = Modifier, quote: Boolean = true) = Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    if (e.kind == "number" || e.kind == "person") Text(FolderWords.label(e), style = T.small, color = C.text2) else Text(e.words, style = T.bold, color = C.text)
    FolderWords.value(e).let { if (it.isNotEmpty()) Text(it, style = if (e.kind == "number" || e.kind == "person") T.bold else T.body, color = C.text) }
    if (quote) Text(FolderWords.said(e), style = T.small, color = C.text2)
}

/** The first few of [all], and the rest after a tap. */
@Composable
internal fun <X> Some(all: List<X>, first: Int = ROWS_SHOWN, whole: Boolean = false, row: @Composable (X) -> Unit) {
    var shown by rememberSaveable { mutableStateOf(false) }
    val cut = !shown && all.size > first + 1
    (if (cut) all.take(first) else all).forEachIndexed { i, x -> if (i > 0) Rule(); row(x) }
    // [whole] names the count of all, so that a long part says what the tap opens.
    if (cut) TextAction(if (whole) "Show all ${all.size}" else "Show ${all.size - first} more", C.text) { shown = true }
}

@Composable
private fun Tick(on: Boolean, onTurn: () -> Unit, what: @Composable (Modifier) -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(RoundedCornerShape(8.dp)).toggleable(on, role = Role.Checkbox) { onTurn() }.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.padding(top = 2.dp).size(22.dp).clip(RoundedCornerShape(5.dp)).background(if (on) C.text else Color.Transparent).border(2.dp, if (on) C.text else C.edge, RoundedCornerShape(5.dp)), contentAlignment = Alignment.Center) {
            if (on) Image(rememberVectorPainter(Ic.Check), null, colorFilter = ColorFilter.tint(C.bg), modifier = Modifier.size(15.dp))
        }
        what(Modifier.weight(1f))
    }

/** Who wrote a mail, what about and when. A doubtful one shows the address, since anybody can take any name. */
@Composable
internal fun MailLines(m: FolderMail, why: String, modifier: Modifier = Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(Conversations.subject(m.subject).ifBlank { "No subject" }, style = T.bold, color = C.text)
    // A mail under Not sure about is never named by its address: its name, or only its day.
    Text(if (why.isEmpty()) "${FolderWords.from(m)}, ${FolderWords.day(m.at)}" else listOf(if (m.own) "You" else m.senderName, FolderWords.day(m.at)).filter { it.isNotBlank() }.joinToString(", "), style = T.small, color = C.text2)
    if (why.isNotEmpty()) Text(why, style = T.small, color = C.amberText)
}

@Composable
fun FolderRow(f: Folder, mails: List<FolderMail>, entries: List<FolderEntry>, onPage: (Long) -> Unit = toPage) {
    val ctx = LocalContext.current
    val lockRevision = AppLock.revision
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val locked = f.kind == Folder.HEALTH && AppLock.applies(ctx) && AppLock.shut(ctx)
    val line = if (locked) "" else remember(f.state, mails, entries) { FolderWords.stands(f, FolderState(mails, entries)) }
    val news = if (locked) "" else FolderState.fresh(mails, f.seenAt).size.let { if (it == 0) "" else if (it == 1) "1 new mail" else "$it new mails" }
    DocumentCard(if (locked) HealthWords.lockedLibrary(f.shown) else f.shown, line, icon = Ic.Library, news = news) { onPage(f.id) }
}

/** A folder found in search, drawn as its row with the shown name. */
@Composable
internal fun FolderSearchRow(f: Folder) {
    val ctx = LocalContext.current; val dao = remember { FolderDesk.dao(ctx) }
    val mails by remember(f.id) { dao.mails(f.id) }.collectAsStateWithLifecycle(emptyList())
    val entries by remember(f.id) { dao.entries(f.id) }.collectAsStateWithLifecycle(emptyList())
    FolderRow(f, mails, entries)
}

/** The folders, on top of Library. Nothing when there are none. */
@Composable
fun FolderShelf(modifier: Modifier = Modifier, snack: SnackbarHostState? = null) {
    val ctx = LocalContext.current
    val dao = remember { FolderDesk.dao(ctx) }
    val scope = rememberCoroutineScope()
    val host = snack ?: remember { SnackbarHostState() }
    val all by remember { dao.shelf() }.collectAsStateWithLifecycle(null)
    val l = all ?: return
    val lockRevision = AppLock.revision
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    var whole by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Folder?>(null) }
    var sharing by remember { mutableStateOf<Folder?>(null) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HeadingAction(heading = { Section("Folders") }, action = if (l.isNotEmpty()) ({ TextAction("New folder", C.text, "New folder") { newFolder() } }) else null)
        if (l.isEmpty()) Panel { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("A folder keeps one matter, such as a repair or a trip, up to date from your mail and papers.", style = T.body, color = C.text)
            OutlineButton("New folder") { newFolder() }
        } }
        // Closed ones come last and may be many.
        val shown = if (whole) l else l.count { it.state == Folder.KEPT }.let { open -> if (l.size > open + CLOSED + 1) l.take(open + CLOSED) else l }
        shown.forEach { f -> key(f.id) {
            val mails by remember { dao.mails(f.id) }.collectAsStateWithLifecycle(emptyList()); val entries by remember { dao.entries(f.id) }.collectAsStateWithLifecycle(emptyList())
            val menu = remember { mutableStateOf(false) }
            val locked = f.kind == Folder.HEALTH && AppLock.applies(ctx) && AppLock.shut(ctx)
            fun deleteNow() = scope.launch {
                val was = f.state
                dao.setState(f.id, Folder.REMOVED)
                if (host.offerUndo(ctx, "Deleted: ${f.shown}.")) dao.setState(f.id, was)
            }
            fun deleteLocked() { AppLockUi.ask(ctx, HealthWords.LOCK_REASON) { ok -> if (ok) deleteNow() } }
            val actions = if (locked) listOf(
                MsgAction("Unlock") { AppLockUi.ask(ctx, HealthWords.LOCK_REASON) { ok -> if (ok) AppLock.unlock(ctx) } },
                MsgAction("Delete", note = "Asks for your screen lock first") { deleteLocked() },
            ) else listOf(
                MsgAction("Rename", spoken = "Rename folder ${f.shown}") { renaming = f },
                if (f.state == Folder.CLOSED) MsgAction("Open again", note = "New mail comes in again") { scope.launch { dao.setState(f.id, Folder.KEPT); FolderDesk.look(ctx, f.id, now = true) } }
                else MsgAction("Close folder", note = "It stays here to read. No new mail comes in") { scope.launch { dao.setState(f.id, Folder.CLOSED) } },
                MsgAction("Share as PDF", note = "One document. You see it first") { sharing = f },
                MsgAction("Delete folder", note = "Your mailbox and chats stay as they are") { deleteNow() },
            )
            FolderShelfRow(f, mails, entries, actions, { renaming = f }, menu)
        } }
        if (shown.size < l.size) TextAction("Show ${l.size - shown.size} more closed", C.text) { whole = true }
    }
    renaming?.let { f -> RenameFolderSheet(f, onClose = { renaming = null }) { said, old ->
        renaming = null
        scope.launch { if (host.offerUndo(ctx, said)) FolderDesk.restoreGiven(ctx, f.id, old) }
    } }
    sharing?.let { f ->
        val mails by remember(f.id) { dao.mails(f.id) }.collectAsStateWithLifecycle(emptyList())
        val entries by remember(f.id) { dao.entries(f.id) }.collectAsStateWithLifecycle(emptyList())
        val files by remember(f.id) { dao.files(f.id) }.collectAsStateWithLifecycle(emptyList())
        FolderShare(f, FolderState(mails, entries), files) { sharing = null }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderShelfRow(f: Folder, mails: List<FolderMail>, entries: List<FolderEntry>, actions: List<MsgAction>, onRename: () -> Unit, menu: MutableState<Boolean>) {
    val ctx = LocalContext.current
    val lockRevision = AppLock.revision
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val locked = f.kind == Folder.HEALTH && AppLock.applies(ctx) && AppLock.shut(ctx)
    val line = if (locked) "" else remember(f.state, mails, entries) { FolderWords.stands(f, FolderState(mails, entries)) }
    val title = if (locked) HealthWords.lockedLibrary(f.shown) else f.shown
    val news = if (locked) "" else FolderState.fresh(mails, f.seenAt).size.let { if (it == 0) "" else if (it == 1) "1 new mail" else "$it new mails" }
    val spoken = if (locked) title else listOf(f.shown, line, news).filter { it.isNotEmpty() }.joinToString(". ")
    Row(Modifier.fillMaxWidth().clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape).heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).focusRing(CardShape)
            .combinedClickable(role = Role.Button, onClickLabel = "open", onLongClickLabel = "More for ${if (locked) title else f.shown}", onLongClick = { menu.value = true }) { toPage(f.id) }
            .semantics(mergeDescendants = true) {
                contentDescription = spoken
                customActions = if (locked) listOf(CustomAccessibilityAction("More") { menu.value = true; true })
                    else listOf(CustomAccessibilityAction("Rename") { onRename(); true }, CustomAccessibilityAction("More") { menu.value = true; true })
            }.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            // The description above says all three, so they are not read a second time.
            IconListRow(Ic.Library, Modifier.fillMaxWidth(), tint = C.text, trailingReserve = 0.dp, spacing = 12.dp, contentModifier = Modifier.clearAndSetSemantics {}) {
                Text(title, style = T.bold, color = C.text)
                if (line.isNotBlank()) Text(line, style = T.small, color = C.text2)
                if (news.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Lamp(C.accent); Text(news, style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.text) }
            }
        }
        Box(Modifier.padding(end = 4.dp)) { MoreMenu(actions, C.text2, "More for ${if (locked) title else f.shown}", menu) }
    }
}
