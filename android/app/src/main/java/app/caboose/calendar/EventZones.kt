package app.caboose.calendar

import app.caboose.agent.KeptCall
import app.caboose.agent.KeptTurn
import app.caboose.data.AppDb
import app.caboose.net.Word
import kotlinx.serialization.json.*
import java.time.*
import java.time.format.TextStyle
import java.util.Locale

/**
 * An event is in the time zone of the phone, unless a source names another one. A model fills in a zone that nobody named, and the event is
 * then hours off. So a zone, or an offset at a time, stays only when the person's words or what was read in this chat bear it out. The cases
 * are shared by both apps (`event-zones.json`).
 */
object EventZones {
    const val WAIT_MS = 8_000L
    private const val ROOM = 6_000
    /** To copy the place is easy also for a small model. Asked right away whether the zone fits, one said yes to a dentist in no place at all. */
    const val PLACE = "Which words in the texts name the city, country, airport or time zone that this event is in or that its time is told for? Copy the shortest words that name it. " +
        "The name of a person, a restaurant, a class, a dish or a street is no such place. Most events have none: then answer none."
    /** Asked about the place that was copied, when it is not the city of the zone itself: Kyoto has the clocks of Tokyo, Hamburg not those of London. */
    const val CLOCKS = "Do clocks in this place show the same time as in the time zone that is named here?"

    /** An event with the zone that a model gave it, and the texts it may be from. [cities]: those that the zone is named after. */
    class Asked(val event: String, val zone: String, val cities: List<String>, val texts: List<String>)
    /** Whether the texts bear out the zone: true, false, or null when no answer came. */
    typealias Judge = suspend (Asked) -> Boolean?

    /** [copy] answers with words of a text, [word] with yes or no; both get a question and its data. */
    fun judge(copy: suspend (String, String) -> String?, word: suspend (String, String) -> Word?): Judge = judge@{ q ->
        val place = (copy(PLACE, buildJsonObject { put("event", q.event); put("texts", JsonArray(q.texts.map(::JsonPrimitive))) }.toString()) ?: return@judge null).trim().trim('"', '\'', '.').trim()
        if (place.isEmpty() || q.texts.none { it.contains(place, ignoreCase = true) }) false
        else if (q.cities.any { place.contains(it, ignoreCase = true) }) true
        else word(CLOCKS, buildJsonObject { put("place", place); put("time zone", q.zone) }.toString())?.let { it == Word.Yes }
    }

    /** The person's words of [chat] and what tools read in it, the newest last. What a calendar tool answered repeats the call and proves nothing. */
    suspend fun texts(db: AppDb, chat: String, now: List<KeptCall> = emptyList()): List<String> =
        read(db.turns().of(chat).flatMap { KeptTurn.decode(it.rounds)?.rounds.orEmpty() }.flatMap { it.calls } + now) +
            db.dao().messagesOnce(chat).filter { it.role == "user" }.map { it.content }
    fun read(calls: List<KeptCall>): List<String> = calls.filter { it.name != CalendarAdd.NAME && it.name != CalendarChange.NAME && it.name != "device_info" }.map { it.result }

    /** The call with each zone left out that no source names. Every other call comes back as it is. */
    suspend fun settle(tool: String, a: JsonObject, texts: suspend () -> List<String>, judge: Judge, here: ZoneId = ZoneId.systemDefault()): JsonObject {
        if (tool != CalendarAdd.NAME && tool != CalendarChange.NAME) return a
        val key = if (tool == CalendarAdd.NAME) "events" else "changes"
        val list = a[key] as? JsonArray
        val all = list?.map { it as? JsonObject ?: return a } ?: listOf(a)
        var read: List<String>? = null; val known = HashMap<String, Boolean>()
        suspend fun borne(e: JsonObject, at: At): Boolean { val t = read ?: texts().also { read = it }
            return known.getOrPut(at.name + "|" + e["title"] + "|" + at.day) { named(t, at.zone, at.day) || workedOut(t, at, here) || (judge(asked(e, at, t)) ?: placed(t, at.zone, at.day)) } }
        val out = all.map { e ->
            var now = e
            var at = At.of(e, "start", here)
            // A "Z" that a model hangs on every time. The zone beside it is looked at by itself.
            if (at != null && at.by.isNotEmpty() && at.other && !borne(e, at)) { now = now.plain("start", at.by).plain("end", at.by); at = At.of(now, "start", here) }
            if (at != null && (!at.other || at.by.isEmpty() && !borne(e, at))) now = JsonObject(now - "zone")
            // A flight ends in the zone where it lands.
            At.of(now, "end", here)?.takeIf { it.by.isNotEmpty() && it.by != at?.by && it.other }?.let { if (!borne(e, it)) now = now.plain("end", it.by) }
            now
        }
        return if (out == all) a else if (list == null) out.single() else JsonObject(a + (key to JsonArray(out)))
    }

