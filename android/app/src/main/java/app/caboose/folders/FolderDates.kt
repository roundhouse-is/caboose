package app.caboose.folders

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale

/** A day as it stands in a text. [unsure] when the two numbers could also be the other way round. */
data class SeenDay(val day: Int, val month: Int, val year: Int?, val weekday: DayOfWeek?, val unsure: Boolean, val at: IntRange) {
    fun names(d: LocalDate) = day == d.dayOfMonth && month == d.monthValue && (year == null || year == d.year)
}

/** Finds days in the sentences of mails, in the languages whose month names the phone knows. */
object FolderDates {
    private val locales = (listOf(Locale.getDefault()) + listOf("en", "de", "fr", "es", "it", "nl", "pt", "pl", "sv", "da", "nb", "fi", "cs").map(Locale::forLanguageTag)).distinct()
    private fun key(s: String) = s.lowercase().trimEnd('.')

    private val months: Map<String, Int> = names(listOf(TextStyle.FULL, TextStyle.FULL_STANDALONE, TextStyle.SHORT, TextStyle.SHORT_STANDALONE)) { s, l -> Month.entries.map { it.getDisplayName(s, l) to it.value } }
    private val days: Map<String, Int> = names(listOf(TextStyle.FULL, TextStyle.FULL_STANDALONE)) { s, l -> DayOfWeek.entries.map { it.getDisplayName(s, l) to it.value } }
    /** Short names are ordinary words in other languages, so they count only beside a day. */
    private val shortDays: Map<String, Int> = days + names(listOf(TextStyle.SHORT)) { s, l -> DayOfWeek.entries.map { it.getDisplayName(s, l) to it.value } }.filterKeys { it !in days }

    private fun names(styles: List<TextStyle>, all: (TextStyle, Locale) -> List<Pair<String, Int>>): Map<String, Int> {
        val out = LinkedHashMap<String, Int>()
        for (l in locales) for (s in styles) for ((n, v) in all(s, l)) if (n.length >= 2 && n.any { it.isLetter() } && n.none { it.isDigit() }) out.putIfAbsent(key(n), v)
        return out
    }

    private val iso = Regex("(?<!\\d)(\\d{4})-(\\d{2})-(\\d{2})(?!\\d)")
    private val dayFirst = Regex("(?<![\\d.,])(\\d{1,2})(?:st|nd|rd|th|er|\\.|º)?\\s+(?:of |de |d')?(\\p{L}{3,12})\\b\\.?,?(?:\\s+(?:de )?(\\d{4})(?!\\d))?")
    private val monthFirst = Regex("(?<!\\p{L})(\\p{L}{3,12})\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?(?![\\d:.,]?\\d)(?:,?\\s+(\\d{4})(?!\\d))?")
    private val monthFirstRange = Regex("(?<!\\p{L})((\\p{L}{3,12})\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?)\\s*(?:[-\\u2013]|to)\\s*((\\d{1,2})(?:st|nd|rd|th)?(?![\\d:.,]?\\d)(?!\\s*(?:am|pm|a\\.m|p\\.m|uhr|h\\b))(?:,?\\s+(\\d{4})(?!\\d))?)", RegexOption.IGNORE_CASE)
    private val numeric = Regex("(?<![\\d./-])(\\d{1,2})([./-])(\\d{1,2})\\2(\\d{4}|\\d{2})(?!\\d)")
    private val dayMonth = Regex("(?<![\\d./-])(\\d{1,2})\\.(\\d{1,2})\\.(?![\\d])")
    /** As airlines print it: "28DEC", "28DEC26" and "28-Dec-2026". */
    private val joined = Regex("(?<![\\p{L}\\d-])(\\d{1,2})(-?)(\\p{Lu}{3}|\\p{Lu}\\p{Ll}{2})(?:\\2(\\d{4}|\\d{2}))?(?![\\p{L}\\d])")
    private val before = Regex("(\\p{L}+)\\.?,?\\s+(?:the |den |dem |le |el |il |de )?$", RegexOption.IGNORE_CASE)
    private val after = Regex("^\\s*\\((\\p{L}+)\\.?\\)")
    private val word = Regex("\\p{L}+")

    /** Every name of a month in these languages with its number, for a rule that looks for them. A shorter one is an ordinary word too often. */
    val monthNames: Map<String, Int> get() = months.filterKeys { it.length >= 3 }
    /** The month that [word] names, 1 to 12, in the same languages. */
    fun month(word: String): Int? = months[key(word)]

