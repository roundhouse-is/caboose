package app.caboose.vision

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/** The decoders of Android, which Robolectric runs natively. Every picture is drawn here, with a different colour in each corner. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val files = mutableListOf<File>()
    @After fun clean() { files.forEach { it.delete() } }

    private val corners = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW)

    /** The upright picture is [w] by [h]. What is stored is how a camera with this [orientation] would have stored it. */
    private fun stored(w: Int, h: Int, orientation: Int): Bitmap {
        val turned = orientation >= 5
        val b = Bitmap.createBitmap(if (turned) h else w, if (turned) w else h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); val p = Paint()
        for (right in 0..1) for (low in 0..1) {
            // Where this quarter of the stored picture belongs in the upright one, from the table of the EXIF standard.
            val (x, y) = when (orientation) {
                1 -> right to low; 2 -> 1 - right to low; 3 -> 1 - right to 1 - low; 4 -> right to 1 - low
                5 -> low to right; 6 -> 1 - low to right; 7 -> 1 - low to 1 - right; else -> low to 1 - right
            }
            p.color = corners[y * 2 + x]
            c.drawRect(right * b.width / 2f, low * b.height / 2f, (right + 1) * b.width / 2f, (low + 1) * b.height / 2f, p)
        }
        return b
    }

    /** A TIFF block with the orientation and a camera name, which must not survive. */
    private fun tiff(orientation: Int): ByteArray = ByteBuffer.allocate(48).order(ByteOrder.BIG_ENDIAN).apply {
        put("MM".toByteArray()); putShort(42); putInt(8); putShort(2)
        putShort(0x010F); putShort(2); putInt(10); putInt(38)
        putShort(0x0112); putShort(3); putInt(1); putShort(orientation.toShort()); putShort(0)
        putInt(0); put("SecretCam\u0000".toByteArray())
    }.array()

    private fun file(b: Bitmap, format: Bitmap.CompressFormat, orientation: Int): Uri {
        val raw = ByteArrayOutputStream().also { b.compress(format, 95, it) }.toByteArray()
        val t = tiff(orientation)
        val out = ByteArrayOutputStream()
        when (format) {
            Bitmap.CompressFormat.JPEG -> {
                val len = t.size + 8
                out.write(raw, 0, 2); out.write(byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (len shr 8).toByte(), len.toByte())); out.write("Exif\u0000\u0000".toByteArray()); out.write(t); out.write(raw, 2, raw.size - 2)
            }
            Bitmap.CompressFormat.PNG -> {
                // Behind the header chunk, which ends at 33.
                val body = "eXIf".toByteArray() + t
                val crc = CRC32().apply { update(body) }.value.toInt()
                out.write(raw, 0, 33); out.write(ByteBuffer.allocate(4).putInt(t.size).array()); out.write(body); out.write(ByteBuffer.allocate(4).putInt(crc).array()); out.write(raw, 33, raw.size - 33)
            }
            else -> {
                fun le(n: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(n).array()
                val image = if (String(raw, 12, 4) == "VP8X") raw.copyOfRange(30, raw.size) else raw.copyOfRange(12, raw.size)
                val head = byteArrayOf(8, 0, 0, 0) + le(b.width - 1).copyOf(3) + le(b.height - 1).copyOf(3)
                val body = "WEBPVP8X".toByteArray() + le(10) + head + image + "EXIF".toByteArray() + le(t.size) + t
                out.write("RIFF".toByteArray()); out.write(le(body.size)); out.write(body)
            }
        }
        return Uri.fromFile(File(ctx.cacheDir, "photo_test_${System.nanoTime()}").also { it.writeBytes(out.toByteArray()); files += it })
    }

    private fun near(a: Int, b: Int) = listOf(Color.red(a) - Color.red(b), Color.green(a) - Color.green(b), Color.blue(a) - Color.blue(b)).all { it in -40..40 }
    private fun upright(b: Bitmap) = corners.indices.all { i -> near(corners[i], b.getPixel(b.width * (1 + 2 * (i % 2)) / 4, b.height * (1 + 2 * (i / 2)) / 4)) }

    private fun all(format: Bitmap.CompressFormat) {
        val bad = (1..8).filter { o ->
            val bytes = Photo.jpeg(ctx, file(stored(80, 40, o), format, o))!!
            assertFalse("no camera name may be left", String(bytes, Charsets.ISO_8859_1).contains("SecretCam"))
            assertFalse("no EXIF may be left", String(bytes, Charsets.ISO_8859_1).contains("Exif"))
            val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            b.width != 80 || b.height != 40 || !upright(b)
        }
        assertEquals("orientations that came out wrong", emptyList<Int>(), bad)
    }

    @Test fun jpegOfEveryOrientationIsUpright() = all(Bitmap.CompressFormat.JPEG)
    @Test fun pngOfEveryOrientationIsUpright() = all(Bitmap.CompressFormat.PNG)
    @Suppress("DEPRECATION")
    @Test fun webpOfEveryOrientationIsUpright() = all(Bitmap.CompressFormat.WEBP)

    @Test fun thePreviewIsUprightToo() {
        val b = Photo.decode(ctx, file(stored(800, 400, 6), Bitmap.CompressFormat.JPEG, 6), 100)
        assertEquals(100 to 50, b.width to b.height); assertTrue(upright(b))
    }
    @Test fun aLargePngIsUprightAndSmall() {
        val b = Photo.decode(ctx, file(stored(3000, 1500, 7), Bitmap.CompressFormat.PNG, 7), 1280)
        assertEquals(1280 to 640, b.width to b.height); assertTrue(upright(b))
    }
    @Test fun aSmallPhotoIsNotMadeLarger() { val b = Photo.decode(ctx, file(stored(80, 40, 1), Bitmap.CompressFormat.JPEG, 1), 1280); assertEquals(80 to 40, b.width to b.height) }

    /** 48 million pixels, stored on its side and taller than wide: 192 MB when it is decoded whole. */
    @Test fun aLargePhotoIsTakenInSmall() {
        val big = stored(8000, 6000, 6)
        val uri = file(big, Bitmap.CompressFormat.JPEG, 6); big.recycle()
        val b = Photo.decode(ctx, uri, Photo.LONG_EDGE)
        assertEquals(1280 to 960, b.width to b.height); assertTrue(upright(b)); assertTrue(b.allocationByteCount <= 1280 * 960 * 4)
    }
    @Test fun whatIsNotAPictureIsRefused() { val f = File(ctx.cacheDir, "photo_test_text").also { it.writeText("hello"); files += it }; assertNull(Photo.jpeg(ctx, Uri.fromFile(f))) }
}
