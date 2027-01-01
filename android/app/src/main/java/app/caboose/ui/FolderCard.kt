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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.caboose.folders.*
import app.caboose.data.AppLock
import app.caboose.data.Prefs
import app.caboose.shop.OrderStep
import app.caboose.shop.ShopDesk
import app.caboose.shop.ShopText
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** The words on the card and the page of a folder. */
object FolderWords {
    /** What is wrong with a doubtful entry of the paper, letter or mail [from]. */
    fun compare(from: String, dayless: Boolean) = if (dayless) "The $from does not name this day." else "It does not agree with its sentence in the $from."
    /** A paper whose reading went across its columns, so that [n] entries could not be held against their sentences. */
    fun scrambled(p: FolderMail, n: Int) = "Caboose read the columns of ${p.subject.ifBlank { "a paper" }} out of order, so it could not check ${if (n == 1) "1 entry" else "$n entries"} against it."
    /** Under "Is a mail missing?". With [more] the matter has more mails than one look takes, see [FolderTold.backMore]. */
    fun missing(more: Boolean) = if (more) "Only the newest 200 were taken. Find others in your mailbox" else "Find it in your mailbox"
    /** Why the sentence [quote] of an entry is not marked in [m]. */
    fun missing(m: FolderMail, quote: String) =
        if (m.isPaper && FolderPapers.columns(m) && FolderCheck.scattered(m.text, quote)) "Caboose read the columns of this paper out of order, so this sentence is not shown whole: \"$quote\""
        else "The sentence of this entry is not in the ${if (m.isPaper) "paper" else "mail"}: \"$quote\""
    /** True for a paper whose picture nobody has looked at yet, so the page does not say no words were found. */
    fun notLookedAt(m: FolderMail): Boolean = m.isPaper && m.text.isBlank() && m.photoKind.isEmpty() && m.reader.isEmpty() && (m.lookedAt in -2L..-1L || m.lookedAt == 0L && m.filesAt == 0L)
    /** The words of a paper on its page, or why it has none. */
    fun paperText(m: FolderMail): String = if (!app.caboose.scan.PictureLook.usesWords(m.photoKind)) m.shows.ifBlank { "Picture" } else m.text.ifBlank { if (notLookedAt(m)) "Not looked at yet." else "No words were found in it." }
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
        "step" -> FolderCheck.date(e.due)?.let { "By ${HealthDates.brief(it)}" }.orEmpty()
        "expect" -> {
            val from = FolderCheck.date(e.value)
            if (from == null) e.value else {
                val to = FolderCheck.date(e.due)
                if (to != null && to != from) ShopText.rangeTo(e.value, e.due) else HealthDates.brief(from)
            }
        }
        "returns" -> if (e.label == "none") "None" else {
            val days = e.value.toIntOrNull() ?: 0
            if (days > 0) "$days days after ${if (e.label == "order") "the order" else "delivery"}" else e.value
        }
        "stage" -> OrderStep.name(e.value)
        "act" -> FolderCheck.date(e.due)?.let { "By ${HealthDates.brief(it)}" }.orEmpty()
        else -> Leg.of(e)?.let { l -> FolderState.day(e.value) + if (l.cancelled) ", cancelled" else "" }
            ?: if (e.kind == "deadline" || e.kind == "appointment" || e.kind == "expect" || e.kind == "act") {
                FolderCheck.date(e.value)?.let { d -> HealthDates.brief(d) + (FolderCheck.time(e.value)?.let { t -> " at $t" } ?: "") +
                    (if (e.kind == "appointment") FolderCheck.date(e.due)?.takeIf { it > d }?.let { " to ${HealthDates.brief(it)}" }.orEmpty() else "") } ?: FolderState.shown(e)
            } else FolderState.shown(e)
    }
    /** The struck line under [e] for the entry [old] that it took the place of, or null when that would only say again what [e] says, as the same day without its time does. */
    fun struck(old: FolderEntry?, e: FolderEntry): String? = old?.takeIf { !FolderState.timed(it, e) }?.let { new(it, e) }
    /** The "Now:" line under [e] for the entry [now] that took its place, or null when that would only say again what [e] says. */
    fun now(now: FolderEntry?, e: FolderEntry): String? = now?.let { new(it, e) }
    /** True when what [e] says no longer holds, since [now] took its place. */
    fun over(now: FolderEntry?, e: FolderEntry): Boolean = now != null && now(now, e) != null && e.kind != "step" && !FolderState.timed(e, now)
    /** What [x] says that [e] does not: the words of another step, else the day or amount. */
    private fun new(x: FolderEntry, e: FolderEntry): String? =
        (if (x.kind == "step" && !alike(x.words, e.words)) x.words else value(x)).takeIf { it.isNotBlank() && !alike(it, e.words) && !alike(it, value(e)) }
    private fun alike(a: String, b: String) = a.filter(Char::isLetterOrDigit).equals(b.filter(Char::isLetterOrDigit), true)
    /** What gave an entry, and on which day, so that the day is not taken for the day that the entry is about. */
    fun came(e: FolderEntry, paper: Boolean, now: Long = System.currentTimeMillis()) = when { e.said -> "Said on"; e.added -> "Added on"; e.source == FolderEntry.LETTER -> "Letter of"; paper -> "Paper added"; else -> "Mail of" } + " " + day(e.at, now)
    /** Where an entry comes from that the person said in a chat. */
    fun said(e: FolderEntry) = "You said this on ${day(e.at)}: \"${e.quote}\""
    private val short = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val long = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val time = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    private fun at(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    fun day(ms: Long, now: Long = System.currentTimeMillis()): String = at(ms).let { it.format(if (it.year == at(now).year) short else long) }
    fun checked(ms: Long, now: Long = System.currentTimeMillis()): String =
        if (ms <= 0L) "Mail not checked yet"
        else "Mail checked " + when (at(now).toLocalDate().toEpochDay() - at(ms).toLocalDate().toEpochDay()) { 0L -> "today"; 1L -> "yesterday"; else -> "on ${day(ms, now)}" } + " at ${at(ms).format(time)}"
    fun from(m: FolderMail) = if (m.own) "You" else BillMail.tidyWho(m.senderName).ifBlank { BillMail.tidyWho(m.sender) }
    /** Who wrote a mail and when, for the line under its subject in a folder. */
    fun byline(m: FolderMail, why: String) =
        if (why.isEmpty()) "${from(m)}, ${day(m.at)}"
        else listOf(if (m.own) "You" else BillMail.tidyWho(m.senderName), day(m.at)).filter { it.isNotBlank() }.joinToString(", ")
    /** Where a folder stands, in one line: whose turn and by when, else the day of the last mail. */
    fun stands(f: Folder, s: FolderState, today: LocalDate = LocalDate.now(), short: Boolean = false, /** How many mails came since the last visit. */ fresh: Int = 0): String {
        val n = s.next
        val changedAt = maxOf(s.timeline.maxOfOrNull { it.at } ?: 0L, s.papers.maxOfOrNull { it.at } ?: 0L)
        val kind = kindOf(f, f.name == ShopDesk.NAME)
        val trip = if (f.kind == Folder.TRIP) s.frame(TripData.of(f.trip), f.shown, today) else null
        val item = FolderItem(
            id = f.id.toString(), name = f.shown, state = if (f.state == Folder.CLOSED) "closed" else "kept", newMails = fresh, stop = FolderTold.of(f).stop?.shown,
            next = n?.let { FolderNext(it.yours, it.by?.toString()) },
            lastMail = s.inside.maxByOrNull { it.at }?.let { Instant.ofEpochMilli(it.at).atZone(ZoneId.systemDefault()).toLocalDate().toString() },
            changed = changedAt.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate().toString() },
            kind = kind,
            tripFrom = trip?.first?.toString(), tripTo = trip?.last?.toString(),
            mails = s.inside.size,
            tripClosed = f.kind == Folder.TRIP && TripData.of(f.trip).closed,
            refunded = s.timeline.any { it.kind == "money" && it.label == "refund" && it.current },
            closedOn = if (f.state == Folder.CLOSED) FolderTold.of(f).closedOn.ifBlank { null } else null,
            todayCount = if (f.state == Folder.CLOSED) 0 else FolderShelfRules.todayCount(s, today),
            line = if (f.isPeople) People.Book(s.given, today).stand else "",
        )
        return FolderShelfRules.stands(item, today.toString(), short)
    }
    internal fun kindOf(f: Folder, shopping: Boolean = false): String = when {
        f.kind == Folder.TRIP -> "trip"
        f.kind == Folder.HEALTH -> "health"
        f.kind == Folder.BILLS -> "bills"
        f.isPeople -> "people"
        shopping || f.name == ShopDesk.NAME -> "shopping"
        else -> ""
    }
    /** The short line in the move sheet, where the row has little room. */
    fun standsShort(f: Folder, s: FolderState): String = when {
        f.state == Folder.CLOSED -> "Closed folder"
        s.next != null -> if (s.next!!.yours) "Your turn" else "Their turn"
        else -> s.inside.maxByOrNull { it.at }?.let { "Last mail ${day(it.at)}" } ?: "No mail yet"
    }
}

