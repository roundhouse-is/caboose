package app.caboose.bills

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import app.caboose.agent.Tally
import app.caboose.agent.Router
import app.caboose.agent.Action
import app.caboose.agent.ask
import app.caboose.data.AppDb
import app.caboose.data.ModelJob
import app.caboose.data.Settings
import app.caboose.ui.GatewayLink
import app.caboose.net.Rh
import app.caboose.vision.Photo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import kotlin.coroutines.coroutineContext

/** A bill as it came, in a file that stays until it is read. */
class BillSource(val files: List<File>, /** Words that came without a file, such as a mail that was pasted. */ val words: String = "")

/** Turns photos, a PDF or words into a card. The phone does it. Only words without a code go to the server, and only when a rule found no payee, amount or reference in them. */
object BillRun {
    private const val SESSION = "bill"
    private const val KEEP_EDGE = 2400
    private const val MAX_WORDS = 12_000

    class Made(val note: BillNote, /** The bill as it came, kept beside the card. */ val file: File?, /** Something to say besides the card. */ val say: String = "")

    /** Whether one of [files] holds a payment code. Reads no words and asks nobody. */
    suspend fun hasCode(ctx: Context, files: List<File>): Boolean = withContext(Dispatchers.IO) {
        files.any { f -> ensureActive(); runCatching { BillPages.read(ctx, f, BillPages.isPdf(f), words = false) }.getOrDefault(emptyList()).any { p -> p.codes.any { BillCode.read(it) != null } } }
    }

    /**
     * Null when there is nothing to pay on it. [dir] takes what is kept. [seen] is null in a temporary chat, which remembers nothing and knows nothing.
     */
    suspend fun read(ctx: Context, from: BillSource, s: Settings, seen: BillDao?, dir: File, today: LocalDate = LocalDate.now(), step: (Int, Int) -> Unit = { _, _ -> }): Made? = withContext(Dispatchers.IO) {
        val pages = mutableListOf<Pair<File?, BillPage>>()
        from.files.forEachIndexed { i, f ->
            ensureActive()
            BillPages.read(ctx, f, BillPages.isPdf(f)) { p, n -> step(if (from.files.size > 1) i + 1 else p, if (from.files.size > 1) from.files.size else n); coroutineContext.ensureActive() }.forEach { pages += f to it }
        }
        if (from.words.isNotBlank()) pages += null to BillPage(from.words.lines().map { Piece(it, BillPages.NOWHERE) }, emptyList(), false) { null }
        val words = pages.map { it.second.text }
        var b = BillRead.read(words, pages.flatMapIndexed { i, p -> p.second.codes.map { Found(i + 1, it) } }, today)
        if (b.kind == Bill.NOTHING) return@withContext null
        // A total read from a photo can hold a misread digit, and then it says nothing against a code.
        if (b.raw != null && pages.any { it.second.fromPicture } && b.marks.amount == Mark.code) b = b.copy(differs = b.differs.filter { it.field != "amount" || pages.count { p -> p.second.lines.any { l -> BillCheck.amounts(l.text).any { a -> a.text == it.print } } } > 0 && repeats(pages, it.print) })
        var say = ""
        if (b.raw == null && b.link == null && BillAnswer.useful(b)) {
            val said = asked(s, words.joinToString("\n").take(MAX_WORDS))
            if (said == null) { if (b.payee == null || b.amount == null) say = BillSay.NO_SERVER } else b = BillAnswer.fill(b, words.joinToString("\n"), said, today)
        }
        val before = seen?.allOnce().orEmpty()
        val main = pages.firstOrNull { p -> b.account != null && b.account!! in Checks.compact(p.second.text) } ?: pages.firstOrNull { it.second.codes.any { c -> BillCode.read(c) != null } } ?: pages.first()
        val stamp = System.nanoTime(); dir.mkdirs()
        val kept = main.first?.let { f -> runCatching { keep(ctx, f, dir, stamp) }.getOrNull() }
        val (cuts, strips) = kept?.let { strips(b, pages.map { it.second }, dir, stamp) } ?: (emptyMap<String, Spot>() to "")
        Made(BillNote(b, cuts = cuts, strips = strips, before = BillMemory.changed(before, b.payee, b.account), again = BillMemory.paid(before, b)), kept, say)
    }

    private fun repeats(pages: List<Pair<File?, BillPage>>, amount: String) = pages.sumOf { p -> p.second.lines.count { l -> BillCheck.amounts(l.text).any { it.text == amount } } } > 1

