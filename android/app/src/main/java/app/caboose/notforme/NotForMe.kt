package app.caboose.notforme

import java.text.Normalizer
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Places the person said were not for them, matched by identity: name with address or phone, or the site's host.
 * Pure, so both phones run the same rules from `not-for-me.json`. See docs/design/not-for-me.md.
 */
object NotForMe {
    /** One place by identity. [reason] only when the person said one. */
    data class Place(
        val name: String, val address: String = "", val host: String = "", val phone: String = "",
        val reason: String = "", val at: Long = 0L, val id: Long = 0L,
    )

    /** What is left of a list of search results, and the names of those left out. */
    data class Kept<T>(val kept: List<T>, val leftOut: List<String>)

    /** The rows a list of found places folds into: [shown] in order, then one last row for the [rest]. */
    data class Fold(val shown: List<Int>, val rest: List<Int>, val restLine: String)

    const val RADIUS_KM = 20.0
    const val TAIL_MAX = 20
    const val NOT_FOR_ME = "Not for me"
    const val LEFT_OUT = "Left out, not for you"
    const val SUGGEST_AGAIN = "Suggest again"
    const val UNDO = "Undo"
    const val PART = "Not suggested"
    const val PART_LINE = "Places and businesses you said were not for you. Answers and searches leave them out."

    private val titles = setOf("dr", "prof", "med", "dipl")

    /** Lower case, umlauts and accents spelled out, "str." as "strasse", punctuation as spaces. */
    fun flat(s: String): String {
        val spelled = s.lowercase(Locale.ROOT)
            .replace("ß", "ss").replace("ä", "ae").replace("ö", "oe").replace("ü", "ue")
        val plain = Normalizer.normalize(spelled, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        val words = plain.map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }
        return words.joinToString(" ") { w ->
            when {
                w == "str" -> "strasse"
                w.endsWith("str") && w.length > 3 -> w.dropLast(3) + "strasse"
                else -> w
            }
        }
    }

    /** The name without titles such as Dr or Prof. */
    fun name(s: String): String = flat(s).split(' ').filter { it.isNotEmpty() && it !in titles }.joinToString(" ")

    /** The street and number: the address up to its first comma. */
    fun street(s: String): String = flat(s.substringBefore(','))

