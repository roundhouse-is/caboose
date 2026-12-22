package app.caboose.folders

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.MultiFormatWriter
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import org.junit.Assert.*
import org.junit.Test

/** Generates real invented Aztec, QR and PDF417 barcode pages and tests detection, crop integrity and blurry redraw. */
class TravelCodeScannerTest {
    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()
    private val grey = 0xFF444444.toInt()

    /** Renders a synthetic boarding pass page with dark header bars around a real generated barcode. */
    private fun renderPage(
        payload: String,
        format: BarcodeFormat,
        pageW: Int = 900,
        pageH: Int = 1200,
        moduleScale: Int = 6,
        offsetX: Int = 220,
        offsetY: Int = 480,
    ): IntArray {
        val hints = mapOf(EncodeHintType.MARGIN to 2)
        val matrix = MultiFormatWriter().encode(payload, format, if (format == BarcodeFormat.PDF_417) 600 else 0, if (format == BarcodeFormat.PDF_417) 180 else 0, hints)
        val page = IntArray(pageW * pageH) { white }
        // Invented dark header strip and fake text lines around the code to resemble a real PDF page.
        if (pageH >= 1100 && pageW >= 300) {
            for (y in 40 until 130) for (x in 50 until pageW - 50) page[y * pageW + x] = grey
            for (row in listOf(220, 270, 320, 960, 1020)) {
                for (y in row until row + 18) for (x in 60 until pageW - 120 step 2) page[y * pageW + x] = black
            }
        }
        val scale = if (format == BarcodeFormat.PDF_417) 1 else moduleScale
        for (my in 0 until matrix.height) {
            for (mx in 0 until matrix.width) {
                if (!matrix[mx, my]) continue
                for (sy in 0 until scale) {
                    val py = offsetY + my * scale + sy
                    if (py !in 0 until pageH) continue
                    for (sx in 0 until scale) {
                        val px = offsetX + mx * scale + sx
                        if (px !in 0 until pageW) continue
                        page[py * pageW + px] = black
                    }
                }
            }
        }
        return page
    }

    private fun cropPixels(src: IntArray, w: Int, box: TravelCodeScanner.Box): IntArray {
        val cw = box.right - box.left
        val ch = box.bottom - box.top
        val out = IntArray(cw * ch)
        for (y in 0 until ch) {
            System.arraycopy(src, (box.top + y) * w + box.left, out, y * cw, cw)
        }
        return out
    }