/** One folder as the shelf rule sees it, from the rows that the shelf already holds. */
internal fun folderItemOf(
    f: Folder, mails: List<FolderMail>, entries: List<FolderEntry>, today: LocalDate,
    locked: Boolean = false, busy: FolderBusy? = null, shopping: Boolean = false, orders: Int = 0,
    /** The mailboxes now, null while they are not known. */ boxes: FolderDesk.Boxes? = null,
): FolderItem {
    val state = FolderState(mails, entries, cancels = FolderTold.of(f).cancels, owed = FolderTold.of(f).owed)
    val counted = FolderPapers.counted(mails, entries)
    val n = state.next
    val fresh = FolderState.fresh(mails, f.seenAt)
    val changedAt = maxOf(counted.maxOfOrNull { it.at } ?: 0L, mails.filter { it.isPaper }.maxOfOrNull { it.at } ?: 0L)
    val kind = FolderWords.kindOf(f, shopping)
    val trip = if (f.kind == Folder.TRIP) state.frame(TripData.of(f.trip), f.shown, today) else null
    return FolderItem(
        id = f.id.toString(), name = f.shown, state = if (f.state == Folder.CLOSED) "closed" else "kept",
        locked = locked,
        next = n?.let { FolderNext(it.yours, it.by?.toString()) },
        activity = maxOf(f.createdAt, mails.maxOfOrNull { it.at } ?: 0L, counted.maxOfOrNull { it.at } ?: 0L),
        newMails = fresh.size, newMailAt = fresh.maxOfOrNull { it.at } ?: 0L,
        stepAt = n?.entry?.at ?: 0L,
        lastMail = state.inside.maxByOrNull { it.at }?.let { Instant.ofEpochMilli(it.at).atZone(ZoneId.systemDefault()).toLocalDate().toString() },
        busy = busy != null && busy.running,
        stop = FolderStop.now(FolderTold.of(f).stop?.shown, boxes?.let { FolderDesk.wantedBy(f, it.out) }, boxes?.all.orEmpty()),
        // A new folder has the time of its making there, without a look.
        lookedAt = if (f.isPeople || f.asksSome || f.checkedAt - f.createdAt < 1_000) 0 else f.checkedAt,
        changed = changedAt.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate().toString() },
        kind = kind,
        tripFrom = trip?.first?.toString(), tripTo = trip?.last?.toString(),
        orders = orders, mails = state.inside.size,
        tripClosed = f.kind == Folder.TRIP && TripData.of(f.trip).closed,
        refunded = counted.any { it.kind == "money" && it.label == "refund" && it.current },
        closedOn = if (f.state == Folder.CLOSED) FolderTold.of(f).closedOn.ifBlank { null } else null,
        todayCount = if (f.state == Folder.CLOSED) 0 else FolderShelfRules.todayCount(state, today),
        line = if (f.isPeople) People.Book(entries, today).stand else "",
    )
}

