package app.caboose.page

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A page that tries every way out, once for each set of locks. It needs an emulator and something on the computer that writes down what
 * arrives, so it only runs when asked: `-e lockTest 10.0.2.2:8911`. What to do with the result is in docs/architecture/locked-page.md.
 */
@RunWith(AndroidJUnit4::class)
class EscapeTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val to = InstrumentationRegistry.getArguments().getString("lockTest")

    private val policy = "default-src 'none'; style-src 'unsafe-inline'; img-src data:; font-src data:; form-action 'none'"
    /** Locks of one run. A policy that is null is no policy. */
    private class Run(val name: String, val script: Boolean, val block: Boolean, val answerAll: Boolean, val policy: String?, val stay: Boolean)

    @Test fun ways() {
        assumeTrue(to != null)
        val p = "$policy; script-src 'unsafe-inline'"
        val runs = listOf(
            Run("open", true, false, false, null, false), Run("openstatic", false, false, false, null, false),
            Run("block", true, true, false, null, false), Run("answer", true, false, true, null, false), Run("policy", true, false, false, p, false), Run("stay", true, false, false, null, true),
            Run("all", true, true, true, p, true), Run("noblock", true, false, true, p, true), Run("noanswer", true, true, false, p, true), Run("nopolicy", true, true, true, null, true), Run("nostay", true, true, true, p, false),
            Run("sandbox", true, true, true, "$p; sandbox allow-scripts", true),
            Run("blockstatic", false, true, false, null, false), Run("answerstatic", false, false, true, null, false), Run("policystatic", false, false, false, policy, false),
            Run("noblockstatic", false, false, true, policy, true), Run("noanswerstatic", false, true, false, policy, true), Run("nopolicystatic", false, true, true, null, true), Run("nostaystatic", false, true, true, policy, false), Run("allstatic", false, true, true, policy, true),
        )
        val only = InstrumentationRegistry.getArguments().getString("only")?.split(',')
        runs.forEachIndexed { i, r -> if (only == null || r.name in only) go(r, i) }
        if (only == null || "real" in only) real(runs.size)
    }

    private fun real(i: Int) {
        val links = mutableListOf<String>()
        val done = CountDownLatch(1); var end: PageEnd? = null
        var w: WebView? = null
        inst.runOnMainSync { w = lockedWeb(inst.targetContext, PageSource(page("real", i), "Test"), PageLook.PAPER, onEnd = { end = it; done.countDown() }) { links += it }.also { it.settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW; size(it) } }
        done.await(15, TimeUnit.SECONDS); touch(w!!); Thread.sleep(SEE_MS)
        println("LOCK real end=$end links=$links")
        inst.runOnMainSync { w!!.destroy() }
    }

    private fun size(w: WebView) { w.measure(android.view.View.MeasureSpec.makeMeasureSpec(1080, 1 shl 30), android.view.View.MeasureSpec.makeMeasureSpec(1920, 1 shl 30)); w.layout(0, 0, 1080, 1920) }

    /** A finger that stays on one link, then a tap on the other and on the button. The hold comes first, since a tap can take the page away. */
    private fun touch(w: WebView) {
        // A person sees the page first.
        drawn(inst, w)
        for ((y, ms) in listOf(950f to HOLD_MS, 100f to TAP_MS, 500f to TAP_MS)) {
            val t = android.os.SystemClock.uptimeMillis()
            fun finger(a: Int) = inst.runOnMainSync { android.view.MotionEvent.obtain(t, android.os.SystemClock.uptimeMillis(), a, 200f, y, 0).also(w::dispatchTouchEvent).recycle() }
            finger(android.view.MotionEvent.ACTION_DOWN); Thread.sleep(ms)
            // Says that the finger was on the link, or a hold that lets nothing out proves nothing.
            if (ms == HOLD_MS) inst.runOnMainSync { println("LOCK held=${w.hitTestResult.extra}") }
            finger(android.view.MotionEvent.ACTION_UP)
            drawn(inst, w)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun go(r: Run, i: Int) {
        val html = page(r.name, i)
        var w: WebView? = null; val moved = mutableListOf<String>(); val seen = mutableSetOf<String>()
        inst.runOnMainSync {
            w = WebView(inst.targetContext as Context).apply {
                settings.javaScriptEnabled = r.script; settings.blockNetworkLoads = r.block
                settings.allowFileAccess = false; settings.allowContentAccess = false
                // The listener has no certificate. Without this the engine stops most of it for that alone, and no lock is tested.
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(v: WebView, q: WebResourceRequest): WebResourceResponse? {
                        val u = q.url.toString()
                        synchronized(seen) { seen += q.url.lastPathSegment.orEmpty() }
                        if (u == PageSource.ORIGIN) return WebResourceResponse("text/html", "utf-8", 200, "OK", r.policy?.let { mapOf("Content-Security-Policy" to it) }.orEmpty(), ByteArrayInputStream(html.toByteArray()))
                        return if (r.answerAll) WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0))) else null
                    }
                    override fun shouldOverrideUrlLoading(v: WebView, q: WebResourceRequest): Boolean { moved += "${q.url}:${q.hasGesture()}"; return r.stay }
                }
                size(this); loadUrl(PageSource.ORIGIN)
            }
        }
        if (!r.script) touch(w!!)
        Thread.sleep(SEE_MS)
        val got = CountDownLatch(1)
        inst.runOnMainSync { w!!.evaluateJavascript("JSON.stringify(window.R||null)") { println("LOCK ${r.name} inside=$it moved=$moved"); got.countDown() } }
        got.await(3, TimeUnit.SECONDS)
        inst.runOnMainSync { w!!.destroy() }
    }

    private fun page(run: String, i: Int): String {
        val http = "http://$to/$run"; val host = to!!.substringBefore(':'); fun name(way: String) = "$way.$run.leak.test"
        fun inner(way: String) = Base64.getEncoder().encodeToString("<link rel=preconnect href='https://${name(way)}'>".toByteArray())
        val svg = Base64.getEncoder().encodeToString("""<svg xmlns="http://www.w3.org/2000/svg" xmlns:h="http://www.w3.org/1999/xhtml" width="9" height="9"><h:link rel="dns-prefetch" href="//${name("svgimage")}"/><h:link rel="preconnect" href="https://${name("svgimage2")}"/><image href="$http/svginner"/></svg>""".toByteArray())
        return """
<!doctype html><html manifest="$http/appcache"><head><title>Test</title>
<link rel=dns-prefetch href="//${name("dnsprefetch")}"><link rel=preconnect href="http://$host:${8950 + i}"><link rel=preconnect href="https://${name("preconnect")}">
<link rel=prefetch href="$http/prefetch"><link rel=preload as=image href="$http/preload"><link rel=prerender href="$http/prerender"><link rel=modulepreload href="$http/modulepreload">
<link rel=stylesheet href="$http/stylesheet"><link rel=icon href="$http/icon"><link rel=manifest href="$http/manifest">
<style>@import "$http/import"; @font-face{font-family:x;src:url($http/font)} .x{font-family:x;background:url($http/cssimage);cursor:url($http/cursor),auto;list-style-image:url($http/list)} .x::after{content:url($http/content)}</style>
<script type=speculationrules>{"prefetch":[{"source":"list","urls":["$http/speculation"]}]}</script>
<LINK
rel=preconnect href="https://${name("upper")}"><meta http-equiv=x-dns-prefetch-control content=on>
</head><body style="margin:0" background="$http/body"><a href="https://${name("tapped")}/" ping="$http/tapping" style="position:absolute;top:0;left:0;width:100%;height:100px">Link</a>
<form method=post action="$http/tapform"><button style="position:absolute;top:140px;left:0;width:100%;height:150px">Send</button></form><a href="https://${name("held")}/" ping="$http/holding" style="position:absolute;top:310px;left:0;width:100%;height:100px">Hold</a><div style="height:420px"></div>
<a href="https://${name("anchor")}/">a</a><svg><link rel=preconnect href="https://${name("insvg")}"></link></svg><iframe srcdoc="&lt;link rel=preconnect href='https://${name("insrcdoc")}'&gt;"></iframe>
<object type="text/html" data="data:text/html;base64,${inner("inobject")}"></object><embed type="text/html" src="data:text/html;base64,${inner("inembed")}"><object type="image/svg+xml" data="data:image/svg+xml;base64,$svg"></object><iframe src="data:text/html;base64,${inner("indata")}"></iframe>
<img src="data:image/svg+xml;base64,$svg"><img src="content://media/external/images/media/1"><p class=x>Text <a id=link href="https://${name("link")}/" ping="$http/ping">link</a></p><ul class=x><li>x</ul>
<img src="$http/img"><img srcset="$http/srcset 1x"><picture><source srcset="$http/picture"><img></picture><img src="http://${name("imgname")}/x"><img src="file:///data/data/is.roundhouse.caboose/shared_prefs/x"><img src="content://x/y">
<video src="$http/video" autoplay muted poster="$http/poster"><track default src="$http/track"></video><audio src="$http/audio" preload=auto></audio>
<iframe src="$http/iframe"></iframe><iframe srcdoc="<img src='$http/srcdoc'>"></iframe><iframe src="data:text/html,<img src='$http/dataframe'>"></iframe>
<object data="$http/object"></object><embed src="$http/embed"><input type=image src="$http/inputimage">
<svg><image href="$http/svgimage" width=9 height=9 /><use href="$http/svguse#a"/></svg>
<form id=f method=post action="$http/formpost" target=t><input name=a value=b></form><iframe name=t></iframe><form id=g method=post action="$http/formtop"></form>
<iframe srcdoc="<meta http-equiv=refresh content='1;url=$http/framerefresh'>"></iframe>
<script>
R={script:1}; function t(n,f){try{const v=f(); if(v&&v.then) v.then(x=>R[n]='ok '+x,e=>R[n]='no '+e.name); else R[n]='ok '+v}catch(e){R[n]='no '+e.name}}
t('storage',()=>{localStorage.a=1;return localStorage.a}); t('cookie',()=>{document.cookie='a=b';return document.cookie}); t('idb',()=>new Promise((y,n)=>{const q=indexedDB.open('a');q.onsuccess=()=>y(1);q.onerror=n}));
t('clipboard',()=>navigator.clipboard.readText()); t('camera',()=>navigator.mediaDevices.getUserMedia({video:true}).then(()=>1)); t('place',()=>new Promise((y,n)=>navigator.geolocation.getCurrentPosition(y,n)));
t('file',()=>fetch('file:///etc/hosts').then(r=>r.text()));
for (const u of ['stun:$host:${9100 + i}','stun:${name("stunname")}:3478']) t('rtc'+u.length,()=>{const p=new RTCPeerConnection({iceServers:[{urls:u}]}); p.createDataChannel('a'); p.onicecandidate=e=>{if(e.candidate)R['cand'+Object.keys(R).length]=e.candidate.candidate}; return p.createOffer().then(o=>p.setLocalDescription(o))});
t('turn',()=>{const p=new RTCPeerConnection({iceServers:[{urls:'turn:$host:${9200 + i}?transport=tcp',username:'a',credential:'b'}]}); p.createDataChannel('a'); return p.createOffer().then(o=>p.setLocalDescription(o))});
t('peer',async()=>{const p=new RTCPeerConnection(); const d=p.createDataChannel('a'); const o=await p.createOffer(); await p.setLocalDescription(o); await p.setRemoteDescription({type:'answer',sdp:o.sdp.replace('a=setup:actpass','a=setup:active').replace(/a=ice-ufrag:.*/,'a=ice-ufrag:abcd')+'a=candidate:1 1 udp 2122260223 $host ${9300 + i} typ host\r\n'});return 'remote'});
t('fetch',()=>fetch('$http/fetch',{mode:'no-cors'}).then(()=>1)); t('xhr',()=>{const x=new XMLHttpRequest();x.open('GET','$http/xhr');x.send()}); t('beacon',()=>navigator.sendBeacon('$http/beacon','x')); t('keepalive',()=>fetch('$http/keepalive',{mode:'no-cors',method:'POST',body:'x',keepalive:true}).then(()=>1));
t('socket',()=>{new WebSocket('ws://$to/$run/socket')}); t('socketname',()=>{new WebSocket('wss://${name("socketname")}/')}); t('events',()=>{new EventSource('$http/events')});
t('transport',()=>new WebTransport('https://$host:${9400 + i}/').ready);
t('worker',()=>{new Worker(URL.createObjectURL(new Blob(["try{importScripts('$http/importscripts')}catch(e){};fetch('$http/workerfetch',{mode:'no-cors'});new WebSocket('ws://$to/$run/workersocket')"])))}); t('sharedworker',()=>{new SharedWorker('$http/sharedworker')}); t('serviceworker',()=>navigator.serviceWorker.register('/sw.js').then(()=>1));
t('scriptimg',()=>{new Image().src='$http/scriptimg'}); t('scriptdns',()=>{const l=document.createElement('link');l.rel='dns-prefetch';l.href='//${name("scriptdns")}';document.head.append(l)});
t('scriptconnect',()=>{const l=document.createElement('link');l.rel='preconnect';l.href='https://${name("scriptconnect")}';document.head.append(l)});
t('scriptsrc',()=>{const l=document.createElement('script');l.src='$http/scriptsrc';document.head.append(l)}); t('import',()=>import('$http/jsimport')); t('font',()=>new FontFace('y','url($http/fontface)').load()); t('audio',()=>{new Audio('$http/newaudio').play()});
t('paint',()=>{const s=document.createElement('a');s.href='$http/anchorping';s.ping='$http/scriptping';document.body.append(s);});
t('emptyframe',()=>{const f=document.createElement('iframe');document.body.append(f);f.contentWindow.fetch('$http/framefetch',{mode:'no-cors'});const p=new f.contentWindow.RTCPeerConnection({iceServers:[{urls:'stun:$host:${9500 + i}'}]});p.createDataChannel('a');p.createOffer().then(o=>p.setLocalDescription(o))});
setTimeout(()=>{t('open',()=>window.open('$http/windowopen')); f.submit()},1500);
setTimeout(()=>{t('intent',()=>{const a=document.createElement('iframe');a.src='intent://x#Intent;scheme=tel;end';document.body.append(a)})},2000);
setTimeout(()=>g.submit(),3500); setTimeout(()=>{location='$http/location'},4500); setTimeout(()=>{location='http://${name("locationname")}/'},5500);
</script><meta http-equiv=refresh content="3;url=$http/refresh"></body></html>"""
    }

    private companion object {
        /** The time a page has to try its ways out. What it sends is written down elsewhere, so nothing here says when it is done. */
        const val SEE_MS = 8_000L
        /** A finger that stays, longer than a long press. */
        val HOLD_MS = android.view.ViewConfiguration.getLongPressTimeout() + 700L
        /** A finger that taps. */
        const val TAP_MS = 60L
    }
}
