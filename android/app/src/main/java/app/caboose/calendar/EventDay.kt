package app.caboose.calendar

import app.caboose.folders.FolderDates
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * The day of an event in a call, looked at before anybody is asked. Around the turn of the year a model writes the old year, so the event is
 * over, and beside a date it writes a weekday that nobody said, so the card asks which day is right. Both are put right here, without one more
 * round of the model. The iPhone app does the same, and both read `event-day.json`.
 */
object EventDay {
    /**
     * Asked for an event without a time, a model takes the minute of the clock in its message, or midnight: "lunch tomorrow, 13:07". Nobody says such
     * a minute without its digits, so [words] have none.
     */
    fun onlyNow(tool: String, at: LocalDateTime, words: String, now: LocalDateTime): Boolean = tool == CalendarAdd.NAME && words.none(Char::isDigit) &&
        if (at.hour + at.minute == 0) !midnight.containsMatchIn(words) else Math.floorMod(java.time.Duration.between(at.toLocalTime(), now.toLocalTime()).toMinutes(), 1_440L) <= if (at.minute % 5 == 0) 2 else 10
    private val midnight = Regex("midnight|mitternacht", RegexOption.IGNORE_CASE)
    const val NO_TIME = "Not added yet: the user named no time, and the one in this call is a guess. Ask them for the time in one short question, or give the date alone when it is for the whole day."

    private val date = Regex("^\\d{4}-\\d{2}-\\d{2}(?=$|[T ])")
    private fun list(tool: String, a: JsonObject) = when (tool) { CalendarAdd.NAME -> a["events"]; CalendarChange.NAME -> a["changes"]; else -> null } as? JsonArray
    private fun JsonObject.word(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
    private fun day(s: String) = date.find(s)?.let { runCatching { LocalDate.parse(it.value) }.getOrNull() }

    /** A message of the person in [read]. */
    const val ASK = "ask"
    /** A file that came along with it. */
    const val FILE = "file"
    /** A photo that came along: nobody but the model reads what is on it. */
    const val PHOTO = "photo"
    /**
     * The tools that read nothing from which a new event can have its day: the person's own days, which are where a wrong one comes from, and what
     * says no day at all. This is the one list of it, also for [app.caboose.agent.ActCheck].
     */
    private val own = setOf(CalendarAdd.NAME, CalendarChange.NAME, CalendarRead.NAME, app.caboose.remind.Reminders.NAME, "device_info", "weather", "chats_search", "more_tools", "memory_save", "skill", "code_run", "ui_show")
    /** Whether what [tool] gives can have the day of a new event. [tool] is its name or its label. */
    fun source(tool: String): Boolean = tool.replace('.', '_') !in own
    /**
     * Whether the person sent a photo or a file along, whose words nobody can hold the event against: then the call stays as it is. [chat] has the
     * messages and what came with or after each, the newest last. "Put the dates into my calendar" is often a message after the photo, so the two
     * messages before count too. What a page or a mail gave counts for an event only where it has dates of its own, see [settle].
     */
    fun sent(chat: List<String>): Boolean = lately(chat, 3).any { it == PHOTO || it == FILE }
    /** Whether the day and the time can be on a photo, so that no words can be held against them. A message that [names] a day or a time itself speaks of no earlier photo. */
    fun pictured(chat: List<String>, names: Boolean): Boolean = PHOTO in lately(chat, if (names) 1 else 3)
    private fun lately(chat: List<String>, asks: Int) = chat.drop(chat.indices.filter { chat[it] == ASK }.takeLast(asks).firstOrNull() ?: 0)

    /**
     * [said]: what the person wrote lately. [sourced]: a photo or a file was sent along for the event, whose own words count, so the call stays as it is.
     * [read]: what pages, mails and the like gave lately. One of them counts for an event only where it has dates of its own and holds a word of
     * the title or the day of the event, or names its weekday beside a word of the title: a search for the weather or a page on another thing
     * says nothing of it.
     */
    fun settle(tool: String, a: JsonObject, said: List<String>, sourced: Boolean, today: LocalDate, read: List<String> = emptyList()): JsonObject {
        val all = list(tool, a)?.takeUnless { sourced } ?: return a
        val named = said.flatMap(FolderDates::weekdays).toSet()
        return JsonObject(a + ((if (tool == CalendarAdd.NAME) "events" else "changes") to JsonArray(all.map { e -> (e as? JsonObject)?.let { one(it, said, read, named, today) } ?: e })))
    }

    /**
     * Whether [text] is about [e] and says its day: it has dates of its own and holds a word of the title or the day [d], or it holds a word of the
     * title and names the weekday that the call has ("Rehearsal on Thursday, 20:00"), which then stays for the card to ask about.
     */
    private fun backs(text: String, e: JsonObject, d: LocalDate?): Boolean {
        val titled = app.caboose.agent.ActCheck.holds(e.word("title"), text); val seen = FolderDates.find(text)
        return titled && CalendarAdd.weekday(e.word("weekday")).any { it in FolderDates.weekdays(text) } ||
            seen.isNotEmpty() && (titled || d != null && seen.any { it.day == d.dayOfMonth && it.month == d.monthValue })
    }

    private fun one(e: JsonObject, said: List<String>, read: List<String>, named: Set<java.time.DayOfWeek>, today: LocalDate): JsonObject {
        val d = day(e.word("start")); val backed = read.filter { backs(it, e, d) }
        val want = CalendarAdd.weekday(e.word("weekday")).filter { it in named }
        // The weekday of what was read is its own, and what nobody said is made up.
        val out = if ("weekday" in e && want.isEmpty() && backed.isEmpty()) JsonObject(e - "weekday") else e
        if (d == null) return out; val next = d.plusYears(1)
        // Nearer to today a year later: nobody plans what was months ago. Who names the year means it, and so does a source that has the event.
        if (next.dayOfMonth != d.dayOfMonth || ChronoUnit.DAYS.between(today, next) >= ChronoUnit.DAYS.between(d, today) || (said + backed).any { Regex("(?<!\\d)${d.year}(?!\\d)").containsMatchIn(it) }) return out
        // The weekday is what the person said, and the date is what the model made of it in the wrong year.
        val right = if (want.isEmpty() || next.dayOfWeek in want) next else listOf(-1L, 1L, -2L, 2L, -3L, 3L).map(next::plusDays).firstOrNull { it.dayOfWeek in want && !it.isBefore(today) } ?: return out
        val by = ChronoUnit.DAYS.between(d, right)
        val moved = JsonObject(out.mapValues { (k, v) -> if (k in MOVED) day(e.word(k))?.let { JsonPrimitive(it.plusDays(by).toString() + e.word(k).drop(10)) } ?: v else v })
        // A weekday that a source gave goes with the old date.
        return if ("weekday" in moved && right.dayOfWeek !in CalendarAdd.weekday(moved.word("weekday"))) JsonObject(moved - "weekday") else moved
    }
    private val MOVED = setOf("start", "end", CalendarAdd.REMINDER)

    /** When the one event of the call begins, at noon for a whole day. Null for several, and for a change that leaves the day as it is. */
    fun of(tool: String, a: JsonObject): LocalDateTime? = (list(tool, a)?.singleOrNull() as? JsonObject)?.word("start")?.let { s ->
        day(s)?.let { d -> runCatching { LocalDateTime.parse(s.replace(' ', 'T').take(16)) }.getOrDefault(d.atTime(12, 0)) }
    }
}
