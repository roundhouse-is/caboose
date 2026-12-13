package app.caboose.audio

import java.math.BigDecimal
import java.text.DateFormatSymbols
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** The words of one language. Null means that the language has no word for it, and the text then stays as it is. */
interface NumberWords {
    val locale: Locale
    /** Also a decimal, with every digit after the mark said on its own. */
    fun cardinal(n: BigDecimal): String
    fun year(n: Int): String
    fun ordinal(n: Int): String?
    /** The day of a date. Its ending can follow from the word [before] it: "am fünften Mai". */
    fun day(n: Int, before: String): String? = ordinal(n)
    /** "dollars" for the sign "$", in the form that goes with [n]. */
    fun currency(sign: String, n: BigDecimal): String?
    /** "kilometers" for "km", in the form that goes with [n]. */
    fun unit(symbol: String, n: BigDecimal): String?
    /** The mark of a decimal, as it is said: "point". */
    val point: String
    /** The word between the two ends of a range: "to". */
    val to: String? get() = null
    /** The word for a million and the like, as it starts in this language. */
    val large: List<String>
}

/**
 * Writes the numbers of a text as words, because some speech models stop or say another number at 1.6, 7:40, 1962 and even 42. A
 * single digit was always heard right, and its word could have the wrong gender, so it stays. When a form can mean two things, the
 * reading that keeps the digits in their order is taken, so the value that is heard is always the one that was written.
 */
object SpokenNumbers {
    private const val N = "\\d+(?:[.,\u00A0\u202F\u2019']\\d+)*"
    private const val SIGNS = "[$\u20AC\u00A3\u20B9]"
    // A part of a word, an address or a longer number is not a number of its own.
    private const val START = "(?<![\\p{L}\\p{N}_@/\\\\#.,:-])"
    private const val END = "(?![\\p{L}\\p{N}_@\\\\]|[.,:/]\\d|-\\d)"
    private const val UNIT = "%|\u00B0[CF]|[kcm]m[\u00B2\u00B3]?|m[\u00B2\u00B3]|[km]g|ml|km/h|mph|[KMGT]B|[kMGT]W|[kMG]?Wh|[kMG]Hz"

    private val phone = Regex("(?<![\\p{L}\\p{N}_@/.,:-])(?:\\+\\d{1,3}|\\(?0\\d{1,5}\\)?|\\d{3})(?:[ -]\\(?\\d{2,8}\\)?){1,5}$END")
    private val spaced = Regex("$START[1-9]\\d{0,2}(?: \\d{3})+(?=[.,]\\d|$END)")
    private val marker = Regex("^\\d{1,3}\\. ")
    /** "12. Dezember" is an ordinal in many languages, and "the word with a full stop" would end the sentence. */
    private val dot = Regex("$START\\d{1,2}\\.(?=\\s\\p{L})")
    private val iso = Regex("$START(\\d{4})-(\\d{2})-(\\d{2})$END")
    private val dotted = Regex("$START(\\d{1,2})\\.(\\d{1,2})\\.(\\d{4})$END")
    private val slashed = Regex("$START(\\d{1,4})/(\\d{1,2})/(\\d{1,4})$END")
    private val colons = Regex("$START\\d{1,3}(?::\\d{1,3}){1,2}$END(\\s*(?:Uhr|h)(?!\\p{L}))?")
    private val money = Regex("(?<![\\p{L}\\p{N}_])($SIGNS)\\s?($N)(?:\\s(\\p{L}+))?$END|$START($N)(?:\\s(\\p{L}+))?\\s?($SIGNS)(?!\\d)")
    private val measured = Regex("(?:(?<![\\p{L}\\p{N})])([-\u2212])|$START)($N)\\s?($UNIT)(?![\\p{L}\\p{N}/])")
    private val range = Regex("$START($N)\\s?[-\u2013]\\s?($N)(?:\\s?($UNIT))?$END")
    private val nth = Regex("$START(\\d{1,6})(st|nd|rd|th)(?!\\p{L})")
    private val decade = Regex("$START(1\\d|20)?(\\d0)s(?!\\p{L})")
    private val plain = Regex("(?:(?<![\\p{L}\\p{N})])([-\u2212])|$START)($N)$END")
    /** RTX4090, or 1080p. */
    private val named = Regex("(?<![\\p{N}_@/\\\\.,:-])(\\p{L}{1,6}-?)?(\\d{4,})(\\p{L})?(?![\\p{L}\\p{N}_@/\\\\])")

    /** [w] is null when the language is not known. Then only a long run of digits changes, to digits with a space between. */
    fun of(text: String, w: NumberWords?): String {
        if (text.none { it in '0'..'9' }) return text
        if (w == null) return Regex("$START\\d{4,}$END").replace(text) { m -> groups(m.value).joinToString(", ") { it.toList().joinToString(" ") } }
        return Reader(w).read(text)
    }

