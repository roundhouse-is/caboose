package app.caboose.bills

import java.math.BigDecimal
import java.time.LocalDate
import java.util.Locale

/** One amount of money in a line of words. */
internal data class Money(val value: BigDecimal, val currency: String?, val at: IntRange) { val text: String get() = value.toPlainString() }

/** Amounts, dates and account numbers as bills print them, in German and English. Pure. What can be read in two ways is not read. */
internal object BillCheck {
    private const val SIGN = "€|EUR|Euro|CHF|Fr\\.|USD|\\$|GBP|£"
    private val amount = Regex("(?<![\\d.,'])((?:$SIGN)\\s?)?(\\d{1,3}(?:[.,'   ’]\\d{3})+[.,]\\d{2}|\\d{1,9}[.,]\\d{2}|\\d{1,9}(?=,-{1,2}|\\s?(?:€|EUR\\b|Euro\\b|CHF\\b)))(?![\\d'])(?![.,]\\d)(?:,-{1,2})?(\\s?(?:$SIGN))?", RegexOption.IGNORE_CASE)

    private fun currency(s: String): String? = when (s.trim().lowercase()) { "€", "eur", "euro" -> "EUR"; "chf", "fr." -> "CHF"; "usd", "$" -> "USD"; "gbp", "£" -> "GBP"; else -> null }

    fun amounts(line: String): List<Money> = amount.findAll(line).mapNotNull { m ->
        val after = line.drop(m.range.last + 1)
        if (after.trimStart().startsWith("%")) return@mapNotNull null
        val raw = m.groupValues[2]
        // "10.12." in a sentence is a day.
        if (Regex("\\d{1,2}\\.\\d{2}").matches(raw) && Regex("\\.(\\s|$)").matchesAt(after, 0) && raw.substringAfter('.').toInt() in 1..12 && m.groupValues[1].isEmpty() && m.groupValues[3].isEmpty()) return@mapNotNull null
        val cents = raw.length > 2 && raw[raw.length - 3] in ".,"
        val digits = raw.filter(Char::isDigit)
        val v = if (cents) BigDecimal(digits).movePointLeft(2) else BigDecimal(digits).setScale(2)
        Money(v, currency(m.groupValues[1]) ?: currency(m.groupValues[3]), m.range)
    }.toList()

    private val months = mapOf("januar" to 1, "jänner" to 1, "january" to 1, "februar" to 2, "february" to 2, "märz" to 3, "maerz" to 3, "march" to 3, "april" to 4, "mai" to 5, "may" to 5, "juni" to 6, "june" to 6, "juli" to 7, "july" to 7,
        "august" to 8, "september" to 9, "oktober" to 10, "october" to 10, "november" to 11, "dezember" to 12, "december" to 12, "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "jun" to 6, "jul" to 7, "aug" to 8, "sep" to 9, "sept" to 9, "okt" to 10, "oct" to 10, "nov" to 11, "dez" to 12, "dec" to 12)
    private val month = months.keys.sortedByDescending { it.length }.joinToString("|")
    private val date = Regex("(?<!\\d)(?:(\\d{4})-(\\d{2})-(\\d{2})|(\\d{1,2})\\.\\s?(\\d{1,2})\\.\\s?(\\d{4}|\\d{2})|(\\d{1,2})/(\\d{1,2})/(\\d{4})|(\\d{1,2})(?:\\.|st|nd|rd|th)?\\s?($month)\\.?,?\\s(\\d{4})|($month)\\.?\\s(\\d{1,2})(?:st|nd|rd|th)?,?\\s(\\d{4}))(?!\\d)", RegexOption.IGNORE_CASE)

    fun dates(line: String): List<LocalDate> = date.findAll(line).mapNotNull { m ->
        val g = m.groupValues
        fun of(y: String, mo: Int, d: String) = runCatching { LocalDate.of(y.toInt().let { if (it < 100) it + 2000 else it }, mo, d.toInt()) }.getOrNull()
        when {
            g[1].isNotEmpty() -> of(g[1], g[2].toInt(), g[3])
            g[4].isNotEmpty() -> of(g[6], g[5].toInt(), g[4])
            // Day first in Europe, month first in America. Only a number above 12 tells.
            g[7].isNotEmpty() -> { val a = g[7].toInt(); val b = g[8].toInt(); if (a > 12 || a == b) of(g[9], b, g[7]) else if (b > 12) of(g[9], a, g[8]) else null }
            g[10].isNotEmpty() -> of(g[12], months.getValue(g[11].lowercase(Locale.ROOT)), g[10])
            else -> of(g[15], months.getValue(g[13].lowercase(Locale.ROOT)), g[14])
        }
    }.toList()

    /** [good] have a right sum. [wrong] look like an account number and have not. */
    class Accounts(val good: List<String>, val wrong: List<String>)

    private val start = Regex("(?<![A-Za-z0-9])[A-Z]{2}\\s?\\d{2}")
    private val grouped = Regex("[A-Z]{2}\\d{2}( [A-Z0-9]{4})+( [A-Z0-9]{1,3})?|[A-Z]{2}\\d{2}[A-Z0-9]+")

    /** Any run of letters and digits with the length and the sum of an account number, also without the word IBAN and over a line break. */
    fun accounts(text: String): Accounts {
        val good = linkedSetOf<String>(); val wrong = linkedSetOf<String>()
        var from = 0
        while (true) {
            val m = start.find(text, from) ?: break
            from = m.range.first + 2
            val size = Checks.length(text.substring(m.range.first, m.range.first + 2)) ?: continue
            val got = StringBuilder(); var i = m.range.first
            while (i < text.length && got.length < size) { val c = text[i]; if (c.isDigit() || c in 'A'..'Z') got.append(c) else if (!c.isWhitespace()) break; i++ }
            val s = got.toString()
            val ends = i >= text.length || !text[i].isLetterOrDigit()
            if (ends && Checks.account(s)) { good += s; from = i; continue }
            val seen = text.substring(m.range.first, i).trim(); val labelled = text.substring(maxOf(0, m.range.first - 12), m.range.first).contains("IBAN", true)
            if (ends && Checks.shaped(s) && grouped.matches(seen) || labelled && s.count(Char::isDigit) > 9) { wrong += Checks.compact(seen); from = i }
        }
        return Accounts(good.toList(), (wrong - good).toList())
    }
}
