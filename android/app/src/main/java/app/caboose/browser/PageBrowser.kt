package app.caboose.browser

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import app.caboose.agent.HtmlText
import app.caboose.agent.Web
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Reads a page whose words its scripts draw, with the app's own WebView, without showing it. */
object PageBrowser {
    @Volatile private var ctx: android.content.Context? = null
    fun attach(c: android.content.Context) { ctx = c.applicationContext }
    private const val ENOUGH = 200
    private const val WAIT_MS = 10_000L

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun read(url: String): Web.Page? {
        val c = ctx ?: return null
        if (Looper.myLooper() == null) return null
        return withContext(Dispatchers.Main) {
            val w = try { WebView(c) } catch (_: Throwable) { return@withContext null }
            try {
                w.settings.javaScriptEnabled = true
                w.settings.domStorageEnabled = true
                var loaded = false
                w.webViewClient = object : WebViewClient() { override fun onPageFinished(view: WebView?, url: String?) { loaded = true } }
                w.loadUrl(url)
                withTimeoutOrNull(WAIT_MS) {
                    while (!loaded) delay(100)
                    while (true) {
                        val html = js(w)
                        if (html != null) {
                            val d = HtmlText.convert(html, url)
                            if (d.text.length >= ENOUGH) {
                                return@withTimeoutOrNull Web.Page(url, d.title, d.text, d.links, false, more = d.more, pictures = d.pictures)
                            }
                        }
                        delay(300)
                    }
                    @Suppress("UNREACHABLE_CODE") null
                }
            } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } finally { runCatching { w.stopLoading(); w.destroy() } }
        }
    }

    /**
     * The whole document as the browser drew it, structured data included, for a page the person asked Caboose to read. It shares the
     * browser's cookie jar, so a sign-in, a consent or a check the person passed there holds here. Comes back as soon as [enough] says
     * so, else when the page stopped changing, else with what is there at the end of the time. Null when nothing was drawn.
     */
    suspend fun html(url: String, enough: (String) -> Boolean): String? = renders.withPermit { drawn(url, enough) }
    /** A search by name renders several shops at once; more than two pages at a time only slows the phone. */
    private val renders = kotlinx.coroutines.sync.Semaphore(2)

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun drawn(url: String, enough: (String) -> Boolean): String? {
        val c = ctx ?: return null
        return withContext(Dispatchers.Main) {
            val w = try { WebView(c) } catch (_: Throwable) { return@withContext null }
            try {
                w.settings.javaScriptEnabled = true
                w.settings.domStorageEnabled = true
                val loaded = kotlinx.coroutines.CompletableDeferred<Boolean>()
                w.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) { loaded.complete(true) }
                    override fun onReceivedError(view: WebView?, request: android.webkit.WebResourceRequest?, error: android.webkit.WebResourceError?) { if (request?.isForMainFrame == true) loaded.complete(false) }
                }
                w.loadUrl(url)
                var seen = ""
                withTimeoutOrNull(HTML_WAIT_MS) {
                    if (!loaded.await()) return@withTimeoutOrNull
                    // Scripts go on drawing after the load ends, and a check of the site's own replaces the page when it is done.
                    var words = ""; var same = 0
                    while (same < STILL) {
                        val html = all(w).orEmpty()
                        if (html.isNotEmpty()) seen = html
                        if (html.isNotEmpty() && enough(html)) break
                        val now = HtmlText.convert(html, url).text
                        same = if (now.length >= ENOUGH && now == words) same + 1 else 0
                        words = now
                        delay(500)
                    }
                }
                seen.ifEmpty { null }
            } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } finally { runCatching { w.stopLoading(); w.destroy() } }
        }
    }
    private const val HTML_WAIT_MS = 20_000L
    /** Looks in a row, half a second apart, that found the same words. */
    private const val STILL = 8

    private suspend fun all(w: WebView): String? = suspendCancellableCoroutine { c ->
        try {
            w.evaluateJavascript("(function(){var d=document.documentElement;return d?'<!doctype html>'+d.outerHTML:'';})()") { v ->
                if (!c.isActive) return@evaluateJavascript
                c.resume(v?.let { runCatching { org.json.JSONArray("[$it]").getString(0) }.getOrNull() })
            }
        } catch (e: Throwable) { if (c.isActive) c.resumeWithException(e) }
    }

    private suspend fun js(w: WebView): String? = suspendCancellableCoroutine { c ->
        try {
            w.evaluateJavascript("(function(){var b=document.body;if(!b)return '';return '<!doctype html><html><head><title>'+(document.title||'').replace(/</g,'&lt;')+'</title></head><body>'+b.innerHTML+'</body></html>';})()") { v ->
                if (!c.isActive) return@evaluateJavascript
                val s = v?.let { runCatching { org.json.JSONArray("[$it]").getString(0) }.getOrNull() }
                if (s != null) c.resume(s) else c.resumeWithException(IllegalStateException("no markup"))
            }
        } catch (e: Throwable) { if (c.isActive) c.resumeWithException(e) }
    }
}
