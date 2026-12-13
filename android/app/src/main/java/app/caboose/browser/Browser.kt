package app.caboose.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import app.caboose.agent.Answer
import app.caboose.agent.Gates
import app.caboose.data.Prefs
import app.caboose.net.RhException
import app.caboose.surfaces.Approvals
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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

/**
 * The agent's browser: one WebView in a dedicated cookie jar, driven by the browser tools and watched by the panel.
 * Stop and takeover are plain methods the panel, the chat card and the notification call; nothing the page or the model
 * says can reach them. A reply owns the browser from its first browser tool until it ends, however it ends.
 */
object Browser {
    private val _ui = MutableStateFlow(BrowserUi())
    val ui: StateFlow<BrowserUi> get() = _ui

    /** True while a resumed panel can show an approval. Otherwise approvals go to a notification. */
    private val resumed = MutableStateFlow(false)
    var panelResumed: Boolean get() = resumed.value; set(v) { resumed.value = v }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** The reply that uses the browser now. */
    @Volatile private var owner: Job? = null
    private var notice: Job? = null
    private val handOver = HandOver()
    private val lock = Mutex()
    private var web: WebView? = null
    private var snap: Snapshot? = null
    private var loadDone: CompletableDeferred<Unit>? = null
    @Volatile private var blockedNote: String? = null
    @Volatile private var driving = false
    @Volatile private var stopSignal = CompletableDeferred<Unit>()
    @Volatile private var pending: CompletableDeferred<String>? = null
    /** Sites the user allowed once; they last until the panel is closed and no reply is using them. */
    private val oneShot = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun update(f: (BrowserUi) -> BrowserUi) = _ui.update(f)

    fun stopped() = _ui.value.mode == Mode.Stopped
    /** The reply [job] uses the browser, or was stopped in it. */
    internal fun ownedBy(job: Job?) = job != null && owner === job
    /** The user allowed this site and the browser holds cookies of it, so they may be signed in there. */
    internal fun knows(ctx: Context, url: String): Boolean {
        val host = BrowserUrl.check(url).host.lowercase(); val store = BrowserStore.get(ctx)
        return (host in oneShot || SiteList.allows(store.sites.value, host)) && store.hasCookies(host)
    }

    // ---- whose browser it is ----

    /** The first browser call of a reply takes the browser. A Stop holds for the reply it stopped and ends here. */
    @Synchronized internal fun begin(job: Job, ctx: Context? = null) {
        if (owner?.isActive == true) return
        owner = job
        stopSignal = CompletableDeferred(); handOver.reset(); driving = true
        update { it.begin() }
        if (ctx != null) notice = scope.launch { keepStopInReach(ctx) }
        job.invokeOnCompletion { finish(job) }
    }

    /** The reply is over. Without this the browser would say WORKING for good and an open card would keep buttons that do nothing. */
    @Synchronized private fun finish(job: Job) {
        if (owner !== job) return
        owner = null; driving = false
        notice?.cancel(); notice = null
        pending?.complete("no"); pending = null
        update { it.finish() }
        forget()
    }

    /** While a reply browses and the panel is not on screen, a notification carries Stop. */
    private suspend fun keepStopInReach(ctx: Context) {
        try {
            combine(_ui, resumed) { u, r -> u.mode.active && !r }.distinctUntilChanged().collectLatest {
                // The panel takes a moment to come up, and a notice for that moment would only flash.
                if (it) { delay(1_500); BrowserNotice.ongoing(ctx) } else BrowserNotice.clear(ctx)
            }
        } finally { BrowserNotice.clear(ctx); BrowserNotice.told(ctx) }
    }

    private fun forget() { if (!_ui.value.visible && !_ui.value.mode.active) oneShot.clear() }

    // ---- user controls (panel, chat card, notification) ----

    fun stop() {
        driving = false
        update { it.stop() }
        stopSignal.complete(Unit)
        pending?.complete("no")
        Gates.stop(owner)
    }

    fun takeOver() { if (_ui.value.mode == Mode.Running) { driving = false; update { it.touched() } } }
    /** After a sign-in the page may still be on its way through other sites, so the site list holds again only once it has settled. */
    fun handBack() { if (_ui.value.mode == Mode.Yours) { driving = _ui.value.turn == null; update { it.handedBack() } } }

    fun show() = update { it.opened() }
    fun hide() { update { it.closed() }; forget() }
    fun answer(r: String) { pending?.complete(r) }

