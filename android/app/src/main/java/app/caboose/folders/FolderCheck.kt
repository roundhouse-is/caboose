package app.caboose.folders

import app.caboose.mail.MailText
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Holds what a model read against the sentence it names. No model is asked here. */
object FolderCheck {
    /**
     * Where [quote] stands in [text], whatever the spaces, line breaks, hyphens at the end of a line and kinds of quotation marks are, see
     * [plain]. The reading of a paper breaks lines where the page does, so a sentence that runs over two lines is found all the same.
     */
    fun find(text: String, quote: String): IntRange? {
        val q = plain(quote).first
        if (q.length < 3) return null
        val (t, at) = plain(text)
        val i = t.indexOf(q).takeIf { it >= 0 } ?: return null
        var end = at[i + q.length - 1]
        while (end + 1 < text.length && mark(text[end + 1])) end++
        return at[i]..end
    }

    /**
     * True when the words of [quote] stand in [text] in their order, but with other lines between them: the reading of the paper went across
     * its columns. Then the sentence is in the paper, and it is the reading that cannot show it whole.
     */
    fun scattered(text: String, quote: String): Boolean {
        val words = quote.split(Regex("\\s+")).map { plain(it).first }.filter { it.isNotEmpty() }
        if (words.size < 3 || find(text, quote) != null) return false
        val t = plain(text).first; var from = 0; var last = -1
        for (w in words) {
            val i = t.indexOf(w, from).takeIf { it >= 0 } ?: return false
            // Further than a few lines of the other column, it is no longer one sentence.
            if (last >= 0 && i - last > SPREAD) return false
            last = i + w.length; from = last
        }
        return true
    }
    private const val SPREAD = 400

    /**
     * [s] without what a reading of a page changes: spaces, line breaks and soft hyphens go, and so do hyphens and dashes, since a word broken
     * at the end of a line has one that the sentence has not. Curly and low quotation marks become straight ones, and ligatures letters. A
     * letter and the accents after it become one sign, as some programs write "ü" as two. With the place in [s] of each sign that is left.
     */
    internal fun plain(s: String): Pair<String, IntArray> {
        val out = StringBuilder(); val at = ArrayList<Int>(s.length)
        var next = 0
        while (next < s.length) {
            val i = next++; val c = s[i]
            if (c.isWhitespace() || c in DROP) continue
            while (next < s.length && !c.isSurrogate() && mark(s[next])) next++
            val n = if (c.code < 128 && next == i + 1) c.toString() else java.text.Normalizer.normalize(s.substring(i, next), java.text.Normalizer.Form.NFKC)
            for (x in n) { if (x.isWhitespace() || x in DROP) continue; out.append(QUOTES[x] ?: x); at += i }
        }
        return out.toString() to at.toIntArray()
    }
    private fun mark(c: Char) = c.code >= 0x300 && Character.getType(c) == Character.NON_SPACING_MARK.toInt()
    private const val DROP = "\u00AD-\u2010\u2011\u2012\u2013\u2014\u2015\u2212"
    private val QUOTES = mapOf('\u2018' to '\'', '\u2019' to '\'', '\u201A' to '\'', '\u201B' to '\'', '\u2032' to '\'', '\u00B4' to '\'', '`' to '\'',
        '\u201C' to '"', '\u201D' to '"', '\u201E' to '"', '\u201F' to '"', '\u00AB' to '"', '\u00BB' to '"', '\u2033' to '"')

