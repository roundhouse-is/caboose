package app.caboose.forms

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.scan.Spot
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

/** Metadata-stripping and locked-field masking tests for outbound form page images (#481). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FormMetadataTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val files = mutableListOf<File>()

    @After fun clean() { files.forEach { it.delete() } }

    private fun tiffWithCameraAndGps(): ByteArray = ByteBuffer.allocate(48).order(ByteOrder.BIG_ENDIAN).apply {
        put("MM".toByteArray()); putShort(42); putInt(8); putShort(2)
        putShort(0x010F); putShort(2); putInt(10); putInt(38)
        putShort(0x0112); putShort(3); putInt(1); putShort(1); putShort(0)
        putInt(0); put("SecretCam\u0000".toByteArray())
    }.array()

    private fun jpegWithExif(b: Bitmap): File {
        val raw = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
        val t = tiffWithCameraAndGps()
        val len = t.size + 8
        val out = ByteArrayOutputStream().apply {
            write(raw, 0, 2)
            write(byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (len shr 8).toByte(), len.toByte()))
            write("Exif\u0000\u0000".toByteArray())
            write(t)
            write(raw, 2, raw.size - 2)
        }
        return File(ctx.cacheDir, "form_meta_${System.nanoTime()}.jpg").also { it.writeBytes(out.toByteArray()); files += it }
    }

    @Test fun encodeResizedBytesDropsExifAndMasksLockedPixelsOnly() {
        val bmp = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        val paint = Paint()
        // Unlocked top band (green), locked middle band (red), unlocked bottom band (green).
        paint.color = Color.rgb(0, 200, 0)
        canvas.drawRect(20f, 30f, 360f, 60f, paint)
        paint.color = Color.rgb(220, 0, 0)
        canvas.drawRect(20f, 120f, 360f, 150f, paint)
        paint.color = Color.rgb(0, 200, 0)
        canvas.drawRect(20f, 210f, 360f, 240f, paint)

        val src = jpegWithExif(bmp)
        bmp.recycle()
        assertTrue("test fixture must carry EXIF", "SecretCam" in String(src.readBytes(), Charsets.ISO_8859_1))

        val lines = listOf(
            FormLine("Name: Mila Hartwig", Spot(0.05f, 0.10f, 0.90f, 0.20f), column = 1, row = 1),
            FormLine("ID number: 99887766", Spot(0.05f, 0.40f, 0.90f, 0.50f), column = 1, row = 2),
            FormLine("Phone: +49 151 555 0142", Spot(0.05f, 0.70f, 0.90f, 0.80f), column = 1, row = 3),
        )
        val sent = FormRun.encodeResizedBytes(src, FormImageMath.MAX_IMAGE_EDGE, lines)!!
        val sentRaw = String(sent, Charsets.ISO_8859_1)
        assertFalse("Exif" in sentRaw)
        assertFalse("SecretCam" in sentRaw)

        val decoded = BitmapFactory.decodeByteArray(sent, 0, sent.size)
        val topPixel = decoded.getPixel(180, 45)
        val bottomPixel = decoded.getPixel(180, 225)
        assertTrue("top unlocked band must stay green", Color.green(topPixel) > Color.red(topPixel) + 80)
        assertTrue("bottom unlocked band must stay green", Color.green(bottomPixel) > Color.red(bottomPixel) + 80)
        var leakedRed = false
        for (y in 122 until 148) {
            for (x in 24 until 356 step 4) {
                val p = decoded.getPixel(x, y)
                if (Color.red(p) > 160 && Color.red(p) - Color.green(p) > 40) leakedRed = true
            }
        }
        assertFalse("locked band leaked red pixels", leakedRed)
        decoded.recycle()
    }
}
