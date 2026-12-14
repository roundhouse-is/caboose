package app.caboose.bills

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import app.caboose.docs.DocScan
import app.caboose.docs.PdfWords
import app.caboose.vision.Photo
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.ByteArrayOutputStream
import java.io.File

/** What was read from one page. [look] draws it for the card: upright, even, and small enough to keep. */
class BillPage(val lines: List<Piece>, val codes: List<String>, /** The words were read from a picture and can hold a misread letter. */ val fromPicture: Boolean, val look: () -> ByteArray?) {
    val text get() = lines.joinToString("\n") { it.text }
}

/** Opens a bill: a photo or a PDF. All of it happens on the phone. */
object BillPages {
    private const val DOTS = 300f / 72f
    /** An A4 page at 300 dots per inch, with room for the table around it in a photo. */
    private const val LONG_EDGE = 4800
    private const val LOOK_EDGE = 1800
    const val MAX_PAGES = 20
    /** Reading words from a picture takes some seconds for each page. */
    private const val MAX_READ = 6

    /** [step] hears the page and how many there are. */
    fun read(ctx: Context, f: File, pdf: Boolean, words: Boolean = true, step: (Int, Int) -> Unit = { _, _ -> }): List<BillPage> =
        if (pdf) pdf(ctx, f, words, step) else listOf(photo(ctx, f, words).also { step(1, 1) })

    fun isPdf(f: File): Boolean = f.inputStream().use { i -> ByteArray(5).also { i.read(it) }.decodeToString() == "%PDF-" }

    private fun photo(ctx: Context, f: File, words: Boolean): BillPage {
        val b = Photo.decode(ctx, Uri.fromFile(f), LONG_EDGE)
        val g = grey(b); b.recycle()
        val codes = CodeEye.find(g)
        if (!words) return BillPage(emptyList(), codes, true) { null }
        val clean = PageLight.clean(sized(g))
        return BillPage(PageWords.read(ctx, clean), codes, true) { jpeg(clean) }
    }

    /** Words are read best when they are as large as on a scan. */
    private fun sized(g: Grey): Grey {
        val long = maxOf(g.width, g.height); if (long >= LONG_EDGE * 9 / 10 || long < 1000) return g
        val s = LONG_EDGE.toFloat() / long; val b = bitmap(g); val big = Bitmap.createScaledBitmap(b, (g.width * s).toInt(), (g.height * s).toInt(), true)
        return grey(big).also { b.recycle(); big.recycle() }
    }

    private fun pdf(ctx: Context, f: File, words: Boolean, step: (Int, Int) -> Unit): List<BillPage> {
        val texts = if (words && PdfWords.able) runCatching { android.os.ParcelFileDescriptor.open(f, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { PdfWords.read(it) { _, _ -> } }.pages }.getOrDefault(emptyList()) else emptyList()
        var read = 0
        return DocScan.opened(f) { r ->
            (0 until minOf(r.pageCount, MAX_PAGES)).map { i ->
                step(i + 1, minOf(r.pageCount, MAX_PAGES))
                r.openPage(i).use { p ->
                    val b = draw(p, (maxOf(p.width, p.height) * DOTS).coerceAtMost(LONG_EDGE.toFloat()))
                    val g = grey(b); b.recycle()
                    val codes = CodeEye.find(g); val said = texts.getOrNull(i).orEmpty()
                    when {
                        !words -> BillPage(emptyList(), codes, false) { null }
                        said.isNotBlank() -> BillPage(said.lines().filter { it.isNotBlank() }.map { l -> Piece(l.trim(), spot(p, l.trim())) }, codes, false) { DocScan.opened(f) { again -> again.openPage(i).use { q -> jpeg(draw(q, LOOK_EDGE.toFloat())) } } }
                        read < MAX_READ -> { read++; BillPage(PageWords.read(ctx, g), codes, true) { jpeg(g) } }
                        else -> BillPage(emptyList(), codes, true) { null }
                    }
                }
            }
        }
    }

    /** Where Android finds the words on the page. Nothing when it cannot say. */
    private fun spot(p: PdfRenderer.Page, line: String): Spot {
        if (Build.VERSION.SDK_INT < 35) return NOWHERE
        val at: List<RectF> = runCatching { p.searchText(line).firstOrNull()?.bounds }.getOrNull().orEmpty()
        return at.map { Spot(it.left / p.width, it.top / p.height, it.right / p.width, it.bottom / p.height) }.reduceOrNull(Spot::with) ?: NOWHERE
    }
    val NOWHERE = Spot(0f, 0f, 0f, 0f)

    private fun draw(p: PdfRenderer.Page, long: Float): Bitmap {
        val s = long / maxOf(p.width, p.height)
        val b = Bitmap.createBitmap((p.width * s).toInt().coerceAtLeast(1), (p.height * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888); b.eraseColor(Color.WHITE)
        p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        return b
    }

    fun grey(b: Bitmap): Grey {
        val out = ByteArray(b.width * b.height); val row = IntArray(b.width)
        for (y in 0 until b.height) { b.getPixels(row, 0, b.width, 0, y, b.width, 1); for (x in row.indices) { val c = row[x]; out[y * b.width + x] = (((c shr 16 and 255) * 77 + (c shr 8 and 255) * 151 + (c and 255) * 28) shr 8).toByte() } }
        return Grey(b.width, b.height, out)
    }

    private fun bitmap(g: Grey): Bitmap {
        val b = Bitmap.createBitmap(g.width, g.height, Bitmap.Config.ARGB_8888); val row = IntArray(g.width)
        for (y in 0 until g.height) { for (x in row.indices) row[x] = (g.at[y * g.width + x].toInt() and 255) * 0x010101 or (255 shl 24); b.setPixels(row, 0, g.width, 0, y, g.width, 1) }
        return b
    }

    private fun jpeg(g: Grey): ByteArray = jpeg(bitmap(if (maxOf(g.width, g.height) >= LOOK_EDGE * 2) g.smaller(2) else g))
    private fun jpeg(b: Bitmap): ByteArray = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 80, it); b.recycle() }.toByteArray()
}

