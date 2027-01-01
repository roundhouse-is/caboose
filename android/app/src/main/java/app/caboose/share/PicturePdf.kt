package app.caboose.share

import java.io.File
import java.io.OutputStream
import java.util.Locale

/** Photos of pages as one PDF, each with the bytes it has as a JPEG. Android's PdfDocument would unpack them, and the file would be ten times as large. */
internal object PicturePdf {
    /** The long side of an A4 page in points. */
    private const val LONG = 842f

    fun write(pages: List<File>, out: OutputStream) {
        var at = 0L; val places = ArrayList<Long>()
        fun put(b: ByteArray) { out.write(b); at += b.size }
        fun put(s: String) = put(s.toByteArray(Charsets.ISO_8859_1))
        fun start(n: Int) { while (places.size < n) places += 0L; places[n - 1] = at; put("$n 0 obj\n") }
        put("%PDF-1.4\n%âãÏÓ\n")
        start(1); put("<</Type /Catalog /Pages 2 0 R>>\nendobj\n")
        start(2); put("<</Type /Pages /Count ${pages.size} /Kids [${pages.indices.joinToString(" ") { "${3 + it * 3} 0 R" }}]>>\nendobj\n")
        pages.forEachIndexed { i, f ->
            val b = app.caboose.vision.ImageMeta.strip(f.readBytes()); val (w, h, colors) = requireNotNull(size(b)) { "no JPEG" }; val s = LONG / maxOf(w, h); val n = 3 + i * 3
            val x = String.format(Locale.ROOT, "%.1f", w * s); val y = String.format(Locale.ROOT, "%.1f", h * s)
            start(n); put("<</Type /Page /Parent 2 0 R /MediaBox [0 0 $x $y] /Resources <</XObject <</P ${n + 2} 0 R>>>> /Contents ${n + 1} 0 R>>\nendobj\n")
            val draw = "q $x 0 0 $y 0 0 cm /P Do Q"
            start(n + 1); put("<</Length ${draw.length}>>\nstream\n$draw\nendstream\nendobj\n")
            start(n + 2); put("<</Type /XObject /Subtype /Image /Width $w /Height $h /ColorSpace /${if (colors == 1) "DeviceGray" else "DeviceRGB"} /BitsPerComponent 8 /Filter /DCTDecode /Length ${b.size}>>\nstream\n"); put(b); put("\nendstream\nendobj\n")
        }
        val table = at
        put("xref\n0 ${places.size + 1}\n0000000000 65535 f \n" + places.joinToString("") { String.format(Locale.ROOT, "%010d 00000 n \n", it) } + "trailer\n<</Size ${places.size + 1} /Root 1 0 R>>\nstartxref\n$table\n%%EOF\n")
    }

    /** Width, height and colors of a JPEG, from the part of it that says so. */
    fun size(b: ByteArray): Triple<Int, Int, Int>? {
        fun two(i: Int) = (b[i].toInt() and 255 shl 8) or (b[i + 1].toInt() and 255)
        var i = 2
        while (i + 9 < b.size) {
            if (b[i].toInt() and 255 != 0xff) return null
            val m = b[i + 1].toInt() and 255
            if (m in 0xc0..0xcf && m != 0xc4 && m != 0xc8 && m != 0xcc) return Triple(two(i + 7), two(i + 5), b[i + 9].toInt() and 255)
            i += 2 + two(i + 2)
        }
        return null
    }
}
