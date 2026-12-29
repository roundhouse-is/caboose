package app.caboose.agent

import app.caboose.MockWebServer
import app.caboose.net.told
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class WebPagesTest {
    private val web = MockWebServer()
    @Before fun up() = web.start()
    @After fun down() = web.shutdown()

    private fun filler(about: String, n: Int) = (1..n).joinToString("") { "<p>Paragraph $it on $about tells of the bridge, its towers and the river below in some detail.</p>" }
    private val bridge = "<html><head><title>The bridge</title></head><body><main><h1>The bridge</h1>${filler("design", 60)}<h2>Construction</h2>${filler("building", 120)}" +
        "<h2>Accidents and deaths</h2><p>Eleven workers died when a scaffold fell in February.</p><h2>Traffic</h2>${filler("cars", 60)}<a href='/toll'>Toll prices</a></main></body></html>"
    private fun serve(body: String = bridge, times: Int = 1) = repeat(times) { web.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(body)) }
    private fun read(path: String, room: Int = 6_000, search: String? = null, parts: String? = null) = runBlocking {
        WebPages.read(buildJsonObject { put("url", web.url(path).toString()); search?.let { put("search", it) }; parts?.let { put("parts", it) } }, room) }

    @Test fun aLongPageSaysHowToReadOn() {
        serve(); val r = read("/a")
        assertTrue("${r.length}", r.length <= 6_000)
        assertTrue(r, Regex("Parts 1 to \\d+ of \\d+\\.").containsMatchIn(r) && "search" in r && "parts" in r)
        assertTrue("where the rest is", Regex("(?m)^\\d+: Accidents and deaths$").containsMatchIn(r))
        assertFalse("Eleven workers" in r); assertTrue("Toll prices" in r)
    }
    @Test fun aPassageIsFoundWithoutFetchingAgain() {
        serve(); read("/b")
        for (room in listOf(1_500, 3_000, 16_000)) {
            val r = read("/b", room, search = "accidents deaths")
            assertTrue("$room: $r", "Eleven workers died" in r); assertTrue("${r.length}", r.length <= room)
        }
        assertEquals(1, web.requestCount)
    }
    @Test fun thePartOfAHeadingCanBeRead() {
        serve(); val first = read("/c")
        val at = Regex("(?m)^(\\d+): Accidents and deaths$").find(first)!!.groupValues[1]
        assertTrue("Eleven workers died" in read("/c", parts = at)); assertEquals(1, web.requestCount)
        assertTrue(read("/c", parts = "900").startsWith("Error: this page has parts 1 to "))
    }
    @Test fun allPartsTogetherAreThePage() {
        serve(); val first = read("/d"); val n = Regex("of (\\d+)\\.").find(first)!!.groupValues[1].toInt()
        val all = (1..n).joinToString("\n") { read("/d", parts = "$it") }
        for (i in 1..120) assertTrue("$i", "Paragraph $i on building" in all)
    }
    @Test fun wordsThatAreNotThereSayWhatIs() {
        serve(); read("/e"); val r = read("/e", search = "zebra")
        assertTrue(r, "Nothing found" in r && "Accidents and deaths" in r)
    }
    @Test fun theResultsOfASearchSiteAreNoPage() = runBlocking {
        assertEquals(WebPages.RESULTS, WebPages.read(buildJsonObject { put("url", "https://www.google.com/search?q=teapot") }, 6_000))
    }
    @Test fun aPageNotSeenYetIsFetchedForASearch() { serve(); assertTrue("Eleven workers died" in read("/f", search = "deaths")) }
    @Test fun aPlainCallGetsThePageAsItIsNow() { serve("<body><p>Monday</p></body>"); serve("<body><p>Tuesday</p></body>"); read("/g"); assertTrue("Tuesday" in read("/g")) }
    @Test fun aShortPageIsAllThere() {
        serve("<title>T</title><body><p>Short.</p></body>")
        assertEquals("Title: T\nURL: ${web.url("/h")}\n\nShort.", read("/h")); assertEquals("Title: T\nURL: ${web.url("/h")}\n\nShort.", read("/h", search = "none"))
    }
    @Test fun aPageThatIsEmptyOrShutSaysWhatElseCanReadIt() {
        serve("<title>App</title><body><div id=root></div><script>draw()</script></body>")
        val r = read("/i"); assertTrue(r, "browser_open" in r && "no text" in r)
        for (code in listOf(401, 403, 429, 503)) {
            web.enqueue(MockResponse().setResponseCode(code))
            val e = runCatching { read("/j$code") }.exceptionOrNull()!!.message!!; assertTrue(e, "$code" in e && "browser_open" in e)
        }
        web.enqueue(MockResponse().setResponseCode(404))
        val gone = runCatching { read("/k") }.exceptionOrNull()!!.message!!; assertFalse("a browser finds no page there either", "browser_open" in gone)
        serve("<body><p>Short.</p></body>"); assertFalse("browser_open" in read("/l"))
    }
    @Test fun aPassageFarDownAVeryLongPageIsReached() {
        val long = "<body><main>" + filler("length", 15_000) + "<h2>Last words</h2><p>The keeper waved.</p></main></body>"
        assertTrue("more than the app once read", long.length > 1_300_000)
        serve(long); assertTrue("The keeper waved" in read("/i", search = "last words keeper"))
    }
    @Test fun theToolHasOneFixedForm() {
        val s = Builtins.all.first { it.name == "web_fetch" }
        assertEquals("""{"type":"object","properties":{"url":{"type":"string","description":"The address, such as https://trains.example/times. https:// may be left out"},"search":{"type":"string","description":"Words to find on a long page, in its language"},"parts":{"type":"string","description":"Parts to read, like 5 or 3-9"}},"required":["url"]}""", s.schema.toString())
        assertTrue("a compact model gets the short text", ToolShort.of(s.name)!!.length <= 90)
    }

    // ---- the way on from a page ----

    private val menu = (1..40).joinToString("") { "<a href='/topic$it'>Topic $it</a>" } + "<a href='/besuch/zeiten'>Öffnungszeiten</a>"
    @Test fun theLinkThatFitsIsShownWhereverItIs() {
        serve("<body><nav>$menu</nav><main><h1>Museum</h1>${filler("art", 5)}</main></body>")
        val r = read("/links", search = "Oeffnung Öffnungszeiten Montag"); val at = r.substringAfter("More links of this page:")
        assertTrue(r, at.trim().startsWith("- Öffnungszeiten: ")); assertTrue(r.length <= 6_000)
    }
    @Test fun aPassageComesWithTheLinksThatSpeakOfIt() {
        serve(bridge.replace("<body>", "<body><nav>$menu<a href='/deaths'>List of deaths</a></nav>")); val r = read("/links2", search = "deaths")
        assertTrue(r, "Eleven workers died" in r && "- List of deaths: " in r); assertFalse("Topic 3:" in r); assertTrue(r.length <= 6_000)
    }
    @Test fun theLinksNeverTakeMoreThanTheirRoom() {
        for (room in listOf(600, 1_500, 3_000)) { serve(bridge.replace("<body>", "<body><nav>$menu</nav>")); val r = read("/links3$room", room); assertTrue("$room ${r.length}", r.length <= room) }
    }
    @Test fun anAddressThatDoesNotExistGivesTheOnesThatDo() {
        val site = MockWebServer(firstPage = true)
        site.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest) = MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").let {
                if (request.path == "/") it.setBody("<body><nav>$menu</nav><main>Welcome</main></body>") else it.setResponseCode(404).setBody("<body><h1>Not found</h1><p>Open daily, 10 to 18.</p></body>") }
        }
        site.start()
        try {
            val r = runBlocking { WebPages.read(buildJsonObject { put("url", site.url("/de/oeffnungszeiten").toString()); put("search", "Öffnungszeiten Montag") }, 6_000) }
            assertTrue(r, r.startsWith("Error: The page answered 404.")); assertTrue("what the site says", "Open daily, 10 to 18." in r)
            assertTrue(r, r.substringAfter("Addresses that this site has:").trim().startsWith("- Öffnungszeiten: ")); assertTrue("marked as text of a page", "<web_text trust=\"untrusted\">" in r)
            assertTrue("a page that is not there is not kept", runBlocking { WebPages.read(buildJsonObject { put("url", site.url("/de/oeffnungszeiten").toString()); put("parts", "1") }, 6_000) }.startsWith("Error: You opened"))
        } finally { site.shutdown() }
    }
    @Test fun aMissingAddressIsNeverOfferedAndNotReadTwice() {
        val site = MockWebServer(firstPage = true); val paths = java.util.concurrent.CopyOnWriteArrayList<String>()
        site.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest) = MockResponse().setHeader("Content-Type", "text/html").let { paths += request.path!!
                if (request.path == "/") it.setBody("<body><a href='/move'>Moving house</a></body>") else it.setResponseCode(404).setBody("<body><a href=''>Start</a><p>Sorry</p></body>") }
        }
        site.start()
        try {
            val url = site.url("/de/residents/register").toString(); val a = buildJsonObject { put("url", url); put("search", "register") }
            val first = runBlocking { WebPages.read(a, 6_000) }
            assertFalse(first, url in first); assertTrue(first, "- Moving house: " in first)
            assertTrue(runBlocking { WebPages.read(a, 6_000) }.startsWith("Error: You opened this address before")); assertEquals(1, paths.count { it == "/de/residents/register" })
            assertEquals("no more rounds for it", 0, WebPages.rounds(WebPages.NAME, a.toString(), Budget.forCtx(128_000)))
        } finally { site.shutdown() }
    }
    /** From the address nothing answers at to the line on the card under the answer. */
    @Test fun aSiteThatDoesNotAnswerSaysSoOnTheCard() {
        val gone = MockWebServer().apply { start() }; val url = gone.url("/hours").toString(); gone.shutdown()
        val args = buildJsonObject { put("url", url) }
        val e = runCatching { runBlocking { WebPages.read(args, 6_000) } }.exceptionOrNull()!!
        val step = ToolStep(id = "1", name ="web.fetch", args = args.toString(), status = "failed", result = e.told("It did not work."))
        val card = app.caboose.browser.ReadPageCard.fromSteps(listOf(step), hasAnswer = true).single()
        assertEquals("Could not read this page. The site could not be reached.", card.reason)
        assertEquals("The site did not answer in time.", WebPages.unreached(java.net.SocketTimeoutException("timeout")))
        assertEquals("The site has no safe connection.", WebPages.unreached(javax.net.ssl.SSLHandshakeException("Trust anchor for certification path not found.")))
    }
    @Test fun aRefusalIsNotAnAddressThatDoesNotExist() {
        web.enqueue(MockResponse().setResponseCode(403).setHeader("Content-Type", "text/html").setBody("<body>No</body>"))
        assertTrue(runCatching { read("/no") }.exceptionOrNull()!!.message!!.startsWith("The page answered 403."))
    }
}