    private fun decodePixels(pixels: IntArray, w: Int, h: Int, format: BarcodeFormat): String? = runCatching {
        val hints = mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.POSSIBLE_FORMATS to listOf(format))
        val src = RGBLuminanceSource(w, h, pixels)
        MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(src)), hints).text
    }.getOrNull()

    private fun boxBlur(src: IntArray, w: Int, h: Int, radius: Int, passes: Int = 3): IntArray {
        var cur = src.copyOf()
        repeat(passes) {
            val next = IntArray(w * h)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    var sum = 0; var cnt = 0
                    for (dy in -radius..radius) {
                        val py = (y + dy).coerceIn(0, h - 1)
                        for (dx in -radius..radius) {
                            val px = (x + dx).coerceIn(0, w - 1)
                            sum += (cur[py * w + px] and 0xFF)
                            cnt++
                        }
                    }
                    val v = sum / cnt
                    next[y * w + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                }
            }
            cur = next
        }
        return cur
    }

    @Test fun detectsAndCropsRealAztecCode() {
        val payload = "M1BERG/OLA            EAB12CD BERSLVNV 0210 357Y012A0001 100"
        val w = 900; val h = 1200
        val page = renderPage(payload, BarcodeFormat.AZTEC, w, h, moduleScale = 8, offsetX = 260, offsetY = 460)
        val found = TravelCodeScanner.scanPixels(page, w, h)
        assertEquals("expected 1 aztec code", 1, found.size)
        val hit = found.first()
        assertEquals(TravelCodeFormat.AZTEC, hit.format)
        assertEquals(payload, hit.value)
        assertFalse("crisp crop should not be blurry", hit.blurry)
        val crop = cropPixels(page, w, hit.box)
        val redecoded = decodePixels(crop, hit.box.width, hit.box.height, BarcodeFormat.AZTEC)
        assertEquals("cropped image must re-decode cleanly", payload, redecoded)
    }

    @Test fun detectsAndCropsRealQrCodeWithoutClippingFinders() {
        val payload = "NR-R41-SLV-KMK-20261226-MIA-42"
        val w = 900; val h = 1200
        val page = renderPage(payload, BarcodeFormat.QR_CODE, w, h, moduleScale = 9, offsetX = 280, offsetY = 460)
        val found = TravelCodeScanner.scanPixels(page, w, h)
        assertEquals("expected 1 qr code", 1, found.size)
        val hit = found.first()
        assertEquals(TravelCodeFormat.QR, hit.format)
        assertEquals(payload, hit.value)
        assertFalse("crisp crop should not be blurry", hit.blurry)
        val crop = cropPixels(page, w, hit.box)
        val redecoded = decodePixels(crop, hit.box.width, hit.box.height, BarcodeFormat.QR_CODE)
        assertEquals("cropped QR must keep all finders and re-decode", payload, redecoded)
    }

    @Test fun detectsAndCropsRealPdf417Code() {
        val payload = "M1BERG/OLA            EAB12CD BERSLVNV 0210 357Y012B0001 100"
        val w = 900; val h = 1200
        val page = renderPage(payload, BarcodeFormat.PDF_417, w, h, offsetX = 140, offsetY = 500)
        val found = TravelCodeScanner.scanPixels(page, w, h)
        assertEquals("expected 1 pdf417 code", 1, found.size)
        val hit = found.first()
        assertEquals(TravelCodeFormat.PDF417, hit.format)
        assertEquals(payload, hit.value)
        assertFalse("crisp crop should not be blurry", hit.blurry)
        val crop = cropPixels(page, w, hit.box)
        val redecoded = decodePixels(crop, hit.box.width, hit.box.height, BarcodeFormat.PDF_417)
        assertEquals("cropped PDF417 must re-decode cleanly", payload, redecoded)
    }

    @Test fun blurredCropIsFlaggedAndRedrawDecodesCleanly() {
        val payload = "NR-R41-SLV-KMK-20261226-OLA-12"
        val w = 320; val h = 320
        val crisp = renderPage(payload, BarcodeFormat.QR_CODE, w, h, moduleScale = 6, offsetX = 50, offsetY = 50)
        val blurred = boxBlur(crisp, w, h, radius = 6, passes = 4)
        val grey = HealthCover.luminance(blurred)
        assertTrue("heavily blurred crop must be flagged blurry", TravelCodeSharpness.isBlurry(grey, w, h, TravelCodeFormat.QR))
        val matrix = TravelCodeScanner.redraw(payload.toByteArray(Charsets.UTF_8), TravelCodeFormat.QR)
        assertNotNull(matrix)
        val redrawn = IntArray(matrix!!.width * matrix.height) { i -> if (matrix[i % matrix.width, i / matrix.width]) black else white }
        assertEquals(payload, decodePixels(redrawn, matrix.width, matrix.height, BarcodeFormat.QR_CODE))
        val read = TravelCodeScanner.scanPixels(redrawn, matrix.width, matrix.height).single()
        assertArrayEquals(payload.toByteArray(Charsets.UTF_8), read.raw)
    }

    @Test fun blankPageWithHeaderBarsFindsNoCodes() {
        val w = 800; val h = 1000
        val page = IntArray(w * h) { white }
        for (y in 40 until 130) for (x in 50 until w - 50) page[y * w + x] = grey
        for (row in listOf(220, 270, 320, 370)) {
            for (y in row until row + 16) for (x in 60 until w - 80 step 3) page[y * w + x] = black
        }
        assertTrue(TravelCodeScanner.scanPixels(page, w, h).isEmpty())
    }
}
