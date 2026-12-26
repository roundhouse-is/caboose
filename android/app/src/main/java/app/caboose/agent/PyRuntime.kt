package app.caboose.agent

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import app.caboose.BuildConfig
import app.caboose.net.RhException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Python for code_run: Pyodide (CPython built for WebAssembly) in a hidden WebView that has no network and no files.
 *
 * The page is served by [WebViewClient.shouldInterceptRequest] from the pinned files only; every other request gets a 403, and the
 * page's CSP and the WebView's blockNetworkLoads close the paths an intercept cannot see (WebSocket). User code runs in the page's
 * own virtual file system, so it cannot reach the app's files. The only object the page can call is [Bridge], and the page takes
 * its reference and removes it before user code runs. A run that outlives its time limit destroys the WebView, which ends the script.
 */
class PyRuntime(private val appCtx: Context) {
    private val dir = File(appCtx.noBackupFilesDir, "pyodide-${PyPins.VERSION}")
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var session: Session? = null
    private var idle: Job? = null

    /** Milliseconds the last page took to become ready, and the last run took. For the timing notes and the debug log. */
    @Volatile var lastLoadMs = 0L
    @Volatile var lastRunMs = 0L
    @Volatile var blockedRequests = 0

    fun installed(): Boolean = PyPins.items.all { File(dir, it.name).let { f -> f.isFile && f.length() == it.size } }

    /** The script has [text] in a variable of that name. */
    suspend fun run(code: String, text: String? = null): String = mutex.withLock {
        idle?.cancel()
        if (!installed()) return NOT_INSTALLED
        var t0 = 0L
        // The script runs in the page and knows nothing of the coroutine that waits for it. A page that did not finish loading goes too.
        val (s, raw) = orEnd(::stop) {
            val s = session?.takeIf { !it.dead } ?: start()
            t0 = System.nanoTime()
            val done = CompletableDeferred<String>().also { s.result = it }
            withContext(Dispatchers.Main) { s.web.evaluateJavascript("__run(${CodeRun.jsLiteral(code)}, ${text?.let(CodeRun::jsLiteral)})", null) }
            s to withTimeoutOrNull(RUN_MS) { done.await() }
        }
        lastRunMs = (System.nanoTime() - t0) / 1_000_000
        if (raw == null) { stop(); return "Error: stopped, the script ran longer than ${RUN_MS / 1000} seconds." }
        if (s.dead) { stop(); return "Error: stopped, the script used too much memory." }
        log("run ${lastRunMs}ms")
        idle = scope.launch { delay(IDLE_MS); mutex.withLock { stop() } }
        return shape(raw)
    }

    private fun shape(raw: String): String {
        if (raw.length > MAX_JSON) return "Error: the output was too large."
        val j = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return "Error: the runtime sent an unreadable reply."
        val out = j.str("out"); val err = j.str("err")
        return if (j["ok"]?.jsonPrimitive?.boolean == true) CodeRun.shape(out, err, j.str("res"))
        else CodeRun.failed(out, err, j.str("msg").takeLast(1200))
    }

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()

    /** Ends the page and with it any script still running. Safe to call twice. */
    suspend fun stop() {
        val s = session ?: return
        session = null
        s.ready.cancel(); s.result?.cancel()
        withContext(Dispatchers.Main) { runCatching { s.web.stopLoading(); s.web.destroy() } }
    }

    // --- download ---------------------------------------------------------------------------------------------------------

