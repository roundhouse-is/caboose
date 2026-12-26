package app.caboose.calendar

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the card says now: the days picked so far by event, its words, and how many events still wait for a day. */
data class PickState(val picks: Map<Int, LocalDate>, val summary: String, val open: Int)

/**
 * The days of the events whose weekday does not fit their date, see docs/architecture/calendar-events.md. The card shows [choices] as buttons,
 * a pick moves the event, and [settled] is the call that is written. An event that waits for a day is never written.
 */
class DayPicks(private val call: JsonObject, private val into: String?, private val here: ZoneId, private val now: Long, private val facts: (Occurrence) -> EventFacts? = { it.facts ?: EventFacts() }, private val near: (NewEvent) -> List<Occurrence>) {
    private val first = CalendarAdd.events(call, here)
    /** For each event of the call its days, empty for one that is not in doubt. */
    val choices: List<List<LocalDate>> = first.map { if (CalendarAdd.doubtful(it)) CalendarAdd.others(it, now, here) else emptyList() }
    private val _state = MutableStateFlow(PickState(emptyMap(), words(emptyMap()), choices.count { it.isNotEmpty() }))
    val state: StateFlow<PickState> = _state

    private fun words(picks: Map<Int, LocalDate>) = CalendarAdd.card(CalendarAdd.events(CalendarAdd.settled(call, picks), here), into, here, now, facts, near)

    /** Moves event [i] to [day], which is one of its days, and looks at the calendar again. */
    suspend fun pick(i: Int, day: LocalDate) {
        if (choices.getOrNull(i)?.contains(day) != true) return
        val picks = _state.value.picks + (i to day)
        val summary = withContext(Dispatchers.IO) { words(picks) }
        _state.value = PickState(picks, summary, choices.indices.count { choices[it].isNotEmpty() && it !in picks })
    }

    /** The call with the days that were picked. Null while an event still waits for its day. */
    fun settled(): JsonObject? = _state.value.takeIf { it.open == 0 }?.let { CalendarAdd.settled(call, it.picks) }

    companion object {
        private val short = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
        private val shortYear = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
        private val full = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH)
        /** A wrong year is easy to miss, so another one is named. */
        fun name(d: LocalDate, now: Long, here: ZoneId) = (if (d.year == java.time.Instant.ofEpochMilli(now).atZone(here).year) short else shortYear).format(d)
        /** For a screen reader, which hears the weekday in full. */
        fun spoken(d: LocalDate) = full.format(d)
        fun asks(open: Int) = if (open == 1) "Pick the day of 1 event first." else "Pick the days of $open events first."
    }
}
