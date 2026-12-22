package app.caboose.docs

import android.content.Context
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

    /**
     * The runs of [contents] with boxes, so the cells of a table row stay on one line. A platform may give no boxes with the text; then
     * the place of each line is asked of [search] once for each distinct line.
     */
    private fun arrange(contents: List<PdfRows.Run>, search: (String) -> List<PdfRows.Box>): String {
        // A platform that gives no boxes with the words may give the cells of a table in column order. Place each line on its first free match,
        // so a short cell such as "09.02." does not take the place of the same signs inside a longer line above it.
        if (contents.isNotEmpty() && contents.none { it.boxes.isNotEmpty() }) {
            val occupied = ArrayList<PdfRows.Box>()
            fun free(b: PdfRows.Box) = occupied.none { b.left < it.right && it.left < b.right && b.top < it.bottom && it.top < b.bottom }
            val out = ArrayList<PdfRows.Run>()
            for (c in contents) for (raw in c.text.split('\n')) {
                val line = raw.trim(); if (line.isEmpty()) continue
                val boxes = runCatching { search(line) }.getOrNull().orEmpty()
                val pick = boxes.firstOrNull(::free)
                if (pick != null) occupied += pick
                out += PdfRows.Run(line, listOfNotNull(pick))
            }
            return PdfRows.text(out)
        }
        val out = ArrayList<PdfRows.Run>(); val cache = HashMap<String, List<PdfRows.Box>>(); val used = HashMap<String, Int>()
        fun locate(s: String): PdfRows.Box? {
            if (s.isEmpty()) return null
            val all = cache.getOrPut(s) { runCatching { search(s) }.getOrNull().orEmpty() }
            if (all.isEmpty()) return null
            val i = used.getOrDefault(s, 0); used[s] = i + 1
            return all[i % all.size]
        }
        for (c in contents) {
            if (c.boxes.isNotEmpty()) { out += c; continue }
            for (raw in c.text.split('\n')) {
                val line = raw.trim(); if (line.isEmpty()) continue
                out += PdfRows.Run(line, listOfNotNull(locate(line)))
            }
        }
        return PdfRows.text(out)
    }

    @RequiresApi(35)
    private fun new(fd: ParcelFileDescriptor, step: (Int, Int) -> Unit) = PdfRenderer(fd).use { r -> collect(r.pageCount, step) { i -> r.openPage(i).use { p ->
        val contents = p.textContents.map { c -> PdfRows.Run(c.text, c.bounds.orEmpty().map { b -> PdfRows.Box(b.left, b.top, b.right, b.bottom) }) }
        arrange(contents) { s -> p.searchText(s).mapNotNull { m -> val rects = m.bounds.orEmpty(); if (rects.isEmpty()) null else PdfRows.Box(rects.minOf { it.left }, rects.minOf { it.top }, rects.maxOf { it.right }, rects.maxOf { it.bottom }) } }
    } } }

    @RequiresExtension(extension = Build.VERSION_CODES.S, version = 13)
    internal fun old(fd: ParcelFileDescriptor, step: (Int, Int) -> Unit) = PdfRendererPreV(fd).use { r -> collect(r.pageCount, step) { i -> r.openPage(i).use { p ->
        val contents = p.textContents.map { c -> PdfRows.Run(c.text, c.bounds.orEmpty().map { b -> PdfRows.Box(b.left, b.top, b.right, b.bottom) }) }
        arrange(contents) { s -> p.searchText(s).mapNotNull { m -> val rects = m.bounds.orEmpty(); if (rects.isEmpty()) null else PdfRows.Box(rects.minOf { it.left }, rects.minOf { it.top }, rects.maxOf { it.right }, rects.maxOf { it.bottom }) } }
    } } }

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

    /** [name] and [mime] are given for a shared file, whose copy has neither. [room] is how many more attachments fit, [vision] whether the chat model can see, [later] whether it can ask for a page while it answers, [page] a file with that ending for what goes along. */
    suspend fun load(ctx: Context, uri: Uri, name: String?, mime: String?, room: Int, vision: Boolean, later: Boolean, page: (String) -> File, /** Hears the PDF itself with the id of its text, while the copy is still there. */ keep: (String, File) -> Unit = { _, _ -> }, step: (Reading) -> Unit): Loaded = withContext(Dispatchers.IO) {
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
            val words = text != null && text.pages.any { it.isNotBlank() }
            if (kind != FileKind.Pdf) return@withContext if (words) Loaded.Ok(listOf(Attachment.Doc(shown, text!!))) else Loaded.No("$shown has no words in it.")
            val why = if (words) "" else if (text == null) "This Android version cannot read the words in a PDF." else "$shown is a scan without words."
            if (!vision) return@withContext if (words) Loaded.Ok(listOf(Attachment.Doc(shown, text!!).also { keep(it.id, copy) })) else Loaded.No("$why The chat model cannot read pictures, so it cannot read this file.")
            val doc = text ?: DocText(DocText.PAGE, DocScan.opened(copy) { List(it.pageCount) { "" } })
            val bare = doc.pages.indices.filter { doc.pages[it].isBlank() }; val id = DocMessage.id().also { keep(it, copy) }; val most = minOf(PDF_PAGES, room)
            // The file itself takes a place when it goes too: for its words, or for the pages that do not fit.
            val shots = pictures(copy, shown, bare, if (words || later && bare.size > most) minOf(PDF_PAGES, room - 1) else most, id, page)
            val kept = later && shots.left
            if (kept) page("pdf").let { to -> copy.copyTo(to); return@withContext Loaded.Ok(listOf(Attachment.Doc(shown, doc.with(emptyList()), id, to)) + shots.items, laterNote(why, shots.pages)) }
            if (words) Loaded.Ok(listOf(Attachment.Doc(shown, doc, id)) + shots.items, bareNote(shots.pages)) else Loaded.Ok(shots.items, "$why ${scanNote(shots.pages.size, doc.total)}")
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: DocFault) { Loaded.No(e.message!!.replace("This file", shown))
        } catch (e: SecurityException) { Loaded.No(if (kind == FileKind.Pdf) DocOffice.LOCKED.replace("This file", shown) else "Could not open $shown.")
        } catch (e: OutOfMemoryError) { Loaded.No("$shown is too large to read on this phone.")
        } catch (e: Exception) { Loaded.No("$shown is damaged and cannot be read.")
        } finally { copy.delete() }
    }

    /** Those of the pages [want] that show something, as pictures, up to [max]. [left]: not all of them were looked at. */
    private class Shots(val items: List<Attachment.Image>, val left: Boolean) { val pages = items.map { it.page } }
    private fun pictures(f: File, name: String, want: List<Int>, max: Int, id: String, page: (String) -> File): Shots = DocScan.opened(f) { r ->
        val out = mutableListOf<Attachment.Image>(); var next = 0
        while (next < want.size && out.size < max) {
            val p = want[next++]
            DocScan.draw(r, p)?.let { b -> val to = page("jpg"); to.writeBytes(b); out += Attachment.Image(Uri.fromFile(to), "$name p${p + 1}", id, p + 1) }
        }
        Shots(out, next < want.size)
    }

    /** [sent] are the numbers of the pages without words that go as pictures. */
    internal fun bareNote(sent: List<Int>): String = when (sent.size) {
        0 -> ""
        1 -> "Page ${sent[0]} has no words, so it goes as a picture."
        else -> "${DocTool.list(sent, DocText.PAGE).replaceFirstChar { it.uppercase() }} have no words, so they go as pictures."
    }

    /** For a file whose other pages can be asked for. [why] says what the file is, blank when it has words on some pages. */
    internal fun laterNote(why: String, sent: List<Int>): String = "$why ".trimStart() + when (sent.size) {
        0 -> if (why.isEmpty()) "Pages without words are read when an answer needs them." else "Its pages are read when an answer needs them."
        1 -> "Page ${sent[0]} goes as a picture now. The others are read when an answer needs them."
        else -> "${DocTool.list(sent, DocText.PAGE).replaceFirstChar { it.uppercase() }} go as pictures now. The others are read when an answer needs them."
    }
    /** For a scan of which [n] of [total] pages go and nothing more. */
    internal fun scanNote(n: Int, total: Int): String = when { n == 0 -> "Its pages are empty."; total == 1 -> "Its page goes as a picture."; n == 1 -> "Only 1 of $total pages goes, as a picture."; n < total -> "Only $n of $total pages go, as pictures."; else -> "Its $n pages go as pictures." }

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