    private val fullNumeric = Regex("(?<![\\d./-])(\\d{1,2})([./-])(\\d{1,2})\\2(\\d{4})(?!\\d)")
    /** 1 when a full date on the paper puts the day first, 2 when it puts the month first, 0 when the paper gives no order. */
    private fun order(paper: String): Int {
        var day = false; var month = false
        for (m in fullNumeric.findAll(paper)) {
            val a = m.groupValues[1].toInt(); val sep = m.groupValues[2]; val b = m.groupValues[3].toInt()
            if (sep == "." || a > 12) day = true else if (b > 12) month = true
        }
        return if (day && !month) 1 else if (month && !day) 2 else 0
    }

    fun find(text: String, paper: String = text): List<SeenDay> {
        val out = ArrayList<SeenDay>()
        val order = order(paper)
        fun overlaps(r: IntRange) = out.any { it.at.first <= r.last && r.first <= it.at.last }
        fun add(at: IntRange, d: Int?, mo: Int?, y: Int?, unsure: Boolean = false) {
            if (d == null || mo == null || d !in 1..31 || mo !in 1..12 || overlaps(at)) return
            val name = before.find(text.substring(maxOf(0, at.first - 30), at.first))?.groupValues?.get(1) ?: after.find(text.substring(at.last + 1))?.groupValues?.get(1)
            out += SeenDay(d, mo, y, name?.let(::key)?.takeIf { it !in SMALL }?.let { shortDays[it] }?.let(DayOfWeek::of), unsure, at)
        }
        fun add(m: MatchResult, d: Int?, mo: Int?, y: Int?, unsure: Boolean = false) = add(m.range, d, mo, y, unsure)
        for (m in iso.findAll(text)) m.destructured.let { (y, mo, d) -> add(m, d.toInt(), mo.toInt(), y.toInt()) }
        for (m in joined.findAll(text)) m.destructured.let { (d, _, mo, y) -> add(m, d.toInt(), month(mo), y.toIntOrNull()?.let { if (it < 100) 2000 + it else it }) }
        for (m in numeric.findAll(text)) m.destructured.let { (a, sep, b, y) ->
            val x = a.toInt(); val z = b.toInt(); val year = y.toInt().let { if (it < 100) 2000 + it else it }
            // With a dot the day comes first. With a slash it depends on the country of the writer.
            if (sep == "." || x > 12 || (z <= 12 && order == 1)) add(m, x, z, year)
            else if (z > 12 || order == 2) add(m, z, x, year)
            else add(m, x, z, year, unsure = x != z)
        }
        for (m in dayMonth.findAll(text)) m.destructured.let { (a, b) ->
            val x = a.toInt(); val z = b.toInt()
            // A dotted date is day then month, also on a paper whose full dates use month first. A full date elsewhere settles when both are <= 12.
            when (order) {
                1, 2 -> add(m, x, z, null)
                else -> add(m, x, z, null, unsure = x != z && x <= 12 && z <= 12)
            }
        }
        for (m in dayFirst.findAll(text)) m.destructured.let { (d, mo, y) -> add(m, d.toInt(), months[key(mo)], y.toIntOrNull()) }
        for (m in monthFirstRange.findAll(text)) {
            val g1 = m.groupValues[1]; val mo = months[key(m.groupValues[2])]; val d1 = m.groupValues[3].toIntOrNull()
            val g4 = m.groupValues[4]; val d2 = m.groupValues[5].toIntOrNull(); val y = m.groupValues[6].toIntOrNull()
            val r1 = m.range.first until m.range.first + g1.length
            val r2 = (m.range.last - g4.length + 1)..m.range.last
            if (mo != null && d1 != null && d2 != null && d1 in 1..31 && d2 in 1..31 && d1 < d2 && !overlaps(r1) && !overlaps(r2)) {
                add(r1, d1, mo, y)
                add(r2, d2, mo, y)
            }
        }
        for (m in monthFirst.findAll(text)) m.destructured.let { (mo, d, y) -> add(m, d.toInt(), months[key(mo)], y.toIntOrNull()) }
        return out.sortedBy { it.at.first }
    }

    /** A day that the folder fixed, or that Caboose has to ask for. */
    data class Fixed(val day: LocalDate?, val ask: Boolean)

