package app.caboose.docs

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.PdfRendererPreV
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import android.provider.OpenableColumns
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresExtension
import app.caboose.agent.HtmlText
import app.caboose.agent.TempChat
import app.caboose.ui.Attachment
import app.caboose.ui.FileKind
import app.caboose.ui.PDF_PAGES
import app.caboose.ui.classify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

sealed interface Loaded {
    data class Ok(val items: List<Attachment>, val note: String = "") : Loaded
    data class No(val why: String) : Loaded
}

/** A file being read. [total] is 0 while that is not known. */
data class Reading(val name: String, val page: Int = 0, val total: Int = 0) {
    val line get() = "Reading $name" + if (total > 0) ", page $page of $total" else ""
}

/** The words of a PDF come from Android itself, see docs/architecture/documents.md. */
object PdfWords {
    /** Android 15, and Android 12 to 14 with the update that Google Play brings. Older ones can only draw a page. */
    val able: Boolean get() = Build.VERSION.SDK_INT >= 35 || updated
    private val updated get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13

    fun read(fd: ParcelFileDescriptor, step: (Int, Int) -> Unit): DocText = when {
        Build.VERSION.SDK_INT >= 35 -> new(fd, step)
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13 -> old(fd, step)
        else -> throw DocFault("This Android version cannot read the words in a PDF.")
    }

    @RequiresApi(35)
    private fun new(fd: ParcelFileDescriptor, step: (Int, Int) -> Unit) = PdfRenderer(fd).use { r -> collect(r.pageCount, step) { i -> r.openPage(i).use { p -> p.textContents.joinToString("\n") { it.text } } } }

    @RequiresExtension(extension = Build.VERSION_CODES.S, version = 13)
    internal fun old(fd: ParcelFileDescriptor, step: (Int, Int) -> Unit) = PdfRendererPreV(fd).use { r -> collect(r.pageCount, step) { i -> r.openPage(i).use { p -> p.textContents.joinToString("\n") { it.text } } } }

    private fun collect(total: Int, step: (Int, Int) -> Unit, page: (Int) -> String): DocText {
        val out = ArrayList<String>(); var chars = 0
        for (i in 0 until total) {
            step(i + 1, total)
            val t = page(i); chars += t.length
            if (chars > DocText.MAX_CHARS) break
            out += t
        }
        return DocText.ofPages(out, total)
    }
}

/** Turns a picked or shared file into what can be attached. All of it happens on the phone and away from the screen's thread. */
object DocReader {
    private const val MAX_FILE = 60L * 1024 * 1024
    private const val MAX_TEXT = 8 * 1024 * 1024

