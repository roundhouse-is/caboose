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
