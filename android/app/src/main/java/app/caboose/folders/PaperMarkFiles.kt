package app.caboose.folders

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import app.caboose.docs.DocScan
import app.caboose.vision.Photo
import java.io.File

/**
 * The small pictures of the papers of folders: a photo cut to the middle, a PDF or a scan as the top of its first page. They are made on
 * the phone from the file it keeps, and live in the cache, which is in no backup. [tidy] deletes those whose paper is gone.
 */
object PaperMarkFiles {
    private const val DIR = "paper-marks"
    private fun dir(ctx: Context) = File(ctx.cacheDir, DIR)
    // The size and kind are in the name too: a row id can come back for another file once the first is deleted.
    private fun file(ctx: Context, f: FolderFile, w: Int, h: Int) = File(dir(ctx), "${f.id}-${f.size}-${f.mime.substringAfter('/')}-${w}x$h.png")

    /** The picture of [f], [w] by [h] pixels, or null for a kind without one, a file that is not here, or one that cannot be read. Call it away from the main thread. */
    fun get(ctx: Context, f: FolderFile, mark: Mark, w: Int, h: Int): Bitmap? {
        if (mark == Mark.ICON || w <= 0 || h <= 0) return null
        val kept = file(ctx, f, w, h)
        if (kept.isFile) BitmapFactory.decodeFile(kept.path)?.let { return it }
        val from = FolderFiles.file(ctx, f); if (!from.isFile) return null
        val b = runCatching { if (mark == Mark.PICTURE) picture(ctx, from, w, h) else page(from, w, h) }.getOrNull() ?: return null
        runCatching { dir(ctx).mkdirs(); kept.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }.onFailure { kept.delete() }
        return b
    }

    /** The middle of the photo, as large as fits. */
    private fun picture(ctx: Context, from: File, w: Int, h: Int): Bitmap {
        val all = Photo.decode(ctx, Uri.fromFile(from), maxOf(w, h) * 3)
        val s = maxOf(w.toFloat() / all.width, h.toFloat() / all.height)
        val cw = (w / s).toInt().coerceIn(1, all.width); val ch = (h / s).toInt().coerceIn(1, all.height)
        return Bitmap.createScaledBitmap(Bitmap.createBitmap(all, (all.width - cw) / 2, (all.height - ch) / 2, cw, ch), w, h, true)
    }

    /** The top of page 1 at the full width, where a letter has its letterhead and heading. A page that is lower than the mark gets white below. */
    private fun page(from: File, w: Int, h: Int): Bitmap = DocScan.opened(from) { r ->
        r.openPage(0).use { p ->
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
                b.eraseColor(Color.WHITE)
                val s = w.toFloat() / p.width.coerceAtLeast(1)
                p.render(b, null, Matrix().apply { setScale(s, s) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        }
    }

    /** Deletes the pictures of files that are not among [kept] any more. */
    fun tidy(ctx: Context, kept: Set<Long>) { dir(ctx).listFiles()?.forEach { if (it.name.substringBefore('-').toLongOrNull() !in kept) it.delete() } }

    /** What a paper shows in its row. */
    enum class Mark { PICTURE, PAGE, ICON }

    /** A picture shows itself and a PDF the top of its first page. A pass, words alone and any other kind keep the icon of their kind. */
    fun mark(mime: String?): Mark = when {
        mime == null -> Mark.ICON
        mime.startsWith("image/") -> Mark.PICTURE
        mime == FolderFile.PDF -> Mark.PAGE
        else -> Mark.ICON
    }
}
