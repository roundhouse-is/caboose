package app.caboose.scan

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.random.Random

/** Needs a device: Tesseract is native. Every page is drawn here, with invented words of a receipt. */
@RunWith(AndroidJUnit4::class)
class PaperTurnTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val files = mutableListOf<File>()
    @After fun clean() { files.forEach { it.delete() } }

    private val lines = listOf(
        "Paketdienst Beispiel GmbH", "Kundenbeleg Nummer 4711", "Absender Muster Handel", "Empfaenger Erika Beispiel",
        "Gewicht 2,4 kg", "Versandart Standard", "Zustellung Donnerstag 14 Uhr", "Entgelt Paket 5,90 EUR",
        "Summe 5,90 EUR", "Vielen Dank fuer Ihren Auftrag", "Abholung am Schalter moeglich",
    )

    private fun page(): Bitmap {
        val b = Bitmap.createBitmap(1600, 2200, Bitmap.Config.ARGB_8888); b.eraseColor(Color.WHITE)
        val c = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 56f; typeface = Typeface.SANS_SERIF }
        lines.forEachIndexed { i, l -> c.drawText(l, 120f, 240f + i * 140f, p) }
        return b
    }

    private fun turned(b: Bitmap, deg: Float) = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(deg) }, true)

    private fun stored(b: Bitmap, orientation: Int = 0): File = File.createTempFile("turn", ".jpg", ctx.cacheDir).also { f ->
        files += f; f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        if (orientation != 0) ExifInterface(f.path).apply { setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString()); saveAttributes() }
    }

    private fun read(f: File) = PaperPages.read(ctx, f, false).single()

    private fun said(p: PaperPage) = p.text.lowercase()
    private fun upright(p: PaperPage) = listOf("kundenbeleg", "summe", "paketdienst", "zustellung").all { it in said(p) }

    @Test fun anUprightPageIsReadAndNotPoor() {
        val p = read(stored(page()))
        Log.i("TURN", "upright ${p.quality}")
        assertTrue(p.text, upright(p)); assertFalse(p.poor)
    }

    @Test fun aPageOnItsSideIsTurnedBeforeItIsRead() {
        for (deg in listOf(90f, 180f, 270f)) {
            val p = read(stored(turned(page(), deg)))
            Log.i("TURN", "turn $deg ${p.quality}")
            assertTrue("$deg: ${p.text}", upright(p)); assertFalse("$deg", p.poor)
        }
    }

    @Test fun theLookIsUprightToo() {
        val p = read(stored(turned(page(), 90f)))
        val look = android.graphics.BitmapFactory.decodeByteArray(p.look()!!, 0, p.look()!!.size)
        assertTrue("taller than wide: ${look.width}x${look.height}", look.height > look.width)
    }

    @Test fun theDirectionInTheFileIsKept() {
        // A camera stores the page on its side and says so. EXIF 6 means: turn 90 degrees to the right to show it.
        val p = read(stored(turned(page(), 270f), ExifInterface.ORIENTATION_ROTATE_90))
        assertTrue(p.text, upright(p)); assertFalse(p.poor)
    }

    @Test fun noiseIsPoor() {
        val b = Bitmap.createBitmap(1600, 2200, Bitmap.Config.ARGB_8888); val r = Random(7)
        for (y in 0 until b.height step 4) for (x in 0 until b.width step 4) { val v = if (r.nextInt(100) < 45) 0 else 255; for (j in 0 until 4) for (i in 0 until 4) b.setPixel(x + i, y + j, Color.rgb(v, v, v)) }
        val p = read(stored(b)); Log.i("TURN", "noise ${p.quality}")
        assertTrue(p.poor)
    }

    @Test fun aPhotoWithoutWordsIsPoor() {
        val b = Bitmap.createBitmap(1600, 2200, Bitmap.Config.ARGB_8888); val c = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG); val r = Random(3)
        c.drawColor(Color.rgb(200, 190, 170))
        repeat(60) { p.color = Color.rgb(r.nextInt(256), r.nextInt(256), r.nextInt(256)); c.drawCircle(r.nextFloat() * 1600, r.nextFloat() * 2200, 20f + r.nextFloat() * 120, p) }
        val q = read(stored(b)); Log.i("TURN", "photo ${q.quality}")
        assertTrue(q.poor)
    }

    @Test fun aKeptPictureIsTurnedUpright() {
        for (deg in listOf(90f, 180f, 270f)) {
            val b = PaperPages.upright(ctx, Bitmap.createScaledBitmap(turned(page(), deg), if (deg == 180f) 1200 else 1650, if (deg == 180f) 1650 else 1200, true))
            val again = PaperPages.upright(ctx, b)
            assertTrue("$deg: ${b.width}x${b.height}", b.height > b.width)
            assertSame("an upright picture is not turned again", b, again)
        }
    }

    @Test fun theServerGetsTheUprightPictureOnceAndItsWordsAreKept() {
        val sent = mutableListOf<ByteArray>()
        val p = PaperPages.read(ctx, stored(turned(page(), 90f)), false, eye = { sent += it; "Summe 5,90 EUR\nDanke" }).single()
        assertEquals(1, sent.size); assertEquals(Reader.SERVER, p.by); assertEquals("Summe 5,90 EUR\nDanke", p.text)
        val b = android.graphics.BitmapFactory.decodeByteArray(sent[0], 0, sent[0].size)
        assertTrue("upright: ${b.width}x${b.height}", b.height > b.width)
    }

    @Test fun whenTheServerFailsThePhoneReadsAtOnce() {
        var asked = 0
        val p = PaperPages.read(ctx, stored(turned(page(), 270f)), false, eye = { asked++; null }).single()
        assertEquals(1, asked); assertEquals(Reader.PHONE, p.by); assertTrue(p.text, upright(p)); assertFalse(p.poor)
    }
}
