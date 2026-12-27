package app.caboose.calendar

import app.caboose.cards.FactCard
import app.caboose.cards.FactCards
import app.caboose.cards.FactRow
import app.caboose.folders.Folder
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** The card of what `calendar_read` found: the entries of a day or of several, or the one booking that was asked for. */
object DayCard {
    /**
     * [moments] as the result names them, and [shown] the events behind those of the calendar. [whole]: every source was read. [more]:
     * events that the result leaves out. [kind] is the kind of a folder. With the [lock] on, what comes from a health folder is saved as
     * an appointment without its words, also when it is open now: the card stays in the chat.
     */
    fun of(moments: List<Moments.Moment>, shown: List<Occurrence>, w: TimeWindow, words: String, zone: ZoneId, now: ZonedDateTime, whole: Boolean,
           more: Int = 0, kind: (Long) -> String = { "" }, lock: Boolean = false): FactCard? {
        if (moments.isEmpty()) return null
        val rows = moments.map { row(it, shown, zone, kind, lock) }
        val first = w.from.toLocalDate(); val last = w.to.minusNanos(1).toLocalDate(); val at = now.toInstant().toEpochMilli()
        // Only when it was asked for by its words. For a whole day with one entry the day is the answer.
        val one = moments.singleOrNull()?.takeIf { words.isNotBlank() && more == 0 }?.sources?.firstOrNull { it.from == "folder" && kind(it.folderId) == Folder.TRIP }
        if (one != null) return FactCard(FactCard.BOOKING, at = at, title = rows[0].text, first = rows[0].start.take(10), last = rows[0].start.take(10), rows = listOf(rows[0].copy(kind = "entry", ref = "${one.entryId}", folder = "${one.folderId}")), ref = "${one.entryId}")
        val days = w.from.toLocalTime() == LocalTime.MIDNIGHT && w.to.toLocalTime() == LocalTime.MIDNIGHT && !w.cut
        // A time on another clock cannot be set against one of this phone.
        val here = moments.all { m -> listOfNotNull(m.start, m.end).all { p -> p.zone.isNullOrBlank() || Moments.sameClock(p, zone) } }
        return FactCard(FactCard.DAY, at = at, first = "$first", last = "$last", whole = whole && words.isBlank() && days && here, rows = rows.take(FactCards.MOST), more = (rows.size - FactCards.MOST).coerceAtLeast(0) + more)
    }

    /** The [row] of [m] with its times on the clock of this phone, so that they can be held against a time that was asked for. */
    fun here(row: FactRow, m: Moments.Moment, zone: ZoneId): FactRow {
        fun at(p: Moments.Point?, s: String) = if (s.length < 16 || p == null || Moments.sameClock(p, zone)) s else Moments.instant(p, zone).atZone(zone).toLocalDateTime().toString().take(16)
        return row.copy(start = at(m.start, row.start), end = at(m.end, row.end))
    }

    private fun text(p: Moments.Point?) = p?.let { "${it.date}" + (it.time?.let { t -> "T" + t.toString().take(5) } ?: "") }.orEmpty()

    private fun row(m: Moments.Moment, shown: List<Occurrence>, zone: ZoneId, kind: (Long) -> String, lock: Boolean): FactRow {
        val event = m.sources.firstOrNull { it.from == "calendar" }?.let { shown.getOrNull(it.ref) }
        val entry = m.sources.firstOrNull { it.folderId != 0L }
        val health = entry != null && kind(entry.folderId) == Folder.HEALTH
        val private = m.sources.any { it.from == "private" } || health && lock
        val cancelled = m.state == "cancelled"
        val sub = when {
            cancelled -> "Cancelled"
            m.role == "reminder" -> "Reminder"
            m.place.isNotBlank() -> m.place
            else -> m.sources.firstOrNull { it.from != "calendar" }?.name.orEmpty()
        }
        return FactRow(
            text = if (private) FactCards.PRIVATE else Moments.flat(m.what), sub = if (private) "" else Moments.flat(sub),
            start = text(m.start), end = if (private) "" else text(m.end), kind = if (private) "private" else if (entry != null) "entry" else if (m.role == "reminder") "reminder" else "event",
            free = cancelled || event != null && (event.free || event.answer == android.provider.CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED),
            ref = entry?.takeIf { it.entryId != 0L }?.let { "${it.entryId}" } ?: event?.event?.takeIf { it > 0 }?.let { "$it" }.orEmpty(),
            folder = entry?.let { "${it.folderId}" }.orEmpty(), health = health, way = !private && m.role == "departs",
        )
    }
}
