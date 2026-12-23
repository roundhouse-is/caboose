package app.caboose.bills

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import app.caboose.data.Settings
import app.caboose.scan.Amounts
import app.caboose.scan.PaperPage
import app.caboose.scan.PaperPages
import app.caboose.scan.PaperRead
import app.caboose.scan.PaperSource
import app.caboose.scan.Piece
import app.caboose.scan.Sheet
import app.caboose.scan.Spot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

/** Turns photos, a PDF or words into a card. The phone does it. Words go to the server only when a rule left something open: with a code, only the day to pay by, which a code does not hold. */
object BillRun {
    private const val SESSION = "bill"
    private const val MAX_WORDS = 12_000

    class Made(val note: BillNote, /** The bill as it came, kept beside the card. */ val file: File?, /** Something to say besides the card. */ val say: String = "")

    /** Whether one of [files] holds a payment code. Reads no words and asks nobody. */
    suspend fun hasCode(ctx: Context, files: List<File>): Boolean = withContext(Dispatchers.IO) {
        files.any { f -> ensureActive(); runCatching { PaperPages.read(ctx, f, PaperPages.isPdf(f), words = false) }.getOrDefault(emptyList()).any { p -> p.codes.any { BillCode.read(it) != null } } }
    }

    /**
     * Null when there is nothing to pay on it. [dir] takes what is kept. [seen] is null in a temporary chat, which remembers nothing and knows nothing.
     */
    suspend fun read(ctx: Context, from: PaperSource, s: Settings, seen: BillDao?, dir: File, today: LocalDate = LocalDate.now(), step: (Int, Int) -> Unit = { _, _ -> }, /** Hears that there was nothing to pay on it and that a page was read poorly. */ poor: () -> Unit = {}, confirmed: String? = null, letterCard: Boolean = false, compare: Boolean = false): Made? =
        withContext(Dispatchers.IO) { PaperRead.pages(ctx, from, s, step).let { sheets -> make(ctx, sheets, s, seen, dir, today, confirmed, letterCard, compare) ?: run { if (sheets.any { it.poor }) poor(); null } } }

    /** What the rules alone say. */
    fun rules(sheets: List<Sheet>, today: LocalDate): Bill = BillRead.read(sheets.map { it.page.text }, sheets.flatMapIndexed { i, p -> p.page.codes.map { Found(i + 1, it) } }, today)

    /** The same for pages that are read already. */
    suspend fun make(ctx: Context, sheets: List<Sheet>, s: Settings, seen: BillDao?, dir: File, today: LocalDate = LocalDate.now(), confirmed: String? = null, letterCard: Boolean = false, compare: Boolean = false): Made? = withContext(Dispatchers.IO) {
        val pages = sheets.map { it.file to it.page }
        val words = pages.map { it.second.text }
        var b = rules(sheets, today)
        if (b.kind == Bill.NOTHING) return@withContext null
        if (confirmed != null) b = confirming(b, confirmed, compare)
        else if ((compare || letterCard) && b.kind == Bill.PAY && b.amount != null) b = b.withAmount(b.amount, mark = Mark.compare)
        // A total read from a photo can hold a misread digit, and then it says nothing against a code.
        if (b.raw != null && pages.any { it.second.fromPicture } && b.marks.amount == Mark.code) b = b.copy(differs = b.differs.filter { it.field != "amount" || pages.count { p -> p.second.lines.any { l -> Amounts.of(l.text).any { a -> a.text == it.print } } } > 0 && repeats(pages, it.print) })
        var say = ""
        if (BillAnswer.asks(b, words.joinToString("\n"), today)) {
            val said = PaperRead.ask(s, BillAnswer.ASK, words.joinToString("\n").take(MAX_WORDS), SESSION, 1_500)?.let(BillAnswer::fields)
            if (said == null) { if (b.payee == null || b.amount == null) say = BillSay.NO_SERVER } else b = BillAnswer.fill(b, words.joinToString("\n"), said, today)
        }
        val before = seen?.allOnce().orEmpty()
        val main = pages.firstOrNull { p -> b.account != null && b.account!! in Checks.compact(p.second.text) } ?: pages.firstOrNull { it.second.codes.any { c -> BillCode.read(c) != null } } ?: pages.first()
        val stamp = System.nanoTime(); dir.mkdirs()
        val kept = main.first?.let { f -> runCatching { PaperRead.keep(ctx, f, dir, "bill_$stamp") }.getOrNull() }
        val (cuts, strips) = kept?.let { strips(b, pages.map { it.second }, dir, stamp) } ?: (emptyMap<String, Spot>() to "")
        Made(BillNote(b, cuts = cuts, strips = strips, before = BillMemory.changed(before, b.payee, BillMemory.account(b)), again = BillMemory.paid(before, b)), kept, say)
    }

    /** The amount the person confirmed for the letter is the amount of this bill. Where the paper reads another one, or the source card was not matched, the amount is marked to compare. */
    private fun confirming(b: Bill, text: String, compare: Boolean = false): Bill {
        if (b.kind != Bill.PAY) return b
        val value = app.caboose.folders.FolderCheck.amount(text) ?: return b
        val currency = Regex("[A-Z]{3}").find(text.uppercase())?.value
        val paper = b.amount?.toBigDecimalOrNull()
        val differs = paper != null && (paper.compareTo(value) != 0 || (currency != null && b.currency != null && b.currency != currency))
        return b.withAmount(value.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString(), currency ?: b.currency, if (differs || compare) Mark.compare else b.marks.amount)
    }

    private fun repeats(pages: List<Pair<File?, PaperPage>>, amount: String) = pages.sumOf { p -> p.second.lines.count { l -> Amounts.of(l.text).any { it.text == amount } } } > 1

    /** The line each field stands in, cut out of the bill, so that it can be compared without a search. All cut-outs are one picture. */
    private fun strips(b: Bill, pages: List<PaperPage>, dir: File, stamp: Long): Pair<Map<String, Spot>, String> {
        fun find(has: (String) -> Boolean) = pages.withIndex().firstNotNullOfOrNull { (i, p) -> p.lines.lastOrNull { it.spot != PaperPages.NOWHERE && has(it.text) }?.let { i to it.spot } }
        val account = b.account ?: b.wrong.firstOrNull()
        val at = listOfNotNull(
            b.payee?.takeIf { b.marks.payee == Mark.compare }?.let { v -> find { v in it }?.let { "payee" to it } }, account?.takeIf { b.marks.account != Mark.code }?.let { v -> find { v in Checks.compact(it) }?.let { "account" to it } },
            b.amount?.takeIf { b.marks.amount == Mark.compare }?.let { v -> find { l -> Amounts.of(l).any { it.text == v } }?.let { "amount" to it } }, b.reference?.takeIf { b.marks.reference == Mark.compare }?.let { v -> find { v in it }?.let { "reference" to it } },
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
