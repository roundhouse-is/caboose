package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.caboose.actions.DayList
import app.caboose.calendar.MomentCard
import app.caboose.folders.*
import app.caboose.place.MapLinks
import app.caboose.share.ShareFiles
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Times on the page are in minutes, so a look this often keeps them right. */
private const val TRIP_TICK_MS = 20_000L

/** What the rows of a trip can do. Nothing is changed in a closed folder. */
class TripActs(
    val open: Boolean,
    val show: (FolderEntry) -> Unit,
    val fix: (FolderEntry) -> Unit,
    val file: (FolderFile) -> Unit,
    val addOnDay: ((LocalDate) -> Unit)? = null,
    val openChat: ((Long) -> Unit)? = null,
    /** Changes planned stops, by the id of the entry, and says what was done, with Undo. Null where nothing can be changed. */
    val plan: ((String, Map<Long, StopMark>) -> Unit)? = null,
    /** The same for a planned stop with another name, address, day or time. */
    val change: ((String, FolderEntry) -> Unit)? = null,
    val takeOut: ((FolderEntry) -> Unit)? = null,
    /** The plan of a day. Null where nothing can be changed. */
    val day: DayActs? = null,
    val close: () -> Unit,
    /** What the person says is right of a booking that does not agree with its paper, see [BookingCompare]. */ val keep: ((FolderEntry, BookingCompare.Choice) -> Unit)? = null,
    /** Opens a new chat with these words in it, not sent. */ val ask: ((String) -> Unit)? = null,
    /** The person writes the missing time of the booking with this entry, of this kind. Null where nothing can be changed. */ val time: ((Long, String, LocalTime) -> Unit)? = null,
)

/** The time, which goes on while the page is looked at. */
@Composable
internal fun rememberNow(): Instant {
    var now by remember { mutableStateOf(app.caboose.agent.TripBuild.now()) }; val life = LocalLifecycleOwner.current
    LaunchedEffect(life) { life.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { now = app.caboose.agent.TripBuild.now(); delay(TRIP_TICK_MS) } } }
    return now
}

/** What of the doubtful bookings [ids] does not agree with their papers. With [acts] also the buttons that keep the right one, else in one line. */
@Composable
internal fun CompareNotes(state: FolderState, ids: List<Long>, acts: TripActs?, /** The row has **Edit** itself. */ edits: Boolean = false) {
    val notes = remember(state, ids) { state.given.filter { it.id in ids }.mapNotNull { e -> BookingCompare.of(e, state)?.let { e to it } }.distinctBy { it.second.lines } }
    notes.forEach { (e, n) -> if (acts == null) Text(n.line, style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.amberText) else CompareNote(e, n, acts, edits) }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun CompareNote(e: FolderEntry, n: BookingCompare.Note, acts: TripActs, edits: Boolean = false) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        n.lines.forEachIndexed { i, l -> Text(l, style = if (i == 0) T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) else T.body, color = if (i == 0) C.amberText else C.text) }
    }
    val keep = acts.keep
    if (!acts.open || keep == null || edits && n.choices.isEmpty()) return
    FlowRow(Modifier.padding(top = 2.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        n.choices.forEach { c -> OutlineButton(c.label, evenButton()) { keep(e, c) } }
        if (!edits && n.choices.none { it.entry != null }) OutlineButton("Edit", evenButton(), spoken = "Edit this booking") { acts.fix(e) }
    }
}

/** The short card. [leave]: "Leave by 10:55", where it is known. */
internal class Brief(val now: Instant, val today: LocalDate, val leave: String, /** Shows the ticket, when one is kept for it. */ val onTicket: (() -> Unit)? = null, val onOpen: () -> Unit)

