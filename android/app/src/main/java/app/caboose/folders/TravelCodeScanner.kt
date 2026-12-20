package app.caboose.folders

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import app.caboose.vision.Photo
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.MultiFormatWriter
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.Result
import com.google.zxing.ResultPoint
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.GenericMultipleBarcodeReader
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

/**
 * On-device barcode scanner using ZXing core (already bundled in Caboose):
 * requires no Google Play services, works offline and on sideload builds,
 * adds zero library bytes to the APK, and runs directly in JVM unit tests.
 */
object TravelCodeScanner {
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width get() = right - left
        val height get() = bottom - top
    }

    data class ScannedCode(
        val format: String,
        val value: String,
        val box: Box,
        val blurry: Boolean,
    )

    private val formats = listOf(BarcodeFormat.QR_CODE, BarcodeFormat.AZTEC, BarcodeFormat.PDF_417)

    private fun hints(): Map<DecodeHintType, Any> = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to formats,
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.ALSO_INVERTED to true,
    )

    private fun formatName(f: BarcodeFormat): String? = when (f) {
        BarcodeFormat.QR_CODE -> TravelCodeFormat.QR
        BarcodeFormat.AZTEC -> TravelCodeFormat.AZTEC
        BarcodeFormat.PDF_417 -> TravelCodeFormat.PDF417
        BarcodeFormat.CODE_128 -> TravelCodeFormat.CODE128
        else -> null
    }

    private fun zxingFormat(name: String): BarcodeFormat? = when (name) {
        TravelCodeFormat.QR -> BarcodeFormat.QR_CODE
        TravelCodeFormat.AZTEC -> BarcodeFormat.AZTEC
        TravelCodeFormat.PDF417 -> BarcodeFormat.PDF_417
        TravelCodeFormat.CODE128 -> BarcodeFormat.CODE_128
        else -> null
    }

    /**
     * Computes a safe bounding box around ZXing [points] without clipping finder patterns.
     * QR `resultPoints` are finder centers, so we infer the 4th corner and pad by 0.28 * span.
     * PDF417 `resultPoints` may contain nulls.
     */
    fun box(points: Array<out ResultPoint?>?, offsetX: Float, offsetY: Float, width: Int, height: Int, format: String): Box? {
        val pts = points?.filterNotNull().orEmpty().map { (it.x + offsetX) to (it.y + offsetY) }
        if (pts.isEmpty() || width <= 0 || height <= 0) return null

        val expanded = if (format == TravelCodeFormat.QR && pts.size >= 3) {
            // Find the three finder pattern centers (bottomLeft, topLeft, topRight) and infer bottomRight.
            val p0 = pts[0]; val p1 = pts[1]; val p2 = pts[2]
            val fourth = (p0.first + p2.first - p1.first) to (p0.second + p2.second - p1.second)
            pts + fourth
        } else {
            pts
        }

        val minX = expanded.minOf { it.first }
        val maxX = expanded.maxOf { it.first }
        val minY = expanded.minOf { it.second }
        val maxY = expanded.maxOf { it.second }
        val bw = (maxX - minX).coerceAtLeast(1f)
        val bh = (maxY - minY).coerceAtLeast(1f)

        val (padX, padY) = when (format) {
            TravelCodeFormat.QR -> {
                val span = if (pts.size >= 3) {
                    maxOf(hypot(pts[1].first - pts[0].first, pts[1].second - pts[0].second), hypot(pts[2].first - pts[1].first, pts[2].second - pts[1].second))
                } else {
                    maxOf(bw, bh)
                }
                val pad = maxOf(16f, span * 0.28f)
                pad to pad
            }
            TravelCodeFormat.PDF417 -> maxOf(16f, bw * 0.08f) to maxOf(16f, bh * 0.18f)
            else -> {
                val pad = maxOf(16f, maxOf(bw, bh) * 0.16f)
                pad to pad
            }
        }

        val left = floor((minX - padX).toDouble()).toInt().coerceIn(0, width)
        val top = floor((minY - padY).toDouble()).toInt().coerceIn(0, height)
        val right = ceil((maxX + padX).toDouble()).toInt().coerceIn(0, width)
        val bottom = ceil((maxY + padY).toDouble()).toInt().coerceIn(0, height)
        if (right <= left || bottom <= top) return null
        return Box(left, top, right, bottom)
    }

    private fun cropGrey(grey: ByteArray, fullW: Int, box: Box): ByteArray {
        val cw = box.width
        val ch = box.height
        val out = ByteArray(cw * ch)
        for (y in 0 until ch) {
            System.arraycopy(grey, (box.top + y) * fullW + box.left, out, y * cw, cw)
        }
        return out
    }

    private fun overlaps(a: Box, b: Box): Boolean {
        val ix0 = maxOf(a.left, b.left); val iy0 = maxOf(a.top, b.top)
        val ix1 = minOf(a.right, b.right); val iy1 = minOf(a.bottom, b.bottom)
        if (ix1 <= ix0 || iy1 <= iy0) return false
        val inter = (ix1 - ix0).toDouble() * (iy1 - iy0).toDouble()
        val minArea = minOf(a.width * a.height, b.width * b.height).toDouble()
        return minArea > 0 && inter / minArea > 0.5
    }

    private fun decodeWindow(
        grey: ByteArray,
        fullW: Int,
        fullH: Int,
        left: Int,
        top: Int,
        cw: Int,
        ch: Int,
        h: Map<DecodeHintType, Any>,
    ): List<Pair<Result, Pair<Float, Float>>> {
        if (cw < 24 || ch < 24) return emptyList()
        val source = PlanarYUVLuminanceSource(grey, fullW, fullH, left, top, cw, ch, false)
        val found = ArrayList<Pair<Result, Pair<Float, Float>>>()
        for (binarizer in listOf(HybridBinarizer(source), GlobalHistogramBinarizer(source))) {
            val bitmap = BinaryBitmap(binarizer)
            val multi = runCatching {
                GenericMultipleBarcodeReader(MultiFormatReader()).decodeMultiple(bitmap, h).toList()
            }.getOrNull().orEmpty()
            if (multi.isNotEmpty()) {
                found += multi.map { it to (left.toFloat() to top.toFloat()) }
                break
            }
            val single = runCatching {
                MultiFormatReader().decode(bitmap, h)
            }.getOrNull()
            if (single != null) {
                found += single to (left.toFloat() to top.toFloat())
                break
            }
        }
        return found
    }

    private fun windows(width: Int, height: Int): List<IntArray> {
        val list = ArrayList<IntArray>()
        fun add(lx: Float, ty: Float, wf: Float, hf: Float) {
            val l = (width * lx).toInt().coerceIn(0, (width - 1).coerceAtLeast(0))
            val t = (height * ty).toInt().coerceIn(0, (height - 1).coerceAtLeast(0))
            val cw = (width * wf).toInt().coerceAtMost(width - l)
            val ch = (height * hf).toInt().coerceAtMost(height - t)
            if (cw >= 24 && ch >= 24) list += intArrayOf(l, t, cw, ch)
        }
        add(0f, 0f, 1f, 1f)
        add(0f, 0f, 0.6f, 1f)
        add(0.4f, 0f, 0.6f, 1f)
        add(0f, 0f, 1f, 0.6f)
        add(0f, 0.4f, 1f, 0.6f)
        for (gy in floatArrayOf(0f, 0.4f)) {
            for (gx in floatArrayOf(0f, 0.4f)) {
                add(gx, gy, 0.6f, 0.6f)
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
            val sy1 = (sy + 1).coerceAtMost(height - 1)
            for (x in 0 until nw) {
                val sx = x * 2
                val sx1 = (sx + 1).coerceAtMost(width - 1)
                val a = grey[sy * width + sx].toInt() and 0xFF
                val b = grey[sy * width + sx1].toInt() and 0xFF
                val c = grey[sy1 * width + sx].toInt() and 0xFF
                val d = grey[sy1 * width + sx1].toInt() and 0xFF
                out[y * nw + x] = ((a + b + c + d) ushr 2).toByte()
            }
        }
        return Triple(out, nw, nh)
    }

    private fun scanGrey(grey: ByteArray, width: Int, height: Int, scaleFactor: Float): List<Pair<String, Pair<String, Box>>> {
        val h = hints()
        val out = ArrayList<Pair<String, Pair<String, Box>>>()
        for (win in windows(width, height)) {
            val hits = decodeWindow(grey, width, height, win[0], win[1], win[2], win[3], h)
            for ((r, offset) in hits) {
                val fmt = formatName(r.barcodeFormat) ?: continue
                val value = r.text.orEmpty()
                val rawBox = box(r.resultPoints, offset.first, offset.second, width, height, fmt) ?: continue
                val scaled = if (scaleFactor == 1f) rawBox else Box(
                    (rawBox.left * scaleFactor).toInt(),
                    (rawBox.top * scaleFactor).toInt(),
                    (rawBox.right * scaleFactor).toInt(),
                    (rawBox.bottom * scaleFactor).toInt(),
                )
                if (out.none { (f, vb) -> (value.isNotEmpty() && f == fmt && vb.first == value) || overlaps(vb.second, scaled) }) {
                    out += fmt to (value to scaled)
                }
            }
            // Fast path: full-frame decode usually finds everything on clean PDFs.
            if (win[0] == 0 && win[1] == 0 && win[2] == width && win[3] == height && out.isNotEmpty()) break
        }
        return out
    }

    /** Scans raw ARGB pixels for QR, Aztec and PDF417 travel codes. */
    fun scanPixels(argb: IntArray, width: Int, height: Int): List<ScannedCode> {
        if (width <= 0 || height <= 0 || argb.size < width * height) return emptyList()
        val grey = HealthCover.luminance(argb)
        val raw = scanGrey(grey, width, height, 1f).ifEmpty {
            if (maxOf(width, height) > 1200) {
                val (small, sw, sh) = downsample2x(grey, width, height)
                scanGrey(small, sw, sh, 2f)
            } else emptyList()
        }
        return raw.map { (fmt, vb) ->
            val clamped = Box(
                vb.second.left.coerceIn(0, width),
                vb.second.top.coerceIn(0, height),
                vb.second.right.coerceIn(0, width),
                vb.second.bottom.coerceIn(0, height),
            )
            val cropG = cropGrey(grey, width, clamped)
            val blurry = TravelCodeSharpness.isBlurry(cropG, clamped.width, clamped.height, fmt)
            ScannedCode(fmt, vb.first, clamped, blurry)
        }
    }

    /** Renders a sharp black-on-white barcode matrix for redrawing a blurry code from its decoded value. */
    fun redraw(value: String, format: String): BitMatrix? {
        if (value.isEmpty()) return null
        val f = zxingFormat(format) ?: return null
        val w = when (f) { BarcodeFormat.CODE_128, BarcodeFormat.PDF_417 -> 900; else -> 512 }
        val h = when (f) { BarcodeFormat.CODE_128 -> 1; BarcodeFormat.PDF_417 -> 240; else -> 512 }
        return runCatching {
            MultiFormatWriter().encode(
                value,
                f,
                w,
                h,
                mapOf(EncodeHintType.CHARACTER_SET to "ISO-8859-1", EncodeHintType.MARGIN to 4),
            )
        }.getOrNull()
    }
}

