package app.caboose.agent

import android.icu.text.RelativeDateTimeFormatter
import android.icu.util.ULocale
import java.time.LocalDate
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The day that an answer says of the one thing that was set in its turn, against the day of the call. A model says "tomorrow, Monday" on a
 * Saturday. The names come from the phone's language data. The iPhone app does the same, and both read `due-day.json`.
 */
object DueDay {
    /** The names of the days in one language. [near] is today and tomorrow. */
    class Names(val week: List<String>, val near: List<String>, val months: List<List<String>>)

    fun names(l: Locale): Names {
        val f = RelativeDateTimeFormatter.getInstance(ULocale.forLocale(l))
        return Names(java.time.DayOfWeek.entries.map { it.getDisplayName(TextStyle.FULL, l) },
            listOf(RelativeDateTimeFormatter.Direction.THIS, RelativeDateTimeFormatter.Direction.NEXT).map { f.format(it, RelativeDateTimeFormatter.AbsoluteUnit.DAY) },
            java.time.Month.entries.map { m -> listOf(TextStyle.FULL, TextStyle.FULL_STANDALONE, TextStyle.SHORT).map { m.getDisplayName(it, l).trimEnd('.') }.distinct() })
    }

    /** The day a call is for, and its other words: a title can name another day. Null when it has none, none that is surely the phone's, or more than one. A changed event has two true days, the old one and the new one. */
    class Set(val day: LocalDate, val words: String)
    private val iso = Regex("^(\\d{4}-\\d{2}-\\d{2})(?:[T ]\\d{2}:\\d{2}(?::\\d{2}(?:\\.\\d+)?)?)?$")
    fun of(args: JsonObject): Set? {
        if ("changes" in args || "id" in args && "start" in args) return null
        val days = LinkedHashSet<LocalDate>(); val words = StringBuilder()
        fun walk(e: JsonElement) { when (e) {
            is JsonPrimitive -> if (e.isString) e.contentOrNull?.let { s -> val d = iso.find(s)?.let { runCatching { LocalDate.parse(it.groupValues[1]) }.getOrNull() }; if (d == null) words.append(s).append('\n') else days += d }
            is JsonArray -> e.forEach(::walk)
            is JsonObject -> e.values.forEach(::walk)
        } }
        walk(args)
        return days.singleOrNull()?.let { Set(it, words.toString()) }
    }

    private enum class Kind { Week, Near, Date }
    private class Said(val at: IntRange, val kind: Kind, val right: Boolean, val instead: String)
    private val between = Regex("^[\\s,(]*(?:\\p{L}{1,3}\\.?\\s+)?$")

    /** Whether [answer] names a day that [fix] would look at. */
    fun names(answer: String, names: Names): Boolean = (names.week + names.near + names.months.flatten()).any { Regex("(?<![\\p{L}\\d])${Regex.escape(it)}(?![\\p{L}\\d])", RegexOption.IGNORE_CASE).containsMatchIn(answer) }

    /** [answer] with the day of [set] in place of another one, or null when nothing in it is wrong. */
    fun fix(answer: String, set: Set, today: LocalDate, names: Names): String? {
        fun find(w: String) = Regex("(?<![\\p{L}\\d])${Regex.escape(w)}(?![\\p{L}\\d])", RegexOption.IGNORE_CASE)
        fun titled(w: String) = find(w).containsMatchIn(set.words)
        val all = ArrayList<Said>()
        val week = names.week[set.day.dayOfWeek.value - 1]; val ahead = ChronoUnit.DAYS.between(today, set.day)
        names.week.filterNot(::titled).forEach { w -> find(w).findAll(answer).forEach { all += Said(it.range, Kind.Week, w == week, week) } }
        names.near.forEachIndexed { i, w -> if (!titled(w)) find(w).findAll(answer).forEach { all += Said(it.range, Kind.Near, ahead == i.toLong(), names.near.getOrNull(ahead.toInt()) ?: week) } }
        val months = names.months.flatMapIndexed { i, l -> l.map { it.lowercase() to i + 1 } }.toMap()
        val month = months.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }
        val own = names.months[set.day.monthValue - 1].first()
        for (m in Regex("(?<![\\p{L}\\d])(?:(\\d{1,2})(\\.|st|nd|rd|th)?(\\s+(?:of |de )?)($month)|($month)(\\.?\\s+)(\\d{1,2})(st|nd|rd|th)?)(?![\\p{L}\\d:])", RegexOption.IGNORE_CASE).findAll(answer)) {
            if (titled(m.value)) continue
            val g = m.groupValues; val first = g[1].isNotEmpty(); val n = (if (first) g[1] else g[7]).toInt(); val mon = months.getValue((if (first) g[4] else g[5]).lowercase())
            val dot = if (g[2] == ".") "." else ""
            all += Said(m.range, Kind.Date, n == set.day.dayOfMonth && mon == set.day.monthValue, if (first) "${set.day.dayOfMonth}$dot${g[3]}$own" else "$own ${set.day.dayOfMonth}")
        }
        if (all.all { it.right }) return null
        all.sortBy { it.at.first }
        // Words that stand together are one day. Where one of them is right, the others are about something else.
        val days = ArrayList<MutableList<Said>>()
        for (s in all) { val last = days.lastOrNull()?.last(); if (last != null && between.matches(answer.substring(last.at.last + 1, s.at.first))) days.last() += s else days += mutableListOf(s) }
        if (days.any { d -> d.all { it.right } }) return null
        val day = days.first(); val out = StringBuilder(answer)
        for ((i, s) in day.withIndex().reversed()) {
            if (s.right) continue
            // "Tomorrow, Monday" with neither tomorrow nor today to say keeps the name of the day alone.
            if (s.kind == Kind.Near && s.instead == week && day.any { it.kind == Kind.Week }) {
                val capital = answer[s.at.first].isUpperCase()
                if (i < day.lastIndex) { out.delete(s.at.first, day[i + 1].at.first); if (capital) out.setCharAt(s.at.first, out[s.at.first].uppercaseChar()) } else out.delete(day[i - 1].at.last + 1, s.at.last + 1)
                continue
            }
            out.replace(s.at.first, s.at.last + 1, if (answer[s.at.first].isUpperCase()) s.instead.replaceFirstChar { it.uppercaseChar() } else s.instead)
        }
        return out.toString()
    }
}
