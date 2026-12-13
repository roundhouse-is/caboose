package app.caboose.agent

import app.caboose.MockWebServer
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
        assertEquals("""{"type":"object","properties":{"url":{"type":"string","description":"Full https address"},"search":{"type":"string","description":"Words to find on a long page, in its language"},"parts":{"type":"string","description":"Parts to read, like 5 or 3-9"}},"required":["url"]}""", s.schema.toString())
        assertTrue("a compact model gets 120 characters", s.description.length <= 120)
    }
}
