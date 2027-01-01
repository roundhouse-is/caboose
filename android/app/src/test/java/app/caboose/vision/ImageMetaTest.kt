package app.caboose.vision

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.agent.PageReading
import app.caboose.data.MediaItem
import app.caboose.folders.Folder
import app.caboose.folders.FolderFile
import app.caboose.folders.FolderFiles
import app.caboose.scan.Originals
import app.caboose.scan.PaperRead
import app.caboose.share.ShareFiles
import app.caboose.share.forgetProviderPaths
import app.caboose.shop.FoodRides
import app.caboose.shop.ShopSpend
import app.caboose.shop.ShopSpendShare
import app.caboose.ui.openStored
import app.caboose.ui.saveImage
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/** Metadata-stripping and orientation tests for outgoing image and PDF paths (#481). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageMetaTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val files = mutableListOf<File>()
    private val corners = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW)

    @After
    fun clean() {
        files.forEach { it.deleteRecursively() }
    }

    private fun tempFile(name: String, bytes: ByteArray): File =
        File(ctx.cacheDir, "img_meta_${System.nanoTime()}_$name").also {
            it.writeBytes(bytes)
            files += it
        }

    private fun stored(w: Int, h: Int, orientation: Int): Bitmap {
        val turned = orientation >= 5
        val b = Bitmap.createBitmap(if (turned) h else w, if (turned) w else h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint()
        for (right in 0..1) for (low in 0..1) {
            val (x, y) = when (orientation) {
                1 -> right to low; 2 -> 1 - right to low; 3 -> 1 - right to 1 - low; 4 -> right to 1 - low
                5 -> low to right; 6 -> 1 - low to right; 7 -> 1 - low to 1 - right; else -> low to 1 - right
            }
            p.color = corners[y * 2 + x]
            c.drawRect(right * b.width / 2f, low * b.height / 2f, (right + 1) * b.width / 2f, (low + 1) * b.height / 2f, p)
        }
        return b
    }

    private fun tiff(orientation: Int): ByteArray = ByteBuffer.allocate(48).order(ByteOrder.BIG_ENDIAN).apply {
        put("MM".toByteArray()); putShort(42); putInt(8); putShort(2)
        putShort(0x010F); putShort(2); putInt(10); putInt(38)
        putShort(0x0112); putShort(3); putInt(1); putShort(orientation.toShort()); putShort(0)
        putInt(0); put("SecretCam\u0000".toByteArray())
    }.array()

    private fun pngChunk(type: String, data: ByteArray): ByteArray {
        val body = type.toByteArray(Charsets.ISO_8859_1) + data
        val crc = CRC32().apply { update(body) }.value.toInt()
        return ByteBuffer.allocate(4 + body.size + 4).putInt(data.size).put(body).putInt(crc).array()
    }

    private fun le(n: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(n).array()

    private fun jpegWithMetadata(b: Bitmap, orientation: Int, withTrailer: Boolean = false): ByteArray {
        val raw = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
        val t = tiff(orientation)
        val exifPayload = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + t
        val xmpPayload = "http://ns.adobe.com/xap/1.0/\u0000<xmp>SecretXmp</xmp>".toByteArray(Charsets.ISO_8859_1)
        val comPayload = "SecretComment".toByteArray(Charsets.ISO_8859_1)
        val out = ByteArrayOutputStream()
        out.write(raw, 0, 2)
        fun writeSeg(marker: Int, payload: ByteArray) {
            val len = payload.size + 2
            out.write(byteArrayOf(0xFF.toByte(), marker.toByte(), (len shr 8).toByte(), len.toByte()))
            out.write(payload)
        }
        writeSeg(0xE1, exifPayload)
        writeSeg(0xE1, xmpPayload)
        writeSeg(0xFE, comPayload)
        out.write(raw, 2, raw.size - 2)
        if (withTrailer) out.write("MotionTrailerSecret".toByteArray(Charsets.ISO_8859_1))
        return out.toByteArray()
    }

    private fun pngWithMetadata(b: Bitmap, orientation: Int): ByteArray {
        val raw = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 95, it) }.toByteArray()
        val out = ByteArrayOutputStream()
        out.write(raw, 0, 33)
        out.write(pngChunk("eXIf", tiff(orientation)))
        out.write(pngChunk("tEXt", "Author\u0000NoraLind".toByteArray(Charsets.ISO_8859_1)))
        out.write(pngChunk("iTXt", "Description\u0000\u0000\u0000\u0000\u0000HomeLocation".toByteArray(Charsets.ISO_8859_1)))
        out.write(pngChunk("zTXt", "Note\u0000\u0000Compressed".toByteArray(Charsets.ISO_8859_1)))
        out.write(pngChunk("tIME", byteArrayOf(0x07, 0xEA.toByte(), 12, 30, 9, 15, 0)))
        out.write(raw, 33, raw.size - 33)
        return out.toByteArray()
    }

    @Suppress("DEPRECATION")
    private fun webpWithMetadata(b: Bitmap, orientation: Int): ByteArray {
        val raw = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.WEBP, 95, it) }.toByteArray()
        val t = tiff(orientation)
        val xmp = "<xmp>SecretWebpXmp</xmp>".toByteArray(Charsets.ISO_8859_1)
        val image = if (String(raw, 12, 4, Charsets.ISO_8859_1) == "VP8X") raw.copyOfRange(30, raw.size) else raw.copyOfRange(12, raw.size)
        val head = byteArrayOf(0x0C, 0, 0, 0) + le(b.width - 1).copyOf(3) + le(b.height - 1).copyOf(3)
        val body = "WEBPVP8X".toByteArray(Charsets.ISO_8859_1) + le(10) + head + image +
            "EXIF".toByteArray(Charsets.ISO_8859_1) + le(t.size) + t +
            "XMP ".toByteArray(Charsets.ISO_8859_1) + le(xmp.size) + xmp +
            (if (xmp.size and 1 == 1) byteArrayOf(0) else byteArrayOf())
        return "RIFF".toByteArray(Charsets.ISO_8859_1) + le(body.size) + body
    }

    private fun inventedPdf(): ByteArray = buildString {
        append("%PDF-1.4\n")
        append("1 0 obj\n<</Type /Catalog /Pages 2 0 R /Metadata 5 0 R>>\nendobj\n")
        append("2 0 obj\n<</Type /Pages /Count 1 /Kids [3 0 R]>>\nendobj\n")
        append("3 0 obj\n<</Type /Page /Parent 2 0 R /MediaBox [0 0 595 842]>>\nendobj\n")
        append("4 0 obj\n<</Author (Nora Lind) /Creator (PhoneCam) /CreationDate (D:20261230120000Z)>>\nendobj\n")
        val xmp = "<x:xmpmeta><exif:GPSLatitude>52.5N</exif:GPSLatitude></x:xmpmeta>"
        append("5 0 obj\n<</Type /Metadata /Subtype /XML /Length ${xmp.length}>>\nstream\n$xmp\nendstream\nendobj\n")
        append("trailer\n<</Size 6 /Root 1 0 R /Info 4 0 R>>\n%%EOF\n")
    }.toByteArray(Charsets.ISO_8859_1)

    private fun near(a: Int, b: Int) =
        listOf(Color.red(a) - Color.red(b), Color.green(a) - Color.green(b), Color.blue(a) - Color.blue(b)).all { it in -45..45 }

    private fun upright(b: Bitmap) =
        corners.indices.all { i -> near(corners[i], b.getPixel(b.width * (1 + 2 * (i % 2)) / 4, b.height * (1 + 2 * (i / 2)) / 4)) }

    private fun assertClean(bytes: ByteArray, vararg forbidden: String) {
        val text = String(bytes, Charsets.ISO_8859_1)
        for (secret in forbidden) assertFalse("leaked $secret", secret in text)
        assertFalse("metadata marker remained", ImageMeta.hasMetadata(bytes))
    }

    @Test
    fun jpegLosslessStripRemovesExifXmpCommentAndTrailer() {
        val b = stored(80, 40, 1)
        val raw = jpegWithMetadata(b, orientation = 1, withTrailer = true)
        b.recycle()
        assertTrue(ImageMeta.hasMetadata(raw))
        val stripped = ImageMeta.strip(raw)
        assertClean(stripped, "SecretCam", "Exif", "SecretXmp", "SecretComment", "MotionTrailerSecret")
        val decoded = BitmapFactory.decodeByteArray(stripped, 0, stripped.size)
        assertEquals(80 to 40, decoded.width to decoded.height)
        assertTrue(upright(decoded))
        decoded.recycle()
    }

    @Test
    fun jpegRotatedOrientationsStayUprightWithoutExif() {
        for (o in 2..8) {
            val b = stored(80, 40, o)
            val stripped = ImageMeta.strip(jpegWithMetadata(b, o))
            b.recycle()
            assertClean(stripped, "SecretCam", "Exif", "SecretXmp", "SecretComment")
            val decoded = BitmapFactory.decodeByteArray(stripped, 0, stripped.size)
            assertEquals("orientation $o width", 80, decoded.width)
            assertEquals("orientation $o height", 40, decoded.height)
            assertTrue("orientation $o corners", upright(decoded))
            decoded.recycle()
        }
    }

    @Test
    fun pngLosslessAndRotatedStripRemoveAllTextAndExifChunks() {
        val b1 = stored(80, 40, 1)
        val raw1 = pngWithMetadata(b1, 1)
        b1.recycle()
        assertTrue(ImageMeta.hasMetadata(raw1))
        val clean1 = ImageMeta.strip(raw1)
        assertClean(clean1, "SecretCam", "NoraLind", "HomeLocation", "Compressed", "eXIf", "tEXt", "iTXt", "zTXt", "tIME")
        val d1 = BitmapFactory.decodeByteArray(clean1, 0, clean1.size)
        assertTrue(upright(d1))
        d1.recycle()

        val b6 = stored(80, 40, 6)
        val clean6 = ImageMeta.strip(pngWithMetadata(b6, 6))
        b6.recycle()
        assertClean(clean6, "SecretCam", "NoraLind", "HomeLocation", "eXIf", "tEXt")
        val d6 = BitmapFactory.decodeByteArray(clean6, 0, clean6.size)
        assertEquals(80 to 40, d6.width to d6.height)
        assertTrue(upright(d6))
        d6.recycle()
    }

    @Test
    fun webpLosslessAndRotatedStripRemoveExifXmpAndFlags() {
        val b1 = stored(80, 40, 1)
        val raw1 = webpWithMetadata(b1, 1)
        b1.recycle()
        assertTrue(ImageMeta.hasMetadata(raw1))
        val clean1 = ImageMeta.strip(raw1)
        assertClean(clean1, "SecretCam", "SecretWebpXmp", "EXIF", "XMP ")
        assertEquals("VP8X EXIF/XMP flags cleared", 0, clean1[20].toInt() and 0x0C)
        val d1 = BitmapFactory.decodeByteArray(clean1, 0, clean1.size)
        assertTrue(upright(d1))
        d1.recycle()

        val b6 = stored(80, 40, 6)
        val clean6 = ImageMeta.strip(webpWithMetadata(b6, 6))
        b6.recycle()
        assertEquals("RIFF", String(clean6, 0, 4, Charsets.ISO_8859_1))
        assertEquals("WEBP", String(clean6, 8, 4, Charsets.ISO_8859_1))
        assertClean(clean6, "SecretCam", "SecretWebpXmp", "EXIF", "XMP ")
        val d6 = BitmapFactory.decodeByteArray(clean6, 0, clean6.size)
        assertEquals(80 to 40, d6.width to d6.height)
        assertTrue(upright(d6))
        d6.recycle()
    }

    @Test
    fun nonImageBytesStayUntouched() {
        val synthetic = "x".toByteArray()
        assertArrayEquals(synthetic, ImageMeta.strip(synthetic))
        val text = "plain notes".toByteArray()
        assertArrayEquals(text, ImageMeta.strip(text))
    }

    @Test
    fun pageReadingEncodeJpegAppliesOrientationAndDropsExif() {
        val b = stored(80, 40, 6)
        val raw = jpegWithMetadata(b, 6)
        b.recycle()
        val encoded = PageReading.encodeJpeg(raw)!!
        assertClean(encoded, "SecretCam", "Exif", "SecretXmp", "SecretComment")
        val decoded = BitmapFactory.decodeByteArray(encoded, 0, encoded.size)
        assertEquals(80 to 40, decoded.width to decoded.height)
        assertTrue(upright(decoded))
        decoded.recycle()
    }

    @Test
    fun stripFileToAndPdfKeepPathsRemoveMetadataWithoutMutatingSource() {
        val pdfBytes = inventedPdf()
        val srcPdf = tempFile("in.pdf", pdfBytes)
        val outPdf = File(ctx.cacheDir, "img_meta_out_${System.nanoTime()}.pdf").also { files += it }
        ImageMeta.stripFileTo(srcPdf, outPdf)
        assertArrayEquals(pdfBytes, srcPdf.readBytes())
        val outText = String(outPdf.readBytes(), Charsets.ISO_8859_1)
        assertFalse("Nora Lind" in outText)
        assertFalse("PhoneCam" in outText)
        assertFalse("GPSLatitude" in outText)

        val keepDir = File(ctx.cacheDir, "paper_keep_${System.nanoTime()}").apply { mkdirs() }.also { files += it }
        val keptPdf = PaperRead.keep(ctx, srcPdf, keepDir, "bill_1")
        assertFalse("Nora Lind" in String(keptPdf.readBytes(), Charsets.ISO_8859_1))

        val tempDir = File(ctx.cacheDir, "temp_orig_${System.nanoTime()}").apply { mkdirs() }.also { files += it }
        Originals.put(ctx, tempDir, "orig.pdf", srcPdf)
        val storedOrig = Originals.of(ctx, tempDir, "orig.pdf")!!
        assertFalse("PhoneCam" in String(storedOrig.readBytes(), Charsets.ISO_8859_1))

        val selfSrc = tempFile("self.txt", "hello".toByteArray())
        ImageMeta.stripFileTo(selfSrc, selfSrc)
        assertEquals("hello", selfSrc.readText())

        val folder = Folder(id = 7L, name = "Receipts", createdAt = 1L)
        val paper = FolderFile(id = 91L, folderId = 7L, mailId = 0L, name = "receipt.pdf", mime = "application/pdf", size = pdfBytes.size.toLong())
        val paperFile = FolderFiles.file(ctx, paper).apply { parentFile!!.mkdirs(); writeBytes(pdfBytes) }
        files += paperFile
        val shown = ShopSpend.Shown(
            item = FoodRides.Item(kind = "food", day = "2026-12-30", cents = 1250L, currency = "EUR"),
            title = "Cafe Lunch",
            shop = "Muster Cafe",
            app = "",
            at = 1_000L,
            endAt = 1_000L,
        )
        val sharedPdf = ShopSpendShare.file(ctx, folder, shown, emptyList(), emptyList(), paper, listOf(paper))
        files += sharedPdf
        assertArrayEquals(pdfBytes, paperFile.readBytes())
        val sharedText = String(sharedPdf.readBytes(), Charsets.ISO_8859_1)
        assertFalse("Nora Lind" in sharedText)
        assertFalse("PhoneCam" in sharedText)
        assertFalse("GPSLatitude" in sharedText)
    }

    private fun heifBytes(brand: String): ByteArray =
        byteArrayOf(0, 0, 0, 24) + "ftyp$brand".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(0, 0, 0, 0) + "SecretGps".toByteArray(Charsets.ISO_8859_1)

    @Test
    fun stripFailsClosedOnUndecodableImagesAndDetectsHeif() {
        val badJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(), 0x00, 0x20) + "SecretGps".toByteArray(Charsets.ISO_8859_1)
        val badPng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + "eXIfSecretGps".toByteArray(Charsets.ISO_8859_1)
        val badWebp = "RIFF".toByteArray(Charsets.ISO_8859_1) + le(40) + "WEBPVP8X".toByteArray(Charsets.ISO_8859_1) + le(99) + "SecretGps".toByteArray(Charsets.ISO_8859_1)

        assertThrows(IOException::class.java) { ImageMeta.strip(badJpeg) }
        assertThrows(IOException::class.java) { ImageMeta.strip(badPng) }
        assertThrows(IOException::class.java) { ImageMeta.strip(badWebp) }
        for (brand in listOf("heic", "heix", "hevc", "mif1", "msf1")) {
            val bytes = heifBytes(brand)
            assertTrue("expected HEIF $brand metadata flag", ImageMeta.hasMetadata(bytes))
            assertEquals("image/heif", ImageMeta.mimeOf(bytes))
            assertThrows(brand, IOException::class.java) { ImageMeta.strip(bytes) }
        }

        val badSrc = tempFile("corrupt.jpg", badJpeg)
        val badOut = File(ctx.cacheDir, "img_meta_fail_${System.nanoTime()}.jpg").also { files += it }
        assertThrows(IOException::class.java) { ImageMeta.stripFileTo(badSrc, badOut) }
        assertFalse(badOut.exists())

        assertEquals("image/jpeg", ImageMeta.mimeOf(badJpeg))
        assertEquals("image/png", ImageMeta.mimeOf(badPng))
        assertEquals("image/webp", ImageMeta.mimeOf(badWebp))
        assertNull(ImageMeta.mimeOf("plain".toByteArray()))
        assertEquals("photo.jpg", ImageMeta.outputName("photo.heic", "image/jpeg"))
        assertEquals("photo.png", ImageMeta.outputName("photo.HEIF", "image/png"))
        assertEquals("photo.jpg", ImageMeta.outputName("photo.jpg", "image/jpeg"))
        assertEquals("photo.png", ImageMeta.outputName("photo.png", "image/png"))
        assertEquals("photo", ImageMeta.outputName("photo", "image/jpeg"))
    }

    @Test
    fun saveImageStripsBeforeMediaStoreInsertAndFailsClosed() {
        var inserts = 0
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, object : ContentProvider() {
            override fun onCreate() = true
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? {
                inserts++
                return null
            }
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
        })
        val badJpeg = tempFile("bad.jpg", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(), 0x00, 0x20) + "SecretGps".toByteArray(Charsets.ISO_8859_1))
        val badHeic = tempFile("bad.heic", heifBytes("heic"))
        saveImage(ctx, badJpeg.path)
        saveImage(ctx, badHeic.path)
        assertEquals(0, inserts)
    }

    @Test
    fun openStoredStripsPdfMetadataWithoutMutatingSource() {
        forgetProviderPaths()
        val pdfBytes = inventedPdf()
        val srcPdf = tempFile("stored.pdf", pdfBytes)
        val started = mutableListOf<Intent>()
        val phone = object : ContextWrapper(ctx) {
            override fun startActivity(intent: Intent) {
                started += intent
            }
        }
        val said = mutableListOf<String>()
        try {
            openStored(phone, MediaItem("f1", srcPdf.path, "stored.pdf", ShareFiles.PDF, srcPdf.length(), 0L)) { said += it }
            assertEquals(emptyList<String>(), said)
            assertEquals(1, started.size)
            @Suppress("DEPRECATION")
            val view = started.single().getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
            val outText = String(ctx.contentResolver.openInputStream(view.data!!)!!.use { it.readBytes() }, Charsets.ISO_8859_1)
            assertArrayEquals(pdfBytes, srcPdf.readBytes())
            assertFalse("Nora Lind" in outText)
            assertFalse("PhoneCam" in outText)
            assertFalse("GPSLatitude" in outText)
        } finally {
            File(ctx.cacheDir, ShareFiles.FOLDER).deleteRecursively()
        }
    }
}
