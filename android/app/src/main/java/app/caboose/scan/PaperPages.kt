package app.caboose.scan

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
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** What was read from one page. [look] draws it for the card: upright, even, and small enough to keep. */
class PaperPage(val lines: List<Piece>, val codes: List<String>, /** The words were read from a picture and can hold a misread letter. */ val fromPicture: Boolean, val quality: ReadQuality = ReadQuality.NONE, /** Who read the words: [Reader.SERVER] or [Reader.PHONE], blank for a page that had its words already. */ val by: String = "", val look: () -> ByteArray?) {
    /** Pre-join pieces so the forms path can split columns without affecting bills. */
    var rawPieces: List<Piece> = lines
        private set

    internal fun withRawPieces(pieces: List<Piece>): PaperPage = apply { rawPieces = pieces }

    /** The phone could not read this picture well, so its words are not trusted. */
    val poor get() = quality.poor
    val text get() = lines.joinToString("\n") { it.text }
}


/** Opens a bill: a photo or a PDF. All of it happens on the phone. */
object PaperPages {
    /** An image file as an upright, even JPEG small enough to send, or null when it cannot be opened. */
    fun pictureJpeg(ctx: Context, f: File): ByteArray {
        val b = Photo.decode(ctx, Uri.fromFile(f), LONG_EDGE)
        val g = grey(b); b.recycle()
        val clean = PageLight.clean(sized(g))
        val up = clean.quarter(PageWords.turnOf(ctx, clean))
        return jpeg(up)
    }
    private const val DOTS = 300f / 72f
    /** An A4 page at 300 dots per inch, with room for the table around it in a photo. */
    private const val LONG_EDGE = 4800
    private const val LOOK_EDGE = 1800
    const val MAX_PAGES = 20
    /** Reading words from a picture takes some seconds for each page. */
    private const val MAX_READ = 6

    /**
     * [step] hears the page and how many there are. [eye] reads the words of an upright picture with the server's models, and gives null when
     * it cannot. The phone then reads it. It runs on this thread.
     */
    fun read(ctx: Context, f: File, pdf: Boolean, words: Boolean = true, eye: ((ByteArray) -> String?)? = null, forms: Boolean = false, step: (Int, Int) -> Unit = { _, _ -> }): List<PaperPage> =
        if (pdf) pdf(ctx, f, words, eye, forms, step) else listOf(photo(ctx, f, words, eye, forms).also { step(1, 1) })

    /** The page as the server read it, or as the phone reads it, and only that far while [phone] is true. */
    private fun seen(ctx: Context, g: Grey, codes: List<String>, eye: ((ByteArray) -> String?)?, phone: Boolean, forms: Boolean): PaperPage {
        if (eye != null) {
            val up = g.quarter(PageWords.turnOf(ctx, g))
            eye(jpeg(up))?.let { said -> return PaperPage(said.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { Piece(it, NOWHERE) }, codes, true, ReadQuality.NONE, Reader.SERVER, { jpeg(up) }) }
        }
        if (!phone) return PaperPage(emptyList(), codes, true, look = { null })
        val r = PageWords.read(ctx, g, forms = forms)
        return PaperPage(r.pieces, codes, true, r.quality, Reader.PHONE) { jpeg(g.quarter(r.turn)) }.withRawPieces(r.rawPieces)
    }

