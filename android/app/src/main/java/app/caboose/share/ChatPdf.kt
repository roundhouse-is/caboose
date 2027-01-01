package app.caboose.share

import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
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
import app.caboose.agent.UiShow
import app.caboose.documents.Csv
import app.caboose.documents.DocCharts
import app.caboose.documents.DocExport
import app.caboose.documents.DocKind
import app.caboose.documents.DocPictures
import app.caboose.ui.Block
import app.caboose.ui.numeric
import app.caboose.ui.parseBlocks
import app.caboose.ui.parseInline
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.Locale

/** A part of a document that is put together from text that others wrote. Its signs are only signs, so nothing in it becomes a link or a heading. */
internal sealed interface Piece {
    data class Head(val text: String, val level: Int) : Piece
    data class Words(val text: String, /** Small and grey. */ val quiet: Boolean = false) : Piece
    data class Table(val cols: List<String>, val rows: List<List<String>>) : Piece
}

/** A sheet in points. [turns] allows a page that lies on its side. A printer may shrink such a page, so paper for a printer has none. */
internal data class Paper(val w: Int, val h: Int, val turns: Boolean = true) {
    companion object {
        /** What a printer has in the country of the phone. */
        fun here() = if (Locale.getDefault().country in setOf("US", "CA", "MX", "PH", "CO", "CL")) Paper(612, 792) else Paper(595, 842)
    }
}

/**
 * Draws an answer, a chat or a document on paper. Always dark on white, whatever the theme, in a size that is easy to read. The text stays
 * text, so it can be enlarged, searched and copied. [find] finds a picture of the chat that a document names.
 */
internal class ChatPdf(private val alive: () -> Unit = {}, private val paper: Paper = Paper.here(), private val find: (String) -> File? = { null }) {
    /** The page lies on its side, for a table that has too many columns for an upright one. */
    private var side = false
    private val w get() = if (side) paper.h else paper.w
    private val h get() = if (side) paper.w else paper.h
    private val edge = minOf(54f, paper.w * 0.1f)
    private val room get() = w - 2 * edge
    private val low get() = h - edge - 8f
    private val heads = mutableListOf<PdfHead>()
    private val links = mutableListOf<PdfLink>()

    private val doc = PdfDocument()
    private var page: PdfDocument.Page? = null
    private var pages = 0
    private var y = 0f
    /** A page begins with the first thing on it, so that none stays empty. */
    private val canvas: Canvas get() = (page ?: doc.startPage(PdfDocument.PageInfo.Builder(w, h, pages).create()).also { page = it }).canvas

