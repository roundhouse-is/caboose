package app.caboose.calendar

import app.caboose.place.MapPlaces
import app.caboose.place.Position
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.provider.CalendarContract
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Reminders
import app.caboose.agent.AgentEvent
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolEnv
import app.caboose.data.Prefs
import app.caboose.mail.MailHub
import app.caboose.net.RhException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** Nothing has to be done, because it is so already. The step is done, and nobody is asked. */
class NothingToDo(message: String) : Exception(message)

/** One event that is to become [now], or to go when that is null. [all]: every day of a series. [remind]: its new reminder in minutes before the start or [EventCard.NONE], null when that stays. [had]: the one it has. */
class EventStep(val was: Occurrence, val now: Occurrence?, val facts: EventFacts, val all: Boolean = false, val remind: Int? = null, val had: Int? = null)

/** What the calendar says of an event that Caboose wrote. */
sealed interface Looked {
    /** [facts] is null when its calendar can only be read. [clash]: the line about what is at the same time. */
    data class There(val o: Occurrence, val remind: Int?, val facts: EventFacts?, val clash: String? = null) : Looked { val seen get() = Seen.of(o, remind) }
    data object Gone : Looked
    /** Android does not let Caboose see the calendar. */ data object Blind : Looked
    /** It cannot be read now: no connection, no sign-in, or a calendar that is switched off. */ data object Away : Looked
}

/**
 * Changes, moves and takes out events that are in a calendar of the phone or of an account, after one yes for all of them, see
 * docs/architecture/calendar-events.md. Only what changes is written, and what was there is kept for Undo.
 */
object CalendarChange {
    const val NAME = "calendar_change"
    const val LABEL = "calendar.change"
    private const val UNKNOWN = "There is no such event now: it was changed, or the id is not one that calendar_read shows. Read the calendar and use the id it gives. Do not ask the user for an id."
    private const val MIXED_REMOVE = "Nothing was changed. Do not combine remove: true with a different title, start, end, location or notes. To move or edit an event, omit remove. To delete it and add another event, pass id with remove: true alone and call calendar_add for the new event."
    private const val FAILED = "The calendar did not take it. Nothing was changed."
    internal const val NO_ANSWER = "The calendar server did not answer. Nothing was changed."
    private const val UNSURE = "I could not confirm it. The connection was lost, so the event may be changed or not. Do not say that it was changed or that it failed. Read the calendar again."

    private fun flat(s: String, max: Int) = CalendarRead.flat(s, max)
    private fun quoted(o: Occurrence) = "\"${flat(o.title, 80).ifEmpty { "an event" }}\""

    // ---- what the call comes to ----

    /** Settles a call before the question: the permission, the events by their ids, and what they become. */
    suspend fun pin(ctx: Context, tool: String, given: JsonObject, attended: Boolean): JsonObject {
        if (tool != NAME) return given
        val a = MapPlaces.named(given) { Position.place(ctx, it) }
        EventEdits.of(a)
        if (CalendarHub.writable(ctx).isEmpty() && !CalendarAccess.ensure(ctx, attended, write = true)) throw RhException("Android does not let Caboose change the calendar, so nothing was changed. The user can allow it on the Tools tab: Calendar, under Android access.")
        val steps = steps(ctx, a)
        if (steps.isEmpty()) throw NothingToDo("Nothing to change: the calendar has it like that already.")
        if (steps.any { it.was.event != 0L } && !CalendarAccess.ensure(ctx, attended, write = true)) throw RhException("Android does not let Caboose change the calendar, so nothing was changed. The user can allow it on the Tools tab: Calendar, under Android access.")
        return a
    }

    /** The events of the call with what becomes of them. One that is so already is left out. */
    suspend fun steps(ctx: Context, a: JsonObject): List<EventStep> = withContext(Dispatchers.IO) {
        val here = ZoneId.systemDefault(); val edits = EventEdits.of(a).map { it.copy(id = EventId.plain(it.id)) }
        val closed = ArrayList<Occurrence>()
        val steps = edits.mapNotNull { e ->
            // An older answer of the chat can name it as it was before Caboose changed it.
            val o = find(ctx, e.id) ?: EventId.now(e.id).takeIf { it != e.id }?.let { find(ctx, it) } ?: throw RhException(UNKNOWN)
            val f = facts(ctx, o) ?: run { closed += o; return@mapNotNull null }
            val all = e.series && f.repeats
            if (e.remove) {
                val hasEdits = e.title.isNotEmpty() || e.start.isNotEmpty() || e.end.isNotEmpty() || e.place.isNotEmpty() || e.notes.isNotEmpty()
                if (hasEdits && runCatching { EventEdits.after(o, e, here) }.getOrNull() != o) throw RhException(MIXED_REMOVE)
                return@mapNotNull EventStep(o, null, f, all)
            }
            val now = EventEdits.after(o, e, here)
            if (all && !EventEdits.movable(o, now, f) { Instant.ofEpochMilli(it).atZone(here).toLocalDate() }) throw RhException(EventEdits.FIXED)
            if (now == o) null else EventStep(o, now, f, all)
        }
        if (steps.distinctBy { EventId.of(it.was) }.size < steps.size) throw RhException("An event is in the call twice. Give all that changes of one event together.")
        if (closed.isNotEmpty()) throw RhException("${closed.joinToString(", ", transform = ::quoted)} ${if (closed.size == 1) "is" else "are"} in a calendar that can only be read (${closed.map { flat(it.calendar, 40) }.distinct().joinToString(", ")}), so nothing was changed. Tell the user so.")
        steps
    }

