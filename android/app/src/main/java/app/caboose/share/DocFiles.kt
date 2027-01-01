package app.caboose.share

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.util.Base64
import app.caboose.documents.DocExport
import app.caboose.documents.DocForm
import app.caboose.documents.DocHtml
import app.caboose.documents.DocKind
import app.caboose.documents.DocPictures
import app.caboose.page.PagePicture
import app.caboose.page.PageSource
import app.caboose.page.pagePdf
import app.caboose.ui.DocPage
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import kotlin.concurrent.thread

/** Writes a document in one of its forms. [dir] holds the pictures of its chat. */
internal class DocFiles(private val ctx: Context, private val p: DocPage, private val dir: File) {
    private fun find(name: String) = File(dir, name).takeIf { it.isFile }

    fun write(form: DocForm, out: OutputStream, alive: () -> Unit = {}, paper: Paper = Paper.here()): Int {
        when (form) {
            DocForm.Pdf -> return if (p.kind == DocKind.WEB) paged(out, paper) else ChatPdf(alive, paper, ::find).document(p.name, p.kind, p.text, out)
            DocForm.Web -> out.write((if (p.kind == DocKind.WEB) PageSource(p.text, p.name).alone { inside(it) } else DocHtml.page(p.name, p.kind, p.text, ::wide, { inside(DocPictures.name(it)) })).toByteArray())
            DocForm.Table -> out.write(DocExport.csv(p.text).toByteArray())
            DocForm.Markdown -> out.write(DocExport.markdown(p.name, p.text).toByteArray())
            DocForm.Text -> out.write(DocExport.text(p.name, p.kind, p.text).toByteArray())
        }
        return 1
    }

    /** A web page is laid out by the engine that shows it. */
    private fun paged(out: OutputStream, paper: Paper): Int {
        val f = File.createTempFile("page", ".pdf", ctx.cacheDir)
        try {
            val size = PrintAttributes.MediaSize("page", "page", paper.w * 1000 / 72, paper.h * 1000 / 72)
            runBlocking { pagePdf(ctx, source(p, dir), f, size) }
            out.write(app.caboose.docs.DocReader.stripPdfMetadata(f.readBytes(), keepTitle = false))
            return PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)).use { it.pageCount }
        } finally { f.delete() }
    }

    private val pen = Paint()
    private fun wide(s: String, size: Float, bold: Boolean): Float { pen.textSize = size; pen.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT; return pen.measureText(s) }

    /** The picture is drawn anew, because the file of a photo can tell where and with what it was taken. */
    private fun inside(name: String): String? {
        val f = find(name) ?: return null
        val b = read(f.path, 1600) ?: return null
        val clear = b.hasAlpha(); val o = ByteArrayOutputStream()
        b.compress(if (clear) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 85, o)
        return "data:image/${if (clear) "png" else "jpeg"};base64," + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP)
    }

    companion object {
        /** A web page with the pictures of the chat that it names. One that was deleted leaves a gap. */
        fun source(p: DocPage, dir: File) = PageSource(p.text, p.name, DocPictures.used(p.text).distinct().associateWith { n ->
            val f = File(dir, n)
            if (f.isFile) PagePicture("image/*", app.caboose.vision.ImageMeta.strip(f.readBytes())) else PagePicture("image/svg+xml", Base64.decode(PageSource.NOTHING.substringAfter(','), Base64.DEFAULT))
        })

        fun read(path: String, most: Int): Bitmap? {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(path, o)
            var s = 1; while (maxOf(o.outWidth, o.outHeight) / s > most) s *= 2
            val raw = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
            return app.caboose.vision.ImageMeta.applyExifOrientation(File(path), raw)
        }

        /** Hands the pages to the print service of Android, drawn for the paper that is picked there. [ctx] is the screen. */
        fun print(ctx: Context, p: DocPage, dir: File) {
            (ctx.getSystemService(Context.PRINT_SERVICE) as PrintManager).print(ChatText.fileName(p.name), Pages(DocFiles(ctx.applicationContext, p, dir), ChatText.fileName(p.name)), null)
        }
    }

    private class Pages(private val doc: DocFiles, private val name: String) : PrintDocumentAdapter() {
        @Volatile private var bytes = ByteArray(0)

        override fun onLayout(old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal, done: LayoutResultCallback, extras: Bundle?) {
            val size = new.mediaSize
            val paper = if (size == null) Paper.here() else Paper(size.widthMils * 72 / 1000, size.heightMils * 72 / 1000, turns = false)
            thread {
                try {
                    val o = ByteArrayOutputStream(); val n = doc.write(DocForm.Pdf, o, { if (cancel.isCanceled) throw InterruptedException() }, paper)
                    bytes = o.toByteArray()
                    done.onLayoutFinished(PrintDocumentInfo.Builder("$name.pdf").setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(n).build(), old != new)
                } catch (_: InterruptedException) { done.onLayoutCancelled() } catch (_: Exception) { done.onLayoutFailed("The pages could not be made.") }
            }
        }

        override fun onWrite(pages: Array<out PageRange>, to: ParcelFileDescriptor, cancel: CancellationSignal, done: WriteResultCallback) {
            val b = bytes
            thread {
                try { ParcelFileDescriptor.AutoCloseOutputStream(to).use { it.write(b) }; done.onWriteFinished(arrayOf(PageRange.ALL_PAGES)) }
                catch (_: Exception) { if (cancel.isCanceled) done.onWriteCancelled() else done.onWriteFailed("The pages could not be made.") }
            }
        }
    }
}
