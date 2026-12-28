package app.caboose.calendar

import app.caboose.data.Message
import app.caboose.net.RhException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** One event of a card: all that was done to it, the first act first. */
class KeptEvent(val acts: List<Act>) {
    class Act(val row: Message, val made: Written)
    val first: Written get() = acts.first().made
    val last: Written get() = acts.last().made
    /** The name of the event on the card. It stays when the event is put back under another number. */
    val key: String get() = first.key
    val gone: Boolean get() = last.how == Written.OUT || last.how == Written.HIDDEN
    /** What the source says and the model did not take. A later act settles it. */
    val says: Written? get() = last.takeIf { it.says.isNotEmpty() }
    /** [says] on a card whose event a later answer wrote again: [later] is the last that the chat has of it, and the card before it says nothing. */
    fun says(later: Written?): Written? = says?.takeIf { (later ?: last) == last }
}

/**
 * What the calendar acts of one answer came to, for its one card, see docs/architecture/calendar-events.md. [at] is the answer that shows it, null
 * while there is none. [rows] are the receipts in the order in which they were written: those of the answer, and then each tap on the card.
 */
class EventGroup(val rows: List<Message>, val at: Long?, /** The rows of an answer before, whose events this one only changed again. */ private val before: Int = 0) {
    val id: Long get() = rows.first().id
    val events: List<KeptEvent> = run {
        val out = LinkedHashMap<String, ArrayList<KeptEvent.Act>>()
        for (r in rows) for (w in CalendarAdd.written(r.made)) out.getOrPut(w.instead.ifEmpty { w.key }) { ArrayList() } += KeptEvent.Act(r, w)
        // What the answer added and took out again itself was never there.
        out.values.map(::KeptEvent).filterNot { it.first.how.isEmpty() && it.gone && it.last.on == 0L }
    }
    /** The rows that one Undo takes back, the newest first: the last tap, or else all that the last answer did. */
    val step: List<Message> get() = if (tapped) listOf(rows.last()) else rows.drop(before).reversed()
    val tapped: Boolean get() = rows.last().let(EventResults::on) != 0L
    /** Whether one Undo ends with the calendar as it was before the first answer. */
    val whole: Boolean get() = !tapped && before == 0
}

/** The cards of a chat, without its calendar. */
object EventResults {
    internal fun on(m: Message): Long = CalendarAdd.written(m.made).firstOrNull()?.on ?: 0L
    private fun keys(l: List<Message>) = l.flatMap { r -> CalendarAdd.written(r.made).map { it.instead.ifEmpty { it.key } } }.toSet()

    /** The receipts in [all], a chat in its order, put together to one card for each answer. */
    fun of(all: List<Message>): List<EventGroup> {
        class Open(val rows: MutableList<Message>, val at: Long?, val joined: Int, /** Which answer of the chat it is. */ val turn: Int)
        val out = ArrayList<Open>(); val open = ArrayList<Message>(); val taps = ArrayList<Message>(); var asked = false; var answers = 0
        fun close(at: Long?) {
            if (open.isNotEmpty()) {
                val prev = out.lastOrNull(); val made = open.flatMap { CalendarAdd.written(it.made) }
                // "Added" and then "Changed" by the next answer is one result. A tap between them belongs to it as well.
                val joins = prev?.at != null && prev.turn == answers - (if (at == null) 0 else 1) && made.isNotEmpty() && made.all { it.how == Written.CHANGED } && keys(prev.rows + taps.filter { t -> prev.rows.any { it.id == on(t) } }).containsAll(keys(open))
                if (joins) { out.removeAt(out.lastIndex); val mine = taps.filter { t -> prev!!.rows.any { it.id == on(t) } }.filter { it.id < open.first().id }
                    out += Open((prev!!.rows + mine + open).toMutableList(), at, prev.rows.size + mine.size, answers); taps -= mine.toSet() }
                else out += Open(ArrayList(open), at, 0, answers)
                open.clear()
            }
            asked = false
        }
        for (m in all) when {
            m.kind == CalendarAdd.KIND -> if (on(m) != 0L) taps += m else open += m
            // Live keeps the receipt before the words that asked for it, so the first message after an answer closes nothing.
            m.role == "user" -> { if (asked) close(null); asked = true }
            m.role == "assistant" && m.kind == "text" -> { answers++; close(m.id) }
            m.kind == "error" -> close(null)
        }
        close(null)
        for (t in taps) (out.firstOrNull { g -> g.rows.any { it.id == on(t) } }?.rows ?: ArrayList<Message>().also { out += Open(it, null, 0, answers) }) += t
        return out.map { EventGroup(it.rows, it.at, it.joined) }
    }