/** The next booking as the top card: time, place, booking number in large type, bring, deposit and Call when known. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun NextMomentCard(card: MomentCard.Card, state: FolderState, files: List<FolderFile>, acts: TripActs, modifier: Modifier = Modifier, /** The person says that it is done. Null before its day. */ onClose: (() -> Unit)? = null, /** The card on top. Else it is what a row opens. */ next: Boolean = true, /** The codes of this booking, which the card then shows itself. */ tickets: CardTickets? = null,
    /** Not the first of the page, but the way there still counts. */ way: Boolean = next,
    /** On Chats and the Timetable: only what is needed now, and the rest is one tap away. */ brief: Brief? = null) {
    val ctx = LocalContext.current
    val primary = state.given.firstOrNull { it.id == card.entryId }
    val mail = primary?.let { state.mail(it) }
    // The full screen of a ticket has Open paper.
    val shown = tickets?.items.orEmpty().map { it.paperId }
    val own = there(files.filter { it.mailId in card.mails && tickets?.items.orEmpty().none { t -> t.fileId == it.id } }).take(3)
    // The paper and its file are one thing, so they have one button.
    val source = if (mail != null && (mail.id in shown || own.any { it.isOf(mail) })) "" else if (primary != null && primary.said && acts.openChat != null && primary.sourceId > 0L) "Open the chat" else if (primary == null || primary.said || primary.added || mail == null) "" else if (mail.isPaper) "Open the paper" else "Open the mail"
    val chat = primary != null && primary.said && acts.openChat != null && primary.sourceId > 0L
    val time = card.clock; val elsewhere = Ahead.onPhone(card, ZoneId.systemDefault()); val lost = card.cancelled
    val hasWay = card.directions.isNotBlank() && !lost
    val missing = card.ask?.takeIf { acts.open && acts.time != null }; var timing by rememberSaveable(card.entryId) { mutableStateOf(false) }
    if (missing != null && timing) TimeSheet(missing, { timing = false }) { t -> timing = false; acts.time?.invoke(card.entryId, card.legType, t) }
    // While boarding stands in the place of the time, the departure is only offered, and not on the short card.
    val offers = missing != null && missing.says.isEmpty() && brief == null
    val hasCall = card.phone.isNotBlank(); val pass = brief?.onTicket?.takeIf { !lost }; val leads = way; val leave = rememberLeave(card, brief == null && leads && acts.open && card.timed && !card.closed && !lost); val scope = rememberCoroutineScope()
    Panel(if (brief == null) modifier else modifier.clip(CardShape).clickable(role = Role.Button, onClickLabel = "Open the folder", onClick = brief.onOpen), border = if (lost) C.accent else if (next) C.amber else C.edge, fill = if (lost) C.redBg else if (next) C.amberBg else C.surface) {
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val buttons: @Composable () -> Unit = {
                if (own.isNotEmpty() || source.isNotBlank() || hasCall || hasWay || card.map.isNotBlank() || onClose != null || brief != null || offers) {
                    FlowRow(Modifier.padding(top = 4.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val lead: () -> Unit = { scope.launch { if (leads) followTo(ctx, card); directions(ctx, card.directions, leave.plan?.by) } }
                        val even = evenButton()
                        if (pass != null) PrimaryButton(TicketDesk.button(card), even, onClick = pass)
                        if (hasWay && tickets == null && pass == null) PrimaryButton("Directions", even, spoken = "Directions to ${card.placeLine}", onClick = lead)
                        if (hasCall && !hasWay && !lost && tickets == null && brief == null) PrimaryButton("Call", even, spoken = "Call ${card.phone}") { dial(ctx, card.phone) }
                        val open = { primary?.let { if (chat) acts.openChat?.invoke(it.sourceId) else acts.show(it) } }
                        val main = lost || !hasWay && !hasCall && tickets == null
                        if (brief != null && pass != null) OutlineButton("Open", even, spoken = "Open ${card.title}", onClick = brief.onOpen) else if (brief != null && !hasWay) PrimaryButton("Open", even, spoken = "Open ${card.title}", onClick = brief.onOpen)
                        if (source.isNotBlank() && main) PrimaryButton(source, even, spoken = source) { open() }
                        val ask = acts.ask?.takeIf { card.others.isNotEmpty() }
                        if (ask != null) OutlineButton(card.others, even, spoken = "${card.others}, opens a chat with the question") { ask(card.question) }
                        if (onClose != null) OutlineButton(card.closing, even, spoken = "${card.closing}: ${card.title}") { onClose() }
                        if (hasWay && (tickets != null || pass != null)) OutlineButton("Directions", even, spoken = "Directions to ${card.placeLine}", onClick = lead)
                        if (brief == null && hasCall && (hasWay || lost || tickets != null)) OutlineButton("Call", even, spoken = "Call ${card.phone}") { dial(ctx, card.phone) }
                        if (brief == null && card.map.isNotBlank() && !lost) OutlineButton("Map", even, spoken = "Map of ${card.map}") { map(ctx, card.map) }
                        if (offers) OutlineButton(MissingTime.ADD, even, spoken = missing!!.spoken) { timing = true }
                        own.forEach { f -> Box(even, contentAlignment = Alignment.Center) { FileAction(f, named = own.count { it.mime == f.mime } > 1, acts.file) } }
                        if (source.isNotBlank() && !main) Box(even, contentAlignment = Alignment.Center) { TextAction(source, C.text2, source) { open() } }
                    }
                }
            }
            // The short card at the largest text has its buttons before the details, so that the first one is on the screen.
            val early = brief != null && bigText(); val first = bigText() || card.day == rememberNow().atZone(ZoneId.systemDefault()).toLocalDate()
            val eve = brief != null && !lost && card.day == brief.today.plusDays(1)
            if (eve) Stencil("Tomorrow", color = C.text) else if (brief == null || lost || card.day != brief.today) Stencil((if (lost) "Cancelled: " else if (next) "Next: " else "") + (if (bigText()) shortDay(card.day) else day(card.day)), color = C.text)
            if (brief != null && !lost && !eve && card.timed) Stencil(DayList.until(card.at, brief.now).replaceFirstChar(Char::uppercase), color = C.text)
            if (time.isNotBlank()) Text(time, style = T.bold.copy(fontSize = if (bigText()) 34.sp else 42.sp, lineHeight = if (bigText()) 38.sp else 46.sp, textDecoration = if (lost) TextDecoration.LineThrough else null), color = if (lost) C.text2 else C.text)
            if (missing != null && missing.says.isNotEmpty()) NoTime(missing, 24) { timing = true }
            if (card.before.isNotBlank()) Struck("Was ${card.before}", "Before it was ${card.before}")
            // The clock of the place is large. That of the phone stands beside it only where the two differ.
            if (time.isNotBlank()) listOf(if (brief == null || elsewhere.isNotEmpty()) card.zone else "", elsewhere).filter { it.isNotEmpty() }.joinToString(", ").let { if (it.isNotEmpty()) Text(it, style = T.small, color = C.text) }
            Text(if (card.legType == Leg.CAR) street(card.title) else card.title, style = T.bold.copy(fontSize = if (bigText()) 22.sp else 24.sp, lineHeight = if (bigText()) 28.sp else 30.sp), color = C.text)
            if (card.both.isNotEmpty()) Text(card.both, style = T.bold.copy(fontSize = 22.sp, lineHeight = 28.sp), color = C.text)
            if (brief == null) CompareNotes(state, card.sources, acts)
            val two = remember(card, state) { if (brief == null) BookingCompare.card(card, state) else null }
            if (two != null && primary != null) CompareNote(primary, two, acts)
            Ahead.told(card).let { if (it.isNotEmpty()) Text(it, style = T.body, color = C.text) }
            if (brief != null) { if (brief.leave.isNotEmpty() && !lost) Text(brief.leave, style = T.bold.copy(fontSize = 22.sp, lineHeight = 28.sp), color = C.text) } else if (leads && !lost) LeaveLines(card, leave, rememberNow())
            if (early) buttons()
            // On its day, and at the largest text, the code and its button come before the details.
            if (tickets != null && first) CardTicket(card, tickets, state, acts)
            if (card.way.isNotBlank()) Text(card.way, style = T.body, color = C.text)
            if (card.gateLine.isNotBlank()) Text(card.gateLine, style = T.body, color = C.text)
            if (card.coverLine.isNotBlank()) Text(card.coverLine, style = T.body, color = C.text)
            // The ticket below names its own traveller and seat.
            if (tickets == null && (brief == null || card.legType in Leg.ways)) card.people.forEach { Text(it, style = T.body, color = C.text) }
            if (card.elsewhere.isNotBlank()) Text(card.elsewhere, style = T.bold, color = C.text)
            if (card.companyShown.isNotBlank()) Text(card.companyShown, style = T.bold, color = C.text)
            if (card.placeShown.isNotBlank()) Text(card.placeShown, style = T.body, color = C.text)
            if (card.address.isNotBlank()) Text(card.address, style = T.body, color = C.text)
            if (card.found.isNotBlank() && brief == null) Text(card.found, style = T.small, color = C.text)
            if (card.booking.isNotBlank()) Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text("Booking number", style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.text2)
                Text(card.booking, style = T.mono.copy(fontSize = if (bigText()) 27.sp else 32.sp, lineHeight = if (bigText()) 33.sp else 38.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.text, modifier = Modifier.fillMaxWidth())
            }
            if (card.bring.isNotEmpty() && brief == null) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Bring", style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.text2)
                card.bring.forEach { Text(it, style = T.bold, color = C.text) }
            }
            if (card.deposit.isNotBlank() && brief == null) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Deposit", style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.text2)
                Text(card.deposit, style = T.bold, color = C.text)
            }
            if (card.fuel.isNotBlank() && brief == null) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Fuel", style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.text2)
                Text(card.fuel, style = T.bold, color = C.text)
            }
            if (card.agreed.isNotEmpty() && brief == null) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Agreed", style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.text2)
                card.agreed.forEach { Text(it, style = T.body, color = C.text) }
            }
            if (card.hours.isNotBlank() && brief == null) Text("Opening hours: ${card.hours}", style = T.body, color = C.text)
            if (card.change.isNotBlank() && (brief == null || card.short)) Text(card.change, style = if (card.short) T.bold else T.body, color = if (card.short) C.amberText else C.text)
            if (card.after.isNotBlank() && brief == null) {
                Text("After that${card.after}", style = T.body, color = C.text)
                CompareNotes(state, card.afterSources, null)
            }
            if (tickets != null && !first) CardTicket(card, tickets, state, acts)
            if (!early) buttons()
        }
    }
}

