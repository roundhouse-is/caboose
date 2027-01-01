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
            if (kept) page("pdf").let { to -> copyStrippedPdf(copy, to); return@withContext Loaded.Ok(listOf(Attachment.Doc(shown, doc.with(emptyList()), id, to)) + shots.items, laterNote(why, shots.pages)) }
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

    /** Writes [src] to [dest] with PDF Info and XMP metadata scrubbed, leaving original [src] untouched. */
    internal fun copyStrippedPdf(src: File, dest: File) {
        val bytes = src.readBytes()
        if (PdfMetaScrub.isPdf(bytes)) PdfMetaScrub.scrubInPlace(bytes, keepTitle = false)
        dest.writeBytes(bytes)
    }

    /**
     * Scrubs PDF Info dictionary entries (optionally preserving `/Title`) and XMP `/Metadata`
     * streams in place using ASCII spaces so all xref byte offsets stay valid.
     * Skips binary `stream ... endstream` payloads to avoid corrupting content or image streams.
     */
    internal fun stripPdfMetadata(bytes: ByteArray, keepTitle: Boolean = false): ByteArray {
        if (!PdfMetaScrub.isPdf(bytes)) return bytes
        val out = bytes.copyOf()
        PdfMetaScrub.scrubInPlace(out, keepTitle)
        return out
    }

    private object PdfMetaScrub {
        private const val SPACE: Byte = 0x20
        private data class DictEntry(val key: String, val keyStart: Int, val valStart: Int, val valEnd: Int)
        private data class ObjRef(val objNum: Int, val end: Int)
        private data class InfoRef(val objNum: Int, val entryStart: Int, val entryEnd: Int)

        fun isPdf(b: ByteArray): Boolean = b.size >= 5 && matchesAt(b, 0, "%PDF-")

        private fun isWs(c: Int) = c == 0x00 || c == 0x09 || c == 0x0A || c == 0x0C || c == 0x0D || c == 0x20
        private fun isDelim(c: Int) = c == '('.code || c == ')'.code || c == '<'.code || c == '>'.code ||
            c == '['.code || c == ']'.code || c == '{'.code || c == '}'.code || c == '/'.code || c == '%'.code
        private fun isSep(c: Int) = isWs(c) || isDelim(c)
        private fun isDigit(c: Int) = c in '0'.code..'9'.code
        private fun byteAt(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
        private fun ascii(b: ByteArray, start: Int, end: Int) = String(b, start, (end - start).coerceAtLeast(0), Charsets.ISO_8859_1)

        private fun matchesAt(b: ByteArray, pos: Int, s: String): Boolean {
            if (pos < 0 || pos + s.length > b.size) return false
            for (i in s.indices) if (byteAt(b, pos + i) != s[i].code) return false
            return true
        }

        private fun skipWsAndComments(b: ByteArray, from: Int): Int {
            var i = from
            while (i < b.size) {
                val c = byteAt(b, i)
                when {
                    isWs(c) -> i++
                    c == '%'.code -> {
                        i++
                        while (i < b.size) {
                            val e = byteAt(b, i)
                            i++
                            if (e == 0x0A || e == 0x0D) break
                        }
                    }
                    else -> return i
                }
            }
            return i
        }

        private fun parseUint(b: ByteArray, from: Int): Pair<Int, Int>? {
            var i = from
            if (i >= b.size || !isDigit(byteAt(b, i))) return null
            var v = 0
            while (i < b.size && isDigit(byteAt(b, i))) {
                val d = byteAt(b, i) - '0'.code
                if (v > (Int.MAX_VALUE - d) / 10) return null
                v = v * 10 + d
                i++
            }
            return v to i
        }

        private fun skipLiteralString(b: ByteArray, start: Int): Int {
            var i = start + 1
            var depth = 1
            while (i < b.size) {
                val c = byteAt(b, i)
                when (c) {
                    '\\'.code -> i += if (i + 1 < b.size) 2 else 1
                    '('.code -> { depth++; i++ }
                    ')'.code -> { depth--; i++; if (depth == 0) return i }
                    else -> i++
                }
            }
            return -1
        }

        private fun skipHexString(b: ByteArray, start: Int): Int {
            var i = start + 1
            while (i < b.size) {
                if (byteAt(b, i) == '>'.code) return i + 1
                i++
            }
            return -1
        }

        private fun skipName(b: ByteArray, start: Int): Int {
            var i = start + 1
            while (i < b.size && !isSep(byteAt(b, i))) i++
            return i
        }

        private fun findDictEnd(b: ByteArray, start: Int): Int {
            if (!matchesAt(b, start, "<<")) return -1
            var i = start + 2
            var depth = 1
            while (i < b.size) {
                val c = byteAt(b, i)
                when {
                    c == '%'.code -> {
                        i++
                        while (i < b.size) {
                            val e = byteAt(b, i++)
                            if (e == 0x0A || e == 0x0D) break
                        }
                    }
                    c == '('.code -> {
                        val next = skipLiteralString(b, i)
                        if (next < 0) return -1
                        i = next
                    }
                    c == '<'.code && i + 1 < b.size && byteAt(b, i + 1) == '<'.code -> { depth++; i += 2 }
                    c == '>'.code && i + 1 < b.size && byteAt(b, i + 1) == '>'.code -> { depth--; i += 2; if (depth == 0) return i }
                    c == '<'.code -> {
                        val next = skipHexString(b, i)
                        if (next < 0) return -1
                        i = next
                    }
                    else -> i++
                }
            }
            return -1
        }

        private fun skipArray(b: ByteArray, start: Int): Int {
            var i = start + 1
            var depth = 1
            while (i < b.size) {
                val c = byteAt(b, i)
                when {
                    c == '%'.code -> {
                        i++
                        while (i < b.size) {
                            val e = byteAt(b, i++)
                            if (e == 0x0A || e == 0x0D) break
                        }
                    }
                    c == '('.code -> {
                        val next = skipLiteralString(b, i)
                        if (next < 0) return -1
                        i = next
                    }
                    c == '<'.code && i + 1 < b.size && byteAt(b, i + 1) == '<'.code -> {
                        val next = findDictEnd(b, i)
                        if (next < 0) return -1
                        i = next
                    }
                    c == '<'.code -> {
                        val next = skipHexString(b, i)
                        if (next < 0) return -1
                        i = next
                    }
                    c == '['.code -> { depth++; i++ }
                    c == ']'.code -> { depth--; i++; if (depth == 0) return i }
                    else -> i++
                }
            }
            return -1
        }

        private fun readRef(b: ByteArray, start: Int): ObjRef? {
            val obj = parseUint(b, start) ?: return null
            val ws1 = skipWsAndComments(b, obj.second)
            if (ws1 == obj.second) return null
            val gen = parseUint(b, ws1) ?: return null
            val ws2 = skipWsAndComments(b, gen.second)
            if (ws2 == gen.second || ws2 >= b.size || byteAt(b, ws2) != 'R'.code) return null
            val end = ws2 + 1
            if (end < b.size && !isSep(byteAt(b, end))) return null
            return ObjRef(obj.first, end)
        }

        private fun readValueEnd(b: ByteArray, start: Int): Int {
            if (start >= b.size) return -1
            val c = byteAt(b, start)
            return when {
                matchesAt(b, start, "<<") -> findDictEnd(b, start)
                c == '<'.code -> skipHexString(b, start)
                c == '('.code -> skipLiteralString(b, start)
                c == '['.code -> skipArray(b, start)
                c == '/'.code -> skipName(b, start)
                isDigit(c) -> readRef(b, start)?.end ?: run {
                    var i = start
                    while (i < b.size && !isSep(byteAt(b, i))) i++
                    i
                }
                else -> {
                    var i = start
                    while (i < b.size && !isSep(byteAt(b, i))) i++
                    i
                }
            }
        }

        private fun parseDictEntries(b: ByteArray, dictStart: Int, dictEnd: Int): List<DictEntry> {
            val limit = dictEnd - 2
            val out = mutableListOf<DictEntry>()
            var i = skipWsAndComments(b, dictStart + 2)
            while (i < limit) {
                if (byteAt(b, i) != '/'.code) break
                val keyEnd = skipName(b, i)
                val key = ascii(b, i, keyEnd)
                val valStart = skipWsAndComments(b, keyEnd)
                val valEnd = readValueEnd(b, valStart)
                if (valEnd <= valStart || valEnd > limit) break
                out += DictEntry(key, i, valStart, valEnd)
                i = skipWsAndComments(b, valEnd)
            }
            return out
        }

        private fun matchObjHeader(b: ByteArray, start: Int): Pair<Int, Int>? {
            val obj = parseUint(b, start) ?: return null
            val ws1 = skipWsAndComments(b, obj.second)
            if (ws1 == obj.second) return null
            val gen = parseUint(b, ws1) ?: return null
            val ws2 = skipWsAndComments(b, gen.second)
            if (ws2 == gen.second || !matchesAt(b, ws2, "obj")) return null
            val end = ws2 + 3
            if (end < b.size && !isSep(byteAt(b, end))) return null
            return obj.first to end
        }

        private fun findStreamBounds(b: ByteArray, afterDict: Int, directLength: Int?): Triple<Int, Int, Int>? {
            if (!matchesAt(b, afterDict, "stream")) return null
            val e = afterDict + 6
            val streamStart = when {
                e + 1 < b.size && byteAt(b, e) == 0x0D && byteAt(b, e + 1) == 0x0A -> e + 2
                e < b.size && (byteAt(b, e) == 0x0A || byteAt(b, e) == 0x0D) -> e + 1
                else -> return null
            }
            if (directLength != null && directLength >= 0 && directLength <= b.size - streamStart) {
                var k = streamStart + directLength
                while (k < b.size && (byteAt(b, k) == 0x20 || byteAt(b, k) == 0x09 || byteAt(b, k) == 0x0D || byteAt(b, k) == 0x0A)) k++
                if (matchesAt(b, k, "endstream") && (k + 9 >= b.size || isSep(byteAt(b, k + 9)))) {
                    return Triple(streamStart, streamStart + directLength, k + 9)
                }
            }
            var i = streamStart
            while (i + 9 <= b.size) {
                if (matchesAt(b, i, "endstream") && (i + 9 >= b.size || isSep(byteAt(b, i + 9)))) {
                    val atStart = i == streamStart || byteAt(b, i - 1) == 0x0A || byteAt(b, i - 1) == 0x0D
                    val followedByEndObj = if (atStart) false else {
                        val after = skipWsAndComments(b, i + 9)
                        matchesAt(b, after, "endobj") && (after + 6 >= b.size || isSep(byteAt(b, after + 6)))
                    }
                    if (atStart || followedByEndObj) {
                        var streamEnd = i
                        if (streamEnd > streamStart && byteAt(b, streamEnd - 1) == 0x0A) streamEnd--
                        if (streamEnd > streamStart && byteAt(b, streamEnd - 1) == 0x0D) streamEnd--
                        return Triple(streamStart, streamEnd, i + 9)
                    }
                }
                i++
            }
            return null
        }

        private fun blank(b: ByteArray, start: Int, end: Int) {
            val from = start.coerceIn(0, b.size)
            val to = end.coerceIn(from, b.size)
            for (i in from until to) b[i] = SPACE
        }

        private fun collectDictMetadata(
            b: ByteArray,
            dictStart: Int,
            dictEnd: Int,
            metadataObjNums: MutableSet<Int>,
            blankRanges: MutableList<Pair<Int, Int>>,
            infoRefs: MutableList<InfoRef>?,
            inlineInfoDicts: MutableList<Pair<Int, Int>>?,
        ) {
            for (entry in parseDictEntries(b, dictStart, dictEnd)) {
                when {
                    entry.key == "/Metadata" -> {
                        val ref = readRef(b, entry.valStart)
                        if (ref != null && ref.end == entry.valEnd) {
                            metadataObjNums += ref.objNum
                            blankRanges += entry.keyStart to entry.valEnd
                        } else if (matchesAt(b, entry.valStart, "<<")) {
                            blankRanges += entry.keyStart to entry.valEnd
                        }
                    }
                    entry.key == "/Info" && infoRefs != null && inlineInfoDicts != null -> {
                        val ref = readRef(b, entry.valStart)
                        if (ref != null && ref.end == entry.valEnd) {
                            infoRefs += InfoRef(ref.objNum, entry.keyStart, entry.valEnd)
                        } else if (matchesAt(b, entry.valStart, "<<")) {
                            inlineInfoDicts += entry.valStart to entry.valEnd
                        }
                    }
                    matchesAt(b, entry.valStart, "<<") -> {
                        collectDictMetadata(b, entry.valStart, entry.valEnd, metadataObjNums, blankRanges, null, null)
                    }
                }
            }
        }

        fun scrubInPlace(b: ByteArray, keepTitle: Boolean) {
            val dictRangesByObj = HashMap<Int, MutableList<Pair<Int, Int>>>()
            val stringRangesByObj = HashMap<Int, MutableList<Pair<Int, Int>>>()
            val streamsByObj = HashMap<Int, MutableList<Pair<Int, Int>>>()
            val metadataObjNums = HashSet<Int>()
            val blankRanges = mutableListOf<Pair<Int, Int>>()
            val infoRefs = mutableListOf<InfoRef>()
            val inlineInfoDicts = mutableListOf<Pair<Int, Int>>()

            var pos = 0
            while (pos < b.size) {
                val c = byteAt(b, pos)
                if (c == '%'.code) {
                    pos++
                    while (pos < b.size) {
                        val e = byteAt(b, pos++)
                        if (e == 0x0A || e == 0x0D) break
                    }
                    continue
                }
                if (isDigit(c) && (pos == 0 || isSep(byteAt(b, pos - 1)))) {
                    val header = matchObjHeader(b, pos)
                    if (header != null) {
                        val (objNum, afterObj) = header
                        val body = skipWsAndComments(b, afterObj)
                        if (matchesAt(b, body, "<<")) {
                            val dictEnd = findDictEnd(b, body)
                            if (dictEnd > body) {
                                dictRangesByObj.getOrPut(objNum) { mutableListOf() } += body to dictEnd
                                val entries = parseDictEntries(b, body, dictEnd)
                                val isMetadata = entries.any { it.key == "/Type" && ascii(b, it.valStart, it.valEnd) == "/Metadata" }
                                val isXRef = entries.any { it.key == "/Type" && ascii(b, it.valStart, it.valEnd) == "/XRef" }
                                if (isMetadata) metadataObjNums += objNum
                                collectDictMetadata(
                                    b, body, dictEnd, metadataObjNums, blankRanges,
                                    if (isXRef) infoRefs else null,
                                    if (isXRef) inlineInfoDicts else null,
                                )
                                val lengthEntry = entries.firstOrNull { it.key == "/Length" }
                                val directLength = lengthEntry?.let { e ->
                                    parseUint(b, e.valStart)?.takeIf { it.second == e.valEnd }?.first
                                }
                                val afterDict = skipWsAndComments(b, dictEnd)
                                val stream = findStreamBounds(b, afterDict, directLength)
                                if (stream != null) {
                                    streamsByObj.getOrPut(objNum) { mutableListOf() } += stream.first to stream.second
                                    pos = stream.third
                                } else {
                                    pos = dictEnd
                                }
                                continue
                            }
                        } else if (body < b.size && byteAt(b, body) == '('.code) {
                            val end = skipLiteralString(b, body)
                            if (end > body + 1) {
                                stringRangesByObj.getOrPut(objNum) { mutableListOf() } += (body + 1) to (end - 1)
                                pos = end
                                continue
                            }
                        } else if (body < b.size && byteAt(b, body) == '<'.code && !matchesAt(b, body, "<<")) {
                            val end = skipHexString(b, body)
                            if (end > body + 1) {
                                stringRangesByObj.getOrPut(objNum) { mutableListOf() } += (body + 1) to (end - 1)
                                pos = end
                                continue
                            }
                        }
                        pos = afterObj
                        continue
                    }
                    while (pos < b.size && isDigit(byteAt(b, pos))) pos++
                    continue
                }
                if (c == 't'.code && (pos == 0 || isSep(byteAt(b, pos - 1))) && matchesAt(b, pos, "trailer") &&
                    (pos + 7 >= b.size || isSep(byteAt(b, pos + 7)))
                ) {
                    val dictStart = skipWsAndComments(b, pos + 7)
                    if (matchesAt(b, dictStart, "<<")) {
                        val dictEnd = findDictEnd(b, dictStart)
                        if (dictEnd > dictStart) {
                            collectDictMetadata(b, dictStart, dictEnd, metadataObjNums, blankRanges, infoRefs, inlineInfoDicts)
                            pos = dictEnd
                            continue
                        }
                    }
                    pos += 7
                    continue
                }
                pos++
            }

            // Pass 2: blank metadata refs, metadata streams, and Info dicts without changing file length.
            val infoStringObjs = HashSet<Int>()
            fun scrubInfoDict(dictStart: Int, dictEnd: Int) {
                for (entry in parseDictEntries(b, dictStart, dictEnd)) {
                    if (keepTitle && entry.key == "/Title") continue
                    val ref = readRef(b, entry.valStart)
                    if (ref != null && ref.end == entry.valEnd) infoStringObjs += ref.objNum
                    blank(b, entry.keyStart, entry.valEnd)
                }
            }

            for ((start, end) in blankRanges) blank(b, start, end)
            for (objNum in metadataObjNums) {
                streamsByObj[objNum].orEmpty().forEach { (start, end) -> blank(b, start, end) }
            }
            for ((start, end) in inlineInfoDicts) scrubInfoDict(start, end)
            for (ref in infoRefs) {
                val dicts = dictRangesByObj[ref.objNum]
                if (!dicts.isNullOrEmpty()) {
                    dicts.forEach { (start, end) -> scrubInfoDict(start, end) }
                } else if (!keepTitle) {
                    blank(b, ref.entryStart, ref.entryEnd)
                }
            }
            for (objNum in infoStringObjs) {
                stringRangesByObj[objNum].orEmpty().forEach { (start, end) -> blank(b, start, end) }
            }
        }
    }
}