/** Manages cached lossless barcode crops and manifests in `cacheDir/boarding-codes/`. */
object TravelCodeStore {
    private const val DIR = "boarding-codes"
    private const val MAX_PAGES = 8
    private const val PDF_LONG_EDGE = 2400
    private val json = Json { ignoreUnknownKeys = true }

    private fun dir(ctx: Context) = File(ctx.cacheDir, DIR)
    private fun manifest(ctx: Context, f: FolderFile) = File(dir(ctx), "${f.id}-${f.size}.json")
    private fun cropFile(ctx: Context, f: FolderFile, page: Int, index: Int) = File(dir(ctx), "${f.id}-${f.size}_p${page}_${index}.png")

    private fun formatFromPass(f: BarcodeFormat?): String = when (f) {
        BarcodeFormat.QR_CODE -> TravelCodeFormat.QR
        BarcodeFormat.AZTEC -> TravelCodeFormat.AZTEC
        BarcodeFormat.PDF_417 -> TravelCodeFormat.PDF417
        BarcodeFormat.CODE_128 -> TravelCodeFormat.CODE128
        else -> ""
    }

    private fun scanBitmap(ctx: Context, f: FolderFile, page: Int, bmp: Bitmap): List<DetectedCode> {
        val w = bmp.width; val h = bmp.height
        val argb = IntArray(w * h)
        bmp.getPixels(argb, 0, w, 0, 0, w, h)
        val hits = TravelCodeScanner.scanPixels(argb, w, h)
        val out = ArrayList<DetectedCode>()
        for ((i, hit) in hits.withIndex()) {
            val cw = hit.box.width.coerceAtLeast(1)
            val ch = hit.box.height.coerceAtLeast(1)
            val crop = Bitmap.createBitmap(bmp, hit.box.left, hit.box.top, cw, ch)
            val target = cropFile(ctx, f, page, i)
            runCatching {
                dir(ctx).mkdirs()
                target.outputStream().use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }.onSuccess {
                out += DetectedCode(page, hit.format, hit.value, target.absolutePath, hit.blurry)
            }
            if (crop !== bmp) crop.recycle()
        }
        return out
    }

