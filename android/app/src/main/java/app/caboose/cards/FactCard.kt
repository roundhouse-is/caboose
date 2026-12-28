package app.caboose.cards

import app.caboose.contacts.ContactsRead
import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A number, a mail address or a postal address of a contact. [kind]: phone, mail or address. */
@Serializable data class FactValue(val kind: String, val text: String, val label: String = "")

/**
 * One row of a card. [start] and [end] are local, as "2026-12-29" or "2026-12-29T13:30". [kind]: event, entry, reminder, private,
 * contact or mail. [free]: it takes no time away, such as an event marked as free. [ref] is what a tap opens on this phone, with [folder] for
 * an entry of a folder. [health]: from a health folder, so the lock can still close it. [way]: a journey, which other entries can fall into.
 */
@Serializable data class FactRow(
    val text: String, val sub: String = "", val start: String = "", val end: String = "", val kind: String = "event",
    val free: Boolean = false, val ref: String = "", val folder: String = "", val health: Boolean = false, val values: List<FactValue> = emptyList(),
    val way: Boolean = false,
)

/**
 * What a tool found or made, for the card under the answer. It is saved with its step, see docs/design/answer-cards.md. [at]: when it
 * was looked up. [first] and [last]: the days that were read. [whole]: nothing in them is missing, so the free time can be worked out.
 * [more]: rows that were found and are not here. [due], [was], [had], [state] and [changedAt] belong to a reminder: its time, the time and
 * the words before a change, how it stands, and when the person last changed it on the card. A price watch has [state] and [changedAt] too.
 */
@Serializable data class FactCard(
    val kind: String, val at: Long = 0, val title: String = "", val sub: String = "", val first: String = "", val last: String = "",
    val whole: Boolean = false, val more: Int = 0, val rows: List<FactRow> = emptyList(), val ref: String = "",
    val state: String = "", val due: Long = 0, val was: Long = 0, val had: String = "", val changedAt: Long = 0,
) {
    companion object {
        const val REMINDER = "reminder"; const val DAY = "day"; const val BOOKING = "booking"; const val CONTACTS = "contacts"; const val PLACE = "place"; const val MAILS = "mails"; const val WATCH = "watch"
        const val SET = "set"; const val CHANGED = "changed"; const val OUT = "out"
    }
    /** What was looked up. The others show something that the answer made and that goes on. */
    val lookup get() = kind != REMINDER && kind != WATCH
}

/** The rules of the cards, without Android, so the iPhone has the same ones: the shared cases are in answer-cards.json. */
object FactCards {
    /** What the model reads at the end of a result that is drawn as a card. */
    const val NOTE = "The person sees these on a card under your answer and can open each one. Answer in one or two sentences with what was asked. Do not list them again and do not call ui_show for them."
    /** Rows before "Show all". */
    const val FEW = 5
    /** Rows that are saved. */
    const val MOST = 60
    /** Cards under one answer. */
    const val CARDS = 3
    const val PRIVATE = "An appointment"
    const val UNLOCK = "Private, unlock to see it"
    const val GONE = "This is not there any more."
    /** For an Undo that finds something else than its card left. */
    const val SINCE = "It was changed or removed since, so it stays as it is."
    const val PAST = "The earlier time is over, so the reminder stays as it is."
    private const val GAP_MIN = 30L

    private fun f(p: String) = DateTimeFormatter.ofPattern(p, Locale.ENGLISH)
    private val short = f("EEE d MMM"); private val shortYear = f("EEE d MMM yyyy"); private val bare = f("d MMM"); private val bareYear = f("d MMM yyyy"); private val said = f("EEEE d MMMM"); private val saidYear = f("EEEE d MMMM yyyy"); private val hours = f("HH:mm")

