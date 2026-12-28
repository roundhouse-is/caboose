package app.caboose.calendar

import app.caboose.net.RhException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * One change of the card that asks before `calendar_add`, by a tap or by voice. What is null stays. [event] is the place in the call; without it
 * the change is for the only event, and a place, a reminder or [private] is for all of them.
 */
data class EventChange(
    val event: Int? = null, val day: LocalDate? = null, /** The end moves along. */ val start: LocalTime? = null, val end: LocalTime? = null,
    /** How long. */ val minutes: Int? = null, /** Minutes later, or earlier when below zero. */ val by: Int? = null, val allDay: Boolean? = null,
    val title: String? = null, val place: String? = null, /** Minutes before the start, [EventCard.NONE], [EventCard.EVENING] or [EventCard.OWN]. */ val reminder: Int? = null,
    val private: Boolean? = null, /** Whether it is left out. */ val out: Boolean? = null, /** A reminder at this time: of a whole day on the day, else the last one before the start. */ val remindAt: LocalTime? = null,
) {
    companion object {
        /** The same as a JSON object, for a change that was spoken. Throws [RhException] with words for the person. */
        fun of(a: JsonObject): EventChange {
            fun word(k: String) = (a[k] as? JsonPrimitive)?.contentOrNull
            fun number(k: String) = a[k]?.let { (it as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: throw RhException("I could not read \"$k\". It is a number.") }
            fun yes(k: String) = (a[k] as? JsonPrimitive)?.booleanOrNull
            fun time(k: String) = word(k)?.trim()?.let { t -> runCatching { LocalTime.parse(if (t.indexOf(':') == 1) "0$t" else t) }.getOrElse { throw RhException("I could not read the time \"${t.take(40)}\". Use 14:30.") } }
            return EventChange(number("event"), word("day")?.trim()?.let { d -> runCatching { LocalDate.parse(d) }.getOrElse { throw RhException("I could not read the day \"${d.take(40)}\". Use 2027-03-05.") } },
                // A small model gave "10:00" and beside it how far that is from the old start, and both together made it four at night.
                time("start"), time("end"), number("minutes"), number("by").takeIf { a["start"] == null }, yes("all_day"), word("title"), word("place"),
                word("reminder")?.takeIf { ':' !in it }?.let { w -> if (w == "own") EventCard.OWN else EventCard.asked(w) ?: throw RhException("I could not read \"reminder\". It is a number.") }, yes("private"), yes("out"),
                if (word("reminder")?.contains(':') == true) time("reminder") else null)
        }
    }
}

/** What became of a change: what one hears of it, or why it was not taken. */
sealed interface EventChanged {
    data class Taken(val said: String) : EventChanged
    data class Refused(val why: String) : EventChanged
}

/** The reminders that the calendar gives new events, as minutes before the start or [EventCard.NONE]. Null for a calendar that does not tell. */
@kotlinx.serialization.Serializable
data class UsualReminder(val timed: Int? = null, val allDay: Int? = null)

/** One event on the card. [full] has the title and the note of the source also while it is private. */
data class CardEvent(
    val full: NewEvent, /** The days to pick from when the weekday of the source does not fit. */ val days: List<LocalDate> = emptyList(), val picked: Boolean = false,
    val private: Boolean = false, /** Its title while it is private. */ val hidden: String = EventCard.APPOINTMENT,
    /** What the person asked for, in the chat or here. Null leaves it to the calendar. */ val reminder: Int? = null, val out: Boolean = false, val edited: Boolean = false,
    /** What the calendars have at that time. Null while nobody looked since the last change. */ val near: List<Occurrence>? = null,
    /** It is there already, and the call says something new of it. */ val step: EventStep? = null,
) {
    /** The event as it is written. */
    val event: NewEvent get() = full.copy(title = if (private) hidden else full.title, notes = if (private) "" else full.notes, said = if (picked) "" else full.said, reminder = reminder, private = private)
    /** The day is not clear yet. */
    val open: Boolean get() = !out && days.isNotEmpty() && !picked
    /** An event that is there and gets something new is changed as the call says it, so nothing of it can be edited here. */
    val fixed: Boolean get() = step != null && !edited
}

/** What the card says now. [revision] goes up with every change, so that a yes counts only for what the person saw or heard. [closed]: it was answered. */
data class EventCardState(val events: List<CardEvent>, val revision: Int = 0, val closed: Boolean = false) {
    val kept: List<CardEvent> get() = events.filter { !it.out }
    /** How many events wait for a day. */
    val open: Int get() = events.count { it.open }
    val ready: Boolean get() = open == 0 && kept.isNotEmpty()
}

/**
 * The card that asks before `calendar_add`: its arguments, outside of any view, see docs/architecture/calendar-events.md. A tap and a spoken
 * change both call [change], then [look] sees what is at the new time. [add] is the yes, and gives the call that is written. [spoken] is the
 * card in words. Nothing here writes to a calendar.
 */
class EventCard(
    private val call: JsonObject, /** The name of the calendar, or null when the calendar app is opened for each event. */ val into: String?, val here: ZoneId, val now: Long,
    val usual: UsualReminder = UsualReminder(), private val facts: (Occurrence) -> EventFacts? = { it.facts ?: EventFacts() }, private val near: suspend (NewEvent) -> List<Occurrence>,
) {
    private val given = CalendarAdd.events(call, here)
    private val _state = MutableStateFlow(EventCardState(given.map { CardEvent(it.copy(reminder = null, private = false), if (CalendarAdd.doubtful(it)) CalendarAdd.others(it, now, here) else emptyList(), private = it.private, reminder = it.reminder) }))
    val state: StateFlow<EventCardState> = _state
    private var added: JsonObject? = null

    // ---- changing it ----

    /** Takes [c] at once, or says why not. The caller then calls [look]. */
    @Synchronized fun change(c: EventChange): EventChanged {
        val s = _state.value
        if (s.closed) return EventChanged.Refused("This card is answered already.")
        val all = s.events
        c.event?.let { if (it !in all.indices) return EventChanged.Refused(if (all.size == 1) "There is only one event." else "There are only ${all.size} events.") }
        if (c.out == true && all.size == 1) return EventChanged.Refused("It is the only event. Say no to the card instead.")
        val single = c.day ?: c.start ?: c.end ?: c.minutes ?: c.by ?: c.allDay ?: c.title ?: c.out
        val kept = all.indices.filter { !all[it].out }
        val which = c.event?.let(::listOf) ?: if (all.size == 1) listOf(0) else if (single == null || kept.size == 1) kept else return EventChanged.Refused("Which of the ${all.size} events?")
        val next = all.toMutableList(); var said = ""
        try { for (i in which) { val e = one(all[i], c); next[i] = e; if (said.isEmpty()) said = said(all[i], e, c, which.size) } } catch (e: RhException) { return EventChanged.Refused(e.message.orEmpty()) }
        if (next != all) _state.value = s.copy(events = next, revision = s.revision + 1)
        return EventChanged.Taken(if (all.size > 1 && which.size == 1 && c.out == null && said.isNotEmpty()) "\"${CalendarAdd.flat(all[which[0]].event.title, 80)}\": $said" else said)
    }

    private fun one(e: CardEvent, c: EventChange): CardEvent {
        if (c.out != null && c == EventChange(event = c.event, out = c.out)) return e.copy(out = c.out)
        if (e.fixed) throw RhException("\"${CalendarAdd.flat(e.full.title, 80)}\" is in your calendar already. Say in the chat what to change.")
        var f = e.full; var hidden = e.hidden
        c.title?.let { t -> val name = CalendarAdd.flat(t, 200).ifEmpty { throw RhException("An event needs a title.") }; if (c.private ?: e.private) hidden = name else f = f.copy(title = name) }
        if (c.private == true && !e.private && c.title == null) hidden = APPOINTMENT
        c.place?.let { f = f.copy(place = CalendarAdd.flat(it, 300)) }
        f = timed(f, c)
        // Minutes before the start of a day are another time than minutes before an hour.
        val kept = e.reminder.takeIf { f.allDay == e.full.allDay || it == NONE || it == EVENING }
        val reminder = if (c.remindAt != null) at(c.remindAt, f) else if (c.reminder == null) kept else if (c.reminder == OWN) null else asked(c.reminder, f)
        return e.copy(full = f, picked = e.picked || c.day != null && e.days.isNotEmpty(), private = c.private ?: e.private, hidden = hidden, reminder = reminder, out = c.out ?: e.out, edited = true,
            near = if (f.begin == e.full.begin && f.end == e.full.end && f.title == e.full.title) e.near else null, step = null)
    }

    /** Looks at the calendars for each event that was not looked at since it changed. */
    suspend fun look() {
        for (i in _state.value.events.indices) {
            val e = _state.value.events[i]; if (e.near != null) continue
            val new = e.event; val all = near(new)
            // An event that the person edited is never turned into a change of one that is there.
            val step = if (e.edited) null else CalendarAdd.again(new, all, facts)
            synchronized(this) { val s = _state.value; val x = s.events[i]; if (x.near == null && x.event == new) _state.value = s.copy(events = s.events.toMutableList().also { it[i] = x.copy(near = all, step = step) }) }
        }
    }

    // ---- the yes ----

    /**
     * The yes: the call as the card shows it, or null when it cannot be written yet. From then on nothing changes. With [revision] it counts only
     * while the card is as it was at that revision, for a yes to words that were spoken before. A second yes gives the same call.
     */
    @Synchronized fun add(revision: Int? = null): JsonObject? {
        added?.let { return it }
        val s = _state.value
        if (!s.ready || s.closed || revision != null && revision != s.revision) return null
        _state.value = s.copy(closed = true)
        return settled(s).also { added = it }
    }
    /** The no. */
    @Synchronized fun close() { _state.value = _state.value.copy(closed = true) }

    private fun settled(s: EventCardState): JsonObject {
        val list = call["events"] as? JsonArray ?: return part(call, s.events[0], given[0])
        val now = s.events.indices.filter { !s.events[it].out }.map { i -> part(list[i] as JsonObject, s.events[i], given[i]) }
        return if (now == list.toList()) call else JsonObject(call + ("events" to JsonArray(now)))
    }
    /** What the person changed is written over [o], and the rest stays as the call has it. */
    private fun part(o: JsonObject, e: CardEvent, was: NewEvent): JsonObject {
        val n = e.event; val out = LinkedHashMap<String, JsonElement>(o)
        fun put(k: String, v: String) { if (v.isEmpty()) out.remove(k) else out[k] = JsonPrimitive(v) }
        if (n.title != was.title) put("title", n.title); if (n.place != was.place) put("location", n.place); if (n.notes != was.notes) put("notes", n.notes)
        if (e.picked) out.remove("weekday")
        if (n.begin != was.begin || n.end != was.end || n.allDay != was.allDay) {
            val start = (o["start"] as? JsonPrimitive)?.contentOrNull.orEmpty(); val end = (o["end"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            // The day of the source is no longer the day of the event.
            if (n.first != was.first) out.remove("weekday")
            put("start", if (n.allDay) "${n.first}" else at(n.begin, start, n.zone)); put("end", if (n.allDay) (if (n.last == n.first) "" else "${n.last}") else if (n.assumed) "" else at(n.end, end.ifEmpty { start }, n.zone))
        }
        // A time of day in the call would mean another reminder once the event has moved.
        if (n.reminder == null) out.remove(CalendarAdd.REMINDER) else if (e.edited) out[CalendarAdd.REMINDER] = when (n.reminder) { NONE -> JsonPrimitive("none"); EVENING -> JsonPrimitive("evening"); else -> JsonPrimitive(n.reminder) }
        // The title and the note are the private ones by now, also when the person gave it a name of their own.
        out.remove(CalendarAdd.PRIVATE)
        return JsonObject(out)
    }
    /** A time as [like] has it: with its offset to UTC, or the clock of [zone]. */
    private fun at(ms: Long, like: String, zone: ZoneId): String = runCatching { OffsetDateTime.parse(like.replace(' ', 'T')).offset }.getOrNull()?.let { Instant.ofEpochMilli(ms).atOffset(it).toString() } ?: Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime().toString()

    // ---- its words ----

    /** All of the card in lines, for a notification, see [CalendarAdd.card]. */
    fun summary(): String {
        val kept = _state.value.kept.ifEmpty { _state.value.events }; val of = java.util.IdentityHashMap<NewEvent, CardEvent>(); val new = kept.map { e -> e.event.also { of[it] = e } }
        val known = kept.mapNotNull { it.step }.associate { it.was to it.facts }
        return CalendarAdd.card(new, into, here, now, { known[it] }) { of[it]?.near.orEmpty() }
    }

    /** What is at the same time as event [i], or null. */
    fun clash(i: Int): List<Occurrence> = _state.value.events[i].let { e -> CalendarAdd.clashes(e.event, e.near.orEmpty(), here) - CalendarAdd.same(e.event, e.near.orEmpty()).toSet() }
    /** Whether event [i] is in the calendar as it is, so that nothing is written for it. */
    fun there(i: Int): Boolean = _state.value.events[i].let { CalendarAdd.there(it.event, it.near.orEmpty()) }
    /** What the calendar itself gives an event like [e]. */
    fun own(e: CardEvent): Int? = if (e.full.allDay) usual.allDay else usual.timed
    /** The reminder of [e] in words: what the person asked for, or what the calendar gives. */
    fun reminder(e: CardEvent): String = remind(e.reminder ?: own(e), e.full.allDay)

    /** The card as one hears it: what, when, how long and the first clash, then the question. */
    fun spoken(): String = "${facts()} ${question()}"
    fun facts(): String {
        val s = _state.value; val kept = s.events.withIndex().filter { !it.value.out }
        if (kept.size == 1) return kept[0].let { (i, e) -> val n = e.event
            val long = if (n.allDay) "" else ", for ${long(n)}" + if (n.assumed) ", which is assumed" else ""
            "${n.title}, ${if (e.open) (if (n.allDay) "all day" else clock(n)) else moment(n)}$long." + if (e.open) "" else if (e.fixed) " It is in your calendar, and something new goes into it." else if (there(i)) " It is in your calendar already." else clash(i).firstOrNull()?.let { " At the same time: ${it.title.ifEmpty { "another event" }}." }.orEmpty()
        }
        val first = kept.take(5).joinToString("; ") { (_, e) -> "${e.event.title}, ${moment(e.event)}" }
        return "${kept.size} events: $first" + (if (kept.size > 5) "; and ${kept.size - 5} more" else "") + "."
    }
    fun question(): String {
        val s = _state.value; val kept = s.kept
        s.events.firstOrNull { it.open }?.let { e ->
            val d = e.days.map(::day); val names = if (d.size < 2) d.joinToString() else d.dropLast(1).joinToString(", ") + " or " + d.last()
            return (if (kept.size > 1) "For \"${e.event.title}\" the" else "The") + " source says ${CalendarAdd.flat(e.full.said, 20)}, but the date is a ${weekday(e.full.first.dayOfWeek)}. Which day is it: $names?"
        }
        val it = if (kept.size == 1) "it" else "them"
        return if (into == null) "Shall I open $it in your calendar app?" else if (kept.isNotEmpty() && kept.all { e -> e.fixed }) "Shall I change $it?" else "Shall I add $it?"
    }

    private fun said(was: CardEvent, e: CardEvent, c: EventChange, of: Int): String {
        val a = was.event; val b = e.event; val l = ArrayList<String>()
        if (c.out != null && was.out != e.out) l += "\"${CalendarAdd.flat(b.title, 80)}\" is ${if (e.out) "left out" else "back in"}."
        if (c.private != null && was.private != e.private) l += if (e.private) "Private: it is called \"${b.title}\", without a note." else "Not private: it is called \"${b.title}\"."
        else if (a.title != b.title) l += "Now called \"${b.title}\"."
        if (a.allDay != b.allDay) l += if (b.allDay) "Now all day." else "Now at ${clock(b)}."
        else if (a.begin != b.begin) l += "Moved to ${if (b.allDay) day(b.first) else if (a.first != b.first) "${day(b.first)}, ${clock(b)}" else clock(b)}."
        else if (e.picked && !was.picked) l += "It stays on ${moment(b)}."
        if (!b.allDay && !a.allDay && (a.end - a.begin != b.end - b.begin || a.assumed && !b.assumed)) l += "Now ${long(b)}, until ${if (b.last == b.first) "" else day(b.last) + ", "}${time(b.end, b.zone)}."
        if (a.place != b.place) l += if (b.place.isEmpty()) "The place is taken off." else if (of > 1) "The place of all $of is ${b.place}." else "The place is ${b.place}."
        if (was.reminder != e.reminder) l += reminder(e).let { if (it == NO_REMINDER) "$it." else "Reminder${if (of > 1) " for all $of" else ""}: ${it.replaceFirstChar(Char::lowercase)}." }
        return l.joinToString(" ")
    }

    /** What the model reads beside the result, since it only knows its own call. Empty when the card was left as it was. */
    fun told(): String {
        val s = _state.value; val l = ArrayList<String>()
        fun q(t: String) = "\"${CalendarAdd.flat(t, 80)}\""
        val changed = s.events.zip(given).filter { !it.first.out }.mapNotNull { (e, was) ->
            val n = e.event
            val what = listOfNotNull("title".takeIf { !e.private && n.title != was.title }, "time".takeIf { n.begin != was.begin || n.end != was.end || n.allDay != was.allDay }, "place".takeIf { n.place != was.place }, "reminder".takeIf { n.reminder != was.reminder }, "private setting".takeIf { was.private && !e.private })
            if (what.isEmpty()) null else (if (what.size == 1) "the ${what[0]}" else what.dropLast(1).joinToString(", ") { "the $it" } + " and the ${what.last()}") + " of ${q(n.title)}"
        }
        if (changed.isNotEmpty()) l += "$SAVED: ${changed.joinToString("; ")}."
        val (asked, made) = s.events.zip(given).filter { it.first.private && !it.first.out }.partition { it.second.private }
        if (made.isNotEmpty()) l += "The user made ${made.joinToString(", ") { q(it.first.event.title) }} private: no kind and no reason in its title or notes. Keep that in later changes."
        if (asked.isNotEmpty()) l += CalendarAdd.kept(asked.map { it.first.event })
        s.events.filter { it.out }.let { o -> if (o.isNotEmpty()) l += "Left out by the user, so do not add it again unasked: ${o.joinToString(", ") { q(it.event.title) }}." }
        return l.joinToString(" ")
    }

    private fun day(d: LocalDate) = (if (d.year == Instant.ofEpochMilli(now).atZone(here).year) full else fullYear).format(d)
    private fun time(ms: Long, z: ZoneId) = clock.format(Instant.ofEpochMilli(ms).atZone(z))
    private fun clock(e: NewEvent) = time(e.begin, e.zone)
    private fun moment(e: NewEvent) = if (e.allDay) day(e.first) + (if (e.last != e.first) " to ${day(e.last)}" else "") + ", all day" else "${day(e.first)}, ${clock(e)}"

    companion object {
        /** How the line begins that tells the model of a changed card. It is not for the person. */
        const val SAVED = "Saved as it stands above, not as in the call, since the user changed this on the card"
        const val NONE = -1
        /** At six in the evening of the day before. */
        const val EVENING = -2
        /** Only in a change: back to what the calendar gives. */
        const val OWN = -3
        const val APPOINTMENT = "Appointment"
        const val EVENING_WORDS = "The evening before"
        const val NO_REMINDER = "No reminder"
        /** Most calendars do not tell whether they give a reminder, so neither yes nor no would be true. */
        const val OWN_WORDS = "Up to the calendar"
        const val ALL_DAY_REMINDER = "It is all day, so its reminder is the evening before or at a time, such as 08:00."
        private const val HOUR = 3_600_000L; private const val DAY = 24 * HOUR
        private val full = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH); private val fullYear = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH)
        private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
        private fun weekday(d: DayOfWeek) = d.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
        private fun utc(d: LocalDate) = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

        private val before = Regex("(\\d+(?:\\.\\d+)?) ?(m|min|h|d|w)?[a-z]*(?: (?:before|early|earlier|prior)\\b.*)?")
        /** The reminder in the words that models write, such as "60", "1 hour before" or "evening before", or null. A time of day is another thing, see [at]. */
        fun asked(said: String): Int? {
            val w = said.trim().lowercase()
            if (w == "none" || w == "no" || w == "no reminder" || w == "-1") return NONE
            if (Regex("(?:the )?evening(?: before)?").matches(w)) return EVENING
            val (n, unit) = before.matchEntire(w.removePrefix("-"))?.destructured ?: return null
            return (n.toDouble() * when (unit) { "h" -> 60; "d" -> 1_440; "w" -> 10_080; else -> 1 }).toInt()
        }
        /** The minutes [m] that somebody asked for. "A day before" a whole day is the evening before, not midnight, and an hour before midnight is nothing that anybody wants. */
        fun asked(m: Int, e: NewEvent): Int = if (!e.allDay || m < 0) m else if (m < 360) throw RhException(ALL_DAY_REMINDER) else (if (m % 1_440 == 0) m - 1_080 else m).let { if (it == 360) EVENING else it }
        /** The reminder at [t]: of a whole day on the day itself, else the last such time before the start. */
        fun at(t: LocalTime, e: NewEvent): Int {
            if (e.allDay) return -maxOf(t.hour * 60 + t.minute, 5)
            fun on(d: LocalDate) = d.atTime(t).atZone(e.zone).toInstant().toEpochMilli()
            return ((e.begin - on(e.first).let { if (it > e.begin) on(e.first.minusDays(1)) else it }) / 60_000).toInt()
        }
        /** The reminder [r] in words, null for one that nobody knows. */
        fun remind(r: Int?, allDay: Boolean): String = when (r) { null -> OWN_WORDS; NONE -> NO_REMINDER; EVENING -> EVENING_WORDS; else -> before(r, allDay) }

        /** The minutes before the start of [e] that [reminder] means. */
        fun minutes(reminder: Int?, e: NewEvent): Int? = if (reminder != EVENING) reminder else if (e.allDay) 360 else
            Duration.between(e.first.minusDays(1).atTime(18, 0).atZone(e.zone).toInstant(), Instant.ofEpochMilli(e.begin)).toMinutes().toInt()

        /** [e] with the day and the times of [c]. */
        internal fun timed(e: NewEvent, c: EventChange): NewEvent {
            var day = c.day ?: e.first
            if (e.allDay && c.start == null && c.allDay != false) {
                if (c.end != null || c.minutes != null || c.by != null) throw RhException("\"${CalendarAdd.flat(e.title, 80)}\" is all day. Give it a time first.")
                val by = Duration.ofDays(day.toEpochDay() - e.first.toEpochDay()).toMillis()
                return e.copy(begin = e.begin + by, end = e.end + by)
            }
            if (c.allDay == true) { val at = utc(day); return e.copy(begin = at, end = at + DAY, allDay = true, assumed = false, moved = false) }
            val was = if (e.allDay) null else Instant.ofEpochMilli(e.begin).atZone(e.zone).toLocalTime()
            if (c.day == null && c.start == null && c.by == null && c.end == null && c.minutes == null && !e.allDay) return e
            var start = day.atTime(c.start ?: was ?: LocalTime.of(9, 0))
            c.by?.let { start = start.plusMinutes(it.toLong()); day = start.toLocalDate() }
            val moves = c.day != null || c.start != null || c.by != null || e.allDay
            val begin = if (moves) start.atZone(e.zone).toInstant().toEpochMilli() else e.begin
            var out = e.copy(begin = begin, end = begin + if (e.allDay) HOUR else e.end - e.begin, allDay = false, assumed = e.assumed || e.allDay, moved = if (moves) Instant.ofEpochMilli(begin).atZone(e.zone).toLocalDateTime() != start else e.moved)
            c.end?.let { t ->
                val from = Instant.ofEpochMilli(begin).atZone(e.zone).toLocalDateTime(); val last = Instant.ofEpochMilli(out.end).atZone(e.zone).toLocalDate()
                fun ms(d: LocalDate) = d.atTime(t).atZone(e.zone).toInstant().toEpochMilli()
                // Of an event of some days only the time of the last one changes. A shorter one that ends at an earlier hour goes over midnight.
                val end = if (out.end - begin >= DAY) ms(last) else ms(from.toLocalDate()).let { if (it > begin) it else ms(from.toLocalDate().plusDays(1)).also { n -> if (n - begin > DAY / 2) throw RhException("The end is before the start.") } }
                if (end <= begin) throw RhException("The end is before the start.")
                out = out.copy(end = end, assumed = false)
            }
            c.minutes?.let { if (it < 1) throw RhException("An event lasts at least a minute."); if (it > 14 * 24 * 60) throw RhException("That is longer than two weeks."); out = out.copy(end = begin + it * 60_000L, assumed = false) }
            return out
        }

        fun long(e: NewEvent): String { val m = ((e.end - e.begin) / 60_000).toInt(); return long(m) }
        fun long(m: Int): String = listOfNotNull((m / 60).takeIf { it > 0 }?.let { if (it == 1) "1 hour" else "$it hours" }, (m % 60).takeIf { it > 0 || m == 0 }?.let { if (it == 1) "1 minute" else "$it minutes" }).joinToString(" ")

        /** A reminder of [m] minutes before the start. A whole day starts at midnight, so there it is a time of a day. */
        fun before(m: Int, allDay: Boolean): String {
            if (allDay) { val at = LocalDateTime.of(2000, 1, 10, 0, 0).minusMinutes(m.toLong()); val days = 10 - at.dayOfMonth; val t = clock.format(at)
                return if (m == 360) EVENING_WORDS else if (days <= 0) "On the day at $t" else if (days == 1) "The day before at $t" else "$days days before at $t" }
            return when { m <= 0 -> "At the start"; m % 10_080 == 0 -> (m / 10_080).let { if (it == 1) "1 week before" else "$it weeks before" }; m % 1_440 == 0 -> (m / 1_440).let { if (it == 1) "1 day before" else "$it days before" }
                m % 60 == 0 -> (m / 60).let { if (it == 1) "1 hour before" else "$it hours before" }; else -> "$m min before" }
        }

        private val short = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH); private val shortYear = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
        /** A wrong year is easy to miss, so another one is named. */
        fun name(d: LocalDate, now: Long, here: ZoneId): String = (if (d.year == Instant.ofEpochMilli(now).atZone(here).year) short else shortYear).format(d)
        fun span(e: NewEvent, now: Long, here: ZoneId): String = if (e.allDay) "All day" + (if (e.last != e.first) ", to ${name(e.last, now, here)}" else "")
            else "${clock.format(Instant.ofEpochMilli(e.begin).atZone(e.zone))} to ${if (e.last == e.first) "" else name(e.last, now, here) + ", "}${clock.format(Instant.ofEpochMilli(e.end).atZone(e.zone))}"
        /** For a screen reader, which hears the weekday in full. */
        fun spoken(d: LocalDate): String = fullYear.format(d)
        fun asks(open: Int) = if (open == 1) "Pick the day of 1 event first." else "Pick the days of $open events first."
    }
}
