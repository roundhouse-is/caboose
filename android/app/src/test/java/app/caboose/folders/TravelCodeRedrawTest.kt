package app.caboose.folders

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.ui.BoardingPassImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.aztec.encoder.Encoder
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Raw-byte redraw rules: redraw only from bytes the reader gives, never from decoded text, and only when read back equal. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TravelCodeRedrawTest {
    private val white = Color.WHITE
    private val black = Color.BLACK
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val json = Json { ignoreUnknownKeys = true }

    private fun argb(matrix: com.google.zxing.common.BitMatrix): IntArray =
        IntArray(matrix.width * matrix.height) { i -> if (matrix[i % matrix.width, i / matrix.width]) black else white }

    /** An invented Aztec code with every byte value 0 to 255, drawn as a page. */
    private fun allBytesPage(scale: Int, w: Int, h: Int, ox: Int, oy: Int): IntArray {
        val raw = ByteArray(256) { it.toByte() }
        val matrix = Encoder.encode(raw).matrix
        val page = IntArray(w * h) { white }
        for (my in 0 until matrix.height) for (mx in 0 until matrix.width) {
            if (!matrix[mx, my]) continue
            for (sy in 0 until scale) for (sx in 0 until scale) {
                val x = ox + mx * scale + sx
                val y = oy + my * scale + sy
                if (x in 0 until w && y in 0 until h) page[y * w + x] = black
            }
        }
        return page
    }

    @Test fun sharpAllBytesAztecRedrawsAndReadsBackEqual() {
        val raw = ByteArray(256) { it.toByte() }
        val w = 900; val h = 900
        val page = allBytesPage(scale = 6, w = w, h = h, ox = 200, oy = 200)
        val hits = TravelCodeScanner.scanPixels(page, w, h)
        assertEquals("expected 1 aztec code", 1, hits.size)
        val hit = hits.single()
        assertEquals(TravelCodeFormat.AZTEC, hit.format)
        assertArrayEquals(raw, hit.raw)
        assertFalse(hit.blurry)
        val matrix = TravelCodeScanner.redraw(hit.raw, hit.format)
        assertNotNull("sharp Aztec raw bytes must redraw", matrix)
        val back = TravelCodeScanner.scanPixels(argb(matrix!!), matrix.width, matrix.height)
        assertEquals(1, back.size)
        assertArrayEquals(raw, back.single().raw)
    }

    // The normal encoder picks a mask the reader cannot find for this all-bytes pattern.
    private fun compactQr(raw: ByteArray): com.google.zxing.common.BitMatrix =
        com.google.zxing.MultiFormatWriter().encode(
            String(raw, Charsets.ISO_8859_1),
            BarcodeFormat.QR_CODE,
            900,
            900,
            mapOf(com.google.zxing.EncodeHintType.MARGIN to 4, com.google.zxing.EncodeHintType.QR_COMPACT to true),
        )

    @Test fun binaryQrAllBytesRedrawsAndReadsBackEqual() {
        val raw = ByteArray(256) { it.toByte() }
        val matrix = compactQr(raw)
        val hit = TravelCodeScanner.scanPixels(argb(matrix), matrix.width, matrix.height).single()
        assertEquals(TravelCodeFormat.QR, hit.format)
        assertArrayEquals(raw, hit.raw)
        assertFalse(hit.blurry)
        val redrawn = TravelCodeScanner.redraw(hit.raw, hit.format)
        assertNotNull("binary QR raw bytes must redraw", redrawn)
        val back = TravelCodeScanner.scanPixels(argb(redrawn!!), redrawn.width, redrawn.height).single()
        assertEquals(TravelCodeFormat.QR, back.format)
        assertArrayEquals(raw, back.raw)
    }

    private fun boxBlur(src: IntArray, w: Int, h: Int, radius: Int, passes: Int): IntArray {
        var cur = src.copyOf()
        repeat(passes) {
            val next = IntArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                var sum = 0
                var count = 0
                for (dy in -radius..radius) {
                    val py = (y + dy).coerceIn(0, h - 1)
                    for (dx in -radius..radius) {
                        val px = (x + dx).coerceIn(0, w - 1)
                        sum += cur[py * w + px] and 0xFF
                        count++
                    }
                }
                val v = sum / count
                next[y * w + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
            cur = next
        }
        return cur
    }

    private fun cropFile(pixels: IntArray, w: Int, box: TravelCodeScanner.Box): String {
        val crop = IntArray(box.width * box.height)
        for (y in 0 until box.height) System.arraycopy(pixels, (box.top + y) * w + box.left, crop, y * box.width, box.width)
        val bmp = Bitmap.createBitmap(crop, box.width, box.height, Bitmap.Config.ARGB_8888)
        val f = File(ctx.cacheDir, "cutout-${System.nanoTime()}.png")
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return f.absolutePath
    }

    private fun plainQrPage(payload: ByteArray, size: Int, scale: Int): IntArray {
        val matrix = TravelCodeScanner.encodeRaw(payload, BarcodeFormat.QR_CODE, 0, 0, 2)!!
        val page = IntArray(size * size) { white }
        val ox = (size - matrix.width * scale) / 2
        val oy = (size - matrix.height * scale) / 2
        for (my in 0 until matrix.height) for (mx in 0 until matrix.width) {
            if (!matrix[mx, my]) continue
            for (sy in 0 until scale) for (sx in 0 until scale) {
                val x = ox + mx * scale + sx
                val y = oy + my * scale + sy
                if (x in 0 until size && y in 0 until size) page[y * size + x] = black
            }
        }
        return page
    }

    @Test fun blurredQrScansBlurryAndRedrawsOrShowsCutOut() {
        val expected = byteArrayOf(0x54, 0x49, 0x43, 0x4B, 0x45, 0x54, 0x2D, 0xE4.toByte())
        val w = 320
        val page = boxBlur(plainQrPage(expected, w, scale = 8), w, w, radius = 4, passes = 1)
        val hits = TravelCodeScanner.scanPixels(page, w, w)
        assertEquals("expected 1 blurred qr code", 1, hits.size)
        val hit = hits.single()
        assertEquals(TravelCodeFormat.QR, hit.format)
        assertArrayEquals(expected, hit.raw)
        assertTrue("a blurred picture must be flagged blurry", hit.blurry)
        val crop = cropFile(page, w, hit.box)
        try {
            val blurry = item(crop, hit.raw).copy(format = hit.format, value = hit.value, blurry = hit.blurry)
            val loaded = runBlocking { BoardingPassImage.load(ctx, blurry, emptyList()) }
            if (loaded.redrawn) {
                val bmp = loaded.bitmap!!
                val pixels = IntArray(bmp.width * bmp.height)
                bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                val back = TravelCodeScanner.scanPixels(pixels, bmp.width, bmp.height)
                assertEquals(1, back.size)
                assertEquals(TravelCodeFormat.QR, back.single().format)
                assertArrayEquals("redraw must keep the original bytes", expected, back.single().raw)
            } else {
                val bmp = loaded.bitmap!!
                assertEquals("fallback must be the original cut-out", page[(hit.box.top + 5) * w + hit.box.left + 5], bmp.getPixel(5, 5))
            }
        } finally {
            File(crop).delete()
        }
    }

    @Test fun plainTextQrRedrawsAsBefore() {
        val payload = "NR-R41-SLV-KMK-20261226-MIA-42"
        val matrix = TravelCodeScanner.encodeRaw(payload.toByteArray(Charsets.UTF_8), BarcodeFormat.QR_CODE, 512, 512, 4)!!
        val pixels = argb(matrix)
        val hit = TravelCodeScanner.scanPixels(pixels, matrix.width, matrix.height).single()
        assertEquals(TravelCodeFormat.QR, hit.format)
        assertArrayEquals(payload.toByteArray(Charsets.UTF_8), hit.raw)
        val redrawn = TravelCodeScanner.redraw(hit.raw, hit.format)
        assertNotNull(redrawn)
        val back = TravelCodeScanner.scanPixels(argb(redrawn!!), redrawn.width, redrawn.height).single()
        assertArrayEquals(payload.toByteArray(Charsets.UTF_8), back.raw)
    }

    private fun cropContaining(color: Int): String {
        val b = Bitmap.createBitmap(30, 30, Bitmap.Config.ARGB_8888)
        b.eraseColor(color)
        val f = File(ctx.cacheDir, "cutout-${System.nanoTime()}.png")
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return f.absolutePath
    }

    private fun item(cropPath: String, raw: ByteArray) = BoardingPassItem(
        id = "1:0:0", paperId = 1L, fileId = 0L, page = 0, kindLabel = "Ticket",
        title = "", whenLine = "", placeLine = "", who = "", seat = "",
        format = TravelCodeFormat.QR, value = "NR-R41-SLV-KMK-20261226-MIA-42",
        cropPath = cropPath, blurry = true, isPass = false, alt = "", day = null, endDay = null, raw = raw,
    )

    private fun packBits(vararg fields: Pair<Int, Int>): ByteArray {
        val bits = ArrayList<Int>()
        for ((value, length) in fields) for (i in length - 1 downTo 0) bits += (value shr i) and 1
        val out = ByteArray((bits.size + 7) / 8)
        bits.forEachIndexed { i, b ->
            if (b == 1) out[i / 8] = (out[i / 8].toInt() or (1 shl (7 - i % 8))).toByte()
        }
        return out
    }

    @Test fun qrStructuredAppendMarkerReturnsNoRawBytes() {
        val raw = packBits(3 to 4, 0 to 4, 0 to 4, 0 to 8, 4 to 4, 1 to 8, 0x41 to 8, 0 to 4)
        assertNull(TravelCodeScanner.qrPayload(raw, 1))
    }

    @Test fun qrFnc1FirstPositionMarkerReturnsNoRawBytes() {
        val raw = packBits(5 to 4, 4 to 4, 1 to 8, 0x41 to 8, 0 to 4)
        assertNull(TravelCodeScanner.qrPayload(raw, 1))
    }

    @Test fun qrFnc1SecondPositionMarkerReturnsNoRawBytes() {
        val raw = packBits(9 to 4, 0x40 to 8, 4 to 4, 0x41 to 8, 0x41 to 8, 0x41 to 8, 0x41 to 8, 0 to 4)
        assertNull(TravelCodeScanner.qrPayload(raw, 1))
    }

    @Test fun qrEciMarkerReturnsNoRawBytes() {
        val raw = packBits(7 to 4, 26 to 8, 4 to 4, 1 to 8, 0x41 to 8, 0 to 4)
        assertNull(TravelCodeScanner.qrPayload(raw, 1))
    }

    @Test fun qrKanjiModeReturnsNoRawBytes() {
        val raw = packBits(8 to 4, 1 to 8, 0x0D9F to 13, 0 to 4)
        assertNull(TravelCodeScanner.qrPayload(raw, 1))
    }

    @Test fun aztecFlgFnc1MarkerReturnsNoRawBytes() {
        val raw = packBits(0 to 5, 0 to 5, 0 to 3)
        assertNull(TravelCodeScanner.aztecPayload(raw, 13))
    }

    @Test fun aztecFlgEciMarkerReturnsNoRawBytes() {
        val raw = packBits(0 to 5, 0 to 5, 1 to 3, 2 to 4, 2 to 5)
        assertNull(TravelCodeScanner.aztecPayload(raw, 22))
    }

    @Test fun aztecStructuredAppendReturnsNoRawBytes() {
        val raw = packBits(29 to 5, 29 to 5, 2 to 5, 3 to 5)
        assertNull(TravelCodeScanner.aztecPayload(raw, 20))
    }

    private fun passRaw(json: String): ByteArray {
        val matrix = Pass.parse(json)!!.code()!!
        val border = 24
        val w = matrix.width + border * 2
        val h = matrix.height + border * 2
        val pixels = IntArray(w * h) { white }
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (matrix[x, y]) pixels[(y + border) * w + x + border] = black
        }
        return TravelCodeScanner.scanPixels(pixels, w, h).single().raw
    }

    @Test fun passCodeEncodesLatin1MessageAsLatin1Bytes() {
        val message = "Ticket \u00e4\u00e9"
        val raw = passRaw("""{"barcodes":[{"format":"PKBarcodeFormatQR","message":"$message","messageEncoding":"iso-8859-1"}]}""")
        assertArrayEquals(message.toByteArray(Charsets.ISO_8859_1), raw)
    }

    @Test fun passCodeDefaultsToLatin1WithoutMessageEncoding() {
        val message = "Ticket \u00e4\u00e9"
        val raw = passRaw("""{"barcodes":[{"format":"PKBarcodeFormatQR","message":"$message"}]}""")
        assertArrayEquals(message.toByteArray(Charsets.ISO_8859_1), raw)
    }

    @Test fun passCodeEncodesUtf8MessageAsUtf8Bytes() {
        val message = "Ticket \u00e4\u20ac"
        val raw = passRaw("""{"barcodes":[{"format":"PKBarcodeFormatQR","message":"$message","messageEncoding":"utf-8"}]}""")
        assertArrayEquals(message.toByteArray(Charsets.UTF_8), raw)
    }

    @Test fun passCodeEncodesLatin1SectionSignAsLatin1Bytes() {
        val message = "A7".repeat(85) + "\u00a7" + "A7".repeat(85)
        val raw = passRaw("""{"barcodes":[{"format":"PKBarcodeFormatQR","message":"$message","messageEncoding":"iso-8859-1"}]}""")
        assertArrayEquals(message.toByteArray(Charsets.ISO_8859_1), raw)
    }

    @Test fun passCodeFallsBackToUtf8WhenEncodingCannotHold() {
        val message = "Ticket \u20ac"
        val raw = passRaw("""{"barcodes":[{"format":"PKBarcodeFormatQR","message":"$message"}]}""")
        assertArrayEquals(message.toByteArray(Charsets.UTF_8), raw)
    }

    @Test fun codeWithoutRawBytesShowsOriginalCutOut() {
        val green = Color.rgb(0, 160, 0)
        val crop = cropContaining(green)
        val loaded = runBlocking { BoardingPassImage.load(ctx, item(crop, ByteArray(0)), emptyList()) }
        assertFalse("no redraw without raw bytes", loaded.redrawn)
        val bmp = loaded.bitmap!!
        assertEquals("the original cut-out is shown", green, bmp.getPixel(5, 5))
        File(crop).delete()
    }

    @Test fun cachedRedrawFromOldRuleIsNotShownAsIs() {
        val oldManifest = """[{"page":0,"format":"QR","value":"NR-R41-SLV-KMK-20261226-MIA-42","cropPath":"/tmp/x.png","blurry":true}]"""
        val decoded = runCatching { json.decodeFromString<List<DetectedCode>>(oldManifest) }
        assertTrue("an old manifest without raw bytes is dropped and rebuilt", decoded.isFailure)
        val green = Color.rgb(0, 160, 0)
        val crop = cropContaining(green)
        val loaded = runBlocking { BoardingPassImage.load(ctx, item(crop, ByteArray(0)), emptyList()) }
        assertFalse("an old cached blurry code falls back to the cut-out", loaded.redrawn)
        assertEquals(green, loaded.bitmap!!.getPixel(5, 5))
        File(crop).delete()
    }
}