    /** Loads cached detections for [f] or scans it offline and writes lossless PNG crops + JSON manifest. */
    fun scan(ctx: Context, f: FolderFile): List<DetectedCode> {
        val mFile = manifest(ctx, f)
        if (mFile.isFile) {
            val cached = runCatching { json.decodeFromString<List<DetectedCode>>(mFile.readText()) }.getOrNull()
            if (cached != null && cached.all { it.cropPath.isEmpty() || File(it.cropPath).isFile }) {
                return cached
            }
        }
        val src = FolderFiles.file(ctx, f)
        if (!src.isFile) return emptyList()
        dir(ctx).mkdirs()
        val results = ArrayList<DetectedCode>()
        when {
            f.mime == FolderFile.PASS -> {
                val p = Pass.of(src)
                val fmt = formatFromPass(p?.format)
                if (p != null && fmt.isNotEmpty() && p.message.isNotEmpty()) {
                    results += DetectedCode(
                        page = 0,
                        format = fmt,
                        value = p.message,
                        cropPath = "",
                        blurry = false,
                        isPass = true,
                        pkpassBoarding = p.style == "boardingPass",
                        alt = p.alt,
                    )
                }
            }
            f.mime == FolderFile.PDF -> {
                try {
                    ParcelFileDescriptor.open(src, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                        PdfRenderer(fd).use { r ->
                            val count = minOf(r.pageCount, MAX_PAGES)
                            for (i in 0 until count) {
                                r.openPage(i).use { p ->
                                    val scale = (PDF_LONG_EDGE.toFloat() / maxOf(p.width, p.height)).coerceIn(1f, 3f)
                                    val w = (p.width * scale).toInt().coerceAtLeast(1)
                                    val h = (p.height * scale).toInt().coerceAtLeast(1)
                                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                    bmp.eraseColor(Color.WHITE)
                                    p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    results += scanBitmap(ctx, f, i, bmp)
                                    bmp.recycle()
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
            f.mime.startsWith("image/") -> {
                val bmp = runCatching { Photo.decode(ctx, Uri.fromFile(src), PDF_LONG_EDGE) }.getOrNull()
                    ?: runCatching { BitmapFactory.decodeFile(src.path) }.getOrNull()
                if (bmp != null) {
                    results += scanBitmap(ctx, f, 0, bmp)
                    bmp.recycle()
                }
            }
        }
        try {
            mFile.writeText(json.encodeToString(results))
        } catch (_: Exception) {
        }
        return results
    }

    /** Returns detected codes keyed by paper row id for all in-folder papers that have files. */
    fun forPapers(ctx: Context, papers: List<FolderMail>, files: List<FolderFile>): Map<Long, List<DetectedCode>> {
        val byId = files.associateBy { it.id }
        val out = HashMap<Long, List<DetectedCode>>()
        for (p in papers) {
            if (p.place != FolderMail.IN) continue
            val f = byId[p.file] ?: continue
            val found = scan(ctx, f)
            if (found.isNotEmpty()) out[p.id] = found
        }
        return out
    }

    /** Removes cached manifests and crops for files no longer held by any folder. */
    fun tidy(ctx: Context, keptIds: Set<Long>) {
        dir(ctx).listFiles()?.forEach { file ->
            val id = file.name.substringBefore('-').toLongOrNull()
            if (id == null || id !in keptIds) file.delete()
        }
    }
}
