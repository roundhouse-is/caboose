package app.caboose.bills

import app.caboose.folders.FolderDates
import java.time.LocalDate
import java.util.Locale

/** Dates and account numbers as bills print them. Pure. What can be read in two ways is not read. */
internal object BillCheck {
    /** Beside the names that the phone knows, see [FolderDates]: how Austria writes it, how it is written without an umlaut, and short forms. */
    private val months = FolderDates.monthNames + mapOf("januar" to 1, "jänner" to 1, "january" to 1, "februar" to 2, "february" to 2, "märz" to 3, "maerz" to 3, "march" to 3, "april" to 4, "mai" to 5, "may" to 5, "juni" to 6, "june" to 6, "juli" to 7, "july" to 7,
        "august" to 8, "september" to 9, "oktober" to 10, "october" to 10, "november" to 11, "dezember" to 12, "december" to 12, "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "jun" to 6, "jul" to 7, "aug" to 8, "sep" to 9, "sept" to 9, "okt" to 10, "oct" to 10, "nov" to 11, "dez" to 12, "dec" to 12)
    private val month = months.keys.sortedByDescending { it.length }.joinToString("|", transform = Regex::escape)
    private val date = Regex("(?<!\\d)(?:(\\d{4})-(\\d{2})-(\\d{2})|(\\d{1,2})\\.\\s?(\\d{1,2})\\.\\s?(\\d{4}|\\d{2})|(\\d{1,2})/(\\d{1,2})/(\\d{4})|(\\d{1,2})(?:\\.|st|nd|rd|th|er|º)?\\s?(?:de\\s|d')?($month)\\.?,?\\s(?:de\\s)?(\\d{4})|($month)\\.?\\s(\\d{1,2})(?:st|nd|rd|th)?,?\\s(\\d{4}))(?!\\d)", RegexOption.IGNORE_CASE)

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

    private val nzBanks = setOf("01", "02", "03", "04", "05", "06", "08", "10", "11", "12", "13", "14", "15", "16", "17", "18", "19", "20", "21", "22", "23", "24", "25", "26", "27", "30", "31", "38", "88")
    private val nzWeights = mapOf(
        'A' to intArrayOf(0, 0, 6, 3, 7, 9, 0, 0, 10, 5, 8, 4, 2, 1, 0, 0, 0, 0),
        'B' to intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 10, 5, 8, 4, 2, 1, 0, 0, 0, 0),
        'D' to intArrayOf(0, 0, 0, 0, 0, 0, 0, 7, 6, 5, 4, 3, 2, 1, 0, 0, 0, 0),
        'E' to intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 5, 4, 3, 2, 0, 0, 0, 1),
        'F' to intArrayOf(0, 0, 0, 0, 0, 0, 0, 1, 7, 3, 1, 7, 3, 1, 0, 0, 0, 0),
        'G' to intArrayOf(0, 0, 0, 0, 0, 0, 0, 1, 3, 7, 1, 3, 7, 1, 0, 3, 7, 1),
    )
    private val nzGrouped = Regex("(?<![\\d-])(\\d{2})[ -](\\d{2,4})[ -](\\d{5,8})[ -](\\d{2,4})(?![\\d-])")
    private val nzCompact = Regex("(?<![\\d])(\\d{15,16})(?![\\d])")

    private data class Nz(val bank: String, val branch: String, val base: String, val suffix: String) {
        val canonical get() = "$bank-${branch.padStart(4, '0')}-${if (base.length == 8 && base.startsWith("0")) base.drop(1) else base.padStart(7, '0')}-${if (suffix.length <= 2) suffix.padStart(2, '0') else suffix}"
    }

    private fun nzParts(s: String): List<Nz> {
        val t = s.trim()
        nzGrouped.matchEntire(t)?.let { m ->
            val g = m.groupValues
            if (g[1] in nzBanks && g[2].length in 1..4 && g[3].length in 4..8 && g[4].length in 1..4) return listOf(Nz(g[1], g[2], g[3], g[4]))
            return emptyList()
        }
        if (!Regex("[\\d -]+").matches(t)) return emptyList()
        val d = t.filter(Char::isDigit)
        if (d.length !in setOf(15, 16)) return emptyList()
        val bank = d.take(2); if (bank !in nzBanks) return emptyList()
        return if (d.length == 15) listOf(Nz(bank, d.substring(2, 6), d.substring(6, 13), d.substring(13, 15)))
        else listOf(Nz(bank, d.substring(2, 6), d.substring(6, 13), d.substring(13, 16)), Nz(bank, d.substring(2, 6), d.substring(6, 14), d.substring(14, 16)))
    }

    /** The country's account number in its printed groups, or null when its shape or bank is not a New Zealand one. */
    fun nzCanonical(s: String): String? = nzParts(s).firstOrNull()?.canonical

    private fun nzSum(p: Nz): Boolean {
        val digits = p.bank.padStart(2, '0') + p.branch.padStart(4, '0') + p.base.padStart(8, '0') + p.suffix.padStart(4, '0')
        val algo = when (p.bank) {
            "08" -> 'D'; "25" -> 'F'; "31" -> 'X'; "26" -> 'G'
            else -> if (digits.substring(6, 14) >= "00990000") 'B' else 'A'
        }
        if (algo == 'X') return true
        val w = nzWeights.getValue(algo)
        fun sumDigits(n: Int) = n / 10 + n % 10
        val total = digits.indices.sumOf { i ->
            var product = (digits[i] - '0') * w[i]
            if (algo == 'E' || algo == 'G') { product = sumDigits(product); product = sumDigits(product) }
            product
        }
        return total % (if (algo == 'F' || algo == 'G') 10 else 11) == 0
    }

    /** The canonical New Zealand account, or null when its bank, shape or sum is wrong. */
    fun nzAccount(s: String): String? = nzParts(s).firstOrNull { nzSum(it) }?.canonical

    fun nzAccounts(text: String): Accounts {
        val good = linkedSetOf<String>(); val wrong = linkedSetOf<String>()
        fun add(raw: String) {
            val parts = nzParts(raw).ifEmpty { return }
            val ok = parts.firstOrNull { nzSum(it) }
            if (ok != null) good += ok.canonical else wrong += parts.first().canonical
        }
        nzGrouped.findAll(text).forEach { add(it.value) }
        nzCompact.findAll(text).forEach { m -> if (Regex("(?i)account|konto").containsMatchIn(text.substring(maxOf(0, m.range.first - 24), m.range.first))) add(m.value) }
        return Accounts(good.toList(), wrong.toList())
    }

    /** What a camera reads into the gaps of a number. The check sum says whether the rest is right. */
    private const val SPECKS = "'’`´"
    private val start = Regex("(?<![A-Za-z0-9])[A-Z]{2}[\\s'’`´]?\\d{2}")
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
            while (i < text.length && got.length < size) { val c = text[i]; if (c.isDigit() || c in 'A'..'Z') got.append(c) else if (!c.isWhitespace() && c !in SPECKS) break; i++ }
            val s = got.toString()
            val ends = i >= text.length || !text[i].isLetterOrDigit()
            if (ends && Checks.account(s)) { good += s; from = i; continue }
            val seen = text.substring(m.range.first, i).trim(); val labelled = text.substring(maxOf(0, m.range.first - 12), m.range.first).contains("IBAN", true)
            if (ends && Checks.shaped(s) && grouped.matches(seen) || labelled && s.count(Char::isDigit) > 9) { wrong += Checks.compact(seen); from = i }
        }
        val nz = nzAccounts(text)
        good += nz.good
        wrong += nz.wrong
        return Accounts(good.toList(), (wrong - good).toList())
    }
}
