package app.caboose.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import app.caboose.net.RhException
import app.caboose.surfaces.Approvals
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import kotlin.coroutines.resume

enum class Mode(val tag: String) {
    Idle("READY"), Running("WORKING"), Waiting("NEEDS OK"), Yours("YOUR TURN"), Stopped("STOPPED")
}

/** The card the app draws from the real call. [act] is null for a site approval. */
data class Approval(val title: String, val host: String, val lines: List<String>, val consequence: String, val act: Act?, val always: Boolean)

data class TraceStep(val verb: String, val target: String, val state: String)

data class BrowserUi(
    val visible: Boolean = false, val mode: Mode = Mode.Idle, val url: String = "", val title: String = "",
    val step: Int = 0, val trace: List<TraceStep> = emptyList(), val approval: Approval? = null,
)

/**
 * The agent's browser: one WebView in a dedicated cookie jar, driven by the browser tools and watched by the panel.
 * Stop and takeover are plain methods the panel calls; nothing the page or the model says can reach them.
 */
object Browser {
    private val _ui = MutableStateFlow(BrowserUi())
    val ui: StateFlow<BrowserUi> get() = _ui

    /** True while a resumed panel can show an approval. Otherwise approvals go to a notification. */
    @Volatile var panelResumed = false

    private val main = Handler(Looper.getMainLooper())
    private val lock = Mutex()
    private var web: WebView? = null
    private var snap: Snapshot? = null
    private var loadDone: CompletableDeferred<Unit>? = null
    @Volatile private var blockedNote: String? = null
    @Volatile private var driving = false
    @Volatile private var stopSignal = CompletableDeferred<Unit>()
    private var pending: CompletableDeferred<String>? = null
    /** Sites the user allowed once; they last until the panel is closed. */
    private val oneShot = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun update(f: (BrowserUi) -> BrowserUi) { _ui.value = f(_ui.value) }

    fun stopped() = _ui.value.mode == Mode.Stopped

    // ---- user controls (panel) ----

    fun stop() {
        driving = false
        update { it.copy(mode = Mode.Stopped, approval = null, trace = it.trace.map { s -> if (s.state == "running") s.copy(state = "stopped") else s }) }
        stopSignal.complete(Unit)
        pending?.complete("no")
    }

    fun takeOver() { if (_ui.value.mode == Mode.Running) { driving = false; update { it.copy(mode = Mode.Yours) } } }
    fun handBack() { if (_ui.value.mode == Mode.Yours) { driving = true; update { it.copy(mode = Mode.Running) } } }

    /** After a stop, the user may let the browser be used again. */
    fun rearm() { if (stopped()) { stopSignal = CompletableDeferred(); update { it.copy(mode = Mode.Idle) } } }
    fun show() = update { it.copy(visible = true) }
    fun hide() { oneShot.clear(); update { it.copy(visible = false) } }
    fun answer(r: String) { pending?.complete(r) }

