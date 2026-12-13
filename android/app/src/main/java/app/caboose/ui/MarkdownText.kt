package app.caboose.ui

/** The small, safe part of markdown that answers are shown in. No Compose here, so all of it can be tested. */
internal sealed interface Block {
    data class Code(val text: String) : Block
    data class Heading(val level: Int, val text: String) : Block
    data class Bullet(val marker: String, val text: String, val depth: Int = 0) : Block
    data class Quote(val text: String) : Block
    data object Rule : Block
    /** Every row has as many cells as [cols]. [end] holds the columns that line up on the right. */
    data class Table(val cols: List<String>, val rows: List<List<String>>, val end: Set<Int> = emptySet()) : Block
    data class Para(val text: String) : Block
}

private val HEADING = Regex("^#{1,6}\\s+")
private val BULLET = Regex("^\\s*[-*+]\\s+")
private val NUMBER = Regex("^\\s*(\\d+)[.)]\\s+")
private val RULE = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")
private val QUOTE = Regex("^\\s*>\\s?")
private val TABLE_LINE = Regex("^\\s*\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)*\\|?\\s*$")
private val PIPE = Regex("(?<!\\\\)\\|")
private val BREAK = Regex("<br\\s*/?>")
private val NUMERIC = Regex("^[-+~<>≈]?\\s?[$€£]?\\d[\\d.,: ]*\\s?(%|[a-zA-Z°/]{1,4})?$")
private const val MAX_DEPTH = 3

private fun cells(l: String): List<String> = l.trim().removePrefix("|").replace(Regex("(?<!\\\\)\\|$"), "").split(PIPE).map { it.replace("\\|", "|").replace(BREAK, "\n").trim() }

/** The table that starts at line [at], and the line after it. A row of dashes under the first line is what makes it one. */
private fun table(lines: List<String>, at: Int): Pair<Block.Table, Int>? {
    val line = lines.getOrNull(at + 1) ?: return null
    if ('|' !in lines[at] || '|' !in line || !TABLE_LINE.matches(line)) return null
    val cols = cells(lines[at])
    val marks = cells(line)
    if (cols.size != marks.size) return null
    val rows = lines.drop(at + 2).takeWhile { '|' in it && it.isNotBlank() }.map { l -> cells(l).let { c -> List(cols.size) { c.getOrElse(it) { "" } } } }
    val end = cols.indices.filter { i -> (marks[i].endsWith(":") && !marks[i].startsWith(":")) || (rows.isNotEmpty() && rows.all { it[i].isBlank() || NUMERIC.matches(it[i]) } && rows.any { it[i].isNotBlank() }) }.toSet()
    return Block.Table(cols, rows, end) to at + 2 + rows.size
}

internal fun parseBlocks(src: String): List<Block> {
    val out = mutableListOf<Block>()
    val lines = src.replace("\r", "").split("\n")
    var i = 0
    val para = StringBuilder()
    // The indents of the list items that are open, outermost first.
    val indents = ArrayDeque<Int>()
    fun flush() { if (para.isNotBlank()) out += Block.Para(para.toString().trim()); para.clear() }
    fun depth(l: String): Int {
        val at = l.takeWhile { it.isWhitespace() }.fold(0) { n, c -> n + if (c == '\t') 4 else 1 }
        while (indents.isNotEmpty() && indents.last() > at) indents.removeLast()
        if (indents.isEmpty() || at > indents.last() + 1) indents.addLast(at)
        return (indents.size - 1).coerceAtMost(MAX_DEPTH)
    }
    var afterItem = false
    while (i < lines.size) {
        val l = lines[i]
        val item = afterItem; afterItem = false
        val t = table(lines, i)
        if (t != null) { flush(); indents.clear(); out += t.first; i = t.second; continue }
        when {
            l.trimStart().startsWith("```") -> {
                flush(); val code = StringBuilder(); i++
                while (i < lines.size && !lines[i].trimStart().startsWith("```")) { code.appendLine(lines[i]); i++ }
                out += Block.Code(code.toString().trimEnd())
            }
            HEADING.containsMatchIn(l) -> { flush(); indents.clear(); out += Block.Heading(l.takeWhile { it == '#' }.length, l.trimStart('#').trim()) }
            // Before the list item: "* * *" is a line, not three items.
            RULE.matches(l) -> { flush(); indents.clear(); out += Block.Rule }
            BULLET.containsMatchIn(l) -> { flush(); out += Block.Bullet("•", l.replaceFirst(BULLET, ""), depth(l)); afterItem = true }
            NUMBER.containsMatchIn(l) -> { flush(); out += Block.Bullet(NUMBER.find(l)!!.groupValues[1] + ".", l.replaceFirst(NUMBER, ""), depth(l)); afterItem = true }
            QUOTE.containsMatchIn(l) -> {
                flush(); indents.clear(); val text = l.replaceFirst(QUOTE, "")
                val last = out.lastOrNull()
                if (last is Block.Quote && i > 0 && QUOTE.containsMatchIn(lines[i - 1])) out[out.lastIndex] = Block.Quote(last.text + "\n" + text) else out += Block.Quote(text)
            }
            l.isBlank() -> flush()
            // The rest of a list item that the model broke over two lines.
            item && l.startsWith("  ") -> { val b = out.last() as Block.Bullet; out[out.lastIndex] = b.copy(text = b.text + " " + l.trim()); afterItem = true }
            else -> { if (!l.startsWith("  ")) indents.clear(); if (para.isNotEmpty()) para.append('\n'); para.append(l) }
        }
        i++
    }
    flush()
    return out
}