internal const val ROWS_SHOWN = 6

/** Opens the page of a folder, from anywhere in the app. */
private val toPage: (Long) -> Unit = { Links.wanted.value = Place.Folder(it) }

/**
 * The card in a chat: what was found, and the one button that keeps it. After that it leads to the page. [card] is what [FolderTool.card]
 * gave, and with entries in it the card says what was noted, with a way back. [page] is the folder whose page the chat lies over, 0 for none.
 */
@Composable
fun FolderCard(card: String, onUndo: () -> Unit = {}, onPerson: (Long) -> Unit = {}, onPage: (Long) -> Unit = toPage, here: Boolean = false, page: Long = 0, /** A tap on the plan of a day. */ onPlan: ((String) -> Unit)? = null) {
    val ctx = LocalContext.current
    val tidyCount = remember(card) { FolderTool.tidyCount(card) }
    if (tidyCount != null) { TidyChatCard(tidyCount, page); return }
    remember(card) { app.caboose.folders.PeopleCard.of(card) }?.let { PeopleChatCard(it, onUndo, onPerson); return }
    remember(card) { DayCard.of(card) }?.let { c -> DayPlanCard(c, onPlan != null) { onPlan?.invoke(it) }; return }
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
    // [here]: the sheet of a question on the folder's own page, where a row that leads to the folder would lead nowhere.
    if (receipt != null) { if (here) ReceiptPanel(f, receipt, entries, here = true, onUndo = onUndo) else ReceiptCard(f, receipt, mails, entries, onUndo, onPage); return }
    if (noted.isNotEmpty()) { val l = entries.filter { it.id in noted && !it.gone }.sortedBy { it.id }; if (here) NotedPanel(f, l, onUndo, quotes = false) else Noted(f, mails, l, entries, onUndo, onPage); return }
    if (f.state != Folder.OFFER) { if (!here) FolderRow(f, mails, entries, onPage); return }
    val (sure, doubt) = mails.partition { it.place == FolderMail.IN }
    var changed by rememberSaveable(id) { mutableStateOf(listOf<Long>()) }
    val ticked = mails.filter { (it.place == FolderMail.IN) != (it.id in changed) }.map { it.id }.toSet()
    fun turn(x: Long) { changed = if (x in changed) changed - x else changed + x }
    var without by rememberSaveable(id) { mutableStateOf(listOf<Long>()) }
    Panel {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (mails.isEmpty()) f.shown else "${f.shown}, ${FolderWords.mails(ticked.size)}", style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text)
            if (sure.isNotEmpty()) Column { Some(sure, 3) { x -> Tick(x.id in ticked, { turn(x.id) }) { MailLines(x, "", it, mails) } } }
            if (doubt.isNotEmpty()) {
                Section("Not sure about")
                Column { Some(doubt) { x -> Tick(x.id in ticked, { turn(x.id) }) { MailLines(x, FolderWords.why(x), it, mails) } } }
            }
            if (entries.isNotEmpty()) {
                Section("What you said")
                Column { Some(entries.sortedBy { it.at }, 3) { e -> Tick(e.id !in without, { without = if (e.id in without) without - e.id else without + e.id }) { SaidLines(e, it) } } }
            }
            if (mails.isEmpty()) Text("No mail about it was found yet.", style = T.small, color = C.text)
            Text("Caboose keeps copies of these mails on this phone, and your server reads the ticked ones. Caboose looks for new mails in the background, about every 15 minutes. Those that fit are copied and read too, until you close or delete the folder. PDF files, pictures and tickets in these mails are kept too. The phone reads the words in them, and your server reads those words. Deleting the folder also deletes the copies.", style = T.small, color = C.text2)
            val pictures by produceState(emptyList<java.io.File>(), id) { value = withContext(Dispatchers.IO) { ChatPictures.offered(ctx, f) } }
            if (pictures.isNotEmpty()) Text(if (pictures.size == 1) "The picture you sent goes in too." else "The pictures you sent go in too.", style = T.small, color = C.text)
            PrimaryButton("Keep this folder", Modifier.fillMaxWidth(), enabled = ticked.isNotEmpty() || entries.any { it.id !in without }) {
                val sent = pictures; val far = ctx.applicationContext
                FolderDesk.word(ctx, id) { it.keep(id, ticked, without.toSet()); ChatPictures.bring(far, id, sent)?.let { why -> FolderDesk.told.value = id to why } }
                onPage(id)
            }
        }
    }
}

