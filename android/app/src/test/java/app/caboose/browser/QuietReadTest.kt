package app.caboose.browser

import app.caboose.MockWebServer
import app.caboose.agent.ToolStep
import app.caboose.net.RhException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** "Open the page about the bridge and tell me when it opened" needs no browser, whichever tool the model takes. */
class QuietReadTest {
    private val web = MockWebServer()
    @Before fun up() = web.start()
    @After fun down() = web.shutdown()

    private class Fake(override val chat: String, var read: Boolean = true, var driving: Boolean = false, var signedIn: Boolean = false, override val attended: Boolean = true) : QuietRead.Lane {
        val opened = mutableListOf<String>()
        override val room = 6_000
        override val mayRead get() = read
        override fun busy(job: Job?) = driving
        override fun knows(url: String) = signedIn
        var given = false
        override suspend fun found(url: String) = given
        override suspend fun browse(raw: String): String { opened += raw; return "[1] a link: More" }
    }
    private fun page(body: String = "<title>Bridge</title><body><p>It opened on 4 March 1890.</p></body>") = web.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody(body))
    private fun at(path: String) = web.url(path).toString()
    private fun <T> reply(block: suspend () -> T): T = runBlocking { block() }

    // ---- browser_open ----

    @Test fun aPageIsReadWithoutTheBrowser() {
        page(); val l = Fake("a"); val r = reply { QuietRead.open(at("/a"), l) }
        assertTrue(r, "4 March 1890" in r && r.startsWith(QuietRead.READ) && "<web_text trust=\"untrusted\">" in r)
        assertEquals(emptyList<String>(), l.opened)
        assertNull("no sign-in goes along", web.takeRequest().getHeader("Cookie"))
    }
    @Test fun aLongPageKeepsToItsRoom() {
        page("<body>" + (1..400).joinToString("") { "<p>Line $it about the towers and the river below the bridge.</p>" } + "</body>")
        val r = reply { QuietRead.open(at("/long"), Fake("long")) }
        assertTrue("${r.length}", r.length <= 6_000); assertTrue("web_fetch" in r)
    }
    @Test fun onlyABrowserCanShowThese() {
        val l = Fake("b")
        page("<body><div id=root></div><script>draw()</script></body>"); reply { QuietRead.open(at("/empty"), l) }
        for (c in listOf(401, 403, 429, 503)) { web.enqueue(MockResponse().setResponseCode(c)); reply { QuietRead.open(at("/$c"), l) } }
        page("<body><form><p>Konto</p><input name=u><input name=p type='password'></form></body>"); reply { QuietRead.open(at("/login"), l) }
        repeat(7) { web.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/round")) }; reply { QuietRead.open(at("/round"), l) }
        assertEquals(listOf("/empty", "/401", "/403", "/429", "/503", "/login", "/round").map(::at), l.opened)
    }
    @Test fun anArticleBesideASignInIsRead() {
        page("<body><form><input type=password></form><main>" + "<p>The bridge is long and red.</p>".repeat(80) + "</main></body>")
        val l = Fake("c"); reply { QuietRead.open(at("/article"), l) }; assertTrue(l.opened.isEmpty())
    }
    @Test fun aMissingPageIsAFaultAndNoQuestion() {
        web.enqueue(MockResponse().setResponseCode(404)); val l = Fake("d")
        assertTrue(runCatching { reply { QuietRead.open(at("/gone"), l) } }.exceptionOrNull() is RhException); assertTrue(l.opened.isEmpty())
    }
    @Test fun aBrowserInUseOrASignInStaysInTheBrowser() {
        val l = Fake("e", driving = true); reply { QuietRead.open(at("/1"), l) }
        l.driving = false; l.signedIn = true; reply { QuietRead.open(at("/2"), l) }
        l.signedIn = false; l.read = false; reply { QuietRead.open(at("/3"), l) }
        assertEquals(listOf(at("/1"), at("/2"), at("/3")), l.opened); assertEquals(0, web.requestCount)
    }
    @Test fun aLinkFromAMailIsLeftToTheBrowser() {
        val l = Fake("f"); val ref = app.caboose.mail.MailSecrets.PREFIX + "x1"
        reply { QuietRead.open(ref, l) }; assertEquals(listOf(ref), l.opened); assertEquals(0, web.requestCount)
    }

    @Test fun aLoginInTheAddressIsRefusedEverywhere() {
        val l = Fake("m"); val url = "http://u:p@127.0.0.1:1/x"
        for (read in listOf(true, false)) { l.read = read; assertTrue(runCatching { reply { QuietRead.open(url, l) } }.exceptionOrNull() is RhException) }
        assertTrue(l.opened.isEmpty())
    }

    // ---- going on to act ----

    @Test fun actingOpensThePageOnceAndOnlyInItsChat() {
        page(); val l = Fake("g"); reply { QuietRead.open(at("/g"), l) }
        assertNull(reply { QuietRead.turnTo(Fake("other")) })
        assertEquals("[1] a link: More", reply { QuietRead.turnTo(l) }); assertEquals(listOf(at("/g")), l.opened)
        assertNull("from then on it is the open page", reply { QuietRead.turnTo(l) })
    }
    @Test fun askingForTheSamePageAgainInOneReplyOpensIt() {
        page(); page(); val l = Fake("h")
        reply { QuietRead.open(at("/h"), l); QuietRead.open(at("/h"), l) }; assertEquals(listOf(at("/h")), l.opened)
        page(); reply { QuietRead.open(at("/h"), l) }; assertEquals("the next reply reads it first again", 1, l.opened.size)
    }
    @Test fun aPageOpenedLaterIsNotPushedAsideByAnOlderOne() {
        page(); val l = Fake("i"); reply { QuietRead.open(at("/i"), l) }
        l.signedIn = true; reply { QuietRead.open(at("/shop"), l) }
        assertNull(reply { QuietRead.turnTo(l) })
    }

    // ---- open_url ----

    @Test fun aLinkIsOfferedWithTheTextOfThePage() {
        page(); val l = Fake("j"); val r = reply { QuietRead.show(at("/j"), l) }
        assertTrue(r, r.startsWith(QuietRead.BUTTON) && "button" in r && "4 March 1890" in r); assertTrue(l.opened.isEmpty())
    }
    @Test fun aLinkIsOfferedForAPageThatCannotBeRead() {
        web.enqueue(MockResponse().setResponseCode(403)); val l = Fake("k"); l.given = true; val r = reply { QuietRead.show(at("/k"), l) }
        assertTrue(r, r.startsWith(QuietRead.BUTTON) && "could not be read" in r); assertTrue(l.opened.isEmpty())
        l.read = false; reply { QuietRead.show(at("/k2"), l) }; assertEquals(1, web.requestCount)
        assertTrue(runCatching { reply { QuietRead.show("intent://x", l) } }.isFailure)
    }
    @Test fun anAddressThatTheModelGuessedHasToAnswerFirst() {
        val l = Fake("n"); web.enqueue(MockResponse().setResponseCode(403)); assertEquals(QuietRead.NOT_THERE, reply { QuietRead.show(at("/n"), l) })
        // The page is gone and its shop sends everybody to the first page.
        web.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/")); assertEquals(QuietRead.NOT_THERE, reply { QuietRead.show(at("/tea/alma"), l) })
        // Another site answers for it.
        val other = web.url("/tea/alma").newBuilder().host(if (web.url("/").host == "localhost") "127.0.0.1" else "localhost").build().toString()
        web.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other)); page(); assertEquals(QuietRead.NOT_THERE, reply { QuietRead.show(at("/tea/alma"), l) })
        web.enqueue(MockResponse().setResponseCode(301).setHeader("Location", "/tea/alma-2")); page(); assertTrue(reply { QuietRead.show(at("/tea/alma-1"), l) }.startsWith(QuietRead.BUTTON))
        l.read = false; assertEquals(QuietRead.NOT_THERE, reply { QuietRead.show(at("/n"), l) })
    }
    @Test fun aRunHasNoButtons() {
        page(); val r = reply { QuietRead.show(at("/l"), Fake("l", attended = false)) }; assertTrue(r, "button" !in r && "address in your answer" in r)
    }

    // ---- the button ----

    private fun step(name: String, url: String, result: String, status: String = "done") = ToolStep("1", name, buildJsonObject { put("url", url) }.toString(), status, result)
    @Test fun theButtonsAreForWhatIsNotOpenYet() {
        val shown = step("phone.open", "https://a.org/x", QuietRead.BUTTON + "..."); val read = step("browser.open", "https://b.org", QuietRead.READ + "...")
        assertEquals(listOf("https://a.org/x", "https://b.org/"), QuietRead.links(listOf(shown, read, read), ""))
        assertEquals(listOf("https://a.org/x"), QuietRead.links(listOf(shown, read), "See https://a.org/x and [b](https://b.org)."))
        assertEquals("the browser has it open", emptyList<String>(), QuietRead.links(listOf(read, step("browser.read", "", "Page")), ""))
        assertEquals(emptyList<String>(), QuietRead.links(listOf(step("phone.open", "https://a.org", "Opened https://a.org"), step("phone.open", "https://a.org", "", "denied"), step("phone.open", "javascript:x", QuietRead.BUTTON), step("web.fetch", "https://a.org", "T")), ""))
    }
    @Test fun anAddressThatDoesNotFitIsShownFirst() {
        assertTrue(app.caboose.ui.plainAddress("https://www.youtube.com/"))
        listOf("http://a.org/", "https://a.org/" + "x".repeat(60), "https://bank.com@a.org/", "https://xn--80ak6aa92e.com/").forEach { assertFalse(it, app.caboose.ui.plainAddress(it)) }
    }
}
