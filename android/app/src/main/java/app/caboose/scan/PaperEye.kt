package app.caboose.scan

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/** A picture in grey, one byte for each point. */
class Grey(val width: Int, val height: Int, val at: ByteArray) {
    /** The average of squares of [n] points. */
    fun smaller(n: Int): Grey {
        val w = width / n; val h = height / n; val out = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0
            for (j in 0 until n) { val row = (y * n + j) * width + x * n; for (i in 0 until n) s += at[row + i].toInt() and 255 }
            out[y * w + x] = (s / (n * n)).toByte()
        }
        return Grey(w, h, out)
    }

    /** Turned [n] quarters to the right. */
    fun quarter(n: Int): Grey {
        val k = ((n % 4) + 4) % 4; if (k == 0) return this
        val w = if (k == 2) width else height; val h = if (k == 2) height else width; val out = ByteArray(w * h)
        for (y in 0 until height) for (x in 0 until width) {
            val (nx, ny) = when (k) { 1 -> height - 1 - y to x; 2 -> width - 1 - x to height - 1 - y; else -> y to width - 1 - x }
            out[ny * w + nx] = at[y * width + x]
        }
        return Grey(w, h, out)
    }
}

/** Finds and draws the square codes of payments. All payment codes are QR codes, so the codes of the post in other formats are not even looked at. */
object CodeEye {
    private val hints = mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))

    /** The texts of all codes. Small codes need every point, and blurred ones are found better in a smaller picture, so both are looked at. */
    fun find(g: Grey): List<String> {
        val out = linkedSetOf<String>()
        for (n in 1..3) { val p = if (n == 1) g else if (minOf(g.width, g.height) / n < 200) break else g.smaller(n); val src = PlanarYUVLuminanceSource(p.at, p.width, p.height, 0, 0, p.width, p.height, false); out += look(src) }
        return out.toList()
    }

    private fun look(src: LuminanceSource): List<String> {
        val all = runCatching { QRCodeMultiReader().decodeMultiple(BinaryBitmap(HybridBinarizer(src)), hints).map { it.text } }.getOrDefault(emptyList())
        return all.ifEmpty { listOfNotNull(runCatching { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(src)), hints).text }.getOrNull()) }
    }

    /** With the margin the standards ask for. Level M, as they all do. */
    /** The bytes are UTF-8. Naming it to the library adds a marker that some bank apps cannot read, so each byte goes in as one letter. */
    fun draw(text: String): BitMatrix = QRCodeWriter().encode(String(text.toByteArray(), Charsets.ISO_8859_1), BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 4))
}

/** Makes the photo of a page as even and as straight as a scan, which is what the reading of words needs most. */
internal object PageLight {
    /** Paper becomes white also where a shadow lies, and lines of words become level. */
    fun clean(g: Grey): Grey = level(even(g))

    private const val STEP = 8
    fun even(g: Grey): Grey {
        val s = g.smaller(STEP); val w = s.width; val h = s.height
        // The brightest point near by is the paper: words are thin.
        val paper = blur(most(most(s, 3, true), 3, false), 7)
        val out = ByteArray(g.at.size)
        for (y in 0 until g.height) {
            val fy = (y.toFloat() / STEP - .5f).coerceIn(0f, h - 1f); val y0 = fy.toInt(); val y1 = minOf(y0 + 1, h - 1); val ty = fy - y0
            for (x in 0 until g.width) {
                val fx = (x.toFloat() / STEP - .5f).coerceIn(0f, w - 1f); val x0 = fx.toInt(); val x1 = minOf(x0 + 1, w - 1); val tx = fx - x0
                fun p(a: Int, b: Int) = (paper.at[b * w + a].toInt() and 255).toFloat()
                val light = (p(x0, y0) * (1 - tx) + p(x1, y0) * tx) * (1 - ty) + (p(x0, y1) * (1 - tx) + p(x1, y1) * tx) * ty
                val i = y * g.width + x
                out[i] = ((g.at[i].toInt() and 255) * 255 / maxOf(light, 1f)).toInt().coerceAtMost(255).toByte()
            }
        }
        return Grey(g.width, g.height, out)
    }