/** The card a tidy in a chat shows: how many changes to look at, and the way to the list. */
@Composable
private fun TidyChatCard(count: Int, page: Long) {
    // A chat can hold several of these cards, and one list.
    val me = rememberSaveable { java.util.UUID.randomUUID().toString() }
    val tidy: TidyHeld = viewModel()
    val look = { f: Long -> if (f == page) tidy.close() else toPage(f) }
    val density = LocalDensity.current
    Panel {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (count == 0) "Your folders look right. Nothing to change."
                else "Tidy up: ${if (count == 1) "1 change" else "$count changes"} to look at", style = T.bold, color = C.text)
            OutlineButton("Look at the changes") { tidy.begin(me) }
        }
    }
    if (tidy.open(me)) Dialog(onDismissRequest = tidy::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        CompositionLocalProvider(LocalDensity provides density) {
            Box(Modifier.fillMaxSize().background(C.bg)) {
                FolderTidyPage(0, tidy, all = true, onBack = tidy::close, onOpenFolder = look, onOpenMail = { fid, _ -> look(fid) })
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
        ReceiptPanel(f, r, all, onUndo = onUndo)
        FolderRow(f, mails, all, onPage)
    }

@Composable
internal fun ReceiptPanel(f: Folder, r: FolderReceipt, all: List<FolderEntry>, here: Boolean = false, onUndo: () -> Unit) {
    val liveEntries = remember(r.entries, all) { all.filter { it.id in r.entries && !it.gone }.sortedBy { it.id } }
    val calStops = remember(liveEntries, r.undone) { if (r.undone) emptyList() else liveEntries.mapNotNull(::calendarStopFor) }
    val canCalendar = !r.undone && r.action in setOf("add", "note", "change") && calStops.isNotEmpty() && tripCalendarOn()
    var showCal by remember { mutableStateOf(false) }
    if (showCal) TripCalendar(calStops) { showCal = false }
    Panel {
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = if (r.undone) 12.dp else 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                r.undone -> {
                    Text(if (r.action == "move") "Moved back" else "Taken out again", style = T.small, color = C.text2, modifier = Told)
                    if (r.mailTitle.isNotEmpty()) Text(r.mailTitle, style = T.small.copy(textDecoration = TextDecoration.LineThrough), color = C.text2)
                }
                r.action == "move" -> {
                    Text("Moved to ${r.move?.toName.orEmpty()}".trim(), style = T.small, color = C.text2, modifier = Told)
                    if (r.mailTitle.isNotEmpty()) Text(r.mailTitle, style = T.bold, color = C.text)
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
                    Text(if (here) "Changed in the folder" else "Changed in ${f.shown}", style = T.small, color = C.text2, modifier = Told)
                    if (target != null) {
                        val oldShown = oldE?.let { FolderWords.value(it).ifEmpty { it.value.ifEmpty { it.words } } }.orEmpty()
                        val newShown = FolderWords.value(target).ifEmpty { target.value.ifEmpty { target.words } }
                        fun named(v: String) = if (v == target.words) v else "${target.words} $v"
                        // The marks say before and after, so colour is never the only sign.
                        if (oldShown.isNotEmpty() && oldShown != newShown && !FolderState.timed(oldE!!, target)) Changed("−", named(oldShown), C.accentText, "Before: ${named(oldShown)}", struck = true)
                        if (newShown.isNotEmpty()) Changed("+", named(newShown), C.green, "Now: ${named(newShown)}")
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
                    Folded(liveEntries) { SaidLines(it, quote = !here) }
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
            Folded(entries) { SaidLines(it, quote = quotes) }
            if (entries.isNotEmpty() && f.state == Folder.KEPT) ReceiptActions(f.shown, canCalendar, onUndo) { showCal = true }
        }
    }
}

/** One side of a change, with its mark in front. */
@Composable
private fun Changed(mark: String, text: String, color: Color, said: String, struck: Boolean = false) =
    Row(Modifier.clearAndSetSemantics { contentDescription = said }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(mark, style = T.bold, color = color)
        Text(text, style = T.body.copy(textDecoration = if (struck) TextDecoration.LineThrough else null), color = color)
    }

/** The lines of a receipt. Three or more fold into one line that opens them. */
@Composable
private fun Folded(entries: List<FolderEntry>, line: @Composable (FolderEntry) -> Unit) {
    var open by rememberSaveable(entries.map { it.id }.toString()) { mutableStateOf(false) }
    if (entries.size < 3 || open) { entries.forEach { line(it) }; return }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClickLabel = "Show them") { open = true }, verticalAlignment = Alignment.CenterVertically) {
        Text("Noted ${entries.size} things in the folder", style = T.bold, color = C.text, modifier = Modifier.weight(1f))
        Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text2), modifier = Modifier.size(20.dp))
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
internal fun MailLines(m: FolderMail, why: String, modifier: Modifier = Modifier, /** All of its folder: a mail without a subject is told by its conversation, one without words by its papers. */ mails: List<FolderMail> = emptyList()) = Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    val name = if (m.isPaper) {
        FolderPapers.title(m)
            ?: if (m.paper == FolderMail.SHARED) "Paper you added on ${FolderTrip.dayShort(Instant.ofEpochMilli(m.at).atZone(ZoneId.systemDefault()).toLocalDate())}"
            else m.subject.ifBlank { "Paper" }
    } else Conversations.title(m, mails).ifEmpty { "No subject" }
    Text(name, style = T.bold, color = C.text)
    if (!m.isPaper && m.why != FolderMail.UNREADABLE && Conversations.title(m.subject).isEmpty()) Text(ManyWords.opening(m, emptyList(), mails), style = T.body, color = C.text2)
    // A mail under Not sure about is never named by its address: its name, or only its day.
    Text(FolderWords.byline(m, why), style = T.small, color = C.text2)
    if (why.isNotEmpty()) Text(why, style = T.small, color = C.amberText)
}

