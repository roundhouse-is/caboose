package app.caboose.page

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.ProfileStore
import app.caboose.agent.BrowserOutcome
import app.caboose.agent.PageReading
import app.caboose.agent.SearchKind
import app.caboose.agent.Web
import app.caboose.browser.AndroidProfileJar
import app.caboose.browser.BrowserTask
import app.caboose.browser.JarHandle
import app.caboose.browser.PageBrowser
import app.caboose.browser.PrivateJar
import app.caboose.browser.ProfileJar
import app.caboose.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Needs a device: the WebView that draws the page and its separate profile are the phone's own. */
@RunWith(AndroidJUnit4::class)
class PageBrowserTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val server = MockWebServer()
    private val words = "The ferry to the island runs again from Monday. It carries forty people and their bikes, and the crossing takes twelve minutes. " +
        "The old boat went to the museum in spring, where visitors can walk on its deck alongside the crew and the ticket collector who has worked the route since the bridge was repaired."

    @Before fun up() {
        server.start()
        PageBrowser.attach(ctx)
    }

    @After fun down() { server.shutdown() }

    private fun page(script: String) = "<html><head><title>Drawn</title></head><body><div id='out'></div><script>$script</script></body></html>"

    private fun outcomeWords(o: BrowserOutcome): Web.Page? = (o as? BrowserOutcome.Words)?.page

    /** Main thread, without swallowing an error of the profile list. */
    private fun profileNames(): List<String> {
        val out = mutableListOf<String>()
        inst.runOnMainSync { out += ProfileStore.getInstance().allProfileNames }
        return out
    }

    private fun clearPrivateProfiles() {
        inst.runOnMainSync {
            val store = ProfileStore.getInstance()
            store.allProfileNames.filter { it.startsWith("private-page-") }.forEach { runCatching { store.deleteProfile(it) } }
        }
    }

    private class ReadingHost(private val onBrowser: suspend (String) -> BrowserOutcome) : PageReading.Host {
        override val settings = Settings()
        var freeCalls = 0
        override suspend fun look(model: String, system: String, user: String, jpeg: ByteArray): String = ""
        override suspend fun image(url: String): ByteArray? = null
        override suspend fun phone(url: String): Web.Page = Web.Page(url, "", "", emptyList(), false)
        override suspend fun browser(url: String): BrowserOutcome = onBrowser(url)
        override suspend fun freeRead(kind: SearchKind, url: String): String? { freeCalls++; return "Words from Parallel." }
        override fun isPublic(url: String): Boolean = true
        override suspend fun article(url: String, title: String, text: String): Boolean = false
    }

    @Test fun readsAPageDrawnByScriptFromABackgroundDispatcher() {
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8")
            .setBody(page("document.getElementById('out').textContent = '$words';")))
        val url = server.url("/drawn").toString()
        val p = outcomeWords(runBlocking(Dispatchers.Default) { PageBrowser.read(url) })
        assertNotNull("a background thread still runs the own browser", p)
        assertTrue(p!!.text, "ferry to the island" in p.text && "forty people" in p.text)
    }

    @Test fun theInAppBrowserCookieIsNotSentToThePageBrowser() {
        val url = server.url("/cookies").toString()
        CookieManager.getInstance().setCookie(url, "inapp=secret")
        CookieManager.getInstance().flush()
        val script = "var c=document.cookie; document.getElementById('out').textContent = (c ? 'cookie was ' + c : 'no cookie') + ' $words';"
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(page(script)))
        val p = outcomeWords(runBlocking(Dispatchers.Default) { PageBrowser.read(url) })
        assertNotNull("the page is read", p)
        assertTrue(p!!.text, "no cookie" in p.text)
        assertFalse("the in-app browser cookie is not sent", "inapp=secret" in p.text)
    }

    @Test fun aShortDrawnPageIsWordsAndNoReaderIsCalled() = runBlocking {
        val short = "Open Mon to Fri, 9 to 17. Closed on holidays."
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8")
            .setBody(page("document.getElementById('out').textContent = '$short';")))
        val url = server.url("/short").toString()
        val h = ReadingHost { PageBrowser.read(it) }
        val e = runBlocking(Dispatchers.Default) { runCatching { PageReading.read(url, h) }.exceptionOrNull() }
        assertTrue("drawn words stop the chain: $e", e is app.caboose.agent.PageUnread)
        assertEquals("no reader is called after a short drawn page", 0, h.freeCalls)
    }

    @Test fun aDrawnSignInPageStopsTheChainAndNoReaderIsCalled() = runBlocking {
        val script = "document.getElementById('out').innerHTML = \"<form><input type='password'><p>Email</p><p>Password</p><button>Log in</button></form>\";"
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(page(script)))
        val url = server.url("/login").toString()
        val h = ReadingHost { PageBrowser.read(it) }
        val e = runBlocking(Dispatchers.Default) { runCatching { PageReading.read(url, h) }.exceptionOrNull() }
        assertTrue("a drawn sign-in page stops the chain: $e", e is app.caboose.agent.PageUnread)
        assertEquals("no reader is called after a drawn sign-in page", 0, h.freeCalls)
        assertEquals(app.caboose.agent.PageUnread.SIGN_IN, e!!.message)
    }

    @Test fun theSecondReadSeesNoCookieOrLocalStorageOfTheFirst() {
        val url = server.url("/storage").toString()
        val first = "document.cookie = 'pagecookie=secret; path=/'; localStorage.setItem('k', 'secret'); document.getElementById('out').textContent = 'Stored and drawn words.';"
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(page(first)))
        val one = outcomeWords(runBlocking(Dispatchers.Default) { PageBrowser.read(url) })
        assertNotNull("the first page is read", one)
        val second = "var c = document.cookie; var s = localStorage.getItem('k') || 'empty'; document.getElementById('out').textContent = 'Cookie ' + (c || 'none') + ' Storage ' + s + ' words';"
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(page(second)))
        val two = outcomeWords(runBlocking(Dispatchers.Default) { PageBrowser.read(url) })
        assertNotNull("the second page is read", two)
        assertTrue(two!!.text, "Cookie none" in two.text && "Storage empty" in two.text)
        assertFalse("no cookie or storage of the first read is left", "secret" in two.text)
    }

    @Test fun tenReadsLeaveAtMostTwoFixedProfiles() {
        clearPrivateProfiles()
        repeat(10) { i ->
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8")
                .setBody(page("document.getElementById('out').textContent = 'page $i words';")))
        }
        val url = server.url("/many").toString()
        repeat(10) { i ->
            val p = outcomeWords(runBlocking(Dispatchers.Default) { PageBrowser.read(url) })
            assertNotNull("read $i", p)
        }
        val left = profileNames().filter { it.startsWith("private-page-") }
        assertTrue("ten reads leave at most two profiles: $left", left.size <= 2)
        assertTrue("the profiles have fixed names: $left", left.all { it == "private-page-1" || it == "private-page-2" })
    }

    @Test fun aCancelledReadLeavesAtMostTwoFixedProfiles() {
        val started = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                started.countDown()
                return MockResponse().setHeader("Content-Type", "text/html").setBody("<script>for(;;){}</script>")
            }
        }
        val url = server.url("/slow").toString()
        runBlocking(Dispatchers.Default) {
            val job = launch(Dispatchers.Default) { runCatching { PageBrowser.read(url) } }
            assertTrue("the page was asked for", started.await(10, TimeUnit.SECONDS))
            job.cancelAndJoin()
        }
        val left = profileNames().filter { it.startsWith("private-page-") }
        assertTrue("the fixed profiles stay at most two: $left", left.size <= 2 && left.all { it == "private-page-1" || it == "private-page-2" })
    }

    @Test fun aStalledLoadStopsTheChainAndNoReaderIsCalled() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val url = server.url("/stall").toString()
        val h = ReadingHost { PageBrowser.read(it) }
        val e = runBlocking(Dispatchers.Default) { runCatching { PageReading.read(url, h) }.exceptionOrNull() }
        assertTrue("a stalled browser stops the chain: $e", e is app.caboose.agent.PageUnread)
        assertEquals("no reader is called after a browser stall", 0, h.freeCalls)
        assertEquals(app.caboose.agent.PageUnread.NO_BROWSER, e!!.message)
    }

    @Test fun aGoneWebProcessEndsTheReadAsDidNotRun() {
        val o = runBlocking(Dispatchers.Default) { PageBrowser.read("chrome://crash") }
        assertEquals(BrowserOutcome.DidNotRun, o)
    }

    @Test fun aPageThatLoadsThenHangsIsDidNotRunAndNoReaderIsCalled() = runBlocking {
        val script = "setTimeout(function(){for(;;){}}, 50);"
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(page(script)))
        val url = server.url("/hang").toString()
        val h = ReadingHost { PageBrowser.read(it) }
        val e = runBlocking(Dispatchers.Default) { runCatching { PageReading.read(url, h) }.exceptionOrNull() }
        assertTrue("a hung look is did not run: $e", e is app.caboose.agent.PageUnread)
        assertEquals("no reader is called after a hung look", 0, h.freeCalls)
        assertEquals(app.caboose.agent.PageUnread.NO_BROWSER, e!!.message)
    }

    @Test fun anEmptyPageThatLoadedAndStoodIsNothing() {
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody("<html><head><title>Empty</title></head><body></body></html>"))
        val start = System.nanoTime()
        val o = runBlocking(Dispatchers.Default) { PageBrowser.read(server.url("/empty").toString()) }
        val ms = (System.nanoTime() - start) / 1_000_000
        assertEquals("a page that loaded and stood empty is nothing", BrowserOutcome.Nothing, o)
        assertTrue("it waited the full ten seconds: $ms ms", ms >= 9_500)
        assertTrue("it stopped after the ten seconds: $ms ms", ms < 20_000)
    }

    @Test fun aRefusalStatusIsNothing() {
        server.enqueue(MockResponse().setResponseCode(403).setHeader("Content-Type", "text/html; charset=utf-8")
            .setBody(page("document.getElementById('out').textContent = '$words';")))
        val o = runBlocking(Dispatchers.Default) { PageBrowser.read(server.url("/refused").toString()) }
        assertEquals("a refusal status is nothing", BrowserOutcome.Nothing, o)
    }

    @Test fun aNoContentLoadIsNothing() {
        server.enqueue(MockResponse().setResponseCode(204))
        val start = System.nanoTime()
        val o = runBlocking(Dispatchers.Default) { PageBrowser.read(server.url("/empty204").toString()) }
        val ms = (System.nanoTime() - start) / 1_000_000
        assertEquals("a 204 is a file that is no page", BrowserOutcome.Nothing, o)
        assertTrue("a 204 is a definite answer at once: $ms ms", ms < 5_000)
    }

    @Test fun aDownloadIsNothing() {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/octet-stream")
            .setHeader("Content-Disposition", "attachment; filename=\"file.bin\"").setBody("not a page"))
        val start = System.nanoTime()
        val o = runBlocking(Dispatchers.Default) { PageBrowser.read(server.url("/file.bin").toString()) }
        val ms = (System.nanoTime() - start) / 1_000_000
        assertEquals("a download is a file that is no page", BrowserOutcome.Nothing, o)
        assertTrue("a download is a definite answer at once: $ms ms", ms < 5_000)
    }

    @Test fun aPageWithWordsThatStartsADownloadKeepsItsWords() {
        val short = "Ferry runs on Monday."
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/page" -> MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(
                    "<html><head><title>Start</title></head><body><div id='out'>$short</div>" +
                        "<script>setTimeout(function(){ location.href='/file.bin'; }, 1000);</script></body></html>")
                "/file.bin" -> MockResponse().setHeader("Content-Type", "application/octet-stream")
                    .setHeader("Content-Disposition", "attachment; filename=\"file.bin\"").setBody("not a page")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val p = outcomeWords(runBlocking(Dispatchers.Default) { PageBrowser.read(server.url("/page").toString()) })
        assertNotNull("a page with words that starts a download keeps its words", p)
        assertTrue("its words: ${p!!.text.take(80)}", "Ferry runs on Monday" in p.text)
    }

    @Test fun anEmptyPageThatStartsADownloadIsDidNotRun() {
        val script = "setTimeout(function(){ location.href='/file.bin'; }, 1000);"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/page" -> MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(page(script))
                "/file.bin" -> MockResponse().setHeader("Content-Type", "application/octet-stream")
                    .setHeader("Content-Disposition", "attachment; filename=\"file.bin\"").setBody("not a page")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val start = System.nanoTime()
        val o = runBlocking(Dispatchers.Default) { PageBrowser.read(server.url("/page").toString()) }
        val ms = (System.nanoTime() - start) / 1_000_000
        assertEquals("an empty page that starts a download is did not run", BrowserOutcome.DidNotRun, o)
        assertTrue("it waited the full ten seconds: $ms ms", ms >= 9_500)
        assertTrue("it stopped after the ten seconds: $ms ms", ms < 20_000)
    }

    @Test fun aConnectionRefusedIsNothing() {
        val port = java.net.ServerSocket(0).use { it.localPort }
        val o = runBlocking(Dispatchers.Default) { PageBrowser.read("http://127.0.0.1:$port/refused") }
        assertEquals("connection refused is nothing", BrowserOutcome.Nothing, o)
    }

    @Test fun aPageThatLoadsLateIsDidNotRunAndNoReaderIsCalled() = runBlocking {
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8")
            .setBody("<html><head><title>Late</title></head><body></body></html>").setBodyDelay(7500, TimeUnit.MILLISECONDS))
        val url = server.url("/late").toString()
        val h = ReadingHost { PageBrowser.read(it) }
        val e = runBlocking(Dispatchers.Default) { runCatching { PageReading.read(url, h) }.exceptionOrNull() }
        assertTrue("a late page is did not run: $e", e is app.caboose.agent.PageUnread)
        assertEquals("no reader is called after a late page", 0, h.freeCalls)
        assertEquals(app.caboose.agent.PageUnread.NO_BROWSER, e!!.message)
    }

    @Test fun aLostConnectionIsDidNotRunAndNoReaderIsCalled() = runBlocking {
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8")
            .setBody(page("document.getElementById('out').textContent = '$words';"))
            .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        val url = server.url("/lost").toString()
        val h = ReadingHost { PageBrowser.read(it) }
        val e = runBlocking(Dispatchers.Default) { runCatching { PageReading.read(url, h) }.exceptionOrNull() }
        assertTrue("a lost connection is did not run: $e", e is app.caboose.agent.PageUnread)
        assertEquals("no reader is called after a lost connection", 0, h.freeCalls)
        assertEquals(app.caboose.agent.PageUnread.NO_BROWSER, e!!.message)
    }

    @Test fun anEmptyPageThatMovesToOneWithWordsIsRead() {
        val script = "setTimeout(function(){ location.href='/real'; }, 1000);"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/start" -> MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(page(script))
                "/real" -> MockResponse().setHeader("Content-Type", "text/html; charset=utf-8")
                    .setBody("<html><head><title>Real</title></head><body><p>$words</p></body></html>")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val p = outcomeWords(runBlocking(Dispatchers.Default) { PageBrowser.read(server.url("/start").toString()) })
        assertNotNull("an empty page that moved to words is read", p)
        assertTrue("the words of the page it moved to: ${p!!.text.take(80)}", "ferry to the island" in p.text)
    }

    @Test fun aPageShowingOneMomentThatMovesToOneWithWordsIsRead() {
        val script = "setTimeout(function(){ location.href='/real'; }, 1000);"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/start" -> MockResponse().setHeader("Content-Type", "text/html; charset=utf-8")
                    .setBody("<html><head><title>Start</title></head><body><p>One moment</p><script>$script</script></body></html>")
                "/real" -> MockResponse().setHeader("Content-Type", "text/html; charset=utf-8")
                    .setBody("<html><head><title>Real</title></head><body><p>$words</p></body></html>")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val p = outcomeWords(runBlocking(Dispatchers.Default) { PageBrowser.read(server.url("/start").toString()) })
        assertNotNull("a page that showed One moment and moved to words is read", p)
        assertTrue("the words of the page it moved to: ${p!!.text.take(80)}", "ferry to the island" in p.text)
    }

    @Test fun aPageThatSetsHashAfterItsLoadIsRead() {
        val script = "document.getElementById('out').textContent='$words'; setTimeout(function(){ location.hash='#part'; }, 500);"
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(page(script)))
        val p = outcomeWords(runBlocking(Dispatchers.Default) { PageBrowser.read(server.url("/hash").toString()) })
        assertNotNull("a page that set its hash after load is read", p)
        assertTrue("its words: ${p!!.text.take(80)}", "ferry to the island" in p.text)
    }

    @Test fun anEmptyPageThatMovesToARefusalIsDidNotRunAndNoReaderIsCalled() = runBlocking {
        val script = "setTimeout(function(){ location.href='/forbidden'; }, 200);"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/start" -> MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(page(script))
                "/forbidden" -> MockResponse().setResponseCode(403).setHeader("Content-Type", "text/html; charset=utf-8")
                    .setBody("<html><head><title>Forbidden</title></head><body><p>No entry</p></body></html>")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val url = server.url("/start").toString()
        val h = ReadingHost { PageBrowser.read(it) }
        val e = runBlocking(Dispatchers.Default) { runCatching { PageReading.read(url, h) }.exceptionOrNull() }
        assertTrue("an empty page that moved to a refusal is did not run: $e", e is app.caboose.agent.PageUnread)
        assertEquals("no reader is called after an empty page moved to a refusal", 0, h.freeCalls)
        assertEquals(app.caboose.agent.PageUnread.NO_BROWSER, e!!.message)
    }

    @Test fun aShellWithASearchBoxWhoseWordsComeAtSixSecondsIsReadAsWords() {
        val script = "setTimeout(function(){ document.getElementById('out').textContent='$words'; }, 6000);"
        val html = "<html><head><title>Search</title></head><body><form><input name='q' type='search'><input type='submit' value='Search'></form><div id='out'></div><script>$script</script></body></html>"
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(html))
        val start = System.nanoTime()
        val p = outcomeWords(runBlocking(Dispatchers.Default) { PageBrowser.read(server.url("/shell").toString()) })
        val ms = (System.nanoTime() - start) / 1_000_000
        assertNotNull("a shell with a search box still waits for its words", p)
        assertTrue("the words, not only the search box: ${p!!.text.take(80)}", "ferry to the island" in p.text)
        assertTrue("it waited for the words: $ms ms", ms >= 5_500)
    }

    @Test fun aPageThatMovesOnAfterShownIsDidNotRunAndNoReaderIsCalled() = runBlocking {
        val script = "setTimeout(function(){ location.href='http://127.0.0.1:1/failed'; }, 500);"
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(page(script)))
        val url = server.url("/move").toString()
        val h = ReadingHost { PageBrowser.read(it) }
        val e = runBlocking(Dispatchers.Default) { runCatching { PageReading.read(url, h) }.exceptionOrNull() }
        assertTrue("a page that moved on is did not run: $e", e is app.caboose.agent.PageUnread)
        assertEquals("no reader is called after a page moved on", 0, h.freeCalls)
        assertEquals(app.caboose.agent.PageUnread.NO_BROWSER, e!!.message)
    }

    @Test fun looksBeforeTheLoadEndsDoNotCountAsStill() {
        val loading = "Loading ".repeat(40)
        val script = "var out=document.getElementById('out'); out.textContent='$loading'; setTimeout(function(){ out.textContent='$words'; }, 4000);"
        val html = "<html><head><title>Loading</title></head><body><div id='out'></div><img src='/slow.png'><script>$script</script></body></html>"
        val png = android.util.Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=", android.util.Base64.DEFAULT)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/page" -> MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(html)
                else -> MockResponse().setHeader("Content-Type", "image/png").setBody(okio.Buffer().write(png))
                    .setBodyDelay(3000, TimeUnit.MILLISECONDS)
            }
        }
        val p = outcomeWords(runBlocking(Dispatchers.Default) { PageBrowser.read(server.url("/page").toString()) })
        assertNotNull("the drawn words are read", p)
        assertTrue("the words, not Loading: ${p!!.text.take(80)}", "ferry to the island" in p.text && "Loading" !in p.text)
    }

    @Test fun theRecordStaysWhenWorkersAndCachesWereNotSurelyCleared() {
        val prefs = ctx.getSharedPreferences("browser_sites", Context.MODE_PRIVATE)
        prefs.edit().remove("private_active").commit()
        val oldOverride = PrivateJar.fullClearOverride
        try {
            PrivateJar.fullClearOverride = false
            val script = "Promise.all=function(){return new Promise(function(){});}; document.getElementById('out').textContent='$words';"
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(page(script)))
            val p = outcomeWords(runBlocking(Dispatchers.Default) { PageBrowser.read(server.url("/not-sure").toString()) })
            assertNotNull("the page is read", p)
            assertTrue("the record stays when workers and caches were not surely cleared", PrivateJar.hasPending(ctx))
        } finally {
            PrivateJar.fullClearOverride = oldOverride
            prefs.edit().remove("private_active").commit()
        }
    }

    @Test fun aPrivateClearThatTakesTooLongClearsCookiesFirstAndSaysWhy() = runBlocking {
        val oldBackend = PrivateJar.backend
        val oldOverride = PrivateJar.fullClearOverride
        val oldDelete = AndroidProfileJar.deleteBrowsingData
        val name = "private-slow-clear"
        val profile = withContext(Dispatchers.Main) { ProfileStore.getInstance().getOrCreateProfile(name) }
        try {
            PrivateJar.backend = AndroidProfileJar
            PrivateJar.fullClearOverride = true
            profile.cookieManager.setCookie("https://example.org/", "secret=1")
            profile.cookieManager.flush()
            AndroidProfileJar.deleteBrowsingData = { awaitCancellation() }
            val e = withContext(Dispatchers.Main) { runCatching { PrivateJar.backend.open(name) }.exceptionOrNull() }
            assertTrue("a plain reason, not a silent end: $e", e is app.caboose.net.RhException && e.message == "The private browser could not be cleared.")
            assertNull("cookies were cleared first", profile.cookieManager.getCookie("https://example.org/"))
        } finally {
            AndroidProfileJar.deleteBrowsingData = oldDelete
            PrivateJar.fullClearOverride = oldOverride
            PrivateJar.backend = oldBackend
            withContext(Dispatchers.Main) { runCatching { ProfileStore.getInstance().deleteProfile(name) } }
        }
    }

    @Test fun aPrivateReplyWokenAfterItsPageClosedLoadsAgain() = runBlocking {
        val oldBackend = PrivateJar.backend
        val fake = object : ProfileJar {
            override fun supported(): Boolean = true
            override suspend fun open(name: String): JarHandle = object : JarHandle {
                override val name = name
                override fun attach(w: WebView) {}
                override suspend fun clear(w: WebView) {}
            }
            override fun delete(name: String): Boolean = true
            override fun names(): List<String> = emptyList()
        }
        val job = Job()
        try {
            PrivateJar.backend = fake
            val url = server.url("/wake").toString()
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8")
                .setBody(page("document.getElementById('out').textContent = '$words';")))
            val task = app.caboose.browser.Browser.begin(job, chat = "c-wake", privateTask = true)
            task.openAsUser(ctx, url)
            assertNotNull("the private page opened", task.page.value)
            task.rest()
            app.caboose.browser.Browser.tidy(task)
            withContext(Dispatchers.Main) { }
            assertNull("the closed page is gone", task.page.value)
            val again = app.caboose.browser.Browser.begin(job, chat = "c-wake", privateTask = true)
            assertTrue("the same task goes on", again === task)
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8")
                .setBody(page("document.getElementById('out').textContent = '$words';")))
            task.openAsUser(ctx, url)
            assertNotNull("the woken reply opens its page again", task.page.value)
        } finally {
            job.complete()
            withContext(Dispatchers.Main) { }
            PrivateJar.backend = oldBackend
            ctx.getSharedPreferences("browser_sites", Context.MODE_PRIVATE).edit().remove("private_active").commit()
        }
    }

    @Test fun aPageThatShowedWordsThenMovedToAFailedAddressIsDidNotRun() {
        val short = "Ferry runs on Monday."
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/start" -> MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(
                    "<html><head><title>Start</title></head><body><div id='out'>$short</div><img src='/hang.png'>" +
                        "<script>setTimeout(function(){ location.href='http://127.0.0.1:1/failed'; }, 2500);</script></body></html>")
                else -> MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
            }
        }
        val o = runBlocking(Dispatchers.Default) { PageBrowser.read(server.url("/start").toString()) }
        assertEquals("words seen before a failed move are did not run", BrowserOutcome.DidNotRun, o)
    }

    @Test fun aSignInPageWithoutWordsThenMovedToAFailedAddressIsDidNotRun() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/start" -> MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(
                    "<html><body><form><input type='password'></form><img src='/hang.png'>" +
                        "<script>setTimeout(function(){ location.href='http://127.0.0.1:1/failed'; }, 2500);</script></body></html>")
                else -> MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
            }
        }
        val url = server.url("/start").toString(); val host = ReadingHost { PageBrowser.read(it) }
        val fault = runBlocking(Dispatchers.Default) { runCatching { PageReading.read(url, host) } }.exceptionOrNull()
        assertNotNull("the read stops with why", fault)
        assertEquals("the address goes to no reader", 0, host.freeCalls)
    }

    private fun html(body: String) = MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody("<html><head><title>T</title></head><body>$body</body></html>")

    /** Presses the link on /start, which leads to [next], and gives what the agent reads then. Null when that took longer than [bound]. */
    private fun pressed(bound: Long, next: MockResponse, link: String = "<a href='/next'>Next page</a>"): String? {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/start" -> html("<p>First page words.</p>$link")
                "/next" -> next
                "/hang.png" -> MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
                "/moved" -> MockResponse().setResponseCode(302).setHeader("Location", "/there")
                "/there" -> html("<p>The moved page has the answer.</p>").setHeadersDelay(6, TimeUnit.SECONDS)
                "/dropped" -> html("<p>The dropped page.</p>").setHeadersDelay(6, TimeUnit.SECONDS)
                else -> MockResponse().setResponseCode(404)
            }
        }
        val store = app.caboose.browser.BrowserStore.get(ctx); val host = server.hostName; val job = Job()
        store.add(host); store.trust(host)
        try {
            return runBlocking(Dispatchers.Default) {
                val task = app.caboose.browser.Browser.begin(job, chat = "c-late")
                val first = task.open(ctx, server.url("/start").toString())
                assertTrue(first, "First page words." in first)
                withTimeoutOrNull(bound) { task.click(ctx, 0) }
            }
        } finally { job.complete(); store.untrust(host); store.remove(host) }
    }

    @Test fun aPressWaitsForAPageThatComesLate() {
        val said = pressed(30_000, html("<p>The second page has the answer.</p>").setHeadersDelay(6, TimeUnit.SECONDS)).orEmpty()
        assertTrue(said, "The second page has the answer." in said)
    }

    /** The script asks for one page and the link for another, so the first is cancelled, which ends its load while the old page still stands. */
    @Test fun aPressThatAsksForTwoPagesWaitsForTheOneThatComes() {
        val said = pressed(30_000, html("<p>The second page has the answer.</p>").setHeadersDelay(6, TimeUnit.SECONDS),
            "<a href='/next' onclick=\"location.href='/dropped'\">Next page</a>").orEmpty()
        assertTrue(said, "The second page has the answer." in said)
    }

    @Test fun aPressThatIsSentOnWaitsForWhereItEnds() {
        val said = pressed(30_000, html(""), "<a href='/moved#part'>Next page</a>").orEmpty()
        assertTrue(said, "The moved page has the answer." in said)
    }

    /** The server has nothing to show, so the old page is the answer, and it does not take the 20 seconds that a page may take to come. */
    @Test fun aPressWithoutAPageEndsAtOnce() {
        val said = pressed(8_000, MockResponse().setResponseCode(204))
        assertNotNull("the press waits for a page that never comes", said)
        assertTrue(said!!, "First page words." in said)
    }

    /** Nothing is opened for another app, so the old page is the answer. */
    @Test fun aPressThatIsSentToAnotherAppEndsAtOnce() {
        val said = pressed(8_000, MockResponse().setResponseCode(302).setHeader("Location", "intent://ticket/#Intent;scheme=korbwerk;end"))
        assertNotNull("the press waits for a page that never comes", said)
        assertTrue(said!!, "First page words." in said)
    }

    /** The page is there at once and its picture never comes, so the load never ends. The bound is below the 20 seconds that a page may take to come. */
    @Test fun aPressDoesNotWaitForAPictureThatNeverComes() {
        val said = pressed(12_000, html("<p>The second page has the answer.</p><img src='/hang.png'>"))
        assertNotNull("the press waits for a picture that never comes", said)
        assertTrue(said!!, "The second page has the answer." in said)
    }

    /** Closing during openJar deletes the profile without allocating, attaching or clearing a WebView. */
    @Test fun aClosedPrivatePageAttachesBeforeItIsCleared() = runBlocking {
        val prefs = ctx.getSharedPreferences("browser_sites", Context.MODE_PRIVATE)
        prefs.edit().remove("private_active").commit()
        val oldBackend = PrivateJar.backend
        val entered = CountDownLatch(1)
        val go = CountDownLatch(1)
        var attachCalled = false
        var cleared = false
        val deleted = java.util.concurrent.CopyOnWriteArrayList<String>()
        val fake = object : ProfileJar {
            override fun supported(): Boolean = true
            override suspend fun open(name: String): JarHandle {
                entered.countDown()
                withContext(Dispatchers.IO) { go.await(10, TimeUnit.SECONDS) }
                return object : JarHandle {
                    override val name = name
                    override fun attach(w: WebView) { attachCalled = true }
                    override suspend fun clear(w: WebView) { cleared = true }
                }
            }
            override fun delete(name: String): Boolean { deleted.add(name); return true }
            override fun names(): List<String> = emptyList()
        }
        val task = BrowserTask(ctx, "closed-attach", temporary = false, attended = true, privateTask = true)
        val pname = PrivateJar.profileName(task.id)
        try {
            PrivateJar.backend = fake
            app.caboose.browser.Browser.debugSetTask(task)
            app.caboose.browser.Browser.show(task)
            val job = launch(Dispatchers.Default) { runCatching { task.openAsUser(ctx, "https://example.org/closed") } }
            assertTrue("the open began", entered.await(10, TimeUnit.SECONDS))
            assertTrue("the pending record was written before open returned", PrivateJar.hasPending(ctx))
            app.caboose.browser.Browser.hide()
            go.countDown()
            job.join()
            assertFalse("the closed page was not attached", attachCalled)
            assertFalse("the closed page was not cleared", cleared)
            assertEquals("the opened profile was deleted", listOf(pname), deleted.toList())
            assertNull("no WebView was created for the closed page", task.page.value)
            assertFalse("the pending record was cleared after delete", PrivateJar.hasPending(ctx))
        } finally {
            go.countDown()
            app.caboose.browser.Browser.debugSetTask(null)
            PrivateJar.backend = oldBackend
            prefs.edit().remove("private_active").commit()
        }
    }

    @Test fun aCleanReadWithoutThePlatformClearKeepsAnUnsureRecord() {
        val prefs = ctx.getSharedPreferences("browser_sites", Context.MODE_PRIVATE)
        prefs.edit().remove("private_active").commit()
        val oldOverride = PrivateJar.fullClearOverride
        try {
            PrivateJar.fullClearOverride = false
            val sabotage = "Promise.all=function(){return new Promise(function(){});}; document.getElementById('out').textContent='$words';"
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(page(sabotage)))
            val one = outcomeWords(runBlocking(Dispatchers.Default) { PageBrowser.read(server.url("/unsure").toString()) })
            assertNotNull("the unsure page is read", one)
            assertTrue("the unsure read keeps its record", PrivateJar.hasPending(ctx))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8")
                .setBody(page("document.getElementById('out').textContent='$words';")))
            val two = outcomeWords(runBlocking(Dispatchers.Default) { PageBrowser.read(server.url("/clean").toString()) })
            assertNotNull("the later clean page is read", two)
            assertTrue("a later clean read does not drop the unsure record", PrivateJar.hasPending(ctx))
        } finally {
            PrivateJar.fullClearOverride = oldOverride
            prefs.edit().remove("private_active").commit()
        }
    }

    @Test fun aLongArticleBesideAHangingRequestIsReadAfterTheLongerWait() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/frame" -> MockResponse().setHeader("Content-Type", "text/html; charset=utf-8")
                    .setBody("<html><head><title>Frame</title></head><body><div id='out'>$words $words</div><img src='/hang.png'></body></html>")
                else -> MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
            }
        }
        val start = System.nanoTime()
        val p = outcomeWords(runBlocking(Dispatchers.Default) { PageBrowser.read(server.url("/frame").toString()) })
        val ms = (System.nanoTime() - start) / 1_000_000
        assertNotNull("a long steady article beside a hanging request is read", p)
        assertTrue(p!!.text, "ferry to the island" in p.text)
        assertTrue("read after the longer wait, not before: $ms ms", ms >= 3_000)
        assertTrue("read before the end of the ten seconds: $ms ms", ms < 8_000)
    }

    @Test fun aPrivatePageClosedDuringTheClearDoesNotLoad() = runBlocking {
        val oldBackend = PrivateJar.backend
        val entered = CountDownLatch(1)
        val go = CountDownLatch(1)
        val fake = object : ProfileJar {
            override fun supported(): Boolean = true
            override suspend fun open(name: String): JarHandle {
                entered.countDown()
                withContext(Dispatchers.IO) { go.await(10, TimeUnit.SECONDS) }
                return object : JarHandle {
                    override val name = name
                    override fun attach(w: WebView) {}
                    override suspend fun clear(w: WebView) {}
                }
            }
            override fun delete(name: String): Boolean = true
            override fun names(): List<String> = emptyList()
        }
        val task = BrowserTask(ctx, "closed-private", temporary = false, attended = true, privateTask = true)
        try {
            PrivateJar.backend = fake
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8")
                .setBody(page("document.getElementById('out').textContent = '$words';")))
            val url = server.url("/closed").toString()
            app.caboose.browser.Browser.debugSetTask(task)
            app.caboose.browser.Browser.show(task)
            val job = launch(Dispatchers.Default) { runCatching { task.openAsUser(ctx, url) } }
            assertTrue("the clear began", entered.await(10, TimeUnit.SECONDS))
            app.caboose.browser.Browser.hide()
            go.countDown()
            job.join()
            assertNull("a closed page does not load unseen", task.page.value)
        } finally {
            go.countDown()
            app.caboose.browser.Browser.debugSetTask(null)
            PrivateJar.backend = oldBackend
            ctx.getSharedPreferences("browser_sites", Context.MODE_PRIVATE).edit().remove("private_active").commit()
        }
    }

    /** The model's own browser says when the site answered that a page is not there. The next page on the same site is one again. */
    @Test fun aPageThatIsNotThereSaysSoToTheModel() = runBlocking {
        fun html(code: Int, body: String) = MockResponse().setResponseCode(code).setHeader("Content-Type", "text/html; charset=utf-8").setBody("<html><head><title>Shop</title></head><body>$body</body></html>")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = when (request.path) {
                "/gone" -> html(404, "<p>Sorry, not found.</p><a href='/here'>Teapots</a>")
                "/here" -> html(200, "<p>All our teapots.</p>")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val store = app.caboose.browser.BrowserStore.get(ctx); val site = server.hostName; val had = site in store.sites.value; store.add(site)
        val task = BrowserTask(ctx, "not-there", temporary = false, attended = true); val reply = Job(); task.begin(reply)
        try {
            val gone = task.open(ctx, server.url("/gone").toString()); val here = task.open(ctx, server.url("/here").toString())
            assertTrue(gone, "/gone\" status=\"404\">" in gone && "Sorry, not found." in gone)
            assertTrue(here, "/here\">" in here && "All our teapots." in here)
        } finally { reply.complete(); task.finish(reply); task.release(); if (!had) store.remove(site) }
    }

    @Test fun loadsThenShowsTheArticleAfterTwoSeconds() {
        val script = "var out=document.getElementById('out'); out.textContent='Loading'; setTimeout(function(){ out.textContent='$words'; }, 2000);"
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(page(script)))
        val url = server.url("/late").toString()
        val p = outcomeWords(runBlocking(Dispatchers.Default) { PageBrowser.read(url) })
        assertNotNull("the drawn page is read", p)
        assertTrue("the article, not Loading: ${p!!.text.take(80)}", "ferry to the island" in p.text && "Loading" !in p.text)
    }

    @Test fun blankForFiveSecondsThenWordsIsNotSentToAReader() = runBlocking {
        val script = "var out=document.getElementById('out'); out.textContent=''; setTimeout(function(){ out.textContent='$words'; }, 5000);"
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(page(script)))
        val url = server.url("/blank-then-words").toString()
        val h = ReadingHost { PageBrowser.read(it) }
        val e = runBlocking(Dispatchers.Default) { runCatching { PageReading.read(url, h) }.exceptionOrNull() }
        assertTrue("drawn words stop the chain: $e", e is app.caboose.agent.PageUnread)
        assertEquals("no reader is called after blank looks then words", 0, h.freeCalls)
    }

    @Test fun aPageWithAnImageThatNeverAnswersStillGivesItsWords() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/frame" -> MockResponse().setHeader("Content-Type", "text/html; charset=utf-8")
                    .setBody("<html><head><title>Frame</title></head><body><div id='out'>$words</div><img src='/hang.png'></body></html>")
                else -> MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
            }
        }
        val url = server.url("/frame").toString()
        val p = outcomeWords(runBlocking(Dispatchers.Default) { PageBrowser.read(url) })
        assertNotNull("a hanging subresource does not lose the drawn words", p)
        assertTrue(p!!.text, "ferry to the island" in p.text)
    }

    @Test fun theServiceWorkerAndCacheOfTheFirstReadAreGoneInTheSecond() {
        val first = "var out=document.getElementById('out');" +
            "navigator.serviceWorker.register('/sw.js').then(function(){return caches.open('page-cache');})" +
            ".then(function(c){return c.put('/secret', new Response('secret'));})" +
            ".then(function(){out.textContent='$words';}).catch(function(e){out.textContent='failed '+e;});"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/sw.js" -> MockResponse().setHeader("Content-Type", "application/javascript").setBody("self.addEventListener('install',function(){self.skipWaiting();});")
                "/first" -> MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(page(first))
                else -> MockResponse().setHeader("Content-Type", "text/html; charset=utf-8")
                    .setBody(page("Promise.all([navigator.serviceWorker.getRegistrations(), caches.keys()]).then(function(r){document.getElementById('out').textContent='workers '+r[0].length+' caches '+r[1].length+' $words';});"))
            }
        }
        val firstUrl = server.url("/first").toString()
        val secondUrl = server.url("/second").toString()
        val one = outcomeWords(runBlocking(Dispatchers.Default) { PageBrowser.read(firstUrl) })
        assertNotNull("the first page is read", one)
        assertTrue(one!!.text, "ferry to the island" in one.text)
        val two = outcomeWords(runBlocking(Dispatchers.Default) { PageBrowser.read(secondUrl) })
        assertNotNull("the second page is read", two)
        assertTrue("no worker or cache of the first read is left: ${two!!.text.take(120)}", "workers 0 caches 0" in two.text)
    }

    @Test fun aNormalReadLeavesNoPendingProfileRecord() {
        val prefs = ctx.getSharedPreferences("browser_sites", Context.MODE_PRIVATE)
        prefs.edit().remove("private_active").commit()
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8")
            .setBody(page("document.getElementById('out').textContent = '$words';")))
        val p = outcomeWords(runBlocking(Dispatchers.Default) { PageBrowser.read(server.url("/clean").toString()) })
        assertNotNull("the page is read", p)
        assertFalse("a normal read leaves no record for the next start sweep", PrivateJar.hasPending(ctx))
    }

    @Test fun aGoneWebProcessEndsTheDrawnReadToo() {
        val html = runBlocking(Dispatchers.Default) { PageBrowser.html("chrome://crash") { false } }
        assertEquals(null, html)
    }

    @Test fun aPrivateTaskKeepsItsRecordWhenDeleteFails() {
        val prefs = ctx.getSharedPreferences("browser_sites", Context.MODE_PRIVATE)
        prefs.edit().remove("private_active").commit()
        val old = PrivateJar.backend
        var deleteOk = false
        val name = "private-fail-delete"
        val fake = object : ProfileJar {
            override fun supported(): Boolean = true
            override suspend fun open(name: String): JarHandle = object : JarHandle {
                override val name = name
                override fun attach(w: WebView) {}
                override suspend fun clear(w: WebView) {}
            }
            override fun delete(name: String): Boolean = deleteOk
            override fun names(): List<String> = listOf(name)
        }
        try {
            PrivateJar.backend = fake
            val task = BrowserTask(ctx, "private-record", temporary = false, attended = true, privateTask = true)
            runBlocking { task.openJar() }
            task.release()
            assertTrue("a failed delete keeps the record for the next start", PrivateJar.hasPending(ctx))
            deleteOk = true
            PrivateJar.sweep(ctx)
            assertFalse("the next sweep removes it after delete succeeds", PrivateJar.hasPending(ctx))
        } finally {
            PrivateJar.backend = old
            prefs.edit().remove("private_active").commit()
        }
    }

    @Test fun aPrivateTaskAcceptsFirstPartySessionCookiesAndKeepsThemIsolated() = runBlocking {
        val headers = java.util.concurrent.ConcurrentHashMap<String, String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val cookie = request.getHeader("Cookie").orEmpty()
                headers[path] = cookie
                return when (path) {
                    "/set" -> MockResponse()
                        .addHeader("Set-Cookie", "sid=priv-1; Path=/")
                        .setHeader("Content-Type", "text/html; charset=utf-8")
                        .setBody("<html><head><title>Set</title></head><body><p>Set</p></body></html>")
                    "/check", "/check-2" -> MockResponse()
                        .setHeader("Content-Type", "text/html; charset=utf-8")
                        .setBody(
                            "<html><head><title>Check</title></head><body>" +
                                "<p>Header: ${cookie.ifEmpty { "none" }}</p>" +
                                "<p id='js'></p>" +
                                "<script>document.getElementById('js').textContent='JS: '+(document.cookie||'none');</script>" +
                                "</body></html>",
                        )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val baseUrl = server.url("/").toString()
        val store = app.caboose.browser.BrowserStore.get(ctx)
        val site = server.hostName
        val had = site in store.sites.value
        store.add(site)
        val task1 = BrowserTask(ctx, "priv-cookie-1", temporary = false, attended = true, privateTask = true)
        val task2 = BrowserTask(ctx, "priv-cookie-2", temporary = false, attended = true, privateTask = true)
        val pname1 = PrivateJar.profileName(task1.id)
        val pname2 = PrivateJar.profileName(task2.id)
        val reply1 = Job()
        val reply2 = Job()
        task1.begin(reply1)
        task2.begin(reply2)
        try {
            withContext(Dispatchers.Main) {
                val normal = CookieManager.getInstance()
                normal.setCookie(baseUrl, "normal=keep; Path=/")
                normal.flush()
                val pre = ProfileStore.getInstance().getOrCreateProfile(pname1)
                pre.cookieManager.setCookie(baseUrl, "stale=1; Path=/")
                pre.cookieManager.flush()
                pre.cookieManager.setAcceptCookie(false)
            }

            task1.open(ctx, server.url("/set").toString())
            val setHeader = headers["/set"].orEmpty()
            assertFalse("private task must start empty: $setHeader", "stale=1" in setHeader)
            assertFalse("private task must not see normal cookies: $setHeader", "normal=keep" in setHeader)

            val w1 = task1.page.value
            assertNotNull("task1 created a WebView", w1)
            withContext(Dispatchers.Main) {
                val profile1 = ProfileStore.getInstance().getProfile(pname1)
                assertNotNull("task1 profile exists while open", profile1)
                assertTrue("private profile accepts first-party cookies", profile1!!.cookieManager.acceptCookie())
                assertFalse("private profile blocks third-party cookies", profile1.cookieManager.acceptThirdPartyCookies(w1!!))
                assertTrue(
                    "profile stored session cookie",
                    profile1.cookieManager.getCookie(baseUrl).orEmpty().contains("sid=priv-1"),
                )
            }

            val check1 = task1.open(ctx, server.url("/check").toString())
            val checkHeader1 = headers["/check"].orEmpty()
            assertTrue("server received session cookie: $checkHeader1", "sid=priv-1" in checkHeader1)
            assertFalse("server did not receive normal cookie: $checkHeader1", "normal=keep" in checkHeader1)
            assertFalse("server did not receive stale cookie: $checkHeader1", "stale=1" in checkHeader1)
            assertTrue("page saw header cookie: $check1", "Header: sid=priv-1" in check1)
            assertTrue("page saw js cookie: $check1", "JS: sid=priv-1" in check1)

            val defaultDuring = withContext(Dispatchers.Main) { CookieManager.getInstance().getCookie(baseUrl).orEmpty() }
            assertTrue("default jar keeps normal cookie: $defaultDuring", "normal=keep" in defaultDuring)
            assertFalse("default jar has no private cookie: $defaultDuring", "sid=priv-1" in defaultDuring)

            // Release the desk slot while keeping task1's WebView and profile alive for the isolation check.
            reply1.complete(); task1.finish(reply1)
            val stillOpen = withContext(Dispatchers.Main) {
                ProfileStore.getInstance().getProfile(pname1)?.cookieManager?.getCookie(baseUrl).orEmpty()
            }
            assertTrue("task1 still holds session cookie while open: $stillOpen", "sid=priv-1" in stillOpen)

            val check2 = task2.open(ctx, server.url("/check-2").toString())
            val checkHeader2 = headers["/check-2"].orEmpty()
            assertFalse("second private task has no first task cookie: $checkHeader2", "sid=priv-1" in checkHeader2)
            assertFalse("second private task has no normal cookie: $checkHeader2", "normal=keep" in checkHeader2)
            assertFalse("second private task has no stale cookie: $checkHeader2", "stale=1" in checkHeader2)
            assertFalse("second private page saw no private cookie: $check2", "sid=priv-1" in check2)
            assertTrue("second private page saw no header cookie: $check2", "Header: none" in check2)
            assertTrue("second private page saw no js cookie: $check2", "JS: none" in check2)

            task1.release()
            reply2.complete(); task2.finish(reply2); task2.release()

            val cleared = withTimeoutOrNull(10_000) {
                while (true) {
                    val done = withContext(Dispatchers.Main) {
                        val p1 = ProfileStore.getInstance().getProfile(pname1)
                        val p2 = ProfileStore.getInstance().getProfile(pname2)
                        task1.page.value == null &&
                            task2.page.value == null &&
                            (p1 == null || p1.cookieManager.getCookie(baseUrl).isNullOrEmpty()) &&
                            (p2 == null || p2.cookieManager.getCookie(baseUrl).isNullOrEmpty())
                    }
                    if (done) break
                    delay(50)
                }
                true
            }
            assertTrue("private profiles cleared after release", cleared == true)

            val defaultAfter = withContext(Dispatchers.Main) { CookieManager.getInstance().getCookie(baseUrl).orEmpty() }
            assertTrue("default jar still keeps normal cookie after release: $defaultAfter", "normal=keep" in defaultAfter)
            assertFalse("default jar still has no private cookie after release: $defaultAfter", "sid=priv-1" in defaultAfter)
        } finally {
            reply1.complete(); task1.finish(reply1); task1.release()
            reply2.complete(); task2.finish(reply2); task2.release()
            withContext(Dispatchers.Main) {
                ProfileStore.getInstance().getProfile(pname1)?.cookieManager?.setAcceptCookie(true)
                val normal = CookieManager.getInstance()
                normal.setCookie(baseUrl, "normal=; Max-Age=0; Path=/")
                normal.flush()
            }
            if (!had) store.remove(site)
            ctx.getSharedPreferences("browser_sites", Context.MODE_PRIVATE).edit().remove("private_active").commit()
        }
    }
}