    /** What [e] was called before the person made it private on the card, null when it is not. */
    fun open(e: KeptEvent): Seen? = if (e.last.title != EventCard.APPOINTMENT) null else e.acts.mapNotNull { it.made.seen }.lastOrNull { it.title != EventCard.APPOINTMENT }

    /** The last that Caboose wrote of each event in the chat, by its key. */
    fun last(all: List<Message>): Map<String, Written> = all.filter { it.kind == CalendarAdd.KIND }.sortedBy { it.id }.flatMap { CalendarAdd.written(it.made) }.associateBy { it.key }

    // ---- a change by a tap ----

    /** [o] with the reminder [remind] after [c], and the reminder that is written, null when that stays. Throws [RhException] with words for the person. */
    fun after(o: Occurrence, c: EventChange, here: ZoneId, /** How it was called before it was made private. */ open: Seen? = null): Pair<Occurrence, Int?> {
        val e = CalendarAdd.event(o, here); val n = EventCard.timed(e, c)
        val title = if (c.private != null) (if (c.private) EventCard.APPOINTMENT else open?.title ?: o.title) else c.title?.let { CalendarAdd.flat(it, 200).ifEmpty { throw RhException("An event needs a title.") } } ?: o.title
        val now = o.copy(title = title, begin = n.begin, end = n.end, allDay = n.allDay, place = c.place?.let { CalendarAdd.flat(it, 300) } ?: o.place, notes = if (c.private == true) "" else if (c.private == false) open?.notes ?: o.notes else o.notes)
        now.event = o.event; now.entry = o.entry; now.facts = o.facts
        val remind = c.reminder?.let { EventCard.minutes(if (it == EventCard.NONE) it else EventCard.asked(it, n), n) }
        return now to remind
    }

    private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    private fun at(ms: Long, here: ZoneId) = clock.format(Instant.ofEpochMilli(ms).atZone(here))
    fun first(s: Seen, here: ZoneId): LocalDate = Instant.ofEpochMilli(s.begin).atZone(if (s.allDay) ZoneOffset.UTC else here).toLocalDate()
    fun span(s: Seen, now: Long, here: ZoneId): String = EventCard.span(CalendarAdd.event(s.event(), here), now, here)

    /** What [was] had in the place of what is [new] in it, in few words: "16:15", "Thu 7 Jan 2027", "\"Lesson\"". */
    fun was(was: Seen, new: Seen, now: Long, here: ZoneId): String {
        val a = first(was, here); val b = first(new, here); val day = EventCard.name(a, now, here)
        return when {
            was.allDay != new.allDay -> if (was.allDay) (if (a == b) "all day" else "$day, all day") else (if (a == b) "" else "$day, ") + span(was, now, here)
            a != b && !was.allDay && at(was.begin, here) != at(new.begin, here) -> "$day, ${at(was.begin, here)}"
            a != b -> day
            was.begin != new.begin -> at(was.begin, here)
            was.end != new.end -> span(was, now, here).replaceFirstChar(Char::lowercase)
            was.title != new.title -> "\"${CalendarAdd.flat(was.title, 60)}\""
            was.place != new.place -> if (was.place.isEmpty()) "without a place" else "at ${CalendarAdd.flat(was.place, 60)}"
            else -> ""
        }
    }
    /** The foot of the card after a tap. */
    fun saved(from: Seen, to: Seen, now: Long, here: ZoneId): String = was(from, to, now, here).let { w ->
        if (w.isNotEmpty()) "Saved. It was $w" else if (from.remind != to.remind) "Saved. " + if (from.remind == null || from.remind == EventCard.NONE) "It had no reminder" else "The reminder was ${EventCard.before(from.remind, from.allDay).replaceFirstChar(Char::lowercase)}" else "Saved" }
    /** What a tap wanted, for the line that says it is not saved. */
    fun wanted(from: Seen, to: Seen, now: Long, here: ZoneId): String = was(to, from, now, here).let { w -> if (w.isEmpty()) "The reminder" else if (w == "without a place") "The new place" else w.removePrefix("at ").replaceFirstChar(Char::uppercase) }