@Composable
fun FolderRow(f: Folder, mails: List<FolderMail>, entries: List<FolderEntry>, onPage: (Long) -> Unit = toPage) {
    val ctx = LocalContext.current
    val lockRevision = AppLock.revision
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val locked = f.kind == Folder.HEALTH && AppLock.applies(ctx) && AppLock.shut(ctx)
    val today = LocalDate.now(); val big = bigText()
    val fresh = if (locked || f.state == Folder.CLOSED) 0 else FolderState.fresh(mails, f.seenAt).size
    val line = if (locked) "" else remember(f.state, f.told, mails, entries, today, big, fresh) { FolderWords.stands(f, FolderState(mails, entries, cancels = FolderTold.of(f).cancels, owed = FolderTold.of(f).owed), today, big, fresh) }
    DocumentCard(if (locked) HealthWords.lockedLibrary(f.shown) else f.shown, line, icon = Ic.Library, isNew = fresh > 0) { onPage(f.id) }
}

internal const val PEOPLE_CLOSE = "It stays here to read. Nothing can be added"
internal const val PEOPLE_DELETE = "With everybody in it. Your chats stay as they are"

/** A folder found in search, drawn as its row with the shown name. */
@Composable
internal fun FolderSearchRow(f: Folder) {
    val ctx = LocalContext.current; val dao = remember { FolderDesk.dao(ctx) }
    val mails by remember(f.id) { dao.mails(f.id) }.collectAsStateWithLifecycle(emptyList())
    val entries by remember(f.id) { dao.entries(f.id) }.collectAsStateWithLifecycle(emptyList())
    FolderRow(f, mails, entries)
}

