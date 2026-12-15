package app.caboose.page

import android.app.Instrumentation
import android.webkit.WebView
import org.junit.Assert.assertTrue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Returns once what the page holds now is ready to be drawn, so that a finger meets what is on it. */
internal fun drawn(inst: Instrumentation, w: WebView) {
    val done = CountDownLatch(1)
    inst.runOnMainSync { w.postVisualStateCallback(0, object : WebView.VisualStateCallback() { override fun onComplete(requestId: Long) = done.countDown() }) }
    assertTrue("the page was never ready to be drawn", done.await(10, TimeUnit.SECONDS))
}