/** What is next on the journey, and what a change did to it. Without [showNext] the page has [NextMomentCard] for what is next. */
@Composable
internal fun TripTop(t: FolderTrip, now: Instant, files: List<FolderFile>, acts: TripActs, showNext: Boolean = true) {
    val next = t.next(now); val over = t.over(now)
    if (over && acts.open) Panel { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("This trip is over. If nothing more is to come, such as a refund, you can close the folder. It stays here to read.", style = T.body, color = C.text)
        OutlineButton("Close folder", onClick = acts.close)
    } }
    if (next.isEmpty()) { if (!over) Text(t.said(now), style = T.body, color = C.text) } else if (showNext) Panel(border = C.amber, fill = C.amberBg) {
        val first = next[0]
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Stencil("Next: " + (if (bigText()) shortDay(first.day) else day(first.day)), color = C.text)
            Text(if (first.stop.leg.type == Leg.CAR) street(first.words) else first.words, style = T.bold.copy(fontSize = 22.sp, lineHeight = 28.sp), color = C.text)
            CompareNotes(t.state, listOf(first.stop.entry.id), acts)
            if (first.words.any(Char::isDigit) && first.stop.time != null) Text(zone(first), style = T.small, color = C.text)
            if (!first.words.contains(first.stop.leg.title(first.stop.entry.words)) && first.stop.leg.moves) Text(first.stop.leg.title(first.stop.entry.words), style = T.body, color = C.text)
            if (first.stop.leg.type == Leg.CAR) Branch(first.stop.leg, first.ends)
            next.getOrNull(1)?.let {
                Text("After that${if (it.day == first.day) "" else ", " + day(it.day).let { d -> if (d.startsWith("To")) d.replaceFirstChar(Char::lowercase) else d }}: ${it.words}", style = T.body, color = C.text)
                CompareNotes(t.state, listOf(it.stop.entry.id), null)
            }
            StopActions(t, first.stop, files, acts, ends = first.ends, card = true)
        }
    }
    t.tight(now).forEach { x -> Panel(border = C.amber) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Less time between two parts", style = T.bold, color = C.amberText)
        Text(x.words, style = T.body, color = C.text)
        Text(listOf(x.arrives, x.leaves).map { it.leg.title(it.entry.words) }.joinToString(", then "), style = T.small, color = C.text2)
    } } }
}