    /** Groups of three, so that a long one has places to breathe, and no single digit at the end. */
    private fun groups(d: String): List<String> = if (d.length <= 4) listOf(d) else listOf(d.take(3)) + groups(d.drop(3))

    private class Reader(private val w: NumberWords) {
        private val marks = DecimalFormatSymbols.getInstance(w.locale)
        private val point = marks.decimalSeparator
        private val english = w.locale.language == "en"
        // What is done stays out of reach of the next rule.
        private val done = mutableListOf<String>()

        fun read(text: String): String {
            // A plain space between thousands would make two numbers of one.
            var s = spaced.replace(text) { m -> if (marks.groupingSeparator in "\u00A0\u202F" || m.value.endsWith(" 000")) m.value.replace(' ', '\u00A0') else m.value }
            fun rule(r: Regex, f: (MatchResult) -> String?) { s = r.replace(s) { m -> f(m)?.let { done += it; "$OPEN${(OPEN.code + done.size).toChar()}$SHUT" } ?: m.value } }
            rule(marker) { it.value }
            if (!english) rule(dot) { it.value }
            rule(phone) { m -> m.value.takeIf { v -> v.count(Char::isDigit) >= 7 && (v.first() in "+(0" || '-' in v || v.trim().split(' ').size > 2) }?.let { v -> (if (v[0] == '+') "+" else "") + Regex("\\d+").findAll(v).joinToString(", ") { digits(it.value) } } }
            rule(iso) { m -> date(s, m, 1, 2, 3) }
            if (point == ',') rule(dotted) { m -> date(s, m, 3, 2, 1) }
            // Which of the first two is the month depends on the country, so they are said in their order.
            rule(slashed) { m -> m.groupValues.drop(1).takeIf { g -> g.any { it.length == 4 } }?.joinToString(", ") { whole(it) } }
            rule(colons) { m -> colons(m) }
            rule(money) { m -> money(m) }
            rule(range) { m -> range(m) }
            rule(measured) { m -> number(m.groupValues[2])?.let { n -> w.unit(m.groupValues[3], n)?.let { (if (m.groupValues[1].isEmpty()) count(n) else sign(m.groupValues[1], n)) + " " + it } } }
            if (english) { rule(nth) { m -> w.ordinal(m.groupValues[1].toInt()) }; rule(decade) { m -> (if (m.groupValues[1].isEmpty()) w.cardinal(m.groupValues[2].toBigDecimal()) else w.year((m.groupValues[1] + m.groupValues[2]).toInt())).let { if (it.endsWith("y")) it.dropLast(1) + "ies" else it + "s" } } }
            rule(plain) { m -> plain(m) }
            rule(named) { m -> listOf(m.groupValues[1].trimEnd('-'), digits(m.groupValues[2]), m.groupValues[3]).filter { it.isNotEmpty() }.joinToString(" ") }
            return Regex("$OPEN(.)$SHUT").replace(s) { done[it.groupValues[1][0].code - OPEN.code - 1] }
        }

        private fun digits(s: String) = groups(s).joinToString(", ") { g -> g.map { w.cardinal(BigDecimal(it.digitToInt())) }.joinToString(" ") }

        private fun whole(s: String): String = when {
            s.length > 1 && s[0] == '0' && s.length != 2 || s.length > 6 -> digits(s)
            s.length == 4 && s.toInt() in 1100..2099 -> w.year(s.toInt())
            else -> w.cardinal(s.toBigDecimal())
        }

        /** The value of [s] as this language writes it, or null when it is not one number, like 1.2.3. */
        private fun number(s: String): BigDecimal? {
            val seps = s.filter { !it.isDigit() }
            if (seps.isEmpty()) return s.takeIf { it.length == 1 || it[0] != '0' }?.toBigDecimal()
            val parts = s.split(*seps.toSet().toCharArray())
            val last = seps.last()
            // 1.600 is a thousand and more in German, and 1.600 in English.
            val tail = parts.last().takeIf { last == point || (seps.length == 1 && last in ".," && it.length != 3) }
            val head = if (tail != null) parts.dropLast(1) else parts
            if (tail != null && seps.count { it == last } > 1) return null
            val grouped = head.size == 1 || (head[0].length in 1..3 && head[0][0] != '0' && head.drop(1).all { it.length == 3 } && seps.take(head.size - 1).toSet().size == 1)
            if (!grouped || (head.size == 1 && head[0].length > 1 && head[0][0] == '0')) return null
            return (head.joinToString("") + (tail?.let { ".$it" } ?: "")).toBigDecimal()
        }

        private fun sign(mark: String, n: BigDecimal) = w.cardinal(if (mark.isEmpty()) n else n.negate())

