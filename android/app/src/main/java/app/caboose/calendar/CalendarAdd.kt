package app.caboose.calendar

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
import app.caboose.agent.ToolEnv
import app.caboose.agent.ToolStep
import app.caboose.data.Prefs
import app.caboose.mail.MailText
import app.caboose.net.RhException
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
    /** A remote event's UID when it is to be changed instead of added. */ val uid: String = "",
) {
    val first: LocalDate get() = Instant.ofEpochMilli(begin).atZone(if (allDay) ZoneOffset.UTC else zone).toLocalDate()
    val last: LocalDate get() = if (allDay) Instant.ofEpochMilli(end).atZone(ZoneOffset.UTC).toLocalDate().minusDays(1) else Instant.ofEpochMilli(end).atZone(zone).toLocalDate()
}

/** A calendar that takes new events. [uses] is how many events it has around today. */
data class OpenCalendar(val id: Long, val name: String, val account: String, val primary: Boolean = false, val uses: Int = 0)

/** An event that Caboose wrote. The id is only good on this phone, so the other two say whether it is still the same event. */
@Serializable
data class Written(
    val id: Long, val title: String, val begin: Long,
    /** The call that wrote it, to tell the kept turn when it is taken out. */ val call: String = "",
    /** A calendar through an account: where the event is, for a change or Undo. Empty for one on this phone. */
    val remoteHref: String = "", val remoteEtag: String = "", val remoteAccount: String = "", val remoteCalendar: String = "", val uid: String = "",
)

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
    private const val HOUR = 3_600_000L

    private val day = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
    private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

    private fun JsonObject.word(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
    /** On the card a line is the app's own, so no text of an event may start another one. */
    private fun flat(s: String, max: Int) = MailText.clean(s).replace(Regex("\\s+"), " ").trim().let { if (it.length <= max) it else it.take(max - 1).trimEnd() + "…" }

    /** "Always" from before, or from a backup, was given when this only opened the calendar app. Writing by itself is more, so it is asked again. */
    fun askAgain(perms: Map<String, String>) = if (perms[NAME] == "auto") perms - NAME else perms

    // ---- what the call says ----

    fun events(a: JsonObject, here: ZoneId = ZoneId.systemDefault()): List<NewEvent> {
        // A chat from before there could be several has the event in the call itself.
        val all = (a["events"] as? JsonArray)?.map { it as? JsonObject ?: throw RhException("Each event is an object with title and start.") } ?: listOf(a)
        if (all.isEmpty()) throw RhException("There is no event in the call.")
        if (all.size > MAX) throw RhException("That is more than $MAX events. Add them in several calls.")
        return all.map { one(it, here) }
    }

    private fun one(a: JsonObject, here: ZoneId): NewEvent {
        val title = flat(a.word("title"), 200).ifEmpty { throw RhException("An event needs a title.") }
        val zone = a.word("zone").let { z -> if (z.isEmpty()) here else runCatching { ZoneId.of(z) }.getOrElse { throw RhException("I do not know the time zone \"${z.take(60)}\". Use a name like America/New_York.") } }
        val start = a.word("start").replace(' ', 'T'); val end = a.word("end").replace(' ', 'T')
        val place = flat(a.word("location"), 300); val notes = MailText.clean(a.word("notes")).take(2_000)
        fun date(s: String) = runCatching { LocalDate.parse(s) }.getOrNull()
        date(start)?.let { d ->
            val last = if (end.isEmpty()) d else date(end.substringBefore('T')) ?: throw RhException("I could not read the date \"${end.take(40)}\". Use 2026-12-19.")
            if (last.isBefore(d)) throw RhException("\"$title\" ends before it starts.")
            return NewEvent(title, utc(d), utc(last.plusDays(1)), true, zone, place, notes, a.word("weekday"), uid = a.word("uid"))
        }
        val b = Builtins.parseTime(start, zone)
        val asked = runCatching { LocalDateTime.parse(start) }.getOrNull()
        val moved = asked != null && Instant.ofEpochMilli(b).atZone(zone).toLocalDateTime() != asked
        return NewEvent(title, b, Builtins.eventEnd(b, end.ifEmpty { null }?.let { Builtins.parseTime(it, zone) }), false, zone, place, notes, a.word("weekday"), moved, a.word("uid"))
    }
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

    /** The date itself, the same date in another year, and the nearest day with that weekday. None of the others is over. */
    fun others(e: NewEvent, now: Long, here: ZoneId): List<LocalDate> {
        val want = weekday(e.said); val d = e.first; val today = Instant.ofEpochMilli(now).atZone(here).toLocalDate()
        fun fits(x: LocalDate?) = x?.takeIf { it.dayOfWeek in want && !it.isBefore(today) }
        val year = listOf(1L, -1L).firstNotNullOfOrNull { n -> fits(d.plusYears(n).takeIf { it.month == d.month && it.dayOfMonth == d.dayOfMonth }) }
        val near = listOf(-1L, 1L, -2L, 2L, -3L, 3L).firstNotNullOfOrNull { fits(d.plusDays(it)) }
        return listOfNotNull(d, near, year).distinct()
    }

    /** The call with the days that were picked, by position in the list. The start and the end move together, and the weekday is settled. */
    fun settled(a: JsonObject, picks: Map<Int, LocalDate>): JsonObject {
        if (picks.isEmpty()) return a
        val all = events(a)
        fun move(s: String, by: Long) = runCatching { LocalDate.parse(s.take(10)).plusDays(by).toString() + s.drop(10) }.getOrDefault(s)
        fun fix(o: JsonObject, i: Int): JsonObject {
            val day = picks[i] ?: return o; val by = java.time.temporal.ChronoUnit.DAYS.between(all[i].first, day)
            return JsonObject(o.filterKeys { it != "weekday" } + listOf("start", "end").mapNotNull { k -> o.word(k).takeIf { it.isNotEmpty() }?.let { k to JsonPrimitive(move(it, by)) } })
        }
        val list = a["events"] as? JsonArray ?: return fix(a, 0)
        return JsonObject(a + ("events" to JsonArray(list.mapIndexed { i, o -> fix(o as JsonObject, i) })))
    }

    /** Null when no event is in doubt. */
    suspend fun picks(ctx: Context, a: JsonObject): DayPicks? = withContext(Dispatchers.IO) {
        val into = into(ctx, a)
        DayPicks(a, into?.name, ZoneId.systemDefault(), System.currentTimeMillis()) { e -> if (into == null) emptyList() else near(ctx, e) }.takeIf { p -> p.choices.any { it.isNotEmpty() } }
    }

    private fun days(o: Occurrence, here: ZoneId): ClosedRange<LocalDate> =
        if (o.allDay) Instant.ofEpochMilli(o.begin).atZone(ZoneOffset.UTC).toLocalDate().let { it..maxOf(it, Instant.ofEpochMilli(o.end).atZone(ZoneOffset.UTC).toLocalDate().minusDays(1)) }
        else Instant.ofEpochMilli(o.begin).atZone(here).toLocalDate()..Instant.ofEpochMilli(maxOf(o.begin, o.end - 1)).atZone(here).toLocalDate()

    fun there(e: NewEvent, all: List<Occurrence>): Boolean = all.any { it.begin == e.begin && it.allDay == e.allDay && flat(it.title, 200).equals(e.title, true) }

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

    /**
     * Settles a call before the question: Android's permission, with its reason, and the calendar. Every other call comes back as it is.
     * Without the permission, or without a calendar that takes events, it stays a call that opens the calendar app.
     */
    suspend fun pin(ctx: Context, tool: String, a: JsonObject, attended: Boolean): JsonObject {
        if (tool != NAME) return a
        val plain = JsonObject(a - INTO - REMOTE)
        val new = events(plain)
        val named = plain.word("calendar")
        val remotes = CalendarHub.writable(ctx)
        // A named calendar through an account is written there without asking for the phone's calendar permission.
        if (named.isNotEmpty()) {
            val remote = remotes.firstOrNull { it.calendar.name.equals(named.trim(), true) }
                ?: remotes.firstOrNull { it.calendar.name.contains(named.trim(), true) || it.accountLabel.contains(named.trim(), true) || it.calendar.account.contains(named.trim(), true) }
            if (remote != null) {
                if (new.all { e -> there(e, near(ctx, e)) }) throw RhException("Nothing added: ${if (new.size == 1) "\"${new[0].title}\" is" else "all of them are"} in the calendar already.")
                return JsonObject(plain + (REMOTE to JsonPrimitive(remote.key)))
            }
        }
        val phoneAllowed = CalendarAccess.ensure(ctx, attended, write = true)
        return withContext(Dispatchers.IO) {
            if (phoneAllowed) {
                val c = runCatching { choose(open(ctx), named, Prefs.get(ctx).value.calendarTo) }.getOrNull()
                if (c != null) {
                    if (new.all { e -> there(e, near(ctx, e)) }) throw RhException("Nothing added: ${if (new.size == 1) "\"${new[0].title}\" is" else "all of them are"} in the calendar already.")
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
                if (new.all { e -> there(e, near(ctx, e)) }) throw RhException("Nothing added: ${if (new.size == 1) "\"${new[0].title}\" is" else "all of them are"} in the calendar already.")
                return@withContext JsonObject(plain + (REMOTE to JsonPrimitive(r.key)))
            }
            plain
        }
    }

    // ---- the card ----

    /** The question, then for each event its title and its lines, with an empty line before each. */
    suspend fun summary(ctx: Context, a: JsonObject): String = withContext(Dispatchers.IO) {
        val new = events(a); val into = into(ctx, a)
        card(new, into?.name, ZoneId.systemDefault(), System.currentTimeMillis()) { e -> if (into == null) emptyList() else near(ctx, e) }
    }

    fun card(new: List<NewEvent>, into: String?, here: ZoneId, now: Long, near: (NewEvent) -> List<Occurrence>): String {
        val close = new.map(near); val adds = new.filterIndexed { i, e -> !there(e, close[i]) }.ifEmpty { new }
        val what = if (adds.size == 1) "\"${flat(adds[0].title, 80)}\"" else "${adds.size} events"
        val head = if (into != null) "Add $what to ${flat(into, 60)}?" else if (adds.size == 1) "Open $what in your calendar app?" else "Open $what in your calendar app, one after the other?"
        return head + (if (into == null) "\nNothing is saved until you tap Save there." else "") + new.withIndex().joinToString("") { (i, e) ->
            val all = close[i]
            "\n\n" + (listOf(e.title, time(e, here)) + listOfNotNull(
                e.place.ifEmpty { null }?.let { "At $it" }, e.notes.ifEmpty { null }?.let { "Note: ${flat(it, 300)}" },
                if (doubtful(e)) "$CHECK The source says ${flat(e.said, 20)}, but the date is a ${e.first.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}. Which day is it?" else null,
                if (e.moved) "$CHECK The clocks go forward that night, so the time asked for does not exist." else null,
                if (e.end <= now) "$CHECK This is over already." else null,
                if (there(e, all)) "Already in your calendar, so it is not added again."
                else clashes(e, all, here).take(3).ifEmpty { null }?.let { c -> "$SAME ${c.joinToString(", ") { o -> "${flat(o.title, 60).ifEmpty { "an event" }}${if (o.repeatUnread) " (${CalendarRead.REPEAT_UNREAD_MARK})" else ""} (${hours(o, here)})" }}" },
            )).joinToString("\n")
        }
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
        return if (same) span(here) else "${span(e.zone)}, ${e.zone.id.substringAfterLast('/').replace('_', ' ')} time. Here that is ${span(here)}"
    }

    // ---- writing ----

    suspend fun run(a: JsonObject, env: ToolEnv): String {
        val new = events(a); val target = withContext(Dispatchers.IO) { into(env.ctx, a) } ?: return editor(new, env)
        val (done, left) = withContext(Dispatchers.IO) {
            val (old, fresh) = new.partition { there(it, near(env.ctx, it)) }
            val made = when (target) {
                is WriteInto.Phone -> write(env.ctx, target.calendar.id, fresh, env.call)
                is WriteInto.Remote -> writeRemote(env.ctx, target.entry, fresh, env.call, env.alone)
            }
            made to old
        }
        if (done.isNotEmpty()) env.prefs.update {
            when (target) {
                is WriteInto.Phone -> it.copy(calendarTo = if (a.word("calendar").isEmpty() || it.calendarTo == 0L) target.calendar.id else it.calendarTo)
                is WriteInto.Remote -> it.copy(remoteCalendarTo = if (a.word("calendar").isEmpty() || it.remoteCalendarTo.isBlank()) target.entry.key else it.remoteCalendarTo)
            }
        }
        val name = flat(target.name, 60); val here = ZoneId.systemDefault()
        val head = "Added ${if (done.size == 1) "1 event" else "${done.size} events"} to $name"
        val lines = (new - left.toSet()).map { "${it.title}, ${time(it, here)}" }
        if (done.isNotEmpty()) env.show(AgentEvent.Events("$head\n" + lines.joinToString("\n"), Json.encodeToString(done)))
        return "$head.\n" + lines.joinToString("\n") { "- $it" } + (if (left.isEmpty()) "" else "\nNot added again, because it was there: ${left.joinToString(", ") { it.title }}.") + "\nThe user sees an Undo button for this."
    }

    /** The old way: the calendar app takes one at a time, and the app is not told what was saved there. */
    private suspend fun editor(new: List<NewEvent>, env: ToolEnv): String {
        val e = new[0]
        val i = Intent(Intent.ACTION_INSERT, Events.CONTENT_URI).putExtra(Events.TITLE, e.title)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end).putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, e.allDay)
            .putExtra(Events.EVENT_LOCATION, e.place).putExtra(Events.DESCRIPTION, e.notes)
        val rest = if (new.size == 1) "" else " It takes one event at a time. When the user has saved this one, call this again with the other ${new.size - 1}."
        return PhoneStart.open(env.ctx, i, "open the new event \"${flat(e.title, 80)}\"", "Opened the calendar editor for \"${e.title}\". The user still has to tap Save there.$rest")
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

    /** What is there around [e], in the calendars that Caboose may read. */
    private fun near(ctx: Context, e: NewEvent): List<Occurrence> {
        val off = Prefs.get(ctx).value.calendarsOff; val z = ZoneId.systemDefault()
        val shown = CalendarRead.calendars(ctx).filter { it.id !in off }
        return CalendarRead.occurrences(ctx, TimeWindow(Instant.ofEpochMilli(e.begin).atZone(z), Instant.ofEpochMilli(e.end).atZone(z)), shown)
    }

    /** Writes new events, or changes events with a uid, through the account's CalDAV server. All or none: what was added is taken out again on a fault. */
    private suspend fun writeRemote(ctx: Context, entry: RemoteEntry, new: List<NewEvent>, call: String, alone: Boolean): List<Written> {
        if (new.isEmpty()) return emptyList()
        val signIn = "This calendar's mail account needs you to sign in again."
        val core = app.caboose.mail.MailHub.accounts(ctx).get(entry.accountId) ?: throw RhException(signIn)
        val cred = CalendarHub.credential(ctx, entry.accountId) ?: throw RhException(signIn)
        val client = CalDav(); val at = entry.calendar.href
        val made = ArrayList<Written>()
        try {
            for (e in new) {
                val changing = e.uid.isNotBlank()
                val uid = if (changing) e.uid else java.util.UUID.randomUUID().toString() + "@caboose"
                val item = if (changing) CalendarHub.asked(core, cred, at, alone = alone) { client.find(entry.calendar, uid, cred.user, cred.password, cred.hosts) } ?: throw RhException("That event is no longer in the calendar.")
                    else null
                val ics = IcalWrite.event(uid, e.title, e.begin, e.end, e.allDay, e.place, e.notes, if (e.allDay) ZoneId.systemDefault() else e.zone)
                val done = CalendarHub.asked(core, cred, at, alone = alone) { client.put(entry.calendar, uid, ics, cred.user, cred.password, href = item?.href, etag = item?.etag, hosts = cred.hosts) }
                made += Written(0, e.title, e.begin, call, remoteHref = done.href, remoteEtag = done.etag, remoteAccount = entry.accountId, remoteCalendar = entry.calendar.id, uid = uid)
            }
        } catch (e: CalDavFault) {
            // Best effort: take back what this call added, and never what it changed.
            for (w in made) if (new.none { it.uid == w.uid }) runCatching { CalendarHub.asked(core, cred, at) { client.delete(w.remoteHref, w.remoteEtag, cred.user, cred.password, cred.hosts) } }
            throw RhException(if (e.refused) "The calendar server refused the account's password." else e.message ?: "The calendar did not take it. Nothing was added.")
        }
        return made
    }

    /** All of them or none. An event gets no alert, because every calendar has its own idea of a default and none tells it here. */
    private fun write(ctx: Context, calendar: Long, new: List<NewEvent>, call: String): List<Written> {
        if (new.isEmpty()) return emptyList()
        val ops = new.map { e ->
            ContentProviderOperation.newInsert(Events.CONTENT_URI).withValue(Events.CALENDAR_ID, calendar).withValue(Events.TITLE, e.title)
                .withValue(Events.DTSTART, e.begin).withValue(Events.DTEND, e.end).withValue(Events.ALL_DAY, if (e.allDay) 1 else 0)
                .withValue(Events.EVENT_TIMEZONE, if (e.allDay) "UTC" else e.zone.id)
                .withValue(Events.EVENT_LOCATION, e.place.ifEmpty { null }).withValue(Events.DESCRIPTION, e.notes.ifEmpty { null }).build()
        }
        val rows = try { ctx.contentResolver.applyBatch(CalendarContract.AUTHORITY, ArrayList(ops)) } catch (_: Exception) { throw RhException("The calendar did not take it. Nothing was added.") }
        return rows.mapIndexedNotNull { i, r -> r.uri?.let { Written(ContentUris.parseId(it), new[i].title, new[i].begin, call) } }
    }

    /** Takes out what is still as Caboose wrote it. Returns how many that were, or null without the permission. */
    suspend fun undo(ctx: Context, made: String?): Int? = takeOut(ctx, made)?.size

    /** What was taken out, or null without the permission or a working account. */
    suspend fun takeOut(ctx: Context, made: String?): List<Written>? = withContext(Dispatchers.IO) {
        val all = written(made)
        if (all.isEmpty()) return@withContext emptyList()
        val out = ArrayList<Written>()
        val phone = all.filter { it.remoteHref.isEmpty() }
        if (phone.isNotEmpty()) {
            if (!CalendarAccess.has(ctx, write = true)) return@withContext null
            for (w in phone) {
                // The address of a single event takes no conditions, so its id is one of them.
                if (runCatching { ctx.contentResolver.delete(Events.CONTENT_URI, "${Events._ID} = ? AND ${Events.TITLE} = ? AND ${Events.DTSTART} = ? AND ${Events.DELETED} = 0", arrayOf("${w.id}", w.title, "${w.begin}")) > 0 }.getOrDefault(false)) out += w
            }
        }
        val client = CalDav()
        for (w in all.filter { it.remoteHref.isNotEmpty() }) {
            val core = app.caboose.mail.MailHub.accounts(ctx).get(w.remoteAccount) ?: continue
            val cred = CalendarHub.credential(ctx, w.remoteAccount) ?: continue
            val gone = try { CalendarHub.asked(core, cred, w.remoteHref) { client.delete(w.remoteHref, w.remoteEtag.ifBlank { null }, cred.user, cred.password, cred.hosts) }; true } catch (e: CalDavFault) { false }
            if (gone) out += w
        }
        out
    }
    /** What the model reads in place of "Added" once the events were taken out, and which of them are still there. */
    fun takenBack(all: List<Written>, out: List<Written>): String =
        if (out.size >= all.size) "Added, but the user took it out of the calendar again."
        else "Added, but the user took ${out.size} of ${all.size} out of the calendar again. Still there: ${(all - out.toSet()).joinToString(", ") { flat(it.title, 80) }}."

    /** A note that the events are out again, shown below the answer that added them. */
    const val OUT = "events_out"
    /** For each such note the id of the answer after it, which it stands under. A note with no answer after it stands where it is. */
    fun placed(all: List<app.caboose.data.Message>): Map<Long, Long> {
        val out = HashMap<Long, Long>(); val waiting = ArrayList<Long>()
        for (m in all) { if (m.kind == OUT) waiting += m.id else if (m.role == "assistant" && waiting.isNotEmpty()) { waiting.forEach { out[it] = m.id }; waiting.clear() } }
        return out
    }
    fun written(made: String?): List<Written> = made?.let { runCatching { Json.decodeFromString<List<Written>>(it) }.getOrNull() }.orEmpty()

    /** "Added 3 events to Family", for the step and the receipt. Null when the calendar app was opened instead. */
    fun title(s: ToolStep): String? = if (s.name == LABEL && s.status == "done") added(s.result) else null
    fun added(result: String): String? = result.lineSequence().first().takeIf { Regex("Added \\d+ events? to .+\\.").matches(it) }?.removeSuffix(".")

    val schema: JsonObject = buildJsonObject {
        fun p(d: String = "") = buildJsonObject { put("type", "string"); if (d.isNotEmpty()) put("description", d) }
        put("type", "object")
        put("properties", buildJsonObject {
            put("events", buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("title", p()); put("start", p("Local, like 2026-12-19T21:40, or only the date for all day")); put("end", p("For all day the last day"))
                        put("weekday", p("Only if the source writes one beside the date: that word")); put("location", p()); put("notes", p())
                        put("zone", p("Only if one is named, as America/New_York"))
                        put("uid", p("Only to change an event in a calendar through an account: the id shown with the event"))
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
                    put("properties", buildJsonObject { put("title", p()); put("start", p()); put("end", p()); put("location", p()) })
                    put("required", JsonArray(listOf("title", "start").map(::JsonPrimitive)))
                })
            })
        })
        put("required", JsonArray(listOf(JsonPrimitive("events"))))
    }
}