/** Each day of the journey. Those that are over are out of the way. */
@Composable
internal fun TripDays(t: FolderTrip?, now: Instant, files: List<FolderFile>, acts: TripActs, planned: DayStops = DayStops(), mark: (Long) -> Modifier = { Modifier }) {
    var adding by remember { mutableStateOf<List<Stop>?>(null) }; val calendar = acts.open && t != null && tripCalendarOn()
    val days = remember(t, planned) { val l = t?.days.orEmpty(); l + (planned.days - l.map { it.day }.toSet()).map { TripDay(it, emptyList()) } }.sortedBy { it.day }
    val today = now.atZone(ZoneId.systemDefault()).toLocalDate(); val current = t?.let { it.days.getOrNull(it.current(now)) }?.day
    val from = days.indexOfFirst { d -> current != null && d.day >= current || d.day >= today && d.day in planned.days }.coerceAtLeast(0); var all by rememberSaveable { mutableStateOf(false) }
    if (from > 0 && !all) OutlineButton(if (from == 1) "Show the day before" else "Show the $from days before") { all = true }
    val shownSources = HashSet<Long>()
    days.drop(if (all) 0 else from).forEach { d ->
        TripDayPart(planned.day(d.day, d.rows), now, acts, planned) { r -> Box(mark(r.stop.entry.id)) { StopRow(t!!, r, files, acts, today, showFrom = shownSources.add(sourceKey(r.stop))) } }
    }
    if (calendar && t != null && !t.over(now)) OutlineButton(if (bigText()) "Add to calendar" else "Add the trip to your calendar") { adding = t.days.flatMap { it.rows }.filter { !it.ends }.map { it.stop } }
    adding?.let { l -> TripCalendar(l) { adding = null } }
}

/** A day and its Add: beside it at normal text, and under it at the largest so the day stays on one line. */
@Composable
internal fun TripDayHead(day: LocalDate, acts: TripActs, sunset: String = "") {
    val words: @Composable () -> Unit = { Column {
        Text(FolderTrip.on(day), style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text, modifier = Modifier.semantics { heading() })
        if (sunset.isNotEmpty()) Text("Sunset $sunset", style = T.small, color = C.text2)
    } }
    if (bigText()) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        words()
        if (acts.open && acts.addOnDay != null) TextAction("Add", C.accentText, "Add to ${FolderTrip.on(day)}") { acts.addOnDay.invoke(day) }
    } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { words() }
        if (acts.open && acts.addOnDay != null) TextAction("Add", C.accentText, "Add to ${FolderTrip.on(day)}") { acts.addOnDay.invoke(day) }
    }
}

/** The mail or entry a row's provenance names, so it stands once per mail on a screen. */
private fun sourceKey(s: Stop): Long = if (s.entry.source == FolderEntry.MAIL && s.entry.sourceId != 0L) s.entry.sourceId else -s.entry.id

/** The Not booked yet part for the page: gaps and ticket terms whose train could not be read, with Add it. */
@Composable
internal fun TripNotBooked(id: Long, folder: Folder?, plan: TripPlan, phase: TripPhase, today: LocalDate, open: Boolean, tripData: TripData, terms: AgreementTerms.Result, state: FolderState, snack: SnackbarHostState) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val missing = remember(terms, state) { TripTickets.missing(terms, state) }
    var missingAdd by remember { mutableStateOf<TripTickets.Missing?>(null) }
    TripGaps(plan, phase, today, open, missing, onAddMissing = if (open) ({ m -> missingAdd = m }) else null) { g ->
        scope.launch { val old = FolderDesk.setTrip(ctx, id, tripData.copy(hidden = tripData.hidden + g.key)); if (snack.offerUndo(ctx, "Kept: you have a place for that night.")) FolderDesk.setTrip(ctx, id, old) }
    }
    val m = missingAdd
    if (m != null && folder != null) FolderAddHost(id, folder, AddChoice.Event, m.day, m, null, { missingAdd = null }, snack)
}