    private fun day(s: String): LocalDate? = runCatching { LocalDate.parse(s.take(10)) }.getOrNull()
    internal fun time(s: String): LocalTime? = if (s.length < 16) null else runCatching { LocalTime.parse(s.substring(11, 16)) }.getOrNull()
    internal fun point(s: String): LocalDateTime? = day(s)?.let { d -> time(s)?.let(d::atTime) }
    /** "18:00" */
    fun clock(t: java.time.temporal.TemporalAccessor): String = hours.format(t)
    /** "Tue 29 Dec", with the year when it is not that of [today]. */
    fun dayWords(d: LocalDate, today: LocalDate): String = (if (d.year == today.year) short else shortYear).format(d)

    // ---- free time ----

    /** Time between two entries of one day, shown after row [after]. */
    data class Free(val after: Int, val from: LocalDateTime, val to: LocalDateTime)

    /**
     * The free time between two entries. None when something was not read, when the look was on another day than [now], or when it is
     * over. An entry whose end nobody knows lasts until a later one that has an end is over, and a journey until a later journey is: a
     * call can be on the ferry.
     */
    fun free(c: FactCard, now: LocalDateTime, zone: ZoneId): List<Free> {
        if (c.kind != FactCard.DAY || !c.whole || c.more > 0 || Instant.ofEpochMilli(c.at).atZone(zone).toLocalDate() != now.toLocalDate()) return emptyList()
        val busy = c.rows.withIndex().filter { (_, r) -> !r.free && r.kind != "reminder" && time(r.start) != null }.sortedBy { it.value.start }
        val out = ArrayList<Free>(); var cover: LocalDateTime? = null; var before: IndexedValue<FactRow>? = null
        var open: LocalDateTime? = null; var away: LocalDateTime? = null
        for (x in busy) {
            val start = point(x.value.start) ?: continue; val end = point(x.value.end); val till = cover
            if (before != null && open == null && away?.toLocalDate() != start.toLocalDate() && till != null && till.toLocalDate() == start.toLocalDate() &&
                Duration.between(till, start).toMinutes() >= GAP_MIN && start > now) out += Free(before.index, till, start)
            cover = listOfNotNull(cover, end, start).max(); before = x
            if (end == null) { open = start; if (x.value.way) away = start }
            else { if (open != null && start > open) open = null; if (x.value.way && away != null && start > away) away = null }
        }
        return out
    }
    fun freeWords(x: Free) = "Free until ${clock(x.to)}"
    /** What goes above the text box when the person taps free time. */
    fun freeChip(x: Free, today: LocalDate) = "Free time ${dayWords(x.from.toLocalDate(), today)}, ${clock(x.from)} to ${clock(x.to)}"

    // ---- words of a row ----

    /** "09:00 to 10:30", "All day", or the day when the row ends on another one. */
    fun times(r: FactRow): String {
        val a = day(r.start) ?: return ""; val b = day(r.end) ?: a; val t = time(r.start); val u = time(r.end)
        return when {
            t == null -> if (b > a) "All day until ${dayWords(b, a)}" else "All day"
            u == null -> clock(t)
            b > a -> "${clock(t)} to ${dayWords(b, a)}, ${clock(u)}"
            else -> "${clock(t)} to ${clock(u)}"
        }
    }

    /** Who wrote a mail and on which day: "Harbour Ferries, Wed 23 Dec". */
    fun byline(r: FactRow, today: LocalDate): String = listOfNotNull(r.sub.ifBlank { null }, day(r.start)?.let { dayWords(it, today) }).joinToString(", ")
    /** The rows of a card in their order. Of many mails those that the answer [said] names come first, so that none of them is behind "Show all". */
    fun ordered(c: FactCard, said: String): List<FactRow> = if (c.kind != FactCard.MAILS || c.rows.size <= FEW + 1) c.rows else c.rows.sortedBy { !named(it, said) }

