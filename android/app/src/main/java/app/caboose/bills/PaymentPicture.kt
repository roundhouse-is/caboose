package app.caboose.bills

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import app.caboose.scan.CodeEye
import app.caboose.scan.PaperPages
import java.io.OutputStream

/** The picture that a bank app reads: the code on top and the same details in clear print below. It is read again before it is handed over. */
object PaymentPicture {
    private const val WIDTH = 1200
    private const val SIDE = 90
    private const val CODE = 840

    /** The exact text for the code: the one on the bill while nothing was changed, else one made from the fields. Null where no standard fits. */
    fun code(b: Bill): String? = (b.raw ?: BillCode.make(b.payee.orEmpty(), b.account, b.amount, b.currency, b.reference))?.takeIf { same(it, b) }

    /** What the code says is what the card says. */
    internal fun same(code: String, b: Bill): Boolean = BillCode.read(code)?.let { c ->
        !c.misread && c.payee == b.payee?.trim() && c.account == b.account && (c.amount == null || c.amount == b.amount) && c.currency == b.currency && (c.reference == null || c.reference == b.reference)
    } == true

    /** The labels in the language of the bank, because some bank apps look for them. */
    internal fun lines(b: Bill): List<Pair<String, String>> {
        val german = b.account.orEmpty().take(2) in setOf("DE", "AT", "CH", "LI")
        fun l(de: String, en: String) = if (german) de else en
        return listOfNotNull(b.payee?.let { l("Empfänger", "Payee") to it }, b.account?.let { "IBAN" to BillSay.account(it) },
            b.amount?.let { a -> l("Betrag", "Amount") to (if (german) a.replace('.', ',') else a) + " " + b.currency.orEmpty() }, b.reference?.let { l("Verwendungszweck", "Reference") to it })
    }

    /** Null when the drawn code does not read back as it should: then nothing is handed over. */
    fun draw(b: Bill): Bitmap? {
        val text = code(b) ?: return null
        val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 38f }
        val large = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 52f; typeface = Typeface.DEFAULT_BOLD }
        val rows = lines(b).map { (label, value) -> label to StaticLayout.Builder.obtain(value, 0, value.length, large, WIDTH - 2 * SIDE).setAlignment(Layout.Alignment.ALIGN_NORMAL).build() }
        val height = SIDE + CODE + 60 + rows.sumOf { 56 + it.second.height + 34 } + SIDE / 2
        val bmp = Bitmap.createBitmap(WIDTH, height, Bitmap.Config.ARGB_8888); val c = Canvas(bmp); c.drawColor(Color.WHITE)
        code(text, CODE).let { c.drawBitmap(it, (WIDTH - it.width) / 2f, SIDE / 2f, null) }
        var y = SIDE + CODE + 60f
        rows.forEach { (label, value) -> c.drawText(label, SIDE.toFloat(), y + 36, small); y += 56; c.save(); c.translate(SIDE.toFloat(), y); value.draw(c); c.restore(); y += value.height + 34 }
        return bmp.takeIf { CodeEye.find(PaperPages.grey(it)) == listOf(text) }
    }

    /** Whole points for each module, or the code gets soft edges. */
    fun code(text: String, size: Int): Bitmap {
        val m = CodeEye.draw(text); val k = maxOf(1, size / m.width); val n = m.width * k
        val dots = IntArray(n * n) { i -> if (m[i % n / k, i / n / k]) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(dots, n, n, Bitmap.Config.ARGB_8888)
    }

    fun png(b: Bitmap, out: OutputStream) { b.compress(Bitmap.CompressFormat.PNG, 100, out) }

    /** For a bank app that takes documents and no pictures. */
    fun pdf(b: Bitmap, out: OutputStream) {
        val d = PdfDocument()
        try {
            val p = d.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
            val w = 380f; p.canvas.drawBitmap(b, null, android.graphics.RectF((595 - w) / 2, 40f, (595 + w) / 2, 40f + w * b.height / b.width), Paint(Paint.FILTER_BITMAP_FLAG))
            d.finishPage(p)
            val raw = java.io.ByteArrayOutputStream().also { d.writeTo(it) }.toByteArray()
            out.write(app.caboose.docs.DocReader.stripPdfMetadata(raw, keepTitle = false))
        } finally { d.close() }
    }
}