/** What is not booked yet, said once: all of it before the trip, and only the gaps of today during it. */
@Composable
internal fun TripGaps(plan: TripPlan, phase: TripPhase, today: LocalDate, open: Boolean, missing: List<TripTickets.Missing> = emptyList(), onAddMissing: ((TripTickets.Missing) -> Unit)? = null, onHide: (TripGap) -> Unit) {
    val gaps = when (phase.name) { TripPhase.BEFORE -> plan.gaps; TripPhase.DURING -> plan.gaps.filter { it.day == today }; else -> emptyList() }
    val tickets = if (phase.name == TripPhase.AFTER) emptyList() else missing
    if (gaps.isEmpty() && tickets.isEmpty()) return
    Panel(border = C.amber) { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Not booked yet", style = T.bold, color = C.amberText, modifier = Modifier.semantics { heading() })
        gaps.forEach { g -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(g.words, style = T.body, color = C.text)
            if (open && g.canHide) OutlineButton("I have a place", spoken = "I have a place for ${FolderTrip.on(g.day)}") { onHide(g) }
        } }
        tickets.forEach { m -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val words = TripTickets.line(m)
            Text(words, style = T.body, color = C.text)
            if (open && onAddMissing != null) OutlineButton("Add it", spoken = "Add it: $words") { onAddMissing(m) }
        } }
    } }
}

/**
 * The days under their stops, with the days that nothing is booked on. Before the trip the first two days are open, during it today, after it
 * none; the rest waits behind one button.
 */
@Composable
internal fun TripPlanDays(plan: TripPlan, phase: TripPhase, today: LocalDate, t: FolderTrip?, now: Instant, files: List<FolderFile>, acts: TripActs, planned: DayStops = DayStops(), mark: (Long) -> Modifier = { Modifier }) {
    var adding by remember { mutableStateOf<List<Stop>?>(null) }; val calendar = acts.open && t != null && tripCalendarOn()
    var all by rememberSaveable { mutableStateOf(false) }
    val flat = plan.sections.flatMap { s -> s.days.map { s to it } }
    val shown = if (all) flat else when (phase.name) { TripPhase.BEFORE -> flat.take(2); TripPhase.DURING -> flat.filter { it.second.day == today }; TripPhase.AFTER -> emptyList(); else -> flat }
    val shownSources = HashSet<Long>()
    plan.sections.forEach { s ->
        val mine = shown.filter { it.first === s }; if (mine.isEmpty()) return@forEach
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(s.title, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.padding(top = 4.dp).semantics { heading() })
        mine.forEach { (_, d) ->
            val rows = t?.days?.firstOrNull { it.day == d.day }?.rows.orEmpty()
            // The way of a hop day is its first row under the stop that it leads to, but a planned day is in the order of its times.
            TripDayPart(planned.day(d.day, if (d.day in planned.days) rows else rows.sortedByDescending { it.stop.entry.id == d.hop }), now, acts, planned) { r ->
                Box(mark(r.stop.entry.id)) { StopRow(t!!, r, files, acts, today, showFrom = shownSources.add(sourceKey(r.stop))) }
            }
        }
        }
    }
    if (flat.size > shown.size) OutlineButton(if (phase.name == TripPhase.AFTER) "Show the days" else "Show the other ${flat.size - shown.size} days") { all = true }
    // The person can have planned a day that the trip does not have any more. It must not be lost.
    val loose = (planned.days - flat.map { it.second.day }.toSet()).sorted()
    if (loose.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Outside the days of the trip", style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.padding(top = 4.dp).semantics { heading() })
        loose.forEach { d -> TripDayPart(planned.day(d, emptyList()), now, acts, planned) {} }
    }
    if (calendar && t != null && phase.name != TripPhase.AFTER) OutlineButton(if (bigText()) "Add to calendar" else "Add the trip to your calendar") { adding = t.days.flatMap { it.rows }.filter { !it.ends }.map { it.stop } }
    adding?.let { l -> TripCalendar(l) { adding = null } }
}

/** "Today" or "Tomorrow", else "Thu 24 Dec", for the Next label at the largest text. */
private fun shortDay(d: LocalDate): String = when (ChronoUnit.DAYS.between(LocalDate.now(), d)) { 0L -> "Today"; 1L -> "Tomorrow"; else -> TripFrame.short(d) }
/** "Today, Friday 19 March", by the calendar of the phone. */
private fun day(d: LocalDate): String = when (ChronoUnit.DAYS.between(LocalDate.now(), d)) { 0L -> "Today, "; 1L -> "Tomorrow, "; else -> "" } + FolderTrip.on(d)
private fun zone(m: Moment): String = Zones.shown(if (m.words.startsWith("Lands") || m.words.startsWith("Arrives")) m.stop.leg.to.zone else m.stop.leg.from.zone).replaceFirstChar(Char::uppercase)

