package app.caboose.forms

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import app.caboose.docs.DocReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.time.LocalDate

/**
 * Draws the reference copy of a filled form as a compact PDF (one page when it fits).
 * Locked fields and signature boxes are strictly omitted via [FormRules.pdfFields].
 * Nothing is written on the original photo or into a PDF form.
 */
object FormPdf {
    private const val PAGE_W = 595
    private const val PAGE_H = 842
    private const val MARGIN = 36f
    private const val CONTENT_W = PAGE_W - MARGIN * 2

    private val INK = Color.rgb(20, 20, 18)
    private val SOFT = Color.rgb(87, 87, 78)
    private val RULE = Color.rgb(205, 201, 189)
    private val BOX_BG = Color.rgb(246, 243, 234)

    fun write(note: FormNote, mediaDir: File, out: OutputStream, today: LocalDate): Int {
        val fields = FormRules.pdfFields(note.fields)
        val doc = PdfDocument()
        var pageNum = 1
        var page: PdfDocument.Page? = null
        var y = MARGIN

        // Scale compactly so a typical 9-field form sits comfortably on one A4 page.
        val compact = fields.size in 6..12
        val bodySize = if (compact) 10.5f else 11.5f
        val labelSize = if (compact) 9.5f else 10.5f
        val metaSize = if (compact) 8.5f else 9.5f
        val cropMaxH = if (compact) 38f else 52f
        val cropW = if (compact) 88f else 110f
        val rowPad = if (compact) 6f else 8f
        val rowGap = if (compact) 5f else 7f

        fun paint(size: Float, bold: Boolean = false, color: Int = INK) =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size
                this.color = color
                typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }

        val titlePaint = paint(if (compact) 16f else 18f, bold = true)
        val labelPaint = paint(labelSize, bold = true)
        val valuePaint = paint(bodySize, bold = false)
        val metaPaint = paint(metaSize, bold = false, color = SOFT)
        val linePaint = Paint().apply { color = RULE; strokeWidth = 0.8f }
        val bgPaint = Paint().apply { color = BOX_BG }

        fun layout(text: String, tp: TextPaint, width: Float): StaticLayout =
            StaticLayout.Builder.obtain(text, 0, text.length, tp, width.toInt().coerceAtLeast(1))
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
                .setLineSpacing(0f, 1.15f)
                .setIncludePad(false)
                .build()

        fun startPage(): Canvas {
            val info = PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNum).create()
            val started = doc.startPage(info)
            page = started
            y = MARGIN
            return started.canvas
        }

        fun finishPage() {
            val p = page ?: return
            val foot = "Page $pageNum \u00B7 ${FormRules.formatDate(today)}"
            p.canvas.drawText(foot, (PAGE_W - metaPaint.measureText(foot)) / 2f, PAGE_H - MARGIN / 2f, metaPaint)
            doc.finishPage(p)
            page = null
        }

        try {
            var canvas = startPage()

            // Header
            val titleLayout = layout(note.title, titlePaint, CONTENT_W)
            canvas.save(); canvas.translate(MARGIN, y); titleLayout.draw(canvas); canvas.restore()
            y += titleLayout.height + 3f

            val metaParts = buildList {
                if (note.subtitle.isNotBlank()) add(note.subtitle)
                add(FormSay.pagesMeta(note.sourceKind, note.totalPages))
                add(FormRules.formatDate(today))
            }.joinToString(" \u00B7 ")
            val metaLayout = layout(metaParts, metaPaint, CONTENT_W)
            canvas.save(); canvas.translate(MARGIN, y); metaLayout.draw(canvas); canvas.restore()
            y += metaLayout.height + 3f

            val noteLayout = layout(FormSay.PDF_NOTE, metaPaint, CONTENT_W)
            canvas.save(); canvas.translate(MARGIN, y); noteLayout.draw(canvas); canvas.restore()
            y += noteLayout.height + 6f
            canvas.drawLine(MARGIN, y, PAGE_W - MARGIN, y, linePaint)
            y += 8f

            if (fields.isEmpty()) {
                val empty = layout("No copied or answered fields yet.", valuePaint, CONTENT_W)
                canvas.save(); canvas.translate(MARGIN, y); empty.draw(canvas); canvas.restore()
            } else {
                fields.forEach { f ->
                    val (primary, original) = FormRules.displayLabel(f, note.setLanguage, note.showOriginal)
                    val labelText = buildString {
                        if (note.totalPages > 1) append("P${f.page} #${f.number}  ")
                        append(primary)
                    }
                    val answer = if (f.state == FormState.AlreadyWritten) {
                        FormRules.displayHandwritten(f, note.showOriginal)
                    } else {
                        f.value
                    }
                    val source = buildList {
                        if (!original.isNullOrBlank()) add(original)
                        if (f.sourceLabel.isNotBlank()) add(f.sourceLabel)
                        if (f.state == FormState.AlreadyWritten) add(FormState.AlreadyWritten.label)
                    }.joinToString(" \u00B7 ")

                    val hasCrop = f.cropFile.isNotEmpty() && File(mediaDir, f.cropFile).isFile
                    val textX = if (hasCrop) MARGIN + cropW + 14f else MARGIN + 8f
                    val textW = (PAGE_W - MARGIN - 8f) - textX

                    val lLayout = layout(labelText, labelPaint, textW)
                    val vLayout = layout(answer, valuePaint, textW)
                    val sLayout = if (source.isNotBlank()) layout(source, metaPaint, textW) else null

                    val textH = lLayout.height + 2f + vLayout.height + (sLayout?.let { 2f + it.height } ?: 0f)
                    val rowH = maxOf(textH, if (hasCrop) cropMaxH else 0f) + rowPad * 2f

                    if (y + rowH > PAGE_H - MARGIN - 16f && y > MARGIN) {
                        finishPage()
                        pageNum++
                        canvas = startPage()
                    }

                    canvas.drawRect(MARGIN, y, PAGE_W - MARGIN, y + rowH, bgPaint)
                    canvas.drawLine(MARGIN, y + rowH, PAGE_W - MARGIN, y + rowH, linePaint)

                    if (hasCrop) {
                        val bmp = decodeScaled(File(mediaDir, f.cropFile), 320)
                        if (bmp != null) {
                            val scale = minOf(cropW / bmp.width.toFloat(), cropMaxH / bmp.height.toFloat())
                            val dw = bmp.width * scale
                            val dh = bmp.height * scale
                            val left = MARGIN + 6f + (cropW - dw) / 2f
                            val top = y + (rowH - dh) / 2f
                            canvas.drawBitmap(bmp, null, RectF(left, top, left + dw, top + dh), Paint(Paint.FILTER_BITMAP_FLAG))
                            bmp.recycle()
                        }
                    }

                    var ty = y + rowPad
                    canvas.save(); canvas.translate(textX, ty); lLayout.draw(canvas); canvas.restore()
                    ty += lLayout.height + 2f
                    canvas.save(); canvas.translate(textX, ty); vLayout.draw(canvas); canvas.restore()
                    ty += vLayout.height + 2f
                    if (sLayout != null) {
                        canvas.save(); canvas.translate(textX, ty); sLayout.draw(canvas); canvas.restore()
                    }

                    y += rowH + rowGap
                }
            }

            finishPage()
            val raw = ByteArrayOutputStream().also { doc.writeTo(it) }.toByteArray()
            out.write(DocReader.stripPdfMetadata(raw, keepTitle = false))
            return pageNum
        } finally {
            page?.let { doc.finishPage(it) }
            doc.close()
        }
    }

    private fun decodeScaled(file: File, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}
