package app.caboose.folders

import app.caboose.mail.MailText
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Holds what a model read against the sentence it names. No model is asked here. */
object FolderCheck {
    /** Where [quote] stands in [text], whatever the spaces and line breaks between its words are. */
    fun find(text: String, quote: String): IntRange? {
        val words = quote.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.sumOf { it.length } < 3) return null
        return Regex(words.joinToString("\\s+") { Regex.escape(it) }).find(text)?.range
    }

    /** True when [number] stands in [text] sign by sign and is not a part of a longer one. */
    fun has(text: String, number: String): Boolean = number.isNotBlank() &&
        Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(number.trim()) + "(?![\\p{L}\\p{N}]|[-/.][\\p{L}\\p{N}])").containsMatchIn(text)

    /** [e] as it may be kept, with its doubt, or null when it may not be kept at all. [text] is all of its mail. */
    fun of(e: FolderEntry, text: String, zone: ZoneId = ZoneId.systemDefault(), said: Boolean = e.said): FolderEntry? {
        val at = find(text, e.quote) ?: return e.copy(doubt = FolderEntry.COMPARE)
        // A line that talks to the assistant says nothing about the matter, also in its other sentences.
        val line = text.substring(text.lastIndexOf('\n', at.first) + 1, text.indexOf('\n', at.last).let { if (it < 0) text.length else it })
        if (MailText.suspicious(line)) return null
        val sent = Instant.ofEpochMilli(e.at).atZone(zone).toLocalDate()
        if (e.kind == Leg.KIND) return PlanCheck.of(e, text, at, sent, said)
        val right = when (e.kind) {
            "deadline", "appointment" -> day(e.value, e.quote, sent, said)
            "step" -> e.due.isEmpty() || day(e.due, e.quote, sent, said)
            "number" -> has(e.quote, e.value)
            "person" -> e.quote.contains(e.value, ignoreCase = true)
            BillSubs.KIND -> if (e.label == "start" || e.label == "cancel_by") day(e.value, e.quote, sent, said) else true
            BillJoin.KIND -> when {
                e.label in BillJoin.AMOUNTS || e.label == "paid" -> amount(e.value)?.let { v -> amounts(e.quote).any { it.compareTo(v) == 0 } } == true
                e.label in BillJoin.NUMBERS -> has(e.quote, e.value)
                e.label == "paid_day" -> day(e.value, e.quote, sent, said)
                else -> e.quote.contains(e.value, ignoreCase = true)
            }
            "money" -> amount(e.value)?.let { v -> amounts(e.quote).any { it.compareTo(v) == 0 } } == true
            else -> true
        }
        val digits = runs(e.quote)
        return e.copy(doubt = if (right && runs(e.words).all { it in digits }) "" else FolderEntry.COMPARE)
    }

    private val run = Regex("\\d+")
    private fun runs(s: String) = run.findAll(s).map { it.value.trimStart('0') }.toSet()

    /** [said]: the person wrote it in a chat, on the day [sent]. Then "tomorrow" counts too, and a weekday does not on that same weekday. */
    internal fun day(value: String, quote: String, sent: LocalDate, said: Boolean = false): Boolean {
        val d = date(value) ?: return false
        val seen = FolderDates.find(quote).filter { it.names(d) }
        val named = if (seen.isEmpty()) {
            // "Next Monday": the first one after the mail, and only when the sentence names no other day.
            val days = FolderDates.weekdays(quote); val near = if (said) FolderDates.near(quote).map { sent.plusDays(it.toLong()) } else emptyList()
            FolderDates.find(quote).isEmpty() && (near.isEmpty() || near == listOf(d)) &&
                if (days.isEmpty()) near.isNotEmpty() else days == setOf(d.dayOfWeek) && d > sent && d <= sent.plusDays(if (said) 6 else 7)
        } else seen.none { it.unsure || (it.weekday != null && it.weekday != d.dayOfWeek) } &&
            // Without a year it is the one closest ahead.
            (seen.any { it.year != null } || d > sent.minusMonths(1) && d < sent.plusMonths(11))
        return named && (time(value)?.let { clock(quote, it) } ?: true)
    }

    // Android takes a set that begins with a colon for a named class of letters.
    private val hour = Regex("(?<![\\d.,:])(\\d{1,2})(?:[.:h](\\d{2}))?(?![\\d:])\\s*(am|pm|a\\.m|p\\.m)?", RegexOption.IGNORE_CASE)
    /** True when the time [t] stands in [quote], in one of the ways people write it. */
    internal fun clock(quote: String, t: LocalTime) = hour.findAll(quote).any { m ->
        val h = m.groupValues[1].toInt(); val half = m.groupValues[3].lowercase().take(1)
        val full = when (half) { "p" -> if (h < 12) h + 12 else h; "a" -> if (h == 12) 0 else h; else -> h }
        full == t.hour && (m.groupValues[2].toIntOrNull() ?: 0) == t.minute
    }

    /** The lines of [text] from [by] before to [by] after the place [at]. */
    internal fun around(text: String, at: IntRange, by: Int): String {
        var a = at.first; var b = at.last
        repeat(by + 1) { if (a > 0) a = text.lastIndexOf('\n', a - 1).coerceAtLeast(0); if (b < text.length) b = text.indexOf('\n', b + 1).let { if (it < 0) text.length else it } }
        return text.substring(a, b)
    }

    fun date(value: String): LocalDate? = runCatching { LocalDate.parse(value.take(10)) }.getOrNull()
    fun time(value: String): LocalTime? = value.substringAfter('T', "").ifEmpty { null }?.let { runCatching { LocalTime.parse(it) }.getOrNull() }

    private val money = Regex("\\d[\\d.,' ]*")
    fun amount(value: String): BigDecimal? = amounts(value).firstOrNull()
    /** Every amount in [text]. The last dot or comma parts the cents when one or two digits follow it. */
    fun amounts(text: String): List<BigDecimal> = money.findAll(text).mapNotNull { m ->
        val s = m.value.trimEnd('.', ',', '\'', ' '); val cut = s.indexOfLast { it == '.' || it == ',' }
        val cents = cut >= 0 && s.length - cut - 1 in 1..2
        val whole = (if (cents) s.substring(0, cut) else s).filter { it.isDigit() }
        (whole + if (cents) "." + s.substring(cut + 1) else "").toBigDecimalOrNull()
    }.toList()
}
