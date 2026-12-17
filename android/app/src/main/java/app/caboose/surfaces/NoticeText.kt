package app.caboose.surfaces

import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import app.caboose.calendar.CalendarText
import app.caboose.ui.Block
import app.caboose.ui.parseBlocks
import app.caboose.ui.parseInline

/**
 * Text of a model made fit for a notice: the marks of markdown become bold and italic, a list item starts with its bullet, a link is its
 * words and code is plain text. Nothing is cut in the middle of a word. [shape] has no Android in it, so all of it can be tested.
 */
object NoticeText {
    /** About what a notice shows when it is pulled open. A tap opens the whole. */
    const val MOST = 1200
    /** The one line of a notice that is not pulled open. Android cuts it again to its width. */
    const val LINE = 160
    private const val MORE = "…"
    private val END = Regex("[.!?…](?=\\s+[\\p{Lu}\\d]|\\s*$)")

    enum class Style { Bold, Italic }
    /** [style] from [start] to before [end]. */
    data class Mark(val start: Int, val end: Int, val style: Style)
    data class Shaped(val text: String, val marks: List<Mark> = emptyList())

    /** The whole text, cut to [most] characters at most. */
    fun shape(md: String, most: Int = MOST): Shaped {
        val clean = CalendarText.shown(md)
        val out = StringBuilder(); val marks = mutableListOf<Mark>()
        fun words(s: String, bold: Boolean = false, italic: Boolean = false) {
            for (r in parseInline(s)) {
                val at = out.length
                out.append(r.text)
                if (bold || r.bold) marks += Mark(at, out.length, Style.Bold)
                if (italic || r.italic) marks += Mark(at, out.length, Style.Italic)
            }
        }
        for (b in parseBlocks(clean)) {
            val at = out.length; val gap = out.isNotEmpty()
            if (gap) out.append('\n')
            when (b) {
                is Block.Heading -> words(b.text, bold = true)
                is Block.Para -> words(b.text)
                is Block.Bullet -> { out.append("  ".repeat(b.depth)).append(if (b.ticked == true) "✓" else if (b.ticked == false) "•" else b.marker).append(' '); words(b.text) }
                is Block.Quote -> b.text.lines().forEachIndexed { i, l -> if (i > 0) out.append('\n'); words(l, italic = true) }
                is Block.Code -> out.append(b.text)
                is Block.Table -> (listOf(b.cols) + b.rows).forEachIndexed { i, row ->
                    if (i > 0) out.append('\n')
                    row.forEachIndexed { j, cell -> if (j > 0) out.append(" | "); words(cell.replace('\n', ' '), bold = i == 0) }
                }
                is Block.Note -> { out.append(b.mark).append(' '); words(b.text) }
                is Block.Picture -> out.append(b.alt)
                Block.Rule -> Unit
            }
            // A block that says nothing, such as a rule or a picture without words, leaves no empty line.
            if (out.length == at + if (gap) 1 else 0) out.setLength(at)
        }
        val text = out.toString().trim()
        val lead = out.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
        val whole = Shaped(text, marks.map { it.copy(start = it.start - lead, end = it.end - lead) }.filter { it.end > 0 && it.start < text.length }
            .map { it.copy(start = it.start.coerceAtLeast(0), end = it.end.coerceAtMost(text.length)) }.filter { it.end > it.start })
        return clip(whole, most)
    }

    /** Without the marks. */
    fun plain(md: String, most: Int = MOST): String = shape(md, most).text

    /**
     * The line of a notice that is not pulled open: the first sentence of the first paragraph or list item, without marks. A heading only
     * when there is nothing else, since it is mostly the name the notice has already.
     */
    fun line(md: String): String {
        val blocks = parseBlocks(md)
        val first = blocks.firstOrNull { it is Block.Para || it is Block.Bullet || it is Block.Quote } ?: blocks.firstOrNull { it is Block.Heading }
        val words = (first?.let { plain(said(it), Int.MAX_VALUE) } ?: plain(md, Int.MAX_VALUE)).replace(Regex("\\s+"), " ").trim()
        return cut(sentence(words), LINE)
    }

    private fun said(b: Block): String = when (b) {
        is Block.Para -> b.text; is Block.Bullet -> b.text; is Block.Quote -> b.text; is Block.Heading -> b.text
        else -> ""
    }

    /** Up to the first end of a sentence: a stop before a capital or a digit. One within the first words, as after "Dr.", does not count. */
    internal fun sentence(s: String): String {
        val end = END.findAll(s).firstOrNull { it.range.first >= 20 } ?: return s
        return s.substring(0, end.range.last + 1)
    }

    /** [s] in [most] characters at most, cut between words and ended with "…". */
    fun cut(s: String, most: Int): String = clip(Shaped(s), most).text

    private fun clip(s: Shaped, most: Int): Shaped {
        if (s.text.length <= most) return s
        val room = (most - MORE.length).coerceAtLeast(1)
        val space = s.text.lastIndexOfAny(charArrayOf(' ', '\n', '\t'), room)
        // A word longer than half the room, such as an address, is cut where the room ends rather than leave almost nothing.
        var at = if (space >= room / 2) space else room
        if (at > 0 && Character.isHighSurrogate(s.text[at - 1])) at--
        val kept = s.text.substring(0, at).trimEnd().trimEnd(',', ';', ':', '-', '|', '•').trimEnd()
        return Shaped(kept + MORE, s.marks.filter { it.start < kept.length }.map { it.copy(end = it.end.coerceAtMost(kept.length)) }.filter { it.end > it.start })
    }

    /** [shape] with its marks as spans, for a notice of Android. */
    fun styled(md: String, most: Int = MOST): CharSequence = spans(shape(md, most))

    fun spans(s: Shaped): CharSequence {
        if (s.marks.isEmpty()) return s.text
        return SpannableString(s.text).apply {
            s.marks.forEach { setSpan(StyleSpan(if (it.style == Style.Bold) Typeface.BOLD else Typeface.ITALIC), it.start, it.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        }
    }
}
