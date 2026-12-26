package app.caboose.ui

import app.caboose.agent.Addresses

/** The small, safe part of markdown that answers are shown in. No Compose here, so all of it can be tested. */
internal sealed interface Block {
    /** [lang] is what stands after the fence. */
    data class Code(val text: String, val lang: String = "") : Block
    data class Heading(val level: Int, val text: String) : Block
    /** [ticked] is null for an item that has no box. */
    data class Bullet(val marker: String, val text: String, val depth: Int = 0, val ticked: Boolean? = null) : Block {
        /** The mark where only letters can be shown. */
        val mark get() = when (ticked) { null -> marker; true -> "[x]"; false -> "[ ]" }
    }
    data class Quote(val text: String) : Block
    data object Rule : Block
    /** Every row has as many cells as [cols]. [end] holds the columns that line up on the right. */
    data class Table(val cols: List<String>, val rows: List<List<String>>, val end: Set<Int> = emptySet()) : Block
    data class Para(val text: String) : Block
    /** A picture on a line of its own. Nothing here loads it. */
    data class Picture(val alt: String, val src: String) : Block
    /** The text of a footnote. */
    data class Note(val mark: String, val text: String) : Block
}

private val HEADING = Regex("^#{1,6}\\s+")
private val BULLET = Regex("^\\s*[-*+]\\s+")
private val NUMBER = Regex("^\\s*(\\d+)[.)]\\s+")
private val RULE = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")
private val QUOTE = Regex("^\\s*>\\s?")
private val TABLE_LINE = Regex("^\\s*\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)*\\|?\\s*$")
private val PIPE = Regex("(?<!\\\\)\\|")
private val BREAK = Regex("<br\\s*/?>")
private const val MONEY = "(?:[$€£¥₹]|(?<!\\p{L})(?:EUR|USD|GBP|CHF|JPY|CNY|INR|SEK|NOK|DKK|PLN|CZK|HUF|CAD|AUD)(?!\\p{L}))"
/** Money stands before or after, and the space beside it may be one that does not break. One short word may come first, as in "from €89". */
private val NUMERIC = Regex("^(?:\\p{L}{1,6}\\.?[\\s\u00A0\u202F](?=.*$MONEY))?[-\u2212+~<>≈]?[\\s\u00A0\u202F]?(?:$MONEY[\\s\u00A0\u202F]?)?\\d[\\d.,: \u00A0\u202F]*(%|[$€£¥₹]|[a-zA-Z°/]{1,4})?$")
private val ANY_MONEY = Regex(MONEY)
/** What stands for no value: nothing, a dash or n/a. */
private val NONE = Regex("^(?:[-\u2010-\u2015\u2212]*|n/a|n\\.a\\.?)$", RegexOption.IGNORE_CASE)
private const val MAX_DEPTH = 3
private val BOX = Regex("^\\[([ xX])]\\s+(?=\\S)")
private val PICTURE = Regex("^\\s*!\\[([^\\]]*)]\\(\\s*<?([^\\s<>]+?)>?(?:\\s+(?:\"[^\"]*\"|'[^']*'))?\\s*\\)\\s*$")
private val NOTE = Regex("^\\[\\^([^\\]\\s]{1,20})]:\\s*(.*)$")
private val NOTE_MARK = Regex("\\[\\^([^\\]\\s]{1,20})]")
private const val RAISED = "\u2070\u00B9\u00B2\u00B3\u2074\u2075\u2076\u2077\u2078\u2079"
/** The mark of a footnote: raised digits, or its name in brackets. */
internal fun noteMark(name: String): String = if (name.all { it in '0'..'9' }) name.map { RAISED[it - '0'] }.joinToString("") else "[$name]"

private fun item(marker: String, text: String, depth: Int): Block.Bullet {
    val box = BOX.find(text) ?: return Block.Bullet(marker, text, depth)
    return Block.Bullet(marker, text.substring(box.range.last + 1), depth, box.groupValues[1] != " ")
}

private fun cells(l: String): List<String> = l.trim().removePrefix("|").replace(Regex("(?<!\\\\)\\|$"), "").split(PIPE).map { it.replace("\\|", "|").replace(BREAK, "\n").trim() }

/** The columns that hold only numbers, which line up on the right. A dash or n/a says nothing about its column. */
internal fun numeric(rows: List<List<String>>): Set<Int> = (0 until (rows.firstOrNull()?.size ?: 0)).filter { i ->
    rows.map { plain(it[i]).trim() }.filterNot(NONE::matches).let { l -> l.isNotEmpty() && l.all(NUMERIC::matches) }
}.toSet()
internal fun money(s: String) = ANY_MONEY.containsMatchIn(plain(s))

