package app.caboose.docs

/**
 * Rebuilds the reading order of the text runs on a PDF page from where they stand on it. Runs on one baseline become one line,
 * ordered from left to right, so the cells of a table row stay together.
 */
object PdfRows {
    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float)
    data class Run(val text: String, val boxes: List<Box> = emptyList())

    private data class Piece(val text: String, val box: Box?, val order: Int)
    private class Row(var top: Float, var bottom: Float, val pieces: MutableList<Piece>)

    private fun union(boxes: List<Box>) = Box(boxes.minOf { it.left }, boxes.minOf { it.top }, boxes.maxOf { it.right }, boxes.maxOf { it.bottom })

    fun text(runs: List<Run>): String {
        val pieces = ArrayList<Piece>(); var order = 0
        for (run in runs) {
            val lines = run.text.split('\n')
            if (run.boxes.size == lines.size) {
                lines.forEachIndexed { i, raw ->
                    val text = raw.trim()
                    if (text.isNotEmpty()) pieces += Piece(text, run.boxes[i], order++)
                }
                continue
            }
            val box = run.boxes.takeIf { it.isNotEmpty() }?.let(::union)
            if (lines.size == 1) {
                val text = run.text.trim()
                if (text.isNotEmpty()) pieces += Piece(text, box, order++)
            } else if (box != null) {
                // One box for text with several lines: share its height between them.
                val step = (box.bottom - box.top) / lines.size
                lines.forEachIndexed { i, raw ->
                    val text = raw.trim()
                    if (text.isNotEmpty()) pieces += Piece(text, Box(box.left, box.top + i * step, box.right, box.top + (i + 1) * step), order++)
                }
            } else {
                lines.forEach { raw -> val text = raw.trim(); if (text.isNotEmpty()) pieces += Piece(text, null, order++) }
            }
        }
        if (pieces.isEmpty()) return ""
        if (pieces.none { it.box != null }) return pieces.joinToString("\n") { it.text }
        var bottom = pieces.mapNotNull { it.box?.bottom }.max()
        val placed = pieces.map { p ->
            if (p.box != null) p else { bottom += 12f; p.copy(box = Box(0f, bottom - 10f, 0f, bottom)) }
        }
        return columns(placed).joinToString("\n") { rows(it) }.trim('\n')
    }

    /**
     * The pieces of a page in the order of its columns. A page set in two columns of running text, such as terms and conditions, is read
     * down the left column and then down the right one, between the lines that run across both, such as a heading. A table, or labels with
     * their values, are no such columns: their cells are short, so they stay in rows.
     */
    private fun columns(pieces: List<Piece>): List<List<Piece>> {
        if (pieces.size < 2 * MIN_LINES) return listOf(pieces)
        val left = pieces.minOf { it.box!!.left }; val right = pieces.maxOf { it.box!!.right }; val width = right - left
        if (width <= 0f) return listOf(pieces)
        // Where a gap runs down the middle of the page that only a few lines cross.
        val gutter = pieces.flatMap { listOf(it.box!!.right, it.box.left) }.filter { it > left + width * 0.3f && it < left + width * 0.7f }.minWithOrNull(
            compareBy<Float>({ x -> pieces.count { it.box!!.left < x && it.box.right > x } }, { x -> kotlin.math.abs(x - (left + right) / 2) }),
        ) ?: return listOf(pieces)
        val across = pieces.filter { it.box!!.left < gutter && it.box.right > gutter }
        val a = pieces.filter { it.box!!.right <= gutter }; val b = pieces.filter { it.box!!.left >= gutter }
        if (across.size * 4 > pieces.size || !prose(a) || !prose(b)) return listOf(pieces)
        // The lines across both columns part the page into bands, each read left column first.
        val cuts = across.map { it.box!!.top }.sorted()
        fun band(p: Piece) = cuts.count { it <= p.box!!.top }
        val out = ArrayList<List<Piece>>()
        for (i in 0..cuts.size) {
            if (i > 0) out += listOf(across.sortedBy { it.box!!.top }[i - 1])
            out += a.filter { band(it) == i }; out += b.filter { band(it) == i }
        }
        return out.filter { it.isNotEmpty() }
    }

    private const val MIN_LINES = 3
    private const val LINE_WORDS = 4

    /** Lines of running text: enough of them, with several words each, that fill most of the width of their column. */
    private fun prose(l: List<Piece>): Boolean {
        if (l.size < MIN_LINES) return false
        val from = l.minOf { it.box!!.left }; val to = l.maxOf { it.box!!.right }
        val words = l.sumOf { it.text.split(' ').count(String::isNotBlank) }.toFloat() / l.size
        val filled = l.sumOf { (it.box!!.right - it.box.left).toDouble() } / l.size / (to - from).coerceAtLeast(1f)
        return words >= LINE_WORDS && filled >= 0.6
    }

    private fun rows(placed: List<Piece>): String {
        val rows = ArrayList<Row>()
        for (p in placed.sortedWith(compareBy({ it.box!!.top }, { it.box!!.left }, { it.order }))) {
            val b = p.box!!
            val height = (b.bottom - b.top).coerceAtLeast(1f)
            val center = (b.top + b.bottom) / 2
            val row = rows.map { r ->
                val overlap = minOf(r.bottom, b.bottom) - maxOf(r.top, b.top)
                val rowHeight = (r.bottom - r.top).coerceAtLeast(1f)
                val same = overlap >= 0.4f * minOf(rowHeight, height) || kotlin.math.abs((r.top + r.bottom) / 2 - center) <= 0.3f * minOf(rowHeight, height)
                r to same
            }.filter { it.second }.minByOrNull { (r, _) -> kotlin.math.abs((r.top + r.bottom) / 2 - center) }?.first
            if (row != null) {
                row.pieces += p; row.top = minOf(row.top, b.top); row.bottom = maxOf(row.bottom, b.bottom)
            } else rows += Row(b.top, b.bottom, mutableListOf(p))
        }
        return rows.sortedWith(compareBy({ it.top }, { it.pieces.minOf { p -> p.box!!.left } })).joinToString("\n") { r ->
            r.pieces.sortedWith(compareBy({ it.box!!.left }, { it.order })).joinToString(" ") { it.text }
        }
    }
}
