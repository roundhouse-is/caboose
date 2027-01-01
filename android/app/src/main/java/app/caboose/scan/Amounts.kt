package app.caboose.scan

import java.math.BigDecimal

/**
 * One amount of money in a line of words. [tail] is what it is when a gap in it parts two numbers: "2 250,00" is 2250.00, or 250.00 after a
 * quantity. Null when it can only be read in one way.
 */
internal data class Money(val value: BigDecimal, val currency: String?, val at: IntRange, val tail: BigDecimal? = null, /** Thousands without cents, such as 1.234 EUR. */ val round: Boolean = false) {
    val text: String get() = value.toPlainString()
    /** The sum after the gap, or the same sum when there is only one way to read it. */
    val behind: Money get() = if (tail == null) this else copy(value = tail, tail = null)
}

/** Amounts as papers print them. Pure. The iPhone has the same in Amounts.swift, and both are held to `sums` in bills.json. */
internal object Amounts {
    private const val SIGN = "€|EUR|Euro|CHF|Fr\\.|USD|AUD|NZD|CAD|INR|Rs\\.?|₹|\\$|GBP|£|PLN|zł|CZK|Kč|SEK|NOK|DKK|kr"
    /** A space of any width, as a paper prints it or as reading a picture puts one in. */
    private const val GAP = "[ \\t\\u00A0\\u2000-\\u200A\\u202F]"
    /** Thousands with one and the same mark between them, or with gaps. */
    private const val GROUPED = "\\d{1,3}(?:(?:$GAP\\d{3})+|(?:$GAP?['’‘´`]$GAP?\\d{3})+|(?:$GAP?\\.$GAP?\\d{3})+|(?:$GAP?,$GAP?\\d{3})+)"
    private const val SPLIT = "(?:$GAP[.,]$GAP?|[.,]$GAP)\\d{2}"
    private const val MARKED = "$GAP?(?:€|EUR\\b|Euro\\b|CHF\\b)"
    /** A dot and a dash for no cents, as in Fr. 50.-, and not in "12.-14.", "12.- 14. Januar" or "3.-class". */
    private const val DASH = "\\.[-\\u2013]{1,2}(?![\\d\\u2013-]|\\s\\d{1,2}\\.(?:\\s|$|\\d{1,2}\\.)|(?!(?:$SIGN))\\p{L})"
    private val amount = Regex("(?<![\\d.,'’])((?:[€₹\$£]|(?<!\\p{L})(?:$SIGN))\\s?)?($GROUPED(?:[.,]\\d{2}|$SPLIT(?=$GAP?(?:$SIGN)|\\s*$))|\\d{1,9}[.,]\\d{2}|\\d{1,9}$SPLIT(?=$GAP?(?:$SIGN))|$GROUPED(?=,-{1,2}|$DASH|$MARKED)|\\d{1,9}(?=,-{1,2}|$DASH|$MARKED))(?![\\d'])(?![.,]\\d)(?:,-{1,2}|$DASH)?(\\s?(?:$SIGN))?", RegexOption.IGNORE_CASE)

    private fun currency(s: String): String? = when (s.trim().lowercase()) { "€", "eur", "euro" -> "EUR"; "chf", "fr." -> "CHF"; "usd", "$" -> "USD"; "aud" -> "AUD"; "nzd" -> "NZD"; "inr", "rs", "rs.", "₹" -> "INR"; "gbp", "£" -> "GBP"; "cad" -> "CAD"; "pln", "zł" -> "PLN"; "czk", "kč" -> "CZK"; "sek" -> "SEK"; "nok" -> "NOK"; "dkk" -> "DKK"; else -> null }

    /** True when [value] holds an amount with its currency, such as EUR 99.00: money, never a number of a matter. */
    fun money(value: String): Boolean = of(value).any { it.currency != null }

    fun of(line: String): List<Money> = amount.findAll(line).mapNotNull { m ->
        val after = line.drop(m.range.last + 1)
        if (after.trimStart().startsWith("%")) return@mapNotNull null
        val raw = m.groupValues[2]
        // Without a currency "50.-" is money only where the line ends.
        if ((".-" in m.value || ".\u2013" in m.value) && !cents(raw) && m.groupValues[1].isEmpty() && m.groupValues[3].isEmpty() && after.isNotBlank()) return@mapNotNull null
        // "10.12." in a sentence is a day.
        if (Regex("\\d{1,2}\\.\\d{2}").matches(raw) && Regex("\\.(\\s|$)").matchesAt(after, 0) && raw.substringAfter('.').toInt() in 1..12 && m.groupValues[1].isEmpty() && m.groupValues[3].isEmpty()) return@mapNotNull null
        // With the sign right before it nothing else can stand between the two.
        val tail = if (m.groupValues[1].isNotEmpty()) null else gap.findAll(raw).toList().asReversed().firstNotNullOfOrNull { g ->
            raw.drop(g.range.last + 1).takeIf { it.first() in '1'..'9' && alone.matches(bare(it)) }?.let(::number)
        }
        Money(number(raw), currency(m.groupValues[1]) ?: currency(m.groupValues[3]), m.range, tail, round = !cents(raw) && raw.any { !it.isDigit() })
    }.toList()

    /** Papers in these languages and currencies part the thousands with a gap, so "1 250,00" on them is one number. */
    private val gapped = Regex("(?<!\\p{L})(?:facture|montant|[aàÀäÄ] payer|tva|ttc|faktura|fakt[uú]ra|f[oöÖ]rfall\\w*|forfall\\w*|lasku|er[aäÄ]p[aäÄ]iv[aäÄ]|zap[lł]aty|splatnosti|chf|sek|nok|pln|czk|zł|Kč)(?!\\p{L})", RegexOption.IGNORE_CASE)
    fun gapped(page: String): Boolean = gapped.containsMatchIn(page)

    private val gap = Regex(GAP); private val alone = Regex("\\d{1,9}(?:[.,]\\d{2})?")
    private fun bare(s: String) = s.replace(gap, "")
    private fun cents(s: String) = bare(s).let { it.length > 2 && it[it.length - 3] in ".," }
    private fun number(s: String): BigDecimal = BigDecimal(s.filter(Char::isDigit)).let { if (cents(s)) it.movePointLeft(2) else it.setScale(2) }
}
