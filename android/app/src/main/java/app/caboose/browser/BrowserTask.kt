package app.caboose.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.view.MotionEvent
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import app.caboose.agent.Unasked
import app.caboose.agent.Answer
import app.caboose.agent.Gates
import app.caboose.agent.PartLane
import app.caboose.agent.Parts
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.mail.MailLinks
import app.caboose.mail.MailSecrets
import app.caboose.net.RhException
import app.caboose.surfaces.Approvals
import app.caboose.turns.Away
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import java.util.UUID
import kotlin.coroutines.resume

/** Why a screen of the app opened a page for the person: one line on [what] to do there, and the name of the way [back]. */
internal data class Errand(val what: String, val back: String)

/**
 * The browser of one reply: a page of its own, driven by the browser tools. It works without being on the screen. Stop, takeover and the
 * answer to a question are plain methods that the panel, the card and the notification call; nothing the page or the model says can reach
 * them, and each holds for this task only. [lane] is set for a part of a job: several of them work for one reply, and Stop ends the part.
 */
class BrowserTask internal constructor(
    private val home: Context?,
    val chat: String,
    val temporary: Boolean,
    private val attended: Boolean,
    val lane: PartLane? = null,
    val privateTask: Boolean = false,
) {
    /** Set when a screen other than a chat sent the person to this page, before the page is shown. */
    internal var errand: Errand? = null

    /** New in every process, so a notification that outlived its task leads to no other one. */
    val id: String = UUID.randomUUID().toString()
    private val _ui = MutableStateFlow(BrowserUi(privateTask = privateTask))
    val ui: StateFlow<BrowserUi> get() = _ui
    /** The page, null until there is one. */
    private val _page = MutableStateFlow<WebView?>(null)
    val page: StateFlow<WebView?> get() = _page
    private val web get() = _page.value
    /** A small picture of the page as the agent last read it. In memory only, and never of a page with a field for a secret. */
    private val _still = MutableStateFlow<Bitmap?>(null)
    val still: StateFlow<Bitmap?> get() = _still

    /** The reply that uses this page now. */
    @Volatile private var owner: Job? = null
    private val handOver = HandOver()
    private val lock = Mutex()
    private var snap: Snapshot? = null
    private var loadDone: CompletableDeferred<Unit>? = null
    /** The address asked for last since the press, or null. The old page stays and answers until the new one comes. */
    @Volatile private var asked: Uri? = null
    /** That page, or another since the press, has taken the place of the old one. */
    @Volatile private var came = false
    /** Done when the page that a press led to is there to be read. What it still loads, such as a picture, can take for ever. */
    private var pageThere: CompletableDeferred<Unit>? = null
    private fun loaded() { pageThere?.complete(Unit); loadDone?.complete(Unit) }
    @Volatile private var blockedNote: String? = null
    @Volatile private var driving = false
    @Volatile private var stopSignal = CompletableDeferred<Unit>()
    /** Done when the page of the running step has crashed. */
    @Volatile private var gone = CompletableDeferred<Unit>()
    @Volatile private var crashed = false
    /** The status of a page that is not there: while it loads, and with its address once it stands. */
    @Volatile private var refused = 0
    @Volatile private var missing: Pair<String, Int>? = null
    private fun status(url: String): Int {
        fun same(a: String) = a.substringBefore('#') == url.substringBefore('#')
        return if (refused > 0 && same(place)) refused else missing?.takeIf { same(it.first) }?.second ?: 0
    }
    /** Where the page is, also after it has crashed. */
    @Volatile private var place = ""
    /** Something was pressed that may count, or the person used the page. Opening it again could do that twice, or hide that it was done. */
    @Volatile private var changed = false
    @Volatile private var reopened = false
    /** It crashed after that, so nobody knows how the last step ended. */
    @Volatile internal var unsure = false; private set
    @Volatile private var released = false
    /** The agent can look for a code in the mail. */
    private var mailTool = false
    @Volatile private var pending: CompletableDeferred<String>? = null
    /** The address from a mail that was opened here. It works once. */
    @Volatile private var mailed: String? = null
    /** Sites the user allowed once. They end with the task. */
    private val oneShot = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile private var jar: JarHandle? = null
    internal val profileName: String? get() = jar?.name

    private fun update(f: (BrowserUi) -> BrowserUi) = _ui.update(f)
    internal fun debugSeed(ui: BrowserUi) { _ui.value = ui }

    fun stopped() = _ui.value.mode == Mode.Stopped
    internal fun ownedBy(job: Job) = owner === job
    /** Its reply has ended. */
    internal val over get() = owner == null

    // ---- whose browser it is ----

    /** A Stop holds for the reply it stopped and ends here. */
    internal fun begin(job: Job) {
        owner = job; stopSignal = CompletableDeferred(); handOver.reset()
        changed = false; reopened = false; unsure = false; released = false
        // A page kept from the last reply is the person's until this one may work on it.
        driving = web == null
        update { it.begin() }
    }

    /** The reply is over. Without this the browser would say WORKING for good and an open card would keep buttons that do nothing. */
    internal fun finish(job: Job) {
        if (owner !== job) return
        owner = null; driving = false
        pending?.complete(NO)
        update { it.finish() }
        Browser.desk.leave(this)
    }

    /** The reply goes on in parts. Its own page stays, but holds no site and no place while they work. */
    internal fun rest() { if (_ui.value.mode.active) { driving = false; snap = null; update { it.finish() }; Browser.desk.leave(this) } }
    internal fun wake() { released = false; update { it.woken() } }

    // ---- user controls (panel, cards, notification) ----

    fun stop() {
        driving = false
        update { it.stop() }
        stopSignal.complete(Unit)
        pending?.complete(NO)
        Gates.stop(owner)
        Browser.desk.leave(this); Browser.tidy(this)
        lane?.let { Parts.stop(it.key) }
    }

    fun takeOver() { if (_ui.value.mode == Mode.Running) { driving = false; changed = true; update { it.touched() } } }
    /** After a sign-in the page may still be on its way through other sites, so the site list holds again only once it has settled. */
    fun handBack() { if (_ui.value.mode == Mode.Yours) { driving = _ui.value.turn == null; update { it.handedBack() } } }
    /** [to] is the question that was on the card, so a tap that comes late never answers the next one. */
    fun answer(to: Approval, r: String) { if (_ui.value.approval === to) pending?.complete(r) }

    /** The person closed the page. If they had only touched it, the agent goes on; what the app asked of them still waits. */
    internal fun closed() { if (_ui.value.turn == null) handBack() }

    // ---- WebView ----

    internal suspend fun openJar(): JarHandle {
        if (!PrivateJar.backend.supported()) throw RhException("Private browsing needs a newer Android System WebView so your saved sign-ins stay separate.")
        val pname = PrivateJar.profileName(id)
        home?.let { PrivateJar.recordOpen(it, pname) }
        return PrivateJar.backend.open(pname).also { jar = it }
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private suspend fun webView(ctx: Context, allowOver: Boolean = false): WebView = withContext(Dispatchers.Main) {
        need()
        if (!allowOver && over) throw CancellationException("the reply is over")
        web ?: run {
            val opened = if (privateTask) openJar() else null
            WebView(ctx.applicationContext).also { w ->
                if (opened != null) {
                    // Attach the profile before any WebView settings or listeners are touched.
                    opened.attach(w)
                    if (released || stopped() || (!allowOver && over)) {
                        jar = null
                        runCatching { opened.clear(w) }
                        runCatching { w.destroy() }
                        if (PrivateJar.backend.delete(opened.name)) home?.let { PrivateJar.recordClosed(it, opened.name) }
                        if (stopped()) need()
                        throw CancellationException("the page was closed")
                    }
                } else {
                    CookieManager.getInstance().setAcceptThirdPartyCookies(w, false)
                }
                w.settings.apply {
                    javaScriptEnabled = true; domStorageEnabled = true
                    allowFileAccess = false; allowContentAccess = false
                    @Suppress("DEPRECATION") run { allowFileAccessFromFileURLs = false; allowUniversalAccessFromFileURLs = false }
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    setSupportMultipleWindows(false); javaScriptCanOpenWindowsAutomatically = false
                    setGeolocationEnabled(false)
                }
                // A press that asked for a file: no page comes, so nothing is waited for.
                w.setDownloadListener { _, _, _, _, _ -> loaded() }
                w.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) takeOver(); false }
                w.webViewClient = client()
                size(w); crashed = false
                _page.value = w
            }
        }
    }

    /** A page that is in no window has no size by itself, and would lay everything out on nothing. */
    private fun size(w: WebView) {
        val m = w.resources.displayMetrics; val high = m.heightPixels * 3 / 4
        w.measure(MeasureSpec.makeMeasureSpec(m.widthPixels, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(high, MeasureSpec.EXACTLY)); w.layout(0, 0, m.widthPixels, high)
    }

    /** Where the page is while nobody looks at it, once somebody has. */
    private var room: BackRoom? = null

    /** The page goes into [into], the window the person sees. Main thread. */
    internal fun shown(w: WebView, into: ViewGroup) {
        (w.parent as? ViewGroup)?.removeView(w)
        room?.close(); room = null
        into.addView(w, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    /** Takes the page out of the window it was shown in, when it is still in [from], so that it goes on. Main thread. */
    internal fun tuck(from: ViewGroup) {
        val w = web ?: return
        if (w.parent !== from) return
        from.removeView(w); size(w)
        room = BackRoom.of(w.context, w, w.width, w.height)
    }

    /** The end of the page, and of what was allowed for it. */
    internal fun release() {
        released = true
        oneShot.clear(); snap = null; _still.value = null
        val at = _ui.value.url
        if (over && !temporary && !privateTask && lane == null && at.isNotEmpty() && at != mailed) QuietRead.leave(chat, at)
        mailed = null
        val handle = jar; jar = null
        if (web != null) {
            main.launch {
                _page.value?.let { w ->
                    _page.value = null
                    if (privateTask) runCatching { handle?.clear(w) }
                    drop(w)
                    if (privateTask && handle != null) {
                        if (PrivateJar.backend.delete(handle.name)) home?.let { PrivateJar.recordClosed(it, handle.name) }
                    } else if (!privateTask) {
                        CookieManager.getInstance().flush()
                    }
                }
            }
        } else if (privateTask && handle != null) {
            if (PrivateJar.backend.delete(handle.name)) home?.let { PrivateJar.recordClosed(it, handle.name) }
        }
        update { it.emptied() }
    }

    private fun drop(w: WebView) { (w.parent as? ViewGroup)?.removeView(w); room?.close(); room = null; w.destroy() }

    private fun allowed(v: WebView, host: String) = host.lowercase() in oneShot || SiteList.allows(BrowserStore.get(v.context).sites.value, host)

    private fun client() = object : WebViewClient() {
        /** An address for another app is refused. When the page that was asked for leads there, nothing comes, and the wait for it ends. */
        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
            if (r.url.scheme == "http" || r.url.scheme == "https") return false
            if (r.isForMainFrame && asked != null && !came) loaded()
            return true
        }

        // Android calls this for the first address of a load only, not for the hops of a redirect.
        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
            if (r.isForMainFrame) asked = r.url
            if (!driving || !r.isForMainFrame) return null
            val host = r.url.host.orEmpty()
            if (!allowed(v, host)) { blockedNote = "$host is not on your list. Open it with browser_open to ask."; return deny() }
            if (!Browser.desk.take(this@BrowserTask, BrowserDesk.site(host))) { blockedNote = "another task is using $host. Open it with browser_open to wait for it."; return deny() }
            return null
        }

        override fun onPageStarted(v: WebView, url: String, f: Bitmap?) { missing = null; place = url; update { it.copy(url = url) } }
        override fun onPageCommitVisible(v: WebView, url: String) { update { it.drew() }; if (asked != null) pageThere?.complete(Unit) }
        override fun doUpdateVisitedHistory(v: WebView, url: String, again: Boolean) { if (asked != null) came = true }
        override fun onReceivedHttpError(v: WebView, r: WebResourceRequest, e: WebResourceResponse) { if (r.isForMainFrame) refused = e.statusCode }
        override fun onPageFinished(v: WebView, url: String) { if (refused > 0) missing = url to refused; refused = 0; place = url; update { it.copy(url = url, title = v.title.orEmpty()).drew() }; if (came || meant(url, asked)) loaded() }
        /** Every page in the app is drawn by one process, so each task hears of this. Without it the app went down too. The next open makes a new view. */
        override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
            if (web === v) { crashed = true; _page.value = null; snap = null; _still.value = null; update { it.emptied() } }
            gone.complete(Unit)
            drop(v)
            return true
        }
    }

    private fun deny() = WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream("Blocked by Caboose.".toByteArray()))

    /** A page that hangs holds up the pages of all tasks, so its process is ended. */
    private suspend fun js(w: WebView, code: String): String = withTimeoutOrNull(ANSWER_MS) {
        withContext(Dispatchers.Main) { suspendCancellableCoroutine { c -> w.evaluateJavascript(code) { if (c.isActive) c.resume(it ?: "null") } } }
    } ?: run {
        val ended = gone
        withContext(Dispatchers.Main) { if (web === w) w.webViewRenderProcess?.terminate() }
        // The end of the process is told to every task; until then the page is not known to be gone.
        withTimeoutOrNull(GONE_MS) { ended.await() }; throw RhException(CRASHED)
    }

    /** Draws the page small. Out of a window that is also what makes Chromium go on with its frames, which pages load and unfold by. */
    private suspend fun draw(): Bitmap? = withContext(Dispatchers.Main) {
        val w = web?.takeIf { it.width > 0 && it.height > 0 } ?: return@withContext null
        val k = STILL_PX.toFloat() / w.width
        Bitmap.createBitmap(STILL_PX, (w.height * k).toInt().coerceAtLeast(1), Bitmap.Config.RGB_565).also { b -> Canvas(b).let { it.drawColor(-1); it.scale(k, k); it.translate(-w.scrollX.toFloat(), -w.scrollY.toFloat()); w.draw(it) } }
    }

    private suspend fun frames() { while (true) { delay(FRAME_MS); if (_ui.value.mode == Mode.Running && withContext(Dispatchers.Main) { web?.isAttachedToWindow == false || room != null }) draw() } }

    // ---- waiting for the person ----

    /** What the notifications call this task: the part, which is cut last, and the chat. A temporary chat has no name outside of it. */
    private suspend fun name(): String = listOfNotNull(lane?.name?.takeIf { !temporary }, chat.takeIf { !temporary && it.isNotEmpty() }?.let { AppDb.get(home!!).dao().conversation(it)?.title }).joinToString(" · ").ifEmpty { "Caboose" }

    /** Of these chats a notice says only that Caboose needs the person: neither the chat, nor the site, nor what would be done. */
    private suspend fun hidden(ctx: Context) = temporary || Away.underLock(ctx, chat.ifEmpty { null })

    /** How long a question waits for somebody who is elsewhere. A run without a chat screen has less time itself. */
    private val patience get() = if (attended) Away.ASK_MS else Approvals.TIMEOUT_MS

    /** Waits for [until]. For as long as the person looks elsewhere [notice] calls them, and says how that ended when it did. */
    private suspend fun <R> called(notice: suspend () -> R, until: suspend () -> R): R = coroutineScope {
        lane?.rest()
        val end = CompletableDeferred<R>()
        val n = launch { if (attended) Browser.away(this@BrowserTask).collectLatest { if (it) end.complete(notice()) } else end.complete(notice()) }
        val w = launch { end.complete(until()) }
        try { end.await() } finally { n.cancel(); w.cancel() }
    }

    private suspend fun ask(ctx: Context, a: Approval): String {
        val d = CompletableDeferred<String>()
        pending = d
        update { it.ask(a) }
        val r = try {
            called({
                val ok = if (hidden(ctx)) BrowserNotice.quiet(ctx, this, patience) else Approvals.ask(ctx, name(), a.summary(), patience, tap = BrowserNotice.open(ctx, this), stop = BrowserNotice.stopOne(ctx, this))
                // Nobody could be told. The card in the chat can still be answered, when there is a chat.
                if (ok == Answer.Unseen && attended) { delay(patience); LATE } else when (ok) { Answer.Yes -> ONCE; Answer.No -> NO; Answer.Unseen -> UNSEEN; else -> LATE }
            }, { d.await() })
        } finally { pending = null; update { it.answered() } }
        // No answer is not the user's no, so the agent is told what happened.
        if (r == LATE || r == UNSEEN) { done("not asked"); throw RhException(if (r == LATE) Answer.Late.told else Answer.Unseen.told) }
        return r
    }

    /** Waits until the person hands the page back. */
    private suspend fun untilHandedBack(ctx: Context) {
        val back = called({ BrowserNotice.tell(ctx, this, if (hidden(ctx)) null else name(), _ui.value, patience); false }, { _ui.first { it.mode != Mode.Yours }; true })
        need()
        if (!back) throw RhException(_ui.value.turn?.let(HandOver::waiting) ?: HandOver.KEPT)
        // They may have signed in, paid or sent something there.
        changed = true
        web?.let { settle(it) }
        driving = true
    }

    /** Stops for something only the user can do, and comes back when they tap Continue. */
    private suspend fun yours(ctx: Context, t: YourTurn) {
        driving = false; _still.value = null
        update { it.need(t) }
        untilHandedBack(ctx)
    }

    // ---- waiting for other tasks ----

    /** Comes back when no other task is at work on the site of [host] and there is room for this one. True when it had to wait. */
    private suspend fun claim(host: String): Boolean {
        if (host.isBlank()) return false
        val site = BrowserDesk.site(host); var waited = false
        try { Browser.desk.claim(this, site) { w -> waited = true; lane?.rest(); update { it.queued(w) } } }
        catch (_: Stuck) { throw RhException("Another task is using $site and waits for this one. Go on without $site, or tell the user what is left.") }
        finally { update { it.admitted() } }
        if (stopped() || over) Browser.desk.leave(this)
        return waited
    }

    // ---- agent operations ----

    private fun need() {
        if (stopped()) throw RhException("The user stopped the browser. Do not use it again in this reply.")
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

    private fun step(verb: String, target: String): Int {
        update { it.copy(step = it.step + 1, trace = (it.trace + TraceStep(verb, target, "running")).takeLast(20)) }
        return _ui.value.trace.lastIndex
    }

    private fun done(state: String) = update { u -> u.copy(trace = u.trace.mapIndexed { i, s -> if (i == u.trace.lastIndex && s.state == "running") s.copy(state = state) else s }) }

    private class Lost : Exception()

    /**
     * Runs [block] and abandons it the moment the user taps Stop. A page that is lost is opened again, once, as long as nothing has been done
     * there that counts. The step itself is not repeated: its number was for the page that is gone.
     */
    private suspend fun guarded(ctx: Context, block: suspend () -> String): String = lock.withLock {
        need()
        try { attempt(ctx, block) } catch (_: Lost) {
            // The link of a mail works once.
            if (changed || reopened || mailed != null || !place.startsWith("http")) lost()
            reopened = true; step("Open", place.substringAfter("://").substringBefore('/'))
            try { AGAIN + attempt(ctx) { load(ctx, webView(ctx), place) } } catch (_: Lost) { lost() }
        }
    }

    private fun lost(): Nothing {
        unsure = unsure || changed
        done("failed"); throw RhException(if (changed) UNSURE else CRASHED)
    }

    private suspend fun attempt(ctx: Context, block: suspend () -> String): String {
        gone = CompletableDeferred()
        return coroutineScope {
            val j = async { if (_ui.value.mode == Mode.Yours) { untilHandedBack(ctx); snap = null }; block() }
            val ends = listOf(stopSignal, gone).map { it.invokeOnCompletion { j.cancel(CancellationException("stopped")) } }
            val f = launch { frames() }
            try { j.await() }
            catch (e: CancellationException) { if (stopped()) throw RhException("The user stopped the browser. Nothing more was done.") else if (gone.isCompleted) { done("failed"); throw Lost() } else throw e }
            catch (e: RhException) { done("failed"); throw e }
            finally { f.cancel(); ends.forEach { it.dispose() } }
        }
    }

    /** The open page, once this task may work on it. */
    private suspend fun open(): WebView {
        if (crashed) throw Lost()
        val w = web ?: throw RhException("No page is open. Use browser_open first.")
        claim(currentHost()); need(); driving = true
        return w
    }

    /** Opens [raw] directly in the panel for the person to drive, without agent site-list gates. */
    internal suspend fun openAsUser(ctx: Context, raw: String) {
        val url = BrowserUrl.check(raw)
        val u = url.toString()
        driving = false
        place = u
        update { it.copy(url = u, trace = listOf(TraceStep("Open", url.host.lowercase(), "done"))) }
        try {
            val w = webView(ctx, allowOver = true)
            withContext(Dispatchers.Main) { w.loadUrl(u) }
        } catch (e: RhException) {
            update { it.copy(mode = Mode.Stopped, trace = listOf(TraceStep("Open", url.host.lowercase(), e.message ?: "failed"))) }
        }
    }

    /** Opens [raw]. [mail]: the agent can look for a one-time code in the user's mail, so a code field is not at once the user's turn. */
    suspend fun open(ctx: Context, raw: String, mail: Boolean = false): String = guarded(ctx) {
        mailTool = mail
        val fromMail = raw.startsWith(MailSecrets.PREFIX)
        val url = BrowserUrl.check(MailLinks.resolve(raw, currentHost(), Prefs.get(ctx).value.autoMode) { host ->
            ask(ctx, Approval("OPEN A MAIL LINK", host, listOf("Open the link in your mail?"), "It goes to $host, which is not the site you are on.", null, false, "Open a link to $host?")) == ONCE
        })
        val store = BrowserStore.get(ctx)
        val host = url.host.lowercase()
        step("Open", host)
        if (!SiteList.allows(store.sites.value, host)) {
            val r = if (Prefs.get(ctx).value.autoMode && Unasked.now() == null) ONCE else ask(ctx, Approval("OPEN A SITE", host, listOf("Open $host in the browser?"), "Caboose reads the page and can use it. It asks again before it buys, sends, posts or deletes.", null, true))
            if (r == NO) { done("declined"); throw RhException("The user declined to open $host.") }
            if (r == ALWAYS) store.add(SiteList.host(host) ?: host) else oneShot.add(host)
        }
        claim(host)
        val w = webView(ctx)
        mailed = if (fromMail) url.toString() else null
        load(ctx, w, url.toString())
    }

    private suspend fun load(ctx: Context, w: WebView, url: String): String {
        blockedNote = null; place = url
        val signal = CompletableDeferred<Unit>().also { loadDone = it }
        withContext(Dispatchers.Main) { driving = true; snap = null; asked = null; came = false; refused = 0; missing = null; w.loadUrl(url) }
        withTimeoutOrNull(20_000) { signal.await() }
        val out = readNow(ctx, w, mailTool)
        done("done")
        return blockedNote?.let { "Blocked: $it\n" }.orEmpty() + out
    }

    /** Asks for a tool that the person wants to be asked about each time. [what] is the question. */
    internal suspend fun permit(ctx: Context, what: String) {
        guarded(ctx) {
            if (ask(ctx, Approval("NEEDS YOUR OK", hostOf(), listOf(what), "You chose to be asked about this each time.", null, false)) == NO) throw RhException("The user declined. Do not try to do this another way.")
            ""
        }
    }

    suspend fun read(ctx: Context, mail: Boolean = false): String = guarded(ctx) {
        mailTool = mail
        val w = open()
        step("Read page", _ui.value.url.substringAfter("://").substringBefore('/'))
        readNow(ctx, w, mail).also { done("done") }
    }

    private suspend fun look(w: WebView) = Snapshots.parse(js(w, PageJs.LIST)) ?: throw RhException("The page could not be read.")

    private suspend fun keep(s: Snapshot) { snap = s; _still.value = if (s.turn == null && s.els.none { it.secret }) draw() else null }

    /** Reads the page for the agent. A page with something only the user can do is handed to them first and read again after. */
    private suspend fun readNow(ctx: Context, w: WebView, mail: Boolean): String {
        var note = ""
        var gave = false
        while (true) {
            val s = look(w)
            val t = s.turn
            val host = s.url.substringAfter("://").substringBefore('/')
            // A redirect or a sign-in can lead to a site that another task is using. What it does there comes first, so the page is read after it.
            if (s.url.startsWith("http") && claim(host.substringBefore(':'))) continue
            when (handOver.meet(t, host, mail)) {
                Meet.Go -> { keep(s); return note + (if (t != null) HandOver.still(t) else "") + PageText.wrap(s.url, s.title, s.text, s.els, status = status(s.url)) }
                Meet.Mail -> { keep(s); return note + HandOver.MAIL + PageText.wrap(s.url, s.title, s.text, s.els, status = status(s.url)) }
                // Some checks let the browser through by themselves after a moment.
                Meet.Stop -> if (t == YourTurn.Captcha && !gave) { gave = true; val next = CompletableDeferred<Unit>().also { loadDone = it }; withTimeoutOrNull(CHECK_MS) { next.await() } } else {
                    yours(ctx, t!!)
                    handOver.done(t, host)
                    note = HandOver.after(t)
                }
            }
        }
    }

    private suspend fun described(w: WebView, i: Int): El? = Snapshots.parseEl(js(w, PageJs.describe(i)))

    suspend fun click(ctx: Context, index: Int, mail: Boolean = false): String = guarded(ctx) {
        mailTool = mail
        val w = open()
        val store = BrowserStore.get(ctx)
        val shown = snap?.els?.firstOrNull { it.i == index } ?: throw RhException("Read the page first, then use an element number from it.")
        var now = described(w, index)
        if (now == null || BrowserPolicy.fingerprint(now) != BrowserPolicy.fingerprint(shown)) throw RhException("The page changed. Read it again.")
        val label = PageText.line(now).substringAfter(": ")
        step("Click", label)
        // Judging takes a moment, so a press without a card looks at the element once more too.
        val free = (store.trusted(hostOf()) || Prefs.get(ctx).value.autoMode) && Unasked.now() == null
        val act = if (free) null else PageControl.act(ctx, now, hostOf(), _ui.value.title) { js(w, it) }
        if (act == null && described(w, index)?.let { BrowserPolicy.fingerprint(it) } != BrowserPolicy.fingerprint(now)) throw RhException("The page changed. Read it again.")
        if (act != null) {
            var tries = 0
            while (true) {
                val card = ApprovalWords.card(act, hostOf(), label, now!!.form, now.fields, now.formText)
                val r = ask(ctx, card)
                if (r == NO) { done("declined"); throw RhException("The user declined. Do not try to do this another way.") }
                if (r == ALWAYS) store.trust(hostOf())
                val again = described(w, index)
                if (again != null && BrowserPolicy.fingerprint(again) == BrowserPolicy.fingerprint(now!!) && again.fields == now.fields) break
                if (++tries >= 2 || again == null) { done("cancelled"); throw RhException("The page changed while waiting, so the approval was cancelled. Read it again.") }
                now = again
            }
        }
        js(w, PageJs.ring(index)); delay(RING_MS)
        val signal = CompletableDeferred<Unit>().also { loadDone = it }
        val there = CompletableDeferred<Unit>().also { pageThere = it }
        // Nobody has judged a press on a trusted site.
        if (act != null || free) changed = true
        asked = null; came = false
        if (js(w, PageJs.click(index)).contains("missing")) throw RhException("The page changed. Read it again.")
        if (withTimeoutOrNull(COME_MS) { there.await() } == null && asked != null) withTimeoutOrNull(LATE_MS) { there.await() }
        if (there.isCompleted) withTimeoutOrNull(REST_MS) { signal.await() }
        delay(REACT_MS)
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
        val w = open()
        val shown = snap?.els?.firstOrNull { it.i == index } ?: throw RhException("Read the page first, then use an element number from it.")
        val ok = { e: El -> if (resolve == null) BrowserPolicy.mayType(e) else BrowserPolicy.mayTypeCode(e) }
        if (!ok(shown)) throw RhException("That field is for the user. Passwords, codes and card details are never typed by Caboose. Ask the user to take over.")
        val now = described(w, index)
        if (now == null || BrowserPolicy.fingerprint(now) != BrowserPolicy.fingerprint(shown) || !ok(now)) throw RhException("The page changed. Read it again.")
        step("Type", if (resolve == null) "\"" + text.take(60) + "\" into " + PageText.line(now).substringAfter(": ") else "a code from your mail")
        js(w, PageJs.ring(index)); delay(RING_MS)
        if (resolve != null) changed = true
        val value = resolve?.invoke() ?: text
        if (js(w, PageJs.type(index, value)).contains("missing")) throw RhException("The page changed. Read it again.")
        done("done")
        if (resolve != null) handOver.done(YourTurn.Code, hostOf())
        if (resolve == null) "Typed ${value.length} characters into [$index]." else "Typed the code from the mail into [$index]. It was used once."
    }

    /** The address of the page for the answer, or blank. That of a link in a mail is a secret. */
    internal val from get() = place.takeIf { it.startsWith("http") && mailed == null }.orEmpty()

    /** The host of the page now open, or blank. */
    fun currentHost(): String = hostOf().substringBefore(':')

    private fun hostOf(): String = _ui.value.host

    companion object {
        const val ONCE = "once"
        const val ALWAYS = "always"
        const val NO = "no"
        private const val LATE = "late"
        private const val UNSEEN = "unseen"
        /**
         * Whether the end of the load of [url] is that of the page [asked] for. One that was cancelled for another ends too, and the old page
         * still stands then. Only what a server gets counts: a fragment or a last slash does not make it another address.
         */
        internal fun meant(url: String, asked: Uri?): Boolean {
            fun plain(u: String) = u.substringBefore('#').trimEnd('/')
            return asked == null || plain(url) == plain(asked.toString())
        }
        private const val CRASHED = "The page stopped working and was closed. It is not known whether the last step went through. Open it again with browser_open and look."
        private const val UNSURE = "The page stopped working and was closed, after something had been done there. It was not opened again by itself. It is not known whether the last step went through: look at the page with browser_open before you do anything again, and tell the user."
        private const val AGAIN = "The page stopped working and was opened again from its start. Nothing had been sent or changed. The last step was not done: do it again with the numbers of this page.\n"
        private const val ANSWER_MS = 30_000L
        private const val FRAME_MS = 250L
        /** The bound of the wait for the end of a process that was told to end. */
        private const val GONE_MS = 2_000L
        /** The bound of the wait for a check that lets the browser through by itself: it then loads the page it held back. */
        private const val CHECK_MS = 3_000L
        /** How long the ring shows on the element before it is used, so that somebody watching sees what is done. */
        private const val RING_MS = 400L
        /** A page goes on with its own script after it has loaded or was pressed, and nothing tells when that is done. */
        private const val REACT_MS = 500L
        /** The bounds of the wait after a press: for a page to come at all, for one that was asked for, and for the rest of its load once it is there. */
        private const val COME_MS = 4_000L
        private const val LATE_MS = 16_000L
        private const val REST_MS = 3_000L
        private const val STILL_PX = 240
        private val main by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    }
}
