package app.caboose.page

import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.print.PrintAttributes
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Needs a device: the engine that draws a page is the one of Android. */
@RunWith(AndroidJUnit4::class)
class LockedPageTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val out = File(inst.targetContext.cacheDir, "locked.pdf")
    @After fun clean() { out.delete() }
    /** The bound of the wait for the post to end: it is answered on the phone, in well under a second. */
    private companion object { const val WATCH_MS = 2_000L }

    private fun pdf(html: String, pictures: Map<String, PagePicture> = emptyMap()) = runBlocking { pagePdf(inst.targetContext, PageSource(html, "Test", pictures), out, PrintAttributes.MediaSize.ISO_A4) }
    private fun <T> read(f: (PdfRenderer) -> T): T = PdfRenderer(ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_ONLY)).use(f)

    @Test fun aLongPageBecomesSeveralPagesOfPaper() {
        pdf("<h1>Report</h1>" + "<p>One line of it.</p>".repeat(120))
        read { r -> assertTrue("${r.pageCount}", r.pageCount in 3..9); r.openPage(0).use { assertEquals(595f, it.width.toFloat(), 1f); assertEquals(842f, it.height.toFloat(), 1f) } }
    }

    @Test fun aPictureOfTheAppIsInIt() {
        val b = android.graphics.Bitmap.createBitmap(20, 20, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF00AA00.toInt()) }
        val png = ByteArrayOutputStream().also { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        assertNotNull(BitmapFactory.decodeByteArray(png, 0, png.size))
        pdf("<img src='picture:green' style='width:100%;height:600px'>", mapOf("green" to PagePicture("image/png", png)))
        read { r -> r.openPage(0).use { p ->
            val s = android.graphics.Bitmap.createBitmap(p.width, p.height, android.graphics.Bitmap.Config.ARGB_8888); p.render(s, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
            assertEquals(0xFF00AA00.toInt(), s.getPixel(300, 200))
        } }
    }

    /** The engine does not ask the app before it goes where a form is posted. */
    @Test fun aFormThatIsPostedLeavesThePageInPlace() {
        val shown = CountDownLatch(1); val posted = CountDownLatch(1); var w: WebView? = null; var at: String? = null
        val page = "<form method=post action='https://example.org/'><button style='position:fixed;inset:0;width:100%;height:100%'>Send</button></form>"
        inst.runOnMainSync {
            w = lockedWeb(inst.targetContext, PageSource(page, "Test"), PageLook.PAPER, onEnd = { if (shown.count == 0L) posted.countDown() else shown.countDown() }) {}
            w!!.measure(View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.EXACTLY)); w!!.layout(0, 0, 500, 500)
        }
        assertTrue(shown.await(15, TimeUnit.SECONDS)); drawn(inst, w!!)
        val t = SystemClock.uptimeMillis()
        listOf(MotionEvent.ACTION_DOWN to t, MotionEvent.ACTION_UP to t + 60).forEach { (a, then) -> inst.runOnMainSync { MotionEvent.obtain(t, then, a, 200f, 200f, 0).also(w!!::dispatchTouchEvent).recycle() } }
        // The post ends in a page load, of the page itself when it stays. Where it is then is what counts.
        posted.await(WATCH_MS, TimeUnit.MILLISECONDS)
        inst.runOnMainSync { at = w!!.url; w!!.destroy() }
        assertEquals(PageSource.ORIGIN, at)
    }

    /** The process that draws can die, by memory for one. The page says so and the app goes on. */
    @Test fun aPageWhoseProcessDiesIsStopped() {
        val ends = mutableListOf<PageEnd>(); val shown = CountDownLatch(1); val gone = CountDownLatch(1); var w: WebView? = null
        inst.runOnMainSync {
            w = lockedWeb(inst.targetContext, PageSource("<p>Hello</p>", "Test"), PageLook.PAPER, onEnd = { ends += it; if (it == PageEnd.Shown) shown.countDown() else gone.countDown() }) {}
            w!!.measure(View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.EXACTLY)); w!!.layout(0, 0, 500, 500)
        }
        assertTrue(shown.await(15, TimeUnit.SECONDS))
        inst.runOnMainSync { assertTrue(w!!.webViewRenderProcess!!.terminate()) }
        assertTrue(gone.await(15, TimeUnit.SECONDS))
        assertEquals(listOf(PageEnd.Shown, PageEnd.Stopped), ends)
        inst.runOnMainSync { w!!.destroy() }
    }
}
