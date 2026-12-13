package app.caboose.net

import java.util.Locale

/** A voice as a person reads it. [id] is what the server wants to hear, [language] a two letter code or empty when nobody says it. */
data class NamedVoice(val id: String, val name: String, val about: String, val language: String)

/**
 * Names for voices. A list of them often repeats the same words in every id, such as a version or the name of the model, and puts the
 * language and the sex in there too. What every voice shares says nothing about one of them, so it goes. Two voices never get one name:
 * their language or sex is added, and when that does not tell them apart each keeps its id.
 */
object VoiceNames {
    private class Part(val words: List<String>, val language: String = "", val region: String = "", val sex: String = "")

    private val codes = Locale.getISOLanguages().filter { it.length == 2 }.toSet()
    private val languages = codes.associateBy { Locale(it).getDisplayLanguage(Locale.ENGLISH).lowercase() }
    private val place = Regex("^([a-z]{2})-([A-Z]{2})-(.+)$")
    /** The scheme of Kokoro, a speech model many servers at home run: a letter for the language, one for the sex, then the name. */
    private val kokoro = Regex("^([abefhijpz])([fm])_(.+)$")
    private val kokoroIn = mapOf("a" to ("en" to "US"), "b" to ("en" to "GB"), "e" to ("es" to ""), "f" to ("fr" to ""), "h" to ("hi" to ""), "i" to ("it" to ""), "j" to ("ja" to ""), "p" to ("pt" to ""), "z" to ("zh" to ""))
    private val between = Regex("[\\s_:/-]+|(?<=[a-z])(?=[A-Z])")
    private val sexes = setOf("female", "male")
    private const val FEW = 4

    private fun words(id: String) = id.split(between).filter { it.isNotBlank() }
    /** "gb" is a country and no language, and speech lists use it for one. */
    private fun code(word: String) = word.lowercase().let { w -> if (w == "gb") "en" else w.takeIf { it in codes } ?: languages[w] }
    private fun said(code: String, region: String = "") = Locale(code, region).getDisplayName(Locale.ENGLISH)

    private fun parts(ids: List<String>): List<Part> {
        fun most(share: Double, has: (String) -> Boolean) = ids.size >= FEW && ids.count(has) >= ids.size * share
        // The scheme is so particular that it is also known from a few voices.
        if (most(0.8) { kokoro.matches(it) } || ids.all { kokoro.matches(it) }) return ids.map { id ->
            kokoro.find(id)?.destructured?.let { (l, s, rest) -> kokoroIn.getValue(l).let { (c, r) -> Part(words(rest), c, r, if (s == "f") "female" else "male") } } ?: Part(words(id))
        }
        if (most(0.5) { place.matches(it) }) return ids.map { id ->
            place.find(id)?.destructured?.let { (l, r, rest) -> Part(words(rest), l, r) } ?: Part(words(id))
        }
        val front = most(0.5) { id -> words(id).let { it.size > 1 && code(it.first()) != null } }
        val back = !front && most(0.5) { id -> words(id).let { it.size > 1 && code(it.last()) != null } }
        return ids.map { id ->
            val w = words(id)
            val c = if (w.size > 1) code(if (front) w.first() else if (back) w.last() else "") else null
            Part(if (c == null) w else if (front) w.drop(1) else w.dropLast(1), c.orEmpty())
        }
    }

    fun of(list: List<Voice>): List<NamedVoice> {
        val found = parts(list.map { it.id })
        val counts = found.flatMap { p -> p.words.map { it.lowercase() }.distinct() }.groupingBy { it }.eachCount()
        val shared = if (list.size < FEW) emptySet() else counts.filterValues { it >= list.size * 0.9 }.keys
        val sexed = list.size >= FEW && sexes.sumOf { counts[it] ?: 0 } >= list.size * 0.5
        val named = list.zip(found) { v, p ->
            val sex = p.sex.ifEmpty { if (sexed) p.words.firstOrNull { it.lowercase() in sexes }?.lowercase().orEmpty() else "" }
            val own = p.words.filter { w -> w.lowercase().let { it !in shared && !(sexed && it in sexes) } }
            val name = own.joinToString(" ").takeIf { n -> n.any(Char::isLetter) }?.replaceFirstChar { it.uppercase() } ?: v.id
            // What the server says about a voice comes before what its id seems to say.
            val told = v.about.split(", ").filter { it.isNotBlank() }
            val spoken = told.mapNotNull { code(it.substringBefore('-')) }
            val about = told.map { t -> if (t.length <= 3) code(t)?.let { said(it) } ?: t else t } +
                (if (spoken.isEmpty() && p.language.isNotEmpty()) listOf(said(p.language, p.region)) else emptyList()) + listOf(sex)
            NamedVoice(v.id, name, about.filter { it.isNotBlank() }.distinctBy { it.lowercase() }.joinToString(", ").replaceFirstChar { it.uppercase() }, spoken.firstOrNull() ?: p.language)
        }
        fun apart(all: List<NamedVoice>, other: (NamedVoice) -> String) =
            all.groupBy { it.name.lowercase() }.let { by -> all.map { if (by.getValue(it.name.lowercase()).size > 1) it.copy(name = other(it)) else it } }
        val once = apart(named) { if (it.about.isEmpty()) it.id else "${it.name}, ${it.about.replaceFirstChar { c -> c.lowercase() }.let { a -> if (it.language.isEmpty()) a else it.about }}" }
        val ids = apart(once) { it.id }
        // An id could still be the name of another voice.
        return if (ids.distinctBy { it.name.lowercase() }.size == ids.size) ids else list.zip(ids) { v, n -> n.copy(name = v.id) }
    }

    /** The voices in the order to show them: the one in use, then those that speak [language], each in the order of the server. */
    fun order(all: List<NamedVoice>, language: String, now: String): List<NamedVoice> =
        all.sortedBy { if (it.id == now) 0 else if (language.isNotEmpty() && it.language == language) 1 else 2 }

    fun find(all: List<NamedVoice>, words: String): List<NamedVoice> =
        words.trim().lowercase().split(Regex("\\s+")).let { w -> all.filter { v -> w.all { it in v.name.lowercase() || it in v.about.lowercase() || it in v.id.lowercase() } } }
}
