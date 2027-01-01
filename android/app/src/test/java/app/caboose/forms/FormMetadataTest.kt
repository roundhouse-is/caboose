package app.caboose.forms

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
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
import java.time.LocalDate

/** Metadata-stripping and locked-field masking tests for form PDFs and outbound page images (#481). */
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

    @Test fun formPdfWriteStripsMetadataAndOmitsLockedFields() {
        val note = FormNote(
            title = "Music school enrolment",
            subtitle = "Musikschule Auenfeld",
            sourceKind = FormSay.SOURCE_PDF,
            totalPages = 1,
            fields = listOf(
                FormField(id = "p1-c1-f01", page = 1, number = 1, printedLabel = "Name des Kindes", translatedLabel = "Child's name", state = FormState.Ready, value = "Mila Hartwig", copied = true),
                FormField(id = "p1-c1-f02", page = 1, number = 2, printedLabel = "Ausweisnummer", translatedLabel = "ID document number", kind = FormKind.Locked, lockedType = LockedType.Id, state = FormState.Locked, value = "SECRET-ID-9988"),
            ),
        )
        val mediaDir = File(ctx.cacheDir, "form_media_${System.nanoTime()}").apply { mkdirs(); files += this }
        val out = ByteArrayOutputStream()
        val pages = FormPdf.write(note, mediaDir, out, LocalDate.of(2026, 12, 30))
        val pdfBytes = out.toByteArray()
        assertEquals(1, pages)
        val raw = String(pdfBytes, Charsets.ISO_8859_1)
        for (tag in listOf("/Producer", "/Creator", "/Author", "/Subject", "/Keywords", "/CreationDate", "/ModDate", "Skia", "PDFium", "SECRET-ID-9988")) {
            assertFalse("form PDF leaked $tag", tag in raw)
        }
        val file = File(ctx.cacheDir, "form_out_${System.nanoTime()}.pdf").also { it.writeBytes(pdfBytes); files += it }
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r -> assertEquals(1, r.pageCount) }
        }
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