    /** Null when nobody could be asked. */
    private suspend fun asked(s: Settings, words: String): Map<String, String>? {
        if (GatewayLink.down(s, ModelJob.Chat)) return null
        val model = Router.pick(Action.Main, s, "").model.ifBlank { return null }
        return try {
            BillAnswer.fields(Rh(s).ask(model, BillAnswer.ASK, words, SESSION, "interactive", 1_500, Tally(8_000)))
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }

    /** A photo loses what its file says about the place and the device. */
    private fun keep(ctx: Context, f: File, dir: File, stamp: Long): File = if (BillPages.isPdf(f)) f.copyTo(dir.resolve("bill_$stamp.pdf")) else dir.resolve("bill_$stamp.jpg").also { to ->
        val b = Photo.decode(ctx, Uri.fromFile(f), KEEP_EDGE); to.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }; b.recycle()
    }

    /** The line each field stands in, cut out of the bill, so that it can be compared without a search. All cut-outs are one picture. */
    private fun strips(b: Bill, pages: List<BillPage>, dir: File, stamp: Long): Pair<Map<String, Spot>, String> {
        fun find(has: (String) -> Boolean) = pages.withIndex().firstNotNullOfOrNull { (i, p) -> p.lines.lastOrNull { it.spot != BillPages.NOWHERE && has(it.text) }?.let { i to it.spot } }
        val account = b.account ?: b.wrong.firstOrNull()
        val at = listOfNotNull(
            b.payee?.takeIf { b.marks.payee == Mark.compare }?.let { v -> find { v in it }?.let { "payee" to it } }, account?.takeIf { b.marks.account != Mark.code }?.let { v -> find { v in Checks.compact(it) }?.let { "account" to it } },
            b.amount?.takeIf { b.marks.amount == Mark.compare }?.let { v -> find { l -> BillCheck.amounts(l).any { it.text == v } }?.let { "amount" to it } }, b.reference?.takeIf { b.marks.reference == Mark.compare }?.let { v -> find { v in it }?.let { "reference" to it } },
        )
        if (at.isEmpty()) return emptyMap<String, Spot>() to ""
        return runCatching {
            val cuts = at.groupBy { it.second.first }.flatMap { (page, l) ->
                val bytes = pages[page].look() ?: return@flatMap emptyList(); val whole = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                l.map { (field, p) -> val (_, s) = p; val high = (s.bottom - s.top) * whole.height; val pad = high * .6f
                    val x = (s.left * whole.width - pad).toInt().coerceIn(0, whole.width - 2); val y = (s.top * whole.height - pad).toInt().coerceIn(0, whole.height - 2)
                    field to Bitmap.createBitmap(whole, x, y, ((s.right * whole.width + pad).toInt() - x).coerceIn(1, whole.width - x), ((s.bottom * whole.height + pad).toInt() - y).coerceIn(1, whole.height - y)) }
            }
            if (cuts.isEmpty()) return@runCatching emptyMap<String, Spot>() to ""
            val w = cuts.maxOf { it.second.width }; val h = cuts.sumOf { it.second.height }; val sheet = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(sheet); c.drawColor(Color.WHITE); var y = 0
            val spots = cuts.associate { (f, i) -> c.drawBitmap(i, 0f, y.toFloat(), null); val s = Spot(0f, y.toFloat() / h, i.width.toFloat() / w, (y + i.height).toFloat() / h); y += i.height; f to s }
            val name = "bill_${stamp}_lines.jpg"; dir.resolve(name).outputStream().use { sheet.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            spots to name
        }.getOrDefault(emptyMap<String, Spot>() to "")
    }
}

/** Keeps a file as it came while a chat may still ask for the bill in it: a message holds only a smaller picture and the words. */
object BillOriginals {
    const val FOLDER = "bills"
    private const val DAY = 86_400_000L
    private fun folder(ctx: Context, temp: File?) = (temp ?: ctx.cacheDir).resolve(FOLDER)
    fun put(ctx: Context, temp: File?, name: String, f: File) { runCatching { f.copyTo(folder(ctx, temp).apply { mkdirs() }.resolve(name), overwrite = true) }; if (temp == null) sweep(ctx.cacheDir, System.currentTimeMillis()) }
    fun of(ctx: Context, temp: File?, name: String): File? = folder(ctx, temp).resolve(name).takeIf { it.isFile }
    fun sweep(cache: File, now: Long) { cache.resolve(FOLDER).listFiles()?.forEach { if (now - it.lastModified() > DAY) it.delete() } }
}
