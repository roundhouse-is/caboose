package app.caboose.share

import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextDirectionHeuristic
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import app.caboose.ui.Block
import app.caboose.ui.parseBlocks
import app.caboose.ui.parseInline
import java.io.OutputStream
import java.util.Locale

/** Draws an answer or a chat on paper. Always dark on white, whatever the theme. The text stays text, so it can be searched and copied. */
internal class ChatPdf(private val alive: () -> Unit = {}) {
    private val letter = Locale.getDefault().country in setOf("US", "CA", "MX", "PH", "CO", "CL")
    private val w = if (letter) 612 else 595
    private val h = if (letter) 792 else 842
    private val room = w - 2 * EDGE
    private val low = h - EDGE - 8f

    private val doc = PdfDocument()
    private var page: PdfDocument.Page? = null
    private var pages = 0
    private var y = 0f
    private val canvas: Canvas get() = page!!.canvas

    private fun paint(size: Float, bold: Boolean = false, color: Int = INK, face: Typeface = Typeface.DEFAULT) =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color; typeface = if (bold) Typeface.create(face, Typeface.BOLD) else face }
    private val body = paint(11f)
    private val quiet = paint(9f, color = SOFT)
    private val mono = paint(8.5f, face = Typeface.MONOSPACE)

    /** [title] is blank for a single answer, which starts with its own words. */
    fun write(title: String, all: List<Said>, out: OutputStream) {
        try {
            turn()
            if (title.isNotBlank()) { text(layout(title, paint(21f, bold = true), room)); y += 14 }
            all.forEachIndexed { i, s ->
                alive()
                if (title.isNotBlank()) {
                    if (i > 0) y += 12
                    val who = layout(ChatText.who(s), paint(10f, bold = true, color = if (s.you) SOFT else RED), room)
                    keep(who.height + 40f); text(who); y += 3
                }
                if (s.quote.isNotEmpty()) { quote(s.quote); y += 6 }
                if (s.markdown) blocks(s.text) else if (s.text.isNotEmpty()) text(layout(s.text, body, room))
                s.pictures.forEach(::picture)
                if (s.note.isNotEmpty()) { y += 3; text(layout(s.note, quiet, room)) }
            }
            links(all.filter { it.markdown }.flatMap { ChatText.links(it.text) }.distinctBy { it.second })
            end()
            doc.writeTo(out)
        } finally { page?.let { doc.finishPage(it) }; page = null; doc.close() }
    }

    // ---- pages ----

    private fun turn() {
        alive(); end()
        pages++
        page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, pages).create())
        y = EDGE
    }
    private fun end() {
        page?.let { p ->
            val t = "$pages"
            p.canvas.drawText(t, (w - quiet.measureText(t)) / 2, h - EDGE / 2, quiet)
            doc.finishPage(p)
        }
        page = null
    }
    /** Starts a new page unless [need] points are left on this one. */
    private fun keep(need: Float) { if (y + need > low && y > EDGE) turn() }

    // ---- text ----

    private fun layout(s: CharSequence, p: TextPaint, width: Float, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL, dir: TextDirectionHeuristic = TextDirectionHeuristics.FIRSTSTRONG_LTR, spacing: Float = 1.25f): StaticLayout =
        StaticLayout.Builder.obtain(s, 0, s.length, p, width.toInt().coerceAtLeast(1)).setAlignment(align).setTextDirection(dir).setLineSpacing(0f, spacing).setIncludePad(false).build()

    private fun rtl(l: StaticLayout) = l.lineCount > 0 && l.getParagraphDirection(0) == Layout.DIR_RIGHT_TO_LEFT

    private fun draw(l: StaticLayout, from: Int, to: Int, x: Float, top: Float) {
        val a = l.getLineTop(from).toFloat(); val b = l.getLineBottom(to - 1).toFloat()
        // Only the lines in the clip are drawn, so a page holds no hidden copy of the others.
        canvas.save(); canvas.clipRect(x - 4, top + 0.3f, x + l.width + 4, top + (b - a) - 0.3f); canvas.translate(x, top - a); l.draw(canvas); canvas.restore()
    }
    /** How many lines from [from] on fit in [space]. */
    private fun fit(l: StaticLayout, from: Int, space: Float): Int { var n = from; while (n < l.lineCount && l.getLineBottom(n) - l.getLineTop(from) <= space) n++; return n }

    /** Draws [l] line by line over as many pages as it needs. [under] is drawn first on each page, for a bar or a ground. */
    private fun text(l: StaticLayout, x: Float = EDGE, pad: Float = 0f, under: (Float, Float) -> Unit = { _, _ -> }) {
        var at = 0
        while (at < l.lineCount) {
            var to = fit(l, at, low - y - 2 * pad)
            // One line alone at the end of a page is moved on with the rest.
            if (to < l.lineCount && y > EDGE && (to == at || (to == at + 1 && at == 0))) { turn(); continue }
            if (to == at) to = at + 1
            val high = (l.getLineBottom(to - 1) - l.getLineTop(at)).toFloat()
            under(y, y + high + 2 * pad)
            draw(l, at, to, x, y + pad)
            y += high + 2 * pad; at = to
            if (at < l.lineCount) turn()
        }
    }

    private fun spans(s: String): CharSequence = SpannableStringBuilder().also { b ->
        parseInline(s).forEach { r ->
            val from = b.length
            b.append(if (r.url != null && ChatText.bare(r.text, r.url)) r.url else r.text)
            fun set(what: Any) = b.setSpan(what, from, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (r.bold) set(StyleSpan(Typeface.BOLD))
            if (r.italic) set(StyleSpan(Typeface.ITALIC))
            if (r.code) { set(TypefaceSpan("monospace")); set(BackgroundColorSpan(GROUND)) }
            if (r.url != null) set(UnderlineSpan())
        }
    }

    private fun blocks(md: String) {
        var last: Block? = null
        for (b in parseBlocks(md)) {
            alive()
            if (last != null) y += if (last is Block.Bullet && b is Block.Bullet) 3f else 8f
            when (b) {
                is Block.Heading -> { val l = layout(spans(b.text), paint(when (b.level) { 1 -> 16f; 2 -> 14f; else -> 12f }, bold = true), room, spacing = 1.15f); if (last != null) y += 4; keep(l.height + 34f); text(l) }
                is Block.Para -> text(layout(spans(b.text), body, room))
                is Block.Bullet -> bullet(b)
                is Block.Quote -> quote(b.text)
                is Block.Code -> text(layout(b.text.replace("\t", "    ").ifEmpty { " " }, mono, room - 16, dir = TextDirectionHeuristics.LTR, spacing = 1.15f), EDGE + 8, 6f) { a, z -> canvas.drawRect(EDGE, a, EDGE + room, z, fill(GROUND)) }
                is Block.Table -> table(b)
                Block.Rule -> { keep(10f); y += 4; line(y); y += 4 }
            }
            last = b
        }
    }

    private fun fill(c: Int) = Paint().apply { color = c }
    private fun line(at: Float, c: Int = RULE, thick: Float = 0.7f, from: Float = EDGE, to: Float = EDGE + room) = canvas.drawRect(from, at, to, at + thick, fill(c))

    private fun bullet(b: Block.Bullet) {
        val mark = b.marker
        val indent = b.depth * 14f + maxOf(14f, body.measureText(mark) + 6)
        val l = layout(spans(b.text), body, room - indent)
        val right = rtl(l)
        var first = true
        text(l, if (right) EDGE else EDGE + indent) { top, _ ->
            if (first) canvas.drawText(mark, if (right) EDGE + room - indent + 6 else EDGE + indent - body.measureText(mark) - 6, top + l.getLineBaseline(0), body)
            first = false
        }
    }

    private fun quote(s: String) {
        val l = layout(spans(s), paint(11f, color = SOFT), room - 12)
        val right = rtl(l)
        text(l, if (right) EDGE else EDGE + 12) { a, z -> canvas.drawRect(if (right) EDGE + room - 2 else EDGE, a, if (right) EDGE + room else EDGE + 2, z, fill(RULE)) }
    }

    // ---- tables ----

    private fun table(t: Block.Table) {
        val all = listOf(t.cols) + t.rows
        for (size in listOf(10f, 8.5f, 7f)) {
            val plain = paint(size); val bold = paint(size, bold = true)
            fun p(r: Int) = if (r == 0) bold else plain
            val cells = all.map { r -> r.map(::spans) }
            val natural = t.cols.indices.map { c -> cells.indices.maxOf { r -> Layout.getDesiredWidth(cells[r][c], p(r)) } + PAD + 1 }
            val least = t.cols.indices.map { c -> cells.indices.maxOf { r -> cells[r][c].split(Regex("\\s+")).maxOf { p(r).measureText(it) } }.coerceAtMost(130f) + PAD + 1 }
            val widths = fitColumns(natural, least, room) ?: continue
            val mirror = layout(t.cols.joinToString(" "), bold, room).let(::rtl)
            val rows = all.indices.map { r -> t.cols.indices.map { c -> layout(cells[r][c], p(r), widths[c] - PAD, if (c in t.end) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL, spacing = 1.15f) } }
            val full = widths.sum()
            fun x(c: Int) = if (mirror) EDGE + room - widths.take(c + 1).sum() + PAD else EDGE + widths.take(c).sum()
            fun rule(at: Float, c: Int, thick: Float) = if (mirror) line(at, c, thick, EDGE + room - full) else line(at, c, thick, to = EDGE + full)
            val head = rows[0].maxOf { it.height } + 8f
            fun header() { row(rows[0], ::x); rule(y, INK, 1.2f); y += 1.2f }
            keep(head + (rows.getOrNull(1)?.maxOf { it.height } ?: 0) + 10f)
            header()
            rows.drop(1).forEachIndexed { i, r ->
                alive()
                val high = r.maxOf { it.height } + 8f
                if (y + high > low && high < low - EDGE - head) { turn(); header() } else if (i > 0) { rule(y, RULE, 0.5f); y += 0.5f }
                row(r, ::x)
            }
            return
        }
        // Too many columns for a page: every row becomes a short list that names its columns.
        t.rows.forEachIndexed { i, r ->
            if (i > 0) { y += 5; keep(40f); line(y); y += 5 }
            r.forEachIndexed { c, v -> if (v.isNotBlank()) text(layout(SpannableStringBuilder().append(spans("**${t.cols[c]}**")).append(": ").append(spans(v)), body, room)) }
        }
    }

    /** One row, over more pages when a cell is longer than a page. */
    private fun row(cells: List<StaticLayout>, x: (Int) -> Float) {
        val at = IntArray(cells.size)
        while (true) {
            y += 4
            var high = 0f; var moved = false
            cells.forEachIndexed { c, l ->
                val to = fit(l, at[c], low - y - 4)
                if (to > at[c]) { draw(l, at[c], to, x(c), y); high = maxOf(high, (l.getLineBottom(to - 1) - l.getLineTop(at[c])).toFloat()); at[c] = to; moved = true }
            }
            y += high + 4
            if (cells.indices.all { at[it] >= cells[it].lineCount }) return
            // Nothing fits on an empty page either, which no font size here can cause. Never loop on it.
            if (!moved && y <= EDGE + 8) return
            turn()
        }
    }

    // ---- pictures and links ----

    private fun picture(path: String) {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(path, o)
        if (o.outWidth <= 0) return
        var s = 1; while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= 900) s *= 2
        val bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = s }) ?: return
        val scale = minOf(room / bmp.width, 320f / bmp.height, 0.75f)
        val bw = bmp.width * scale; val bh = bmp.height * scale
        y += 4; keep(bh + 20)
        canvas.drawBitmap(bmp, null, RectF(EDGE, y, EDGE + bw, y + bh), Paint(Paint.FILTER_BITMAP_FLAG))
        y += bh + 4
    }

    /** Nobody can tap paper, so the addresses behind words are printed at the end. */
    private fun links(all: List<Pair<String, String>>) {
        if (all.isEmpty()) return
        y += 16; keep(50f); line(y); y += 8
        text(layout("Links", paint(10f, bold = true), room)); y += 2
        all.forEach { (t, url) -> y += 2; text(layout("$t: $url", quiet, room)) }
    }

    private companion object {
        const val EDGE = 54f
        const val PAD = 10f
        val INK = Color.rgb(20, 20, 18)
        val SOFT = Color.rgb(87, 87, 78)
        val RED = Color.rgb(196, 45, 23)
        val RULE = Color.rgb(200, 197, 185)
        val GROUND = Color.rgb(242, 240, 233)
    }
}
