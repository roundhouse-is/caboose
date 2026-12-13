package app.caboose.mem

import app.caboose.ui.Block
import app.caboose.ui.LINK
import app.caboose.ui.Run
import app.caboose.ui.parseBlocks
import app.caboose.ui.parseInline

/** Makes the text of Mem readable. Mem cites memories by id, which says nothing to a person and little to a model. */
object MemText {
    /** How an address of Mem starts, and that of one memory. */
    private const val SCHEME = "nowledgemem://"
    const val MEMORY = SCHEME + "memory/"

    /** The id in an address of one memory. */
    fun memoryId(address: String) = address.removePrefix(MEMORY).substringBefore('?').substringBefore('#').trim('/')

    private val UUID = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
    private val HEX = Regex("[0-9a-fA-F]{6,40}")

    /** A short hex word can be a real one ("facade"), so it must look like an id or be the start of the one in the address. */
    private fun isId(label: String, address: String): Boolean {
        val l = label.trim(' ', '`', '*', '#', '.', '…')
        val last = address.trimEnd('/').substringAfterLast('/')
        return l.isEmpty() || UUID.matches(l) || HEX.matches(l) && (last.startsWith(l, true) || l.length >= 8 && l.any { it.isDigit() } && l.any { it.isLetter() }) ||
            address.startsWith(SCHEME) && l.equals(last, true) && l.any { it.isDigit() }
    }

    // Stands for a link that was taken out until what it leaves behind is gone too.
    private const val X = "\uE000"
    private const val S = "[ \\t]*"
    private val BARE = Regex("<?$SCHEME[^\\s<>()\\[\\]]+>?")
    private val MARKED = Regex("(\\*{1,2}|`)$S$X$S\\1")
    private val ROW = Regex("$X(?:$S(?:[,;/&|+]|and\\b)?$S$X)+")
    private val ALONE = Regex("$S(?:\\((?:see|refs?|sources?)?:?$S$X$S\\)|\\[$S$X$S])", RegexOption.IGNORE_CASE)
    private val AFTER = Regex("$S[,;]$S$X(?=$S(?:[,;.:)\\]]|$))", RegexOption.MULTILINE)
    private val BEFORE = Regex("(?<=[(\\[])$S$X$S[,;:]?$S")
    private val LISTED = Regex("(?<=:)$S$X$S[,;]")
    private val FIRST = Regex("^(\\s*(?:(?:[-*+]|\\d+[.)])\\s+|>\\s?)?)$X$S(?:[,;:]$S|[-\u2013\u2014]\\s+)?", RegexOption.MULTILINE)
    private val REST = Regex("$S$X")
    private val POINTER = Regex("^\\s*(?:(?:[-*+]|\\d+[.)])(?:\\s+|$)|>\\s?)?[*_]*(?:See(?: also)?|Refs?|Sources?)?[*_]*:?[*_]*[\\s.,;]*$", RegexOption.IGNORE_CASE)

    /** [text] without the links that only show an id, and without the brackets, commas and spaces they leave. A line that held nothing else goes too. */
    fun clean(text: String): String = text.replace(X, "").lines().mapNotNull { line ->
        // A table row keeps its bars, so its cells stay where they are.
        val marked = line.replace(LINK) { m -> if (isId(m.groupValues[1], m.groupValues[2])) X else m.value }
            .let { l -> BARE.replace(l) { m -> if (l.startsWith("](", m.range.first - 2)) m.value else X } }
        if (X !in marked) return@mapNotNull line
        val row = if (line.trimStart().startsWith("|")) Regex(ROW.pattern.replace("|+]", "+]")) else ROW
        val out = marked.replace(MARKED, X).replace(row, X).replace(ALONE, "").replace(AFTER, "").replace(BEFORE, "").replace(LISTED, "").replace(FIRST, "$1").replace(REST, "").trimEnd()
        out.takeUnless { POINTER.matches(it) }
    }.joinToString("\n")

    /** The same for the model: it cannot open a memory by its address, so a named one keeps its name only. */
    fun forModel(text: String): String = clean(text).replace(LINK) { m -> if (m.groupValues[2].startsWith(SCHEME)) m.groupValues[1] else m.value }

    // ---- the card ------------------------------------------------------------------------------

    const val LINES = 3
    private const val LONGEST = 90
    private val SENTENCE = Regex("^.*?[.!?](?=\\s|$)")
    private val REFERENCE = Regex("^[\\s\\-*>]*(See|Refs?|Sources?):", RegexOption.IGNORE_CASE)

    private fun words(r: List<Run>) = r.joinToString("") { it.text }.replace(Regex("\\s+"), " ").trim()

    /** The bold words an item starts with, else its first sentence. */
    private fun headline(md: String): String {
        val r = parseInline(md)
        val lead = r.takeWhile { it.bold }
        val rest = words(r.drop(lead.size))
        val named = lead.isNotEmpty() && (rest.isEmpty() || rest.first() in ":-\u2013\u2014.(" || words(lead).endsWith(":"))
        val t = if (named) words(lead) else words(r).let { SENTENCE.find(it)?.value ?: it }
        return cut(t.trim().trimEnd(':', '.', ' '), LONGEST)
    }

    /** What the card shows: the headline of each area Mem wrote about, in its order. The whole text is one tap away. */
    fun headlines(text: String, max: Int = LINES): List<String> {
        val source = MemParse.untitled(clean(text)).lines()
        // A line that only points at a memory says nothing here, where it cannot be opened.
        val all = parseBlocks(source.filterNot { REFERENCE.containsMatchIn(it) }.ifEmpty { source }.joinToString("\n"))
        fun of(l: List<String>) = l.map(::headline).filter { it.length > 2 }
        // Areas that are headings under a heading, with their details as lists.
        val group = all.zipWithNext().indexOfFirst { (a, b) -> a is Block.Heading && b is Block.Heading && b.level > a.level }
        val areas = if (group < 0) emptyList() else (all[group + 1] as Block.Heading).level.let { level ->
            all.drop(group + 1).takeWhile { it !is Block.Heading || it.level >= level }.filterIsInstance<Block.Heading>().filter { it.level == level }.map { it.text }
        }
        val heads = all.filterIsInstance<Block.Heading>().map { it.text }
        val items = all.filterIsInstance<Block.Bullet>().filter { it.depth == 0 }.map { it.text }
        val lines = all.filterIsInstance<Block.Para>().flatMap { it.text.lines() }
        val found = sequenceOf(if (areas.size > 1) areas else emptyList(), items, if (heads.size > 1) heads else emptyList(), lines).map(::of).firstOrNull { it.isNotEmpty() }
        return (found ?: (heads + items + lines).map(::headline).filter { it.isNotEmpty() }).take(max)
    }

    /** [s] with at most [max] characters, cut after a word. */
    fun cut(s: String, max: Int): String = fit(s) { it.length <= max }

    /** The most words of [s] that still [fits], with a mark where it was cut. A first word that is too long is returned whole. */
    fun fit(s: String, fits: (String) -> Boolean): String {
        if (fits(s)) return s
        val ends = s.indices.filter { s[it] == ' ' }
        fun at(i: Int) = s.take(ends[i]).trimEnd(' ', ',', ';', ':', '.', '-') + "…"
        var lo = 0; var hi = ends.size - 1; var best = -1
        while (lo <= hi) { val mid = (lo + hi) / 2; if (fits(at(mid))) { best = mid; lo = mid + 1 } else hi = mid - 1 }
        return if (best < 0) s else at(best)
    }
}