    /** The day of a row of [c], for the small head over the rows of a day in a card of several. It has its year when the card has two of them, or when it is not that of [today]. */
    fun dayHead(r: FactRow, c: FactCard, today: LocalDate): String = day(r.start)?.let { if (years(c)) shortYear.format(it) else dayWords(it, today) }.orEmpty()
    /** Whether the days of [c] are of more than one year. */
    private fun years(c: FactCard) = c.first.take(4) != c.last.take(4)
    /** From one day to another, with [plain] or, for the year, [full]: once at the end when both have the same, and none when it is that of [today]. */
    private fun span(a: LocalDate, b: LocalDate, today: LocalDate, plain: DateTimeFormatter, full: DateTimeFormatter): String {
        val end = (if (b.year == today.year && a.year == b.year) plain else full).format(b)
        return if (a == b) end else "${(if (a.year == b.year) plain else full).format(a)} to $end"
    }
    /** The button below the first rows. */
    fun moreWords(n: Int) = "Show $n more"

    /** An event that this chat took out of the calendar. [ref] is its number on this phone, blank for one of an account. */
    data class Gone(val ref: String, val title: String, val start: String)
    const val OUT = "Taken out"
    /** The list [c] with the events of [gone] marked: it was read before they went. */
    fun marked(c: FactCard, gone: List<Gone>): FactCard = if (c.kind != FactCard.DAY || gone.isEmpty()) c else c.copy(rows = c.rows.map { r ->
        val out = r.kind == "event" && gone.any { g -> if (g.ref.isNotEmpty() && r.ref.isNotEmpty()) g.ref == r.ref else g.title == r.text && g.start == r.start }
        if (out) r.copy(sub = OUT, free = true) else r
    })

    /** The row as the lock lets it be seen. A row that was saved as private stays so. */
    fun seen(r: FactRow, locked: Boolean): FactRow = if (r.kind == "private" || r.health && locked) r.copy(kind = "private", text = PRIVATE, sub = "", end = "", values = emptyList()) else r
    fun seen(c: FactCard, locked: Boolean): FactCard = c.copy(rows = c.rows.map { seen(it, locked) })

    private fun count(n: Int, one: String, many: String) = if (n == 1) "1 $one" else "$n $many"

    /** The line over the rows, which is also all of a folded card. */
    fun head(c: FactCard, now: LocalDateTime): String {
        val today = now.toLocalDate()
        return when (c.kind) {
            FactCard.DAY -> {
                val a = day(c.first) ?: today; val b = day(c.last) ?: a
                (if (a == b) dayWords(a, today) else span(a, b, today, bare, bareYear)) + ", " + count(c.rows.size + c.more, "entry", "entries")
            }
            FactCard.CONTACTS -> "Contacts, " + if (c.rows.size + c.more == 1) c.rows.first().text else "${c.rows.size + c.more} found"
            FactCard.PLACE -> "Place, ${c.title}"
            FactCard.MAILS -> "Mail, ${c.rows.size + c.more} found"
            FactCard.BOOKING -> "Booking, ${c.title}"
            FactCard.WATCH -> if (c.state == FactCard.OUT) "Not watching" else "Watching"
            else -> "Reminder"
        }
    }

    /** "As of Fri 25 Dec" for a card of an earlier day. Blank for one of today, and for those that show how things stand now. */
    fun asOf(c: FactCard, now: LocalDateTime, zone: ZoneId): String {
        if (!c.lookup || c.kind == FactCard.BOOKING || c.at <= 0) return ""
        val d = Instant.ofEpochMilli(c.at).atZone(zone).toLocalDate()
        return if (d == now.toLocalDate()) "" else "As of ${dayWords(d, now.toLocalDate())}"
    }

    /** "Tomorrow, 18:00". */
    fun dueWords(due: Long, now: LocalDateTime, zone: ZoneId): String {
        val t = Instant.ofEpochMilli(due).atZone(zone); val today = now.toLocalDate()
        val d = when (t.toLocalDate()) { today -> "Today"; today.plusDays(1) -> "Tomorrow"; else -> dayWords(t.toLocalDate(), today) }
        return "$d, ${clock(t)}"
    }

