package app.caboose.calendar

import app.caboose.place.MapPlaces
import app.caboose.place.Position
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import app.caboose.agent.AgentEvent
import app.caboose.agent.Builtins
import app.caboose.agent.LiveText
import app.caboose.agent.ToolEnv
import app.caboose.agent.ToolStep
import app.caboose.data.Prefs
import app.caboose.mail.MailText
import app.caboose.net.RhException
import app.caboose.remind.Reminders
import app.caboose.surfaces.PhoneStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** One event that is to be written. [begin] and [end] are as Android wants them: an all-day event runs from midnight to midnight UTC, wherever the phone is. */
data class NewEvent(
    val title: String, val begin: Long, val end: Long, val allDay: Boolean, val zone: ZoneId, val place: String = "", val notes: String = "",
    /** The weekday the source names beside the date. */ val said: String = "",
    /** The clocks go forward over the time that was asked for, so it is an hour later. */ val moved: Boolean = false,
    /** The source has no end, so an hour is taken. */ val assumed: Boolean = false,
    /** Minutes before the start that the person asked for, [EventCard.NONE] or [EventCard.EVENING]. Null leaves it to the calendar. */ val reminder: Int? = null,
    /** The person wants no kind and no reason in the calendar. */ val private: Boolean = false,
) {
    val first: LocalDate get() = Instant.ofEpochMilli(begin).atZone(if (allDay) ZoneOffset.UTC else zone).toLocalDate()
    val last: LocalDate get() = if (allDay) Instant.ofEpochMilli(end).atZone(ZoneOffset.UTC).toLocalDate().minusDays(1) else Instant.ofEpochMilli(end).atZone(zone).toLocalDate()
}

/** A calendar that takes new events. [uses] is how many events it has around today. */
data class OpenCalendar(val id: Long, val name: String, val account: String, val primary: Boolean = false, val uses: Int = 0)

/** An event as it stood at one moment. [into]: its calendar on this phone. [remind]: minutes before the start, [EventCard.NONE], or null when nobody asked. */
@Serializable
data class Seen(val title: String, val begin: Long, val end: Long, val allDay: Boolean = false, val place: String = "", val notes: String = "", val calendar: String = "", val into: Long = 0, val remind: Int? = null, /** All days of a series. */ val series: Boolean = false) {
    fun event() = Occurrence(title, begin, end, allDay, place, notes, calendar)
    companion object { fun of(o: Occurrence, remind: Int? = null, series: Boolean = false, into: Long = 0) = Seen(o.title, o.begin, o.end, o.allDay, o.place, o.notes, o.calendar, into, remind, series) }
}

/** An event that Caboose wrote, and what Undo needs. The id is only good on this phone, so title and begin say whether it is still the same event. */
@Serializable
data class Written(
    val id: Long, val title: String, val begin: Long,
    /** The call that wrote it, to tell the kept turn when it is taken out. */ val call: String = "",
    /** A calendar through an account: where the event is, for a change or Undo. Empty for one on this phone. */
    val remoteHref: String = "", val remoteEtag: String = "", val remoteAccount: String = "", val remoteCalendar: String = "", val uid: String = "",
    /** What was done with it. Empty for an event that was added. */ val how: String = "",
    /** The columns as they were, for one on this phone, and its alerts as minutes and way. */ val was: Map<String, String?> = emptyMap(), val alerts: List<List<Int>> = emptyList(),
    /** The place, the note and the end after the write on this phone, for a change as far as it wrote them. Empty on a card of an older version. */ val wrote: Map<String, String?> = emptyMap(),
    /** The text of the event as the server had it. */ val ics: String = "", /** Its ETag before the write, which says whether it was still as the card before left it. */ val before: String = "",
    /** The series that a day of this phone belongs to, which it leaves alone. */ val series: Long = 0,
    /** The days of a series on this phone that stood for themselves at the write to all of it. Null for what does not repeat, and on a card of an older version. */ val apart: List<Long>? = null,
    /** Caboose added it to an account. Versions before 0.21.0 do not say so, see [CalendarAdd.given]. */ val added: Boolean = false,
    /** What the source says, when the model stayed with another time, see [app.caboose.agent.ActCheck]. [better]: the start of it, and the end where it has one. */ val says: String = "", val better: List<String> = emptyList(),
    /** How it stood after the act, and before it for a change, for the card when the calendar cannot be read. Null on a card of an older version. */ val seen: Seen? = null, val from: Seen? = null,
    /** The first row of the card on which the person tapped. 0 for what the assistant did. */ val on: Long = 0, /** The [key] of an event that was put back in the place of another. */ val instead: String = "",
    /** The alerts on this phone before the act, when it changed them. */ val rang: List<List<Int>>? = null,
    /** An added event already taken out by an earlier offline partial Undo, kept so the final note preserves it for [UndoChain.gone]. */ val undone: Boolean = false,
) {
    /** The same for all that was done to one event. */
    val key get() = if (remoteHref.isEmpty()) "phone:$id" else "$remoteAccount $remoteHref"
    companion object {
        const val CHANGED = "changed"
        /** Taken out whole. */ const val OUT = "out"
        /** One day of a series that was taken out, or that has no text of its own. */ const val HIDDEN = "hidden"
    }
}

/** Adds events after one yes for all of them, see docs/architecture/calendar-events.md. Without Android's permission the calendar app opens and the user saves there. */
object CalendarAdd {
    const val NAME = "calendar_add"
    const val LABEL = "calendar.add"
    /** The end of what the tool says of itself. A model that knows no day writes one down that nobody named. */
    const val KNOWN = "Never guess a day they did not name: look in their mail first."
    const val KIND = "events"
    const val MAX = 40
    /** Set by the app before it asks, so that the calendar on the card is the one that is written to. */
    private const val INTO = "calendar_id"
    private const val REMOTE = "calendar_ref"
    /** What the person asked for with the event, in the chat or on the card, see [EventCard]. */
    const val REMINDER = "reminder"
    const val PRIVATE = "hide_title"
    private const val HOUR = 3_600_000L

    private val day = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
    private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

