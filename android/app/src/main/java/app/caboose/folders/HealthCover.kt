package app.caboose.folders

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.Result
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.datamatrix.DataMatrixReader
import com.google.zxing.multi.GenericMultipleBarcodeReader
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Covers Data Matrix codes on health paper pages with solid black boxes before they go to the server.
 * The original file kept on the phone is never modified.
 */
object HealthCover {
    private const val MAX_PASSES = 10
    private const val PDF_LONG_EDGE = 2400

    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int)

    /** Expands the bounding box of [points] by 5% of box width/height per side, clamped to image bounds. */
    fun box(points: List<Pair<Float, Float>>, width: Int, height: Int): Box? {
        if (points.isEmpty() || width <= 0 || height <= 0) return null
        val minX = points.minOf { it.first }
        val maxX = points.maxOf { it.first }
        val minY = points.minOf { it.second }
        val maxY = points.maxOf { it.second }
        val padX = (maxX - minX) * 0.05f
        val padY = (maxY - minY) * 0.05f
        val left = floor((minX - padX).toDouble()).toInt().coerceIn(0, width)
        val top = floor((minY - padY).toDouble()).toInt().coerceIn(0, height)
        val right = ceil((maxX + padX).toDouble()).toInt().coerceIn(0, width)
        val bottom = ceil((maxY + padY).toDouble()).toInt().coerceIn(0, height)
        if (right <= left || bottom <= top) return null
        return Box(left, top, right, bottom)
    }

    /** Converts ARGB pixels to packed grayscale luminance bytes. */
    fun luminance(argb: IntArray): ByteArray {
        val out = ByteArray(argb.size)
        for (i in argb.indices) {
            val c = argb[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            out[i] = (((r * 77) + (g * 151) + (b * 28)) ushr 8).toByte()
        }
        return out
    }

    private fun hints(): Map<DecodeHintType, Any> = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.DATA_MATRIX),
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.ALSO_INVERTED to true,
    )

    private fun decodeWindow(
        grey: ByteArray,
        fullWidth: Int,
        fullHeight: Int,
        left: Int,
        top: Int,
        cw: Int,
        ch: Int,
        h: Map<DecodeHintType, Any>,
    ): List<Pair<Result, Pair<Float, Float>>> {
        if (cw < 16 || ch < 16) return emptyList()
        val source = PlanarYUVLuminanceSource(grey, fullWidth, fullHeight, left, top, cw, ch, false)
        for (binarizer in listOf(HybridBinarizer(source), GlobalHistogramBinarizer(source))) {
            val bitmap = BinaryBitmap(binarizer)
            val multi = runCatching {
                GenericMultipleBarcodeReader(DataMatrixReader()).decodeMultiple(bitmap, h).toList()
            }.getOrNull().orEmpty()
            if (multi.isNotEmpty()) return multi.map { it to (left.toFloat() to top.toFloat()) }
            val single = runCatching {
                DataMatrixReader().decode(bitmap, h)
            }.getOrNull()
            if (single != null) return listOf(single to (left.toFloat() to top.toFloat()))
        }
        return emptyList()
    }

    private fun windows(width: Int, height: Int): List<IntArray> {
        val list = ArrayList<IntArray>()
        fun add(lx: Float, ty: Float, wf: Float, hf: Float) {
            val l = (width * lx).toInt().coerceIn(0, width - 1)
            val t = (height * ty).toInt().coerceIn(0, height - 1)
            val cw = (width * wf).toInt().coerceAtMost(width - l)
            val ch = (height * hf).toInt().coerceAtMost(height - t)
            if (cw >= 16 && ch >= 16) list.add(intArrayOf(l, t, cw, ch))
        }
        // Full frame
        add(0f, 0f, 1f, 1f)
        // Overlapping halves
        add(0f, 0f, 0.6f, 1f)
        add(0.4f, 0f, 0.6f, 1f)
        add(0f, 0f, 1f, 0.6f)
        add(0f, 0.4f, 1f, 0.6f)
        // 2x2 overlapping grid (60% x 60%)
        for (gy in floatArrayOf(0f, 0.4f)) {
            for (gx in floatArrayOf(0f, 0.4f)) {
                add(gx, gy, 0.6f, 0.6f)
            }
        }
        // 3x3 overlapping grid (45% x 45%)
        for (gy in floatArrayOf(0f, 0.275f, 0.55f)) {
            for (gx in floatArrayOf(0f, 0.275f, 0.55f)) {
                add(gx, gy, 0.45f, 0.45f)
            }
        }
        return list
    }

    private fun downsample2x(grey: ByteArray, width: Int, height: Int): Triple<ByteArray, Int, Int> {
        val nw = (width / 2).coerceAtLeast(1)
        val nh = (height / 2).coerceAtLeast(1)
        val out = ByteArray(nw * nh)
        for (y in 0 until nh) {
            val sy = y * 2
            for (x in 0 until nw) {
                val sx = x * 2
                val a = grey[sy * width + sx].toInt() and 0xFF
                val b = grey[sy * width + (sx + 1).coerceAtMost(width - 1)].toInt() and 0xFF
                val c = grey[(sy + 1).coerceAtMost(height - 1) * width + sx].toInt() and 0xFF
                val d = grey[(sy + 1).coerceAtMost(height - 1) * width + (sx + 1).coerceAtMost(width - 1)].toInt() and 0xFF
                out[y * nw + x] = ((a + b + c + d) ushr 2).toByte()
            }
        }
        return Triple(out, nw, nh)
    }

    private fun scan(grey: ByteArray, width: Int, height: Int): List<Box> {
        val h = hints()
        val found = LinkedHashSet<Box>()
        for (win in windows(width, height)) {
            val hits = decodeWindow(grey, width, height, win[0], win[1], win[2], win[3], h)
            for ((r, offset) in hits) {
                val pts = r.resultPoints?.map { (it.x + offset.first) to (it.y + offset.second) }.orEmpty()
                box(pts, width, height)?.let(found::add)
            }
        }
        return found.toList()
    }

    /** Finds bounding boxes for all detectable Data Matrix codes in [grey]. */
    fun findBoxes(grey: ByteArray, width: Int, height: Int): List<Box> {
        if (width <= 0 || height <= 0 || grey.size < width * height) return emptyList()
        val direct = scan(grey, width, height)
        if (direct.isNotEmpty() || maxOf(width, height) <= 1800) return direct
        val (small, sw, sh) = downsample2x(grey, width, height)
        return scan(small, sw, sh).mapNotNull { b ->
            box(
                listOf(
                    (b.left * 2f) to (b.top * 2f),
                    (b.right * 2f) to (b.bottom * 2f),
                ),
                width,
                height,
            )
        }.distinct()
    }

    /** Covers every detected Data Matrix code in a copy of [argb]. Returns covered pixels and whether anything changed. */
    fun coverPixels(argb: IntArray, width: Int, height: Int): Pair<IntArray, Boolean> {
        val out = argb.copyOf()
        var changed = false
        for (pass in 0 until MAX_PASSES) {
            val grey = luminance(out)
            val boxes = findBoxes(grey, width, height)
            if (boxes.isEmpty()) break
            var drew = false
            for (b in boxes) {
                for (y in b.top until b.bottom) {
                    val row = y * width
                    for (x in b.left until b.right) {
                        if (out[row + x] != Color.BLACK) {
                            out[row + x] = Color.BLACK
                            drew = true
                        }
                    }
                }
            }
            if (!drew) break
            changed = true
        }
        return out to changed
    }

    /** Returns a new bitmap with Data Matrix codes covered, and whether any box was drawn. */
    fun coverBitmap(src: Bitmap): Pair<Bitmap, Boolean> {
        val w = src.width
        val h = src.height
        val argb = IntArray(w * h)
        src.getPixels(argb, 0, w, 0, 0, w, h)
        val (covered, changed) = coverPixels(argb, w, h)
        if (!changed) return src to false
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(covered, 0, w, 0, 0, w, h)
        return out to true
    }

    /** Decodes [jpeg], covers any Data Matrix codes, and returns re-encoded JPEG only when changed. */
    fun coverJpeg(jpeg: ByteArray): Pair<ByteArray, Boolean> {
        val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return jpeg to false
        return try {
            val (covered, changed) = coverBitmap(bmp)
            if (!changed) {
                jpeg to false
            } else {
                try {
                    val out = ByteArrayOutputStream().also { covered.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
                    out to true
                } finally {
                    if (covered !== bmp) covered.recycle()
                }
            }
        } finally {
            bmp.recycle()
        }
    }

    /**
     * Renders every page of [src] and writes a covered PDF to [out] if any page has a Data Matrix code.
     * Returns true when [out] was written with covered pages, false when no codes were found.
     */
    fun coverPdf(src: File, out: File): Boolean {
        val pfd = runCatching { ParcelFileDescriptor.open(src, ParcelFileDescriptor.MODE_READ_ONLY) }.getOrNull() ?: return false
        return pfd.use { fd ->
            val renderer = runCatching { PdfRenderer(fd) }.getOrNull() ?: return@use false
            renderer.use { r ->
                val count = r.pageCount
                if (count <= 0) return@use false
                val doc = PdfDocument()
                var anyCovered = false
                try {
                    val paint = Paint()
                    for (i in 0 until count) {
                        r.openPage(i).use { p ->
                            val scale = (PDF_LONG_EDGE.toFloat() / maxOf(p.width, p.height)).coerceAtMost(2f).coerceAtLeast(1f)
                            val w = (p.width * scale).toInt().coerceAtLeast(1)
                            val h = (p.height * scale).toInt().coerceAtLeast(1)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(Color.WHITE)
                            p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val (covered, changed) = coverBitmap(bmp)
                            if (changed) anyCovered = true
                            val pageInfo = PdfDocument.PageInfo.Builder(p.width, p.height, i + 1).create()
                            val pdfPage = doc.startPage(pageInfo)
                            val dest = android.graphics.Rect(0, 0, p.width, p.height)
                            pdfPage.canvas.drawBitmap(covered, null, dest, paint)
                            doc.finishPage(pdfPage)
                            if (covered !== bmp) covered.recycle()
                            bmp.recycle()
                        }
                    }
                    if (!anyCovered) return@use false
                    out.parentFile?.mkdirs()
                    val raw = ByteArrayOutputStream().also { doc.writeTo(it) }.toByteArray()
                    out.writeBytes(app.caboose.docs.DocReader.stripPdfMetadata(raw, keepTitle = false))
                    true
                } finally {
                    doc.close()
                }
            }
        }
    }
}