    private fun most(g: Grey, r: Int, wide: Boolean): Grey {
        val out = ByteArray(g.at.size)
        for (y in 0 until g.height) for (x in 0 until g.width) {
            var m = 0
            for (d in -r..r) { val a = if (wide) (x + d).coerceIn(0, g.width - 1) else x; val b = if (wide) y else (y + d).coerceIn(0, g.height - 1); m = maxOf(m, g.at[b * g.width + a].toInt() and 255) }
            out[y * g.width + x] = m.toByte()
        }
        return Grey(g.width, g.height, out)
    }

    private fun blur(g: Grey, r: Int): Grey {
        fun pass(i: ByteArray, wide: Boolean) = ByteArray(i.size).also { o ->
            for (y in 0 until g.height) for (x in 0 until g.width) {
                var s = 0
                for (d in -r..r) { val a = if (wide) (x + d).coerceIn(0, g.width - 1) else x; val b = if (wide) y else (y + d).coerceIn(0, g.height - 1); s += i[b * g.width + a].toInt() and 255 }
                o[y * g.width + x] = (s / (2 * r + 1)).toByte()
            }
        }
        return Grey(g.width, g.height, pass(pass(g.at, true), false))
    }

    /** How far the lines of words lean, in degrees. The right turn puts their dark points into the fewest rows. */
    fun lean(g: Grey): Double {
        val s = g.smaller(4); val xs = IntArray(s.at.size); val ys = IntArray(s.at.size); var n = 0
        // Not the edge, where the table under the paper may show.
        for (y in s.height / 20 until s.height * 19 / 20) for (x in s.width / 20 until s.width * 19 / 20) if ((s.at[y * s.width + x].toInt() and 255) < 170) { xs[n] = x; ys[n] = y; n++ }
        if (n < 200) return 0.0
        var best = 0.0; var most = -1.0
        for (q in -32..32) {
            val deg = q / 4.0; val k = tan(deg * PI / 180); val rows = IntArray(s.height + s.width)
            for (i in 0 until n) { val r = (ys[i] - k * (xs[i] - s.width / 2)).roundToInt() + s.width / 2; if (r in rows.indices) rows[r]++ }
            val score = rows.sumOf { it.toDouble() * it }
            if (score > most) { most = score; best = deg }
        }
        return best
    }

    private fun level(g: Grey): Grey = lean(g).let { if (it == 0.0) g else turn(g, it) }

    fun turn(g: Grey, deg: Double): Grey {
        val c = cos(deg * PI / 180).toFloat(); val s = sin(deg * PI / 180).toFloat(); val cx = g.width / 2f; val cy = g.height / 2f
        val out = ByteArray(g.at.size) { -1 }
        for (y in 0 until g.height) for (x in 0 until g.width) {
            val fx = c * (x - cx) - s * (y - cy) + cx; val fy = s * (x - cx) + c * (y - cy) + cy
            val x0 = fx.toInt(); val y0 = fy.toInt()
            if (fx < 0 || fy < 0 || x0 >= g.width - 1 || y0 >= g.height - 1) continue
            val i = y0 * g.width + x0; val tx = fx - x0; val ty = fy - y0
            fun p(j: Int) = (g.at[j].toInt() and 255).toFloat()
            out[y * g.width + x] = ((p(i) * (1 - tx) + p(i + 1) * tx) * (1 - ty) + (p(i + g.width) * (1 - tx) + p(i + g.width + 1) * tx) * ty).toInt().toByte()
        }
        return Grey(g.width, g.height, out)
    }
}

/** Where words stand on a page, as parts of its width and height. */
@kotlinx.serialization.Serializable
data class Spot(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun with(o: Spot) = Spot(minOf(left, o.left), minOf(top, o.top), maxOf(right, o.right), maxOf(bottom, o.bottom))
}

/** Words that were read in one piece. A line of a bill comes in two when its amount stands far to the right. */
class Piece(val text: String, val spot: Spot)

/** One line segment on a multi-column form page, with 1-indexed [column] and horizontal [row] band. */
data class ColumnLine(val text: String, val spot: Spot, val column: Int, val row: Int)