    /**
     * A day in [text] that names no month, such as "the 5th" or "5.", filled from the [known] days of the folder: only when exactly one
     * known day that has not passed is that day of a month. With none or several, [Fixed.ask] is true and no day is given, so the person
     * is asked. A day that [text] already names with its month is the next such day, also without a year. [today] is the day it was said.
     */
    fun missingMonth(text: String, known: List<LocalDate>, today: LocalDate): Fixed {
        val named = find(text)
        // A day that stands with its month is not one to fill in.
        val bareList = if (named.isNotEmpty()) emptyList() else bare(text)
        if (bareList.isEmpty()) {
            val s = named.firstOrNull() ?: return Fixed(null, false)
            val d = when {
                s.year != null -> runCatching { LocalDate.of(s.year, s.month, s.day) }.getOrNull()
                else -> {
                    val since = today.minusMonths(1)
                    (today.year - 1..today.year + 1).mapNotNull { y -> runCatching { LocalDate.of(y, s.month, s.day) }.getOrNull() }.firstOrNull { it.isAfter(since) }
                }
            }
            return Fixed(d, false)
        }
        val fits = bareList.flatMap { d -> known.filter { it.dayOfMonth == d && !it.isBefore(today) } }.distinct()
        // Two days in one text are two days, also when the folder knows only one of them.
        return if (fits.size == 1 && bareList.distinct().size == 1) Fixed(fits.single(), false) else Fixed(null, true)
    }

    /**
     * The numbers in [text] that stand alone as a day of a month without its month, like "the 5th", "5." or "5e". A plain number is no
     * day, a list number at the start of a line is no day, and a number that [find] already named with its month or a time is left out.
     */
    fun bare(text: String): List<Int> {
        val spanned = find(text).map { it.at }
        return ordinal.findAll(text).mapNotNull { m ->
            if (spanned.any { it.first <= m.range.first && m.range.last <= it.last }) return@mapNotNull null
            val lineStart = text.lastIndexOf('\n', m.range.first - 1) + 1
            val listItem = text.substring(lineStart, m.range.first).isBlank() && m.value.endsWith(".") &&
                m.range.last + 1 < text.length && text[m.range.last + 1].isWhitespace()
            if (listItem) return@mapNotNull null
            m.groupValues[1].toIntOrNull()?.takeIf { it in 1..31 }
        }.toList()
    }
    private val ordinal = Regex("(?<![\\d.,:/])(\\d{1,2})(?:(?:st|nd|rd|th|er|e)\\.?|\\.)(?![\\d]|[.,:/]\\d)", RegexOption.IGNORE_CASE)

    /** The days that the folder knows, from what holds now: the days of its appointments and plans, soonest first. */
    fun known(state: FolderState): List<LocalDate> {
        val days = ArrayList<LocalDate>()
        for (e in state.timeline + state.plans) {
            if (!e.current || (e.kind != "appointment" && e.kind != Leg.KIND)) continue
            days += FolderCheck.date(e.value) ?: continue
        }
        return days.distinct().sorted()
    }

    /** Days that are named by how far off they are, in the same languages. The longer names hold the shorter ones, so they come first. */
    private val near = listOf(
        2 to "day after tomorrow|übermorgen|après-demain|pasado mañana|dopodomani|overmorgen|depois de amanhã|pojutrze|i ?övermorgon|i ?overmorgen|ylihuomenna|pozítří",
        1 to "tomorrow|morgen|demain|mañana|domani|amanhã|jutro|i ?morgon|huomenna|zítra",
        0 to "today|tonight|this (?:morning|afternoon|evening)|heute|aujourd.hui|hoy|oggi|vandaag|vanavond|hoje|dziś|dzisiaj|i ?dag|i aften|i kveld|ikväll|tänään|dnes",
    ).map { (n, w) -> n to Regex("(?<!\\p{L})(?:$w)(?!\\p{L})") }

    /** How many days off the days are that [text] names like "tomorrow". Two of them, as in "heute Morgen", say nothing for sure. */
    fun near(text: String): Set<Int> {
        var left = text.lowercase()
        return near.filter { (_, r) -> r.containsMatchIn(left).also { if (it) left = r.replace(left, " ") } }.map { it.first }.toSet()
    }

    /** The weekdays that [text] names in full, also without a date. */
    fun weekdays(text: String): Set<DayOfWeek> = word.findAll(text).mapNotNull { days[key(it.value)] }.map(DayOfWeek::of).toSet()

    /** The weekdays in a line of opening hours, also in short as "Mo-Fr". Short names that are small words of other languages, such as "to", do not count. */
    fun openDays(text: String): Set<DayOfWeek> = word.findAll(text).map { key(it.value) }.filter { it !in SMALL }.mapNotNull { shortDays[it] }.map(DayOfWeek::of).toSet()
    private val SMALL = setOf("to", "la", "ti", "ke", "su")

    /** True when [text] already names a day, so that a line about an absence must not add its day again. */
    fun namesDay(text: String): Boolean = find(text).isNotEmpty() || weekdays(text).isNotEmpty()
}