    /** [b] turned so that its words stand upright, or [b] itself when they do or when no turn reads better. */
    fun upright(ctx: Context, b: Bitmap): Bitmap {
        val turn = PageWords.turnOf(ctx, grey(b)); if (turn == 0) return b
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { postRotate(90f * turn) }, true).also { b.recycle() }
    }

    fun isPdf(f: File): Boolean = f.inputStream().use { i -> ByteArray(5).also { i.read(it) }.decodeToString() == "%PDF-" }

    private fun photo(ctx: Context, f: File, words: Boolean, eye: ((ByteArray) -> String?)?, forms: Boolean): PaperPage {
        val b = Photo.decode(ctx, Uri.fromFile(f), LONG_EDGE)
        val g = grey(b); b.recycle()
        val codes = CodeEye.find(g)
        if (!words) return PaperPage(emptyList(), codes, true, look = { null })
        val clean = PageLight.clean(sized(g))
        return seen(ctx, clean, codes, eye, true, forms)
    }

    /** Words are read best when they are as large as on a scan. */
    private fun sized(g: Grey): Grey {
        val long = maxOf(g.width, g.height); if (long >= LONG_EDGE * 9 / 10 || long < 1000) return g
        val s = LONG_EDGE.toFloat() / long; val b = bitmap(g); val big = Bitmap.createScaledBitmap(b, (g.width * s).toInt(), (g.height * s).toInt(), true)
        return grey(big).also { b.recycle(); big.recycle() }
    }

    private fun pdf(ctx: Context, f: File, words: Boolean, eye: ((ByteArray) -> String?)?, forms: Boolean, step: (Int, Int) -> Unit): List<PaperPage> {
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
                        !words -> PaperPage(emptyList(), codes, false, look = { null })
                        said.isNotBlank() -> {
                            val pieces = said.lines().filter { it.isNotBlank() }.map { l -> Piece(l.trim(), spot(p, l.trim())) }
                            PaperPage(pieces, codes, false) { DocScan.opened(f) { again -> again.openPage(i).use { q -> jpeg(draw(q, LOOK_EDGE.toFloat())) } } }.withRawPieces(pieces)
                        }
                        else -> seen(ctx, g, codes, eye, read < MAX_READ, forms).also { if (it.by == Reader.PHONE) read++ }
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

/**
 * How well the phone read a picture, by Tesseract's own figures: [mean] is its mean confidence of the page, 0 to 100, and [sure] the
 * share of words that it is confident in. A word list says nothing here, whatever the language.
 *
 * Measured on the pages drawn in PaperTurnTest (11 lines of a receipt, 37 words, at 300 dots per inch): upright, the page reads at mean
 * 94 to 95 with 0.97 to 1.0 of its words sure. On its side, the same page reads at mean 0 to 28 with at most 3 of 37 words sure. Noise
 * and a photo without words give no words at all, and Tesseract then reports a meaningless mean of 95, so the share decides there.
 * The limits stand in the wide gap between the two.
 */
class ReadQuality(val mean: Int, val sure: Float) {
    val poor get() = mean < MEAN_MIN || sure < SURE_MIN
    /** Higher is better, to choose between turns. */
    val score get() = mean * sure
    override fun toString() = "mean=$mean sure=$sure"
    companion object {
        const val MEAN_MIN = 70
        const val SURE_MIN = 0.6f
        /** A word counts as sure from this confidence. */
        const val WORD_SURE = 70
        /** Pages that were not read from a picture, and pictures that are not looked at. */
        val NONE = ReadQuality(100, 1f)
    }
}

/** What Tesseract made of a page, after [turn] quarter turns to the right that put its words upright. */
class PageRead(val pieces: List<Piece>, val quality: ReadQuality, val turn: Int = 0, val rawPieces: List<Piece> = pieces)

/** Reads printed words from a picture, on the phone. Tesseract has no network access and needs nothing from Google. It reads German and English with the same file. */
object PageWords {
    private const val DATA = "deu.traineddata"
    /** The turn is chosen on a copy with this long edge. */
    private const val CHOOSE_EDGE = 1500
    private val lock = ReentrantLock()

    /** The reader wants a folder of its own and not a file inside the app. */
    private fun data(ctx: Context): File {
        val dir = File(ctx.noBackupFilesDir, "words"); val f = File(dir, "tessdata/$DATA")
        val size = ctx.assets.open("tessdata/$DATA").use { it.available() }.toLong()
        if (f.length() != size) { f.parentFile!!.mkdirs(); val part = File(f.path + ".part"); ctx.assets.open("tessdata/$DATA").use { i -> part.outputStream().use { i.copyTo(it) } }; part.renameTo(f) }
        return dir
    }

    /**
     * One after the other: each takes a lot of memory. Nothing is read on a chip that the reader has no build for.
     * A poor read is tried again on the other three turns of a small copy, and the best of the four is read in full.
     */
    fun read(ctx: Context, g: Grey, forms: Boolean = false): PageRead = lock.withLock {
        reading(ctx, PageRead(emptyList(), ReadQuality(0, 0f))) { t ->
            val first = page(t, g, forms)
            if (!first.quality.poor) first else {
                val best = choose(t, g, forms)
                if (best == 0) first else page(t, g.quarter(best), forms).let { PageRead(it.pieces, it.quality, best, it.rawPieces) }.takeUnless { it.quality.score <= first.quality.score } ?: first
            }
        }
    }

    /** Single-pass read without rotation retries; returns an empty read if the lock is not free within [lockTimeoutMs]. */
    fun readOnce(ctx: Context, g: Grey, forms: Boolean = false, lockTimeoutMs: Long = Long.MAX_VALUE): PageRead {
        val empty = PageRead(emptyList(), ReadQuality(0, 0f))
        val acquired = try {
            lock.tryLock(lockTimeoutMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return empty
        }
        if (!acquired) return empty
        return try {
            reading(ctx, empty) { t -> page(t, g, forms) }
        } finally {
            lock.unlock()
        }
    }

    /** How many quarter turns to the right put the words of [g] upright, 0 when they are, or when no turn reads better. Reads a small copy only. */
    fun turnOf(ctx: Context, g: Grey): Int = lock.withLock {
        reading(ctx, 0) { t ->
            val n = shrink(g)
            if (!page(t, g.smaller(n), false).quality.poor) 0 else choose(t, g, false)
        }
    }

    private fun shrink(g: Grey) = maxOf(1, maxOf(g.width, g.height) / CHOOSE_EDGE)

    private fun <T> reading(ctx: Context, none: T, use: (TessBaseAPI) -> T): T = try {
        val t = TessBaseAPI()
        try { if (!t.init(data(ctx).path, "deu", TessBaseAPI.OEM_LSTM_ONLY)) none else use(t) } finally { t.recycle() }
    } catch (_: UnsatisfiedLinkError) { none } catch (_: NoClassDefFoundError) { none }

    /** The turn with the best read of a small copy, 0 when the page as it is reads as well. */
    private fun choose(t: TessBaseAPI, g: Grey, forms: Boolean): Int {
        val small = g.smaller(shrink(g))
        val scores = (0..3).map { page(t, small.quarter(it), forms).quality.score }
        val best = scores.indices.maxByOrNull { scores[it] }!!
        return if (scores[best] > scores[0]) best else 0
    }

    private fun page(t: TessBaseAPI, g: Grey, forms: Boolean): PageRead {
        // The size of the words tells the reader how big they are. A page of 4800 points on its long edge is one of 300 dots per inch.
        t.setVariable("user_defined_dpi", (300 * maxOf(g.width, g.height) / 4800).coerceAtLeast(70).toString())
        // Forms use sparse segmentation so adjacent columns remain separate raw pieces.
        if (forms) {
            return lines(t, g, TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT, forms = true)
        }
        val page = lines(t, g, TessBaseAPI.PageSegMode.PSM_SINGLE_COLUMN, forms = false)
        // A wide gap can hide the column of amounts. A page of a bill without any is looked at again, piece by piece.
        if (page.pieces.isEmpty() || page.pieces.any { Amounts.of(it.text).isNotEmpty() }) return page
        return lines(t, g, TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT, forms = false).takeIf { l -> l.pieces.any { Amounts.of(it.text).isNotEmpty() } } ?: page
    }

    private fun lines(t: TessBaseAPI, g: Grey, mode: Int, forms: Boolean): PageRead {
        // Set anew, or the reader gives the words of the last time.
        t.setImage(g.at, g.width, g.height, 1, g.width)
        t.pageSegMode = mode; t.getUTF8Text()
        val mean = t.meanConfidence()
        val out = mutableListOf<Piece>(); val level = TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE
        t.resultIterator?.let { it ->
            it.begin()
            do { val w = it.getUTF8Text(level)?.trim().orEmpty(); val r = it.getBoundingRect(level); if (w.isNotEmpty() && r != null) out += Piece(w, Spot(r.left.toFloat() / g.width, r.top.toFloat() / g.height, r.right.toFloat() / g.width, r.bottom.toFloat() / g.height)) } while (it.next(level))
            it.delete()
        }
        var words = 0; var sure = 0
        t.resultIterator?.let { it ->
            it.begin()
            do { if (it.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_WORD)?.isNotBlank() == true) { words++; if (it.confidence(TessBaseAPI.PageIteratorLevel.RIL_WORD) >= ReadQuality.WORD_SURE) sure++ } } while (it.next(TessBaseAPI.PageIteratorLevel.RIL_WORD))
            it.delete()
        }
        // The reader keeps the last page and its layout otherwise, and a page of another size then ends the program.
        t.clear()
        val joined = if (forms) PageLines.ofColumns(out).map { Piece(it.text, it.spot) } else PageLines.of(out)
        return PageRead(joined, ReadQuality(mean, if (words == 0) 0f else sure.toFloat() / words), rawPieces = out)
    }
}