/** Reads printed words from a picture, on the phone. Tesseract has no network access and needs nothing from Google. It reads German and English with the same file. */
object PageWords {
    private const val DATA = "deu.traineddata"

    /** The reader wants a folder of its own and not a file inside the app. */
    private fun data(ctx: Context): File {
        val dir = File(ctx.noBackupFilesDir, "words"); val f = File(dir, "tessdata/$DATA")
        val size = ctx.assets.open("tessdata/$DATA").use { it.available() }.toLong()
        if (f.length() != size) { f.parentFile!!.mkdirs(); val part = File(f.path + ".part"); ctx.assets.open("tessdata/$DATA").use { i -> part.outputStream().use { i.copyTo(it) } }; part.renameTo(f) }
        return dir
    }

    /** One after the other: each takes a lot of memory. Nothing is read on a chip that the reader has no build for. */
    @Synchronized
    fun read(ctx: Context, g: Grey): List<Piece> = try {
        val t = TessBaseAPI()
        try {
            if (!t.init(data(ctx).path, "deu", TessBaseAPI.OEM_LSTM_ONLY)) emptyList() else {
                t.setVariable("user_defined_dpi", "300")
                val page = lines(t, g, TessBaseAPI.PageSegMode.PSM_SINGLE_COLUMN)
                // A wide gap can hide the column of amounts. A page of a bill without any is looked at again, piece by piece.
                if (page.isEmpty() || page.any { BillCheck.amounts(it.text).isNotEmpty() }) page
                else lines(t, g, TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT).takeIf { l -> l.any { BillCheck.amounts(it.text).isNotEmpty() } } ?: page
            }
        } finally { t.recycle() }
    } catch (_: UnsatisfiedLinkError) { emptyList() } catch (_: NoClassDefFoundError) { emptyList() }

    private fun lines(t: TessBaseAPI, g: Grey, mode: Int): List<Piece> {
        // Set anew, or the reader gives the words of the last time.
        t.setImage(g.at, g.width, g.height, 1, g.width)
        t.pageSegMode = mode; t.getUTF8Text()
        val out = mutableListOf<Piece>(); val level = TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE
        t.resultIterator?.let { it ->
            it.begin()
            do { val w = it.getUTF8Text(level)?.trim().orEmpty(); val r = it.getBoundingRect(level); if (w.isNotEmpty() && r != null) out += Piece(w, Spot(r.left.toFloat() / g.width, r.top.toFloat() / g.height, r.right.toFloat() / g.width, r.bottom.toFloat() / g.height)) } while (it.next(level))
            it.delete()
        }
        return PageLines.of(out)
    }
}
