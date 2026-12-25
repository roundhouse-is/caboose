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
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import java.time.LocalDateTime
import java.time.ZoneId

/** The booking of a card as the folder has it now. [moved]: a mail or the person gave it another time after the chat. */
internal class BookingNow(val card: MomentCard.Card, val entry: FolderEntry, val from: FolderMail?, val moved: Boolean) {
    companion object {
        fun of(ref: Long, state: FolderState, terms: AgreementTerms.Result): BookingNow? {
            val was = state.given.firstOrNull { it.id == ref } ?: return null
            val now = state.changed(was) ?: was
            val card = state.dayTrip?.let { t -> MomentCard.all(t, terms).firstOrNull { c -> c.entryId == now.id || now.id in c.sources } } ?: return null
            return BookingNow(card, now, state.mail(now), now.id != was.id)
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
    val state = remember(mails, entries) { FolderState(mails.orEmpty(), entries.orEmpty()) }
    val terms = remember(mails, entries) { AgreementTerms.of(entries.orEmpty(), mails.orEmpty()) }
    val booking = remember(f, state, terms) { if (f == null) null else c.ref.toLongOrNull()?.let { BookingNow.of(it, state, terms) } }
    if (booking == null) {
        // Not known yet, or gone: the words that were saved, which open nothing.
        CardFrame(c.copy(title = row.text), open) { CardRow(listOf(FactCards.dayHead(row), FactCards.times(row)).filter { it.isNotEmpty() }.joinToString(", "), row.text, row.sub, onClick = null) }
        return
    }
    val go = { e: Long -> Links.wanted.value = Place.Folder(id, FolderSpot.entry(e)) }
    val slot = rememberBoardingSlot(ctx, f, state, files, terms, mails != null && entries != null, false, emptyMap()) { go(booking.entry.id) }
    val over = booking.card.closed || rememberNow() >= booking.card.past
    val trip = TripActs(false, { go(it.id) }, { go(it.id) }, { go(booking.entry.id) }, close = {})
    val title = booking.card.title
    // What is past needs no large card, and its codes are of no more use. A tap still opens it.
    val moved = @Composable { m: Modifier -> if (booking.moved) Text(movedWords(booking.from), style = T.bold, color = C.text, modifier = m) }
    val moment = @Composable { NextMomentCard(booking.card, state, files, trip, next = false, tickets = slot.on(booking.card)) }
    val way = @Composable { rule: Boolean -> CardRow("", f!!.shown, "Your trip", rule = rule) { go(booking.entry.id) } }
    // Open it is that card itself, without a second frame and its name twice.
    if (open && !over) Column(Modifier.fillMaxWidth().testTag("card-booking"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        moved(Modifier); moment(); Box(Modifier.cardBox()) { way(false) }
    } else CardFrame(c.copy(title = if (over) "$title, over" else title), false) {
        moved(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)); Box(Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) { moment() }; way(true)
    }
}

private fun movedWords(m: FolderMail?): String {
    if (m == null) return "Changed after this chat"
    val t = java.time.Instant.ofEpochMilli(m.at).atZone(ZoneId.systemDefault()).toLocalDateTime(); val now = LocalDateTime.now()
    return "Moved, by a mail from " + (if (t.toLocalDate() == now.toLocalDate()) "today" else FactCards.dayWords(t.toLocalDate(), now.toLocalDate())) + ", " + FactCards.clock(t)
}
