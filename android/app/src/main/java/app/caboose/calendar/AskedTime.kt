package app.caboose.calendar

import app.caboose.cards.FactCards
import app.caboose.cards.FactRow
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Whether the person is free at the time that `calendar_read` was asked for, in words for the model. Models that had to work it out from the
 * list said no to a free hour because of what comes after it. The iPhone app does the same, and both read `asked-time.json`.
 */
object AskedTime {
    /** A longer time than this is a look at a day, not at a time of it. */
    private const val MOST_HOURS = 16L
    private val day = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
    private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

    private val time = Regex("\\d[T ]\\d{2}:\\d{2}")

    /** True when [w], made of [from] and [to], is a time of the day and not whole days. */
    fun asked(from: String, to: String, w: TimeWindow): Boolean = !w.cut && time.containsMatchIn(from) && time.containsMatchIn(to) && Duration.between(w.from, w.to).let { !it.isZero && it <= Duration.ofHours(MOST_HOURS) }
    const val SHUT = "Caboose may not read the calendars of this phone."
    const val NONE = "no calendar was read."
    const val UNREAD = "a calendar was not read in full."
    /** Calendars that wait for a yes of the person. One that they switched off is their choice, and nothing is said of it. */
    const val PHONE = "the calendars of this phone"
    const val MAIL = "the calendar of a mail account"
    /** The days around [w], which are read and listed, so that what comes next is known. */
    fun days(w: TimeWindow): TimeWindow = TimeWindow(w.from.toLocalDate().atStartOfDay(w.from.zone), w.to.minusNanos(1).toLocalDate().plusDays(1).atStartOfDay(w.from.zone))

    /** How [unseen] begins. A chat that has it is not told again. */
    const val UNSEEN = "Caboose cannot see "
    /** The line that the app itself puts under an answer when [line] said free. Models that were asked to say it left it out. [names] are calendars that wait for a yes. */
    fun unseen(line: String, names: List<String>): String = if (names.isEmpty() || " is taken: " in line || !line.substringBefore(". ").endsWith(" is free")) ""
        else "$UNSEEN${names.joinToString(" or ")}, so it left that out."

    /**
     * [rows] are the entries of [days]. [gap] says why a calendar that is on was not read in full, and is empty when all were. Only then a time
     * is called free.
     */
    fun words(rows: List<FactRow>, gap: String, from: LocalDateTime, to: LocalDateTime): String {
        fun at(t: LocalDateTime, on: LocalDateTime) = (if (t.toLocalDate() == on.toLocalDate()) "" else day.format(t) + " ") + clock.format(t)
        val span = "${clock.format(from)} to ${at(to, from)} on ${day.format(from)}"
        val timed = rows.filter { !it.free && it.kind != "reminder" && FactCards.time(it.start) != null }.sortedBy { it.start }
        fun name(r: FactRow): String { val a = FactCards.point(r.start)!!; return at(a, from) + (FactCards.point(r.end)?.let { " to " + at(it, from) } ?: "") + " " + r.text }
        val taken = timed.filter { r -> val a = FactCards.point(r.start)!!; val b = FactCards.point(r.end); a < to && if (b == null) a >= from else b > from }
        val next = timed.firstOrNull { FactCards.point(it.start)!! >= to }?.let { " Next: ${name(it)}." } ?: if (gap.isEmpty()) " Nothing comes after it that day." else ""
        // An event of the whole day that is marked as busy may take the time. A stay in a folder does not.
        val (busy, beside) = rows.filter { !it.free && it.kind != "reminder" && FactCards.time(it.start) == null }.partition { it.kind == "event" }
        fun all(l: List<FactRow>) = if (l.isEmpty()) "" else " All day: ${l.take(3).joinToString(", ") { it.text }}."
        val allDay = all(busy + beside)
        if (taken.isNotEmpty()) return "$span is taken: ${taken.joinToString(", ") { name(it) }}.$next$allDay"
        // Nobody knows how long it takes, until a later entry that has an end is over.
        val open = timed.lastOrNull { FactCards.point(it.start)!! < from && it.end.isEmpty() }?.takeIf { o -> timed.none { it.start > o.start && FactCards.point(it.end)?.let { e -> e <= from } == true } }
        return when {
            gap.isNotEmpty() -> "Nothing was found for $span, but it is not known to be free: $gap$next$allDay"
            open != null -> "Nothing begins from $span, but it is not known to be free: nobody wrote when this ends, ${name(open)}.$next$allDay"
            busy.isNotEmpty() -> "Nothing with a time is on from $span, but it is not known to be free: this is on all day, ${busy.take(3).joinToString(", ") { it.text }}.$next${all(beside)}"
            else -> "$span is free.$next$allDay"
        }
    }
}