internal object PageLines {
    /** Default horizontal gap (as a fraction of page width) that separates columns on forms. */
    const val DEFAULT_COLUMN_GAP = 0.06f
    private const val BOUNDARY_CLUSTER_GAP = 0.08f

    /** Pieces at the same height are one line, from left to right. Used by bills where right-edge amounts join their row. */
    fun of(pieces: List<Piece>): List<Piece> {
        val rows = mutableListOf<MutableList<Piece>>()
        pieces.filter { it.text.isNotBlank() }.sortedBy { it.spot.top + it.spot.bottom }.forEach { p ->
            val mid = (p.spot.top + p.spot.bottom) / 2; val row = rows.lastOrNull()
            if (row != null && row.all { o -> mid in o.spot.top..o.spot.bottom && (o.spot.right <= p.spot.left || p.spot.right <= o.spot.left) }) row += p else rows += mutableListOf(p)
        }
        return rows.map { r -> r.sortedBy { it.spot.left }.let { s -> Piece(s.joinToString(" ") { it.text.trim() }, s.map { it.spot }.reduce(Spot::with)) } }
    }

    /**
     * Form-only column-aware segmentation. Splits horizontal bands wherever the gap between adjacent
     * non-overlapping pieces exceeds [gapThreshold] of the page width, preserving separate columns.
     */
    fun ofColumns(pieces: List<Piece>, gapThreshold: Float = DEFAULT_COLUMN_GAP): List<ColumnLine> {
        val clean = pieces.filter { it.text.isNotBlank() }.sortedBy { (it.spot.top + it.spot.bottom) / 2f }
        if (clean.isEmpty()) return emptyList()

        val bands = mutableListOf<MutableList<Piece>>()
        clean.forEach { p ->
            val mid = (p.spot.top + p.spot.bottom) / 2f
            val band = bands.lastOrNull()
            if (band != null && band.all { o -> mid in o.spot.top..o.spot.bottom && (o.spot.right <= p.spot.left || p.spot.right <= o.spot.left) }) {
                band += p
            } else {
                bands += mutableListOf(p)
            }
        }

        val bandSegments: List<List<Piece>> = bands.map { band ->
            val sorted = band.sortedBy { it.spot.left }
            val segments = mutableListOf<MutableList<Piece>>()
            for (p in sorted) {
                val cur = segments.lastOrNull()
                val prev = cur?.lastOrNull()
                if (prev != null && p.spot.left - prev.spot.right <= gapThreshold) {
                    cur += p
                } else {
                    segments += mutableListOf(p)
                }
            }
            segments.map { seg ->
                Piece(seg.joinToString(" ") { it.text.trim() }, seg.map { it.spot }.reduce(Spot::with))
            }
        }

        // Derive vertical column gutters from bands that actually split into multiple segments.
        val gapCenters = bandSegments.asSequence()
            .filter { it.size >= 2 }
            .flatMap { segs ->
                segs.zipWithNext().asSequence().map { (a, b) -> (a.spot.right + b.spot.left) / 2f }
            }
            .sorted()
            .toList()

        val boundaries = mutableListOf<Float>()
        for (gc in gapCenters) {
            val last = boundaries.lastOrNull()
            if (last == null || gc - last > BOUNDARY_CLUSTER_GAP) {
                boundaries += gc
            } else {
                boundaries[boundaries.lastIndex] = (last + gc) / 2f
            }
        }

        val out = mutableListOf<ColumnLine>()
        bandSegments.forEachIndexed { rowIdx, segs ->
            val rowNum = rowIdx + 1
            segs.forEachIndexed { segIdx, seg ->
                val col = when {
                    boundaries.isEmpty() -> 1
                    segs.size == 1 && boundaries.any { b -> seg.spot.left < b - 0.02f && seg.spot.right > b + 0.02f } -> 1
                    else -> {
                        val center = (seg.spot.left + seg.spot.right) / 2f
                        val byBoundary = 1 + boundaries.count { center > it }
                        maxOf(byBoundary, if (segs.size > 1) segIdx + 1 else 1)
                    }
                }
                out += ColumnLine(seg.text, seg.spot, col, rowNum)
            }
        }
        return out
    }
}