    /** True when [number] stands in [text] sign by sign and is not a part of a longer one. */
    fun has(text: String, number: String): Boolean = number.isNotBlank() &&
        Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(number.trim()) + "(?![\\p{L}\\p{N}]|[-/.][\\p{L}\\p{N}])").containsMatchIn(text)

    /** [e] as it may be kept, with its doubt, or null when it may not be kept at all. [text] is all of its mail. [fixedDay] is a day already settled from the folder's known days. */
    fun of(e: FolderEntry, text: String, zone: ZoneId = ZoneId.systemDefault(), said: Boolean = e.said, fixedDay: LocalDate? = null): FolderEntry? {
        val at = find(text, e.quote) ?: return PassRows.quoted(e, text)?.let { of(it, text, zone, said, fixedDay) } ?: e.copy(doubt = FolderEntry.COMPARE)
        // A line that talks to the assistant says nothing about the matter, also in its other sentences.
        val line = text.substring(text.lastIndexOf('\n', at.first) + 1, text.indexOf('\n', at.last).let { if (it < 0) text.length else it })
        if (MailText.suspicious(line)) return null
        val sent = Instant.ofEpochMilli(e.at).atZone(zone).toLocalDate()
        if (e.kind == Leg.KIND) return PlanCheck.of(e, text, at, sent, said, fixedDay)
        val right = when (e.kind) {
            // A day that stands on the line of a table or above a session counts for it, when the person wrote the text.
            "deadline", "appointment" -> day(e.value, if (said) worth(text, e.quote) else e.quote, sent, said, fixedDay, text)
            "step" -> e.due.isEmpty() || day(e.due, if (said) worth(text, e.quote) else e.quote, sent, said, fixedDay, text)
            "number" -> has(e.quote, e.value)
            "person" -> e.quote.contains(e.value, ignoreCase = true)
            BillSubs.KIND -> if (e.label == "start" || e.label == "cancel_by") day(e.value, e.quote, sent, said, paper = text) else true
            BillJoin.KIND -> when {
                e.label in BillJoin.AMOUNTS || e.label == "paid" -> amount(e.value)?.let { v -> amounts(e.quote).any { it.compareTo(v) == 0 } } == true
                e.label in BillJoin.NUMBERS -> has(e.quote, e.value)
                e.label == "paid_day" || e.label == "due" -> day(e.value, e.quote, sent, said, paper = text)
                // The other fields of a paper, and the kind it says it is, see [BillPaper].
                else -> BillPaper.right(e, sent, said)
            }
            "money" -> amount(e.value)?.let { v -> amounts(e.quote).any { it.compareTo(v) == 0 } } == true
            else -> true
        }
        val digits = runs(e.quote)
        // A bill entry's value is checked by the bill's own rules, and its words are the state's, not the value's.
        return e.copy(doubt = if (right && (e.kind == BillJoin.KIND || runs(e.words).all { it in digits })) "" else FolderEntry.COMPARE)
    }

    private val run = Regex("\\d+")
    private fun runs(s: String) = run.findAll(s).map { it.value.trimStart('0') }.toSet()

    /** [said]: the person wrote it in a chat, on the day [sent]. Then "tomorrow" counts too, and a weekday does not on that same weekday. [fixedDay] is a day already settled from the folder's known days, never the model's month. */
    internal fun day(value: String, quote: String, sent: LocalDate, said: Boolean = false, fixedDay: LocalDate? = null, paper: String = quote): Boolean {
        val d = date(value) ?: return false
        if (fixedDay != null) return d == fixedDay && (time(value)?.let { clock(quote, it) } ?: true)
        val seen = FolderDates.find(quote, paper).filter { it.names(d) }
        val named = if (seen.isEmpty()) {
            // "Next Monday": the first one after the mail, and only when the sentence names no other day.
            val days = FolderDates.weekdays(quote); val near = if (said) FolderDates.near(quote).map { sent.plusDays(it.toLong()) } else emptyList()
            FolderDates.find(quote, paper).isEmpty() && (near.isEmpty() || near == listOf(d)) &&
                if (days.isEmpty()) near.isNotEmpty() else days == setOf(d.dayOfWeek) && d > sent && d <= sent.plusDays(if (said) 6 else 7)
        } else seen.none { it.unsure || (it.weekday != null && it.weekday != d.dayOfWeek) } &&
            // Without a year it is the one closest ahead.
            (seen.any { it.year != null } || d > sent.minusMonths(1) && d < sent.plusMonths(11))
        return named && (time(value)?.let { clock(quote, it) } ?: true)
    }

    /**
     * True when the sentence of [e], in the mail [text] of the person, picks its day out of [offers], the mails that they answer with the day each
     * was sent, the oldest first, and the time stands beside that day there. A sentence that could mean two days or two times picks none.
     */
    fun picked(e: FolderEntry, text: String, offers: List<Pair<String, LocalDate>>): Boolean {
        if (e.kind != "deadline" && e.kind != "appointment" && e.kind != "step" || find(text, e.quote) == null) return false
        val value = if (e.kind == "step") e.due else e.value; val d = date(value) ?: return false
        val bare = FolderDates.bare(e.quote); val week = FolderDates.weekdays(e.quote); val named = FolderDates.find(e.quote)
        val days = offers.flatMap { (o, sent) -> FolderDates.find(o).mapNotNull { offered(it, sent) } }.toSet()
        val meant = when {
            named.isNotEmpty() -> days.filter { x -> named.any { it.names(x) } }
            bare.isNotEmpty() -> days.filter { it.dayOfMonth == d.dayOfMonth && it.dayOfMonth in bare }
            else -> days.filter { it.dayOfWeek == d.dayOfWeek }
        }
        val digits = runs(e.quote) + offers.flatMap { runs(it.first) }
        if (meant.toSet() != setOf(d) || week.isNotEmpty() && d.dayOfWeek !in week || week.isEmpty() && bare.isEmpty() && named.isEmpty() || !runs(e.words).all { it in digits }) return false
        val t = time(value) ?: return true; if (clock(e.quote, t)) return true
        // The newest offer of that day counts, each line without its days, so that 27.10. is no time.
        val lines = offers.asReversed().firstNotNullOfOrNull { (o, sent) -> o.lines().mapNotNull { l -> FolderDates.find(l).takeIf { f -> f.any { offered(it, sent) == d } }?.fold(l) { x, s -> x.replaceRange(s.at, " ".repeat(s.at.count())) } }.ifEmpty { null } }.orEmpty()
        return lines.any { clock(it, t) } && lines.flatMap { l -> start.findAll(l).map { it.value.replace('.', ':').padStart(5, '0') } }.toSet().size < 2
    }
    /** The day that [s] of a mail of [sent] means. Without a year it is the one closest ahead. Null when the weekday beside it is another one. */
    private fun offered(s: SeenDay, sent: LocalDate): LocalDate? = (s.year?.let { listOf(it) } ?: listOf(sent.year, sent.year + 1)).mapNotNull { y -> runCatching { LocalDate.of(y, s.month, s.day) }.getOrNull() }
        .firstOrNull { s.year != null || it > sent.minusMonths(1) }?.takeIf { s.weekday == null || s.weekday == it.dayOfWeek }
    /** A time with its minutes, but the end of one as in 10:40-11:25. */
    private val start = Regex("(?<![\\d.:])(?<!\\d\\s?[-\u2013]\\s?)\\d{1,2}[.:]\\d{2}(?![\\d.:])")

    // Android takes a set that begins with a colon for a named class of letters.
    private val hour = Regex("(?<![\\d.,:])(\\d{1,2})(?:[.:h](\\d{2}))?(?![\\d:])\\s*(am|pm|a\\.m|p\\.m)?", RegexOption.IGNORE_CASE)
    private val rangeSep = Regex("^\\s*(?:[-\\u2013]|to)\\s*$", RegexOption.IGNORE_CASE)
    /** True when the time [t] stands in [quote], in one of the ways people write it. */
    internal fun clock(quote: String, t: LocalTime): Boolean {
        val matches = hour.findAll(quote).toList()
        return matches.indices.any { i ->
            val m = matches[i]
            val h = m.groupValues[1].toInt(); val min = m.groupValues[2].toIntOrNull() ?: 0
            var half = m.groupValues[3].lowercase().take(1)
            if (half.isEmpty() && h in 1..12 && i + 1 < matches.size) {
                val next = matches[i + 1]
                val nextHalf = next.groupValues[3].lowercase().take(1)
                val nextH = next.groupValues[1].toInt(); val nextMin = next.groupValues[2].toIntOrNull() ?: 0
                if (nextHalf in setOf("a", "p") && nextH in 1..12 && rangeSep.matches(quote.substring(m.range.last + 1, next.range.first))) {
                    half = when {
                        // "11 - 12pm" starts in the morning and "11 - 12am" at night.
                        nextH == 12 && h < 12 -> if (nextHalf == "p") "a" else "p"
                        h == 12 && nextH < 12 -> nextHalf
                        h < nextH || h == nextH && min < nextMin -> nextHalf
                        else -> ""
                    }
                }
            }
            val full = when (half) { "p" -> if (h < 12) h + 12 else h; "a" -> if (h == 12) 0 else h; else -> h }
            full == t.hour && min == t.minute
        }
    }

    /** The lines of [text] from [by] before to [by] after the place [at]. */
    internal fun around(text: String, at: IntRange, by: Int): String {
        var a = at.first; var b = at.last
        repeat(by + 1) { if (a > 0) a = text.lastIndexOf('\n', a - 1).coerceAtLeast(0); if (b < text.length) b = text.indexOf('\n', b + 1).let { if (it < 0) text.length else it } }
        return text.substring(a, b)
    }

    /**
     * [quote] with the line that names a day, if the quote names none itself: a timetable gives the day once and then each session of it
     * beside it or on its own line. Its own line comes first, then the lines above, until one names a day; a blank line ends it, and at
     * most [LIFT] lines are read.
     */
    fun worth(text: String, quote: String): String {
        fun names(line: String) = FolderDates.find(line).isNotEmpty() || FolderDates.bare(line).isNotEmpty() ||
            FolderDates.near(line).isNotEmpty() || FolderDates.weekdays(line).isNotEmpty()
        if (names(quote)) return quote
        val at = find(text, quote) ?: return quote
        val start = if (at.first == 0) 0 else text.lastIndexOf('\n', at.first - 1) + 1
        val ownEnd = text.indexOf('\n', at.last).let { if (it < 0) text.length else it }
        val own = text.substring(start, ownEnd)
        if (names(own)) return own
        var from = start
        repeat(LIFT) {
            if (from == 0) return quote
            // The line above, from the line break before it up to the one that ends it.
            val end = if (from > 0 && text[from - 1] == '\n') from - 1 else from
            val begin = text.lastIndexOf('\n', (end - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
            val line = text.substring(begin, end)
            if (line.isBlank()) return quote
            if (names(line)) return line + "\n" + quote
            from = begin
        }
        return quote
    }
    private const val LIFT = 4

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