    private fun paint(size: Float, bold: Boolean = false, color: Int = INK, face: Typeface = Typeface.DEFAULT) =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color; typeface = if (bold) Typeface.create(face, Typeface.BOLD) else face }
    private val body = paint(12f)
    private val quiet = paint(10f, color = SOFT)
    private val mono = paint(9.5f, face = Typeface.MONOSPACE)

    /** [title] is blank for a single answer, which starts with its own words. */
    fun write(title: String, all: List<Said>, out: OutputStream) {
        file(title, out) {
            if (title.isNotBlank()) { text(layout(title, paint(21f, bold = true), room)); y += 14 }
            all.forEachIndexed { i, s ->
                alive()
                if (title.isNotBlank()) {
                    if (i > 0) y += 12
                    val who = layout(ChatText.who(s), paint(11f, bold = true, color = if (s.you) SOFT else RED), room)
                    keep(who.height + 40f); text(who); y += 3
                }
                if (s.quote.isNotEmpty()) { quote(s.quote); y += 6 }
                if (s.markdown) blocks(s.text) else if (s.text.isNotEmpty()) text(layout(s.text, body, room))
                s.pictures.forEach { picture(it) }
                if (s.note.isNotEmpty()) { y += 3; text(layout(s.note, quiet, room)) }
            }
            links(ChatText.links(all.filter { it.markdown }.map { it.text }))
        }
    }

    /** A document of one of the kinds of [DocKind]. Returns the number of pages. */
    fun document(name: String, kind: String, text: String, out: OutputStream): Int {
        file(name, out) {
            fun title() { heading(name, 1); y += 10 }
            when (kind) {
                DocKind.CSV -> {
                    val t = Csv.parse(text).takeIf { it.isNotEmpty() }?.let { Block.Table(it.first(), it.drop(1), numeric(it.drop(1))) }
                    if (t != null) lay(wide(t, ::plain))
                    title(); if (t != null) table(t, ::plain)
                }
                DocKind.TEXT -> { title(); text(layout(text.trimEnd().replace("\t", "    ").ifEmpty { " " }, mono, room, spacing = 1.2f)) }
                else -> { if (DocExport.title(name, kind, parseBlocks(text)) != null) title(); blocks(text); links(ChatText.links(listOf(text))) }
            }
        }
        return pages
    }

    /** A document of [pieces], then the pictures [more] as whole pages. Returns the number of pages. */
    fun book(name: String, pieces: List<Piece>, more: List<PdfSheet>, out: OutputStream): Int {
        file(name, out, more) {
            var last: Piece? = null
            for (p in pieces) {
                alive()
                if (last != null) y += when (p) { is Piece.Head -> if (last is Piece.Head) 4f else 18f; is Piece.Table -> 2f; is Piece.Words -> 6f }
                when (p) {
                    is Piece.Head -> heading(p.text, p.level, read = ::plain)
                    is Piece.Words -> text(layout(p.text, if (p.quiet) quiet else body, room))
                    is Piece.Table -> table(Block.Table(p.cols, p.rows), ::plain)
                }
                last = p
            }
        }
        return pages + more.size
    }

    private fun file(title: String, out: OutputStream, more: List<PdfSheet> = emptyList(), draw: () -> Unit) {
        try {
            turn(); draw(); end()
            if (pages == 0) { turn(); canvas; end() }
            val b = ByteArrayOutputStream(); doc.writeTo(b)
            val withOutline = PdfMore.add(b.toByteArray(), title, heads, links, more)
            out.write(app.caboose.docs.DocReader.stripPdfMetadata(withOutline, keepTitle = true))
        } finally { page?.let { doc.finishPage(it) }; page = null; doc.close() }
    }

    /** [need] is what has to follow on the same page. */
    private fun heading(words: String, level: Int, need: Float = 48f, read: (String) -> CharSequence = ::spans) {
        val l = layout(read(words), paint(when (level) { 1 -> 21f; 2 -> 16f; 3 -> 13.5f; else -> 12f }, bold = true), room, spacing = 1.15f)
        // A heading alone at the foot of a page belongs to the next one.
        keep(minOf(l.height + need, low - edge))
        heads += PdfHead(DocExport.words(words).replace('\n', ' '), level, pages - 1, h - y + 4)
        text(l)
    }

    // ---- pages ----

    private fun turn(aside: Boolean = side) {
        alive(); end()
        side = aside
        pages++
        y = edge
    }
    private fun end() {
        val p = page
        if (p != null) {
            val t = "$pages"
            p.canvas.drawText(t, (w - quiet.measureText(t)) / 2, h - edge / 2, quiet)
            doc.finishPage(p)
        } else if (pages > 0) pages--
        page = null
    }
    private fun lay(aside: Boolean) { if (aside != side) turn(aside) }
    /** Starts a new page unless [need] points are left on this one. */
    private fun keep(need: Float) { if (y + need > low && y > edge) turn() }

    // ---- text ----

    private fun layout(s: CharSequence, p: TextPaint, width: Float, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL, dir: TextDirectionHeuristic = TextDirectionHeuristics.FIRSTSTRONG_LTR, spacing: Float = 1.25f): StaticLayout =
        StaticLayout.Builder.obtain(s, 0, s.length, p, width.toInt().coerceAtLeast(1)).setAlignment(align).setTextDirection(dir).setLineSpacing(0f, spacing).setIncludePad(false).build()

    private fun rtl(l: StaticLayout) = l.lineCount > 0 && l.getParagraphDirection(0) == Layout.DIR_RIGHT_TO_LEFT

    private fun draw(l: StaticLayout, from: Int, to: Int, x: Float, top: Float) {
        val a = l.getLineTop(from).toFloat(); val b = l.getLineBottom(to - 1).toFloat()
        // Only the lines in the clip are drawn, so a page holds no hidden copy of the others.
        canvas.save(); canvas.clipRect(x - 4, top + 0.3f, x + l.width + 4, top + (b - a) - 0.3f); canvas.translate(x, top - a); l.draw(canvas); canvas.restore()
        opens(l, from, to, x, top - a)
    }
    /** Where the links of the drawn lines are, so that a tap opens them in a reader. */
    private fun opens(l: StaticLayout, from: Int, to: Int, x: Float, top: Float) {
        val t = l.text as? Spanned ?: return
        for (span in t.getSpans(l.getLineStart(from), l.getLineEnd(to - 1), Address::class.java)) for (n in from until to) {
            val a = maxOf(t.getSpanStart(span), l.getLineStart(n)); val b = minOf(t.getSpanEnd(span), l.getLineVisibleEnd(n)); if (a >= b) continue
            val p = l.getPrimaryHorizontal(a); val q = if (b == l.getLineVisibleEnd(n)) (if (l.getParagraphDirection(n) == Layout.DIR_RIGHT_TO_LEFT) l.getLineLeft(n) else l.getLineRight(n)) else l.getPrimaryHorizontal(b)
            links += PdfLink(pages - 1, x + minOf(p, q), h - (top + l.getLineBottom(n)), x + maxOf(p, q), h - (top + l.getLineTop(n)), span.url)
        }
    }
    /** How many lines from [from] on fit in [space]. */
    private fun fit(l: StaticLayout, from: Int, space: Float): Int { var n = from; while (n < l.lineCount && l.getLineBottom(n) - l.getLineTop(from) <= space) n++; return n }

    /** Draws [l] line by line over as many pages as it needs. [under] is drawn first on each page, for a bar or a ground. */
    private fun text(l: StaticLayout, x: Float = edge, pad: Float = 0f, under: (Float, Float) -> Unit = { _, _ -> }) {
        var at = 0
        while (at < l.lineCount) {
            var to = fit(l, at, low - y - 2 * pad)
            // One line alone at the end of a page is moved on with the rest.
            if (to < l.lineCount && y > edge && (to == at || (to == at + 1 && at == 0))) { turn(); continue }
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
            if (r.url != null) { set(UnderlineSpan()); set(Address(r.url)) }
        }
    }

    private fun blocks(md: String) {
        var last: Block? = null
        val all = parseBlocks(md)
        all.forEachIndexed { i, b ->
            alive()
            val first = (i until all.size).firstOrNull { all[it] !is Block.Heading }?.let { all[it] }
            val aside = first is Block.Table && wide(first)
            if (aside != side) { turn(aside); last = null }
            if (last != null) y += if (last.let { it is Block.Bullet && b is Block.Bullet && (b.depth > 0 || it.depth > 0 || sort(it) == sort(b)) }) 3f else 8f
            when (b) {
                is Block.Heading -> { if (last != null) y += if (b.level <= 2) 10 else 4; heading(b.text, b.level, start(all, i + 1)) }
                is Block.Para -> text(layout(spans(b.text), body, room))
                is Block.Bullet -> bullet(b)
                is Block.Quote -> quote(b.text)
                is Block.Code -> DocCharts.of(b.lang, b.text)?.let(::chart) ?: text(layout(b.text.replace("\t", "    ").ifEmpty { " " }, mono, room - 16, dir = TextDirectionHeuristics.LTR, spacing = 1.15f), edge + 8, 6f) { a, z -> canvas.drawRect(edge, a, edge + room, z, fill(GROUND)) }
                is Block.Table -> table(b)
                is Block.Note -> text(layout(spans(b.mark + " " + b.text), paint(10.5f, color = SOFT), room))
                is Block.Picture -> {
                    val f = here(b)
                    if (f != null && picture(f.path, b.alt)) Unit
                    else if (b.src.startsWith("http")) text(layout(spans("[${b.alt.ifBlank { "Picture" }}](${b.src})"), body, room)) else if (b.alt.isNotBlank()) text(layout(b.alt, quiet, room))
                }
                Block.Rule -> { keep(10f); y += 4; line(y); y += 4 }
            }
            last = b
        }
    }

    private fun sort(b: Block.Bullet) = if (b.ticked != null) 0 else if (b.marker.first().isDigit()) 1 else 2
    /** How much of the page the beginning of block [i] takes: two lines of a text, but a chart or a picture as a whole. */
    private fun start(all: List<Block>, i: Int): Float = when (val b = all.getOrNull(i)) {
        is Block.Heading -> 34 + start(all, i + 1)
        is Block.Code -> DocCharts.of(b.lang, b.text)?.let { c -> drawing(c).let { it.h * shrink(it) + 20 } } ?: 48f
        is Block.Picture -> here(b)?.let { size(it.path) }?.let { it.second + 40 } ?: 48f
        is Block.Table -> 70f
        else -> 48f
    }
    private fun here(b: Block.Picture) = if (b.src.startsWith("http")) null else find(DocPictures.name(b.src.removePrefix("picture:")))

    private fun fill(c: Int) = Paint().apply { color = c }
    private fun line(at: Float, c: Int = RULE, thick: Float = 0.7f, from: Float = edge, to: Float = edge + room) = canvas.drawRect(from, at, to, at + thick, fill(c))

    private fun bullet(b: Block.Bullet) {
        // A box can be ticked with a pen, and is still a letter that can be found.
        val mark = when (b.ticked) { null -> b.marker; true -> "\u2611"; false -> "\u2610" }
        val indent = b.depth * 14f + maxOf(14f, body.measureText(mark) + 6)
        val l = layout(spans(b.text), body, room - indent)
        val right = rtl(l)
        var first = true
        text(l, if (right) edge else edge + indent) { top, _ ->
            if (first) canvas.drawText(mark, if (right) edge + room - indent + 6 else edge + indent - body.measureText(mark) - 6, top + l.getLineBaseline(0), body)
            first = false
        }
    }

    private fun quote(s: String) {
        val l = layout(spans(s), paint(12f, color = SOFT), room - 12)
        val right = rtl(l)
        text(l, if (right) edge else edge + 12) { a, z -> canvas.drawRect(if (right) edge + room - 2 else edge, a, if (right) edge + room else edge + 2, z, fill(RULE)) }
    }

    // ---- tables ----

    /** [read] turns the words of a cell into text: marks of Markdown mean something, those in a CSV do not. */
    /** The widths of the columns in a text of this [size], null when they do not fit side by side in [room]. */
    private fun widths(cells: List<List<CharSequence>>, size: Float, room: Float): List<Float>? {
        val plain = paint(size); val bold = paint(size, bold = true)
        fun p(r: Int) = if (r == 0) bold else plain
        val cols = cells[0].indices
        val natural = cols.map { c -> cells.indices.maxOf { r -> Layout.getDesiredWidth(cells[r][c], p(r)) } + PAD + 1 }
        if (natural.sum() <= room) return natural
        val least = cols.map { c -> cells.indices.maxOf { r -> cells[r][c].split(SPACE).maxOf { p(r).measureText(it) } }.coerceAtMost(130f) + PAD + 1 }
        return fitColumns(natural, least, room)
    }
    /** True for a table that fits a page only when that lies on its side. */
    private fun wide(t: Block.Table, read: (String) -> CharSequence = ::spans): Boolean {
        if (!paper.turns || paper.h <= paper.w) return false
        val cells = (listOf(t.cols) + t.rows).map { it.map(read) }
        return SIZES.none { widths(cells, it, paper.w - 2 * edge) != null } && SIZES.any { widths(cells, it, paper.h - 2 * edge) != null }
    }

    private fun table(t: Block.Table, read: (String) -> CharSequence = ::spans) {
        val cells = (listOf(t.cols) + t.rows).map { it.map(read) }
        for (size in SIZES) {
            val plain = paint(size); val bold = paint(size, bold = true)
            fun p(r: Int) = if (r == 0) bold else plain
            val widths = widths(cells, size, room) ?: continue
            val mirror = layout(t.cols.joinToString(" "), bold, room).let(::rtl)
            val rows = cells.indices.map { r -> t.cols.indices.map { c -> layout(cells[r][c], p(r), widths[c] - PAD, if (c in t.end) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL, spacing = 1.15f) } }
            val full = widths.sum()
            fun x(c: Int) = if (mirror) edge + room - widths.take(c + 1).sum() + PAD else edge + widths.take(c).sum()
            fun rule(at: Float, c: Int, thick: Float) = if (mirror) line(at, c, thick, edge + room - full) else line(at, c, thick, to = edge + full)
            val head = rows[0].maxOf { it.height } + 8f
            fun header() { row(rows[0], ::x); rule(y, INK, 1.2f); y += 1.2f }
            keep(head + (rows.getOrNull(1)?.maxOf { it.height } ?: 0) + 10f)
            header()
            rows.drop(1).forEachIndexed { i, r ->
                alive()
                val high = r.maxOf { it.height } + 8f
                if (y + high > low && high < low - edge - head) { turn(); header() } else if (i > 0) { rule(y, RULE, 0.5f); y += 0.5f }
                row(r, ::x)
            }
            return
        }
        // Too many columns for a page: every row becomes a short list that names its columns.
        t.rows.forEachIndexed { i, r ->
            val l = r.mapIndexedNotNull { c, v -> if (v.isBlank()) null else layout(SpannableStringBuilder().append(SpannableStringBuilder(read(t.cols[c])).apply { setSpan(StyleSpan(Typeface.BOLD), 0, length, 0) }).append(": ").append(read(v)), body, room, spacing = 1.15f) }
            // A row stays on one page if a page can hold it.
            val high = l.sumOf { it.height } + 10f
            if (high < low - edge && y + high > low) turn() else if (i > 0) { y += 5; line(y); y += 5 }
            l.forEach { text(it) }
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
            if (!moved && y <= edge + 8) return
            turn()
        }
    }

    // ---- pictures and links ----

    private fun plain(s: String): CharSequence = s

    /** How large a picture stands on the page. */
    private fun size(path: String): Pair<Float, Float>? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(path, o)
        if (o.outWidth <= 0) return null
        val scale = minOf(room / o.outWidth, 320f / o.outHeight, 0.75f)
        return o.outWidth * scale to o.outHeight * scale
    }

    /** False when it cannot be read. [caption] stays on its page. */
    private fun picture(path: String, caption: String = ""): Boolean {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(path, o)
        if (o.outWidth <= 0) return false
        var s = 1; while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= 900) s *= 2
        val bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = s }) ?: return false
        val (bw, bh) = size(path) ?: return false
        val under = caption.takeIf { it.isNotBlank() }?.let { layout(it, quiet, room) }
        y += 4; keep(bh + (under?.height ?: 0) + 12)
        canvas.drawBitmap(bmp, null, RectF(edge, y, edge + bw, y + bh), Paint(Paint.FILTER_BITMAP_FLAG))
        y += bh + 4; under?.let(::text)
        return true
    }

    private fun drawing(c: UiShow.Chart): Drawing { val p = paint(10f); return ChartPaper.of(c, minOf(room, 460f)) { s, size, bold -> p.textSize = size; p.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT; p.measureText(s) } }
    /** A chart that is longer than a page is made smaller and not cut. */
    private fun shrink(d: Drawing) = minOf(1f, (low - edge - 60) / d.h)

    private fun chart(c: UiShow.Chart) {
        val d = drawing(c); val scale = shrink(d)
        y += 4; keep(d.h * scale)
        canvas.save(); canvas.translate(edge, y); canvas.scale(scale, scale)
        fun ink(i: Ink) = when (i) { Ink.Red -> RED; Ink.Text -> INK; Ink.Soft -> SOFT; Ink.Rule -> RULE; Ink.Ground -> GROUND }
        fun brush(i: Ink, hollow: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink(i); if (hollow) { style = Paint.Style.STROKE; strokeWidth = 1.2f } }
        for (m in d.marks) when (m) {
            is Mark.Box -> canvas.drawRect(m.x, m.y, m.x + m.w, m.y + m.h, brush(m.ink, m.hollow))
            is Mark.Dot -> canvas.drawCircle(m.x, m.y, m.r, brush(m.ink, m.hollow))
            is Mark.Line -> canvas.drawPath(Path().apply { moveTo(m.x1, m.y1); lineTo(m.x2, m.y2) }, brush(m.ink, true).apply { strokeWidth = m.thick; if (m.dash.isNotEmpty()) pathEffect = DashPathEffect(m.dash.toFloatArray(), 0f) })
            is Mark.Words -> canvas.drawText(m.text, m.x, m.y, paint(m.size, m.bold, ink(m.ink)))
        }
        canvas.restore(); y += d.h * scale + 4
    }

    /** Nobody can tap paper, so the addresses behind words are printed at the end. */
    private fun links(all: List<Pair<String, String>>) {
        if (all.isEmpty()) return
        val title = layout("Links", paint(11f, bold = true), room)
        val rows = all.map { (t, url) -> layout(SpannableStringBuilder("$t: $url").apply { setSpan(Address(url), t.length + 2, length, 0) }, quiet, room) }
        // With less air above it, a short list may still find room under the text.
        val need = 8f + title.height + 4 + minOf(rows.first().height, 60)
        y += (low - y - need).coerceIn(4f, 16f)
        keep(need); line(y); y += 8
        text(title); y += 2
        rows.forEach { y += 2; text(it) }
    }

    private class Address(val url: String)

    private companion object {
        const val PAD = 10f
        val SIZES = listOf(11f, 10f, 9f)
        val SPACE = Regex("\\s+")
        val INK = Color.rgb(20, 20, 18)
        val SOFT = Color.rgb(87, 87, 78)
        val RED = Color.rgb(196, 45, 23)
        val RULE = Color.rgb(200, 197, 185)
        val GROUND = Color.rgb(242, 240, 233)
    }
}