/** The folders, on Chats or on the Folders page. The rule decides the rows and their order. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FolderShelf(home: Boolean = true, modifier: Modifier = Modifier, snack: SnackbarHostState? = null) {
    val ctx = LocalContext.current
    val dao = remember { FolderDesk.dao(ctx) }
    val scope = rememberCoroutineScope()
    val host = snack ?: remember { SnackbarHostState() }
    val all by remember { dao.shelf() }.collectAsStateWithLifecycle(null)
    val allMails by remember { dao.shelfMails().map { it as List<FolderMail>? } }.collectAsStateWithLifecycle(null)
    val allEntries by remember { dao.shelfEntries().map { it as List<FolderEntry>? } }.collectAsStateWithLifecycle(null)
    val busy by FolderDesk.busy.collectAsStateWithLifecycle(emptyMap())
    val boxes by remember { FolderDesk.boxesNow(ctx).map { it as FolderDesk.Boxes? } }.collectAsStateWithLifecycle(null)
    val shopDao = remember { ShopDesk.dao(ctx) }
    val shoppingIds by remember { shopDao.shoppingFolderIds() }.collectAsStateWithLifecycle(emptyList())
    val orderParents by remember { shopDao.orderParents() }.collectAsStateWithLifecycle(emptyList())
    val l = all ?: return
    val lockRevision = AppLock.revision
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    val big = bigText()
    val mailsBy = remember(allMails) { allMails.orEmpty().groupBy { it.folderId } }
    val entriesBy = remember(allEntries) { allEntries.orEmpty().groupBy { it.folderId } }
    val shelfLoaded = allMails != null && allEntries != null
    val shoppingSet = remember(shoppingIds) { shoppingIds.toSet() }
    val orderCounts = remember(orderParents) { orderParents.groupingBy { it }.eachCount() }
    val shut = AppLock.applies(ctx) && AppLock.shut(ctx)
    val items = remember(l, mailsBy, entriesBy, busy, boxes, today, shoppingSet, orderCounts, shut, lockRevision, settings.lockOn) {
        l.map { f ->
            folderItemOf(
                f, mailsBy[f.id].orEmpty(), entriesBy[f.id].orEmpty(), today,
                locked = f.kind == Folder.HEALTH && shut,
                busy = busy[f.id], shopping = f.id in shoppingSet, orders = orderCounts[f.id] ?: 0, boxes = boxes,
            )
        }
    }
    val byId = remember(l) { l.associateBy { it.id } }
    val rule = remember(items, big, home) {
        if (home) null else FolderShelfRules.page(items, today.toString())
    }
    val homeRule = remember(items, big, home) { if (home) FolderShelfRules.home(items, today.toString(), big) else null }
    // Order holds while Chats is shown, so a row never jumps under a finger.
    val held = remember { mutableStateOf<List<String>?>(null) }
    val homeRows = homeRule?.let { hr ->
        if (held.value == null && shelfLoaded) held.value = hr.rows.map { it.id }
        val order = held.value.orEmpty()
        hr.rows.sortedBy { r -> order.indexOf(r.id).takeIf { it >= 0 } ?: Int.MAX_VALUE }
    }.orEmpty()
    // The page too: a row changes its group when it must, but not its place among those that stay.
    val heldPage = remember { mutableStateOf<Map<String, Int>?>(null) }
    if (heldPage.value == null && shelfLoaded && rule != null) heldPage.value = rule.flatMap { it.rows }.withIndex().associate { (i, r) -> r.id to i }
    var whole by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Folder?>(null) }
    var sharing by remember { mutableStateOf<Folder?>(null) }
    val tidy: TidyHeld = viewModel()
    val density = LocalDensity.current
    @Composable fun drawRow(f: Folder, item: FolderItem) {
        key(f.id) {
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
            ) else listOfNotNull(
                MsgAction("Rename", spoken = "Rename folder ${f.shown}") { renaming = f },
                if (f.state == Folder.CLOSED) MsgAction("Open again", note = if (f.isPeople) "" else "New mail comes in again") { scope.launch { FolderDesk.reopen(ctx, f.id) } }
                else MsgAction("Close folder", note = if (f.isPeople) PEOPLE_CLOSE else "It stays here to read. No new mail comes in") { scope.launch { FolderDesk.close(ctx, f.id) } },
                MsgAction("Share as PDF", note = "One document. You see it first") { scope.launch { val m = holdsPrivate(ctx, f); AppLockUi.unlocked(ctx, m, PrivateWords.UNLOCK) { sharing = f } } }.takeUnless { f.isPeople },
                MsgAction("Delete folder", note = if (f.isPeople) PEOPLE_DELETE else "Your mailbox and chats stay as they are") { deleteNow() },
            )
            FolderShelfRow(f, item, actions, { renaming = f }, menu)
        }
    }
    val shelfBody: @Composable (Modifier) -> Unit = { m ->
    Column(m, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (home) {
            HeadingAction(
                Modifier.padding(top = 8.dp),
                heading = { Section("Folders") },
                action = if (l.isNotEmpty()) ({
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (tidyAvailable(ctx) && TidyAllRun.state is TidyAllState.Idle) {
                            TextAction("Tidy up", C.text, "Tidy up all folders") {
                                TidyAllRun.start(ctx)
                                tidy.begin()
                            }
                        }
                        TextAction("New folder", C.text, "New folder") { newFolder() }
                    }
                }) else null,
            )
            if (l.isEmpty()) Panel { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("A folder keeps one matter, such as a repair or a trip.", style = T.body, color = C.text)
                OutlineButton("New folder") { newFolder() }
            } }
            if (l.isNotEmpty() && tidyAvailable(ctx) && TidyAllRun.state !is TidyAllState.Idle) TidyAllRow { tidy.begin() }
            FaultLines(homeRule?.faults.orEmpty())
            homeRows.forEach { item -> byId[item.id.toLongOrNull()]?.let { f -> drawRow(f, item) } }
            if ((homeRule?.allFolders ?: 0) > 0) {
                AllFoldersRow(homeRule!!) { Links.wanted.value = Place.Folders }
            }
        } else {
            if (l.isNotEmpty() && tidyAvailable(ctx)) TidyAllRow { tidy.begin() }
            rule.orEmpty().forEach { g -> key(g.key) {
                Section(g.title, modifier = Modifier.padding(top = if (g.key == "needs") 4.dp else 12.dp, bottom = 4.dp))
                FaultLines(g.faults)
                val sorted = g.rows.sortedBy { heldPage.value?.get(it.id) ?: Int.MAX_VALUE }
                val rows = if (g.key == "closed" && !whole && sorted.size > 3) sorted.take(3) else sorted
                rows.forEach { item -> byId[item.id.toLongOrNull()]?.let { f -> drawRow(f, item) } }
                if (g.key == "closed" && rows.size < g.rows.size) TextAction("Show ${g.rows.size - rows.size} more closed", C.text) { whole = true }
            } }
        }
    }
    }
    if (snack == null) Box(modifier) {
        shelfBody(Modifier.fillMaxWidth())
        PassingMessage(host, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
    } else shelfBody(modifier)
    renaming?.let { f -> AppLockUi.UnderLock(f.kind == Folder.HEALTH) { RenameFolderSheet(f, onClose = { renaming = null }) { said, old ->
        renaming = null
        scope.launch { if (host.offerUndo(ctx, said)) FolderDesk.restoreGiven(ctx, f.id, old) }
    } } }
    sharing?.let { f ->
        val mails by remember(f.id) { dao.mails(f.id) }.collectAsStateWithLifecycle(emptyList())
        val entries by remember(f.id) { dao.entries(f.id) }.collectAsStateWithLifecycle(emptyList())
        val files by remember(f.id) { dao.files(f.id) }.collectAsStateWithLifecycle(emptyList())
        val state = remember(mails, entries) { FolderState(mails, entries) }
        val medical = remember(f, state, files, PrivatePapers.turn) { privateIn(ctx, f, state, files) }
        AppLockUi.UnderLock(f.kind == Folder.HEALTH || medical, { sharing = null }) { FolderShare(f, state, files) { sharing = null } }
    }
    if (tidy.open()) Dialog(onDismissRequest = tidy::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        CompositionLocalProvider(LocalDensity provides density) {
            Box(Modifier.fillMaxSize().background(C.bg)) {
                FolderTidyPage(0, tidy, all = true, onBack = tidy::close, onMade = { r ->
                    tidy.close()
                    scope.launch {
                        if (host.offerUndo(ctx, FolderTidy.doneLine(r.made, r.skipped))) {
                            withContext(Dispatchers.IO) { FolderDesk.work(ctx).undoMake(r) }
                        }
                    }
                }, onOpenFolder = toPage, onOpenMail = { fid, _ -> toPage(fid) })
            }
        }
    }
}

/** What a mailbox or the server wants, once above the folders that wait for it, with the way there. */
@Composable
private fun FaultLines(all: List<FolderFault>) {
    all.take(FolderShelfRules.FAULTS_SHOWN).forEach { f ->
        key(f.box, f.words) {
            Box(Modifier.clip(CardShape)) {
                Notice(C.amberBg, C.amber, { Text(f.words, style = T.small, color = C.text) }) {
                    TextAction(f.action, C.text, if (f.box.isEmpty()) f.action else "${f.action}. ${f.words}") { Links.wanted.value = when (f.action) {
                        FolderShelfRules.SIGN_IN -> Place.Mail(f.box)
                        FolderShelfRules.CONNECTIONS -> Place.Connections()
                        else -> Place.Settings()
                    } }
                }
            }
        }
    }
    FolderShelfRules.moreFaults(all).let { if (it.isNotEmpty()) TextAction(it, C.text, "$it, open Connections") { Links.wanted.value = Place.Connections() } }
}

