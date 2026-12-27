package app.caboose.folders

import app.caboose.calendar.MomentCard
import java.time.LocalTime

/**
 * The one question that the evening notice asks about a booking, and only when its time is missing or two times or two places are told for
 * it. Never what a mail that is there answers, and never what the person wrote. Pure: the question goes when its answer stands in the
 * folder, so nothing has to be remembered. The iPhone app has the same rules, and both read ahead-ask.json.
 */
object AheadAsk {
    /** [words] stand in the notice, blank where its title asks already. [picks] are its buttons, or with [typed] a time is entered. [entry] is the booking it is about. */
    class Ask(val words: String, val picks: List<BookingCompare.Choice>, val typed: Boolean, val entry: FolderEntry)

    const val TIME = "Which time is right?"; const val PLACE = "Which place is right?"; const val WHEN = "At what time is it?"
    const val ENTER = "Enter the time"; const val AGAIN = "Enter a time such as 14:30."
    /** Android shows no more buttons than this. */
    private const val MOST = 3

    /** The question about [c], or null. [looked]: the newest mail that the folder was looked through with, by booking, see [FolderWork.lookAhead]. */
    fun of(c: MomentCard.Card, s: FolderState, looked: Map<Long, Long> = emptyMap()): Ask? {
        val all = s.given.filter { it.id in c.sources }; val e = all.firstOrNull { it.id == c.entryId } ?: return null
        if (c.closed || c.cancelled || all.any { it.mine }) return null
        if (c.asks) return s.rentalAsks.firstOrNull { it.rental.id in c.sources && FolderCheck.date(it.entry.value) == c.day }?.let { a ->
            Ask("", listOf(BookingCompare.Choice(RentalEnd.IS_RETURN, a.entry, part = Leg.END), BookingCompare.Choice(RentalEnd.OTHER_CAR, a.entry, part = Leg.OWN)), false, a.entry)
        }
        BookingCompare.card(c, s)?.let { n -> return Ask(if (c.places.size > 1) PLACE else TIME, n.choices.take(MOST), false, e) }
        // A room is open all day, and so is what a ticket without an hour is for, such as a museum.
        if (c.timed || c.legType == Leg.STAY || c.legType == Leg.EVENT || c.legType == Leg.FLIGHT || !clear(c, e, s, looked)) return null
        return Ask(WHEN, emptyList(), true, e)
    }

    /** Whether no mail that is there can answer: the folder was looked through since the newest of them, or none about the booking has a time at all. */
    private fun clear(c: MomentCard.Card, e: FolderEntry, s: FolderState, looked: Map<Long, Long>): Boolean {
        val l = AheadLook.about(c, e, s); if (l.isEmpty()) return true
        return (looked[e.id] ?: 0) >= l.maxOf { it.id } || l.none { m -> m.text.lineSequence().any { PlanCheck.timesIn(it).isNotEmpty() } }
    }

    /** The one time of day in [text] as a person types it: "19:30", "7.30 pm", "1930" or "19 Uhr". Null when there is none, or more than one. */
    fun time(text: String): LocalTime? {
        val t = text.trim(); val hour = Regex("(\\d{1,2})(?:\\s*(?:h|uhr|o'clock))?", RegexOption.IGNORE_CASE).matchEntire(t)
        if (hour != null) return hour.groupValues[1].toInt().takeIf { it in 0..23 }?.let { LocalTime.of(it, 0) }
        val bare = Regex("(\\d{1,2})(\\d{2})").matchEntire(t)
        if (bare != null) return runCatching { LocalTime.of(bare.groupValues[1].toInt(), bare.groupValues[2].toInt()) }.getOrNull()
        return PlanCheck.timesIn(t).map { it.first }.distinct().singleOrNull()
    }

    /** The answer [time] to [a] about [c]. */
    fun typed(a: Ask, c: MomentCard.Card, time: LocalTime): BookingCompare.Choice = BookingCompare.Choice("$time", BookingCompare.timed(a.entry, c, time))
}
