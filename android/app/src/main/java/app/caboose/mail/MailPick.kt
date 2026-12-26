package app.caboose.mail

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** How far back the page to pick mails looks. The first five are its buttons; the others are where a look that found nothing goes on. */
enum class PickSpan(val label: String, val line: String) {
    DAY("1 day", "Last 24 hours"), THREE("3 days", "Last 3 days"), WEEK("7 days", "Last 7 days"), MONTH("Month", "Last month"), DATES("Dates", "Dates"),
    YEAR("Year", "Last year"), ALL("Any time", "Any time");

    companion object { val buttons = listOf(DAY, THREE, WEEK, MONTH, DATES) }
}

/** [from] and [to] are whole days, both included, for [PickSpan.DATES] alone. */
data class PickTime(val span: PickSpan = PickSpan.WEEK, val from: LocalDate? = null, val to: LocalDate? = null)

/** For whom mails are picked: what the page says above its button, and how many go at once. */
enum class PickFor(val line: String, val most: Int) {
    FOLDER("Your server reads what you add.", 20), BILLS("Your server looks for a bill in what you add.", 20),
    SHOPPING("Your server looks for an order in what you add.", 20), CHAT("Goes to your server with your message.", 10)
}

/** The rules of the page to pick mails, see docs/design/pick-mails.md. The cases for both phones are in `mail-pick.json`. */
object MailPick {
    /** So many rows are loaded at once. */
    const val STEP = 25
    private const val DAY_MS = 86_400_000L