        /** A number before what it counts. One has an ending there in many languages, which a voice knows for the digit: "1 Euro". */
        private fun count(n: BigDecimal) = if (n.scale() <= 0 && n == BigDecimal.ONE) "1" else w.cardinal(n)

        private fun plain(m: MatchResult): String? {
            val (mark, s) = m.destructured
            if (s.all { it.isDigit() }) return when {
                mark.isNotEmpty() && s.length < 7 -> sign(mark, s.toBigDecimal())
                s.length == 1 -> null
                else -> whole(s)
            }
            return number(s)?.let { sign(mark, it) } ?: s.split(Regex("\\D")).joinToString(if (point == '.' && s.all { it.isDigit() || it == '.' }) " ${w.point} " else ", ") { whole(it) }
        }

        private fun date(text: String, m: MatchResult, y: Int, mo: Int, d: Int): String? {
            val before = Regex("(\\p{L}+)\\s$").find(text.substring(0, m.range.first))?.groupValues?.get(1).orEmpty()
            val (year, month, day) = listOf(y, mo, d).map { m.groupValues[it].toInt() }
            val at = runCatching { LocalDate.of(year, month, day) }.getOrNull() ?: return null
            return "${(if (english || w.locale.language == "de") w.day(day, before) else null) ?: w.cardinal(day.toBigDecimal())} ${DateFormatSymbols.getInstance(w.locale).months[month - 1]} ${w.year(at.year)}"
        }

        private fun colons(m: MatchResult): String {
            val parts = m.value.removeSuffix(m.groupValues[1]).split(':'); val after = m.groupValues[1].trim()
            val clock = parts.size == 2 && parts[1].length == 2 && parts[0].toInt() < 24 && parts[1].toInt() < 60
            val hour = w.cardinal(parts[0].toBigDecimal())
            if (parts.size == 3 && after.isEmpty() && parts.drop(1).all { it.length == 2 && it.toInt() < 60 })
                listOf("h", "min", "s").zip(parts) { u, p -> w.unit(u, p.toBigDecimal())?.let { "${count(p.toBigDecimal())} $it" } }.let { l -> if (null !in l) return l.joinToString(" ") }
            if (clock && parts[1] == "00" && (after.isNotEmpty() || parts[0].toInt() in 1..12)) return "$hour $after".trim()
            // "Um sieben Uhr vierzig": the word stands between the two.
            if (clock && after == "Uhr") return "$hour $after ${w.cardinal(parts[1].toBigDecimal())}"
            return (listOf(hour) + parts.drop(1).map { if (it[0] == '0' && it.length > 1) digits(it) else w.cardinal(it.toBigDecimal()) } + after).filter { it.isNotEmpty() }.joinToString(" ")
        }

        private fun large(word: String) = word.isNotEmpty() && w.large.any { word.startsWith(it, ignoreCase = true) }

        private fun money(m: MatchResult): String? {
            val g = m.groupValues
            val before = g[1].isNotEmpty()
            val sign = if (before) g[1] else g[6]; val raw = if (before) g[2] else g[4]; val next = if (before) g[3] else g[5]
            val n = number(raw) ?: return null
            if (large(next)) return "${w.cardinal(n)} $next ${w.currency(sign, BigDecimal("1000000")) ?: return null}"
            // "5 for 3 $" is not five of them.
            if (!before && next.isNotEmpty()) return null
            // "One dollar fifty": with cents the word goes with the whole part.
            val full = if (n.scale() == 2) n.toBigInteger().toBigDecimal() else n
            val name = w.currency(sign, full) ?: return null
            val after = if (next.isEmpty()) "" else " $next"
            if (n.scale() != 2) return "${count(full)} $name$after"
            val cents = n.remainder(BigDecimal.ONE).unscaledValue().toInt()
            return "${count(full)} $name" + (if (cents == 0) "" else if (cents < 10) " " + digits("0$cents") else " " + w.cardinal(cents.toBigDecimal())) + after
        }

        private fun range(m: MatchResult): String? {
            val (a, b, unit) = m.destructured
            fun say(s: String) = if (s.all { it.isDigit() }) whole(s) else number(s)?.let(w::cardinal)
            val end = if (unit.isEmpty()) "" else " " + (number(b)?.let { w.unit(unit, it) } ?: return null)
            // A score also has a line between two numbers, and one that falls is no range.
            val between = w.to?.takeIf { number(a)?.let { x -> number(b)?.let { x < it } } == true } ?: "\u2013"
            return "${say(a) ?: return null} $between ${say(b) ?: return null}$end"
        }
    }

    // Characters for private use, which no answer holds.
    private const val OPEN = '\uE000'
    private const val SHUT = '\uF8FF'
}
