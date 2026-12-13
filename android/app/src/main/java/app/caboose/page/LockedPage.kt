package app.caboose.page

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.print.PageToPdf
import android.print.PrintAttributes
import android.print.PrintManager
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import app.caboose.ui.C
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException

/** What became of a page. */
enum class PageEnd { Loading, Shown, /** It took too long or too much memory. */ Stopped }

/** One page on the screen. */
@Stable
class PageState {
    var end by mutableStateOf(PageEnd.Loading); internal set
    internal var web: WebView? = null

    /** Opens the print window of Android, where a printer or a PDF can be picked. [act] because Android ties that window to one. */
    fun print(act: Activity, title: String) {
        val w = web?.takeIf { end == PageEnd.Shown } ?: return
        val name = title.ifBlank { "Page" }
        (act.getSystemService(Context.PRINT_SERVICE) as PrintManager).print(name, w.createPrintDocumentAdapter(name), null)
    }
}

/**
 * The one place in the app where HTML of a model is shown. It scrolls by itself. The page runs no script, loads nothing from anywhere and
 * cannot leave. [onLink] gets a link that a person tapped, which the caller opens as a link of an answer.
 */
@Composable
fun LockedPage(source: PageSource, modifier: Modifier = Modifier, state: PageState = remember(source) { PageState() }, onLink: (String) -> Unit) {
    val look = PageLook.of(C)
    val zoom = (LocalDensity.current.fontScale * 100).toInt()
    val link by rememberUpdatedState(onLink)
    key(source, look.dark, zoom) {
        AndroidView(factory = { ctx -> state.end = PageEnd.Loading; lockedWeb(ctx, source, look, { state.end = it }) { link(it) }.also { it.settings.textZoom = zoom; state.web = it } },
            modifier = modifier, onRelease = { if (state.web === it) state.web = null; it.destroy() })
    }
}

/** The page as a PDF, on paper of the size [paper], without showing it. */
suspend fun pagePdf(ctx: Context, source: PageSource, out: File, paper: PrintAttributes.MediaSize) = withContext(Dispatchers.Main) {
    val end = CompletableDeferred<PageEnd>()
    val w = lockedWeb(ctx, source, PageLook.PAPER, { end.complete(it) }) {}
    try {
        // Without a size the engine lays out nothing.
        w.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY)); w.layout(0, 0, 1080, 1920)
        if (end.await() != PageEnd.Shown) throw IOException("The page could not be loaded.")
        PageToPdf.write(w.createPrintDocumentAdapter(source.title.ifBlank { "Page" }), out, paper)
    } finally { withContext(NonCancellable) { w.destroy() } }
}

private const val LOAD_MS = 10_000L

internal fun lockedWeb(ctx: Context, source: PageSource, look: PageLook, onEnd: (PageEnd) -> Unit, onLink: (String) -> Unit): WebView {
    val bytes = source.file(look)
    val main = Handler(Looper.getMainLooper())
    return WebView(ctx).apply {
        settings.javaScriptEnabled = false
        // The process that draws is shared with the browser and with Python, so a late page is left and not killed.
        val late = Runnable { stopLoading(); onEnd(PageEnd.Stopped) }
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse = serve(source, bytes, r)
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                // A page can move on by itself. Only a tap of a person is passed on.
                if (r.hasGesture() && r.url.scheme in LINKS && r.url.host != PageSource.HOST) onLink(r.url.toString())
                return true
            }
            override fun onPageFinished(v: WebView, url: String) { main.removeCallbacks(late); onEnd(PageEnd.Shown) }
            override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean { main.removeCallbacks(late); onEnd(PageEnd.Stopped); return true }
        }
        main.postDelayed(late, LOAD_MS)
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { main.removeCallbacks(late) }
        })
        loadUrl(PageSource.ORIGIN)
    }
}

private val LINKS = setOf("https", "http", "mailto", "tel")

/** Every load of the page comes here and is answered here, files and content addresses too, so none reaches the network. */
private fun serve(p: PageSource, bytes: ByteArray, r: WebResourceRequest): WebResourceResponse {
    val u = r.url.toString()
    if (u == PageSource.ORIGIN) return answer("text/html", bytes)
    p.pictures[u.removePrefix(PageSource.ORIGIN + PageSource.PICTURES)]?.let { return answer(it.mime, it.bytes) }
    return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
}

private fun answer(mime: String, b: ByteArray) = WebResourceResponse(mime, "utf-8", 200, "OK", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(b))