    // ---- the way back of a reminder ----

    /** True when a tap gives back how it was before: nothing for a new one, the earlier time or none for a changed one. [now] in milliseconds. */
    fun undoes(c: FactCard, now: Long): Boolean = c.state == FactCard.SET && c.changedAt == 0L || c.state == FactCard.CHANGED && (c.was == 0L || c.was > now)
    /** The word on the button. Where there is no way back it says what it does. */
    fun back(c: FactCard, now: Long): String = if (undoes(c, now)) "Undo" else "Take it out"

    // ---- folding and order ----

    private val apart = Regex("[^\\p{L}\\p{N}\\p{M}]+")
    private fun tokens(s: String) = apart.split(ContactsRead.normalize(s)).filter { w -> w.length >= 3 || w.any { it.code in 0x2E80..0x9FFF || it.code in 0xAC00..0xD7AF } }
    private fun digits(s: String) = s.filter(Char::isDigit)

    /** True when the answer [said] has the row, by its words, so in any language and with other endings. A private row only has its time. */
    fun named(r: FactRow, said: String): Boolean {
        val t = ContactsRead.normalize(said)
        if (r.kind == "private") return time(r.start)?.let { hours.format(it) in said || hours.format(it).removePrefix("0") in said } ?: false
        if (r.values.any { v -> v.kind == "phone" && digits(v.text).length >= 6 && digits(v.text) in digits(said) || v.kind == "mail" && v.text.lowercase() in said.lowercase() }) return true
        val whole = ContactsRead.normalize(r.text)
        if (whole.isEmpty()) return false
        if (whole in t) return true
        val l = tokens(r.text)
        return l.isNotEmpty() && l.count { it in t } * 3 >= l.size * 2
    }

    /** A time in an answer, and where it stands. */
    private class Clock(val from: Int, val to: Int, val at: LocalTime)
    /** "9:00", "9.30", "9 h 30", "1 pm", "9 Uhr", "at 9" and the same in Chinese and Japanese. What it does not know keeps a card open. */
    private val clocks = Regex("(?<![\\d:.,])(\\d{1,2})(?:(?:[:.]| ?h ?|[時时点點])(\\d{2})(?!\\d)(?: ?([ap])\\.?m\\b)?| ?([ap])\\.?m\\b| ?(?:uhr|h)\\b|[時时点點](?!半))|(?:\\bat|\\bum) (\\d{1,2})(?!\\d|[:.]\\d| ?(?:[ap]\\.?m|uhr|h)\\b)")
    private fun clocks(t: String): List<Clock> = clocks.findAll(t).mapNotNull { m ->
        val g = m.groupValues; val h = g[1].ifEmpty { g[5] }.toInt(); val min = g[2].ifEmpty { "0" }.toInt(); val half = g[3] + g[4]
        val hour = if (half.isEmpty()) h else if (h !in 1..12) return@mapNotNull null else h % 12 + if (half == "p") 12 else 0
        if (hour > 23 || min > 59) null else Clock(m.range.first, m.range.last + 1, LocalTime.of(hour, min))
    }.toList()

    /** Where the row is named in [t]. */
    private fun places(r: FactRow, t: String): List<IntRange> {
        val whole = ContactsRead.normalize(r.text); val w = if (whole.isNotEmpty() && whole in t) whole else tokens(r.text).filter { it in t }.maxByOrNull { it.length } ?: return emptyList()
        return generateSequence(t.indexOf(w)) { t.indexOf(w, it + 1) }.takeWhile { it >= 0 }.map { it until it + w.length }.toList()
    }

