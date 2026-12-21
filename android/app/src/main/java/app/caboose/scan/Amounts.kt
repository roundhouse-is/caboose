package app.caboose.scan

import java.math.BigDecimal

/** One amount of money in a line of words. */
internal data class Money(val value: BigDecimal, val currency: String?, val at: IntRange) { val text: String get() = value.toPlainString() }

/** Amounts as papers print them, in German and English. Pure. What can be read in two ways is not read. */
internal object Amounts {
    private const val SIGN = "€|EUR|Euro|CHF|Fr\\.|USD|AUD|NZD|INR|Rs\\.?|₹|\\$|GBP|£"
    private val amount = Regex("(?<![\\d.,'])((?:$SIGN)\\s?)?(\\d{1,3}(?:[.,'   ’]\\d{3})+[.,]\\d{2}|\\d{1,9}[.,]\\d{2}|\\d{1,9}(?=,-{1,2}|\\s?(?:€|EUR\\b|Euro\\b|CHF\\b)))(?![\\d'])(?![.,]\\d)(?:,-{1,2})?(\\s?(?:$SIGN))?", RegexOption.IGNORE_CASE)

    private fun currency(s: String): String? = when (s.trim().lowercase()) { "€", "eur", "euro" -> "EUR"; "chf", "fr." -> "CHF"; "usd", "$" -> "USD"; "aud" -> "AUD"; "nzd" -> "NZD"; "inr", "rs", "rs.", "₹" -> "INR"; "gbp", "£" -> "GBP"; else -> null }

    /** True when [value] holds an amount with its currency, such as EUR 99.00: money, never a number of a matter. */
    fun money(value: String): Boolean = of(value).any { it.currency != null }

    fun of(line: String): List<Money> = amount.findAll(line).mapNotNull { m ->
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
}
