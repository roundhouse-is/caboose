package app.caboose.letters

import java.math.BigDecimal
import java.time.LocalDate

/** One currency-bearing amount on a line of a letter. */
internal data class LetterMoney(val value: BigDecimal, val currency: String, val at: IntRange) {
    val text: String get() = value.setScale(2).toPlainString()
}

/** Reads amounts and total lines of a letter only. What cannot be read whole is not read. */
internal object LetterSums {
    private const val SIGN = "(?:€|EUR|Euro|CHF|Fr\\.|USD|AUD|NZD|INR|₹|(?<!\\p{L})Rs\\.?(?!\\p{L})|\\$|GBP|£)"
    private const val SPACE = "[ \\u00A0\\u202F]"
    private const val BLANKS = " \\u00A0\\u202F"
    private val amount = Regex("(?i)(?<![\\d.,'])($SIGN$SPACE?)?(\\d{1,3}(?:[.,' ${BLANKS}\\u2019]\\d{3})+[.,]\\d{2}|\\d{1,9}[.,]\\d{2}|\\d{1,9}(?=,-{1,2}|$SPACE?(?:€|EUR\\b|Euro\\b|CHF\\b|USD\\b|AUD\\b|NZD\\b|GBP\\b|£)(?!$SPACE?\\d)))(?![\\d'])(?![.,]\\d)(?:,-{1,2})?($SPACE?$SIGN)?")
    private val prefixInt = Regex("(?i)(?<![\\d.,'])($SIGN$SPACE?)(\\d{1,9})(?![\\d.,'])(?!$SPACE\\d{3})")
    private val gap = Regex("(?i)(?<![\\d.,])(?:$SIGN$SPACE?)?\\d{1,9}[.,]$SPACE+\\d{2}(?!\\d)|(?<![\\d.,])\\d{1,9}[.,]$SPACE+\\d{2}$SPACE?(?:$SIGN)")
    private val day = Regex("\\d{1,2}\\.\\d{2}")
    private val edge = "(?:(?<![\\p{L}\\d])(?=[\\p{L}\\d])|(?<=[\\p{L}\\d])(?![\\p{L}\\d]))"
    private fun r(s: String) = Regex(s.replace("\\b", edge), RegexOption.IGNORE_CASE)
    private val totals = listOf(
        r("\\bzu zahlen\\w*|\\bzahlbetrag|\\bzahlungsbetrag|\\boffener betrag|\\bnoch offen\\b|\\b(amount|total|balance) (due|payable)\\b|\\bamount to pay\\b|\\bto pay\\b"),
        r("\\brechnungsbetrag|\\brechnungsendbetrag|\\brechnungsgesamtbetrag|\\brechnungsendsumme|\\bgesamtbetrag|\\bgesamtsumme|\\bendbetrag|\\bendsumme|\\bbruttobetrag|\\brechnungssumme|\\b(invoice|grand) total\\b|\\btotal amount\\b|\\bgesamt\\b"),
        r("\\bsumme\\b|\\btotal\\b|\\bbetrag\\b|\\bamount\\b"),
    )
    private val notTotal = r("zwischensumme|sub-?total|\\bnetto|\\bnet\\b|\\bsteuerbetrag|\\bskonto|\\bdiscount|\\bmindest|\\bbereits bezahlt|\\bbereits gezahlt|\\balready paid")
    private val coin = Regex("(?i)€|\\bEUR\\b|\\bEuro\\b|\\bCHF\\b|\\bUSD\\b|\\bAUD\\b|\\bNZD\\b|\\bINR\\b|₹|(?<!\\p{L})Rs\\.?(?!\\p{L})|\\$|\\bGBP\\b|£")

    private fun currency(s: String?): String? = when (s.orEmpty().trim().lowercase()) {
        "€", "eur", "euro" -> "EUR"
        "chf", "fr." -> "CHF"
        "usd", "$" -> "USD"
        "aud" -> "AUD"
        "nzd" -> "NZD"
        "inr", "rs", "rs.", "₹" -> "INR"
        "gbp", "£" -> "GBP"
        else -> null
    }

    private data class Found(val value: BigDecimal, val currency: String?, val at: IntRange)

    private fun parse(line: String): List<Found> {
        val gaps = gap.findAll(line).map { it.range }.toList()
        val out = mutableListOf<Found>()
        fun add(prefix: String?, raw: String, suffix: String?, range: IntRange) {
            if (gaps.any { it.first <= range.last && range.first <= it.last }) return
            val after = line.drop(range.last + 1)
            if (after.trimStart().startsWith("%")) return
            if (day.matches(raw) && Regex("\\.(\\s|$)").matchesAt(after, 0) && raw.substringAfter('.').toInt() in 1..12 && prefix.isNullOrBlank() && suffix.isNullOrBlank()) return
            if (raw.length == 3 && raw.all(Char::isDigit) && range.first >= 2 && line[range.first - 2].isDigit() && line[range.first - 1] in BLANKS) return
            if (raw.all(Char::isDigit) && range.first >= 3 && line[range.first - 3].isDigit() && line[range.first - 2] in ".," && line[range.first - 1] in BLANKS) return
            val cents = raw.length > 2 && raw[raw.length - 3] in ".,"
            val digits = raw.filter(Char::isDigit)
            val v = if (cents) BigDecimal(digits).movePointLeft(2) else BigDecimal(digits).setScale(2)
            out += Found(v, currency(prefix) ?: currency(suffix), range)
        }
        for (m in amount.findAll(line)) add(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.range)
        for (m in prefixInt.findAll(line)) if (out.none { it.at.first == m.range.first }) add(m.groupValues[1], m.groupValues[2], "", m.range)
        return out.distinctBy { it.at.first to it.value }.sortedBy { it.at.first }
    }