    /** From when until before when a mail may have come, or null for any time. */
    fun range(t: PickTime, now: Long, zone: ZoneId): LongRange? {
        fun back(f: (LocalDateTime) -> LocalDateTime) = f(Instant.ofEpochMilli(now).atZone(zone).toLocalDateTime()).atZone(zone).toInstant().toEpochMilli()..Long.MAX_VALUE
        fun start(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
        return when (t.span) {
            PickSpan.DAY -> now - DAY_MS..Long.MAX_VALUE
            PickSpan.THREE -> now - 3 * DAY_MS..Long.MAX_VALUE
            PickSpan.WEEK -> now - 7 * DAY_MS..Long.MAX_VALUE
            PickSpan.MONTH -> back { it.minusMonths(1) }
            PickSpan.YEAR -> back { it.minusYears(1) }
            PickSpan.ALL -> null
            PickSpan.DATES -> { val a = t.from ?: return null; val b = t.to ?: a; start(minOf(a, b)) until start(maxOf(a, b).plusDays(1)) }
        }
    }

    private val splits = listOf("ä" to "ae", "ö" to "oe", "ü" to "ue", "ß" to "ss")

    /** The ways to write [word]: a mail may have "Mueller" for "Müller", and the other way round. */
    fun ways(word: String): List<String> {
        val w = java.text.Normalizer.normalize(word, java.text.Normalizer.Form.NFC).lowercase()
        return listOf(w, splits.fold(w) { s, (a, b) -> s.replace(a, b) }, splits.fold(w) { s, (a, b) -> s.replace(b, a) }).distinct()
    }
    fun words(typed: String): List<String> = typed.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.distinct()

    /**
     * What a mailbox is asked for: each of the [typed] words in the sender or the subject, or with [inside] anywhere in the mail. With [address] all
     * from and to exactly that one. A server knows whole days without a time zone, so it is asked for one more on each side, see [range]. With
     * [plain] only words that a server without UTF-8 understands.
     */
    fun criteria(typed: String, address: String, range: LongRange?, zone: ZoneId, inside: Boolean = false, plain: Boolean = false): String {
        fun or(l: List<String>) = l.reduce { a, b -> "OR ($a) ($b)" }
        val parts = ArrayList<String>()
        if (address.isNotEmpty()) ImapSearch.quote(address).let { parts += or(listOf("FROM $it", "TO $it")) }
        else for (w in words(typed)) {
            val ways = ways(w).let { l -> if (plain) l.filter { s -> s.all { it.code < 128 } }.ifEmpty { l } else l }
            parts += or(ways.flatMap { s -> ImapSearch.quote(s).let { q -> if (inside) listOf("TEXT $q") else listOfNotNull("FROM $q", "SUBJECT $q", "TO $q".takeIf { '@' in s }) } })
        }
        range?.let { r ->
            fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
            parts += "SINCE ${ImapSearch.date(day(r.first).minusDays(1).toString())}"
            if (r.last != Long.MAX_VALUE) parts += "BEFORE ${ImapSearch.date(day(r.last).plusDays(2).toString())}"
        }
        val all = parts.ifEmpty { listOf("ALL") }.joinToString(" ")
        return if (all.all { it.code < 128 }) all else "${ImapSearch.UTF8}$all"
    }
    /** True when a server without UTF-8 can be asked for the same with other letters. */
    fun hasPlain(typed: String) = words(typed).let { l -> l.isNotEmpty() && l.all { w -> ways(w).any { s -> s.all { it.code < 128 } } } }

    private fun fold(s: String) = java.text.Normalizer.normalize(splits.fold(s.lowercase().let { java.text.Normalizer.normalize(it, java.text.Normalizer.Form.NFC) }) { t, (a, b) -> t.replace(a, b) }, java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    /** True when each of the [typed] words is in the name, the address or the subject. For what is on the phone already. */
    fun fits(typed: String, name: String, address: String, subject: String): Boolean = fold("$name $address $subject").let { all -> words(typed).all { fold(it) in all } }

    data class Sender(val name: String, val address: String)
    /** The senders among [all] that fit what is being typed, each address once and the first of [all] first. */
    fun senders(typed: String, all: List<Sender>, most: Int = 5): List<Sender> =
        if (typed.isBlank()) emptyList() else all.filter { it.address.isNotBlank() && fits(typed, it.name, it.address, "") }.distinctBy { it.address.lowercase() }.take(most)

    /** The files that count: not a logo or another picture that stands in the text. */
    fun files(l: List<MailFile>): List<MailFile> = l.filter { !it.inline }

    // Words

    private val time = DateTimeFormatter.ofPattern("HH:mm")
    private val day = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val year = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    fun at(ms: Long, now: Long, zone: ZoneId): String {
        val t = Instant.ofEpochMilli(ms).atZone(zone); val d = t.toLocalDate(); val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return when { d == today -> t.format(time); d == today.minusDays(1) -> "Yesterday"; d.isBefore(today) && d.isAfter(today.minusMonths(11)) -> d.format(day); else -> d.format(year) }
    }
    /** A day that was picked, with its year. */
    fun on(d: LocalDate): String = d.format(DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH))
    /** The line for the time that is set, as the largest text has it. */
    fun line(t: PickTime): String = if (t.span != PickSpan.DATES || t.from == null) t.span.line else {
        val a = minOf(t.from, t.to ?: t.from); val b = maxOf(t.from, t.to ?: t.from)
        if (a == b) a.format(year) else if (a.year == b.year) "${a.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))} to ${b.format(year)}" else "${a.format(year)} to ${b.format(year)}"
    }

    fun mails(n: Int) = if (n == 1) "1 mail" else "$n mails"
    fun fileCount(n: Int) = if (n == 0) "" else if (n == 1) "1 file" else "$n files"
    fun button(n: Int) = "Add ${mails(n)}"
    fun added(n: Int) = "Added ${mails(n)}"
    fun notAdded(n: Int) = if (n == 1) "The mail was not added." else "The mails were not added."
    /** Said of the [n] that did not go in while others did. */
    fun left(n: Int) = "${mails(n)} ${if (n == 1) "was" else "were"} not added."
    fun size(bytes: Long): String = if (bytes >= 1_000_000) String.format(Locale.ENGLISH, "%.1f MB", bytes / 1_000_000.0) else "${maxOf(1, bytes / 1_000)} KB"
    fun full(most: Int) = "Up to $most mails at once."

    /** Each mail once, also when two mailboxes have it. */
    fun <T> once(l: List<Pair<PickRow, T>>): List<Pair<PickRow, T>> = l.distinctBy { (r, _) -> r.header.messageId.ifBlank { r.key } }

    /** Where a look that found nothing goes on, the nearest first. */
    fun wider(t: PickTime): List<PickSpan> = when (t.span) {
        PickSpan.DAY, PickSpan.THREE, PickSpan.WEEK -> listOf(PickSpan.MONTH, PickSpan.YEAR, PickSpan.ALL)
        PickSpan.MONTH -> listOf(PickSpan.YEAR, PickSpan.ALL)
        PickSpan.DATES, PickSpan.YEAR -> listOf(PickSpan.ALL)
        PickSpan.ALL -> emptyList()
    }
    /** The heading when nothing is there. [asked] when words or an address were looked for. */
    fun none(t: PickTime, asked: Boolean): String = when (t.span) {
        PickSpan.ALL -> if (asked) "No mail found" else "No mails here"
        PickSpan.DATES -> if (asked) "Not on these days" else "No mails on these days"
        else -> (if (asked) "Not in the l" else "No mails in the l") + t.span.line.drop(1)
    }
    /** What stands under [none]: the [count] mails in [next], or that there is none at all. */
    fun more(t: PickTime, next: PickSpan?, count: Int, inside: Boolean, asked: Boolean): String {
        val are = if (count == 1) "There is 1" else "There are $count"; val s = if (count == 1) "" else "s"
        return when {
            next == null || count == 0 -> if (!asked) "Your mailbox has no mails." else if (inside) "No mail has these words." else "No mail has this in its address, name or subject."
            next == PickSpan.ALL && t.span == PickSpan.DATES -> "$are mail$s on other days."
            next == PickSpan.ALL -> "$are older mail$s."
            else -> "$are mail$s in the l${next.line.drop(1)}."
        }
    }
    fun show(count: Int) = if (count == 1) "Show the mail" else "Show the $count mails"

    /** What was not searched. [inboxOnly] are the mailboxes that have no folder with all mails, of [boxes] in all. */
    fun reach(inboxOnly: List<String>, boxes: Int): String = when {
        inboxOnly.isEmpty() -> "Spam and Trash are not searched."
        inboxOnly.size == boxes -> "Only the Inbox was searched."
        else -> "In ${inboxOnly.joinToString(" and ")} only the Inbox was searched. Spam and Trash are not searched."
    }
    /** Said of the mails that are shown while another mailbox is missing. */
    fun from(shown: List<String>): String = if (shown.isEmpty()) "" else "These are the mails from ${if (shown.size < 2) shown[0] else shown.dropLast(1).joinToString(", ") + " and " + shown.last()}."
}