    private fun JsonObject.word(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
    /** On the card a line is the app's own, so no text of an event may start another one. */
    internal fun flat(s: String, max: Int) = MailText.clean(s).replace(Regex("\\s+"), " ").trim().let { if (it.length <= max) it else it.take(max - 1).trimEnd() + "…" }

    /** "Always" from before, or from a backup of that time, was given when this only opened the calendar app. Writing by itself is more, so it is asked again. */
    fun askAgain(perms: Map<String, String>) = if (perms[NAME] == "auto") perms - NAME else perms

    // ---- what the call says ----

    fun events(a: JsonObject, here: ZoneId = ZoneId.systemDefault()): List<NewEvent> {
        // A chat from before there could be several has the event in the call itself.
        val all = (a["events"] as? JsonArray)?.map { it as? JsonObject ?: throw RhException("Each event is an object with title and start.") } ?: listOf(a)
        if (all.isEmpty()) throw RhException("There is no event in the call.")
        if (all.size > MAX) throw RhException("That is more than $MAX events. Add them in several calls.")
        return all.map { one(it, here) }
    }

    private val zoneAliases = mapOf(
        "ET" to "America/New_York", "CT" to "America/Chicago", "MT" to "America/Denver", "PT" to "America/Los_Angeles",
        "EST" to "-05:00", "EDT" to "-04:00", "CST" to "-06:00", "CDT" to "-05:00",
        "MST" to "-07:00", "MDT" to "-06:00", "PST" to "-08:00", "PDT" to "-07:00",
        "CET" to "+01:00", "CEST" to "+02:00", "MEZ" to "+01:00", "MESZ" to "+02:00",
        "GMT" to "UTC", "UTC" to "UTC", "Z" to "UTC", "BST" to "+01:00",
        "JST" to "Asia/Tokyo", "AEST" to "+10:00", "AEDT" to "+11:00",
    )
    private val zoneOffset = Regex("^(?:UTC|GMT)\\s*([+-])(\\d{1,2})(?::?(\\d{2}))?$", RegexOption.IGNORE_CASE)

    /** Resolves an IANA zone name, common abbreviation (EST, JST, ET, PT) or UTC/GMT offset into a [ZoneId]. */
    fun zoneId(raw: String, here: ZoneId = ZoneId.systemDefault()): ZoneId {
        val z = raw.trim()
        if (z.isEmpty()) return here
        val mapped = zoneAliases[z.uppercase(Locale.ROOT)] ?: zoneOffset.matchEntire(z)?.let { m ->
            val sign = m.groupValues[1]; val h = m.groupValues[2].padStart(2, '0'); val min = m.groupValues[3].ifEmpty { "00" }
            "$sign$h:$min"
        } ?: z
        return runCatching { ZoneId.of(mapped) }.getOrElse {
            throw RhException("I do not know the time zone \"${z.take(60)}\". Use its name in the time zone database, or leave it out.")
        }
    }

    private fun one(a: JsonObject, here: ZoneId): NewEvent {
        val title = flat(a.word("title"), 200).ifEmpty { throw RhException("An event needs a title.") }
        val zone = zoneId(a.word("zone"), here)
        val start = a.word("start").replace(' ', 'T'); val end = a.word("end").replace(' ', 'T')
        val place = flat(a.word("location"), 300); val notes = MailText.clean(a.word("notes")).take(2_000)
        val private = a.word(PRIVATE).lowercase() == "true"; val ask = a.word(REMINDER)
        fun date(s: String) = runCatching { LocalDate.parse(s) }.getOrNull()
        date(start)?.let { d ->
            val last = if (end.isEmpty()) d else date(end.substringBefore('T')) ?: throw RhException("I could not read the date \"${end.take(40)}\". Use 2026-12-19.")
            if (last.isBefore(d)) throw RhException("\"$title\" ends before it starts.")
            return NewEvent(title, utc(d), utc(last.plusDays(1)), true, zone, place, notes, a.word("weekday"), private = private).let { it.copy(reminder = reminder(ask, it)) }
        }
        val b = Builtins.parseTime(start, zone)
        val asked = runCatching { LocalDateTime.parse(start) }.getOrNull()
        val moved = asked != null && Instant.ofEpochMilli(b).atZone(zone).toLocalDateTime() != asked
        val given = end.ifEmpty { null }?.let { Builtins.parseTime(it, zone) }
        return NewEvent(title, b, Builtins.eventEnd(b, given), false, zone, place, notes, a.word("weekday"), moved, assumed = given == null || given <= b, private = private).let { it.copy(reminder = reminder(ask, it)) }
    }
    /** The reminder that a call names for [e]. One that cannot be read is told, or it would be lost in silence. */
    private fun reminder(said: String, e: NewEvent): Int? {
        val w = said.lowercase().removePrefix("at ").trim(); if (w.isEmpty() || w == "null") return null
        // The card writes the minutes after midnight of a whole day below zero.
        if (e.allDay) w.toIntOrNull()?.takeIf { it < EventCard.NONE }?.let { return it }
        // Small models write the whole moment.
        if (moment.containsMatchIn(w)) runCatching { Builtins.parseTime(w.uppercase().replace(' ', 'T'), e.zone) }.getOrNull()?.let { at ->
            val m = ((if (e.allDay) e.first.atStartOfDay(e.zone).toInstant().toEpochMilli() else e.begin) - at) / 60_000
            if (m in (if (e.allDay) -1_440 else 0)..80_640) return if (e.allDay && m == 360L) EventCard.EVENING else m.toInt()
        }
        return EventCard.asked(w)?.let { EventCard.asked(it, e) } ?: EventCard.at(runCatching { LocalTime.parse(if (w.indexOf(':') == 1) "0$w" else w) }.getOrElse { throw RhException("I could not read the reminder \"${flat(said, 40)}\". Use how long before the start, such as 1 hour, \"evening before\" or a time such as 08:00.") }, e)
    }
    private val moment = Regex("^\\d{4}-\\d{2}-\\d{2}[t ]\\d{2}:")
    /** [e] as it goes into the calendar. The card has done this already, so it is for a call that nobody saw a card of. */
    internal fun covered(e: NewEvent): NewEvent = if (e.private) e.copy(title = EventCard.APPOINTMENT, notes = "") else e
    internal fun kept(l: List<NewEvent>) = "${l.joinToString(", ") { "\"${flat(it.title, 80)}\"" }} ${if (l.size == 1) "is" else "are"} private, as the user asked: no kind and no reason in the title or notes. Keep that in later changes."
    /** The reminder of [e] for a line about it, when the person asked for one. */
    private fun reminded(e: NewEvent) = e.reminder?.let { "Reminder: ${EventCard.remind(it, e.allDay).replaceFirstChar(Char::lowercase)}" }
    private fun utc(d: LocalDate) = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    // ---- what is checked before anybody is asked ----

    private val names: Map<String, Set<DayOfWeek>> by lazy {
        val out = HashMap<String, MutableSet<DayOfWeek>>()
        for (l in listOf("en", "de", "fr", "es", "it", "pt", "nl", "pl", "cs", "sv", "da", "nb", "fi", "tr").map { Locale.forLanguageTag(it) } + Locale.getDefault()) for (d in DayOfWeek.entries)
            for (s in listOf(TextStyle.FULL, TextStyle.SHORT, TextStyle.FULL_STANDALONE)) out.getOrPut(bare(d.getDisplayName(s, l))) { mutableSetOf() } += d
        out
    }
    private fun bare(s: String) = s.lowercase().trim(' ', '.', ',')

    /** The days [said] can mean. Short names are not the same in every language: "do" is Thursday in German and Sunday in Spanish. */
    fun weekday(said: String): Set<DayOfWeek> = names[bare(said)].orEmpty()

    /** Whether the weekday in the source and the date do not go together. One that cannot be read says nothing. */
    fun doubtful(e: NewEvent): Boolean = weekday(e.said).let { it.isNotEmpty() && e.first.dayOfWeek !in it }

    /** True when the user must be asked whatever they allow: a date that contradicts its own source. */
    fun mustAsk(tool: String, a: JsonObject): Boolean = tool == NAME && INTO in a && runCatching { events(a).any(::doubtful) }.getOrDefault(false)

    /** What the result of a scheduled run says first when nobody gave the OK, whatever the model wrote. */
    fun waits(asked: Collection<String>) = "Not done, it needs your OK: ${asked.joinToString(" ")} Open the chat and tap Go on."

    /** Whether the call changes an event that is there and has other people. Who lets Caboose add events by itself was never told that they may get a mail. */
    suspend fun tells(ctx: Context, tool: String, a: JsonObject): Boolean = tool == NAME && withContext(Dispatchers.IO) {
        try {
            val new = events(a).map(::covered); val far = farOf(ctx, new)
            new.any { e -> again(e, near(ctx, e.begin, e.end, far)) { o -> CalendarChange.facts(ctx, o) }?.let { it.facts.guests > 0 } == true }
        } catch (e: RhException) { false } // The call itself says what is wrong.
    }

    /** The date itself, the same date in another year, and the nearest day with that weekday. None of the others is over. */
    fun others(e: NewEvent, now: Long, here: ZoneId): List<LocalDate> {
        val want = weekday(e.said); val d = e.first; val today = Instant.ofEpochMilli(now).atZone(here).toLocalDate()
        fun fits(x: LocalDate?) = x?.takeIf { it.dayOfWeek in want && !it.isBefore(today) }
        val year = listOf(1L, -1L).firstNotNullOfOrNull { n -> fits(d.plusYears(n).takeIf { it.month == d.month && it.dayOfMonth == d.dayOfMonth }) }
        val near = listOf(-1L, 1L, -2L, 2L, -3L, 3L).firstNotNullOfOrNull { fits(d.plusDays(it)) }
        return listOfNotNull(d, near, year).distinct()
    }

    /** The card for the call [a], with what the calendars have at its times. Nothing is written by it. */
    suspend fun cardOf(ctx: Context, a: JsonObject): EventCard = withContext(Dispatchers.IO) {
        val into = into(ctx, a); val new = events(a); val here = ZoneId.systemDefault()
        var far = if (into == null) emptyList() else farOf(ctx, new); var from = new.minOf { it.begin }; var to = new.maxOf { it.end }
        EventCard(a, into?.name, here, System.currentTimeMillis(), (into as? WriteInto.Remote)?.entry?.calendar?.usual ?: UsualReminder(), facts = { o -> CalendarChange.facts(ctx, o) }) { e ->
            withContext(Dispatchers.IO) {
                if (into == null) return@withContext emptyList()
                // The person moved it out of what was asked for.
                if (e.begin < from || e.end > to) { val more = farOf(ctx, listOf(e)); far = (far + more).distinct(); from = minOf(from, e.begin); to = maxOf(to, e.end) }
                near(ctx, e.begin, e.end, far)
            }
        }.also { it.look() }
    }

    private fun days(o: Occurrence, here: ZoneId): ClosedRange<LocalDate> =
        if (o.allDay) Instant.ofEpochMilli(o.begin).atZone(ZoneOffset.UTC).toLocalDate().let { it..maxOf(it, Instant.ofEpochMilli(o.end).atZone(ZoneOffset.UTC).toLocalDate().minusDays(1)) }
        else Instant.ofEpochMilli(o.begin).atZone(here).toLocalDate()..Instant.ofEpochMilli(maxOf(o.begin, o.end - 1)).atZone(here).toLocalDate()

    fun there(e: NewEvent, all: List<Occurrence>): Boolean = same(e, all).isNotEmpty()
    internal fun same(e: NewEvent, all: List<Occurrence>) = all.filter { it.begin == e.begin && it.allDay == e.allDay && flat(it.title, 200).equals(e.title, true) }

    /** The event that is there already, with what the call says of it that is new: a place, an end, notes. Null when nothing is, or when it can only be read. */
    fun again(e: NewEvent, all: List<Occurrence>, facts: (Occurrence) -> EventFacts?): EventStep? {
        val (o, f) = same(e, all).firstNotNullOfOrNull { o -> facts(o)?.let { o to it } } ?: return null
        return EventEdits.again(o, e)?.let { EventStep(o, it, f) }
    }
    fun event(o: Occurrence, here: ZoneId) = NewEvent(o.title, o.begin, o.end, o.allDay, here, o.place, o.notes)

    /** What takes the same time. An all-day event is only in the way of another one, or the holidays would clash with every lesson. */
    fun clashes(e: NewEvent, all: List<Occurrence>, here: ZoneId): List<Occurrence> = all.filter { o ->
        if (o.free || o.answer == Attendees.ATTENDEE_STATUS_DECLINED) false
        else if (e.allDay) o.allDay && days(o, here).let { it.start <= e.last && it.endInclusive >= e.first }
        else if (o.allDay) days(o, here).let { d -> Instant.ofEpochMilli(e.begin).atZone(here).toLocalDate() <= d.endInclusive && Instant.ofEpochMilli(e.end - 1).atZone(here).toLocalDate() >= d.start }
        else o.begin < e.end && (o.end > e.begin || o.begin == o.end && o.begin == e.begin)
    }

    /** The calendar for new events: the one named for this call, the one used before, or the one with most events. */
    fun choose(all: List<OpenCalendar>, named: String, before: Long): OpenCalendar? {
        if (all.isEmpty()) return null
        if (named.isNotBlank()) return all.firstOrNull { it.name.equals(named.trim(), true) } ?: all.firstOrNull { it.name.contains(named.trim(), true) || it.account.contains(named.trim(), true) }
            ?: throw RhException("No calendar that takes new events is called \"${flat(named, 60)}\". There is: ${all.joinToString(", ") { flat(it.name, 40) }}.")
        return all.firstOrNull { it.id == before } ?: all.sortedWith(compareByDescending<OpenCalendar> { it.uses }.thenByDescending { it.primary }.thenBy { it.id }).first()
    }

    const val READ_FIRST = "Nothing was added yet. An event has no place, and the mails were only searched, which shows a part of each. Read them with email_read, since the place is often at the end or in the signature, then call this again with all events."

    /** What the model has to look at before the person is asked, or null. Told once in a turn, so it never stands in the way of what the person wants. */
    suspend fun first(ctx: Context, tool: String, a: JsonObject, before: List<ToolStep>): String? {
        // A call that went back for its day or its time is no earlier look at the day, see [app.caboose.agent.ActCheck].
        if (tool != NAME || before.any { it.name == LABEL && it.corrected.isEmpty() }) return null
        if (unread(tool, a, before)) return READ_FIRST
        val new = runCatching { events(homed(ctx, a)) }.getOrNull() ?: return null; val z = ZoneId.systemDefault()
        return withContext(Dispatchers.IO) {
            val far = farOf(ctx, new)
            val kin = new.mapNotNull { e -> val day = Instant.ofEpochMilli(e.begin).atZone(z).toLocalDate().atStartOfDay(z)
                EventEdits.kin(e.title, e.begin, near(ctx, day.toInstant().toEpochMilli(), day.plusDays(1).toInstant().toEpochMilli(), far), z) }.distinct()
            if (kin.isEmpty()) null else "$NOT_YET On the same day there is already:\n" + kin.joinToString("\n") { "- ${flat(it.title, 80)}, ${time(event(it, z), z)} {id: ${EventId.of(it)}}" } +
                "\nWhen the user means that event, change it with calendar_change. When it is another one, call this again with all events."
        }
    }

    private val named = Regex("\\{id: ([^}]+)\\}")
    /** The events that Caboose wrote in the [steps] of this turn, and before the newest message of [chat]. Live keeps the receipt of an event before the words that asked for it, so one message more is looked at. Each has the name it was given and the one since a change, which an Undo of that change takes away again. */
    fun made(steps: List<ToolStep>, chat: List<app.caboose.data.Message>): Set<String> {
        val before = chat.dropLastWhile { it.role != "user" }.dropLast(1); val from = before.withIndex().filter { it.value.role == "user" }.takeLast(2).firstOrNull()?.index ?: 0
        val rows = before.drop(from).filter { it.kind == KIND }.flatMap { m -> written(m.made) }
        return (steps.filter { it.status == "done" && (it.name == LABEL || it.name == CalendarChange.LABEL) && !it.result.startsWith(NOT_YET) }.flatMap { s -> named.findAll(s.result).map { it.groupValues[1] } } +
            rows.map { w -> EventId.of(if (w.remoteHref.isEmpty()) "phone:${w.id}" else w.uid, w.title, w.begin) }).flatMap { listOf(it, EventId.now(it)) }.toSet()
    }
    /** The events that [steps] wrote, a line for each with the name that calendar_change takes. */
    fun did(steps: List<ToolStep>): String = steps.filter { it.status == "done" && (it.name == LABEL || it.name == CalendarChange.LABEL) && !it.result.startsWith(NOT_YET) }.flatMap { s -> s.result.lines().filter { it.startsWith("- ") && named.containsMatchIn(it) } }
        .plus(steps.filter { it.status == "done" && it.name == Reminders.LABEL }.map { "- " + it.result.lines().first() }.filter { it.startsWith("- " + LiveText.REMINDER) }).joinToString("\n")
    /** A change sets no reminder, and small models ask for one that nobody named. */
    const val NO_REMINDER = "\nNo reminder was set with it. Say so only when the user asked for one."
    fun reminds(a: JsonObject) = runCatching { events(a).any { it.reminder != null } }.getOrDefault(false)
    /** The change that the call [a] comes to when it is about an event that was [made] just now, see [EventEdits.corrects]. Null for any other. */
    suspend fun corrects(ctx: Context, tool: String, a: JsonObject, made: Set<String>): JsonObject? {
        if (tool != NAME || made.isEmpty()) return null
        val e = runCatching { events(a).singleOrNull() }.getOrNull() ?: return null; val z = ZoneId.systemDefault()
        val o = withContext(Dispatchers.IO) { val day = e.first.atStartOfDay(z).toInstant().toEpochMilli(); EventEdits.corrects(e, near(ctx, day, day + 24 * HOUR, farOf(ctx, listOf(e))), made, z) } ?: return null
        fun at(ms: Long) = Instant.ofEpochMilli(ms).atZone(z).toLocalDateTime().toString()
        return buildJsonObject { putJsonArray("changes") { addJsonObject {
            put("id", EventId.of(o)); put("start", at(e.begin)); if (!e.assumed) put("end", at(e.end))
            if (e.place.isNotEmpty()) put("location", e.place); if (e.notes.isNotEmpty()) put("notes", e.notes)
        } } }
    }

    /** What [first] asks for takes steps of its own: a look at a few mails, the call again and the answer. */
    fun rounds(tool: String, result: String, round: Int) = if (tool == NAME && result.startsWith(NOT_YET)) round + 5 else 0
    /** How a result begins that sends the call back: it is a step that is done, and no act. */
    const val NOT_YET = "Nothing was added yet."

    /** A small model makes up a time zone. When the same event stands there at this clock time of the phone, it is that one, not a second one an hour beside it. */
    private suspend fun homed(ctx: Context, a: JsonObject): JsonObject {
        val here = ZoneId.systemDefault(); val all = a["events"] as? JsonArray ?: return a
        val plain = all.map { e -> (e as? JsonObject)?.takeIf { it.word("zone").isNotEmpty() }?.let { JsonObject(it - "zone") }?.let { o -> runCatching { one(o, here) }.getOrNull()?.let { o to it } } }
        if (plain.all { it == null }) return a
        return withContext(Dispatchers.IO) {
            val far = farOf(ctx, plain.mapNotNull { it?.second })
            JsonObject(a + ("events" to JsonArray(all.mapIndexed { i, e -> plain[i]?.takeIf { (_, n) -> near(ctx, n.begin, n.end, far).any { it.begin == n.begin && it.title.equals(n.title, true) } }?.first ?: e })))
        }
    }

    /** Whether the mail behind an event without a place was found and not read. Asked once in a turn, so a mail without a place holds nothing up. */
    fun unread(tool: String, a: JsonObject, before: List<ToolStep>): Boolean {
        if (tool != NAME || runCatching { events(a) }.getOrNull()?.any { it.place.isEmpty() } != true) return false
        fun did(name: String) = before.filter { it.name == name }
        return did("email.search").any { it.status == "done" && "Newest first" in it.result } && did("email.read").isEmpty() && did(LABEL).isEmpty()
    }

    /**
     * Settles a call before the question: Android's permission, with its reason, and the calendar. Every other call comes back as it is.
     * Without the permission, or without a calendar that takes events, it stays a call that opens the calendar app.
     */
    suspend fun pin(ctx: Context, tool: String, a: JsonObject, attended: Boolean): JsonObject {
        if (tool != NAME) return a
        val plain = homed(ctx, MapPlaces.named(JsonObject(a.filter { (k, v) -> k != INTO && k != REMOTE && (k != "calendar" || (v as? JsonPrimitive)?.content?.lowercase() !in setOf("none", "null")) })) { Position.place(ctx, it) })
        val new = events(plain).map(::covered)
        val named = plain.word("calendar")
        val remotes = CalendarHub.writable(ctx)
        // A named calendar through an account is written there without asking for the phone's calendar permission.
        if (named.isNotEmpty()) {
            val remote = remotes.firstOrNull { it.calendar.name.equals(named.trim(), true) }
                ?: remotes.firstOrNull { it.calendar.name.contains(named.trim(), true) || it.accountLabel.contains(named.trim(), true) || it.calendar.account.contains(named.trim(), true) }
            if (remote != null) {
                quiet(ctx, new)
                return JsonObject(plain + (REMOTE to JsonPrimitive(remote.key)))
            }
        }
        val phoneAllowed = CalendarAccess.ensure(ctx, attended, write = true)
        return withContext(Dispatchers.IO) {
            if (phoneAllowed) {
                val c = runCatching { choose(open(ctx), named, Prefs.get(ctx).value.calendarTo) }.getOrNull()
                if (c != null) {
                    quiet(ctx, new)
                    return@withContext JsonObject(plain + (INTO to JsonPrimitive(c.id)))
                }
                // A named calendar that is not on the phone may still be one of the account calendars below.
            }
            if (named.isNotEmpty() && remotes.isEmpty()) {
                // Keep the old error when there is no account calendar to choose from.
                if (phoneAllowed) choose(open(ctx), named, Prefs.get(ctx).value.calendarTo)
            }
            if (remotes.isNotEmpty()) {
                val before = Prefs.get(ctx).value.remoteCalendarTo
                val r = remotes.firstOrNull { it.key == before } ?: remotes.first()
                quiet(ctx, new)
                return@withContext JsonObject(plain + (REMOTE to JsonPrimitive(r.key)))
            }
            plain
        }
    }

    // ---- the card ----

    /** The question, then for each event its title and its lines, with an empty line before each. */
    suspend fun summary(ctx: Context, a: JsonObject): String = withContext(Dispatchers.IO) {
        val new = events(a).map(::covered); val into = into(ctx, a); val far = if (into == null) emptyList() else farOf(ctx, new)
        card(new, into?.name, ZoneId.systemDefault(), System.currentTimeMillis(), { o -> CalendarChange.facts(ctx, o) }) { e -> if (into == null) emptyList() else near(ctx, e.begin, e.end, far) }
    }

    /** The heads of the lines that are the app's own. */
    const val NO_END = "No end is given, so it is 1 hour."
    const val NO_PLACE = "No place is given."

    fun card(new: List<NewEvent>, into: String?, here: ZoneId, now: Long, facts: (Occurrence) -> EventFacts? = { it.facts ?: EventFacts() }, near: (NewEvent) -> List<Occurrence>): String {
        val close = new.map(near); val again = new.mapIndexed { i, e -> again(e, close[i], facts) }
        val adds = new.filterIndexed { i, e -> !there(e, close[i]) }.ifEmpty { if (again.any { it != null }) return CalendarChange.ask(again.filterNotNull()) + CalendarChange.lines(again.filterNotNull(), here) { emptyList() }; new }
        val what = if (adds.size == 1) "\"${flat(adds[0].title, 80)}\"" else "${adds.size} events"
        val more = again.count { it != null }
        val head = if (into != null) "Add $what to ${flat(into, 60)}${if (more == 0) "" else " and change $more that ${if (more == 1) "is" else "are"} there"}?" else if (adds.size == 1) "Open $what in your calendar app?" else "Open $what in your calendar app, one after the other?"
        return head + (if (into == null) "\nNothing is saved until you tap Save there." else "") + new.withIndex().joinToString("") { (i, e) ->
            val all = close[i]; again[i]?.let { return@joinToString CalendarChange.lines(listOf(it), here) { emptyList() } }
            "\n\n" + (listOf(e.title, time(e, here)) + listOfNotNull(
                e.place.ifEmpty { null }?.let { "At $it" }, e.notes.ifEmpty { null }?.let { "Note: ${flat(it, 300)}" }, reminded(e),
                if (doubtful(e)) "$CHECK The source says ${flat(e.said, 20)}, but the date is a ${e.first.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}. Which day is it?" else null,
                if (e.moved) "$CHECK The clocks go forward that night, so the time asked for does not exist." else null,
                if (e.end <= now) "$CHECK This is over already." else null,
                if (there(e, all)) null else if (e.assumed) NO_END else null, if (there(e, all) || e.allDay || e.place.isNotEmpty()) null else NO_PLACE,
                if (there(e, all)) "Already in your calendar, so it is not added again." else clash(e, all, here),
            )).joinToString("\n")
        }
    }
    fun clash(e: NewEvent, all: List<Occurrence>, here: ZoneId): String? = clashes(e, all, here).take(3).ifEmpty { null }?.let { c ->
        "$SAME ${c.joinToString(", ") { o -> "${flat(o.title, 60).ifEmpty { "an event" }}${if (o.repeatUnread) " (${CalendarRead.REPEAT_UNREAD_MARK})" else ""} (${hours(o, here)})" }}"
    }
    /** How a line begins that the user should look at, see [app.caboose.ui.EventLines]. */
    const val CHECK = "Check:"
    const val SAME = "Same time as"

    private fun hours(o: Occurrence, here: ZoneId) = if (o.allDay) "all day" else listOf(o.begin, o.end).distinct().joinToString(" to ") { clock.format(Instant.ofEpochMilli(it).atZone(here)) }

    fun time(e: NewEvent, here: ZoneId): String {
        if (e.allDay) return day.format(e.first) + (if (e.last != e.first) " to ${day.format(e.last)}" else "") + ", all day"
        fun span(z: ZoneId): String { val b = Instant.ofEpochMilli(e.begin).atZone(z); val n = Instant.ofEpochMilli(e.end).atZone(z)
            return "${day.format(b)}, ${clock.format(b)} to ${if (b.toLocalDate() == n.toLocalDate()) "" else day.format(n) + ", "}${clock.format(n)}" }
        val same = here.rules.getOffset(Instant.ofEpochMilli(e.begin)) == e.zone.rules.getOffset(Instant.ofEpochMilli(e.begin))
        val label = if (e.zone.normalized() is ZoneOffset) {
            val off = e.zone.rules.getOffset(Instant.ofEpochMilli(e.begin))
            if (off == ZoneOffset.UTC) "UTC" else "UTC${off.id}"
        } else {
            e.zone.id.substringAfterLast('/').replace('_', ' ')
        }
        return if (same) span(here) else "${span(e.zone)}, $label time. Here that is ${span(here)}"
    }

    /** Storage zone for CalendarProvider and CalDAV: fixed offsets (EST, UTC+9) are converted to [here] so TZID and EVENT_TIMEZONE stay valid. */
    internal fun storageZone(zone: ZoneId, here: ZoneId = ZoneId.systemDefault()): ZoneId = if (zone.normalized() is ZoneOffset) here else zone

    // ---- writing ----

    suspend fun run(a: JsonObject, env: ToolEnv): String {
        val new = events(a).map(::covered); val target = withContext(Dispatchers.IO) { into(env.ctx, a) } ?: return editor(new, env)
        val here = ZoneId.systemDefault(); val steps = ArrayList<EventStep>(); val left = ArrayList<NewEvent>(); val fresh = ArrayList<NewEvent>()
        val (done, changed) = withContext(Dispatchers.IO) {
            val far = farOf(env.ctx, new)
            for (e in new) near(env.ctx, e.begin, e.end, far).let { all -> if (!there(e, all)) fresh += e else again(e, all) { CalendarChange.facts(env.ctx, it) }?.let { steps += it } ?: run { left += e } }
            // What is there already changes first. When the new ones cannot be written, it is put back.
            val changed = CalendarChange.write(env.ctx, steps, env.call, env.alone)
            try {
                when (target) {
                    is WriteInto.Phone -> write(env.ctx, target.calendar.id, fresh, env.call)
                    is WriteInto.Remote -> writeRemote(env.ctx, target.entry, fresh, env.call, env.alone)
                } to changed
            } catch (e: Exception) { withContext(kotlinx.coroutines.NonCancellable) { CalendarChange.undo(env.ctx, changed) }; throw e }
        }
        if (done.isNotEmpty()) env.prefs.update {
            when (target) {
                is WriteInto.Phone -> it.copy(calendarTo = if (a.word("calendar").isEmpty() || it.calendarTo == 0L) target.calendar.id else it.calendarTo)
                is WriteInto.Remote -> it.copy(remoteCalendarTo = if (a.word("calendar").isEmpty() || it.remoteCalendarTo.isBlank()) target.entry.key else it.remoteCalendarTo)
            }
        }
        val name = flat(target.name, 60)
        if (done.isEmpty() && changed.isEmpty()) return alreadyThere(new)
        val seen = fresh.zip(done).map { (e, w) -> w.copy(seen = Seen(e.title, e.begin, e.end, e.allDay, e.place, e.notes, target.name, (target as? WriteInto.Phone)?.calendar?.id ?: 0, alarm(e, (target as? WriteInto.Remote)?.entry?.calendar?.usual ?: UsualReminder()) ?: e.reminder)) }
        val head = if (done.isEmpty()) CalendarChange.done(steps) else "Added ${if (done.size == 1) "1 event" else "${done.size} events"} to $name" + if (changed.isEmpty()) "" else " and changed ${changed.size}"
        env.show(AgentEvent.Events("$head\n" + (fresh.map { e -> "${e.title}, ${time(e, here)}" + reminded(e)?.let { ". $it" }.orEmpty() } + steps.map { CalendarChange.receipt(it, here) }).joinToString("\n"), Json.encodeToString(changed + noted(new, fresh, seen, env.misfit))))
        val bare = fresh.filter { it.place.isEmpty() && !it.allDay }
        return "$head.\n" + (fresh.zip(done).map { (e, w) -> "- ${e.title}, ${time(e, here)}${reminded(e)?.let { ". $it" }.orEmpty()} {id: ${EventId.of(if (w.remoteHref.isEmpty()) "phone:${w.id}" else w.uid, e.title, e.begin)}}" } + steps.zip(changed).map { (s, w) -> CalendarChange.told(s, w, here) }).joinToString("\n") +
            (if (left.isEmpty()) "" else "\nNot added again, because it was there: ${left.joinToString(", ") { it.title }}.") +
            (if (bare.isEmpty()) "" else app.caboose.agent.StepText.forModel("Without a place: ${bare.joinToString(", ") { it.title }}. If the source has one, add it with $CHANGE. Else do not speak of it.")) +
            fresh.filter { it.private }.let { if (it.isEmpty()) "" else "\n${kept(it)}" } + "\n${CalendarChange.SEEN}"
    }
    /** The event that does not fit its source has that on its card. */
    private fun noted(new: List<NewEvent>, fresh: List<NewEvent>, done: List<Written>, m: app.caboose.agent.ActCheck.Verdict.Wrong?): List<Written> {
        val i = fresh.indexOfFirst { it === new.getOrNull(m?.at ?: return done) }; if (i < 0) return done
        return done.mapIndexed { k, w -> if (k == i) w.copy(says = app.caboose.agent.ActCheck.card(m!!), better = listOfNotNull(m.start?.toString(), m.end?.toString())) else w }
    }
    /** How the result begins when every event was there. */
    const val THERE = "Already in the calendar"
    private const val CHANGE = CalendarChange.NAME
    private fun alreadyThere(new: List<NewEvent>) = "$THERE, so nothing was added: ${new.joinToString(", ") { it.title }}."
    /** Ends the call before the question when every event is there and the call says nothing new of it. */
    private suspend fun quiet(ctx: Context, new: List<NewEvent>) {
        val far = farOf(ctx, new)
        if (new.all { e -> near(ctx, e.begin, e.end, far).let { all -> there(e, all) && again(e, all) { CalendarChange.facts(ctx, it) } == null } }) throw NothingToDo(alreadyThere(new))
    }

    /** The old way: the calendar app takes one at a time, and the app is not told what was saved there. */
    private suspend fun editor(new: List<NewEvent>, env: ToolEnv): String {
        val e = new[0]
        val i = Intent(Intent.ACTION_INSERT, Events.CONTENT_URI).putExtra(Events.TITLE, e.title)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end).putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, e.allDay)
            .putExtra(Events.EVENT_LOCATION, e.place).putExtra(Events.DESCRIPTION, e.notes)
        val rest = if (new.size == 1) "" else " It takes one event at a time. When the user has saved this one, call this again with the other ${new.size - 1}."
        return PhoneStart.open(env.ctx, i, "open the new event \"${flat(e.title, 80)}\"", "Opened the calendar editor for \"${e.title}\". The user still has to tap Save there.${reminded(e)?.let { " $it. The user has to set that there too." }.orEmpty()}$rest")
    }

    private sealed interface WriteInto {
        val name: String
        data class Phone(val calendar: OpenCalendar) : WriteInto { override val name get() = calendar.name }
        data class Remote(val entry: RemoteEntry) : WriteInto { override val name get() = entry.calendar.name }
    }

    private suspend fun into(ctx: Context, a: JsonObject): WriteInto? {
        val ref = (a[REMOTE] as? JsonPrimitive)?.contentOrNull
        if (!ref.isNullOrBlank()) return CalendarHub.writable(ctx).firstOrNull { it.key == ref }?.let(WriteInto::Remote)
        val id = (a[INTO] as? JsonPrimitive)?.longOrNull ?: return null
        return if (CalendarAccess.has(ctx, write = true)) open(ctx).firstOrNull { it.id == id }?.let(WriteInto::Phone) else null
    }

    private fun open(ctx: Context): List<OpenCalendar> {
        val off = Prefs.get(ctx).value.calendarsOff
        val cols = arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME, Calendars.IS_PRIMARY)
        val all = ctx.contentResolver.query(Calendars.CONTENT_URI, cols, "${Calendars.VISIBLE} = 1 AND ${Calendars.CALENDAR_ACCESS_LEVEL} >= ${Calendars.CAL_ACCESS_CONTRIBUTOR}", null, "${Calendars._ID} ASC")?.use { c ->
            buildList { while (c.moveToNext()) add(OpenCalendar(c.getLong(0), c.getString(1).orEmpty(), c.getString(2).orEmpty(), !c.isNull(3) && c.getInt(3) == 1)) }
        }.orEmpty().filter { it.id !in off }
        if (all.size < 2) return all
        val now = System.currentTimeMillis(); val near = 180L * 24 * HOUR
        val uses = ctx.contentResolver.query(Events.CONTENT_URI, arrayOf(Events.CALENDAR_ID), "${Events.DELETED} = 0 AND ${Events.DTSTART} BETWEEN ${now - near} AND ${now + near}", null, null)?.use { c ->
            buildMap<Long, Int> { while (c.moveToNext()) merge(c.getLong(0), 1, Int::plus) }
        }.orEmpty()
        return all.map { it.copy(uses = uses[it.id] ?: 0) }
    }

    /** What is there from [begin] to [end] in the calendars that Caboose may read: those of the phone, and of [far] what falls in that time. */
    internal fun near(ctx: Context, begin: Long, end: Long, far: List<Occurrence>): List<Occurrence> {
        val off = Prefs.get(ctx).value.calendarsOff; val z = ZoneId.systemDefault()
        val phone = if (!CalendarAccess.has(ctx)) emptyList() else CalendarRead.occurrences(ctx, TimeWindow(Instant.ofEpochMilli(begin).atZone(z), Instant.ofEpochMilli(end).atZone(z)), CalendarRead.calendars(ctx).filter { it.id !in off })
        return phone + far.filter { it.begin <= end + 24 * HOUR && it.end >= begin - 24 * HOUR }
    }
    private suspend fun farOf(ctx: Context, new: List<NewEvent>) = far(ctx, new.map { it.begin to it.end })
    /** The events of calendars through an account around [times], asked for once for all of them. A server that does not answer holds nothing up. */
    internal suspend fun far(ctx: Context, times: List<Pair<Long, Long>>): List<Occurrence> {
        if (times.isEmpty()) return emptyList()
        return CalendarHub.occurrences(ctx, Instant.ofEpochMilli(times.minOf { it.first } - 96 * HOUR), Instant.ofEpochMilli(times.maxOf { it.second } + 96 * HOUR), Prefs.get(ctx).value.remoteCalendarsOff, ZoneId.systemDefault()).first.filter { !it.repeatUnreadNotice }
    }

    /** Writes new events through the account's CalDAV server. All or none: what was added is taken out again on a fault. */
    private suspend fun writeRemote(ctx: Context, entry: RemoteEntry, new: List<NewEvent>, call: String, alone: Boolean): List<Written> {
        if (new.isEmpty()) return emptyList()
        val signIn = "This calendar's mail account needs you to sign in again."
        val core = app.caboose.mail.MailHub.accounts(ctx).get(entry.accountId) ?: throw RhException(signIn)
        val cred = CalendarHub.credential(ctx, entry.accountId) ?: throw RhException(signIn)
        val client = CalDav(); val at = entry.calendar.href
        val made = ArrayList<Written>()
        try {
            for (e in new) {
                val uid = java.util.UUID.randomUUID().toString() + "@caboose"
                val ics = IcalWrite.event(uid, e.title, e.begin, e.end, e.allDay, e.place, e.notes, if (e.allDay) ZoneId.systemDefault() else storageZone(e.zone), alarm(e, entry.calendar.usual ?: UsualReminder()))
                val done = CalendarHub.asked(core, cred, at, alone = alone) { client.put(entry.calendar, uid, ics, cred.user, cred.password, hosts = cred.hosts) }
                // A server that does not say the tag is asked, or Undo could not tell whether somebody changed the event since.
                val tag = done.etag.ifBlank { runCatching { CalendarHub.asked(core, cred, at, alone = alone) { client.find(entry.calendar, uid, cred.user, cred.password, cred.hosts) } }.getOrNull()?.takeIf { Ical.uidOf(it.ics) == uid }?.etag.orEmpty() }
                made += Written(0, e.title, e.begin, call, remoteHref = done.href, remoteEtag = tag, remoteAccount = entry.accountId, remoteCalendar = entry.calendar.id, uid = uid, added = true)
            }
        } catch (e: CalDavFault) {
            // Best effort: take back what this call added.
            for (w in made) runCatching { CalendarHub.asked(core, cred, at) { client.delete(w.remoteHref, w.remoteEtag, cred.user, cred.password, cred.hosts) } }
            throw RhException(if (e.refused) "The calendar server refused the account's password." else e.message ?: "The calendar did not take it. Nothing was added.")
        }
        return made
    }

    /** Writes an event that is not in the calendar any more once more, in the calendar where it was or else in the one for new events. */
    internal suspend fun again(ctx: Context, w: Written, s: Seen): Written = withContext(Dispatchers.IO) {
        val e = event(s.event(), ZoneId.systemDefault()).copy(reminder = s.remind)
        val far = CalendarHub.writable(ctx).firstOrNull { it.accountId == w.remoteAccount && it.calendar.id == w.remoteCalendar }
        if (w.remoteHref.isNotEmpty()) writeRemote(ctx, far ?: throw RhException("This calendar's mail account needs you to sign in again."), listOf(e), w.call, alone = false).single()
        else { if (!CalendarAccess.has(ctx, write = true)) throw RhException("Android does not let Caboose change the calendar.")
            val all = open(ctx); write(ctx, (all.firstOrNull { it.id == s.into } ?: choose(all, "", Prefs.get(ctx).value.calendarTo) ?: throw RhException("No calendar of this phone takes new events.")).id, listOf(e), w.call).single() }
    }

    /** The reminder that is written, as minutes before the start: what the person asked for, or what the calendar gives. Null for none. */
    private fun alarm(e: NewEvent, usual: UsualReminder): Int? = (EventCard.minutes(e.reminder, e) ?: if (e.allDay) usual.allDay else usual.timed)?.takeIf { it != EventCard.NONE }

    /** All of them or none. When the person asked for none no reminder is written, since no calendar of the phone tells its default. */
    private fun write(ctx: Context, calendar: Long, new: List<NewEvent>, call: String): List<Written> {
        if (new.isEmpty()) return emptyList()
        val at = IntArray(new.size)
        val ops = ArrayList<ContentProviderOperation>()
        for ((i, e) in new.withIndex()) {
            at[i] = ops.size
            ops += ContentProviderOperation.newInsert(Events.CONTENT_URI).withValue(Events.CALENDAR_ID, calendar).withValue(Events.TITLE, e.title)
                .withValue(Events.DTSTART, e.begin).withValue(Events.DTEND, e.end).withValue(Events.ALL_DAY, if (e.allDay) 1 else 0)
                .withValue(Events.EVENT_TIMEZONE, if (e.allDay) "UTC" else storageZone(e.zone).id)
                .withValue(Events.EVENT_LOCATION, e.place.ifEmpty { null }).withValue(Events.DESCRIPTION, e.notes.ifEmpty { null }).build()
            alarm(e, UsualReminder())?.let { m -> ops += ContentProviderOperation.newInsert(CalendarContract.Reminders.CONTENT_URI).withValueBackReference(CalendarContract.Reminders.EVENT_ID, at[i])
                .withValue(CalendarContract.Reminders.MINUTES, m).withValue(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT).build() }
        }
        val rows = try { ctx.contentResolver.applyBatch(CalendarContract.AUTHORITY, ops) } catch (_: Exception) { throw RhException("The calendar did not take it. Nothing was added.") }
        return new.indices.mapNotNull { i -> rows[at[i]].uri?.let { val id = ContentUris.parseId(it); Written(id, new[i].title, new[i].begin, call, wrote = CalendarChange.wrote(ctx, id)) } }
    }

    /** What the address of an event ends in that Caboose made itself, in every version. */
    private const val OURS = "@caboose"
    /**
     * Whether [w] may be an event that was there and was changed. Before 0.21.0 a card did not say so, and nothing of how it was is kept. On the
     * phone such a version only added. Through an account its own events end in [OURS], and a change named the event in its call, see [given].
     */
    internal fun unproven(w: Written, given: Set<String>) = w.how.isEmpty() && w.remoteHref.isNotEmpty() && (!w.uid.endsWith(OURS) || w.uid in given)
    /**
     * The events of the card [m] that a call of the chat [l] named to change them, and those whose call is not in the chat any more. The rows
     * around a card come in any order: Live wrote it before the words of the person. Empty for a card of this version, which says it itself.
     */
    fun given(l: List<app.caboose.data.Message>, m: app.caboose.data.Message): Set<String> {
        val made = written(m.made).filter { it.how.isEmpty() && it.uid.isNotEmpty() && !it.added }; if (made.isEmpty()) return emptySet()
        val steps = l.flatMap { r -> r.toolJson?.takeIf { LABEL in it }?.let { runCatching { Json.decodeFromString<List<ToolStep>>(it) }.getOrNull() }.orEmpty().filter { it.name == LABEL }.map { r.id to it } }
        return steps.flatMap { (_, s) -> UID.findAll(s.args).map { it.groupValues[1].trim() } }.toSet() + made.filter { w -> steps.none { (id, s) -> id > m.id && s.id == w.call } }.map { it.uid }
    }
    private val UID = Regex("\"uid\"\\s*:\\s*\"([^\"]+)\"")
    /** Whether Undo on the card [m] of the chat [l] can take anything back. */
    fun undoes(l: List<app.caboose.data.Message>, m: app.caboose.data.Message): Boolean { val given = given(l, m); return written(m.made).any { !unproven(it, given) } }

    /** Takes out what is still as Caboose wrote it. Returns how many that were, or null without the permission. */
    suspend fun undo(ctx: Context, made: String?): Int? = takeOut(ctx, made)?.size

    /**
     * What was taken out, or null without the permission or a working account. An event that Caboose may not have added stays, see [unproven].
     * [later] gets what could not be asked because there was no connection: nothing is known of it, and a next try can still take it back.
     */
    suspend fun takeOut(ctx: Context, made: String?, given: Set<String> = emptySet(), later: MutableList<Written> = ArrayList()): List<Written>? = takeOut(ctx, written(made).filter { !unproven(it, given) }, later, Versions())
    internal suspend fun takeOut(ctx: Context, made: List<Written>, later: MutableList<Written>, now: Versions): List<Written>? = withContext(Dispatchers.IO) {
        val (changed, all) = made.partition { it.how.isNotEmpty() }
        if (changed.any { it.remoteHref.isEmpty() } && !CalendarAccess.has(ctx, write = true)) return@withContext null
        val out = ArrayList(CalendarChange.undo(ctx, changed, later, now))
        val phone = all.filter { it.remoteHref.isEmpty() }
        if (phone.isNotEmpty()) {
            if (!CalendarAccess.has(ctx, write = true)) return@withContext null
            for (w in phone) {
                // The address of a single event takes no conditions, so its id is one of them.
                if (runCatching { CalendarChange.plain(ctx, w.id) && CalendarChange.asWritten(ctx, w) && ctx.contentResolver.delete(Events.CONTENT_URI, "${Events._ID} = ? AND ${Events.TITLE} = ? AND ${Events.DTSTART} = ? AND ${Events.DELETED} = 0", arrayOf("${w.id}", w.title, "${w.begin}")) > 0 }.getOrDefault(false)) out += w
            }
        }
        val client = CalDav()
        for (w in all.filter { it.remoteHref.isNotEmpty() }) {
            val core = app.caboose.mail.MailHub.accounts(ctx).get(w.remoteAccount) ?: continue
            val cred = CalendarHub.credential(ctx, w.remoteAccount) ?: continue
            val gone = try {
                // Without the tag of our write, a delete would take an event that somebody changed since.
                val there = if (w.remoteEtag.isNotBlank()) null else CalendarHub.asked(core, cred, w.remoteHref) { client.find(around(w), w.uid, cred.user, cred.password, cred.hosts) }
                if (w.remoteEtag.isBlank() && (there == null || !added(there.ics, w))) false
                else { CalendarHub.asked(core, cred, w.remoteHref) { client.delete(w.remoteHref, w.remoteEtag.ifBlank { there?.etag.orEmpty() }.ifBlank { null }, cred.user, cred.password, cred.hosts) }; true }
            } catch (e: CalDavFault) { if (e.offline) later += w; false }
            if (gone) out += w
        }
        out
    }
    private fun around(w: Written) = RemoteCalendar(w.remoteCalendar, "", w.remoteHref.substringBeforeLast('/') + "/")
    /** Whether [ics] is still the event [w]: its name and time, and without guests or repeats, which Caboose does not add. */
    internal fun added(ics: String, w: Written): Boolean {
        val at = Instant.ofEpochMilli(w.begin); val f = IcalEdit.facts(ics, emptySet())
        return Ical.uidOf(ics) == w.uid && !f.repeats && f.guests == 0 && Ical.occurrences(ics, at.minusSeconds(1), at.plusSeconds(1), "").any { it.title == w.title && it.begin == w.begin }
    }

    /** What stays on the card of [all] after a try that could not reach everything: all but [out], also what was changed since, so that the last note names it. [later] knows the newer versions. */
    fun left(all: List<Written>, out: List<Written>, later: List<Written>): List<Written> = (all - out.toSet()).map { w -> later.firstOrNull { it.copy(remoteEtag = w.remoteEtag) == w } ?: w }

    /** The words when the calendar could not be reached: which events are [out] and which [stands], with Undo still on the card. */
    fun offline(out: List<Written>, stands: List<Written>): String = part(out.map { flat(it.title, 80) }, stands.map { flat(it.title, 80) }, unreached = true)

    /**
     * What the person reads when an Undo did not go through in full: the events taken [back], those that [stands], and why. A title that is not
     * known counts for one event. When nothing went, it says that and why. The same cases as on iPhone, see `event-result.json`.
     */
    fun part(back: List<String>, stands: List<String>, unreached: Boolean): String {
        fun names(l: List<String>): String { val named = l.filter { it.isNotEmpty() }
            return if (named.size != l.size) (if (l.size == 1) "1 event" else "${l.size} events") else if (l.size < 2) l.joinToString() else l.dropLast(1).joinToString(", ") + " and " + l.last() }
        val why = if (unreached) "The calendar of your mail account cannot be reached. Try Undo again when you are online." else "The rest was changed since, or could not be reached."
        return if (back.isEmpty()) "Nothing was taken back. $why" else "Taken back: ${names(back)}. Not taken back: ${names(stands)}. $why"
    }

    /** What the model reads in place of "Added" once the events were taken out, and which of them are still there. */
    fun takenBack(all: List<Written>, out: List<Written>, between: Boolean = false, bare: Boolean = false): String =
        if (bare && out.size >= all.size) "Done, but the user took it back. $BARE" else
        if (all.any { it.how.isNotEmpty() }) (if (out.size >= all.size) if (between) "Done, but the user took it back: the calendar is as it was before this call." else "Done, but the user took it back: the calendar is as it was before." else "Done, but the user took ${out.size} of ${all.size} back. Not taken back, because it was changed since: ${(all - out.toSet()).joinToString(", ") { flat(it.title, 80) }}.")
        else if (out.size >= all.size) "Added, but the user took it out of the calendar again."
        else "Added, but the user took ${out.size} of ${all.size} out of the calendar again. Left alone, maybe changed or deleted since: ${(all - out.toSet()).joinToString(", ") { flat(it.title, 80) }}."

    /** A note that the events are out again, shown below the answer that added them. */
    const val OUT = "events_out"
    /** For each such note the id of the answer after it, which it stands under. A note with no answer after it stands where it is. */
    fun placed(all: List<app.caboose.data.Message>): Map<Long, Long> {
        val out = HashMap<Long, Long>(); val waiting = ArrayList<Long>()
        for (m in all) { if (m.kind == OUT) waiting += m.id else if (m.role == "assistant" && waiting.isNotEmpty()) { waiting.forEach { out[it] = m.id }; waiting.clear() } }
        return out
    }
    /** Whether a receipt is about new events alone, and nothing that was there has changed. */
    fun onlyAdded(made: String?) = written(made).all { it.how.isEmpty() }
    fun written(made: String?): List<Written> = allWritten(made).filterNot { it.undone }
    internal fun allWritten(made: String?): List<Written> = made?.let { runCatching { Json.decodeFromString<List<Written>>(it) }.getOrNull() }.orEmpty()

    /** Before the names of the events that an Undo did not touch. */
    internal const val LEFT = "Changed or deleted since, so left alone: "
    /** The same for the person, on the note below the answer. */
    fun undone(all: List<Written>, out: List<Written>, given: Set<String> = emptySet(), between: Boolean = false, bare: Boolean = false): String {
        val old = all.count { unproven(it, given) }
        val stays = "$LEFT${(all - out.toSet()).filter { !unproven(it, given) }.joinToString(", ") { flat(it.title, 80) }}."
        return when {
            old == all.size && old > 0 -> (if (old == 1) "This was" else "These were") + BEFORE + (if (old == 1) "it was before. Change it" else "they were before. Change them") + " back in the calendar."
            all.any { it.how.isNotEmpty() } -> if (out.size == all.size) (if (bare) BARE else wholly(all, between)) else "${out.size} of ${all.size} ${if (out.size == 1) "is" else "are"} as before. $stays"
            out.size == all.size -> outAgain(out.size)
            old > 0 && out.size + old == all.size -> "${out.size} of ${all.size} ${if (out.size == 1) "is" else "are"} out again. The ${if (old == 1) "other was" else "others were"}$BEFORE" + (if (old == 1) "it was before. Change it" else "they were before. Change them") + " back in the calendar."
            else -> "${out.size} of ${all.size} ${if (out.size == 1) "is" else "are"} out again. $stays Ask here to take out what is left."
        }
    }
    internal fun outAgain(n: Int) = (if (n == 1) "The event is" else "$n events are") + " out of your calendar again."
    /** All of a card that changed events is taken back. [between]: what a card before it did to them still stands, so the calendar is not yet as it was. */
    private fun wholly(all: List<Written>, between: Boolean) = if (!between) BACK else if (all.any { it.how != Written.OUT && it.how != Written.HIDDEN }) STEP_BACK else if (all.size == 1) "The event is back in your calendar." else "${all.size} events are back in your calendar."
    internal const val STEP_BACK = "This change is taken back."
    /** A series that was put back. The days that were changed alone went with it, and nothing of them is kept. */
    private const val BARE = "The series is back, without the days that were changed alone."
    /** For a card whose events all went with the Undo of another. */
    const val BACK = "Your calendar is as it was before."
    /** What the model reads of a call when [gone] of its events went with the Undo of another card, and [left] did not. */
    fun wentToo(gone: List<Written>, left: List<Written>) = if (left.isEmpty()) "Done, but the user took it back: the calendar is as it was before." else "Done, but the user took it back for ${gone.joinToString(", ") { flat(it.title, 80) }}. It still holds for ${left.joinToString(", ") { flat(it.title, 80) }}."
    /** The same in short, for the step of the answer, which said "Added" until then. */
    fun back(all: List<Written>, out: List<Written>, between: Boolean = false, bare: Boolean = false): String { val added = all.all { it.how.isEmpty() }
        return if (out.isEmpty()) "Not taken back." else if (out.size < all.size) "Not all taken back." else if (added) "Taken out of your calendar again." else if (bare) BARE else wholly(all, between) }
    /** Whether [s] says what [back] made of it. */
    fun isBack(s: ToolStep) = (s.name == LABEL || s.name == CalendarChange.LABEL) && backs.matches(s.result)
    private val backs = Regex("Not taken back\\.|Not all taken back\\.|Taken out of your calendar again\\.|Your calendar is as it was before\\.|This change is taken back\\.|The series is back, without the days that were changed alone\\.|(?:The event is|\\d+ events are) back in your calendar\\.")
    private const val BEFORE = " changed before version 0.21.0, and Caboose does not know what "

    /** "Added 3 events to Family", for the step and the receipt. Null when the calendar app was opened instead. */
    fun title(s: ToolStep): String? = if ((s.name == LABEL || s.name == CalendarChange.LABEL) && s.status == "done") (if (isBack(s)) s.result.removeSuffix(".") else added(s.result)) else null
    fun added(result: String): String? = result.lineSequence().first().takeIf { first.matches(it) }?.removeSuffix(".")
    private val first = Regex("(?:Added \\d+ events? to .+|Changed \\d+ events?.*|Took \\d+ events? out of the calendar)\\.")

    const val REMIND = "Only when the user asks to be reminded of this event, in place of reminder_add: how long before like 1 hour, evening before, or a time like 08:00. Leave it out when they name no reminder"
    const val HIDE = "True only when the user asks to keep the event private or its title hidden from others. Then it is called Appointment, without the notes"

    val schema: JsonObject = buildJsonObject {
        fun p(d: String = "") = buildJsonObject { put("type", "string"); if (d.isNotEmpty()) put("description", d) }
        put("type", "object")
        put("properties", buildJsonObject {
            put("events", buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("title", p()); put("start", p("Wall-clock start as written, like 2026-12-19T21:40, or only the date for all day. Keep the written hour when passing zone")); put("end", p("Only from the source, also when it says how long. Never guess it: leave it out. For all day the last day. A flight's end takes its own UTC offset"))
                        put("weekday", p("Only if the source writes one beside the date: that word")); put("location", p("Address, room or online link, from the source or the signature under it")); put("notes", p())
                        put("zone", p("IANA name (America/New_York, Asia/Tokyo) or abbreviation (EST, JST, ET, PT) only when the source places the event abroad or gives another zone's time. Code converts the time"))
                        put(REMINDER, p(REMIND)); put(PRIVATE, buildJsonObject { put("type", "boolean"); put("description", HIDE) })
                    })
                    put("required", JsonArray(listOf("title", "start").map(::JsonPrimitive)))
                })
            })
            put("calendar", p("Only if the user names one"))
        })
        put("required", JsonArray(listOf(JsonPrimitive("events"))))
    }

    /** For a small window: the fields of most events. A call with the others is still read. */
    val lean: JsonObject = buildJsonObject {
        fun p() = buildJsonObject { put("type", "string") }
        put("type", "object")
        put("properties", buildJsonObject {
            put("events", buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject { put("title", p()); put("start", p()); put("end", p()); put("location", p()); put(REMINDER, p()); put(PRIVATE, buildJsonObject { put("type", "boolean") }) })
                    put("required", JsonArray(listOf("title", "start").map(::JsonPrimitive)))
                })
            })
        })
        put("required", JsonArray(listOf(JsonPrimitive("events"))))
    }
}