    // ---- WebView ----

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private suspend fun webView(ctx: Context): WebView = withContext(Dispatchers.Main) {
        web ?: run {
            BrowserStore.prepareJar()
            WebView(ctx.applicationContext).also { w ->
                w.settings.apply {
                    javaScriptEnabled = true; domStorageEnabled = true
                    allowFileAccess = false; allowContentAccess = false
                    @Suppress("DEPRECATION") run { allowFileAccessFromFileURLs = false; allowUniversalAccessFromFileURLs = false }
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    setSupportMultipleWindows(false); javaScriptCanOpenWindowsAutomatically = false
                    setGeolocationEnabled(false)
                }
                android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(w, false)
                w.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) takeOver(); false }
                w.webViewClient = client()
                web = w
            }
        }
    }

    /** The one view the panel hosts. Null until the first open. */
    fun view(): WebView? = web

    private fun client() = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
            val u = r.url.toString()
            if (r.url.scheme != "http" && r.url.scheme != "https") return true
            return false
        }

        // Runs off the main thread, so the full DNS check can run here for page loads.
        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
            if (!driving) return null
            val u = r.url.toString()
            if (r.isForMainFrame) {
                val host = r.url.host.orEmpty()
                if (host.lowercase() !in oneShot && !SiteList.allows(BrowserStore.get(v.context).sites.value, host)) { blockedNote = "$host is not on your list. Open it with browser_open to ask."; return deny() }
            }
            return null
        }

        override fun onPageStarted(v: WebView, url: String, f: Bitmap?) { update { it.copy(url = url) } }
        override fun onPageFinished(v: WebView, url: String) { update { it.copy(url = url, title = v.title.orEmpty()) }; loadDone?.complete(Unit) }
    }

    private fun deny() = WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream("Blocked by Caboose.".toByteArray()))

    private suspend fun js(w: WebView, code: String): String = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { c -> w.evaluateJavascript(code) { c.resume(it ?: "null") } }
    }

    // ---- agent operations ----

    private fun need(): Unit {
        if (stopped()) throw RhException("The user stopped the browser. Do not use it again unless the user asks.")
    }

    private suspend fun active() {
        need()
        if (_ui.value.mode == Mode.Yours) {
            update { it.copy(approval = null) }
            _ui.first { it.mode != Mode.Yours }
            need()
            snap = null
        }
    }

    private fun step(verb: String, target: String): Int {
        update { it.copy(step = it.step + 1, trace = (it.trace + TraceStep(verb, target, "running")).takeLast(20)) }
        return _ui.value.trace.lastIndex
    }

    private fun done(state: String) = update { u -> u.copy(trace = u.trace.mapIndexed { i, s -> if (i == u.trace.lastIndex && s.state == "running") s.copy(state = state) else s }) }

    /** Runs [block] and abandons it the moment the user taps Stop. */
    private suspend fun <T> guarded(block: suspend () -> T): T = lock.withLock {
        active()
        if (_ui.value.mode == Mode.Idle) { driving = true; update { it.copy(mode = Mode.Running) } }
        coroutineScope {
            val j = async { block() }
            val h = stopSignal.invokeOnCompletion { j.cancel(CancellationException("stopped")) }
            try { j.await() }
            catch (e: CancellationException) { if (stopped()) throw RhException("The user stopped the browser. Nothing more was done.") else throw e }
            finally { h.dispose() }
        }
    }

    private suspend fun ask(ctx: Context, a: Approval): String {
        val d = CompletableDeferred<String>()
        pending = d
        update { it.copy(visible = true, mode = Mode.Waiting, approval = a) }
        // The panel reports it is on screen a frame after it is made visible, so give it a moment before falling back to a notification.
        if (!panelResumed) withTimeoutOrNull(1_500) { while (!panelResumed) kotlinx.coroutines.delay(40) }
        val r = if (panelResumed) d.await() else {
            val ok = Approvals.ask(ctx, "Browser: ${a.host}", a.title + ". " + a.lines.joinToString(" ") + " " + a.consequence)
            if (ok) "once" else "no"
        }
        pending = null
        update { if (it.mode == Mode.Waiting) it.copy(mode = Mode.Running, approval = null) else it.copy(approval = null) }
        return r
    }

    suspend fun open(ctx: Context, raw: String): String = guarded {
        val url = BrowserUrl.check(raw)
        val store = BrowserStore.get(ctx)
        val host = url.host.lowercase()
        step("Open", host)
        // The panel draws only once the view exists, so make it before any approval card needs the panel.
        val w = webView(ctx)
        if (!SiteList.allows(store.sites.value, host)) {
            val r = ask(ctx, Approval("OPEN A SITE", host, listOf("The task wants to browse $host."), "It is not on your list. You can take over at any time.", null, true))
            if (r == "no") { done("declined"); throw RhException("The user declined to open $host.") }
            if (r == "always") store.add(SiteList.host(host) ?: host) else oneShot.add(host)
        }
        show()
        blockedNote = null
        val signal = CompletableDeferred<Unit>().also { loadDone = it }
        withContext(Dispatchers.Main) { driving = true; snap = null; w.loadUrl(url.toString()) }
        withTimeoutOrNull(20_000) { signal.await() }
        val out = readNow(w)
        done("done")
        blockedNote?.let { "Blocked: $it\n" }.orEmpty() + out
    }

    suspend fun read(ctx: Context): String = guarded {
        val w = web ?: throw RhException("No page is open. Use browser_open first.")
        step("Read page", _ui.value.url.substringAfter("://").substringBefore('/'))
        readNow(w).also { done("done") }
    }

    private suspend fun readNow(w: WebView): String {
        val s = Snapshots.parse(js(w, PageJs.LIST)) ?: throw RhException("The page could not be read.")
        snap = s
        return PageText.wrap(s.url, s.title, s.text, s.els)
    }

    private suspend fun described(w: WebView, i: Int): El? = Snapshots.parseEl(js(w, PageJs.describe(i)))

    suspend fun click(ctx: Context, index: Int): String = guarded {
        val w = web ?: throw RhException("No page is open. Use browser_open first.")
        val store = BrowserStore.get(ctx)
        val shown = snap?.els?.firstOrNull { it.i == index } ?: throw RhException("Read the page first, then use an element number from it.")
        var now = described(w, index)
        if (now == null || BrowserPolicy.fingerprint(now) != BrowserPolicy.fingerprint(shown)) throw RhException("The page changed. Read it again.")
        val act = BrowserPolicy.classify(now)
        val label = PageText.line(now).substringAfter(": ")
        step("Click", label)
        if (act != null && !store.trusted(hostOf())) {
            var tries = 0
            while (true) {
                val card = Approval(act.tag + " - NEEDS YOUR OK", Browser.hostOf(), listOf("Button: $label") + (if (now!!.form) listOf("Form: " + PageText.clean(now.formText).replace(Regex("\\s+"), " ").take(160)) else emptyList()), act.consequence, act, true)
                val r = ask(ctx, card)
                if (r == "no") { done("declined"); throw RhException("The user declined. Do not try to do this another way.") }
                if (r == "always") store.trust(hostOf())
                val again = described(w, index)
                if (again != null && BrowserPolicy.fingerprint(again) == BrowserPolicy.fingerprint(now!!)) break
                if (++tries >= 2 || again == null) { done("cancelled"); throw RhException("The page changed while waiting, so the approval was cancelled. Read it again.") }
                now = again
            }
        }
        js(w, PageJs.ring(index)); delay(400)
        val signal = CompletableDeferred<Unit>().also { loadDone = it }
        if (js(w, PageJs.click(index)).contains("missing")) throw RhException("The page changed. Read it again.")
        withTimeoutOrNull(4_000) { signal.await() }
        delay(500)
        val out = readNow(w)
        done("done")
        "Clicked [$index].\n" + blockedNote?.let { "Blocked: $it\n" }.orEmpty() + out
    }

    suspend fun type(ctx: Context, index: Int, text: String): String = typeInto(index, text, null)

    /**
     * Types a one-time code held by the mail connection. The value is taken from [resolve] at the moment of typing,
     * so it is never in the transcript. Password fields stay the user's: only a code field is filled this way.
     */
    suspend fun typeCode(index: Int, resolve: () -> String): String = typeInto(index, "", resolve)

    private suspend fun typeInto(index: Int, text: String, resolve: (() -> String)?): String = guarded {
        val w = web ?: throw RhException("No page is open. Use browser_open first.")
        val shown = snap?.els?.firstOrNull { it.i == index } ?: throw RhException("Read the page first, then use an element number from it.")
        val ok = { e: El -> if (resolve == null) BrowserPolicy.mayType(e) else BrowserPolicy.mayTypeCode(e) }
        if (!ok(shown)) throw RhException("That field is for the user. Passwords, codes and card details are never typed by Caboose. Ask the user to take over.")
        val now = described(w, index)
        if (now == null || BrowserPolicy.fingerprint(now) != BrowserPolicy.fingerprint(shown) || !ok(now)) throw RhException("The page changed. Read it again.")
        step("Type", if (resolve == null) "\"" + text.take(60) + "\" into " + PageText.line(now).substringAfter(": ") else "a code from your mail")
        js(w, PageJs.ring(index)); delay(400)
        val value = resolve?.invoke() ?: text
        if (js(w, PageJs.type(index, value)).contains("missing")) throw RhException("The page changed. Read it again.")
        done("done")
        if (resolve == null) "Typed ${value.length} characters into [$index]." else "Typed the code from the mail into [$index]. It was used once."
    }

    /** The host of the page now open, or blank. */
    fun currentHost(): String = hostOf().substringBefore(':')

    private fun hostOf(): String = _ui.value.url.substringAfter("://").substringBefore('/').substringBefore('?')
}
