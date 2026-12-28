package app.caboose.calendar

import app.caboose.agent.Builtins
import app.caboose.mail.MailText
import app.caboose.net.RhException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.*
import java.util.concurrent.ConcurrentHashMap

/**
 * The short name by which the model means one event, or one day of a series: when it begins, and a check over the event and its title. Nothing
 * is kept for it, so it is good for as long as the event is the same, and an event that somebody moved or renamed is not found by it. Both
 * apps make it alike, see `calendar-change.json`.
 */
object EventId {
    private val form = Regex("([0-9a-z]{1,8})-([0-9a-z]{4})")
    private const val CHECKS = 36L * 36 * 36 * 36
    /** What an event is called since Caboose changed it, so that an older answer of the chat still names it. */
    private val since = ConcurrentHashMap<String, String>()

    /** Empty for an event that nothing names, such as one of a test. */
    fun of(o: Occurrence): String = if (o.event == 0L && o.uid.isEmpty()) "" else of(if (o.event != 0L) "phone:${o.event}" else o.uid, o.title, o.begin)
    fun of(key: String, title: String, begin: Long): String {
        var h = 0x811c9dc5L
        for (b in "$key|$title".toByteArray()) h = ((h xor (b.toLong() and 0xff)) * 0x01000193L) and 0xffffffffL
        return Math.floorDiv(begin, 60_000L).toString(36) + "-" + (h % CHECKS).toString(36).padStart(4, '0')
    }
    /** When the event of [id] begins, or null when that is no such name. */
    fun begin(id: String): Long? = form.matchEntire(id)?.groupValues?.get(1)?.toLongOrNull(36)?.times(60_000L)
    fun changed(was: String, now: String) { if (was != now) { since[was] = now; since.remove(now) } }
    fun now(id: String): String = generateSequence(id) { since[it] }.take(40).last()
    /** [id] without the marks that stand around it in a result. */
    fun plain(id: String): String = id.trim().trim('{', '}').removePrefix("id:").trim().lowercase()
}

/** What is known of an event beside its words: whether it repeats, how many of its days were [changed] one by one, and who else is there. */
data class EventFacts(val repeats: Boolean = false, val changed: Int = 0, /** Other people on the list. */ val guests: Int = 0, /** Who invited the person. Empty when that was the person. */ val host: String = "",
    /** Its days are named one by one or by the hour, so they cannot all move. */ val fixed: Boolean = false) {
    /** The names of the other people. Outside of what makes two alike. */ var people: List<String> = emptyList()
}

/** One change as the call has it. What is empty stays as it is. */
data class EventEdit(val id: String, val title: String = "", val start: String = "", val end: String = "", val place: String = "", val notes: String = "", val remove: Boolean = false, val series: Boolean = false)

