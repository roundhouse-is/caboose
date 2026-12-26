package app.caboose.ui

import app.caboose.folders.FolderCheck
import java.math.BigDecimal

/**
 * How a table is shown on this width: as it is, scrolled sideways, or as a list with one entry for each row. Widths are measured by the
 * screen that draws it. No Compose here, and the iPhone has the same rules: the shared cases are in tables.json. See docs/design/tables.md.
 */
internal object TableShape {
    enum class Shape { Table, Side, List }

    /** A short word is at most as wide as this many digits. */
    private const val SHORT = 12
    /** The widest column of a table that scrolls, in digits. */
    private const val WIDEST = 24
    /** The widest column that stays in place beside it, in digits. */
    private const val PINNED = 16
    /** Rows of a list before "Show all". */
    const val FEW = 8

    private val BREAKS = Regex("[ \\t]+")
    /** Signs that need no space between them for a line to end there. */
    private fun alone(c: Char) = c in '\u2E80'..'\u9FFF' || c in '\uF900'..'\uFAFF' || c in '\uFF00'..'\uFFEF'

    /** One text: [need] is the least width at which it takes at most two lines, [whole] the width of its longest line when nothing wraps. */
    class Cell(val need: Float, val whole: Float, val lines: Int)

    /** [width] measures the part of [text] between two places, on one line. */
    fun cell(text: String, width: (Int, Int) -> Float): Cell {
        var at = 0; var need = 0f; var whole = 0f
        val lines = text.split("\n")
        for (l in lines) {
            val from = at; at += l.length + 1
            val ends = BREAKS.findAll(l).map { it.range.first to it.range.last + 1 } + (1 until l.length).filter { alone(l[it - 1]) && alone(l[it]) }.map { it to it }
            val all = width(from, from + l.length)
            whole = maxOf(whole, all)
            need = maxOf(need, if (lines.size > 1) all else ends.minOfOrNull { (a, b) -> maxOf(width(from, from + a), width(from + b, from + l.length)) }?.coerceAtMost(all) ?: all)
        }
        return Cell(if (lines.size > 2) Float.POSITIVE_INFINITY else need, whole, lines.size)
    }

    /** The measured table. [digit] is the width of a digit, [gap] the room between two columns. */
    class Fit(head: List<Cell>, rows: List<List<Cell>>, numbers: Set<Int>, digit: Float, gap: Float) {
        private val need = head.indices.map { i -> maxOf(head[i].need, rows.maxOfOrNull { it[i].need } ?: 0f) }
        private val whole = head.indices.map { i -> maxOf(head[i].whole, rows.maxOfOrNull { it[i].whole } ?: 0f) }
        private val short = head.indices.drop(1).all { i -> i in numbers || rows.all { it[i].lines == 1 && it[i].whole <= SHORT * digit } }

        /** The least width for a table, and whether one that is too wide may scroll sideways. */
        val table: Float = if (head.size == 1) 0f else need.sum() + gap * (head.size - 1)
        val side: Boolean = short && need[0] <= PINNED * digit

        /** With [big] text nothing scrolls sideways. */
        fun shape(width: Float, big: Boolean): Shape = when {
            width >= table -> Shape.Table
            !big && side -> Shape.Side
            else -> Shape.List
        }

        /** How wide each column is in a table. What is left over goes first to the columns that lack the least, so that only long text wraps. */
        fun widths(width: Float): List<Float> {
            if (whole.size == 1) return listOf(minOf(whole[0], width))
            val out = need.toMutableList(); var spare = width - table
            need.indices.sortedBy { whole[it] - need[it] }.forEach { val more = minOf(whole[it] - need[it], spare); out[it] += more; spare -= more }
            return out
        }

        /** The same for one that scrolls. */
        val scrolled: List<Float> = head.indices.map { i -> minOf(maxOf(head[i].need, rows.maxOfOrNull { it[i].whole } ?: 0f), (if (i == 0) PINNED else WIDEST) * digit) }
    }

    /** Every word of [row] is bold. */
    private fun bold(row: List<String>) = row.flatMap { parseInline(it) }.filter { it.text.isNotBlank() }.let { l -> l.isNotEmpty() && l.all { it.bold } }
    /** The amount of a cell of numbers. A time of day is none. */
    private fun amount(cell: String): BigDecimal? = plain(cell).replace('\u00A0', ' ').replace('\u202F', ' ').takeIf { ':' !in it }?.let { t -> FolderCheck.amount(t)?.let { if (t.takeWhile { c -> !c.isDigit() }.any { c -> c == '-' || c == '\u2212' }) it.negate() else it } }

    private val RANK = Regex("^#?(\\d{1,3})[.)]?$")

    /** What each column is in a list. */
    class Roles(cols: List<String>, rows: List<List<String>>) {
        /** The column with the titles: the first, or the second when the first only counts the rows. */
        val title: Int = if (cols.size > 1 && rows.isNotEmpty() && rows.indices.all { RANK.matchEntire(plain(rows[it][0]).trim())?.groupValues?.get(1) == "${it + 1}" }) 1 else 0
        /** The column that stands at the right of each title: the first one with money, else the first one of numbers. */
        val lead: Int? = numeric(rows).filter { it > title }.sorted().let { n -> n.firstOrNull { i -> money(cols[i]) || rows.any { money(it[i]) } } ?: n.firstOrNull() }
        /** For a row without a title of its own, the one above it that still holds. One that adds up those above belongs to none of them, and it ends them. */
        val above: List<String?> = run {
            val titles = rows.map { plain(it[title]).trim() }
            val bold = rows.map(::bold); val some = rows.indices.any { titles[it].isNotEmpty() && !bold[it] }
            val numbers = numeric(rows).filter { it > title }; val seen = numbers.associateWith { ArrayList<BigDecimal>() }
            var last: String? = null
            rows.mapIndexed { n, r ->
                val here = numbers.associateWith { amount(r[it]) }
                if (titles[n].isEmpty() && (some && bold[n] || numbers.any { i -> here[i]?.let { v -> seen.getValue(i).let { l -> l.size > 1 && l.sumOf { it }.compareTo(v) == 0 } } == true })) { last = null; return@mapIndexed null }
                here.forEach { (i, v) -> if (v != null) seen.getValue(i) += v }
                if (titles[n].isEmpty()) last else { last = titles[n]; null }
            }
        }
        /** The rows whose title the answer itself set in bold. Bold in every one is only a style. */
        val marked: Set<Int> = rows.indices.filter { rows[it][title].isNotBlank() }.let { own ->
            own.filter { bold(listOf(rows[it][title])) }.toSet().let { if (it.size == own.size) emptySet() else it }
        }

        /** The other columns that have a value in [row]. */
        fun rest(row: List<String>): List<Int> = row.indices.filter { it > title && it != lead && row[it].isNotBlank() }
    }

    /** The address that a whole row opens: the only one in it. */
    fun link(row: List<String>, own: String? = null): String? = row.flatMap { c -> parseInline(c, own = own).mapNotNull { it.url } }.distinct().singleOrNull()

    /** An answer that is still written, without the row of a table that has not come whole. [ended]: the model has gone on to something else, so its last row is whole. */
    fun settled(text: String, ended: Boolean = false): String {
        val end = text.lastIndexOf('\n')
        return if (ended || end < 0 || '|' !in text.substring(end) || (parseBlocks(text).lastOrNull() as? Block.Table)?.rows.isNullOrEmpty()) text else text.substring(0, end)
    }
}
