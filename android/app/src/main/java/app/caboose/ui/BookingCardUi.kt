package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.caboose.calendar.MomentCard
import app.caboose.cards.FactCard
import app.caboose.cards.FactCards
import app.caboose.folders.AgreementTerms
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderSpot
import app.caboose.folders.FolderState
import app.caboose.folders.FolderTold
import app.caboose.folders.RentalEnd
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** The booking of a card as the folder has it now. [moved]: a mail or the person gave it another day or time after the chat. A time for the same day is no move. */
internal class BookingNow(val card: MomentCard.Card, val entry: FolderEntry, val from: FolderMail?, val moved: Boolean) {
    companion object {
        /**
         * [start]: the day and time that the row of the card had, as "2026-12-29T13:14". A row of the end of a rental or a stay shows that end,
         * also when the entry is a part of its rental by now. Any other shows the start until that is over, and then the end.
         */
        fun of(ref: Long, start: String, state: FolderState, terms: AgreementTerms.Result, at: Instant): BookingNow? {
            val was = state.given.firstOrNull { it.id == ref } ?: return null
            // The entry that stands for it by now, also when that has the same time.
            val seen = HashSet<Long>(); val now = generateSequence(was) { e -> state.given.firstOrNull { it.id == e.replacedBy && seen.add(it.id) } }.last()
            val cards = state.dayTrip?.let { t -> (MomentCard.all(t, terms) + MomentCard.lost(t, terms)).filter { c -> c.entryId == now.id || now.id in c.sources } }.orEmpty()
            val said = cards.firstOrNull { c -> "${c.day}" == start.take(10) && start.drop(11).let { it == c.time.orEmpty() || it in c.times } }
            val end = cards.lastOrNull { it.role == "end" }?.takeIf { e -> said === e || said == null && "${e.day}" == start.take(10) && cards.none { it !== e && it.day == e.day } }
            val card = end ?: cards.firstOrNull { !it.closed && at < it.past } ?: cards.lastOrNull() ?: return null
            return BookingNow(card, now, state.mail(now), now.id != was.id && said == null && cards.none { "${it.day}" == start } && !card.cancelled)
        }
    }
}

/** One booking: the card of the trip page itself, with what the folder says now. Without the folder it is the row that was saved. */
@Composable
internal fun BookingCard(c: FactCard, open: Boolean, acts: CardActs) {
    val ctx = LocalContext.current; val zone = ZoneId.systemDefault()
    val row = c.rows.firstOrNull() ?: return; val id = row.folder.toLongOrNull() ?: 0L; val dao = remember { FolderDesk.dao(ctx) }
    val folder by remember(id) { dao.flow(id) }.collectAsState(null); val mails by remember(id) { dao.mails(id) }.collectAsState(null)
    val entries by remember(id) { dao.entries(id) }.collectAsState(null); val files by remember(id) { dao.files(id) }.collectAsState(emptyList())
    val f = folder?.takeIf { it.state != Folder.REMOVED && it.kind == Folder.TRIP }
    val told = remember(f?.told) { f?.let { FolderTold.of(it).cancels } }
    val state = remember(mails, entries, told) { FolderState(mails.orEmpty(), entries.orEmpty(), cancels = told) }
    val terms = remember(mails, entries) { AgreementTerms.of(entries.orEmpty(), mails.orEmpty()) }
    val clock = rememberNow()
    val booking = remember(f, state, terms, clock) { if (f == null) null else c.ref.toLongOrNull()?.let { BookingNow.of(it, row.start, state, terms, clock) } }
    val ask = if (f?.state != Folder.KEPT) null else state.rentalAsks.firstOrNull { "${it.entry.id}" == c.ref }
    if (booking == null && ask != null) {
        // Nobody knows yet what this one is, so the card asks what the trip page asks. The answer is given there.
        CardFrame(c.copy(title = "Rental car"), open) { CardRow("", RentalEnd.WHICH, ask.line) { Links.wanted.value = Place.Folder(id) } }
        return
    }
    if (booking == null) {
        // Not known yet, or gone: the words that were saved, which open nothing.
        CardFrame(c.copy(title = row.text), open) { CardRow(listOf(FactCards.dayHead(row, c, java.time.LocalDate.now()), FactCards.times(row)).filter { it.isNotEmpty() }.joinToString(", "), row.text, row.sub, onClick = null) }
        return
    }
    val go = { e: Long -> Links.wanted.value = Place.Folder(id, FolderSpot.entry(e)) }
    val slot = rememberBoardingSlot(ctx, f, state, files, terms, mails != null && entries != null, false, emptyMap()) { go(booking.entry.id) }
    val over = booking.card.closed || clock >= booking.card.past
    val trip = TripActs(false, { go(it.id) }, { go(it.id) }, { go(booking.entry.id) }, close = {})
    val title = booking.card.title
    // What is past needs no large card, and its codes are of no more use. A tap still opens it.
    val moved = @Composable { m: Modifier -> if (booking.moved) Text(movedWords(booking.from), style = T.bold, color = C.text, modifier = m) }
    val moment = @Composable { NextMomentCard(booking.card, state, files, trip, next = false, tickets = slot.on(booking.card)) }
    val way = @Composable { rule: Boolean -> CardRow("", f!!.shown, "Your trip", rule = rule) { go(booking.entry.id) } }
    // Open it is that card itself, without a second frame and its name twice.
    if (open && !over) Column(Modifier.fillMaxWidth().testTag("card-booking"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        moved(Modifier); moment(); Box(Modifier.cardBox()) { way(false) }
    } else CardFrame(c.copy(title = if (booking.card.cancelled) "$title, cancelled" else if (over) "$title, over" else title), false) {
        moved(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)); Box(Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) { moment() }; way(true)
    }
}

private fun movedWords(m: FolderMail?): String {
    if (m == null) return "Changed after this chat"
    val t = java.time.Instant.ofEpochMilli(m.at).atZone(ZoneId.systemDefault()).toLocalDateTime(); val now = LocalDateTime.now()
    return "Moved, by a mail from " + (if (t.toLocalDate() == now.toLocalDate()) "today" else FactCards.dayWords(t.toLocalDate(), now.toLocalDate())) + ", " + FactCards.clock(t)
}