/** The count stands beside the title. Without room for all of it the closed ones go first, then it takes the line below. */
@Composable
private fun AllFoldersRow(rule: FolderHome, onOpen: () -> Unit) {
    val big = bigText()
    val needs = rule.moreNeed > 0
    val style = if (needs) T.bold else T.small
    val measure = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape)
        .clickable(role = Role.Button, onClick = onOpen)
        .semantics(mergeDescendants = true) { contentDescription = "All folders, ${rule.countLine}. Button" }.padding(horizontal = 14.dp, vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
        val room = constraints.maxWidth
        val density = LocalDensity.current
        fun wide(s: String, st: TextStyle) = measure.measure(s, st, softWrap = false, maxLines = 1).size.width
        val rest = room - wide("All folders", T.bold) - with(density) { (12.dp + 12.dp + 16.dp).roundToPx() }
        val beside = if (big) null else listOf(rule.countLine, rule.countShort).firstOrNull { wide(it, style) <= rest }
        val below = if (beside != null) null else if (big && wide(rule.countLine, style) <= room) rule.countLine else rule.countShort
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("All folders", style = T.bold, color = C.text, modifier = Modifier.weight(1f))
                if (beside != null) Text(beside, style = style, color = if (needs) C.amberText else C.text2)
                Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(16.dp))
            }
            if (below != null) Text(below, style = style, color = if (needs) C.amberText else C.text2)
        }
    }
}