@Composable
private fun StopRow(t: FolderTrip, r: TripRow, files: List<FolderFile>, acts: TripActs, today: LocalDate, showFrom: Boolean = true) {
    if (r.ends && (r.stop.leg.type == Leg.CAR || r.stop.leg.type == Leg.STAY) && !r.stop.leg.cancelled) return ReturnRow(t, r.stop, files, acts)
    val s = r.stop; val l = s.leg; val title = l.title(s.entry.words); val stay = l.type == Leg.STAY; val car = l.type == Leg.CAR
    // Nobody writes the time of what is over.
    val ask = remember(t, s, today) { if (r.ends || !acts.open || acts.time == null || s.day < today) null else MissingTime.of(s, t.state) }; var timing by rememberSaveable(s.entry.id) { mutableStateOf(false) }
    if (ask != null && timing) TimeSheet(ask, { timing = false }) { x -> timing = false; acts.time?.invoke(s.entry.id, l.type, x) }
    val rowMod = if (s.entry.said || s.entry.added) {
        if (acts.open) Modifier.opens("edit") { acts.fix(s.entry) } else Modifier.line()
    } else Modifier.opens("open its mail") { acts.show(s.entry) }
    Column(Modifier.fillMaxWidth()) {
            Column(rowMod, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (l.cancelled) Text("Cancelled", style = T.bold, color = C.amberText)
                if (ask != null && ask.says.isNotEmpty()) NoTime(ask, 18) { timing = true }
                // Boarding is all that is known of the time, so it stands in its place.
                val boards = if (r.ends || l.cancelled) null else s.boards
                val time = if (r.ends) s.endTime?.toString() else s.time?.toString() ?: boards?.let { "Boarding $it" }; val z = if (r.ends) Zones.shown(l.last.zone) else MissingTime.zone(s)
                val old = if (r.ends || l.cancelled) "" else s.before
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    if (time != null) Text((if (r.ends) "By " else if (stay) "From " else "") + time, style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = if (l.cancelled) C.text2 else C.text, textDecoration = if (l.cancelled) TextDecoration.LineThrough else null)
                    if (old.isNotEmpty()) { val o = was(old, s.day); Text("Was $o", style = T.small, color = C.text2, textDecoration = TextDecoration.LineThrough, modifier = Modifier.semantics { contentDescription = "Was $o" }) }
                    if (time != null) Text(z, style = T.small, color = C.text2)
                }
                Text(if (r.ends) (if (car) street(l.giveBack()) else "Check out: ${l.name.ifEmpty { title }}") else if (car) street(l.pickUp()) else if (stay) "Check in: ${l.name.ifEmpty { title }}" else title, style = T.bold, color = if (l.cancelled) C.text2 else C.text)
                CompareNotes(t.state, listOf(s.entry.id), acts, edits = true)
                if (!r.ends && s.coverLine.isNotEmpty()) Text(s.coverLine, style = T.body, color = C.text)
                if (car) Branch(l, r.ends)
                else if (l.moves) {
                    if (l.from.known || l.from.terminal.isNotEmpty() || l.from.gate.isNotEmpty()) Text(listOf(if (l.from.known) "From ${l.from.shown}" else "", more(l.from, l.type)).filter { it.isNotEmpty() }.joinToString(", ").replaceFirstChar(Char::uppercase), style = T.body, color = C.text)
                    if (l.boards.isNotEmpty() && boards == null && !l.cancelled) Text("Boarding ${l.boards}", style = T.body, color = C.text)
                    if (l.closes.isNotEmpty() && !l.cancelled) Text("Gate closes ${l.closes}", style = T.body, color = C.text)
                    if (!l.cancelled) Lands(s)
                } else if (!r.ends) {
                    if (l.from.shown.isNotEmpty() && l.from.shown != l.name) Text(l.from.shown, style = T.body, color = C.text)
                    if (s.endTime != null && !stay && !car) Text("Until ${s.endTime}", style = T.body, color = C.text)
                }
                if (l.from.address.isNotEmpty() && !l.moves && !car) Text(if (r.ends) l.last.address.ifEmpty { l.from.address } else l.from.address, style = T.body, color = C.text)
                val who = l.people.map { p -> listOf(p.name, if (p.seat.isEmpty()) "" else "seat\u00a0${p.seat}").filter { it.isNotEmpty() }.joinToString(", ") }
                if (!r.ends && l.booking.isNotEmpty()) BookingChips(s.entry.id, l.booking)
                if (!r.ends && who.isNotEmpty()) Text(who.joinToString("; "), style = T.small, color = C.text2)
                val fromText = t.from(s)
                if (showFrom && fromText.isNotEmpty()) Text(fromText, style = T.small, color = C.text2)
                if (s.entry.mine && !s.entry.said && !s.entry.added) Text(if (MissingTime.wrote(s.entry)) MissingTime.WROTE else "You wrote this", style = T.small, color = C.text2)
            }
            Box(Modifier.padding(start = 14.dp, end = 4.dp)) { StopActions(t, s, if (r.ends || l.cancelled) emptyList() else files, acts, r.ends, l.cancelled, today = today, onTime = if (ask != null && ask.says.isEmpty()) ({ timing = true }) else null) }
    }
}

/** What stands where the time of a booking would stand, and the button that asks for it. */
@Composable
private fun NoTime(ask: MissingTime.Ask, size: Int, onAdd: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(ask.says, style = T.bold.copy(fontSize = size.sp, lineHeight = (size + 6).sp), color = C.amberText)
    OutlineButton(MissingTime.ADD, Modifier.padding(bottom = 4.dp), spoken = ask.spoken, onClick = onAdd)
}

