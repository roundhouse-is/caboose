package app.caboose.browser

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import app.caboose.agent.BrowserOutcome
import app.caboose.agent.HtmlText
import app.caboose.agent.Web
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Reads a page whose words its scripts draw, with the app's own WebView, without showing it. */
object PageBrowser {
    @Volatile private var ctx: android.content.Context? = null
    fun attach(c: android.content.Context) { ctx = c.applicationContext }
    private const val WAIT_MS = 10_000L
    private const val ENOUGH = 200

    /** A loaded profile cannot be deleted in this process, so the hidden reader keeps two fixed profiles that are cleared on every use. */
    private val profiles = listOf("private-page-1", "private-page-2")
    private val freeProfiles = ConcurrentLinkedDeque(profiles)
    private val activeProfiles = ConcurrentHashMap.newKeySet<String>()
    private val slots = Semaphore(profiles.size)

    /** Whether this phone can run the page in its own profile, without the browser's cookies or storage. */
    fun supported(): Boolean = ctx != null && runCatching { PrivateJar.backend.supported() }.getOrDefault(false)

    /** Names of the fixed profiles held by a read now. */
    fun activeProfiles(): Set<String> = activeProfiles.toSet()

    suspend fun read(url: String): BrowserOutcome {
        val c = ctx ?: return BrowserOutcome.DidNotRun
        if (!supported()) return BrowserOutcome.DidNotRun
        return slots.withPermit {
            val name = freeProfiles.pollFirst() ?: return@withPermit BrowserOutcome.DidNotRun
            activeProfiles += name
            try {
                withContext(Dispatchers.Main) { readOn(c, url, name) }
            } finally {
                activeProfiles -= name
                freeProfiles.offerFirst(name)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun readOn(c: Context, url: String, name: String): BrowserOutcome {
        val w = try { WebView(c) } catch (_: Throwable) { return BrowserOutcome.DidNotRun }
        var jar: JarHandle? = null
        var wasPending = false
        var destroyed = false
        val origins = mutableSetOf(origin(url))
        try {
            val opened = try { PrivateJar.backend.open(name) } catch (_: Throwable) { return BrowserOutcome.DidNotRun }
            jar = opened
            wasPending = PrivateJar.isPending(c, name)
            PrivateJar.recordOpen(c, name)
            opened.attach(w)
            w.settings.javaScriptEnabled = true
            w.settings.domStorageEnabled = true
            val loaded = CompletableDeferred<Boolean>()
            val gone = CompletableDeferred<Unit>()
            val rule = PageReadRule(STILL)
            w.webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, f: android.graphics.Bitmap?) {
                    if (url != null) origins += origin(url)
                    rule.started()
                }
                override fun onPageCommitVisible(view: WebView?, url: String?) { rule.committed() }
                override fun onPageFinished(view: WebView?, url: String?) { rule.finished(); loaded.complete(true) }
                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    if (request?.isForMainFrame == true) {
                        if (error?.errorCode == WebViewClient.ERROR_HOST_LOOKUP || error?.errorCode == WebViewClient.ERROR_CONNECT) rule.definite()
                        if (rule.movedOn) gone.complete(Unit)
                        loaded.complete(false)
                    }
                }
                override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                    if (request?.isForMainFrame == true) {
                        rule.started(); rule.definite()
                        if (rule.end != PageReadRule.End.Nothing) gone.complete(Unit)
                        loaded.complete(false)
                    }
                }
                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                    gone.complete(Unit)
                    loaded.complete(false)
                    destroyed = true
                    runCatching { w.destroy() }
                    return true
                }
            }
            w.setDownloadListener { _, _, _, _, _ ->
                rule.started(); rule.definite()
                if (rule.end == PageReadRule.End.Nothing) loaded.complete(false)
            }
            w.loadUrl(url)
            var seenHtml = ""
            var last = ""
            var same = 0
            var wasLoaded = false
            var stood = false
            withTimeoutOrNull(WAIT_MS) {
                while (!gone.isCompleted && !(loaded.isCompleted && !loaded.getCompleted()) && rule.end != PageReadRule.End.Nothing) {
                    stood = false
                    val html = try { js(w) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                    val loadedNow = loaded.isCompleted && loaded.getCompleted()
                    val text = if (!html.isNullOrEmpty()) HtmlText.convert(html, url).text else ""
                    val hasWords = !html.isNullOrEmpty() && Web.hasWords(text)
                    val signIn = !html.isNullOrEmpty() && Web.hasSignIn(html, text)
                    val form = !html.isNullOrEmpty() && Web.hasForm(html)
                    val content = hasWords || signIn || form
                    if (content) rule.sawContent()
                    if (!html.isNullOrEmpty()) {
                        seenHtml = html
                        val steady = text == last && (hasWords || signIn) && (loadedNow || text.length >= ENOUGH)
                        val threshold = if (loadedNow && text.length >= ENOUGH) 3 else STILL
                        same = when {
                            loadedNow && !wasLoaded -> 0
                            steady -> same + 1
                            else -> 0
                        }
                        stood = rule.look(answered = true, quiet = !content, same = text == last)
                        last = text
                        if (steady && same >= threshold) break
                    } else {
                        stood = rule.look(answered = html != null, quiet = false, same = false)
                        if (loadedNow != wasLoaded) same = 0
                    }
                    wasLoaded = loadedNow
                    delay(POLL_MS)
                }
            }
            if (gone.isCompleted) return BrowserOutcome.DidNotRun
            if (rule.end == PageReadRule.End.Nothing) return BrowserOutcome.Nothing
            if (stood && !rule.movedOn) return BrowserOutcome.Nothing
            if (loaded.isCompleted && !loaded.getCompleted()) return BrowserOutcome.DidNotRun
            val page = pageOf(url, seenHtml, HtmlText.convert(seenHtml, url))
            if (Web.hasWords(page.text) || page.signIn || page.form) return BrowserOutcome.Words(page)
            return BrowserOutcome.DidNotRun
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { return BrowserOutcome.DidNotRun } finally {
            val handle = jar
            val full = PrivateJar.fullClearSupported()
            val cleared = withContext(NonCancellable) {
                val endUrl = w.url
                val oneOrigin = origins.size <= 1 && (endUrl == null || origin(endUrl) == origins.firstOrNull())
                val workers = if (full) true else if (!destroyed && oneOrigin) runCatching { clearWorkersAndCaches(w) }.getOrDefault(false) else false
                val ok = withContext(NonCancellable) {
                    if (!destroyed) {
                        runCatching { w.stopLoading() }
                        val ok = if (handle != null) runCatching { handle.clear(w) }.isSuccess else true
                        runCatching { w.destroy() }
                        ok
                    } else {
                        if (handle != null) runCatching { handle.clear(w) }.isSuccess else true
                    }
                }
                ok && workers
            }
            if (handle != null && cleared && (full || !wasPending)) PrivateJar.recordClosed(c, name)
        }
    }