    // ---- WebView ----

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private suspend fun webView(ctx: Context): WebView = withContext(Dispatchers.Main) {
        web ?: run {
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

        // Android calls this for the first address of a load only, not for the hops of a redirect.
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
        override fun onPageCommitVisible(v: WebView, url: String) { update { it.drew() } }
        override fun onPageFinished(v: WebView, url: String) { update { it.copy(url = url, title = v.title.orEmpty()).drew() }; loadDone?.complete(Unit) }
        /** Every page in the app is drawn by one process. Without this the app went down with it. The next open makes a new view. */
        override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
            if (web === v) { web = null; snap = null; hide() }
            loadDone?.complete(Unit)
            (v.parent as? ViewGroup)?.removeView(v); v.destroy()
            return true
        }
    }

    private fun deny() = WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream("Blocked by Caboose.".toByteArray()))

    private suspend fun js(w: WebView, code: String): String = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { c -> w.evaluateJavascript(code) { c.resume(it ?: "null") } }
    }

    // ---- agent operations ----

    private fun need(): Unit {
        if (stopped()) throw RhException("The user stopped the browser. Do not use it again in this reply.")
    }

    private suspend fun active() {
        need()
        if (_ui.value.mode == Mode.Yours) {
            untilHandedBack()
            snap = null
        }
    }

    /** Waits for the user. When the app asked for them and the panel is not on screen it gives up after the time an approval gets. */
    private suspend fun untilHandedBack() {
        while (true) {
            val back = withTimeoutOrNull(Approvals.TIMEOUT_MS) { _ui.first { it.mode != Mode.Yours } }
            need()
            if (back != null) break
            _ui.value.turn?.let { if (!panelResumed) throw RhException(HandOver.waiting(it)) }
        }
        web?.let { settle(it) }
        driving = true
    }

    /** Until the page has finished loading and stays where it is, for at most ten seconds. */
    private suspend fun settle(w: WebView) {
        withTimeoutOrNull(10_000) {
            var last = ""
            while (true) {
                delay(400)
                val now = js(w, "document.readyState+' '+location.href")
                if (now == last && "complete" in now) break
                last = now
            }
        }
    }

    /** Stops for something only the user can do, and comes back when they tap Continue. */
    private suspend fun yours(ctx: Context, t: YourTurn) {
        driving = false
        update { it.need(t) }
        if (!onScreen()) BrowserNotice.tell(ctx, t)
        try { untilHandedBack() } finally { BrowserNotice.told(ctx) }
    }

    /** The panel reports it is on screen a frame after it is made visible, so give it a moment. */
    private suspend fun onScreen(): Boolean {
        if (!panelResumed) withTimeoutOrNull(1_500) { while (!panelResumed) delay(40) }
        return panelResumed
    }

    private fun step(verb: String, target: String): Int {
        update { it.copy(step = it.step + 1, trace = (it.trace + TraceStep(verb, target, "running")).takeLast(20)) }
        return _ui.value.trace.lastIndex
    }

    private fun done(state: String) = update { u -> u.copy(trace = u.trace.mapIndexed { i, s -> if (i == u.trace.lastIndex && s.state == "running") s.copy(state = state) else s }) }

    /** Runs [block] and abandons it the moment the user taps Stop. */
    private suspend fun <T> guarded(ctx: Context, block: suspend () -> T): T {
        currentCoroutineContext()[Job]?.let { begin(it, ctx.applicationContext) }
        return lock.withLock { run(block) }
    }

    private suspend fun <T> run(block: suspend () -> T): T {
        active()
        return coroutineScope {
            val j = async { block() }
            val h = stopSignal.invokeOnCompletion { j.cancel(CancellationException("stopped")) }
            try { j.await() }
            catch (e: CancellationException) { if (stopped()) throw RhException("The user stopped the browser. Nothing more was done.") else throw e }
            catch (e: RhException) { done("failed"); throw e }
            finally { h.dispose() }
        }
    }

    private suspend fun ask(ctx: Context, a: Approval): String {
        val d = CompletableDeferred<String>()
        pending = d
        update { it.ask(a) }
        val r = if (onScreen()) d.await() else {
            val ok = Approvals.ask(ctx, "Browser: ${a.host}", a.title + ". " + a.lines.joinToString(" ") + " " + a.consequence)
            // No answer is not the user's no, so the agent is told what happened.
            if (ok == Answer.Yes) "once" else if (ok == Answer.No) "no" else { pending = null; update { it.answered() }; done("not asked"); throw RhException(ok.told) }
        }
        pending = null
        update { it.answered() }
        return r
    }

    /** [mail]: the agent can look for a one-time code in the user's mail, so a code field is not at once the user's turn. */
    suspend fun open(ctx: Context, raw: String, mail: Boolean = false): String = guarded(ctx) {
        val url = BrowserUrl.check(raw)
        val store = BrowserStore.get(ctx)
        val host = url.host.lowercase()
        step("Open", host)
        // The panel draws only once the view exists, so make it before any approval card needs the panel.
        val w = webView(ctx)
        if (!SiteList.allows(store.sites.value, host)) {
            val r = if (app.caboose.data.Prefs.get(ctx).value.autoMode) "once" else ask(ctx, Approval("OPEN A SITE", host, listOf("Open $host in the browser?"), "Caboose reads the page and can use it. It asks again before it buys, sends, posts or deletes.", null, true))
            if (r == "no") { done("declined"); throw RhException("The user declined to open $host.") }
            if (r == "always") store.add(SiteList.host(host) ?: host) else oneShot.add(host)
        }
        update { it.paged() }
        blockedNote = null
        val signal = CompletableDeferred<Unit>().also { loadDone = it }
        withContext(Dispatchers.Main) { driving = true; snap = null; w.loadUrl(url.toString()) }
        withTimeoutOrNull(20_000) { signal.await() }
        val out = readNow(ctx, w, mail)
        done("done")
        blockedNote?.let { "Blocked: $it\n" }.orEmpty() + out
    }

    suspend fun read(ctx: Context, mail: Boolean = false): String = guarded(ctx) {
        val w = web ?: throw RhException("No page is open. Use browser_open first.")
        step("Read page", _ui.value.url.substringAfter("://").substringBefore('/'))
        readNow(ctx, w, mail).also { done("done") }
    }

    private suspend fun look(w: WebView) = Snapshots.parse(js(w, PageJs.LIST)) ?: throw RhException("The page could not be read.")

    /** Reads the page for the agent. A page with something only the user can do is handed to them first and read again after. */
    private suspend fun readNow(ctx: Context, w: WebView, mail: Boolean): String {
        var note = ""
        var gave = false
        while (true) {
            val s = look(w)
            val t = s.turn
            val host = s.url.substringAfter("://").substringBefore('/')
            when (handOver.meet(t, host, mail)) {
                Meet.Go -> { snap = s; return note + (if (t != null) HandOver.still(t) else "") + PageText.wrap(s.url, s.title, s.text, s.els) }
                Meet.Mail -> { snap = s; return note + HandOver.MAIL + PageText.wrap(s.url, s.title, s.text, s.els) }
                // Some checks let the browser through by themselves after a moment.
                Meet.Stop -> if (t == YourTurn.Captcha && !gave) { gave = true; delay(3_000) } else {
                    yours(ctx, t!!)
                    handOver.done(t, host)
                    note = HandOver.after(t)
                }
            }
        }
    }

    private suspend fun described(w: WebView, i: Int): El? = Snapshots.parseEl(js(w, PageJs.describe(i)))

    suspend fun click(ctx: Context, index: Int, mail: Boolean = false): String = guarded(ctx) {
        val w = web ?: throw RhException("No page is open. Use browser_open first.")
        val store = BrowserStore.get(ctx)
        val shown = snap?.els?.firstOrNull { it.i == index } ?: throw RhException("Read the page first, then use an element number from it.")
        var now = described(w, index)
        if (now == null || BrowserPolicy.fingerprint(now) != BrowserPolicy.fingerprint(shown)) throw RhException("The page changed. Read it again.")
        val label = PageText.line(now).substringAfter(": ")
        step("Click", label)
        // Judging takes a moment, so a press without a card looks at the element once more too.
        val act = if (store.trusted(hostOf()) || Prefs.get(ctx).value.autoMode) null else PageControl.act(ctx, now, hostOf(), _ui.value.title) { js(w, it) }
        if (act == null && described(w, index)?.let { BrowserPolicy.fingerprint(it) } != BrowserPolicy.fingerprint(now)) throw RhException("The page changed. Read it again.")
        if (act != null) {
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
        val out = readNow(ctx, w, mail)
        done("done")
        "Clicked [$index].\n" + blockedNote?.let { "Blocked: $it\n" }.orEmpty() + out
    }

    suspend fun type(ctx: Context, index: Int, text: String): String = typeInto(ctx, index, text, null)

    /**
     * Types a one-time code held by the mail connection. The value is taken from [resolve] at the moment of typing,
     * so it is never in the transcript. Password fields stay the user's: only a code field is filled this way.
     */
    suspend fun typeCode(ctx: Context, index: Int, resolve: () -> String): String = typeInto(ctx, index, "", resolve)

    private suspend fun typeInto(ctx: Context, index: Int, text: String, resolve: (() -> String)?): String = guarded(ctx) {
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
        if (resolve != null) handOver.done(YourTurn.Code, hostOf())
        if (resolve == null) "Typed ${value.length} characters into [$index]." else "Typed the code from the mail into [$index]. It was used once."
    }

    /** The host of the page now open, or blank. */
    fun currentHost(): String = hostOf().substringBefore(':')

    private fun hostOf(): String = _ui.value.host
}
