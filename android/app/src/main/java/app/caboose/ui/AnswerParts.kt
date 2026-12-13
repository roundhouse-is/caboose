package app.caboose.ui

/** One text of an answer as it is drawn, in reading order. [before] is what stands between it and the one before: a line end, a list mark, a tab. */
internal data class Piece(val text: String, val before: String)

private fun shown(s: String) = parseInline(s).joinToString("") { it.text }

/** The texts that can be selected in an answer. The order and the words are those of [Markdown]. */
internal fun pieces(blocks: List<Block>): List<Piece> {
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
            is Block.Table -> (listOf(b.cols) + b.rows).forEachIndexed { r, row -> row.forEachIndexed { i, c -> out += Piece(shown(c), if (i > 0) "\t" else if (r > 0) "\n" else gap) } }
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