    /** On WebViews without deleteBrowsingData, deleteBrowsingData's fallback cannot clear workers or CacheStorage, so the page clears them. */
    private suspend fun clearWorkersAndCaches(w: WebView): Boolean {
        val start = "(function(){window.__cabooseCleared=false;var jobs=[];try{if(navigator.serviceWorker&&navigator.serviceWorker.getRegistrations){jobs.push(navigator.serviceWorker.getRegistrations().then(function(rs){return Promise.all(rs.map(function(r){return r.unregister();}));}));}}catch(e){}try{if(window.caches&&caches.keys){jobs.push(caches.keys().then(function(ks){return Promise.all(ks.map(function(k){return caches.delete(k);}));}));}}catch(e){}Promise.all(jobs).then(function(){window.__cabooseCleared=true;},function(){window.__cabooseCleared=true;});return true;})()"
        return withTimeoutOrNull(CLEAR_MS) {
            raw(w, start)
            while (raw(w, "window.__cabooseCleared === true") != "true") delay(50)
            true
        } ?: false
    }

    private fun origin(raw: String): String {
        val u = android.net.Uri.parse(raw)
        return "${u.scheme?.lowercase().orEmpty()}://${u.host?.lowercase().orEmpty()}:${u.port}"
    }

    private suspend fun raw(w: WebView, code: String): String? = suspendCancellableCoroutine { c ->
        try {
            w.evaluateJavascript(code) { v -> if (c.isActive) c.resume(v) }
        } catch (e: Throwable) { if (c.isActive) c.resumeWithException(e) }
    }

    private fun pageOf(url: String, html: String, d: HtmlText.Doc): Web.Page =
        Web.Page(url, d.title, d.text, d.links, false, signIn = Web.hasSignIn(html, d.text), more = d.more, pictures = d.pictures, form = Web.hasForm(html), beside = d.beside, contact = d.contact, paid = Web.isPaid(html))

    /**
     * The whole document as the browser drew it, structured data included, for a page the person asked Caboose to read. It shares the
     * browser's cookie jar, so a sign-in, a consent or a check the person passed there holds here. Comes back as soon as [enough] says
     * so, else when the page stopped changing, else with what is there at the end of the time. Null when nothing was drawn.
     */
    suspend fun html(url: String, enough: (String) -> Boolean): String? = renders.withPermit { drawn(url, enough) }
    /** A search by name renders several shops at once; more than two pages at a time only slows the phone. */
    private val renders = Semaphore(2)

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun drawn(url: String, enough: (String) -> Boolean): String? {
        val c = ctx ?: return null
        return withContext(Dispatchers.Main) {
            val w = try { WebView(c) } catch (_: Throwable) { return@withContext null }
            var destroyed = false
            try {
                w.settings.javaScriptEnabled = true
                w.settings.domStorageEnabled = true
                val loaded = CompletableDeferred<Boolean>()
                val gone = CompletableDeferred<Unit>()
                w.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) { loaded.complete(true) }
                    override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) { if (request?.isForMainFrame == true) loaded.complete(false) }
                    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                        gone.complete(Unit)
                        loaded.complete(false)
                        destroyed = true
                        runCatching { w.destroy() }
                        return true
                    }
                }
                w.loadUrl(url)
                var seen = ""
                withTimeoutOrNull(HTML_WAIT_MS) {
                    if (!loaded.await()) return@withTimeoutOrNull
                    // Scripts go on drawing after the load ends, and a check of the site's own replaces the page when it is done.
                    var words = ""; var same = 0
                    while (same < STILL && !gone.isCompleted) {
                        val html = all(w).orEmpty()
                        if (html.isNotEmpty()) seen = html
                        if (html.isNotEmpty() && enough(html)) break
                        val now = HtmlText.convert(html, url).text
                        same = if (now.length >= ENOUGH && now == words) same + 1 else 0
                        words = now
                        delay(POLL_MS)
                    }
                }
                if (gone.isCompleted) null else seen.ifEmpty { null }
            } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } finally {
                if (!destroyed) {
                    runCatching { w.stopLoading() }
                    runCatching { w.destroy() }
                }
            }
        }
    }
    private const val HTML_WAIT_MS = 20_000L
    /** Looks in a row, half a second apart, that found the same words. */
    private const val STILL = 8
    private const val POLL_MS = 500L
    private const val CLEAR_MS = 1_500L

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
