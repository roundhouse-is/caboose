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
    private val numeric = Regex("(?<![\\d./-])(\\d{1,2})([./-])(\\d{1,2})\\2(\\d{4}|\\d{2})(?!\\d)")
    private val dayMonth = Regex("(?<![\\d./-])(\\d{1,2})\\.(\\d{1,2})\\.(?![\\d])")
    private val before = Regex("(\\p{L}+)\\.?,?\\s+(?:the |den |dem |le |el |il |de )?$", RegexOption.IGNORE_CASE)
    private val after = Regex("^\\s*\\((\\p{L}+)\\.?\\)")
    private val word = Regex("\\p{L}+")

    /** The month that [word] names, 1 to 12, in the same languages. */
    fun month(word: String): Int? = months[key(word)]

    fun find(text: String): List<SeenDay> {
        val out = ArrayList<SeenDay>()
        fun add(m: MatchResult, d: Int?, mo: Int?, y: Int?, unsure: Boolean = false) {
            if (d == null || mo == null || d !in 1..31 || mo !in 1..12 || out.any { it.at.first <= m.range.last && m.range.first <= it.at.last }) return
            val name = before.find(text.substring(maxOf(0, m.range.first - 30), m.range.first))?.groupValues?.get(1) ?: after.find(text.substring(m.range.last + 1))?.groupValues?.get(1)
            out += SeenDay(d, mo, y, name?.let { shortDays[key(it)] }?.let(DayOfWeek::of), unsure, m.range)
        }
        for (m in iso.findAll(text)) m.destructured.let { (y, mo, d) -> add(m, d.toInt(), mo.toInt(), y.toInt()) }
        for (m in numeric.findAll(text)) m.destructured.let { (a, sep, b, y) ->
            val x = a.toInt(); val z = b.toInt(); val year = y.toInt().let { if (it < 100) 2000 + it else it }
            // With a dot the day comes first. With a slash it depends on the country of the writer.
            if (sep == "." || x > 12) add(m, x, z, year) else if (z > 12) add(m, z, x, year) else add(m, x, z, year, unsure = x != z)
        }
        for (m in dayMonth.findAll(text)) m.destructured.let { (a, b) ->
            val x = a.toInt(); val z = b.toInt()
            add(m, x, z, null, unsure = x != z && x <= 12 && z <= 12)
        }
        for (m in dayFirst.findAll(text)) m.destructured.let { (d, mo, y) -> add(m, d.toInt(), months[key(mo)], y.toIntOrNull()) }
        for (m in monthFirst.findAll(text)) m.destructured.let { (mo, d, y) -> add(m, d.toInt(), months[key(mo)], y.toIntOrNull()) }
        return out.sortedBy { it.at.first }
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

    /** True when [text] already names a day, so that a line about an absence must not add its day again. */
    fun namesDay(text: String): Boolean = find(text).isNotEmpty() || weekdays(text).isNotEmpty()
}
