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

    /** The holidays of a whole country, for the hours of a place on a trip: "0501" is 1 May, and "e39" is 39 days after Easter Sunday. Those of a part of it are not in here. */
    private val whole = mapOf(
        "AT" to "0101 0106 e1 0501 e39 e50 e60 0815 1026 1101 1208 1225 1226", "BE" to "0101 e1 0501 e39 e50 0721 0815 1101 1111 1225", "CH" to "0101 e39 0801 1225",
        "DE" to "0101 e-2 e1 0501 e39 e50 1003 1225 1226", "DK" to "0101 e-3 e-2 e1 e39 e50 1225 1226", "ES" to "0101 0106 e-2 0501 0815 1012 1101 1206 1208 1225",
        "FR" to "0101 e1 0501 0508 e39 e50 0714 0815 1101 1111 1225", "GB" to "0101 e-2 1225 1226", "IT" to "0101 0106 e0 e1 0425 0501 0602 0815 1004 1101 1208 1225 1226",
        "NL" to "0101 e1 0427 e39 e50 1225 1226", "NO" to "0101 e-3 e-2 e0 e1 0501 0517 e39 e50 1225 1226", "PT" to "0101 e-2 0425 0501 e60 0610 0815 1005 1101 1201 1208 1225",
        "SE" to "0101 0106 e-2 e1 0501 e39 0606 1225 1226",
    )
    private fun whole(code: String, year: Int): Set<LocalDate> = whole.getValue(code).split(' ').map { x -> if (x[0] == 'e') easter(year).plusDays(x.drop(1).toLong()) else LocalDate.of(year, x.take(2).toInt(), x.drop(2).toInt()) }.toSet() +
        // The first and the last Monday of May, and the last one of August.
        if (code == "GB") setOf(LocalDate.of(year, 5, 1).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY)), LocalDate.of(year, 5, 31).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), LocalDate.of(year, 8, 31).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))) else emptySet()
    /** Whether [day] is a holiday in the [country], as the place lookup names it: 2 on one, 1 on the day before or after, 0 else and where nothing is known of the country. */
    fun near(country: String, day: LocalDate): Int {
        val code = whole.keys.firstOrNull { c -> java.util.Locale.Builder().setRegion(c).build().let { l -> country.isNotBlank() && listOf(java.util.Locale.ENGLISH, java.util.Locale.getDefault()).any { l.getDisplayCountry(it).equals(country.trim(), true) } } } ?: return 0
        fun on(d: LocalDate) = d in whole(code, d.year)
        return if (on(day)) 2 else if (on(day.minusDays(1)) || on(day.plusDays(1))) 1 else 0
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