/** A piece of a line in one style. [url] makes it a link. */
internal data class Run(val text: String, val bold: Boolean = false, val italic: Boolean = false, val code: Boolean = false, val url: String? = null)

private val LINK = Regex("\\[([^\\[\\]]+)]\\((https?://[^\\s()]*(?:\\([^\\s()]*\\)[^\\s()]*)*)(?:\\s+\"[^\"]*\")?\\)")
private val BARE = Regex("https?://[^\\s<>\"]+")
private const val SHOWN = 48

/** An address as it reads in a sentence: without the scheme, and cut when it is long. The whole one is shown before it opens. */
internal fun shownUrl(url: String): String = url.substringAfter("://").removePrefix("www.").trimEnd('/').let { if (it.length > SHOWN) it.take(SHOWN) + "…" else it }

/** Only http and https become links; every other target stays as the characters it was sent in. */
internal fun parseInline(s: String, base: Run = Run("")): List<Run> {
    val out = mutableListOf<Run>()
    val plain = StringBuilder()
    fun flush() { if (plain.isNotEmpty()) out += base.copy(text = plain.toString()); plain.clear() }
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '`') {
            val e = s.indexOf('`', i + 1)
            if (e > i + 1) { flush(); out += base.copy(text = s.substring(i + 1, e), code = true); i = e + 1; continue }
        }
        if (c == '*' && s.startsWith("**", i)) {
            val e = s.indexOf("**", i + 2)
            if (e > i + 2) { flush(); out += parseInline(s.substring(i + 2, e), base.copy(bold = true)); i = e + 2; continue }
        } else if (c == '*' && i + 1 < s.length && !s[i + 1].isWhitespace()) {
            val e = s.indexOf('*', i + 1)
            if (e > i + 1) { flush(); out += parseInline(s.substring(i + 1, e), base.copy(italic = true)); i = e + 1; continue }
        }
        if (c == '[' && base.url == null) {
            val m = LINK.matchAt(s, i)
            if (m != null) { flush(); out += parseInline(m.groupValues[1], base.copy(url = m.groupValues[2])); i = m.range.last + 1; continue }
        }
        if (c == 'h' && base.url == null && (i == 0 || !s[i - 1].isLetterOrDigit())) {
            val m = BARE.matchAt(s, i)
            if (m != null) {
                var u = m.value.substringBefore("**").trimEnd('.', ',', ';', ':', '!', '?', '*', '\'')
                while (u.endsWith(')') && u.count { it == ')' } > u.count { it == '(' }) u = u.dropLast(1).trimEnd('.', ',', ';', ':', '!', '?')
                if (u.length > "https://".length) { flush(); out += base.copy(text = shownUrl(u), url = u); i += u.length; continue }
            }
        }
        plain.append(c); i++
    }
    flush()
    return out
}
