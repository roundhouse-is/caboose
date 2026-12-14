package app.caboose.letters

import java.time.LocalDate

/** A length of time as a letter gives it. */
data class Period(val n: Int, val unit: Unit) {
    @Suppress("EnumEntryName") enum class Unit { day, week, month, year, workday }

    override fun toString() = "$n ${if (unit == Unit.workday) "working day" else unit.name}${if (n == 1) "" else "s"}"

    companion object {
        /** From "1 month", as it is asked of the model and kept. */
        fun of(s: String): Period? = Regex("(\\d{1,3}) (working day|day|week|month|year)s?").matchEntire(s.trim().lowercase())?.let { m ->
            Period(m.groupValues[1].toInt(), if (m.groupValues[2] == "working day") Unit.workday else Unit.valueOf(m.groupValues[2])).takeIf { it.n > 0 }
        }
    }
}

/**
 * How one country counts the days of a letter, see docs/architecture/letters.md for the laws. Where two readings are possible the earlier day
 * is taken, so days in the post are never added and a last day on a weekend is not moved.
 */
class DayRule(val country: String, /** As it stands in a sentence. */ val name: String, /** How the day of the letter counts, for the card. */ val how: String, private val less: Long) {
    /** The last day of [p], which runs from the letter of [from]. Null for what depends on the holidays of a place. */
    fun last(p: Period, from: LocalDate): LocalDate? = when (p.unit) {
        Period.Unit.day -> from.plusDays(p.n.toLong()); Period.Unit.week -> from.plusWeeks(p.n.toLong())
        // A month without such a day ends on its last one.
        Period.Unit.month -> from.plusMonths(p.n.toLong()); Period.Unit.year -> from.plusYears(p.n.toLong())
        Period.Unit.workday -> null
    }?.minusDays(less)
}

/** Finds periods in a sentence and knows the countries whose rules are kept. Pure. No model counts anything. */
object LetterDays {
    val rules = listOf(
        DayRule("DE", "Germany", "The day of the letter itself does not count (sections 187 and 188 BGB).", 0),
        // Laws there say both "after" and "beginning with" a day, and the second ends one day earlier.
        DayRule("GB", "the UK", "The day of the letter counts as the first one.", 1),
    )
    fun rule(country: String): DayRule? = rules.firstOrNull { it.country == country }

    /** Numbers as letters write them out. One that is not here is not guessed. */
    private val numbers = listOf(
        "ein|eine|einer|eines|einem|einen|a|an|one|un|une|uno|una|een|één" to 1, "zwei|two|deux|dos|due|twee" to 2, "drei|three|trois|tres|tre|drie" to 3, "vier|four|quatre|cuatro|quattro" to 4,
        "fünf|five|cinq|cinco|cinque|vijf" to 5, "sechs|six|seis|sei|zes" to 6, "sieben|seven|sept|siete|sette|zeven" to 7, "acht|eight|huit|ocho|otto" to 8, "neun|nine|neuf|nueve|nove|negen" to 9,
        "zehn|ten|dix|diez|dieci|tien" to 10, "zwölf|twelve|douze|doce|dodici|twaalf" to 12, "vierzehn|fourteen|quatorze|catorce|quattordici|veertien" to 14, "quinze|quince|quindici|fifteen|vijftien" to 15,
        "zwanzig|twenty|vingt|veinte|venti|twintig" to 20, "einundzwanzig|twenty-one" to 21, "achtundzwanzig|twenty-eight" to 28, "dreißig|dreissig|thirty|trente|treinta|trenta|dertig" to 30, "sechzig|sixty|soixante|sesenta|sessanta|zestig" to 60, "neunzig|ninety|noventa|novanta|negentig" to 90,
    ).flatMap { (w, n) -> w.split('|').map { it to n } }.toMap()
    private val units = listOf(
        Period.Unit.workday to "werktage?n?|arbeitstage?n?|(?:working|business) days?|jours ouvr(?:és|ables)|días hábiles|giorni lavorativi|werkdagen",
        Period.Unit.day to "(?:calendar |clear |kalender)?days?|(?:kalender)?tage?n?s?|tägigen?|jours?|días?|giorn[oi]|dag(?:en)?",
        Period.Unit.week to "weeks?|wochen?|wöchigen?|semaines?|semanas?|settiman[ae]|we(?:ek|ken)", Period.Unit.month to "months?|monate?n?s?|monatigen?|mois|mes(?:es)?|mes[ei]|maand(?:en)?",
        Period.Unit.year to "years?|jahre?n?s?|ans?|années?|años?|ann[oi]|jaar",
    )
    private val word = numbers.keys.sortedByDescending { it.length }.joinToString("|")
    // "zwei (2) Wochen", "14-day", "two full weeks".
    private val span = Regex("(?<![\\p{L}\\d.,])(\\d{1,3}|$word)(?:\\s*\\((?:\\d{1,3}|\\p{L}+)\\))?[\\s-]+(?:vollen? |volle[rs] |full |whole )?(?:" + units.joinToString("|") { "(${it.second})" } + ")(?!\\p{L})", RegexOption.IGNORE_CASE)

    fun find(text: String): List<Period> = span.findAll(text).mapNotNull { m ->
        val n = m.groupValues[1].lowercase().let { it.toIntOrNull() ?: numbers[it] } ?: return@mapNotNull null
        units.indices.firstOrNull { m.groupValues[it + 2].isNotEmpty() }?.let { Period(n, units[it].first) }?.takeIf { n > 0 }
    }.distinct().toList()
}