    /** What the last answer did, for the foot: "Added, auto mode". [auto]: nobody was asked. */
    fun did(g: EventGroup, auto: Boolean, now: Long, here: ZoneId): String {
        if (g.tapped) return g.rows.last().content.lineSequence().first()
        val rows = g.step.map { it.id }.toSet(); val acts = g.events.mapNotNull { e -> e.acts.filter { it.row.id in rows }.map { it.made }.ifEmpty { null } }
        val added = acts.count { it.first().how.isEmpty() }; val out = acts.count { l -> l.last().how == Written.OUT || l.last().how == Written.HIDDEN }; val changed = acts.size - added - out
        val words = listOfNotNull(added.takeIf { it > 0 }?.let { n(it, acts.size, "added") }, changed.takeIf { it > 0 }?.let { n(it, acts.size, "changed") }, out.takeIf { it > 0 }?.let { n(it, acts.size, "taken out") }).joinToString(", ").replaceFirstChar(Char::uppercase)
        val one = acts.singleOrNull()?.takeIf { changed == 1 }?.let { l -> val from = l.first().from; val to = l.last().seen; if (from == null || to == null) "" else was(from, to, now, here) }.orEmpty()
        return words + (if (auto) ", auto mode" else "") + if (one.isEmpty()) "" else ". It was $one"
    }
    private fun n(x: Int, of: Int, word: String) = if (x == of) word else "$x $word"

    /** Undo stands on the card on the day of the act. Later the event goes by [Written] of a tap. */
    fun fresh(m: Message, now: Long, here: ZoneId): Boolean = now - m.createdAt < 12 * 3_600_000L || Instant.ofEpochMilli(m.createdAt).atZone(here).toLocalDate() == Instant.ofEpochMilli(now).atZone(here).toLocalDate()

    /** What is the same in [l], said once over a long list: "10 Thursdays, 15:30 to 16:15, from 14 Jan to 18 Mar 2027". Null when they are not alike. */
    fun alike(l: List<Seen>, now: Long, here: ZoneId): String? {
        if (l.size < 4) return null
        val a = l.first(); val days = l.map { first(it, here) }.sorted(); val week = days.first().dayOfWeek
        if (l.any { it.title != a.title || it.allDay != a.allDay || first(it, here).dayOfWeek != week || span(it, now, here) != span(a, now, here) }) return null
        val short = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH); val year = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
        return "${l.size} ${week.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}s, ${span(a, now, here).replaceFirstChar(Char::lowercase)}, from ${(if (days.first().year == days.last().year) short else year).format(days.first())} to ${year.format(days.last())}"
    }

    // ---- what the model hears ----

    /**
     * For the end of the newest message of the chat [all]: how the events stand that the person changed on a card, or whose change they took back
     * there. [told] are the ends of the messages before, so nothing is said twice.
     */
    fun tail(all: List<Message>, told: List<String>, here: ZoneId): String {
        val before = told.flatMap { t -> t.lines().filter { it.startsWith(TOLD) } }
        val now = EventGroup(all.filter { it.kind == CalendarAdd.KIND }.sortedBy { it.id }.ifEmpty { return "" }, null).events.mapNotNull { e ->
            val turn = e.acts.lastOrNull { it.made.on == 0L }?.made ?: e.first; val name = quoted(turn.title); val w = e.last
            val had = before.lastOrNull { "$MARK$name" in it }
            if (w.on == 0L && had == null) return@mapNotNull null
            val s = w.seen ?: return@mapNotNull null
            val line = if (e.gone) "$MARK$name is out of the calendar." else {
                "$MARK$name${if (w.title != turn.title) " is now called ${quoted(w.title)}," else " is"} ${CalendarAdd.time(CalendarAdd.event(s.event(), here), here)}" + (if (s.place.isEmpty()) "" else ", at ${CalendarAdd.flat(s.place, 80)}") +
                    (s.remind?.let { r -> ", reminder: " + EventCard.remind(r, s.allDay).replaceFirstChar(Char::lowercase) } ?: "") + ". {id: ${id(w)}}"
            }
            line.takeIf { had?.contains(it) != true }
        }
        return if (now.isEmpty()) "" else "\n\n$TOLD " + now.joinToString(" ") + "]"
    }
    private fun quoted(t: String) = "\"${CalendarAdd.flat(t, 80)}\""
    private const val TOLD = "[On the event card in this chat the user changed:"
    private const val MARK = "The event "
    internal fun id(w: Written) = EventId.of(if (w.remoteHref.isEmpty()) "phone:${w.id}" else w.uid, w.title, w.seen?.begin ?: w.begin)
}
