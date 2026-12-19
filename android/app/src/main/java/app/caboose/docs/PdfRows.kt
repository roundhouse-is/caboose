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
