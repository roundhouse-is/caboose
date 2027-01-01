package app.caboose.folders

import app.caboose.calendar.Ical
import app.caboose.mail.MailData
import app.caboose.mail.MailText
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The event that a calendar mail is about. [start] is a day or a day with a time, as [FolderEntry.value], and [last] the last day of one over several days. */
data class Invite(val title: String, val start: String, val last: String = "", /** Its iCalendar UID, blank without the file. */ val uid: String = "", /** It does not take place. */ val off: Boolean = false, /** The day in its series that this one of it had, blank for all of them. */ val turn: String = "")

/**
 * Reads the day of an event from a calendar mail: from its iCalendar part, and without one from its subject, as Google writes it. The day the
 * mail was sent is never that of the event. Where both say nothing, the model reads the mail as any other. The iPhone app has the same rules,
 * and both read `invites.json`.
 */
object Invites {
    private val pass = Regex("^(?:(?:fwd?|wg|re|aw|antw|tr)\\s*:\\s*)+", RegexOption.IGNORE_CASE)
    private const val ON = "(?:updated |new )?invitation(?: from an unknown sender)?|(?:tentatively )?accepted|tentative|updated(?: event)?|notification|reminder|(?:aktualisierte |neue )?einladung(?: von einem unbekannten absender)?|(?:vorläufig |mit vorbehalt )?(?:zugesagt|angenommen)|mit vorbehalt|vorläufig|aktualisiert(?:er termin)?|benachrichtigung|erinnerung"
    private const val OFF = "cancell?ed(?: event)?|abgesagt(?:er termin|e veranstaltung)?|termin abgesagt|storniert"
    private const val NO = "declined|abgelehnt"
    private val head = Regex("^($ON|$OFF|$NO)(?: (?:with note|mit notiz|mit hinweis))?\\s*:\\s*(.+)$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val off = Regex(OFF, RegexOption.IGNORE_CASE)
    private val no = Regex(NO, RegexOption.IGNORE_CASE)
    private val clock = Regex("(?<![\\d.:])(\\d{1,2})(?:[.:]([0-5]\\d))?\\s*(am|pm|a\\.m\\.|p\\.m\\.|uhr|h)?(?![\\p{L}\\d:])", RegexOption.IGNORE_CASE)
    private val rangeSep = Regex("^\\s*(?:[-\\u2013]|to)\\s*$", RegexOption.IGNORE_CASE)
    private val lead = Regex("^(?:\\p{L}+\\.?,?\\s*)?$")

    /** The event of [m], or null when it is no calendar mail or neither its file nor its subject gives a day. */
    fun of(m: FolderMail, zone: ZoneId): Invite? {
        if (m.isPaper) return null
        val subject = MailText.header(m.subject).replace(pass, ""); val h = head.find(subject)
        // That somebody does not come says nothing of whether the event takes place.
        if (h != null && no.matches(h.groupValues[1])) return null
        val gone = h != null && off.matches(h.groupValues[1])
        val sent = Instant.ofEpochMilli(m.at)
        MailData.calendar(m.data)?.let { ics ->
            Ical.invite(ics, sent, zone)?.let { i -> return i.copy(title = i.title.ifBlank { h?.let { cut(it.groupValues[2]) } ?: subject }, off = i.off || gone).takeIf { it.title.isNotBlank() } }
        }
        if (h == null) return null
        val rest = h.groupValues[2]; val at = rest.lastIndexOf(" @ ").takeIf { it > 0 } ?: return null
        val (start, last) = span(rest.substring(at + 3), sent.atZone(zone).toLocalDate()) ?: return null
        val from = zoned(start, rest.substring(at + 3), zone)
        return Invite(rest.substring(0, at).trim(), from, last.takeIf { it > from.take(10) }.orEmpty(), off = gone)
    }
    /**
     * The time of [start] in the clock of [here], when [text], what stands after the @, names another one: Google writes the clock of the
     * organiser when it does not know that of the guest. Of a clock that the app does not know only the day stays.
     */
    private fun zoned(start: String, text: String, here: ZoneId): String {
        val at = runCatching { LocalDateTime.parse(start) }.getOrNull() ?: return start; val mark = zoneMark.find(text)?.groupValues?.get(1) ?: return start
        // Some letters stand for several clocks. On a phone that has one of them that one is meant.
        if (here.id in shared[mark].orEmpty()) return start
        val gmt = gmt.matchEntire(mark)?.destructured?.let { (s, h, m) -> (if (s == "-") -1 else 1) * (h.toInt() * 60 + (m.toIntOrNull() ?: 0)) }
        val far = gmt ?: zones[mark] ?: return if (listOf("zzzz", "vvvv").any { DateTimeFormatter.ofPattern(it, Locale.ENGLISH).format(at.atZone(here)) == mark }) start else start.take(10)
        val there = runCatching { ZoneOffset.ofTotalSeconds(far * 60) }.getOrNull() ?: return start.take(10)
        return at.atOffset(there).atZoneSameInstant(here).toLocalDateTime().toString()
    }
    private val zoneMark = Regex("^[^(]*\\(((?:GMT|UTC)[+-]\\d{1,2}(?::?\\d{2})?|[A-Z]{2,5}|[^()@]*\\bTime\\b[^()@]*)\\)")
    private val gmt = Regex("(?:GMT|UTC)([+-])(\\d{1,2})(?::?(\\d{2}))?")
    /** The zones whose clocks have letters that other countries use too. IST is India, Israel or Ireland, so elsewhere only its day stays. */
    private val shared = mapOf("IST" to setOf("Asia/Kolkata", "Asia/Calcutta", "Asia/Jerusalem", "Asia/Tel_Aviv", "Europe/Dublin"), "CST" to setOf("Asia/Shanghai", "Asia/Taipei", "Asia/Macau"), "PST" to setOf("Asia/Manila"), "BST" to setOf("Asia/Dhaka"))
    /** The minutes before UTC of the clocks by their letters. */
    private val zones = mapOf("GMT" to 0, "UTC" to 0, "WET" to 0, "WEST" to 60, "BST" to 60, "CET" to 60, "MEZ" to 60, "CEST" to 120, "MESZ" to 120, "EET" to 120, "EEST" to 180,
        "MSK" to 180, "SGT" to 480, "HKT" to 480, "JST" to 540, "KST" to 540, "AWST" to 480, "AEST" to 600, "AEDT" to 660, "NZST" to 720, "NZDT" to 780,
        "EST" to -300, "EDT" to -240, "CST" to -360, "CDT" to -300, "MST" to -420, "MDT" to -360, "PST" to -480, "PDT" to -420)

    private fun cut(s: String) = s.lastIndexOf(" @ ").let { if (it > 0) s.substring(0, it) else s }.trim()

    /** The start and the last day in what stands after the @, such as "Tue 9 Feb 2027 9pm - 10pm (CET)". */
    private fun span(whole: String, sent: LocalDate): Pair<String, String>? {
        val text = whole.substringBefore('(')
        val seen = FolderDates.find(text); val first = seen.firstOrNull()?.takeIf { !it.unsure && lead.matches(text.substring(0, it.at.first)) } ?: return null
        val day = day(first, sent) ?: return null
        val second = seen.getOrNull(1)?.takeIf { !it.unsure }?.let { s -> day(s, day) }
        val until = text.substring(first.at.last + 1, seen.getOrNull(1)?.at?.first ?: text.length); val hours = clock.findAll(until).toList()
        fun half(s: String) = s.lowercase().replace(".", "").takeIf { it == "am" || it == "pm" }
        val time = hours.firstOrNull()?.let { c ->
            val h = c.groupValues[1].toInt(); val min = c.groupValues[2].toIntOrNull() ?: 0; val mark = c.groupValues[3]
            // "9 - 10pm": the half of the day stands once; "11 - 12pm" starts in the morning and "11 - 12am" at night.
            val by = half(mark) ?: if (mark.isEmpty()) hours.getOrNull(1)?.let { next ->
                val nextHalf = half(next.groupValues[3]) ?: return@let null
                val nextH = next.groupValues[1].toInt(); val nextMin = next.groupValues[2].toIntOrNull() ?: 0
                if (h !in 1..12 || nextH !in 1..12 || !rangeSep.matches(until.substring(c.range.last + 1, next.range.first))) return@let null
                when {
                    nextH == 12 && h < 12 -> if (nextHalf == "pm") "am" else "pm"
                    h == 12 && nextH < 12 -> nextHalf
                    h < nextH || h == nextH && min < nextMin -> nextHalf
                    else -> null
                }
            } else null
            if (by == null && mark.isEmpty() && c.groupValues[2].isEmpty() || h > 23 || by != null && h !in 1..12) null
            else LocalTime.of(when (by) { "pm" -> h % 12 + 12; "am" -> h % 12; else -> h }, min)
        }
        // An evening that ends after midnight is one day.
        return "$day${time?.let { "T$it" }.orEmpty()}" to (second?.takeIf { it > day && (time == null || it > day.plusDays(1)) }?.toString().orEmpty())
    }

    /** Without a year it is the closest such day from a month before [near] on. A weekday that does not fit makes it no day. */
    private fun day(s: SeenDay, near: LocalDate): LocalDate? = (s.year?.let { listOf(it) } ?: listOf(near.year - 1, near.year, near.year + 1))
        .mapNotNull { y -> runCatching { LocalDate.of(y, s.month, s.day) }.getOrNull() }.firstOrNull { d -> (s.year != null || d > near.minusMonths(1)) && (s.weekday == null || s.weekday == d.dayOfWeek) }

    /** The entry of [i], from the mail [m]. A cancelled one says so and has no day. */
    private fun entry(m: FolderMail, i: Invite) = FolderEntry(folderId = m.folderId, kind = if (i.off) "event" else "appointment", label = LABEL, words = if (i.off) "Cancelled: ${i.title}" else i.title,
        value = if (i.off) "" else i.start, due = if (i.off) "" else i.last, quote = "", sourceId = m.id, at = m.at)
    const val LABEL = "invite"

    /**
     * [read], what a model read in the mail [m], with the event of that mail in front. What only says that event once more goes. Everything else
     * that the mail tells stays, also when it is about the same person.
     */
    fun join(m: FolderMail, read: List<FolderEntry>, zone: ZoneId): List<FolderEntry> {
        val i = of(m, zone) ?: return read; val sent = sent(m, zone)
        return listOf(entry(m, i)) + read.filterNot { again(it, i, sent) }.map { if (borrowed(it, sent)) dayless(it) else it }
    }
    private fun sent(m: FolderMail, zone: ZoneId) = Instant.ofEpochMilli(m.at).atZone(zone).toLocalDate()
    /** True when [e] says the title of [i] and nothing else, and has no day of its own beside that of the event and that on which the mail was [sent]. */
    private fun again(e: FolderEntry, i: Invite, sent: LocalDate): Boolean {
        fun words(s: String) = word.findAll(s.lowercase()).map { it.value.take(5) }.toSet()
        if (words(i.title).let { it.isEmpty() || it != words(e.words) }) return false
        val first = FolderCheck.date(i.start); val last = FolderCheck.date(i.last) ?: first
        fun then(v: String) = FolderCheck.date(v).let { d -> d == null || d == sent && d != first || first != null && d >= first && d <= last && (v.length <= 10 || v == i.start) }
        return when (e.kind) {
            "event" -> true
            "appointment", "deadline" -> then(e.value)
            "step" -> e.label == "visit" && then(e.due)
            else -> false
        }
    }
    private val word = Regex("[\\p{L}\\p{N}]{3,}|\\p{N}+")
    /** An appointment that got its day only from the mail that tells of it: no sentence of the mail gives that day. */
    private fun borrowed(e: FolderEntry, sent: LocalDate) = e.kind == "appointment" && e.doubt == FolderEntry.COMPARE && e.fix.isEmpty() && !e.confirmed && FolderCheck.date(e.value) == sent &&
        !FolderCheck.day(e.value.take(10), e.quote, sent, said = true)
    /** The words of [e] without the day that is not theirs. */
    private fun dayless(e: FolderEntry) = e.copy(kind = "event", value = "", due = "")

    /**
     * What a reading before this rule left wrong: the entries to add, and the ids of those that go. One goes only when an added one says the same.
     * What the person wrote, confirmed or took out stays.
     */
    fun late(mails: List<FolderMail>, entries: List<FolderEntry>, zone: ZoneId): Pair<List<FolderEntry>, List<Long>> {
        val add = ArrayList<FolderEntry>(); val drop = ArrayList<Long>()
        for (m in mails) {
            if (m.place != FolderMail.IN || m.readAt == 0L || m.why == FolderMail.UNREADABLE) continue
            val own = entries.filter { it.source == FolderEntry.MAIL && it.sourceId == m.id }
            if (own.any { it.label == LABEL }) continue
            val i = of(m, zone) ?: continue
            val sent = sent(m, zone); val twice = own.filter { again(it, i, sent) }
            if (twice.any { it.fix.isNotEmpty() || it.confirmed }) continue
            val wrong = own.filter { it !in twice && borrowed(it, sent) }
            add += entry(m, i); add += wrong.map { dayless(it).copy(id = 0) }; drop += (twice + wrong).map { it.id }
        }
        return add to drop
    }

    /** Whether the calendar mails [a] and [b] are about one event. Null when they do not say. */
    fun same(a: FolderMail, b: FolderMail, zone: ZoneId): Boolean? {
        val x = of(a, zone) ?: return null; val y = of(b, zone) ?: return null
        // A mail about one date of a series says nothing of its other dates.
        if (x.uid.isNotEmpty() && y.uid.isNotEmpty()) return x.uid == y.uid && (y.turn.isEmpty() || x.turn.ifEmpty { x.start.take(10) } == y.turn)
        fun plain(s: String) = s.filter(Char::isLetterOrDigit).lowercase()
        if (plain(x.title) != plain(y.title)) return false
        // Of two of the same name without a number only a change or a cancellation says that it is the other one.
        return if (y.off || x.start == y.start || changed.containsMatchIn(MailText.header(b.subject).replace(pass, ""))) true else null
    }
    private val changed = Regex("^(?:updated|aktualisiert)", RegexOption.IGNORE_CASE)
}
