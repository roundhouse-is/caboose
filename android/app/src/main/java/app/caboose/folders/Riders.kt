package app.caboose.folders

import java.text.Normalizer
import java.util.Locale

/**
 * Who travels, as a pass or a mail prints it: "MUELLER/ANNA MRS", "Anna/Mueller" and "Anna Müller" are one person, shown once and as people
 * write a name. Two people with one surname stay two. The iPhone app has the same rules, and both read flight-card.json.
 */
object Riders {
    private val titles = setOf("mr", "mrs", "ms", "miss", "mstr", "dr", "herr", "frau", "inf", "infant", "chd", "child")
    /** A title that a pass prints right behind the given name. MS is not one of them: Adams ends with it too. */
    private val glued = Regex("(?<=\\p{L}{3})(MRS|MSTR|MISS|MR|INF|CHD)$")
    private val letters = Regex("\\p{L}+")
    private val folds = listOf("ß" to "ss", "ø" to "o", "æ" to "a", "œ" to "o", "đ" to "d", "ł" to "l")

    private fun shouted(s: String) = s.none(Char::isLowerCase) && s.any(Char::isUpperCase)
    private fun cased(s: String) = letters.replace(s) { m -> m.value.take(1) + m.value.drop(1).lowercase(Locale.ROOT) }

    /** [s] as people write it: with a slash in capitals the surname stands first. */
    fun shown(s: String): String {
        val t = s.trim(); val cut = t.indexOf('/')
        if (!shouted(t)) return if (cut < 0) t else t.split('/').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
        if (cut < 0) return if (t.contains(' ')) cased(t) else t
        var given = t.substring(cut + 1).split(' ', '/').filter { it.isNotEmpty() }
        while (given.size > 1 && given.last().trimEnd('.').lowercase() in titles) given = given.dropLast(1)
        if (given.isNotEmpty()) given = given.dropLast(1) + glued.replace(given.last(), "")
        return cased((given + t.substring(0, cut).trim()).filter { it.isNotEmpty() }.joinToString(" "))
    }

    /** The words of a name without its title, its accents and the ways to write an umlaut. */
    private fun words(s: String): Set<String> {
        var t = shown(s).lowercase(Locale.ROOT); for ((a, b) in folds) t = t.replace(a, b)
        t = Normalizer.normalize(t, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace("ae", "a").replace("oe", "o").replace("ue", "u")
        return letters.findAll(t).map { it.value }.filter { it.length > 1 && it !in titles }.toSet()
    }

    /** True when [a] and [b] name one person: the same words in any order, or one of them leaves out a further given name. */
    fun same(a: String, b: String): Boolean {
        val x = words(a); val y = words(b); if (x.isEmpty() || y.isEmpty()) return a.isNotBlank() && Leg.plain(a) == Leg.plain(b)
        return x == y || minOf(x.size, y.size) > 1 && (x.containsAll(y) || y.containsAll(x))
    }

    /** True when [printed] is the name that the code of a pass has as [coded], which is cut off after 20 signs when it is [cut]. */
    internal fun coded(printed: String, coded: String, cut: Boolean): Boolean {
        if (same(printed, coded)) return true
        val y = words(coded).toList(); val x = words(printed)
        return cut && y.isNotEmpty() && x.size > 1 && y.all { w -> x.any { it.startsWith(w) } }
    }

    /** How surely the parts of a name are in their order. */
    private fun rank(s: String) = if ('/' !in s) 0 else if (shouted(s)) 1 else 2

    /** [l] with each person once. Two seats on one way are two places, so they stay. */
    fun once(l: List<Rider>): List<Rider> = l.fold(ArrayList<Rider>()) { out, r ->
        val i = if (r.name.isBlank()) -1 else out.indexOfFirst { same(it.name, r.name) && (it.seat.isEmpty() || r.seat.isEmpty() || it.seat == r.seat) }
        out.apply { if (i < 0) add(r) else this[i] = Rider(if (rank(r.name) < rank(this[i].name)) r.name else this[i].name, this[i].seat.ifEmpty { r.seat }) }
    }.map { if (it.name.isEmpty()) it else it.copy(name = shown(it.name)) }

    /** The names in [l], each person once. */
    fun names(l: List<String>): List<String> = once(l.map { Rider(it.trim()) }.filter { it.name.isNotEmpty() }).map { it.name }

    private val small = setOf("am", "an", "der", "die", "den", "im", "in", "ob", "und", "and", "of", "on", "upon", "de", "del", "di", "da", "do", "du", "la", "le", "les", "sur", "aan")
    /** The name of a town or station, which a pass prints in capitals, as a map writes it. */
    fun town(s: String): String = if (!shouted(s) || s.count(Char::isLetter) < 4) s else {
        val first = letters.find(s)?.range?.first
        letters.replace(s) { m -> val w = m.value.lowercase(Locale.ROOT); if (m.value.length == 3 && Zones.airport(m.value).isNotEmpty()) m.value else if (m.range.first != first && w in small) w else m.value.take(1) + w.drop(1) }
    }
}