    private fun named(ctx: Context, uri: Uri): String =
        runCatching { ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()
            ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"

    /** [name] and [mime] are given for a shared file, whose copy has neither. [room] is how many more attachments fit, [vision] whether the chat model can see, [page] the file for each page picture. */
    suspend fun load(ctx: Context, uri: Uri, name: String?, mime: String?, room: Int, vision: Boolean, page: () -> File, step: (Reading) -> Unit): Loaded = withContext(Dispatchers.IO) {
        val shown = DocMessage.name(name?.ifBlank { null } ?: named(ctx, uri))
        val kind = classify(mime ?: ctx.contentResolver.getType(uri), shown)
        if (kind == FileKind.Image) return@withContext if (vision) Loaded.Ok(listOf(Attachment.Image(uri, shown))) else Loaded.No("This model cannot read images.")
        if (kind == FileKind.Unsupported) return@withContext Loaded.No(refusal(shown))
        step(Reading(shown))
        // A zip and a PDF are read out of order, which a file from a cloud app does not allow.
        val copy = File(ctx.cacheDir, "${TempChat.SHARED}doc-${System.nanoTime()}")
        val alive = { coroutineContext.ensureActive() }
        try {
            val fits = (ctx.contentResolver.openInputStream(uri) ?: throw DocFault("Could not open $shown.")).use { inp -> copy.outputStream().use { out -> copyUpTo(inp, out, MAX_FILE, alive) } }
            if (!fits) throw DocFault("$shown is larger than 60 MB.")
            val text = when (kind) {
                FileKind.Pdf -> if (!PdfWords.able) null else ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfWords.read(fd) { p, n -> alive(); step(Reading(shown, p, n)) } }
                FileKind.Word -> DocOffice.docx(copy, alive)
                FileKind.OpenText -> DocOffice.odt(copy, alive)
                FileKind.Sheet -> DocOffice.xlsx(copy, alive)
                FileKind.Rich -> DocOffice.rtf(String(head(copy), Charsets.ISO_8859_1), alive)
                FileKind.Html -> DocText.ofLines(HtmlText.file(DocOffice.decode(head(copy))))
                else -> head(copy).let { b -> val t = DocOffice.decode(b); DocText.ofLines(t.take(DocText.MAX_CHARS), t.length > DocText.MAX_CHARS || copy.length() > b.size) }
            }
            when {
                text != null && text.pages.any { it.isNotBlank() } -> Loaded.Ok(listOf(Attachment.Doc(shown, text)))
                kind != FileKind.Pdf -> Loaded.No("$shown has no words in it.")
                else -> pictures(copy, shown, room, vision, page, if (text == null) "This Android version cannot read the words in a PDF." else "$shown is a scan without words.")
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: DocFault) { Loaded.No(e.message!!.replace("This file", shown))
        } catch (e: SecurityException) { Loaded.No(if (kind == FileKind.Pdf) DocOffice.LOCKED.replace("This file", shown) else "Could not open $shown.")
        } catch (e: OutOfMemoryError) { Loaded.No("$shown is too large to read on this phone.")
        } catch (e: Exception) { Loaded.No("$shown is damaged and cannot be read.")
        } finally { copy.delete() }
    }

    /** The old way, for a PDF that has no words to take. */
    private fun pictures(f: File, name: String, room: Int, vision: Boolean, page: () -> File, why: String): Loaded {
        if (!vision) return Loaded.No("$why The chat model cannot read pictures, so it cannot read this file.")
        val out = mutableListOf<Attachment>(); var total = 0
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { r ->
            total = r.pageCount
            for (p in 0 until minOf(total, PDF_PAGES, room)) r.openPage(p).use { sheet ->
                val s = 1400f / maxOf(sheet.width, sheet.height)
                val bmp = Bitmap.createBitmap((sheet.width * s).toInt().coerceAtLeast(1), (sheet.height * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                bmp.eraseColor(android.graphics.Color.WHITE)
                sheet.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                val to = page()
                to.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                out += Attachment.Image(Uri.fromFile(to), "$name p${p + 1}")
            }
        } }
        val n = out.size
        return Loaded.Ok(out, "$why " + if (n == total) (if (n == 1) "Its page goes as a picture." else "Its $n pages go as pictures.") else "Only the first $n of $total pages go, as pictures.")
    }

    internal fun refusal(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "doc", "dot" -> "$name is an old Word file. Save it as .docx or PDF and attach that."
        "xls" -> "$name is an old Excel file. Save it as .xlsx or PDF and attach that."
        "ppt", "pptx", "odp", "key", "pages", "numbers", "ods", "epub" -> "Caboose cannot read this kind of file. Save $name as PDF and attach that."
        else -> "Caboose reads PDF, Word, Excel, OpenDocument, RTF, web and text files, and pictures. $name is none of those."
    }

    private fun head(f: File): ByteArray = f.inputStream().use { i -> val out = java.io.ByteArrayOutputStream(); copyUpTo(i, out, MAX_TEXT.toLong()) {}; out.toByteArray() }
    /** False when there was more. */
    private fun copyUpTo(i: java.io.InputStream, o: java.io.OutputStream, max: Long, alive: () -> Unit): Boolean {
        val b = ByteArray(64 * 1024); var n = 0L
        while (true) { val r = i.read(b); if (r < 0) return true; alive(); val w = minOf(r.toLong(), max - n).toInt(); o.write(b, 0, w); n += w; if (w < r) return false }
    }
}