    /** Currency-bearing amounts in [line], safe ones only. */
    fun of(line: String): List<LetterMoney> = parse(line).mapNotNull { f -> f.currency?.let { LetterMoney(f.value, it, f.at) } }.distinctBy { it.at.first to it.value }

    /** True when a decimal amount is printed with a blank after its decimal separator, so it is not read safely. */
    fun unread(line: String): Boolean = gap.containsMatchIn(line)

    /** How many amounts, with or without a currency, stand on [line]. */
    fun count(line: String): Int = parse(line).size

    /** The pay sentence [quote] itself, as printed on [page]. */
    fun payLines(page: String, quote: String): List<String> {
        val lines = page.lines().map { it.trim() }.filter { it.isNotEmpty() }
        fun norm(s: String) = s.replace(Regex("\\s+"), " ").trim()
        val q = norm(quote)
        val hits = lines.indices.filter { i -> lines[i].let { val n = norm(it); n.isNotEmpty() && (q.contains(n) || n.contains(q)) } }
        return (quote.lines().map { it.trim() }.filter { it.isNotEmpty() } + hits.map { lines[it] }).distinct()
    }

    /** The line after the pay sentence [quote] on [page]. */
    fun nextLine(page: String, quote: String): String? {
        val lines = page.lines().map { it.trim() }.filter { it.isNotEmpty() }
        fun norm(s: String) = s.replace(Regex("\\s+"), " ").trim()
        val q = norm(quote)
        val hits = lines.indices.filter { i -> lines[i].let { val n = norm(it); n.isNotEmpty() && (q.contains(n) || n.contains(q)) } }
        return hits.maxOrNull()?.let { lines.getOrNull(it + 1) }
    }

    /** The printed amount lines of the total, at the best label. */
    fun totalLines(page: String): List<String> {
        val lines = page.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val each = lines.map(::parse)
        var best = Int.MAX_VALUE
        val out = mutableListOf<String>()
        lines.forEachIndexed { i, l ->
            val rank = totals.indexOfFirst { it.containsMatchIn(l) }
            if (rank < 0) return@forEachIndexed
            val at = if (each[i].isEmpty() && lines.getOrNull(i + 1)?.let { n -> each[i + 1].size == 1 && n.count(Char::isLetter) <= 4 } == true) i + 1 else i
            val got = each[at]
            if (got.isEmpty()) return@forEachIndexed
            val first = got.first().at.first
            val before = if (at == i) l.take(first) else l + " " + lines[at].take(first)
            if (notTotal.containsMatchIn(before)) return@forEachIndexed
            if (rank < best) { best = rank; out.clear() }
            if (rank == best) out += lines[at]
        }
        return out.distinct()
    }

    /** The currency that stands on a line without an amount, such as a total label. */
    fun currencyIn(line: String): String? = coin.find(line)?.value?.let(::currency)

    /** The amount lines of the total of a bill to pay; none for a credit, a direct debit or a paper that was paid. */
    fun totalLinesOf(page: String, today: LocalDate): List<String> {
        val kind = app.caboose.bills.BillRead.read(listOf(page), emptyList(), today).kind
        return if (kind == app.caboose.bills.Bill.CREDIT || kind == app.caboose.bills.Bill.COLLECTED || app.caboose.bills.BillRead.paid(page, today)) emptyList() else totalLines(page)
    }

    /**
     * The dollar that a bare sign means on this page: that of the scheme of its bill to pay, else the only one of Australia or New Zealand that
     * is written out at an amount that also stands there with the bare sign.
     */
    fun local(page: String, today: LocalDate): String? = scheme(page, today) ?: page.lines().flatMap { ln -> of(ln).map { named(ln, it) to it } }.let { all ->
        val bare = all.map { it.second }.filter { it.currency == "USD" }
        all.filter { (_, m) -> bare.any { it.value.compareTo(m.value) == 0 } }.mapNotNull { it.first }.distinct().singleOrNull()
    }
    /** The dollar of Australia or New Zealand that is written out at the amount [m] on [line], also beside a sign, as in AUD $84.30. */
    private fun named(line: String, m: LetterMoney): String? = m.currency.takeIf { it == "AUD" || it == "NZD" }
        ?: written.find(line.substring(m.at))?.value ?: written.findAll(line.substring(0, m.at.first)).lastOrNull()?.takeIf { line.substring(it.range.last + 1, m.at.first).isBlank() }?.value
    private val written = Regex("\\b(?:AUD|NZD)\\b")

    private fun scheme(page: String, today: LocalDate): String? {
        val bill = app.caboose.bills.BillRead.read(listOf(page), emptyList(), today)
        if (bill.kind != app.caboose.bills.Bill.PAY) return null
        return when (bill.scheme) {
            app.caboose.bills.Bill.AU -> "AUD"
            app.caboose.bills.Bill.NZ -> "NZD"
            else -> null
        }
    }
}
