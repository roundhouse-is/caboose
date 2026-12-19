package app.caboose.folders

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.text.TextPaint
import android.text.TextUtils
import app.caboose.docs.DocScan
import app.caboose.mail.MailText
import app.caboose.share.ChatPdf
import app.caboose.share.Paper
import app.caboose.share.PdfSheet
import app.caboose.vision.Photo
import java.io.File

/** Writes a [FolderBook] with the pages of its papers. Everything is drawn on the phone. */
internal object FolderPdf {
    /** Pages of papers in one document. With more, few apps could pass it on. */
    const val MOST = 60
    private const val SCALE = 2f

    /** A pass is a code for one person, and is never put in. */
    fun can(p: FolderMail, files: List<FolderFile>) = files.firstOrNull { it.id == p.file }?.let { it.mime != FolderFile.PASS } ?: p.text.isNotBlank()

    /** Deletes page pictures left by a read that was cut off. Called at each start. */
    fun clearPages(ctx: Context) = clearPages(ctx.cacheDir)

    internal fun clearPages(cache: File) {
        cache.listFiles()?.filter { it.name.startsWith("folder-pages-") }?.forEach { it.deleteRecursively() }
    }

    /** Writes the document to [out] and gives what did not fit, or a blank. */
    fun write(ctx: Context, name: String, book: FolderBook, files: List<FolderFile>, out: File, alive: () -> Unit): String =
        writeSheets(ctx, name, book.pieces(), book.chosen, files, out, alive)

    /** Writes any list of [pieces] with appended numbered [chosen] paper sheets to [out]. */
    fun writeSheets(
        ctx: Context,
        name: String,
        pieces: List<app.caboose.share.Piece>,
        chosen: List<Pair<Int, FolderMail>>,
        files: List<FolderFile>,
        out: File,
        alive: () -> Unit,
    ): String {
        val dir = File(ctx.cacheDir, "folder-pages-${System.nanoTime()}").apply { mkdirs() }; val sheets = ArrayList<PdfSheet>(); val lost = ArrayList<String>(); val paper = Paper.here()
        try {
            for ((n, p) in chosen) {
                val f = files.firstOrNull { it.id == p.file && it.mime != FolderFile.PASS } ?: continue; val from = FolderFiles.file(ctx, f); val title = "$n. ${p.subject}"
                try {
                    if (f.mime != FolderFile.PDF) {
                        if (sheets.size >= MOST) { lost += p.subject; continue }
                        val b = Photo.decode(ctx, Uri.fromFile(from), 1600)
                        sheets += sheet(dir, sheets.size, paper, title, "", b.width, b.height) { c, to -> c.drawBitmap(b, null, to, Paint(Paint.FILTER_BITMAP_FLAG)) }; b.recycle()
                    } else DocScan.opened(from) { r ->
                        val all = r.pageCount
                        for (i in 0 until all) {
                            alive(); if (sheets.size >= MOST) { lost += p.subject; break }
                            sheets += r.openPage(i).use { page -> sheet(dir, sheets.size, paper, title, if (all > 1) "page ${i + 1} of $all" else "", page.width, page.height, if (i == 0) title else "") { c, to ->
                                // The renderer draws on a bitmap only.
                                val b = Bitmap.createBitmap(to.width().toInt().coerceAtLeast(1), to.height().toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888); b.eraseColor(Color.WHITE)
                                page.render(b, null, Matrix().apply { setScale(b.width / page.width.toFloat(), b.height / page.height.toFloat()) }, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                c.drawBitmap(b, to.left, to.top, null); b.recycle()
                            } }
                        }
                    }
                } catch (e: java.io.IOException) { lost += p.subject } catch (e: SecurityException) { lost += p.subject }
            }
            out.outputStream().use { ChatPdf(alive, paper).book(name, pieces, sheets, it) }
        } finally { dir.deleteRecursively() }
        return if (lost.isEmpty()) "" else "Not or only partly in it: ${lost.distinct().joinToString(", ")}. A document has room for $MOST pages of papers."
    }

    /** One page: [title] on top, and under it what [draw] puts into the place it gets, as large as its [w] and [h] allow. */
    private fun sheet(dir: File, i: Int, paper: Paper, title: String, part: String, w: Int, h: Int, mark: String = title, draw: (Canvas, RectF) -> Unit): PdfSheet {
        val side = w > h; val pw = if (side) paper.h else paper.w; val ph = if (side) paper.w else paper.h
        val b = Bitmap.createBitmap((pw * SCALE).toInt(), (ph * SCALE).toInt(), Bitmap.Config.ARGB_8888)
        try {
            b.eraseColor(Color.WHITE); val c = Canvas(b); val edge = 28 * SCALE; val top = 48 * SCALE
            val ink = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(87, 87, 78); textSize = 10 * SCALE }
            val right = if (part.isEmpty()) 0f else ink.measureText(part) + 12 * SCALE
            c.drawText(TextUtils.ellipsize(MailText.clean(title), ink, b.width - 2 * edge - right, TextUtils.TruncateAt.MIDDLE).toString(), edge, 30 * SCALE, ink)
            if (part.isNotEmpty()) c.drawText(part, b.width - edge - ink.measureText(part), 30 * SCALE, ink)
            val scale = minOf((b.width - 2 * edge) / w, (b.height - top - edge) / h); val x = (b.width - w * scale) / 2
            draw(c, RectF(x, top, x + w * scale, top + h * scale))
            val f = File(dir, "$i.jpg"); f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 82, it) }
            return PdfSheet(f, pw, ph, mark)
        } finally { b.recycle() }
    }
}