    /**
     * True when the answer has every row with its own time, so that the rows would only stand there twice. With a time that is missing,
     * wrong or not understood the card stays open, and so does one of several days where a date is missing. One row is never folded: its
     * buttons are the use of it.
     */
    fun folds(c: FactCard, said: String): Boolean {
        if (c.rows.size < 2 || c.more > 0 || !c.rows.all { named(it, said) }) return false
        val t = ContactsRead.normalize(said); val all = clocks(t); val timed = c.rows.filter { time(it.start) != null }
        if (timed.isEmpty() && c.kind != FactCard.DAY) return true
        val known = c.rows.flatMap { listOfNotNull(time(it.start), time(it.end)) }
        if (all.any { it.at !in known }) return false
        // The end in "9:00 to 10:30" says nothing about the row that is named after it.
        val starts = all.filterIndexed { i, x -> i == 0 || x.from - all[i - 1].to > 6 || c.rows.none { time(it.start) == all[i - 1].at && time(it.end) == x.at } }
        val dated = c.first == c.last || c.rows.all { r -> day(r.start)?.let { d -> Regex("(?<!\\d)0?${d.dayOfMonth}(?!\\d)").findAll(t).any { m -> all.none { m.range.first in it.from until it.to } } } == true }
        return dated && timed.all { r ->
            val own = time(r.start)
            if (r.kind == "private") starts.any { it.at == own }
            else places(r, t).any { p -> starts.lastOrNull { it.to <= p.first }?.at == own || starts.firstOrNull { it.from > p.last }?.at == own }
        }
    }

    /** A card and whether it is open. [id] is its step. */
    data class Placed(val id: String, val open: Boolean)
    /** What stands under an answer. [kind] weather is the forecast, which has its own card. */
    data class Drawn(val id: String, val kind: String, val card: FactCard? = null)

    private fun same(a: FactCard, b: FactCard): Boolean = a.kind == b.kind && when (a.kind) {
        FactCard.REMINDER, FactCard.BOOKING, FactCard.WATCH -> a.ref.isNotEmpty() && a.ref == b.ref && a.rows.map { it.start } == b.rows.map { it.start }
        FactCard.DAY -> a.first == b.first && a.last == b.last
        // A wider search that found all of an earlier one.
        FactCard.MAILS -> b.rows.map { it.ref }.containsAll(a.rows.map { it.ref })
        else -> a.title == b.title && a.rows.map { it.text } == b.rows.map { it.text }
    }

    /**
     * The cards of an answer in their order, at most [CARDS]. A later look at the same thing takes the place of the earlier one. The
     * weather, reminders and watches are always open. A lookup is open when it is the only kind and the answer does not list its rows.
     */
    fun arrange(all: List<Drawn>, said: String): List<Placed> {
        val once = all.filterIndexed { i, x -> x.card == null && all.drop(i + 1).none { it.kind == x.kind } || x.card != null && all.drop(i + 1).none { it.card != null && same(x.card, it.card) } }
        val first = once.filter { it.card?.lookup != true }.takeLast(CARDS)
        val rest = once.filter { it.card?.lookup == true }.takeLast(CARDS - first.size)
        val kinds = rest.map { it.kind }.distinct().size
        return once.filter { it in first || it in rest }.map { x -> Placed(x.id, x.card?.lookup != true || kinds == 1 && !folds(x.card, said)) }
    }

    // ---- outside the screen ----

    private fun value(v: FactValue) = v.text + if (v.label.isBlank()) "" else " (${v.label})"
    private fun line(r: FactRow, many: Boolean, year: Boolean = false): String {
        if (r.kind == "mail") return listOf(r.text, byline(r, LocalDate.of(1, 1, 1))).filter { it.isNotBlank() }.joinToString(", ")
        val d = if (many) day(r.start)?.let { (if (year) shortYear else short).format(it) + ", " }.orEmpty() else ""; val t = times(r)
        return d + (if (t.isEmpty()) "" else "$t: ") + (listOf(r.text, r.sub).filter { it.isNotBlank() } ).joinToString(", ") + if (r.values.isEmpty()) "" else ": " + r.values.joinToString(", ", transform = ::value)
    }