/** The return of a car or the check-out of a stay, which one goes and looks for: its time and one word. A tap opens what the card says on the day before, with **Call**. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ReturnRow(t: FolderTrip, s: Stop, files: List<FolderFile>, acts: TripActs) {
    var open by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.opens("open the time, the place and the telephone") { open = true }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(listOf(s.endTime?.toString().orEmpty(), if (s.leg.type == Leg.STAY) "Check out" else "Return the car").filter { it.isNotEmpty() }.joinToString(" "), style = T.body, color = C.text)
            CompareNotes(t.state, listOf(s.entry.id), null)
        }
        Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp))
    }
    val card = (if (open) remember(t) { MomentCard.returns(t, AgreementTerms.of(t.state.given, t.state.mails), s.entry.id) } else null) ?: return
    // A mail or a chat opens under the sheet, so it goes first.
    val own = TripActs(acts.open, { open = false; acts.show(it) }, acts.fix, { open = false; acts.file(it) }, openChat = acts.openChat?.let { go -> { id -> open = false; go(id) } }, close = acts.close, keep = acts.keep?.let { go -> { e, c -> open = false; go(e, c) } }, time = acts.time)
    ModalBottomSheet(onDismissRequest = { open = false }, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp)) { NextMomentCard(card, t.state, files, own, next = false) }
    }
}

/** A rental's opening hours, and where its address came from when no mail gave it. The street is in the line above. */
@Composable
private fun Branch(l: Leg, ends: Boolean) {
    val b = l.branch(ends)
    if (!ends && b.hours.isNotEmpty()) Text("Opening hours: ${b.hours}", style = T.body, color = C.text)
    RentalBranch.found(b).takeIf { it.isNotEmpty() }?.let { Text(it, style = T.small, color = C.text) }
}

/** "4 Harbour Road" never breaks after its number. */
private fun street(s: String) = s.replace(Regex("(?<=\\b\\d{1,5}[a-zA-Z]?) "), "\u00a0")

/** Opens the phone's map at [place], or copies it where there is none. */
private fun map(ctx: android.content.Context, place: String) {
    if (!ShareFiles.start(ctx, android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(MapLinks.geo(place))), false)) copyText(ctx, place)
}

/** Opens the phone's map with the way to [to], an address or a position. */
internal fun directions(ctx: android.content.Context, to: String, by: Leave.By? = null) {
    fun view(u: String) = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u))
    if (!ShareFiles.start(ctx, view(MapLinks.directions(to, (by ?: Leave.By.CAR).maps)), false) && !ShareFiles.start(ctx, view(MapLinks.geo(to)), false)) copyText(ctx, to)
}

/** "Booking" with its numbers as chips: a tap copies one, a hold opens its sheet. The rest of the booking's numbers are in Numbers. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun BookingChips(id: Long, booking: String) {
    val chips = LocalChips.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text("Booking", style = T.small, color = C.text2)
        booking.split(", ").filter { it.isNotBlank() }.forEach { b ->
            val key = "day:$id:$b"
            if (chips == null) Text(b, style = T.small, color = C.text2)
            else CopyChip(b, key, chips, Modifier.combinedClickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "copy", onLongClickLabel = Chips.more(b), onLongClick = { chips.hold(b, key) }) { chips.copy(b, key) }
                .semantics { contentDescription = "Booking $b" })
        }
    }
}

private fun more(p: Spot, type: String) = listOf(if (p.terminal.isEmpty()) "" else "terminal ${p.terminal}", if (p.gate.isEmpty()) "" else (if (type == Leg.FLIGHT) "gate ${p.gate}" else "platform ${p.gate}")).filter { it.isNotEmpty() }.joinToString(", ")
/** An old time beside the new one, with its day only when that is another one. */
private fun was(old: String, day: LocalDate): String { val d = FolderCheck.date(old); val t = FolderCheck.time(old) ?: FolderTrip.clock(old); return listOfNotNull(d?.takeIf { it != day || t == null }?.let(FolderTrip::short), t?.toString()).joinToString(", ") }

@Composable
private fun Struck(text: String, spoken: String) = Text(text, style = T.body, color = C.text2, textDecoration = TextDecoration.LineThrough, modifier = Modifier.semantics { contentDescription = spoken })

@Composable
private fun Lands(s: Stop) {
    val l = s.leg; val word = if (l.type == Leg.FLIGHT) "Lands" else "Arrives"; val to = listOf(if (l.to.known) "in ${l.to.shown}" else "", more(l.to, l.type)).filter { it.isNotEmpty() }.joinToString(", ")
    if (s.endTime == null) {
        if (s.endBefore.isNotEmpty()) Text("The newer mail does not say when it arrives. Before the change it was ${was(s.endBefore, s.day)}.", style = T.small, color = C.text2)
        else if (to.isNotEmpty()) Text("To ${to.removePrefix("in ")}", style = T.body, color = C.text)
        return
    }
    val day = s.endDay; val other = if (day != null && day != s.day) "${FolderTrip.on(day)}, " else ""
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text("$word $other${s.endTime} $to".trim(), style = T.body, color = C.text)
        if (s.endBefore.isNotEmpty()) was(s.endBefore, day ?: s.day).let { Struck(it, "Before it was $it") }
        Text(Zones.shown(l.to.zone), style = T.small, color = C.text2)
    }
    if (day == null) Text("The mail does not say on which day.", style = T.small, color = C.text2)
}

