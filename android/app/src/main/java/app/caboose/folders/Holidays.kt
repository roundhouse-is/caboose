package app.caboose.folders

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** Public holidays that the repeat order counts like a Saturday. Pure: the same region and year give the same days. */
object Holidays {
    private val cache = java.util.concurrent.ConcurrentHashMap<Pair<String, Int>, Set<LocalDate>>()

    fun days(region: String, year: Int): List<LocalDate> =
        cache.getOrPut(region.trim().uppercase() to year) { compute(region.trim().uppercase(), year) }.sorted()

    fun of(region: String, year: Int): Set<LocalDate> =
        cache.getOrPut(region.trim().uppercase() to year) { compute(region.trim().uppercase(), year) }

    fun isHoliday(region: String, day: LocalDate): Boolean = day in of(region, day.year)

    private fun compute(region: String, year: Int): Set<LocalDate> = when (region) {
        "DE" -> de(year)
        "GB" -> gb(year)
        "NL" -> nl(year)
        else -> emptySet()
    }

    /** Easter Sunday by the Gregorian computus. */
    fun easter(year: Int): LocalDate {
        val a = year % 19
        val b = year / 100
        val c = year % 100
        val d = b / 4
        val e = b % 4
        val f = (b + 8) / 25
        val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4
        val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31
        val day = ((h + l - 7 * m + 114) % 31) + 1
        return LocalDate.of(year, month, day)
    }

    private fun de(year: Int): Set<LocalDate> {
        val e = easter(year)
        var wed = LocalDate.of(year, 11, 23).with(TemporalAdjusters.previousOrSame(DayOfWeek.WEDNESDAY))
        if (wed == LocalDate.of(year, 11, 23)) wed = wed.minusDays(7)
        return setOf(
            LocalDate.of(year, 1, 1), LocalDate.of(year, 1, 6), LocalDate.of(year, 3, 8),
            e.minusDays(2), e.plusDays(1), LocalDate.of(year, 5, 1),
            e.plusDays(39), e.plusDays(50), e.plusDays(60),
            LocalDate.of(year, 8, 15), LocalDate.of(year, 9, 20), LocalDate.of(year, 10, 3),
            LocalDate.of(year, 10, 31), LocalDate.of(year, 11, 1), wed,
            LocalDate.of(year, 12, 25), LocalDate.of(year, 12, 26),
        )
    }

    private fun gb(year: Int): Set<LocalDate> {
        val e = easter(year)
        fun nth(month: Int, weekday: DayOfWeek, n: Int): LocalDate {
            val first = LocalDate.of(year, month, 1)
            val firstHit = first.with(TemporalAdjusters.nextOrSame(weekday))
            return if (n > 0) firstHit.plusWeeks((n - 1).toLong())
            else LocalDate.of(year, month, first.lengthOfMonth()).with(TemporalAdjusters.previousOrSame(weekday))
        }
        val base = listOf(
            LocalDate.of(year, 1, 1), LocalDate.of(year, 1, 2), LocalDate.of(year, 3, 17),
            e.minusDays(2), e.plusDays(1), nth(5, DayOfWeek.MONDAY, 1), nth(5, DayOfWeek.MONDAY, -1),
            LocalDate.of(year, 7, 12), nth(8, DayOfWeek.MONDAY, 1), nth(8, DayOfWeek.MONDAY, -1),
            LocalDate.of(year, 11, 30), LocalDate.of(year, 12, 25), LocalDate.of(year, 12, 26),
        )
        val used = LinkedHashSet<LocalDate>()
        for (d in base.sorted()) {
            if (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY) {
                var x = d.plusDays(1)
                while (x.dayOfWeek == DayOfWeek.SATURDAY || x.dayOfWeek == DayOfWeek.SUNDAY || x in used) x = x.plusDays(1)
                used += x
            } else {
                used += d
            }
        }
        return used
    }

    private fun nl(year: Int): Set<LocalDate> {
        val e = easter(year)
        val king = LocalDate.of(year, 4, 27).let { if (it.dayOfWeek == DayOfWeek.SUNDAY) it.minusDays(1) else it }
        return setOf(
            LocalDate.of(year, 1, 1), e.minusDays(2), e.plusDays(1), king,
            LocalDate.of(year, 5, 5), e.plusDays(39), e.plusDays(50),
            LocalDate.of(year, 12, 25), LocalDate.of(year, 12, 26),
        )
    }
}