/** The table that starts at line [at], and the line after it. A row of dashes under the first line is what makes it one. */
private fun table(lines: List<String>, at: Int): Pair<Block.Table, Int>? {
    val line = lines.getOrNull(at + 1) ?: return null
    if ('|' !in lines[at] || '|' !in line || !TABLE_LINE.matches(line)) return null
    val cols = cells(lines[at])
    val marks = cells(line)
    if (cols.size != marks.size) return null
    val rows = lines.drop(at + 2).takeWhile { '|' in it && it.isNotBlank() }.map { l -> cells(l).let { c -> List(cols.size) { c.getOrElse(it) { "" } } } }
    val end = cols.indices.filter { i -> (marks[i].endsWith(":") && !marks[i].startsWith(":")) }.toSet() + numeric(rows)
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
            CodeMarks.fence(l) != null -> {
                val open = CodeMarks.fence(l)!!
                flush(); val lang = l.trim().trimStart(open[0]).trim(); val code = StringBuilder(); i++
                while (i < lines.size && lines[i].let { n -> !CodeMarks.closes(open, n, n.length - n.trimStart().length) }) { code.appendLine(lines[i]); i++ }
                out += Block.Code(code.toString().trimEnd(), lang)
            }
            HEADING.containsMatchIn(l) -> { flush(); indents.clear(); out += Block.Heading(l.takeWhile { it == '#' }.length, l.trimStart('#').trim()) }
            // Before the list item: "* * *" is a line, not three items.
            RULE.matches(l) -> { flush(); indents.clear(); out += Block.Rule }
            BULLET.containsMatchIn(l) -> { flush(); out += item("•", l.replaceFirst(BULLET, ""), depth(l)); afterItem = true }
            NUMBER.containsMatchIn(l) -> { flush(); out += item(NUMBER.find(l)!!.groupValues[1] + ".", l.replaceFirst(NUMBER, ""), depth(l)); afterItem = true }
            QUOTE.containsMatchIn(l) -> {
                flush(); indents.clear(); val text = l.replaceFirst(QUOTE, "")
                val last = out.lastOrNull()
                if (last is Block.Quote && i > 0 && QUOTE.containsMatchIn(lines[i - 1])) out[out.lastIndex] = Block.Quote(last.text + "\n" + text) else out += Block.Quote(text)
            }
            PICTURE.matches(l) -> { flush(); PICTURE.matchEntire(l)!!.let { out += Block.Picture(it.groupValues[1].trim(), it.groupValues[2]) } }
            NOTE.matches(l) -> { flush(); indents.clear(); NOTE.matchEntire(l)!!.let { out += Block.Note(noteMark(it.groupValues[1]), it.groupValues[2]) } }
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

/** `[label](address "title")`. A label may hold one pair of brackets, but no link of its own. */
internal val LINK = Regex("\\[([^\\[\\]]*(?:\\[[^\\[\\]]*](?!\\()[^\\[\\]]*)*)]\\(\\s*(<[^<>\\n]*>|[^\\s()<>]*(?:\\([^\\s()]*\\)[^\\s()]*)*)(?:\\s+(?:\"[^\"]*\"|'[^']*'))?\\s*\\)")
private val WEB = Regex("https?://\\S*")
private const val SHOWN = 48

/** An address as it reads in a sentence: without the scheme, and cut when it is long. The whole one is shown before it opens. */
internal fun shownUrl(url: String): String = url.substringAfter("://").removePrefix("www.").trimEnd('/').let { if (it.length > SHOWN) it.take(SHOWN) + "…" else it }

/** Where text is code, for the screen and for the check of the addresses in an answer: in code nothing is a link, so both must see the same. */
internal object CodeMarks {
    const val FENCE = 3
    /** The code is still open at the end of the text. */
    const val OPEN = -1
    private const val NONE = 0
    /** Longer code in a line is none. Nothing waits longer for its end. */
    private const val MOST = 2_000

    /** Where the same marks as at [i] end. */
    fun run(s: String, i: Int): Int { var e = i; while (e < s.length && s[e] == s[i]) e++; return e }
    /** The marks that make the lines after [line] code, or null. */
    fun fence(line: String): String? = line.trimStart().let { l -> if (l.isNotEmpty() && l[0] in "`~" && run(l, 0) >= FENCE) l.substring(0, run(l, 0)) else null }
    /** Whether the line that has its first sign at [i] ends the code that [open] began. */
    fun closes(open: String, s: String, i: Int) = i < s.length && s[i] == open[0] && run(s, i) - i >= open.length
    /** Where the code in a line ends whose first mark is at [i], with its last mark. It ends with as many marks as it began. [all]: nothing comes after [s]. */
    fun end(s: String, i: Int, all: Boolean = true): Int {
        val from = run(s, i); var e = from
        while (e < s.length && s[e] != '\n' && e - i < MOST) {
            if (s[e] != '`') { e++; continue }
            val to = run(s, e)
            if (to - e == from - i) return if (to == s.length && !all) OPEN else to
            e = to
        }
        return if (e >= s.length && s.length - i < MOST) OPEN else NONE
    }
}

/** `f[i](x)` is code that somebody wrote without marks. An address has a scheme, a path or a place in it. */
private fun isAddress(to: String, before: Char?): Boolean =
    Regex("<.*|[a-zA-Z][a-zA-Z0-9+.-]*:.*").matches(to) || (to.any { it in "/.#?" } && before?.let { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "_)]" } != true)

/**
 * Only http and https become links, and addresses that start with [own], which the caller opens itself. A link to anything else is
 * its label and nothing more: no address to read, nothing to tap.
 */
internal fun parseInline(s: String, base: Run = Run(""), own: String? = null): List<Run> = inline(s, base, own, true)

/** Without [links] an address in the text stays text, so a label cannot open another place than its link would. */
private fun inline(s: String, base: Run, own: String?, links: Boolean): List<Run> {
    val out = mutableListOf<Run>()
    val plain = StringBuilder()
    fun flush() { if (plain.isNotEmpty()) out += base.copy(text = plain.toString()); plain.clear() }
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '`') {
            val n = CodeMarks.run(s, i) - i; val e = CodeMarks.end(s, i)
            if (e > 0) { flush(); out += base.copy(text = s.substring(i + n, e - n).let { if (n > 1 && it.length > 2 && it.first() == ' ' && it.last() == ' ') it.substring(1, it.length - 1) else it }, code = true); i = e; continue }
            plain.append(s, i, i + n); i += n; continue
        }
        if (c == '*' && s.startsWith("**", i)) {
            val e = s.indexOf("**", i + 2)
            if (e > i + 2) { flush(); out += inline(s.substring(i + 2, e), base.copy(bold = true), own, links); i = e + 2; continue }
        } else if (c == '*' && i + 1 < s.length && !s[i + 1].isWhitespace()) {
            val e = s.indexOf('*', i + 1)
            if (e > i + 1) { flush(); out += inline(s.substring(i + 1, e), base.copy(italic = true), own, links); i = e + 1; continue }
        }
        val note = if (c == '[') NOTE_MARK.matchAt(s, i) else null
        if (note != null) { plain.append(noteMark(note.groupValues[1])); i = note.range.last + 1; continue }
        val image = c == '!' && s.startsWith("[", i + 1)
        if ((c == '[' || image) && links && base.url == null) {
            val m = LINK.matchAt(s, if (image) i + 1 else i)
            if (m != null) {
                val to = m.groupValues[2].removeSurrounding("<", ">"); val label = m.groupValues[1]
                val open = WEB.matches(to) || own != null && to.startsWith(own)
                if (open && !image) { flush(); out += if (label.isBlank()) listOf(base.copy(text = shownUrl(to), url = to)) else inline(label, base.copy(url = to), own, false); i = m.range.last + 1; continue }
                if (!open && isAddress(m.groupValues[2], s.getOrNull(i - 1))) { flush(); out += inline(label, base, own, false); i = m.range.last + 1; continue }
            }
        }
        if (c == '<' && links && base.url == null) {
            val from = Addresses.scheme(s, i + 1); val e = if (from < 0) 0 else Addresses.reach(s, from)
            if (e > 0 && e < s.length && s[e] == '>') { val u = s.substring(i + 1, e); flush(); out += base.copy(text = shownUrl(u), url = u); i = e + 1; continue }
        }
        if (c == 'h' && links && base.url == null) {
            val from = Addresses.scheme(s, i); val e = if (from < 0) 0 else Addresses.end(s, from)
            if (from > 0 && e > from) { val u = s.substring(i, e); flush(); out += base.copy(text = shownUrl(u), url = u); i = e; continue }
        }
        plain.append(c); i++
    }
    flush()
    return out
}
