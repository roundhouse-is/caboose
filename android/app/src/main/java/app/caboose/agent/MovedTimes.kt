package app.caboose.agent

import app.caboose.folders.FolderDates
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The times that the person changed on the card of a call, from what the model had asked for to what was saved. The model knows its own call best
 * and says that time, though the result beside it names the right one. The iPhone app does the same, and both read `moved-times.json`.
 */
object MovedTimes {
    private const val DAY = 1_440
    private val iso = Regex("^\\d{4}-\\d{2}-\\d{2}[T ](\\d{2}):(\\d{2})")
    private fun at(e: JsonElement?) = (e as? JsonPrimitive)?.contentOrNull?.let(iso::find)?.let { it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() }

    /** Minutes after midnight, by those of the call. An event without an end takes an hour, as the card says. */
    fun of(call: JsonObject, ran: JsonObject): Map<Int, Int> {
        val out = LinkedHashMap<Int, Int>()
        fun ends(o: JsonObject) = at(o["end"]) ?: at(o["start"])?.let { (it + HOUR) % DAY }
        fun walk(a: JsonElement?, b: JsonElement?) {
            if (a is JsonArray && b is JsonArray) { if (a.size == b.size) a.zip(b).forEach { (x, y) -> walk(x, y) } }
            else if (a is JsonObject && b is JsonObject) {
                walk(a["start"], b["start"]); a.keys.forEach { walk(a[it], b[it]) }
                if ("start" in a) ends(a)?.let { x -> ends(b)?.let { y -> out.putIfAbsent(x, y) } }
            } else at(a)?.let { x -> at(b)?.let { y -> out.putIfAbsent(x, y) } }
        }
        walk(call, ran)
        return if (out.all { (a, b) -> a == b }) emptyMap() else out
    }
    private const val HOUR = 60

    private val hours = "one two three four five six seven eight nine ten eleven twelve".split(' ')
    private val clock = Regex("(?<![\\d:.+-])(?:(\\d{1,2}):(\\d{2})(?::\\d{2})?(?:\\s?([ap])(?:\\.m\\.|m\\b))?|(\\d{1,2})(?:[.](\\d{2}))?\\s?(?:([ap])(?:\\.m\\.|m\\b)|(uhr)\\b)|(${hours.joinToString("|")})\\s+(?:([ap])(?:\\.m\\.|m\\b)|o['’]clock|in the (morning|afternoon|evening))|(noon|midday))(?!:?\\d)", RegexOption.IGNORE_CASE)

    private class Said(val at: IntRange, val minutes: Set<Int>, val how: String)
    private fun times(text: String) = clock.findAll(text).map { m ->
        val g = m.groupValues; val half = (g[3] + g[6] + g[9]).lowercase().ifEmpty { when (g[10].lowercase()) { "morning" -> "a"; "afternoon", "evening" -> "p"; else -> "" } }
        val h = if (g[11].isNotEmpty()) 12 else (g[1] + g[4]).toIntOrNull() ?: (hours.indexOf(g[8].lowercase()) + 1); val n = h * 60 + ((g[2] + g[5]).toIntOrNull() ?: 0)
        Said(m.range, when { g[11].isNotEmpty() -> setOf(n); half == "a" -> setOf(n % 720); half == "p" -> setOf(n % 720 + 720); g[8].isNotEmpty() -> setOf(n % 720, n % 720 + 720); else -> setOf(n) },
            if (g[7].isNotEmpty()) " Uhr" else if (half.isNotEmpty() && g[8].isEmpty()) "m" else "")
    }.toList()

    /** Whether [answer] names a time that [before] does not have, though that names one or an event for all day. "Reminder set for tomorrow at 18:00", of the one that is set for 08:00, passed as talk of the old one. */
    fun other(answer: String, before: String): Boolean {
        val there = times(before).flatMap { it.minutes }.map { it % 720 }.toSet()
        return (there.isNotEmpty() || ", all day" in before) && times(answer).any { s -> s.minutes.none { it % 720 in there } }
    }

    /**
     * What a voice model is told below the [found] of its look-up when it had [asked] with a time that is not there. It heard "a quarter past
     * seven" as 7:30, the event stood at 19:15 by the words written down, and it told its own 7:30. It cannot count to twelve either: 16:45 was
     * told as 3:45 PM in five of five, so a call with AM or PM gets the times that way.
     */
    fun misheard(asked: String, found: String): String? {
        val there = times(found).flatMap { it.minutes }.map { it % 720 }.toSet(); val on = days(found)
        val wrong = times(asked).firstOrNull { s -> there.isNotEmpty() && s.minutes.none { it % 720 in there } }; val time = wrong?.let { asked.substring(it.at) }
        val right = if (wrong != null && (wrong.how == "m" || daytime.matchesAt(asked, wrong.at.last + 1))) times(found).filter { it.how.isEmpty() && it.minutes.size == 1 }.map { twelve(it.minutes.single()) }.distinct().take(3) else emptyList()
        // One appointment "in a week" was told as one for Monday, Tuesday and all days that the call had listed.
        val day = word.findAll(asked).map { it.value }.firstOrNull { w -> on.isNotEmpty() && days(w).let { it.isNotEmpty() && it.none(on::contains) } }
        return listOfNotNull(day, time).ifEmpty { return null }.let { "[Say the days and times as they stand here${if (right.isEmpty()) "" else ", ${right.joinToString(" and ")}"}, not the ${it.joinToString(" or ")} of the call.]" }
    }

    private val daytime = Regex(" in the (morning|afternoon|evening)", RegexOption.IGNORE_CASE)
    private val word = Regex("\\p{L}+")
    private fun days(text: String) = FolderDates.weekdays(text) + FolderDates.openDays(text)

    /** [answer] with the times of [moved], or null when it names none of the old ones, or a new one beside it. */
    fun fix(answer: String, moved: Map<Int, Int>): String? {
        if (moved.isEmpty()) return null
        val all = times(answer)
        // Once a right time is there, the old one is told beside it: "moved from 15:00 to 11:30". The new start can be the old end.
        val new = moved.filter { (a, b) -> a != b }.values.toSet() - moved.keys; val first = moved.entries.first { (a, b) -> a != b }.key
        if (all.any { s -> s.minutes.any { it in new } } || all.none { first in it.minutes }) return null
        var out = answer
        for (s in all.reversed()) {
            val to = s.minutes.firstNotNullOfOrNull { m -> moved[m]?.takeIf { it != m } } ?: continue
            out = out.replaceRange(s.at, if (s.how == "m") twelve(to) else "%02d:%02d".format(to / 60, to % 60) + s.how)
        }
        return out.takeIf { it != answer }
    }
    private fun twelve(m: Int) = "${(m / 60 + 11) % 12 + 1}:%02d ${if (m < 720) "AM" else "PM"}".format(m % 60)
}
