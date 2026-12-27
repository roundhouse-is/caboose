package app.caboose.folders

import app.caboose.calendar.BringLines
import app.caboose.calendar.MomentCard
import java.time.Instant
import java.time.LocalDate

/**
 * Which ticket belongs to a booking and a moment. It takes the bookings and the codes of a folder and no page, so that every place that names
 * a booking can offer its ticket. A paper whose codes are not read, or whose file is gone, has no ticket here, and its button stays.
 */
class TicketDesk private constructor(val deck: BoardingPassDeck, private val lost: Set<Long>, private val now: Instant) {
    /** The tickets that [card] shows itself, one for each code. A code that fits the booking for sure goes before one that may be old. */
    fun on(card: MomentCard.Card?): List<BoardingPassItem> {
        if (card == null || !deck.visible || card.legType !in Leg.ways) return emptyList()
        val fits = deck.passes.filter { p -> p.paperId !in lost && p.entries.any { it in card.sources } }
        return fits.filter { !differs(card, it) }.ifEmpty { fits }
    }

    /** The deck without [shown], so that each ticket stands in one place. */
    fun without(shown: List<BoardingPassItem>): BoardingPassDeck {
        if (shown.isEmpty()) return deck
        val ids = shown.map { it.id }.toSet(); val rest = deck.passes.filter { it.id !in ids }
        return if (rest.isEmpty()) BoardingPassDeck.HIDDEN else BoardingPassDeck(deck.visible, BoardingPasses.first(rest, now), rest)
    }

    companion object {
        val NONE = TicketDesk(BoardingPassDeck.HIDDEN, emptySet(), Instant.EPOCH)

        /** [codes] are those that were read, by the paper, and [lost] the papers whose file is gone. [same] answers for the lines of what to bring, see [BringLines]. */
        fun of(state: FolderState, codes: Map<Long, List<DetectedCode>>, trip: FolderTrip?, frame: TripFrame?, terms: AgreementTerms.Result?, now: Instant, today: LocalDate, lost: Set<Long> = emptySet(), same: (String, String) -> Boolean? = { _, _ -> null }): TicketDesk =
            if (codes.isEmpty()) NONE else TicketDesk(BoardingPasses.of(trip, frame, state, codes, today, terms, now, same), lost, now)

        /** True when [item] may be old for the booking of [card]. Another ride of the same ticket says nothing about this one. */
        private fun differs(card: MomentCard.Card, item: BoardingPassItem): Boolean = item.unsure || item.rides.any { it.doubtful && it.entry in card.sources }

        /** True when the ticket on [card] says Compare. A doubtful booking says so itself. */
        fun compare(card: MomentCard.Card, item: BoardingPassItem): Boolean = differs(card, item) && !card.doubtful

        /** What the ticket says beside Compare, about the bookings [on]: what its paper has otherwise, or only that nobody knows what the code is for. */
        fun says(item: BoardingPassItem, on: Collection<Long> = item.entries): String = notes(item, on).joinToString(" ") { it.second.line }.ifEmpty { UNCLEAR }

        /** What differs between the ticket and the bookings [on], each once and with its booking. */
        fun notes(item: BoardingPassItem, on: Collection<Long> = item.entries): List<Pair<Long, BookingCompare.Note>> =
            (on.mapNotNull { id -> item.changed[id]?.let { id to it } } + item.rides.filter { it.entry in on }.mapNotNull { r -> r.note?.let { r.entry to it } }).distinctBy { it.second.lines }
        private const val UNCLEAR = "Compare: this code may be for something else."

        fun button(card: MomentCard.Card): String = if (card.legType == Leg.FLIGHT) "Show boarding pass" else "Show ticket"

        /** "Show the ticket for the 13:14 train to Nordhafen". It names no train that is not sure, and never what is in the code. */
        fun spoken(card: MomentCard.Card, item: BoardingPassItem): String {
            val ride = item.rides.firstOrNull { it.entry in card.sources && !it.doubtful }?.takeIf { !card.doubtful }
            return (if (card.legType == Leg.FLIGHT) "Show the boarding pass" else "Show the ticket") + (ride?.let { " for the ${it.said}" } ?: "")
        }
    }
}