/** What a change comes to, without a calendar. */
object EventEdits {
    private fun JsonObject.word(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
    private fun flat(s: String, max: Int) = CalendarRead.flat(s, max)

    private fun names(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.toSet()
    /** The event of the same day with the name of a new one, or one name within the other, that begins at another time. Mostly it is the one that is meant. */
    fun kin(title: String, begin: Long, there: List<Occurrence>, zone: ZoneId): Occurrence? {
        val new = names(title); val day = Instant.ofEpochMilli(begin).atZone(zone).toLocalDate()
        fun like(o: Occurrence) = names(o.title).let { it.isNotEmpty() && new.isNotEmpty() && (new.containsAll(it) || it.containsAll(new)) }
        val all = there.filter { !it.allDay && Instant.ofEpochMilli(it.begin).atZone(zone).toLocalDate() == day && like(it) }
        return if (all.any { it.begin == begin }) null else all.firstOrNull()
    }

    /**
     * The event of [there] that a call for [e] means again, among those that Caboose has just [made] itself: the same title on the same day, where
     * the first one was for the whole day or takes some of the same time. After "Put a haircut in my calendar on Thursday" and a pause, "At three"
     * made a second one beside the first. Who moved or renamed it since gave it another name, so it is not found here.
     */
    fun corrects(e: NewEvent, there: List<Occurrence>, made: Set<String>, zone: ZoneId): Occurrence? {
        if (e.allDay || names(e.title).isEmpty()) return null
        val day = Instant.ofEpochMilli(e.begin).atZone(zone).toLocalDate()
        return there.filter { o -> EventId.of(o) in made && names(o.title) == names(e.title) && !(o.begin == e.begin && !o.allDay) &&
            if (o.allDay) o.begin == utc(day) && o.end == utc(day.plusDays(1)) else o.begin < e.end && o.end > e.begin }.distinctBy { EventId.of(it) }.singleOrNull()
    }

    fun of(a: JsonObject): List<EventEdit> {
        val all = (a["changes"] as? JsonArray)?.map { it as? JsonObject ?: throw RhException("Each change is an object with the id of an event.") } ?: listOf(a)
        if (all.isEmpty()) throw RhException("There is no change in the call.")
        if (all.size > CalendarAdd.MAX) throw RhException("That is more than ${CalendarAdd.MAX} events. Change them in several calls.")
        return all.map { c -> EventEdit(c.word("id"), flat(c.word("title"), 200), c.word("start").replace(' ', 'T'), c.word("end").replace(' ', 'T'), flat(c.word("location"), 300),
            MailText.clean(c.word("notes")).take(2_000), c.word("remove").equals("true", true), c.word("series").let { it.equals("all", true) || it.equals("true", true) }) }
    }

    private val clock = Regex("\\d{1,2}:\\d{2}")
    private fun date(s: String) = runCatching { LocalDate.parse(s) }.getOrNull()
    private fun utc(d: LocalDate) = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    /** [o] as it is after [e]. The length stays when only the start is given, and notes come below those that are there. */
    fun after(o: Occurrence, e: EventEdit, here: ZoneId): Occurrence {
        val (begin, end, whole) = time(o, e, here)
        if (end < begin) throw RhException("\"${flat(o.title, 80)}\" would end before it starts. Nothing was changed.")
        // calendar_read writes the calendar behind the title, and a small model gives both back.
        val name = e.title.removeSuffix(" [${o.calendar}]"); val more = (e.start + e.end + e.place + e.notes).isNotEmpty()
        // A name in other letters is meant only when nothing else is asked for.
        return keep(o, o.copy(title = if (name.isEmpty() || more && name.equals(o.title, true)) o.title else name, begin = begin, end = end, allDay = whole, place = e.place.ifEmpty { o.place }, notes = notes(o.notes, e.notes)))
    }
    private fun keep(o: Occurrence, now: Occurrence) = now.also { it.event = o.event; it.entry = o.entry; it.facts = o.facts }
    private fun notes(was: String, more: String) = if (more.isEmpty() || more in was) was else if (was.isBlank()) more else was.trimEnd() + "\n" + more

    /** The notes of a text that has [own] of its own, when those of one of its days went from [was] to [now]. */
    fun below(own: String, was: Occurrence, now: Occurrence) = if (own == was.notes || !now.notes.startsWith(was.notes.trimEnd())) now.notes else notes(own, now.notes.removePrefix(was.notes.trimEnd()).trimStart('\n'))

    private fun time(o: Occurrence, e: EventEdit, here: ZoneId): Triple<Long, Long, Boolean> {
        val length = o.end - o.begin
        // A small model fills all fields. Midnight then stands for a day without a time, and an end at the start for none.
        fun midnight(s: String) = s.substringAfter('T', "").startsWith("00:00")
        val next = midnight(e.end) && date(e.start.take(10))?.plusDays(1).let { it != null && it == date(e.end.take(10)) }; val more = (e.place + e.notes).isNotEmpty()
        val dayOnly = !o.allDay && midnight(e.start) && (e.start == e.end || more && (e.end.isEmpty() || next))
        val from = date(if (dayOnly) e.start.take(10) else e.start); val to = if (dayOnly) null else date(e.end)
        if (o.allDay && (from != null || e.start.isEmpty())) {
            if (e.end.isNotEmpty() && to == null) throw RhException("\"${flat(o.title, 80)}\" is there all day. Give start and end with their time to change that. Nothing was changed.")
            val begin = from?.let(::utc) ?: o.begin
            return Triple(begin, to?.let { utc(it.plusDays(1)) } ?: (begin + length), true)
        }
        fun local(ms: Long) = Instant.ofEpochMilli(ms).atZone(here)
        /** A date keeps the time of day, and a time of day keeps the date. */
        fun at(s: String, d: LocalDate?, was: Long, day: LocalDate): Long = if (d != null) d.atTime(local(was).toLocalTime()).atZone(here).toInstant().toEpochMilli()
            else Builtins.parseTime(if (clock.matches(s)) "${day}T${s.padStart(5, '0')}" else s, here)
        val begin = if (e.start.isEmpty()) o.begin else at(e.start, from, o.begin, if (o.allDay) Instant.ofEpochMilli(o.begin).atZone(ZoneOffset.UTC).toLocalDate() else local(o.begin).toLocalDate())
        val end = (if (e.end.isEmpty() || dayOnly) null else at(e.end, to, o.end, local(begin).toLocalDate()).takeIf { it != begin }) ?: (begin + if (o.allDay) 3_600_000L else length)
        return Triple(begin, end, false)
    }

    /** The change that new words for an event which is there already come to, or null when they say nothing new. An end counts only when the source has one. */
    fun again(o: Occurrence, e: NewEvent): Occurrence? {
        val now = keep(o, o.copy(end = if (e.assumed || e.end <= o.begin) o.end else e.end, place = if (e.place.isEmpty() || e.place.lowercase() in o.place.lowercase()) o.place else e.place, notes = notes(o.notes, e.notes)))
        return now.takeIf { it != o }
    }

    /** Whether all days of a series can move from [was] to [now]: on each day only the time may become another one. */
    fun movable(was: Occurrence, now: Occurrence, f: EventFacts, day: (Long) -> LocalDate): Boolean = was.begin == now.begin && was.end == now.end && was.allDay == now.allDay ||
        !f.fixed && f.changed == 0 && !was.allDay && !now.allDay && day(was.begin) == day(now.begin)
    const val FIXED = "Caboose can move all days of a series only to another time on the same days, and only while none of them was changed alone. Nothing was changed. Offer to change single days, or the user does it in the calendar app."

    /** What a person should look at before the yes. [now] is null when the event is taken out. [kept]: Undo has all of it, with its people and its changed days. */
    fun checks(now: Occurrence?, f: EventFacts, all: Boolean, kept: Boolean = false): List<String> = listOfNotNull(
        if (!f.repeats) null else if (now != null) (if (all) "This repeats. All of its days change, past ones too." else "This repeats. Only this day changes.")
            else if (all) "This repeats. All of its days go, past ones too." else "This repeats. Only this day goes.",
        if (now != null && all && f.changed > 0) "Days that were changed alone stay as they are." else null,
        if (now == null && all && f.changed > 0 && !kept) "Undo brings the series back without the days that were changed alone." else null,
        when {
            f.host.isNotEmpty() -> "${flat(f.host, 60)} invited you. " + if (now != null) "This changes your own calendar, and an update from there can change it back." else "Your calendar may tell them that you do not come."
            f.guests > 0 -> (if (f.guests == 1) "1 other person is" else "${f.guests} other people are") + " invited. Your calendar may write to them about this."
            else -> null
        },
        if (now != null || f.guests == 0) null else if (kept) "Undo puts it back, and your calendar may write to them again." else "Undo brings it back without the other people.",
    )
}