    /** Runs only after a tap on a button that states the size, in Settings or on the card of [PyOffer], or in auto mode. A script never starts a download. */
    suspend fun install() = withContext(Dispatchers.IO) {
        dir.mkdirs()
        for (it in PyPins.items) {
            val f = File(dir, it.name)
            if (f.isFile && f.length() == it.size) continue
            val part = File(dir, it.name + ".part")
            try {
                val md = MessageDigest.getInstance("SHA-256")
                var n = 0L
                val c = URL(PyPins.BASE + it.name).openConnection() as HttpURLConnection
                c.connectTimeout = 15_000; c.readTimeout = 30_000; c.instanceFollowRedirects = true
                try {
                    if (c.responseCode != 200) throw RhException("Python download failed (${c.responseCode}).")
                    c.inputStream.use { ins -> part.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val r = ins.read(buf); if (r < 0) break
                            n += r
                            if (n > it.size) throw RhException("Python was not downloaded in one piece. Try again.")
                            md.update(buf, 0, r); o.write(buf, 0, r)
                        }
                    } }
                } finally { c.disconnect() }
                if (!PyPins.matches(it, n, PyPins.hex(md.digest()))) throw RhException("Python was not downloaded in one piece. Try again.")
                if (!part.renameTo(f)) throw RhException("Python could not be saved.")
            } catch (e: java.io.IOException) {
                if (e is RhException) throw e
                throw RhException("Python could not be downloaded. Check the connection and try again.")
            } finally { part.delete() }
        }
    }

    /** Deletes every downloaded version. A page that is already running keeps going until it idles out. */
    suspend fun remove() = withContext(Dispatchers.IO) {
        appCtx.noBackupFilesDir.listFiles { f -> f.name.startsWith("pyodide-") }?.forEach { it.deleteRecursively() }
    }

    // --- page -------------------------------------------------------------------------------------------------------------

    private class Session(val web: WebView) {
        val ready = CompletableDeferred<Unit>()
        @Volatile var result: CompletableDeferred<String>? = null
        @Volatile var dead = false
    }

    /** The one object the page can reach. Calls from a page that is no longer current are dropped. */
    private inner class Bridge(private val s: () -> Session?) {
        @JavascriptInterface fun ready() { s()?.ready?.complete(Unit) }
        @JavascriptInterface fun fail(msg: String) { s()?.ready?.completeExceptionally(RhException("Python could not start: ${msg.take(120)}")) }
        @JavascriptInterface fun done(json: String) { s()?.result?.complete(json) }
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private suspend fun start(): Session {
        val t0 = System.nanoTime()
        var holder: Session? = null
        val s = withContext(Dispatchers.Main) {
            val w = WebView(appCtx)
            val s = Session(w)
            holder = s
            w.settings.apply {
                javaScriptEnabled = true
                allowFileAccess = false; allowContentAccess = false
                domStorageEnabled = false
                blockNetworkLoads = true
                cacheMode = WebSettings.LOAD_NO_CACHE
                setSupportMultipleWindows(false)
                setGeolocationEnabled(false)
            }
            w.addJavascriptInterface(Bridge { holder }, "CabooseBridge")
            w.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse = serve(request)
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    s.dead = true
                    s.ready.completeExceptionally(RhException("Python stopped: the web engine closed."))
                    s.result?.complete("{\"ok\":false,\"msg\":\"The web engine closed.\"}")
                    return true
                }
            }
            // Set here, so that a stop during the load finds the page.
            session = s
            w.loadUrl(HOST + "index.html")
            s
        }
        val ok = withTimeoutOrNull(START_MS) { s.ready.await(); true }
        if (ok != true) { stop(); throw RhException("Python did not start in ${START_MS / 1000} seconds.") }
        lastLoadMs = (System.nanoTime() - t0) / 1_000_000
        log("ready ${lastLoadMs}ms")
        return s
    }

    private fun serve(r: WebResourceRequest): WebResourceResponse {
        val u = r.url
        val name = u.path.orEmpty().removePrefix("/")
        if (r.method == "GET" && u.scheme == "https" && u.host == HOST_NAME && u.query == null) {
            if (name == "index.html") return resp("text/html", PAGE.toByteArray())
            val item = PyPins.item(name)
            val f = File(dir, name)
            if (item != null && f.isFile) return WebResourceResponse(mime(name), null, 200, "OK", mapOf("Cache-Control" to "no-store"), f.inputStream())
        }
        blockedRequests++
        return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }

    private fun resp(mime: String, b: ByteArray) = WebResourceResponse(mime, "utf-8", 200, "OK", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(b))

    private fun mime(n: String) = when {
        n.endsWith(".wasm") -> "application/wasm"
        n.endsWith(".js") || n.endsWith(".mjs") -> "text/javascript"
        n.endsWith(".json") -> "application/json"
        else -> "application/octet-stream"
    }

    private fun log(s: String) { if (BuildConfig.DEBUG) Log.d("CabooseCode", "python $s") }

    companion object {
        /** The result of a Python call before the download. It tells the model what to do now and what to tell the user. */
        const val NOT_INSTALLED = "Error: Python is not installed on this phone. Use language js instead, or tell the user they can add Python in Settings under Python."
        const val RUN_MS = 5000L
        const val START_MS = 30_000L
        /** The runtime takes memory, so it is let go when no script has run for this long. */
        const val IDLE_MS = 90_000L
        const val MAX_JSON = 40_000
        private const val HOST_NAME = "pyodide.invalid"
        private const val HOST = "https://$HOST_NAME/"

        /**
         * The page. It keeps the bridge in a closure and deletes the global, drops the network APIs after Pyodide has loaded, keeps
         * 4001 characters of each stream (one past the cap, so the reply can say it was cut), trims tracebacks to the user's frames, and runs each script in a
         * fresh globals dict so one run cannot see another's names.
         */
        private val PAGE = """<!doctype html><meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self' 'unsafe-inline' 'wasm-unsafe-eval'; connect-src 'self'">
<script src="pyodide.js"></script>
<script>
(function () {
  var B = window.CabooseBridge; try { delete window.CabooseBridge; } catch (e) {} window.CabooseBridge = undefined;
  var CAP = ${CodeRun.MAX_OUT}, py = null;
  loadPyodide({ indexURL: "./", lockFileURL: "./pyodide-lock.json" }).then(function (p) {
    py = p;
    ["fetch", "XMLHttpRequest", "WebSocket", "EventSource", "RTCPeerConnection", "webkitRTCPeerConnection", "Worker", "SharedWorker"].forEach(function (k) {
      try { window[k] = undefined; } catch (e) {}
    });
    try { navigator.sendBeacon = undefined; } catch (e) {}
    B.ready();
  }).catch(function (e) { B.fail(String(e && e.message || e)); });
  window.__run = function (code, text) {
    var out = "", err = "";
    function trace(e) {
      var m = String(e && e.message || e), i = m.indexOf('File "<exec>"');
      return (i > 0 ? "Traceback (most recent call last):\n  " + m.slice(i) : m).slice(-1500);
    }
    function sink(which) {
      return { batched: function (s) {
        if (which === "o") out = (out + s + "\n").slice(0, CAP + 1); else err = (err + s + "\n").slice(0, CAP + 1);
      } };
    }
    py.setStdout(sink("o")); py.setStderr(sink("e"));
    var g = null;
    try {
      g = py.globals.get("dict")(); g.set("__name__", "__main__"); if (text !== null) g.set("text", text);
      var r = py.runPython(code, { globals: g });
      var res = (r === undefined || r === null) ? "" : String(r);
      if (r && r.destroy) r.destroy();
      B.done(JSON.stringify({ ok: true, out: out, err: err, res: res.slice(0, CAP + 1) }));
    } catch (e) {
      B.done(JSON.stringify({ ok: false, out: out, err: err, msg: trace(e) }));
    } finally { try { if (g) g.destroy(); } catch (e) {} }
  };
})();
</script>"""
    }
}

/** Runs [block]. When it is stopped or fails, [end] runs too, to its end. */
internal suspend fun <T> orEnd(end: suspend () -> Unit, block: suspend () -> T): T =
    try { block() } catch (e: Throwable) { withContext(NonCancellable) { end() }; throw e }
