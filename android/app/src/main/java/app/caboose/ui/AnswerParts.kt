package app.caboose.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString

/** One text of an answer as it is drawn, in reading order. [before] is what stands between it and the one before: a line end, a list mark, a tab. */
internal data class Piece(val text: String, val before: String)

private fun shown(s: String) = parseInline(s).joinToString("") { it.text }

/** A table that stands as a list: the title, the number at its right, then each value after the name of its column. */
private fun listed(t: Block.Table, d: ListedTables.Drawn, gap: String): List<Piece> = buildList {
    fun put(text: String, before: String) { if (text.isNotBlank()) add(Piece(text, if (isEmpty()) gap else before)) }
    fun named(i: Int, v: String) = shown(t.cols[i]).let { if (it.isBlank()) shown(v) else it + between(d.big) + shown(v) }
    val roles = TableShape.Roles(t.cols, t.rows); val lead = roles.lead
    fun title(r: List<String>, above: String?) = titled(r.map { AnnotatedString(shown(it)) }, roles.title, above, Color.Unspecified).text
    if (d.head) { put(title(t.cols, null), ""); lead?.let { put(shown(t.cols[it]), "\t") } }
    t.rows.take(d.rows).forEachIndexed { n, r ->
        put(title(r, roles.above[n]), "\n"); lead?.let { i -> if (r[i].isNotBlank()) if (d.big) put(named(i, r[i]), "\n") else put(shown(r[i]), "\t") }
        roles.rest(r).forEach { put(named(it, r[it]), "\n") }
    }
}

/** The texts that can be selected in an answer. The order and the words are those of [Markdown], with [lists] for the tables that stand as one. */
internal fun pieces(blocks: List<Block>, lists: Map<Block.Table, ListedTables.Drawn> = emptyMap()): List<Piece> {
    val out = mutableListOf<Piece>()
    var last: Block? = null
    for (b in blocks) {
        val gap = if (last is Block.Bullet && b is Block.Bullet) "\n" else "\n\n"
        when (b) {
            is Block.Code -> out += Piece(b.text, gap)
            is Block.Heading -> out += Piece(shown(b.text), gap)
            is Block.Para -> out += Piece(shown(b.text), gap)
            is Block.Quote -> out += Piece(shown(b.text), gap)
            is Block.Bullet -> out += Piece(shown(b.text), gap + "  ".repeat(b.depth) + b.mark + " ")
            is Block.Table -> lists[b]?.let { out += listed(b, it, gap) } ?: (listOf(b.cols) + b.rows).forEachIndexed { r, row -> row.forEachIndexed { i, c -> out += Piece(shown(c), if (i > 0) "\t" else if (r > 0) "\n" else gap) } }
            is Block.Note -> out += Piece(shown(b.text), gap + b.mark + " ")
            is Block.Picture -> if (b.alt.isNotBlank()) out += Piece(shown(b.alt), gap)
            Block.Rule -> {}
        }
        last = b
    }
    return out
}

/**
 * Compose hands over a selection as the bare texts with nothing between them, so two paragraphs would run into one word. This puts the
 * line ends, list marks and tabs back. When the words stand in the answer more than once, the place with the fewest breaks is taken.
 */
internal fun rejoin(selected: String, pieces: List<Piece>): String {
    if (selected.isEmpty()) return selected
    val all = pieces.joinToString("") { it.text }
    val starts = pieces.runningFold(0) { n, p -> n + p.text.length }
    val best = generateSequence(all.indexOf(selected)) { all.indexOf(selected, it + 1) }.takeWhile { it >= 0 }.take(50)
        .map { at -> at to pieces.indices.filter { starts[it] > at && starts[it] < at + selected.length } }.minByOrNull { it.second.size } ?: return selected
    val (at, breaks) = best
    return buildString {
        var done = 0
        breaks.forEach { i -> append(selected, done, starts[i] - at); append(pieces[i].before); done = starts[i] - at }
        append(selected, done, selected.length)
    }
}

/** The part of an answer that a message is about. It is stored as part of the message, so every later turn sends the same bytes. */
internal object Quote {
    /** Characters that go with a message. A longer part is cut at a word. */
    const val MAX = 1_000
    private const val LEAD = "About this part of the answer:\n"

    fun clip(part: String): String = part.trim().let { p -> if (p.length <= MAX) p else p.take(MAX).let { c -> c.substringBeforeLast(' ', c) }.trimEnd() + "…" }

    fun join(quote: String, typed: String): String =
        if (quote.isBlank()) typed else LEAD + quote.lines().joinToString("\n") { "> $it" } + "\n\n" + typed

    /** The quote of a stored message, blank when it has none, and the words that were typed. */
    fun split(content: String): Pair<String, String> {
        if (!content.startsWith(LEAD + "> ")) return "" to content
        val lines = content.removePrefix(LEAD).split("\n")
        val quote = lines.takeWhile { it.startsWith("> ") }
        return quote.joinToString("\n") { it.removePrefix("> ") } to lines.drop(quote.size + 1).joinToString("\n")
    }
}
