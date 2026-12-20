package app.caboose.folders

import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What the mail search of a trip folder looks for and when, from its [TripFrame]. Pure, so both phones give the same from the cases in
 * `trips.json`. See "The mail search" in `docs/design/trip-folder.md`.
 */
object TripSearch {
    /** Mails of the trip lie in [from] to [until]. */
    class Window(val from: LocalDate, val until: LocalDate) {
        /** As stored in [TripData.searched], so a changed frame is told from an unchanged one. */
        val key get() = "$from..$until"
    }

    private const val BEFORE_MONTHS = 12L
    private const val AFTER_DAYS = 30L
    /** A booking this close to the frame is part of the trip, not another one. */
    private const val AROUND = 3L
    /** The most words one look searches for, so a long trip does not ask the mailbox for hundreds of things. */
    private const val MOST = 16

    private val day = DateTimeFormatter.ofPattern("d", Locale.ENGLISH)
    private val dayMonth = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val dayMonthYear = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    /**
     * The span to search: 12 months before the first day to 30 days after the last. With nothing known of the days, the place alone
     * from 12 months back to [today]. Null when the frame has no place and no day.
     */
    fun window(frame: TripFrame?, today: LocalDate): Window? {
        if (frame == null || frame.empty) return null
        val a = frame.first ?: return Window(today.minusMonths(BEFORE_MONTHS), today)
        return Window(a.minusMonths(BEFORE_MONTHS), (frame.last ?: a).plusDays(AFTER_DAYS))
    }

    /**
     * The words to search for: each stop as written, then, when the days are known, the towns, stations and airport codes that the
     * bookings give and their booking numbers. The town the trip leaves from is left out. Senders are the folder's own, see [FolderKey].
     */
    fun words(frame: TripFrame, bookings: List<TripBooking>): List<String> {
        val out = ArrayList<String>()
        fun add(s: String) { val t = s.trim(); if (t.isNotEmpty() && out.none { Leg.plain(it) == Leg.plain(t) }) out += t }
        frame.stops.forEach { add(it.place) }
        if (frame.first == null) return out.take(MOST)
        val dated = bookings.filter { it.day != null }
        val origin = dated.filter { !it.leg.cancelled && it.leg.moves }.sortedWith(compareBy({ it.day }, { it.time ?: LocalTime.NOON }, { it.id }))
            .firstOrNull()?.let { TripFrame.town(it.leg.from) }.orEmpty()
        fun away(s: Spot) = s.known && !(origin.isNotEmpty() && TripFrame.same(TripFrame.town(s), origin) && frame.stops.none { TripFrame.same(it.place, origin) })
        for (b in dated.sortedWith(compareBy({ it.day }, { it.id }))) {
            val l = b.leg
            for (s in if (l.moves) listOf(l.from, l.to) else listOf(l.from)) if (away(s)) { add(TripFrame.town(s)); if (l.moves) { add(s.name); add(s.code) } }
            add(l.booking)
        }
        return out.take(MOST)
    }

    /** The days of the receipts: the frame's days and the day after, while the trip runs and for a week after. */
    fun receipts(frame: TripFrame?, today: LocalDate): Pair<LocalDate, LocalDate>? {
        val a = frame?.first?.takeIf { !frame.month } ?: return null
        val z = frame.last ?: a
        if (today.isBefore(a) || today.isAfter(z.plusDays(7))) return null
        return a to z.plusDays(1)
    }

    /** True when the days from [from] to [to] lie wholly outside [first] to [last] and 3 days around them. */
    fun apart(first: LocalDate, last: LocalDate, from: LocalDate, to: LocalDate): Boolean =
        to < first.minusDays(AROUND) || from > last.plusDays(AROUND)

    /** True when the days from [from] to [to] lie wholly outside the frame and 3 days around it. */
    fun apart(frame: TripFrame?, from: LocalDate, to: LocalDate): Boolean {
        val a = frame?.first ?: return false
        return apart(a, frame.last ?: a, from, to)
    }

    /**
     * The question for a booking at [place] from [from] to [to] when the days lie wholly outside the frame and 3 days around it, as
     * "Another trip to Selvhaven, 4 to 8 May?". Null for days near the frame and while the frame has no days. The place need not be a stop
     * of the trip: a booking of another town is asked about the same way.
     */
    fun outside(frame: TripFrame?, place: String, from: LocalDate, to: LocalDate, today: LocalDate): String? {
        if (frame?.first == null) return null
        if (!apart(frame, from, to)) return null
        val town = place.trim()
        if (town.isEmpty()) return null
        return "Another trip to $town, ${spoken(from, to, today)}?"
    }

    /** The question for a booking of [leg] at [start] when its days lie wholly outside the frame and 3 days around it. */
    fun outside(frame: TripFrame?, leg: Leg, start: String, today: LocalDate): String? {
        val a = FolderCheck.date(start) ?: return null
        val z = FolderCheck.date(leg.end)?.takeIf { it >= a } ?: a
        return outside(frame, TripFrame.town(if (leg.moves) leg.to else leg.from), a, z, today)
    }

    /** The line to start a folder with for a question of [outside]: "Trip to Selvhaven, 4 to 8 May 2027". */
    fun startLine(question: String): String = "Trip to " + question.removePrefix("Another trip to ").removeSuffix("?")

    /** "4 to 8 May", "28 Apr to 2 May"; the year only when it is not that of [today]. */
    fun spoken(a: LocalDate, b: LocalDate, today: LocalDate): String {
        val year = if (a.year == b.year && a.year != today.year) " ${a.year}" else ""
        return when {
            a.year != b.year -> "${a.format(dayMonthYear)} to ${b.format(dayMonthYear)}"
            a == b -> a.format(dayMonth) + year
            a.month == b.month -> "${a.format(day)} to ${b.format(dayMonth)}$year"
            else -> "${a.format(dayMonth)} to ${b.format(dayMonth)}$year"
        }
    }
}