/** The map, the dialler, the tickets and the booking number. All of it works without a connection, as far as the other app does. */
@Composable
private fun StopActions(t: FolderTrip, s: Stop, files: List<FolderFile>, acts: TripActs, ends: Boolean = false, cancelled: Boolean = false, card: Boolean = false, today: LocalDate? = null, /** The time is missing, and boarding stands in its place. */ onTime: (() -> Unit)? = null) {
    val ctx = LocalContext.current; val l = s.leg; val at = if (ends) l.last else l.from
    if (l.type == Leg.CAR) return RentalActions(t, s, acts, ends, cancelled, card, today)
    val mails = t.mails(s); val own = there(if (cancelled) emptyList() else files.filter { it.mailId in mails })
    val place = if (cancelled) "" else if (l.moves) TripFrame.stop(l.type, at) else listOf(l.name, at.address.ifEmpty { at.name }).filter { it.isNotEmpty() }.distinct().joinToString(", ").takeIf { at.address.isNotEmpty() || at.name.isNotEmpty() }.orEmpty()
    val hasSourceAction = !s.entry.added && (!s.entry.said || (acts.openChat != null && s.entry.sourceId > 0L))
    if (own.isEmpty() && place.isEmpty() && at.phone.isEmpty() && !hasSourceAction && (card || !acts.open)) return
    // On the NEXT card they are buttons, with room between; in the timetable the words of a text button stand 8 dp inside of it, and
    // there they line up with the rest.
    @Composable fun act(text: String, spoken: String, run: () -> Unit) = if (card) OutlineButton(text, spoken = spoken, onClick = run) else TextAction(text, C.text, spoken, run)
    FlowRow(if (card) Modifier.padding(top = 4.dp, bottom = 8.dp) else Modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(if (card) 8.dp else 4.dp), verticalArrangement = Arrangement.spacedBy(if (card) 8.dp else 0.dp)) {
        own.take(3).forEach { f -> FileAction(f, named = own.count { it.mime == f.mime } > 1, acts.file) }
        if (place.isNotEmpty()) act("Map", "Map of $place") { map(ctx, place) }
        if (!cancelled && at.phone.isNotEmpty()) act("Call", "Call ${at.phone}") { dial(ctx, at.phone) }
        if (s.entry.said && acts.openChat != null && s.entry.sourceId > 0L) act("Open the chat", "Open the chat") { acts.openChat.invoke(s.entry.sourceId) }
        else if (!s.entry.said && !s.entry.added && s.entry.source == FolderEntry.MAIL && t.state.mail(s.entry).let { m -> m == null || own.take(3).none { it.isOf(m) } }) act(if (t.paper(s)) "Open the paper" else "Open the mail", "Open source") { acts.show(s.entry) }
        if (onTime != null) act(MissingTime.ADD, MissingTime.of(s)?.spoken ?: MissingTime.ADD, onTime)
        if (!card && acts.open) act("Edit", MissingTime.edit(l, s.entry.words)) { acts.fix(s.entry) }
    }
}

/** A rental has the mail, and Directions to the branch's address as the main one. On its day also the telephone of the branch, which is in Numbers before. In the days **Edit** comes last. */
@Composable
private fun RentalActions(t: FolderTrip, s: Stop, acts: TripActs, ends: Boolean, cancelled: Boolean, card: Boolean, today: LocalDate?) {
    val ctx = LocalContext.current; val to = if (cancelled) "" else s.leg.directions(ends)
    val chat = s.entry.said && acts.openChat != null && s.entry.sourceId > 0L; val mail = !s.entry.said && !s.entry.added && s.entry.source == FolderEntry.MAIL
    val source = if (chat) "Open the chat" else if (mail) (if (t.paper(s)) "Open the paper" else "Open the mail") else ""
    val open = { if (chat) acts.openChat?.invoke(s.entry.sourceId) else acts.show(s.entry) }
    val where = s.leg.desk(ends)
    val phone = if (cancelled || today != (if (ends) s.endDay else s.day)) "" else s.leg.branch(ends).phone
    if (source.isEmpty() && to.isEmpty() && (card || !acts.open)) return
    if (card) ButtonPair(Modifier.padding(top = 4.dp, bottom = 8.dp), even = false) {
        if (source.isNotEmpty()) OutlineButton(source, spoken = source) { open() }
        if (to.isNotEmpty()) PrimaryButton("Directions", spoken = "Directions to $where") { directions(ctx, to) }
    } else FlowRow(Modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (source.isNotEmpty()) TextAction(source, C.text, source) { open() }
        if (to.isNotEmpty()) TextAction("Directions", C.accentText, "Directions to $where") { directions(ctx, to) }
        if (phone.isNotEmpty()) TextAction("Call", C.text, "Call $phone") { dial(ctx, phone) }
        if (acts.open) TextAction("Edit", C.text, MissingTime.edit(s.leg, s.entry.words)) { acts.fix(s.entry) }
    }
}