    /** The event that [id] means now, with one that can be changed first where the same one is in two calendars. */
    private suspend fun find(ctx: Context, id: String): Occurrence? {
        val at = EventId.begin(id) ?: return null; val z = ZoneId.systemDefault()
        val w = TimeWindow(Instant.ofEpochMilli(at - 86_400_000L).atZone(z), Instant.ofEpochMilli(at + 86_400_000L).atZone(z)); val prefs = Prefs.get(ctx).value
        if (CalendarAccess.has(ctx)) CalendarRead.occurrences(ctx, w, CalendarRead.calendars(ctx).filter { it.id !in prefs.calendarsOff }).filter { EventId.of(it) == id }.sortedBy { facts(ctx, it) == null }.firstOrNull()?.let { return it }
        return CalendarHub.occurrences(ctx, w.from.toInstant(), w.to.toInstant(), prefs.remoteCalendarsOff, z).first.filter { EventId.of(it) == id }.sortedBy { facts(ctx, it) == null }.firstOrNull()
    }

    /** What is known of [o], or null when its calendar can only be read. */
    fun facts(ctx: Context, o: Occurrence): EventFacts? {
        if (o.event == 0L) return o.facts?.takeIf { CalendarHub.writable(ctx).any { r -> r.key == o.entry } }
        val r = row(ctx, o.event, arrayOf(Calendars.CALENDAR_ACCESS_LEVEL, Events.RRULE, Events.RDATE, Events.EXDATE, Events.ORIGINAL_ID, Events.ORGANIZER, Calendars.OWNER_ACCOUNT)) ?: return null
        if ((r[Calendars.CALENDAR_ACCESS_LEVEL]?.toIntOrNull() ?: 0) < Calendars.CAL_ACCESS_CONTRIBUTOR) return null
        val series = r[Events.ORIGINAL_ID]?.toLongOrNull() ?: o.event; val me = r[Calendars.OWNER_ACCOUNT].orEmpty()
        val repeats = r[Events.ORIGINAL_ID] != null || !r[Events.RRULE].isNullOrEmpty() || !r[Events.RDATE].isNullOrEmpty()
        val changed = if (!repeats) 0 else (ctx.contentResolver.query(Events.CONTENT_URI, arrayOf(Events._ID), "${Events.ORIGINAL_ID} = ? AND ${Events.DELETED} = 0", arrayOf("$series"), null)?.use { it.count } ?: 0) + r[Events.EXDATE].orEmpty().split(',').count { it.isNotBlank() }
        val people = ctx.contentResolver.query(Attendees.CONTENT_URI, arrayOf(Attendees.ATTENDEE_NAME, Attendees.ATTENDEE_EMAIL), "${Attendees.EVENT_ID} = ?", arrayOf("${o.event}"), null)?.use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0).orEmpty() to c.getString(1).orEmpty()) } }.orEmpty().filter { !it.second.equals(me, true) }
        val host = r[Events.ORGANIZER].orEmpty().takeIf { it.isNotEmpty() && !it.equals(me, true) && people.isNotEmpty() }.orEmpty()
        return EventFacts(repeats, changed, people.size, people.firstOrNull { it.second.equals(host, true) }?.first?.ifEmpty { null } ?: host,
            fixed = !r[Events.RDATE].isNullOrEmpty() || IcalEdit.hourly(r[Events.RRULE].orEmpty())).also { f -> f.people = people.map { (n, m) -> n.ifEmpty { m } } }
    }

    /** Whether the event [id] of the phone has no other people and no repeats, as Caboose adds it. */
    fun plain(ctx: Context, id: Long): Boolean = facts(ctx, Occurrence("", 0, 0).also { it.event = id })?.let { !it.repeats && it.guests == 0 } != false

    /** How the event that [w] is about stands now. */
    suspend fun look(ctx: Context, w: Written): Looked = withContext(Dispatchers.IO) { if (w.remoteHref.isEmpty()) onPhone(ctx, w) else atServer(ctx, w) }

    private fun onPhone(ctx: Context, w: Written): Looked {
        if (!CalendarAccess.has(ctx)) return Looked.Blind
        val r = row(ctx, w.id, arrayOf(Events.TITLE, Events.DTSTART, Events.DTEND, Events.ALL_DAY, Events.EVENT_LOCATION, Events.DESCRIPTION, Events.STATUS, Events.DELETED, Events.RRULE, Events.RDATE, Events.CALENDAR_ID, Calendars.CALENDAR_DISPLAY_NAME)) ?: return Looked.Gone
        if (r[Events.DELETED] == "1" || r[Events.STATUS] == "${Events.STATUS_CANCELED}") return Looked.Gone
        val into = r[Events.CALENDAR_ID]?.toLongOrNull() ?: 0; if (into in Prefs.get(ctx).value.calendarsOff) return Looked.Away
        val name = r[Calendars.CALENDAR_DISPLAY_NAME].orEmpty(); val z = ZoneId.systemDefault()
        val o = if (!r[Events.RRULE].isNullOrEmpty() || !r[Events.RDATE].isNullOrEmpty()) { val at = w.seen?.begin ?: w.begin; val t = Instant.ofEpochMilli(at).atZone(z)
            CalendarRead.occurrences(ctx, TimeWindow(t, t), listOf(PhoneCalendar(into, name, ""))).firstOrNull { it.event == w.id && it.begin == at } ?: return Looked.Away }
        else { val b = r[Events.DTSTART]?.toLongOrNull() ?: return Looked.Away
            Occurrence(r[Events.TITLE].orEmpty(), b, r[Events.DTEND]?.toLongOrNull() ?: b, r[Events.ALL_DAY] == "1", r[Events.EVENT_LOCATION].orEmpty(), r[Events.DESCRIPTION].orEmpty(), name).also { it.event = w.id } }
        return Looked.There(o, alerts(ctx, w.id).maxOfOrNull { it[0] } ?: EventCard.NONE, facts(ctx, o))
    }

    private suspend fun atServer(ctx: Context, w: Written): Looked {
        val entry = CalendarHub.all(ctx).firstOrNull { it.accountId == w.remoteAccount && it.calendar.id == w.remoteCalendar } ?: return Looked.Away
        if (entry.key in Prefs.get(ctx).value.remoteCalendarsOff) return Looked.Away
        val by = server(ctx, w.remoteAccount) ?: return Looked.Away; val c = by.cred
        val ics = try { CalendarHub.asked(by.core, c, entry.calendar.href) { CalDav().find(entry.calendar, w.uid, c.user, c.password, c.hosts) }?.ics?.takeIf { Ical.uidOf(it) == w.uid } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { return Looked.Away }
        val f = IcalEdit.facts(ics ?: return Looked.Gone, setOf(entry.calendar.account)); val at = Instant.ofEpochMilli(w.seen?.begin ?: w.begin); val wide = if (f.repeats) 1L else 7_300L
        val o = Ical.occurrences(ics, at.minusSeconds(wide * 86_400), at.plusSeconds(wide * 86_400), entry.calendar.name).let { l -> if (f.repeats) l.firstOrNull { it.begin == at.toEpochMilli() } else l.firstOrNull() } ?: return if (f.repeats) Looked.Away else Looked.Gone
        o.entry = entry.key; o.facts = f
        return Looked.There(o, if (f.repeats) null else IcalWrite.minutes(ics) ?: EventCard.NONE, f.takeIf { entry.calendar.writable })
    }

    // ---- the card ----

    suspend fun summary(ctx: Context, a: JsonObject): String = withContext(Dispatchers.IO) {
        val steps = steps(ctx, a); val far = CalendarAdd.far(ctx, steps.mapNotNull { s -> s.now?.let { it.begin to it.end } })
        ask(steps) + lines(steps, ZoneId.systemDefault()) { o -> CalendarAdd.near(ctx, o.begin, o.end, far) }
    }

    fun ask(steps: List<EventStep>): String {
        val (goes, stays) = steps.partition { it.now == null }; val into = steps.map { flat(it.was.calendar, 60) }.distinct().singleOrNull()?.ifEmpty { null } ?: "your calendar"
        fun what(l: List<EventStep>) = if (l.size == 1) quoted(l[0].was) else "${l.size} events"
        return if (goes.isEmpty()) "Change ${what(stays)} in $into?" else if (stays.isEmpty()) "Take ${what(goes)} out of $into?" else "Change ${what(stays)} in $into and take ${what(goes)} out?"
    }

    /** For each event an empty line, its title, and what changes. */
    fun lines(steps: List<EventStep>, here: ZoneId, near: (Occurrence) -> List<Occurrence>): String = steps.joinToString("") { s ->
        val was = s.was; val now = s.now
        "\n\n" + (listOf(flat(was.title, 200).ifEmpty { "(no title)" }) + words(was, now, here) + EventEdits.checks(now, s.facts, s.all, kept = was.event == 0L || s.facts.repeats && !s.all).map { "${CalendarAdd.CHECK} $it" } + listOfNotNull(
            if (now == null || now.begin == was.begin && now.end == was.end && now.allDay == was.allDay) null
            else CalendarAdd.clash(CalendarAdd.event(now, here), near(now).filter { it.event != was.event || it.uid != was.uid || it.begin != was.begin }, here),
        )).joinToString("\n")
    }

    /** Before and after, in plain words. What stays is said only where it tells which event is meant. */
    fun words(was: Occurrence, now: Occurrence?, here: ZoneId): List<String> {
        fun time(o: Occurrence) = CalendarAdd.time(CalendarAdd.event(o, here), here)
        if (now == null) return listOfNotNull(time(was), was.place.ifEmpty { null }?.let { "At ${flat(it, 300)}" }, "Goes out of the calendar.")
        val same = was.begin == now.begin && was.end == now.end && was.allDay == now.allDay
        return listOfNotNull(
            if (same) time(was) else "Before: ${time(was)}", if (same) null else "Now: ${time(now)}",
            if (now.title != was.title) "New name: ${now.title}" else null,
            if (now.place != was.place && was.place.isNotBlank()) "Place before: ${flat(was.place, 300)}" else null, if (now.place != was.place) "New place: ${now.place}" else null,
            if (now.notes != was.notes) "New note: ${flat(now.notes.removePrefix(was.notes.trimEnd()), 300)}" else null,
        )
    }

    // ---- writing ----

    /** What was done, for the first line of the result and of the receipt: "Changed 2 events and took 1 out". */
    fun done(steps: List<EventStep>): String { val out = steps.count { it.now == null }; return done(steps.size - out, out) }
    fun done(changed: Int, out: Int): String {
        fun n(x: Int) = if (x == 1) "1 event" else "$x events"
        return if (out == 0) "Changed ${n(changed)}" else if (changed == 0) "Took ${n(out)} out of the calendar" else "Changed ${n(changed)} and took $out out"
    }

    suspend fun run(a: JsonObject, env: ToolEnv): String {
        val steps = steps(env.ctx, a); if (steps.isEmpty()) return "Nothing to change: the calendar has it like that already."
        val made = write(env.ctx, steps, env.call, env.alone); val here = ZoneId.systemDefault(); val head = done(steps)
        env.show(AgentEvent.Events("$head\n" + steps.joinToString("\n") { receipt(it, here) }, Json.encodeToString(made)))
        return "$head.\n" + steps.zip(made).joinToString("\n") { (s, w) -> told(s, w, here) } + "\n$SEEN"
    }

    /** The end of what the tools say, so that the answer does not say all of the card once more. It is for the model only: a step does not show it. */
    const val SEEN = app.caboose.agent.StepText.FOR_MODEL + "The user sees the event on a card with its day, time and place and an Undo button. Do not say these again: one short sentence, and what the card cannot know."

    /** One line of the receipt. */
    fun receipt(s: EventStep, here: ZoneId): String = (s.now ?: s.was).let { o -> "${flat(o.title, 200)}, ${CalendarAdd.time(CalendarAdd.event(o, here), here)}" + if (s.now != null && s.now.place != s.was.place) ", at ${o.place}" else "" }
    /** The same for the model, with the id that the event has now. */
    fun told(s: EventStep, w: Written, here: ZoneId): String = "- " + receipt(s, here) + if (s.now == null) "" else " {id: ${id(s, w)}}"
    private fun id(s: EventStep, w: Written): String {
        val now = s.now!!; return (if (s.was.event == 0L) EventId.of(now) else EventId.of("phone:${if (s.all) s.was.event else w.id}", now.title, now.begin)).also { EventId.changed(EventId.of(s.was), it) }
    }

    /** All or none: what was changed is put back on a fault. */
    suspend fun write(ctx: Context, steps: List<EventStep>, call: String, alone: Boolean = false): List<Written> = withContext(Dispatchers.IO) {
        val made = ArrayList<Written>()
        try { for (s in steps) made += (if (s.was.event != 0L) phone(ctx, s, call) else remote(ctx, s, call, alone)).let { w ->
            w.copy(seen = Seen.of(s.now ?: s.was, s.remind ?: s.had, s.all), from = Seen.of(s.was, s.had, s.all)) } }
        catch (e: kotlinx.coroutines.CancellationException) { withContext(kotlinx.coroutines.NonCancellable) { undo(ctx, made) }; throw e }
        catch (e: Exception) {
            undo(ctx, made)
            throw RhException(if (e is CalDavFault && e.refused) "The calendar server refused the account's password. Nothing was changed." else if (e is RhException || e is CalDavFault) e.message.orEmpty() else FAILED)
        }
        made
    }

    /** What makes an event, to write it again after it was taken out. */
    private val whole = arrayOf(Events.CALENDAR_ID, Events.TITLE, Events.EVENT_LOCATION, Events.DESCRIPTION, Events.DTSTART, Events.DTEND, Events.DURATION, Events.ALL_DAY, Events.EVENT_TIMEZONE, Events.EVENT_END_TIMEZONE,
        Events.RRULE, Events.RDATE, Events.EXDATE, Events.EXRULE, Events.AVAILABILITY, Events.ACCESS_LEVEL, Events.STATUS, Events.EVENT_COLOR_KEY, Calendars.ACCOUNT_NAME)

    private fun row(ctx: Context, id: Long, columns: Array<String>): Map<String, String?>? = ctx.contentResolver.query(ContentUris.withAppendedId(Events.CONTENT_URI, id), columns, null, null, null)?.use { c ->
        if (c.moveToFirst()) columns.indices.associate { columns[it] to c.getString(it) } else null
    }
    private fun values(m: Map<String, String?>) = ContentValues().apply { m.forEach { (k, v) -> if (v == null) putNull(k) else put(k, v) } }

    private fun phone(ctx: Context, s: EventStep, call: String): Written {
        val r = ctx.contentResolver; val was = s.was; val now = s.now
        val own = row(ctx, was.event, whole + Events.ORIGINAL_ID) ?: throw RhException(UNKNOWN)
        val alone = own[Events.ORIGINAL_ID]?.toLongOrNull()
        val id = if (s.all && alone != null) alone else was.event
        val old = if (id == was.event) own else row(ctx, id, whole + Events.ORIGINAL_ID) ?: throw RhException(UNKNOWN)
        val at = ContentUris.withAppendedId(Events.CONTENT_URI, id); val repeats = !old[Events.RRULE].isNullOrEmpty() || !old[Events.RDATE].isNullOrEmpty()
        if (repeats && !s.all) {
            named(ctx, id)
            // One day of a series is an event of its own that stands in its place.
            val v = values(if (now == null) mapOf(Events.STATUS to "${Events.STATUS_CANCELED}") else changed(was, now, old)); v.put(Events.ORIGINAL_INSTANCE_TIME, was.begin)
            // Android takes no end here, only a length, and makes the end of it.
            if (now != null && v.containsKey(Events.DTEND)) { v.remove(Events.DTEND); val long = now.end - now.begin; v.put(Events.DURATION, if (now.allDay) "P${long / 86_400_000L}D" else "P${long / 1000}S") }
            val new = r.insert(ContentUris.withAppendedId(Events.CONTENT_EXCEPTION_URI, id), v)?.let(ContentUris::parseId) ?: throw RhException(FAILED)
            val back = mapOf(Events.TITLE to was.title, Events.EVENT_LOCATION to was.place.ifEmpty { null }, Events.DESCRIPTION to was.notes.ifEmpty { null }, Events.DTSTART to "${was.begin}", Events.DTEND to "${was.end}",
                Events.ALL_DAY to old[Events.ALL_DAY], Events.EVENT_TIMEZONE to old[Events.EVENT_TIMEZONE], Events.STATUS to (old[Events.STATUS] ?: "${Events.STATUS_CONFIRMED}"))
            val rang = if (now == null) null else ring(ctx, new, s.remind)
            return written(new, was, now, call, back).copy(series = id, rang = rang).let { if (now == null) it else it.copy(wrote = wrote(ctx, new, back.keys)) }
        }
        if (now == null) {
            // A day that was changed alone before is cancelled, or the day of the series would come back.
            if (alone != null && !s.all) {
                if (r.update(at, values(mapOf(Events.STATUS to "${Events.STATUS_CANCELED}")), null, null) < 1) throw RhException(FAILED)
                // The provider shows the day again only when its time is written too.
                return written(id, was, null, call, mapOf(Events.STATUS to (own[Events.STATUS] ?: "${Events.STATUS_CONFIRMED}"), Events.DTSTART to "${was.begin}", Events.DTEND to "${was.end}")).copy(series = alone)
            }
            val alerts = alerts(ctx, id)
            val apart = if (repeats) apart(ctx, id) else null
            if (r.delete(at, null, null) < 1) throw RhException(FAILED)
            return Written(id, was.title, was.begin, call, how = Written.OUT, was = old - Events.ORIGINAL_ID, alerts = alerts, apart = apart)
        }
        val new = changed(was, now, old).toMutableMap()
        if (repeats && Events.DTSTART in new) {
            val z = runCatching { ZoneId.of(old[Events.EVENT_TIMEZONE]) }.getOrDefault(ZoneId.systemDefault()); fun local(ms: Long) = Instant.ofEpochMilli(ms).atZone(z).toLocalDateTime()
            val by = java.time.Duration.between(local(was.begin), local(now.begin))
            new[Events.DTSTART] = "${local(old[Events.DTSTART]!!.toLong()).plus(by).atZone(z).toInstant().toEpochMilli()}"
            old[Events.RRULE]?.let { rule -> IcalEdit.ended(rule, by, { it.atZone(z).toLocalDateTime() }, { it.atZone(z).toInstant() }).takeIf { it != rule }?.let { new[Events.RRULE] = it } }
            new[Events.DTEND] = null; new[Events.DURATION] = "P${(now.end - now.begin) / 1000}S"
        }
        if (new.isNotEmpty() && r.update(at, values(new), null, null) < 1) throw RhException(FAILED)
        val rang = ring(ctx, id, s.remind)
        return Written(id, now.title, (new[Events.DTSTART] ?: old[Events.DTSTART])!!.toLong(), call, rang = rang, how = Written.CHANGED, was = new.keys.associateWith { old[it] }, wrote = wrote(ctx, id, new.keys), series = alone ?: 0, apart = if (repeats) apart(ctx, id) else null)
    }
    private fun written(id: Long, was: Occurrence, now: Occurrence?, call: String, back: Map<String, String?>) =
        if (now == null) Written(id, was.title, was.begin, call, how = Written.HIDDEN, was = back) else Written(id, now.title, now.begin, call, how = Written.CHANGED, was = back)

    private fun alerts(ctx: Context, id: Long): List<List<Int>> = ctx.contentResolver.query(Reminders.CONTENT_URI, arrayOf(Reminders.MINUTES, Reminders.METHOD), "${Reminders.EVENT_ID} = ?", arrayOf("$id"), null)?.use { c -> buildList { while (c.moveToNext()) add(listOf(c.getInt(0), c.getInt(1))) } }.orEmpty()
    private fun ring(ctx: Context, id: Long, l: List<List<Int>>) {
        ctx.contentResolver.delete(Reminders.CONTENT_URI, "${Reminders.EVENT_ID} = ?", arrayOf("$id"))
        for ((minutes, method) in l) ctx.contentResolver.insert(Reminders.CONTENT_URI, ContentValues().apply { put(Reminders.EVENT_ID, id); put(Reminders.MINUTES, minutes); put(Reminders.METHOD, method) }) ?: throw RhException(FAILED)
    }
    /** Gives the event [id] the reminder [m], and returns the alerts it had. Null when nothing was asked for. */
    private fun ring(ctx: Context, id: Long, m: Int?): List<List<Int>>? = if (m == null) null else alerts(ctx, id).also { ring(ctx, id, if (m == EventCard.NONE) emptyList() else listOf(listOf(m, Reminders.METHOD_ALERT))) }

    /** The days of the series [id] that stand for themselves: changed alone, or taken out. */
    private fun apart(ctx: Context, id: Long): List<Long> = ctx.contentResolver.query(Events.CONTENT_URI, arrayOf(Events._ID), "${Events.ORIGINAL_ID} = ? AND ${Events.DELETED} = 0", arrayOf("$id"), null)?.use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }.orEmpty()

    /** Whether the days of the series still belong to it as [w] left them. A day that was changed alone since would stay as it is, twice or with the new place. */
    private fun whole(ctx: Context, w: Written, id: Long): Boolean {
        val series = row(ctx, id, arrayOf(Events.ORIGINAL_ID))?.get(Events.ORIGINAL_ID)?.toLongOrNull()
        // The series of a day went, or came back under another number and has that day itself.
        if (series != null) return row(ctx, series, arrayOf(Events.DELETED))?.let { it[Events.DELETED] != "1" } == true
        return w.apart == null || w.apart.containsAll(apart(ctx, id))
    }

    /** What of [columns] a person can change without the name or the start becoming another, as it stands now. */
    internal fun wrote(ctx: Context, id: Long, columns: Set<String> = setOf(Events.EVENT_LOCATION, Events.DESCRIPTION, Events.DTEND)): Map<String, String?> = listOf(Events.EVENT_LOCATION, Events.DESCRIPTION, Events.DTEND).filter { it in columns }.toTypedArray().let { c -> if (c.isEmpty()) null else row(ctx, id, c) }.orEmpty()

    /**
     * Android can only set one day of a series apart when the series has a name from its account. Without it the other days go from every
     * calendar app. A calendar that is only on the phone has no account to name it, and there an app may do that itself.
     */
    private fun named(ctx: Context, id: Long) {
        val e = row(ctx, id, arrayOf(Events._SYNC_ID, Calendars.ACCOUNT_TYPE, Calendars.ACCOUNT_NAME)) ?: throw RhException(UNKNOWN)
        if (!e[Events._SYNC_ID].isNullOrEmpty()) return
        if (e[Calendars.ACCOUNT_TYPE] != CalendarContract.ACCOUNT_TYPE_LOCAL) throw RhException("This series is not with its calendar account yet, and until then one day of it cannot be changed alone. Nothing was changed. The user can try again when the phone was online for a moment.")
        val own = ContentUris.withAppendedId(Events.CONTENT_URI, id).buildUpon().appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter(Calendars.ACCOUNT_NAME, e[Calendars.ACCOUNT_NAME]).appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL).build()
        if (ctx.contentResolver.update(own, values(mapOf(Events._SYNC_ID to "local-$id-${java.util.UUID.randomUUID()}")), null, null) < 1) throw RhException(FAILED)
    }

    /** The columns that are not the same in [now]. */
    private fun changed(was: Occurrence, now: Occurrence, old: Map<String, String?>): Map<String, String?> = buildMap {
        if (now.title != was.title) put(Events.TITLE, now.title)
        if (now.place != was.place) put(Events.EVENT_LOCATION, now.place)
        if (now.notes != was.notes) put(Events.DESCRIPTION, EventEdits.below(old[Events.DESCRIPTION].orEmpty(), was, now))
        if (now.begin != was.begin || now.end != was.end || now.allDay != was.allDay) { put(Events.DTSTART, "${now.begin}"); put(Events.DTEND, "${now.end}"); if (old[Events.DURATION] != null && old[Events.RRULE] == null) put(Events.DURATION, null) }
        if (now.allDay != was.allDay) { put(Events.ALL_DAY, if (now.allDay) "1" else "0"); put(Events.EVENT_TIMEZONE, if (now.allDay) "UTC" else ZoneId.systemDefault().id) }
    }

    private class Server(val core: app.caboose.mail.MailCore, val cred: CalendarCredential)
    private fun server(ctx: Context, account: String): Server? = MailHub.accounts(ctx).get(account)?.let { c -> CalendarHub.credential(ctx, account)?.let { Server(c, it) } }

    /** Only the lines of the event that change are written over, and only when nobody changed it since it was read. */
    private suspend fun remote(ctx: Context, s: EventStep, call: String, alone: Boolean): Written {
        val entry = CalendarHub.writable(ctx).firstOrNull { it.key == s.was.entry } ?: throw RhException("This calendar's mail account needs you to sign in again.")
        val by = server(ctx, entry.accountId) ?: throw RhException("This calendar's mail account needs you to sign in again.")
        val client = CalDav(); val c = by.cred; val at = entry.calendar.href
        val item = CalendarHub.asked(by.core, c, at, alone = alone) { client.find(entry.calendar, s.was.uid, c.user, c.password, c.hosts) }?.takeIf { Ical.uidOf(it.ics) == s.was.uid } ?: throw RhException(UNKNOWN)
        val ics = IcalEdit.change(item.ics, s.was, s.now, s.all, ZoneId.systemDefault(), s.remind); val tag = item.etag.ifBlank { null }
        val etag = try {
            CalendarHub.asked(by.core, c, at, alone = alone) { if (ics == null) { client.delete(item.href, tag, c.user, c.password, c.hosts); "" } else put(client, entry.calendar, s.was.uid, ics, c, item.href, tag) }
        } catch (e: CalDavFault) {
            if (e.refused) throw e
            // The answer was lost, and the write may have come through. The event itself says so. A write that was sent twice is refused the second time.
            fun plain(s: String) = s.replace("\r\n", "\n").trim()
            val there = runCatching { client.find(entry.calendar, s.was.uid, c.user, c.password, c.hosts)?.takeIf { Ical.uidOf(it.ics) == s.was.uid } }.getOrElse { throw if (e.offline) RhException(UNSURE) else e }
            if (if (ics == null) there != null else there == null || plain(there.ics) != plain(ics)) throw if (e.offline) RhException(NO_ANSWER) else e
            there?.etag.orEmpty()
        }
        return Written(0, (s.now ?: s.was).title, (s.now ?: s.was).begin, call, remoteHref = item.href, remoteEtag = etag, remoteAccount = entry.accountId, remoteCalendar = entry.calendar.id, uid = s.was.uid,
            how = if (ics == null) Written.OUT else if (s.now == null) Written.HIDDEN else Written.CHANGED, ics = item.ics, before = item.etag)
    }
    /** The ETag after the write. A server that does not say it is asked, or Undo could write over what somebody changed meanwhile. */
    private suspend fun put(client: CalDav, calendar: RemoteCalendar, uid: String, ics: String, c: CalendarCredential, href: String, etag: String?, fresh: Boolean = false): String =
        client.put(calendar, uid, ics, c.user, c.password, href = href, etag = etag, hosts = c.hosts, fresh = fresh).etag.ifBlank { runCatching { client.find(calendar, uid, c.user, c.password, c.hosts)?.etag }.getOrNull().orEmpty() }

    // ---- Undo ----

    /** Puts back what was, the last change first. Returns those that worked: one that somebody changed since is left alone. [later]: see [CalendarAdd.takeOut]. */
    suspend fun undo(ctx: Context, made: List<Written>, later: MutableList<Written> = ArrayList(), now: Versions = Versions()): List<Written> {
        val out = ArrayList<Written>()
        for (w in made.reversed()) {
            val done = w.key !in now.stuck && try { if (w.remoteHref.isEmpty()) back(ctx, w, now) else backRemote(ctx, w, now.tags) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                // The next try goes on from the version that this one wrote.
                catch (e: Exception) { if ((e as? CalDavFault)?.offline == true) later.add(0, now.tags[w.remoteHref]?.let { w.copy(remoteEtag = it) } ?: w); false }
            if (done) out += w else now.stuck += w.key
        }
        return out
    }

    private fun same(a: String?, b: String?) = a.orEmpty().trim() == b.orEmpty().trim()
    /** Whether the place, the note and the end of [w] are still those that Caboose wrote. */
    internal fun asWritten(ctx: Context, w: Written, id: Long = w.id): Boolean = wrote(ctx, id, w.wrote.keys).let { now -> w.wrote.all { (k, v) -> same(now[k], v) } }

    /** Whether [b] found the event of an account as [a] left it. A server without tags leaves only what a new event is known by. */
    internal fun follows(a: Written, b: Written) = if (a.remoteEtag.isNotBlank() && b.before.isNotBlank()) a.remoteEtag == b.before else a.how.isEmpty() && CalendarAdd.added(b.ics, a)

    /** Whether nobody but Caboose changed the event of [l] from the first of these acts to the last, and since. A server says the last itself. */
    internal suspend fun unbroken(ctx: Context, l: List<Written>): Boolean = withContext(Dispatchers.IO) {
        val last = l.last()
        if (last.remoteHref.isNotEmpty()) return@withContext l.zipWithNext().all { (a, b) -> follows(a, b) }
        val now = HashMap<String, String?>()
        for (w in l) {
            if (w.was.any { (k, v) -> k in now && !same(now[k], v) }) return@withContext false
            now += w.wrote; now[Events.TITLE] = w.title; now[Events.DTSTART] = "${w.begin}"
        }
        // What was taken out has nothing to look at, and one day of a series that is hidden is looked at by its own Undo.
        last.how == Written.OUT || last.how == Written.HIDDEN || row(ctx, last.id, now.keys.toTypedArray() + Events.DELETED)?.let { r -> r[Events.DELETED] != "1" && now.all { (k, v) -> same(r[k], v) } } == true
    }

    /** Looks for a matching event already in [calId] so an Undo cut off before saving does not write it a second time. */
    private fun existing(ctx: Context, w: Written, calId: Long): Long? {
        val start = w.was[Events.DTSTART] ?: return null
        val title = w.was[Events.TITLE].orEmpty()
        val cols = arrayOf(Events._ID, Events.STATUS, Events.ALL_DAY, Events.DTEND, Events.DURATION, Events.EVENT_LOCATION, Events.DESCRIPTION, Events.RRULE, Events.RDATE)
        val wasCanceled = w.was[Events.STATUS] == "${Events.STATUS_CANCELED}"
        val wasAllDay = w.was[Events.ALL_DAY] ?: "0"
        var fallback: Long? = null
        ctx.contentResolver.query(
            Events.CONTENT_URI,
            cols,
            "${Events.CALENDAR_ID} = ? AND ${Events.DELETED} = 0 AND ${Events.DTSTART} = ? AND COALESCE(${Events.TITLE}, '') = ? AND ${Events.ORIGINAL_ID} IS NULL",
            arrayOf("$calId", start, title),
            "${Events._ID} ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                val r = cols.indices.associate { cols[it] to c.getString(it) }
                if ((r[Events.STATUS] == "${Events.STATUS_CANCELED}") != wasCanceled) continue
                if ((r[Events.ALL_DAY] ?: "0") != wasAllDay) continue
                if (!same(r[Events.DTEND], w.was[Events.DTEND]) || !same(r[Events.DURATION], w.was[Events.DURATION])) continue
                if (!same(r[Events.EVENT_LOCATION], w.was[Events.EVENT_LOCATION]) || !same(r[Events.DESCRIPTION], w.was[Events.DESCRIPTION])) continue
                if (!same(r[Events.RRULE], w.was[Events.RRULE]) || !same(r[Events.RDATE], w.was[Events.RDATE])) continue
                val id = c.getLong(0)
                if (id == w.id) return id
                if (fallback == null) fallback = id
            }
        }
        return fallback
    }

    private fun back(ctx: Context, w: Written, now: Versions): Boolean {
        val r = ctx.contentResolver; val at = now.ids[w.id] ?: w.id
        if (w.how == Written.OUT) {
            val calId = w.was[Events.CALENDAR_ID]?.toLongOrNull() ?: return false
            // In a chat from a backup the number can be that of another calendar.
            val into = r.query(ContentUris.withAppendedId(Calendars.CONTENT_URI, calId), arrayOf(Calendars.ACCOUNT_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0).orEmpty() else null }
            if (into == null || into != w.was[Calendars.ACCOUNT_NAME].orEmpty()) return false
            fun again(v: Map<String, String?>) = r.insert(Events.CONTENT_URI, values((v - Calendars.ACCOUNT_NAME).filterValues { it != null }))
            // A color that the account no longer has must not keep the event out.
            val found = existing(ctx, w, calId)
            val id = found ?: (runCatching { again(w.was) }.getOrNull() ?: again(w.was - Events.EVENT_COLOR_KEY))?.let(ContentUris::parseId) ?: return false
            if (found == null || alerts(ctx, id).isEmpty() && w.alerts.isNotEmpty()) runCatching { ring(ctx, id, w.alerts) }
            now.ids[w.id] = id
            return true
        }
        val same = if (w.how == Written.HIDDEN) "${Events.STATUS} = ${Events.STATUS_CANCELED} AND COALESCE(${Events.TITLE}, '') = ?" to listOf(w.title) else "COALESCE(${Events.TITLE}, '') = ? AND ${Events.DTSTART} = ?" to listOf(w.title, "${w.begin}")
        // The old place or note would go over one that the person wrote since.
        if (!asWritten(ctx, w, at) || !whole(ctx, w, at)) return false
        if (w.was.isEmpty()) { if (w.rang == null || row(ctx, at, arrayOf(Events.TITLE, Events.DTSTART, Events.DELETED))?.let { it[Events.DELETED] != "1" && same(it[Events.TITLE], w.title) && it[Events.DTSTART] == "${w.begin}" } != true) return false; ring(ctx, at, w.rang); return true }
        return (r.update(Events.CONTENT_URI, values(w.was), "${Events._ID} = ? AND ${Events.DELETED} = 0 AND ${same.first}", (listOf("$at") + same.second).toTypedArray()) > 0).also { if (it && w.rang != null) runCatching { ring(ctx, at, w.rang) } }
    }

    private suspend fun backRemote(ctx: Context, w: Written, tags: HashMap<String, String>): Boolean {
        val entry = CalendarHub.all(ctx).firstOrNull { it.accountId == w.remoteAccount && it.calendar.id == w.remoteCalendar } ?: return false
        val by = server(ctx, w.remoteAccount) ?: return false; val c = by.cred
        // Two changes of one series are two versions of one text.
        val tag = if (w.how == Written.OUT) null else tags[w.remoteHref] ?: w.remoteEtag
        // Without the tag of the write nothing says whether somebody changed the event since, and what stands there is not written over.
        if (tag != null && tag.isBlank()) return false
        tags[w.remoteHref] = CalendarHub.asked(by.core, c, w.remoteHref) { put(CalDav(), entry.calendar, w.uid, w.ics, c, w.remoteHref, tag, fresh = tag == null) }
        return true
    }

    // ---- the tool ----

    val schema: JsonObject = schema(lean = false)
    /** For a small window. */
    val lean: JsonObject = schema(lean = true)
    private fun schema(lean: Boolean) = buildJsonObject {
        fun p(d: String = "") = buildJsonObject { put("type", "string"); if (d.isNotEmpty() && !lean) put("description", d) }
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("changes") {
                put("type", "array")
                putJsonObject("items") {
                    put("type", "object")
                    putJsonObject("properties") {
                        put("id", p("As calendar_read shows it")); if (!lean) put("title", p("New title to rename. Omit when remove is true")); put("start", p("New local start to move or edit, like 2026-12-19T21:40. Omit when remove is true")); put("end", p("New local end to move or edit. Omit when remove is true")); put("location", p("New place. Omit when remove is true"))
                        if (!lean) put("notes", p("Goes below the notes that are there"))
                        putJsonObject("remove") { put("type", "boolean"); if (!lean) put("description", "True only to delete this event; omit title, start, end and location. To move it, omit remove and set start") }
                        if (!lean) put("series", p("all: every day of an event that repeats, else only this one"))
                    }
                    put("required", JsonArray(listOf(JsonPrimitive("id"))))
                }
            }
        }
        put("required", JsonArray(listOf(JsonPrimitive("changes"))))
    }
    const val DESCRIPTION = "Change, move or remove events of the user's calendar by the id from calendar_read (pass words without from/to if no day is named). To move an event, set id and start without remove. When remove is true, omit title, start, end and location; use calendar_add for a different event. Never ask for an id or look up contacts for a name in an event title."
    val def = ToolDef(NAME, LABEL, DESCRIPTION, schema, "phone", "ask", "Phone", lean = lean) { a, env -> run(a, env) }
}
