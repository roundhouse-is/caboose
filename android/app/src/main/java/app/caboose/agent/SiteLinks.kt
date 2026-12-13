package app.caboose.agent

import java.text.Normalizer

/**
 * Which links of a page the model gets. A page has a hundred or more, and the one that leads on is seldom among the first: it is in the menu,
 * or far down. So the ones that share words with what is looked for come first.
 */
internal object SiteLinks {
    private const val MOST = 24
    private val marks = Regex("\\p{Mn}+")
    private val between = Regex("[^\\p{L}\\p{N}]+")
    private fun fold(s: String) = marks.replace(Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD), "")
    fun words(s: String): List<String> = between.split(fold(s)).filter { it.length >= 3 || it.any { c -> c.code > 0x2e80 } }.distinct()

    /** The start of a long word counts half, since words grow at their end: "opening" and "open", "Wettervorhersage" and "Wetter". */
    private fun score(l: HtmlText.Link, words: List<String>): Int {
        if (words.isEmpty()) return 0
        val t = fold(l.label + " " + runCatching { java.net.URLDecoder.decode(l.url.substringAfter("://").substringAfter('/', ""), "UTF-8") }.getOrDefault(""))
        return words.sumOf { w -> (if (w in t) 2 else if (w.length > 6 && w.take(6) in t) 1 else 0).toInt() }
    }

    /** Only links that fit [words]. */
    fun fitting(all: List<HtmlText.Link>, words: List<String>, room: Int, most: Int = 8) = within(all.map { it to score(it, words) }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }, room, most)
    /** Those that fit first, then the others in the order of the page. */
    fun best(all: List<HtmlText.Link>, words: List<String>, room: Int, most: Int = MOST) = within(all.sortedByDescending { score(it, words) }, room, most)

    private fun within(l: List<HtmlText.Link>, room: Int, most: Int): List<HtmlText.Link> {
        var left = room
        return l.distinctBy { it.url }.take(most).takeWhile { left -= line(it).length; left >= 0 }
    }
    fun line(l: HtmlText.Link) = "\n- ${l.label}: ${l.url}"
    fun text(l: List<HtmlText.Link>, head: String) = if (l.isEmpty()) "" else "\n\n$head" + l.joinToString("", transform = ::line)
}