    /** The card as plain lines, for a copy, a share and a PDF. Every day has its year there, since they are read later. */
    fun lines(c: FactCard, now: LocalDateTime, zone: ZoneId): List<String> {
        val far = LocalDate.of(1, 1, 1).atStartOfDay()
        val d = Instant.ofEpochMilli(c.at).atZone(zone).toLocalDate()
        val old = if (c.lookup && c.at > 0 && d != now.toLocalDate()) listOf("As of ${shortYear.format(d)}") else emptyList()
        val l = when (c.kind) {
            FactCard.REMINDER -> listOf("Reminder, ${if (c.due > 0) dueWords(c.due, far, zone) else "without a time"}: ${c.title}" + if (c.state == FactCard.OUT) " (taken out)" else "")
            FactCard.WATCH -> listOf("${head(c, now)}: ${c.title}")
            FactCard.PLACE -> listOf(listOf(c.title, c.sub).filter { it.isNotBlank() }.joinToString(", "))
            FactCard.CONTACTS -> c.rows.map { line(it, false) }
            FactCard.BOOKING -> listOf(listOf(day(c.first)?.let { shortYear.format(it) }.orEmpty(), c.rows.firstOrNull()?.let { line(it, false) } ?: c.title).filter { it.isNotBlank() }.joinToString(", "))
            else -> listOf(head(c, far)) + c.rows.map { "- " + line(it, c.first != c.last, years(c)) } + if (c.more > 0) listOf("- And ${c.more} more") else emptyList()
        }
        return l + old
    }

    /** What reading aloud says after the answer: the rows of the open lookups, [FEW] at most, and how many more. */
    fun aloud(open: List<FactCard>): String {
        val lists = open.filter { it.kind == FactCard.DAY || it.kind == FactCard.CONTACTS || it.kind == FactCard.MAILS }
        val rows = lists.flatMap { c -> c.rows.map { r -> if (r.values.isNotEmpty()) r.text else line(r, c.first != c.last, years(c)) } }
        val left = (rows.size - FEW).coerceAtLeast(0) + lists.sumOf { it.more }
        return (rows.take(FEW) + if (left > 0) listOf("And $left more") else emptyList()).joinToString(" ") { it.trimEnd('.') + "." }
    }

    /** The one sentence of a screen reader before the rows. */
    fun sentence(c: FactCard, now: LocalDateTime, zone: ZoneId): String {
        val a = day(c.first); val b = day(c.last) ?: a
        val h = if (c.kind == FactCard.DAY && a != null && b != null) span(a, b, now.toLocalDate(), said, saidYear) + ", " + count(c.rows.size + c.more, "entry", "entries") else head(c, now)
        return h + asOf(c, now, zone).let { if (it.isEmpty()) "." else ". $it." }
    }

    /** Words a search in the chats finds the card by. A private row has none. */
    fun words(c: FactCard, locked: Boolean): String = (listOf(c.title, c.sub) + seen(c, locked).rows.filter { it.kind != "private" }.flatMap { r -> listOf(r.text, r.sub) + r.values.map { it.text } }).filter { it.isNotBlank() }.joinToString("\n")

    // ---- what the model hears later ----

    /** For the end of the newest message: what the person changed on the cards [l] of reminders and watches after [since]. Blank for nothing. */
    fun tail(l: List<FactCard>, since: Long, zone: ZoneId): String {
        val far = LocalDate.of(1, 1, 1).atStartOfDay()
        val now = l.filter { !it.lookup && it.changedAt > since }.distinctBy { it.kind to it.ref.ifEmpty { it.title } }
        if (now.isEmpty()) return ""
        return "\n\n[On the card in this chat the user changed: " + now.joinToString(" ") { c -> if (c.kind == FactCard.WATCH) "The watch \"${c.title}\" was taken back, nothing is watched for it." else "The reminder \"${c.title}\" " + if (c.state == FactCard.OUT) "was taken out and is not set." else if (c.due > 0) "is set for ${dueWords(c.due, far, zone)}." else "is set, without a time." } + "]"
    }
}
