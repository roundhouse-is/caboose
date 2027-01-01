package app.caboose.vision

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import app.caboose.docs.DocReader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Strips EXIF, GPS, XMP, IPTC, comment, and text metadata from outgoing JPEG, PNG, WebP, and HEIF images.
 * Uses lossless segment/chunk stripping when orientation is absent or normal, and re-encodes upright
 * from pixels when EXIF orientation requests rotation or mirroring or for HEIF. Fails closed with
 * [IOException] when a recognized image format cannot be stripped or re-encoded.
 */
object ImageMeta {
    private val PNG_SIG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val ICC_PREFIX = "ICC_PROFILE\u0000".toByteArray(Charsets.ISO_8859_1)
    private val EXIF_PREFIX = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
    private val PNG_DROP = setOf("eXIf", "tEXt", "iTXt", "zTXt", "tIME", "pCAL", "sCAL")
    private val HEIF_BRANDS = setOf("heic", "heix", "hevc", "hevx", "heim", "heis", "hevm", "hevs", "mif1", "msf1")
    private const val HEADER_PROBE = 12
    private const val VP8X_EXIF_FLAG = 0x04
    private const val VP8X_XMP_FLAG = 0x08

    /** Strips metadata while preserving appearance and orientation. Throws [IOException] if a recognized image cannot be stripped or re-encoded. Non-image bytes are returned untouched. */
    fun strip(bytes: ByteArray): ByteArray {
        val format = detect(bytes) ?: return bytes
        val lossless = when (format) {
            Format.JPEG -> stripJpegLossless(bytes)
            Format.PNG -> stripPngLossless(bytes)
            Format.WEBP -> stripWebpLossless(bytes)
            Format.HEIF -> null
        }
        return lossless ?: reencodeUpright(bytes, format) ?: throw IOException("Could not strip ${format.name.lowercase()} metadata.")
    }

    /**
     * Copies [src] to [dest] with image or PDF metadata removed, leaving [src] untouched.
     * Other file types (audio, text, archives) are copied straight across without buffering whole files in RAM.
     */
    fun stripFileTo(src: File, dest: File) {
        val head = ByteArray(HEADER_PROBE)
        val n = src.inputStream().use { it.read(head) }
        val probe = if (n > 0) head.copyOf(n) else ByteArray(0)
        when {
            probe.size >= 5 && startsWith(probe, "%PDF-".toByteArray(Charsets.ISO_8859_1)) -> {
                DocReader.copyStrippedPdf(src, dest)
            }
            detect(probe) != null -> {
                val stripped = strip(src.readBytes())
                dest.writeBytes(stripped)
            }
            else -> {
                if (src.canonicalPath != dest.canonicalPath) src.copyTo(dest, overwrite = true)
            }
        }
    }

    /**
     * Returns true when [bytes] appears to contain JPEG EXIF/XMP/IPTC/comment metadata,
     * PNG metadata chunks, WebP EXIF/XMP chunks, or a HEIC/HEIF container.
     */
    internal fun hasMetadata(bytes: ByteArray): Boolean = when (detect(bytes)) {
        Format.JPEG -> jpegHasMetadata(bytes)
        Format.PNG -> pngHasMetadata(bytes)
        Format.WEBP -> webpHasMetadata(bytes)
        Format.HEIF -> true
        null -> false
    }

    /** Returns the MIME type for a recognized image header in [bytes], or null for other bytes. */
    internal fun mimeOf(bytes: ByteArray): String? = when (detect(bytes)) {
        Format.JPEG -> "image/jpeg"
        Format.PNG -> "image/png"
        Format.WEBP -> "image/webp"
        Format.HEIF -> "image/heif"
        null -> null
    }

    /** Returns the MIME type for a recognized image header in [file], or null for other files. */
    internal fun mimeOf(file: File): String? {
        val head = ByteArray(HEADER_PROBE)
        val n = runCatching { file.inputStream().use { it.read(head) } }.getOrDefault(0)
        return if (n > 0) mimeOf(head.copyOf(n)) else null
    }

