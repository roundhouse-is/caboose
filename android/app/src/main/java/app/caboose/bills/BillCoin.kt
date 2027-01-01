package app.caboose.bills

import app.caboose.scan.Money

/** The currency of a bill as its paper prints it. Pure. The iPhone has the same in BillCoin.swift, and both are held to `offline` in bills.json. */
internal object BillCoin {
    /** What the card offers when the paper names none. */
    val USUAL = listOf("EUR", "CHF", "GBP", "USD")
    /** Signs that several countries write. A dollar that the paper names nowhere stays the plain one. */
    private val SHARED = mapOf("kr" to listOf("SEK", "NOK", "DKK"), "¥" to listOf("JPY", "CNY"), "$" to listOf("USD", "CAD", "AUD", "NZD", "SGD", "HKD"))
    private val DOLLARS = mapOf("US" to "USD", "A" to "AUD", "AU" to "AUD", "NZ" to "NZD", "C" to "CAD", "CA" to "CAD", "S" to "SGD", "HK" to "HKD")
    private val PRINTED = Regex("(?<![\\p{L}\\d])(US|AU?|NZ|CA?|S|HK)\\$|[€£₹¥$]|(?<![\\p{L}\\d])(?:(?i:EUR|euros?|CHF|USD|GBP)|AUD|NZD|CAD|SGD|HKD|INR|JPY|CNY|CZK|PLN|SEK|NOK|DKK|HUF|RON|BGN|ISK|ZAR|BRL|MXN|AED)(?![\\p{L}])|" +
        "(?<![\\p{L}])(?i:Rs)\\.?(?=\\s?\\d)|(?<![\\p{L}])(?i:kr)\\.?(?=\\s?\\d)|(?<=\\d|\\d\\s)(?i:kr|zł|Kč|Ft|S?Fr)(?![\\p{L}])|(?<![\\p{L}])S?Fr\\.?(?=\\s?\\d[\\d'’ ]*[.,](?:\\d{2}(?![\\d.])|[-\\u2013]))")

    private fun printed(text: String): List<String> = PRINTED.findAll(text).map { m ->
        if (m.groupValues[1].isNotEmpty()) return@map DOLLARS.getValue(m.groupValues[1])
        when (val s = m.value.trimEnd('.').lowercase()) { "€", "euro", "euros" -> "EUR"; "£" -> "GBP"; "₹", "rs" -> "INR"; "zł" -> "PLN"; "kč" -> "CZK"; "ft" -> "HUF"; "fr", "sfr" -> "CHF"; "kr", "¥", "$" -> s; else -> s.uppercase() }
    }.distinct().toList()

    /** The currencies that [text], a part of [page], can mean: one when it is clear, none when it prints none. */
    fun of(text: String, page: String = text): List<String> {
        val here = printed(text); if (here.none { it in SHARED }) return here
        val named = printed(page)
        return here.flatMap { s -> SHARED[s]?.let { l -> l.filter { it in named }.ifEmpty { if (s == "$") l.take(1) else l } } ?: listOf(s) }.distinct()
    }

    /** That of the sum [m] on [line], else of its [label], else of the whole [page]. */
    fun at(m: Money, line: String, label: String, page: String): List<String> =
        m.currency?.takeIf { it != "USD" }?.let(::listOf) ?: of(line, page).ifEmpty { of(label, page) }.ifEmpty { of(page) }
}