/** The row of the Folders shelf that reads every open folder again, and says what it found. */
@Composable
private fun TidyAllRow(onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val state = TidyAllRun.state
    val big = bigText()
    val title = "Tidy up all folders"
    val line = when (val s = state) {
        TidyAllState.Idle -> "Looks again at every open folder"
        is TidyAllState.Reading -> "Reading ${s.done} of ${s.total} folders"
        is TidyAllState.Ready -> when (s.proposals.size) {
            0 -> "Nothing to change"
            1 -> "1 change to look at"
            else -> "${s.proposals.size} changes to look at"
        }
        is TidyAllState.Failed -> s.message
    }
    val hasChanges = state is TidyAllState.Ready && state.proposals.isNotEmpty()
    Panel(Modifier.clip(CardShape).clickable(role = Role.Button) {
        if (state is TidyAllState.Idle || state is TidyAllState.Failed) TidyAllRun.start(ctx)
        onOpen()
    }) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!big) Image(rememberVectorPainter(Ic.Refresh), null, colorFilter = ColorFilter.tint(C.text2), modifier = Modifier.size(22.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = T.bold, color = C.text)
                if (hasChanges) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Lamp(C.amber)
                    Text(line, style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.text)
                } else Text(line, style = T.small, color = C.text2)
                if (state is TidyAllState.Reading) {
                    val fraction = if (state.total > 0) (state.done.toFloat() / state.total).coerceIn(0.04f, 1f) else 0.04f
                    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(C.line)) {
                        Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(C.amber))
                    }
                }
            }
            Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(16.dp))
        }
    }
}

/** Words about new mail beside the mark of something new, the one of a chat with an answer. */
@Composable
internal fun NewLine(words: String) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    val line = with(LocalDensity.current) { T.small.lineHeight.toDp() }
    Box(Modifier.height(line), contentAlignment = Alignment.Center) { Lamp(C.green) }
    Text(words, style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.text)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderShelfRow(f: Folder, item: FolderItem, actions: List<MsgAction>, onRename: () -> Unit, menu: MutableState<Boolean>) {
    val ctx = LocalContext.current
    val lockRevision = AppLock.revision
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val locked = f.kind == Folder.HEALTH && AppLock.applies(ctx) && AppLock.shut(ctx)
    val today = LocalDate.now(); val big = bigText()
    // The lock of this moment, not the one that the item was worked out with.
    val shown = remember(item, locked) { item.copy(locked = locked) }
    val line = remember(shown, today, big) { FolderShelfRules.stands(shown, today.toString(), big, above = true) }
    val isNew = FolderShelfRules.isNew(shown)
    val title = if (locked) HealthWords.lockedLibrary(f.shown) else f.shown
    val spoken = listOf(title, line).filter { it.isNotEmpty() }.joinToString(". ")
    Row(Modifier.fillMaxWidth().clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape).heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).focusRing(CardShape)
            .combinedClickable(role = Role.Button, onClickLabel = "open", onLongClickLabel = "More for ${if (locked) title else f.shown}", onLongClick = { menu.value = true }) { toPage(f.id) }
            .semantics(mergeDescendants = true) {
                contentDescription = spoken
                customActions = if (locked) listOf(CustomAccessibilityAction("More") { menu.value = true; true })
                    else listOf(CustomAccessibilityAction("Rename") { onRename(); true }, CustomAccessibilityAction("More") { menu.value = true; true })
            }.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            // The description above says all three, so they are not read a second time.
            IconListRow(Ic.Library, Modifier.fillMaxWidth(), tint = C.text, trailingReserve = 0.dp, spacing = 12.dp, alignTop = true, contentModifier = Modifier.clearAndSetSemantics {}) {
                Text(title, style = T.bold, color = C.text)
                if (line.isNotBlank()) {
                    val cut = if (big) line.indexOf(", ") else -1
                    if (isNew) NewLine(line.substring(0, if (cut > 0) cut + 1 else line.length)) else Text(line.substring(0, if (cut > 0) cut + 1 else line.length), style = T.small, color = C.text2)
                    if (cut > 0) Text(line.substring(cut + 2), style = T.small, color = C.text2)
                }
            }
        }
        Box(Modifier.padding(end = 4.dp)) { MoreMenu(actions, C.text2, "More for ${if (locked) title else f.shown}", menu) }
    }
}

private fun privateIn(ctx: android.content.Context, f: Folder, state: FolderState, files: List<FolderFile>) = PrivatePapers.covered(ctx, state, files, f.kind == Folder.BILLS, ZoneId.systemDefault(), LocalDate.now()).isNotEmpty()
/** Whether [f] holds private papers or, as Your bills, a medical bill: a PDF of it can hold them. */
private suspend fun holdsPrivate(ctx: android.content.Context, f: Folder): Boolean = withContext(Dispatchers.IO) {
    val dao = FolderDesk.dao(ctx); privateIn(ctx, f, FolderState(dao.mailsOnce(f.id), dao.entriesOnce(f.id)), dao.files(f.id).first())
}