    /** The host of a site or address, without www. */
    fun host(s: String): String {
        val t = s.trim().lowercase(Locale.ROOT)
        if (t.isEmpty()) return ""
        val noScheme = t.substringAfter("://", t)
        return noScheme.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':').removePrefix("www.").trimEnd('.')
    }

    /** The last nine digits, enough to match a number with or without its country code. Empty under six digits. */
    fun phone(s: String): String {
        val d = s.filter { it.isDigit() }
        return if (d.length < 6) "" else d.takeLast(9)
    }

    private fun within(hay: String, needle: String): Boolean =
        needle.isNotEmpty() && " $hay ".contains(" $needle ")

    private fun sameName(a: String, b: String): Boolean {
        val x = name(a); val y = name(b)
        if (x.isEmpty() || y.isEmpty()) return false
        if (x == y) return true
        val (short, long) = if (x.length <= y.length) x to y else y to x
        return short.split(' ').size >= 2 && within(long, short)
    }

    /** Two places are one: the same host, or the same name with the same street or number. */
    fun same(a: Place, b: Place): Boolean {
        val ha = host(a.host); val hb = host(b.host)
        if (ha.isNotEmpty() && ha == hb) return true
        if (!sameName(a.name, b.name)) return false
        val sa = street(a.address); val sb = street(b.address)
        if (sa.isNotEmpty() && sa == sb) return true
        val pa = phone(a.phone); val pb = phone(b.phone)
        return pa.isNotEmpty() && pa == pb
    }

    /** The first place of [list] that [p] is, or null. */
    fun find(p: Place, list: List<Place>): Place? = list.firstOrNull { same(p, it) }

    /** A search result is the place: its host, or its name in the title or snippet together with the street or number. */
    fun hitIs(title: String, url: String, snippet: String, p: Place): Boolean {
        val h = host(p.host)
        if (h.isNotEmpty() && host(url) == h) return true
        val n = name(p.name)
        if (n.isEmpty()) return false
        val text = flat("$title $snippet")
        if (!within(text, n)) return false
        val s = street(p.address)
        if (within(text, s)) return true
        val ph = phone(p.phone)
        return ph.isNotEmpty() && "$title $snippet".filter { it.isDigit() }.contains(ph)
    }

    /** Drops the search results that are a place of [list]. The one function at the search tool's result step. */
    fun <T> filter(hits: List<T>, list: List<Place>, title: (T) -> String, url: (T) -> String, snippet: (T) -> String): Kept<T> {
        if (list.isEmpty()) return Kept(hits, emptyList())
        val kept = ArrayList<T>(); val out = LinkedHashSet<String>()
        for (h in hits) {
            val p = list.firstOrNull { hitIs(title(h), url(h), snippet(h), it) }
            if (p == null) kept += h else out += p.name
        }
        return Kept(kept, out.toList())
    }

    /** A held chip is the place: its number, its street or its site. */
    fun chipIs(chip: String, p: Place): Boolean {
        val ph = phone(chip)
        if (ph.isNotEmpty() && ph == phone(p.phone)) return true
        val s = street(chip)
        if (s.isNotEmpty() && s == street(p.address)) return true
        val h = host(p.host)
        return h.isNotEmpty() && ' ' !in chip.trim() && host(chip) == h
    }

    /** Which of the turn's sources a held chip belongs to, by code: its site, or its words (two or more) in the title. Null when code cannot tell. */
    fun chipSource(chip: String, sources: List<Pair<String, String>>): Int? {
        val c = chip.trim()
        if (' ' !in c && '.' in c) sources.indexOfFirst { host(it.second) == host(c) }.takeIf { it >= 0 }?.let { return it }
        val f = flat(c)
        if (f.split(' ').size < 2) return null
        return sources.indexOfFirst { within(flat(it.first), f) }.takeIf { it >= 0 }
    }

    /** The name a source's title gives a place: the title up to its first " - ", " | " or " · ". */
    fun titleName(title: String): String {
        val t = title.trim()
        val cut = listOf(" - ", " | ", " · ", " – ").map { t.indexOf(it) }.filter { it >= 3 }.minOrNull() ?: return t
        return t.substring(0, cut).trim()
    }

    /** The source line's count of what was left out, or empty. */
    fun leftOutLine(n: Int): String = if (n <= 0) "" else "$n left out"

    /** One line for the tail of the newest user message, newest first, at most [TAIL_MAX]. Empty for an empty list. */
    fun tail(list: List<Place>): String {
        val newest = list.sortedByDescending { it.at }.take(TAIL_MAX).filter { it.name.isNotBlank() }
        if (newest.isEmpty()) return ""
        return "Not suggested, the person said not for them: " + newest.joinToString("; ") { p ->
            val a = p.address.trim()
            if (a.isEmpty()) p.name.trim() else "${p.name.trim()} ($a)"
        } + "."
    }

    /** The short note after it was said, with Undo beside it. */
    fun note(name: String): String = "${name.trim()} is not suggested again."

    /** The note after Suggest again, with Undo beside it. */
    fun againNote(name: String): String = "${name.trim()} can be suggested again."

    /** The small print of the sheet row. */
    fun sheetLine(name: String): String = "${name.trim()} is not suggested again"

    /** The receipt of the tool: what was noted, the place and the reason, one per line. */
    fun receipt(p: Place, again: Boolean): String {
        val head = if (again) "Suggested again" else "Not suggested again"
        val where = listOf(p.name, p.address).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
        return listOf(head, where, if (again) "" else p.reason.trim()).filter { it.isNotEmpty() }.joinToString("\n")
    }

    /** The Memory page part's heading. */
    fun partTitle(n: Int): String = "$PART · $n"

    /** The last quiet row of the doctors list for the places hidden as not for the person. */
    fun hiddenLine(n: Int): String = "$n not for you"

    /**
     * Found places past [radiusKm] or with no distance fold into one last row. [km] is the distance of each place in its shown order,
     * null when not known.
     */
    fun fold(km: List<Double?>, radiusKm: Double = RADIUS_KM): Fold {
        val shown = ArrayList<Int>(); val far = ArrayList<Int>(); val unknown = ArrayList<Int>()
        km.forEachIndexed { i, d ->
            when {
                d == null -> unknown += i
                d > radiusKm -> far += i
                else -> shown += i
            }
        }
        val rest = far + unknown
        val r = if (radiusKm % 1.0 == 0.0) radiusKm.toInt().toString() else String.format(Locale.ENGLISH, "%.1f", radiusKm)
        val line = when {
            rest.isEmpty() -> ""
            far.isEmpty() -> "${rest.size} more, distance not known"
            unknown.isEmpty() -> "${rest.size} more, farther than $r km"
            else -> "${rest.size} more, farther than $r km or distance not known"
        }
        return Fold(shown, rest.sortedBy { km[it] ?: Double.MAX_VALUE }, line)
    }

    /** The radius of the fold: 20 km, or the radius of a near-here search when that is wider. */
    fun radius(searchKm: Double?): Double = maxOf(RADIUS_KM, searchKm ?: 0.0)

    /** A distance as a folded row says it. */
    fun km(m: Double): String = String.format(Locale.ENGLISH, "%.1f km", m / 1000.0)

    /**
     * The one line under the facts of an opened doctor: the fields not found, whether anything was found against it, and the day it was read.
     * [missing] are field words in the card's order; [flagged] is true when a red flag shows.
     */
    fun notFoundLine(missing: List<String>, pages: Int, flagged: Boolean, read: LocalDate?): String {
        val parts = ArrayList<String>()
        if (missing.isNotEmpty()) parts += "Not found: ${missing.joinToString(", ")}."
        if (!flagged && pages > 0) parts += if (pages == 1) "Nothing found against it in 1 page." else "Nothing found against it in $pages pages."
        if (read != null) parts += "Read ${read.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))}."
        return parts.joinToString(" ")
    }

    /** The facts line of a folded row: the distance, then at most two known facts. A fact a red flag already says is left out. */
    fun foldedLine(distance: String, facts: List<String>, flag: String): String {
        val f = facts.map { it.trim() }.filter { it.isNotEmpty() && !it.equals(flag.trim(), ignoreCase = true) }.take(2)
        return (listOf(distance.trim()).filter { it.isNotEmpty() } + f).joinToString(" · ")
    }
}
