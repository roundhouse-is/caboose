package app.caboose.folders

import java.time.LocalDate

/**
 * Who comes into Your people from the contacts and from the birthdays of the calendar, see docs/design/your-people.md. Nobody comes in without a
 * tap of the person, and nobody twice. The cases are in people.json, which both apps are held to. Pure.
 */
object PeopleTake {
    /** Somebody with the [birth] that is known of them, as [People.Birth.value] has it, or blank. */
    data class Found(val name: String, val birth: String = "") {
        /** What is remembered of an offer that was turned down. */
        val key get() = "${People.words(name).joinToString(" ")}|${birth.takeLast(5)}"
    }

    private val ISO = Regex("(\\d{4}|-)-?(\\d{2})-?(\\d{2})(?:T.*)?")
    /** The birthday as a contact has it: 1987-12-29, --12-29, or with a year of long ago where the year is not known. Blank when it is no day. */
    fun birth(date: String, today: LocalDate): String {
        val (y, m, d) = ISO.matchEntire(date.trim())?.destructured ?: return ""
        return (if (y == "-") null else People.birth("$y-$m-$d", today)?.value) ?: "--$m-$d".takeIf { runCatching { LocalDate.of(2020, m.toInt(), d.toInt()) }.isSuccess && (y == "-" || y.toInt() < today.year - 100) }.orEmpty()
    }

    private const val DAY = "(?:birthday|b-?day|geburtstag|geb\\.?)"
    private val OF = listOf(Regex("(.+?)\\s*['\\u2019]s?\\s+(?:\\d+\\S*\\s+)?$DAY", RegexOption.IGNORE_CASE), Regex("(?:\\d+\\S*\\s+)?$DAY(?:\\s+(?:of|von))?\\s*[:\\u2013-]?\\s+(.+)", RegexOption.IGNORE_CASE), Regex("(.+?)\\s+(?:hat\\s+)?(?:\\d+\\S*\\s+)?$DAY", RegexOption.IGNORE_CASE))
    private val NOBODY = setOf("my", "mein", "meine", "dein", "alles", "our", "unser", "happy", "the", "der", "kids", "family", "familie")
    private val SMALL = setOf("de", "da", "di", "la", "van", "von", "der", "den", "bin", "al", "el")
    /** Names that end in s by themselves, so that "Sams Geburtstag" is of Sam and "Jonas Geburtstag" of Jonas. */
    private val WITH_S = Regex(".*(?:es|is|us|ss)|(?:jon|luk|luc|andre|thom|matthi|mathi|mati|tobi|nikl|nicol|nichol|eli|ili|sil|kost)as|hans|jens|lars|nils|mats", RegexOption.IGNORE_CASE)
    /** "Sommer, Lea" as an address book may have it is Lea Sommer. "Lea Sommer, MD" stays. */
    fun name(raw: String): String {
        val t = raw.trim().replace(Regex("\\s+"), " "); val (last, first) = t.split(',').map { it.trim() }.takeIf { l -> l.size == 2 && l.all { it.isNotEmpty() } } ?: return t
        val l = last.split(' '); val f = first.split(' ')
        return if (l.dropLast(1).all { it.lowercase() in SMALL } && f.size <= 3 && f.none { People.words(it).singleOrNull() in TITLES }) "$first $last" else t
    }
    private val TITLES = setOf("dr", "prof", "md", "phd", "msc", "mba", "ma", "jr", "sr", "ii", "iii")
    /** Whose birthday a yearly event is by its [title], or null when it is none or names nobody. */
    fun whose(title: String): String? {
        val t = title.trim { !it.isLetterOrDigit() }.replace(Regex("\\s+"), " ")
        for ((i, r) in OF.withIndex()) {
            var name = r.matchEntire(t)?.groupValues?.get(1)?.trim { !it.isLetterOrDigit() && it != '.' } ?: continue
            if (i == 2 && t.endsWith("geburtstag", true) && !t.contains(" hat ", true) && name.endsWith("s") && !WITH_S.matches(name.substringAfterLast(' '))) name = name.dropLast(1)
            name = name(name); val l = name.split(' ')
            return name.takeIf { l.size <= 4 && People.words(l[0]).firstOrNull() !in NOBODY && l.all { w -> w.first().isUpperCase() || w in SMALL } }
        }
        return null
    }

    /** Those of [l] that tell something new: somebody who is not in [book], or their birthday where the page has none. Each once, in their order. */
    fun fresh(l: List<Found>, book: People.Book): List<Found> = l.filter { it.name.isNotBlank() }.distinctBy { People.words(it.name) to it.birth.takeLast(5) }.filter { f -> val p = book.has(f.name, f.birth); p == null || p.birthday == null && f.birth.isNotEmpty() }

    /** What to write for each of [l], in groups as [PeopleWork.saveAll] takes them. */
    fun entries(l: List<Found>, book: People.Book): List<List<FolderEntry>> = fresh(l, book).map { f ->
        val p = book.has(f.name, f.birth); fun day(about: Long) = FolderEntry(kind = People.DATE, label = People.BIRTHDAY, value = f.birth, about = about, quote = "")
        if (p != null) listOf(day(p.id)) else listOfNotNull(FolderEntry(kind = People.PERSON, value = f.name.trim(), quote = ""), if (f.birth.isEmpty()) null else day(PeopleWork.FIRST))
    }

    /** "Added Ada Lindner", or "Added Ada Lindner and 2 more". */
    fun said(l: List<Found>): String = "Added ${l.first().name}" + if (l.size > 1) " and ${l.size - 1} more" else ""
}
