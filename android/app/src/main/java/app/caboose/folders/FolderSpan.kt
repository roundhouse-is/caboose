package app.caboose.folders

import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale

/** How far back a new folder looks, see "Three steps" in `docs/design/folder-many.md`. Free of Android. */
object FolderSpan {
    /** The choices of the step, in months. 0 is any time. */
    val choices = listOf(1, 3, 12, 0)
    const val USUAL = 12

    private val count = Regex("\\b(\\d{1,3})\\s*(day|week|month|year)s?\\b", RegexOption.IGNORE_CASE)
    private val months = Month.entries.associateBy { it.getDisplayName(TextStyle.FULL, Locale.ENGLISH).lowercase() }
    private val since = Regex("\\b(?:since|from)\\s+([a-z]+)\\b", RegexOption.IGNORE_CASE)

    /** The first day that the line [line] asks for, written in [today]'s terms, or the usual year before [today]. */
    fun of(line: String, today: LocalDate): LocalDate {
        count.find(line)?.let { m ->
            val n = m.groupValues[1].toLong()
            return when (m.groupValues[2].lowercase()) { "day" -> today.minusDays(n); "week" -> today.minusWeeks(n); "month" -> today.minusMonths(n); else -> today.minusYears(n) }
        }
        since.find(line)?.let { m -> months[m.groupValues[1].lowercase()]?.let { mo -> val d = LocalDate.of(today.year, mo, 1); return if (d > today) d.minusYears(1) else d } }
        return today.minusMonths(USUAL.toLong())
    }

    /** The choice of [choices] that comes closest to [from], for the step to show as picked. */
    fun closest(from: LocalDate, today: LocalDate): Int = choices.filter { it > 0 }.minByOrNull { kotlin.math.abs(today.minusMonths(it.toLong()).toEpochDay() - from.toEpochDay()) } ?: USUAL

    fun words(months: Int) = when (months) { 0 -> "Any time"; 1 -> "Last month"; 12 -> "Last year"; else -> "Last $months months" }
}