    /** The event with the time [k] without the offset [by]. */
    private fun JsonObject.plain(k: String, by: String): JsonObject { val v = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim(); return if (by.isEmpty() || !v.endsWith(by)) this else JsonObject(this + (k to JsonPrimitive(v.removeSuffix(by)))) }
    /** What a call says of the zone of the start or the end of one event. [by]: the offset at the time itself, or nothing. [other]: whether the clock there shows another time than here. */
    private class At(val zone: ZoneId, val name: String, val day: LocalDateTime, val by: String, val other: Boolean) {
        companion object {
            /** Null when it says none, or one that is no zone: that is for the call itself to say. */
            fun of(e: JsonObject, k: String, here: ZoneId): At? {
                fun word(k: String) = (e[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
                val time = word(k).replace(' ', 'T'); val by = offset.find(time)?.value.orEmpty(); val said = word("zone")
                val zone = runCatching { if (by.isNotEmpty()) ZoneId.of(if (by.equals("z", true)) "UTC" else by) else if (said.isNotEmpty()) CalendarAdd.zoneId(said, here) else null }.getOrNull() ?: return null
                val day = runCatching { LocalDateTime.parse(time.removeSuffix(by)) }.getOrNull() ?: runCatching { LocalDate.parse(time).atTime(12, 0) }.getOrNull() ?: return null
                return At(zone, zone.id, day, by, day.atZone(zone).toInstant() != day.atZone(here).toInstant())
            }
        }
    }
    private val offset = Regex("(?<=T\\d{2}:\\d{2}(:\\d{2}(\\.\\d{1,9})?)?)(?:[Zz]|[+-]\\d{2}:?\\d{2})$")

    private fun city(z: ZoneId) = if (z is ZoneOffset || '/' !in z.id) "" else z.id.substringAfterLast('/').replace('_', ' ')
    /** An offset has no name, so it stands for well-known zones that have it on that [day]. */
    private fun zones(z: ZoneId, day: LocalDateTime): List<ZoneId> = if (z.normalized() !is ZoneOffset) listOf(z) else z.rules.getOffset(day).let { by -> known.filter { it.rules.getOffset(day) == by } }
    private val known = listOf("Pacific/Honolulu", "America/Los_Angeles", "America/Denver", "America/Chicago", "America/New_York", "America/Sao_Paulo", "Atlantic/Azores", "Europe/London", "Europe/Lisbon", "Europe/Paris", "Europe/Athens", "Europe/Istanbul",
        "Asia/Dubai", "Asia/Karachi", "Asia/Kolkata", "Asia/Bangkok", "Asia/Singapore", "Asia/Shanghai", "Asia/Tokyo", "Australia/Sydney", "Pacific/Auckland").map(ZoneId::of)
    private fun asked(e: JsonObject, at: At, texts: List<String>): Asked {
        fun word(k: String) = (e[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val fixed = at.zone.normalized() as? ZoneOffset; val cities = zones(at.zone, at.day).map(::city).filter { it.isNotEmpty() }
        val zone = if (fixed == null) "${city(at.zone)}, ${at.zone.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}, ${at.zone.id}" else "UTC${if (fixed == ZoneOffset.UTC) "" else fixed.id}, such as in ${cities.joinToString(", ")}"
        return Asked(listOf("title", "start", "location").map(::word).filter { it.isNotBlank() }.joinToString(", "), zone, cities, near(texts, cities + word("title")))
    }
    /** The newest texts, and of a long one the part around the first of [words] in it. */
    private fun near(texts: List<String>, words: List<String>): List<String> {
        var left = ROOM
        return texts.asReversed().mapNotNull { t ->
            val room = minOf(left, ROOM / 2); if (room < 200 || t.isBlank()) return@mapNotNull null
            val at = words.filter { it.isNotEmpty() }.map { t.indexOf(it, ignoreCase = true) }.firstOrNull { it >= 0 } ?: 0
            val from = if (t.length <= room) 0 else (at - room / 2).coerceIn(0, t.length - room)
            t.substring(from, minOf(t.length, from + room)).also { left -= it.length }
        }.asReversed()
    }

    /**
     * Whether the model worked the time out, as 17:00Z for "9 am PT": no text has its hour, but one has the hour that it is here or in a zone
     * that a text names. The time is right then, and only wrong without its offset.
     */
    private fun workedOut(texts: List<String>, at: At, here: ZoneId): Boolean {
        if (at.by.isEmpty() || said(texts, at.day)) return false
        return (known + here).any { z -> val there = at.day.atZone(at.zone).withZoneSameInstant(z).toLocalDateTime(); said(texts, there) && (z == here || named(texts, z, there) || placed(texts, z, there)) }
    }
    /** Whether a text writes this hour, on a clock of 24 or of 12 hours, also as the 4 in "4 to 5 pm". The day in a date such as 2026-12-18 is none. */
    private fun said(texts: List<String>, t: LocalDateTime): Boolean {
        val h = t.hour; val min = "%02d".format(Locale.ROOT, t.minute); val rest = if (t.minute == 0) "(?:[:.]00)?" else "[:.]$min"
        val r = Regex("(?<![\\d:.])(?<!\\d-)(?:0?$h$rest(?![:.]?\\d)(?!\\s?[AaPp]\\.?[Mm])|${(h + 11) % 12 + 1}$rest(?:\\D{1,5}\\d{1,2}(?:[:.]\\d{2})?)?\\s?${if (h < 12) "[Aa]" else "[Pp]"}\\.?[Mm])")
        return texts.any(r::containsMatchIn)
    }

    /** Whether a text writes a clock time with this zone behind it, or the zone's own name: "10:00 ET", "9 am PT", "New York time", "UTC+9". */
    fun named(texts: List<String>, zone: ZoneId, day: LocalDateTime): Boolean {
        val by = zone.rules.getOffset(day).totalSeconds / 60
        val all = zones(zone, day)
        val short = all.flatMap { z -> listOf(true, false).map { java.util.TimeZone.getTimeZone(z).getDisplayName(it, java.util.TimeZone.SHORT, Locale.US) } }.filter { s -> s.length in 2..5 && s.all { it in 'A'..'Z' } }
        val signs = (short + short.mapNotNull { s -> Regex("([A-Z])[SD]T").matchEntire(s)?.let { it.groupValues[1] + "T" } } + if (by == 0) listOf("UTC", "GMT") else emptyList()).distinct()
        val clock = if (signs.isEmpty()) null else Regex("\\d\\s*(?:[AaPp]\\.?[Mm]\\.?|h|Uhr|o'clock)?\\s*\\(?(?:${signs.joinToString("|")})\\b(?!\\s?[+\\-\u2212]\\d)")
        val city = cities(all)?.let { Regex("\\b(?:$it) time\\b", RegexOption.IGNORE_CASE) }
        return texts.any { t ->
            clock?.containsMatchIn(t) == true || city?.containsMatchIn(t) == true || '/' in zone.id && zone.id in t ||
                shift.findAll(t).any { m -> m.groupValues.let { (_, s, h, min) -> (h.toInt() * 60 + (min.toIntOrNull() ?: 0)) * (if (s == "+") 1 else -1) == by } }
        }
    }
    private val shift = Regex("\\b(?:UTC|GMT)\\s?([+\\-−])(\\d{1,2})(?::?(\\d{2}))?\\b")
    /** The last way, when no model could say: a text has the city of the zone. */
    private fun placed(texts: List<String>, zone: ZoneId, day: LocalDateTime): Boolean = cities(zones(zone, day))?.let { c -> Regex("\\b(?:$c)\\b", RegexOption.IGNORE_CASE).let { r -> texts.any(r::containsMatchIn) } } == true
    private fun cities(l: List<ZoneId>) = l.map(::city).filter { it.isNotEmpty() }.joinToString("|") { Regex.escape(it) }.ifEmpty { null }
}