    /** Replaces a `.heic` or `.heif` extension with the extension matching [outMime]; leaves other names unchanged. */
    internal fun outputName(name: String, outMime: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext != "heic" && ext != "heif") return name
        val next = when (outMime) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            else -> "jpg"
        }
        return "${name.substringBeforeLast('.')}.$next"
    }

    /** Reads EXIF orientation tag (1..8) from a TIFF block, with or without an `Exif\0\0` prefix. */
    internal fun exifOrientation(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int? {
        if (offset < 0 || length < 8 || offset + length > data.size) return null
        var tiff = offset
        var tiffLen = length
        if (tiffLen >= 6 && matchesAt(data, tiff, EXIF_PREFIX)) {
            tiff += 6
            tiffLen -= 6
        }
        if (tiffLen < 8) return null
        val order = when {
            data[tiff] == 'I'.code.toByte() && data[tiff + 1] == 'I'.code.toByte() -> ByteOrder.LITTLE_ENDIAN
            data[tiff] == 'M'.code.toByte() && data[tiff + 1] == 'M'.code.toByte() -> ByteOrder.BIG_ENDIAN
            else -> return null
        }
        val buf = ByteBuffer.wrap(data, tiff, tiffLen).slice().order(order)
        if ((buf.getShort(2).toInt() and 0xFFFF) != 42) return null
        val ifdOffset = buf.getInt(4)
        if (ifdOffset < 8 || ifdOffset + 2 > tiffLen) return null
        val count = buf.getShort(ifdOffset).toInt() and 0xFFFF
        var entry = ifdOffset + 2
        for (i in 0 until count) {
            if (entry + 12 > tiffLen) return null
            val tag = buf.getShort(entry).toInt() and 0xFFFF
            if (tag == 0x0112) {
                val type = buf.getShort(entry + 2).toInt() and 0xFFFF
                val valCount = buf.getInt(entry + 4)
                if (type == 3 && valCount == 1) {
                    val v = buf.getShort(entry + 8).toInt() and 0xFFFF
                    return if (v in 1..8) v else null
                }
                return null
            }
            entry += 12
        }
        return null
    }

    /** Rotation/flip matrix matching an EXIF orientation (1..8), or null for normal/unknown. */
    internal fun orientationMatrix(orientation: Int?): Matrix? = when (orientation) {
        2 -> Matrix().apply { postScale(-1f, 1f) }
        3 -> Matrix().apply { postRotate(180f) }
        4 -> Matrix().apply { postScale(1f, -1f) }
        5 -> Matrix().apply { postScale(-1f, 1f); postRotate(270f) }
        6 -> Matrix().apply { postRotate(90f) }
        7 -> Matrix().apply { postScale(-1f, 1f); postRotate(90f) }
        8 -> Matrix().apply { postRotate(270f) }
        else -> null
    }

    /** Applies EXIF orientation when decoding raw bytes with [BitmapFactory]. */
    fun applyExifOrientation(bytes: ByteArray, bmp: Bitmap): Bitmap {
        val exif = runCatching { ExifInterface(ByteArrayInputStream(bytes)) }.getOrNull() ?: return bmp
        return applyExif(exif, bmp)
    }

    /** Applies EXIF orientation from [file] without buffering the entire file in memory. */
    fun applyExifOrientation(file: File, bmp: Bitmap): Bitmap {
        val exif = runCatching { ExifInterface(file) }.getOrNull() ?: return bmp
        return applyExif(exif, bmp)
    }

    private fun applyExif(exif: ExifInterface, bmp: Bitmap): Bitmap {
        val rot = exif.rotationDegrees
        val flipped = exif.isFlipped
        if (rot == 0 && !flipped) return bmp
        val m = Matrix().apply {
            if (flipped) postScale(-1f, 1f)
            postRotate(rot.toFloat())
        }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true).also {
            if (it !== bmp) bmp.recycle()
        }
    }

    private enum class Format { JPEG, PNG, WEBP, HEIF }

    private fun detect(b: ByteArray): Format? = when {
        b.size >= 3 && u8(b, 0) == 0xFF && u8(b, 1) == 0xD8 && u8(b, 2) == 0xFF -> Format.JPEG
        b.size >= 8 && startsWith(b, PNG_SIG) -> Format.PNG
        b.size >= 12 &&
            b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte() && b[3] == 'F'.code.toByte() &&
            b[8] == 'W'.code.toByte() && b[9] == 'E'.code.toByte() && b[10] == 'B'.code.toByte() && b[11] == 'P'.code.toByte() -> Format.WEBP
        b.size >= 12 &&
            b[4] == 'f'.code.toByte() && b[5] == 't'.code.toByte() && b[6] == 'y'.code.toByte() && b[7] == 'p'.code.toByte() &&
            String(b, 8, 4, Charsets.ISO_8859_1) in HEIF_BRANDS -> Format.HEIF
        else -> null
    }

    /** Returns null when orientation needs pixel rotation or when the stream is malformed. */
    internal fun stripJpegLossless(bytes: ByteArray): ByteArray? {
        if (bytes.size < 4 || u8(bytes, 0) != 0xFF || u8(bytes, 1) != 0xD8) return null
        val out = ByteArrayOutputStream(bytes.size)
        out.write(0xFF)
        out.write(0xD8)
        var i = 2
        while (i < bytes.size) {
            if (u8(bytes, i) != 0xFF) return null
            while (i < bytes.size && u8(bytes, i) == 0xFF) i++
            if (i >= bytes.size) break
            val marker = u8(bytes, i)
            i++
            if (marker == 0xD9) {
                out.write(0xFF)
                out.write(0xD9)
                return out.toByteArray()
            }
            if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) {
                out.write(0xFF)
                out.write(marker)
                continue
            }
            if (i + 2 > bytes.size) return null
            val segLen = (u8(bytes, i) shl 8) or u8(bytes, i + 1)
            if (segLen < 2 || i + segLen > bytes.size) return null
            val payloadStart = i + 2
            val payloadLen = segLen - 2
            val keep = when (marker) {
                0xE1 -> {
                    val orient = if (payloadLen >= 6 && matchesAt(bytes, payloadStart, EXIF_PREFIX)) {
                        exifOrientation(bytes, payloadStart, payloadLen)
                    } else null
                    if (orient != null && orient != 1) return null
                    false
                }
                0xE2 -> payloadLen >= ICC_PREFIX.size && matchesAt(bytes, payloadStart, ICC_PREFIX)
                in 0xE3..0xED, 0xEF, 0xFE -> false
                else -> true
            }
            if (keep) {
                out.write(0xFF)
                out.write(marker)
                out.write(bytes, i, segLen)
            }
            i += segLen
            if (marker == 0xDA) {
                // Copy entropy-coded scan bytes verbatim until EOI or next non-restart marker.
                while (i < bytes.size) {
                    val b = u8(bytes, i)
                    if (b != 0xFF) {
                        out.write(b)
                        i++
                        continue
                    }
                    val ffStart = i
                    while (i < bytes.size && u8(bytes, i) == 0xFF) i++
                    if (i >= bytes.size) {
                        out.write(bytes, ffStart, i - ffStart)
                        return out.toByteArray()
                    }
                    val next = u8(bytes, i)
                    if (next == 0x00 || next in 0xD0..0xD7) {
                        out.write(bytes, ffStart, (i - ffStart) + 1)
                        i++
                    } else if (next == 0xD9) {
                        out.write(0xFF)
                        out.write(0xD9)
                        return out.toByteArray()
                    } else {
                        // Progressive scan or trailing marker before EOI; handle via marker loop.
                        i = ffStart
                        break
                    }
                }
            }
        }
        return out.toByteArray()
    }

    private fun jpegHasMetadata(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        var i = 2
        while (i < bytes.size) {
            if (u8(bytes, i) != 0xFF) return false
            while (i < bytes.size && u8(bytes, i) == 0xFF) i++
            if (i >= bytes.size) return false
            val marker = u8(bytes, i)
            i++
            if (marker == 0xD9 || marker == 0xDA) return false
            if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) continue
            if (i + 2 > bytes.size) return false
            val segLen = (u8(bytes, i) shl 8) or u8(bytes, i + 1)
            if (segLen < 2 || i + segLen > bytes.size) return false
            val payloadStart = i + 2
            val payloadLen = segLen - 2
            val bad = when (marker) {
                0xE1, in 0xE3..0xED, 0xEF, 0xFE -> true
                0xE2 -> !(payloadLen >= ICC_PREFIX.size && matchesAt(bytes, payloadStart, ICC_PREFIX))
                else -> false
            }
            if (bad) return true
            i += segLen
        }
        return false
    }

    /** Returns null when `eXIf` orientation needs pixel rotation or when a chunk is malformed. */
    internal fun stripPngLossless(bytes: ByteArray): ByteArray? {
        if (bytes.size < 8 || !startsWith(bytes, PNG_SIG)) return null
        val out = ByteArrayOutputStream(bytes.size)
        out.write(PNG_SIG)
        var i = 8
        while (i + 12 <= bytes.size) {
            val len = readIntBE(bytes, i)
            if (len < 0 || i + 12L + len > bytes.size.toLong()) return null
            val type = String(bytes, i + 4, 4, Charsets.ISO_8859_1)
            if (type == "eXIf") {
                val orient = exifOrientation(bytes, i + 8, len)
                if (orient != null && orient != 1) return null
            }
            if (type !in PNG_DROP) {
                out.write(bytes, i, 12 + len)
            }
            i += 12 + len
            if (type == "IEND") return out.toByteArray()
        }
        return null
    }

    private fun pngHasMetadata(bytes: ByteArray): Boolean {
        var i = 8
        while (i + 12 <= bytes.size) {
            val len = readIntBE(bytes, i)
            if (len < 0 || i + 12L + len > bytes.size.toLong()) return false
            val type = String(bytes, i + 4, 4, Charsets.ISO_8859_1)
            if (type in PNG_DROP) return true
            if (type == "IEND") return false
            i += 12 + len
        }
        return false
    }

    /** Returns null when `EXIF` orientation needs pixel rotation or when a chunk is malformed. */
    internal fun stripWebpLossless(bytes: ByteArray): ByteArray? {
        if (detect(bytes) != Format.WEBP) return null
        val body = ByteArrayOutputStream(bytes.size)
        body.write("WEBP".toByteArray(Charsets.ISO_8859_1))
        var i = 12
        while (i + 8 <= bytes.size) {
            val fourcc = String(bytes, i, 4, Charsets.ISO_8859_1)
            val size = readIntLE(bytes, i + 4)
            if (size < 0) return null
            val padded = size + (size and 1)
            if (i + 8L + size > bytes.size.toLong()) return null
            val chunkBytes = (i + 8L + padded).coerceAtMost(bytes.size.toLong()).toInt() - (i + 8)
            when (fourcc) {
                "EXIF" -> {
                    val orient = exifOrientation(bytes, i + 8, size)
                    if (orient != null && orient != 1) return null
                }
                "XMP " -> Unit
                "VP8X" -> {
                    body.write(bytes, i, 8)
                    val copy = bytes.copyOfRange(i + 8, i + 8 + chunkBytes)
                    if (copy.isNotEmpty()) {
                        copy[0] = (copy[0].toInt() and (VP8X_EXIF_FLAG or VP8X_XMP_FLAG).inv()).toByte()
                    }
                    body.write(copy)
                    if (size and 1 == 1 && chunkBytes == size) body.write(0)
                }
                else -> {
                    body.write(bytes, i, 8 + chunkBytes)
                    if (size and 1 == 1 && chunkBytes == size) body.write(0)
                }
            }
            i += 8 + chunkBytes
        }
        val payload = body.toByteArray()
        val out = ByteArrayOutputStream(payload.size + 8)
        out.write("RIFF".toByteArray(Charsets.ISO_8859_1))
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(payload.size).array())
        out.write(payload)
        return out.toByteArray()
    }

    private fun webpHasMetadata(bytes: ByteArray): Boolean {
        var i = 12
        while (i + 8 <= bytes.size) {
            val fourcc = String(bytes, i, 4, Charsets.ISO_8859_1)
            val size = readIntLE(bytes, i + 4)
            if (size < 0 || i + 8L + size > bytes.size.toLong()) return false
            if (fourcc == "EXIF" || fourcc == "XMP ") return true
            val padded = size + (size and 1)
            i += 8 + padded
        }
        return false
    }

    private fun reencodeUpright(bytes: ByteArray, format: Format): ByteArray? = runCatching {
        val upright = if (format == Format.HEIF) {
            decodeHeifUpright(bytes) ?: return@runCatching null
        } else {
            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
            applyExifOrientation(bytes, raw)
        }
        try {
            val compressFormat = when (format) {
                Format.PNG -> Bitmap.CompressFormat.PNG
                Format.WEBP -> webpCompressFormat()
                Format.JPEG -> Bitmap.CompressFormat.JPEG
                Format.HEIF -> if (upright.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
            }
            val quality = if (compressFormat == Bitmap.CompressFormat.PNG) 100 else 92
            val out = ByteArrayOutputStream()
            if (!upright.compress(compressFormat, quality, out) || out.size() == 0) return@runCatching null
            out.toByteArray()
        } finally {
            upright.recycle()
        }
    }.getOrNull()

    private fun decodeHeifUpright(bytes: ByteArray): Bitmap? =
        runCatching {
            // ImageDecoder applies HEIF irot/imir and EXIF orientation on API 28+.
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { d, _, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }.getOrNull() ?: runCatching {
            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
            applyExifOrientation(bytes, raw)
        }.getOrNull()

    @Suppress("DEPRECATION")
    private fun webpCompressFormat(): Bitmap.CompressFormat =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }

    private fun u8(b: ByteArray, i: Int): Int = b[i].toInt() and 0xFF
    private fun startsWith(b: ByteArray, prefix: ByteArray): Boolean = matchesAt(b, 0, prefix)
    private fun matchesAt(b: ByteArray, offset: Int, prefix: ByteArray): Boolean {
        if (offset < 0 || offset + prefix.size > b.size) return false
        for (k in prefix.indices) if (b[offset + k] != prefix[k]) return false
        return true
    }

    private fun readIntBE(b: ByteArray, i: Int): Int =
        ((u8(b, i) shl 24) or (u8(b, i + 1) shl 16) or (u8(b, i + 2) shl 8) or u8(b, i + 3))

    private fun readIntLE(b: ByteArray, i: Int): Int =
        (u8(b, i) or (u8(b, i + 1) shl 8) or (u8(b, i + 2) shl 16) or (u8(b, i + 3) shl 24))
}
