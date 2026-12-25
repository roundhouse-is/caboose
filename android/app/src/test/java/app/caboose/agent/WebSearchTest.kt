package app.caboose.agent

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSearchTest {
    private val page = """<a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fa.example%2Fx&amp;rut=1">A <b>title</b></a><a class="result__snippet" href="#">Some <b>text</b></a>"""
    private val hit = Builtins.Hit("A title", "https://a.example/x", "Some text")

    @Test fun resultsAreReadFromThePage() = assertEquals(listOf(hit), WebSearch.parse(page))

    /** An advertisement is no result, and takes the place of none. */
    @Test fun advertisementsAreLeftOut() {
        val ad = """<a class="result__a" href="https://duckduckgo.com/y.js?ad_domain=shop.example&amp;u3=x">Ad</a><a class="result__snippet" href="#">Buy</a>"""
        assertEquals(listOf(hit), WebSearch.parse(ad.repeat(8) + page))
    }

    @Test fun aCheckForPeopleIsARefusal() {
        assertTrue(WebSearch.refused(202, "")); assertTrue(WebSearch.refused(403, "")); assertTrue(WebSearch.refused(200, "<div class=\"anomaly-modal__mask\">"))
        assertFalse("a page without results is an answer", WebSearch.refused(200, "No results."))
    }

    @Test fun aRefusalFallsBackToWikipediaAndSaysSo() = runBlocking {
        val h = WebSearch.orWikipedia({ throw SearchRefused() }, { listOf(hit) })
        assertTrue(WebSearch.text(h), WebSearch.WIKIPEDIA_ONLY in WebSearch.text(h))
        assertFalse(WebSearch.WIKIPEDIA_ONLY in WebSearch.text(WebSearch.orWikipedia({ listOf(hit) }, { error("not asked") })))
        assertEquals("nothing found is not a refusal", "No results.", WebSearch.text(WebSearch.orWikipedia({ emptyList() }, { error("not asked") })))
    }

    @Test fun anEngineThatGivesNoAnswerIsARefusalAndIsLeftAloneForAWhile() = runBlocking {
        var now = 0L; var asked = 0; val rest = WebSearch.Rest { now }
        suspend fun search() = WebSearch.orWikipedia({ rest.ask { asked++; throw java.net.SocketTimeoutException() } }, { listOf(hit) }, rest::sure)
        assertTrue(WebSearch.STILL_READS in WebSearch.text(search())); search(); search()
        assertEquals("only the first one waits", 1, asked)
        now = 6 * 60_000L; search(); assertEquals(2, asked)
    }
    @Test fun aWikipediaThatFindsNothingStillShowsThatTheConnectionWorks() {
        for (w in listOf<suspend () -> List<Builtins.Hit>>({ emptyList() }, { throw app.caboose.net.RhException("Wikipedia is unavailable (429).") })) {
            var asked = 0; val rest = WebSearch.Rest { 0 }
            repeat(3) { assertThrows(SearchRefused::class.java) { runBlocking { WebSearch.orWikipedia({ rest.ask { asked++; throw java.net.SocketTimeoutException() } }, w, rest::sure) } } }
            assertEquals(1, asked)
        }
    }
    @Test fun aRefusalIsTakenForTheRestOfTheAnswer() = runBlocking {
        var now = 0L; var asked = 0; val rest = WebSearch.Rest { now }
        suspend fun search() = WebSearch.orWikipedia({ rest.ask { asked++; throw SearchRefused() } }, { listOf(hit) }, rest::sure)
        repeat(4) { assertTrue(search().all { it.wikipediaOnly }) }
        assertEquals(1, asked); assertTrue(rest.away)
        now = 5 * 60_000L + 1; assertFalse(rest.away); search(); assertEquals(2, asked)
    }
    @Test fun wikipediaIsSearchedInThePersonsLanguage() {
        assertEquals("de", WebSearch.wikiLanguage("de", "en")); assertEquals("fr", WebSearch.wikiLanguage("", "fr-FR"))
        assertEquals("en", WebSearch.wikiLanguage("en-US", "de"))
        assertTrue(WebSearch.parseWikipedia("""{"query":{"search":[{"title":"Wien","snippet":"x"}]}}""", "de").single().url.startsWith("https://de.wikipedia.org/wiki/Wien"))
    }
    @Test fun duckDuckGoIsAskedAsCaboose() {
        assertTrue(WebSearch.AGENT.startsWith("Caboose/") && "(Android app;" in WebSearch.AGENT && "Mozilla" !in WebSearch.AGENT)
    }
    @Test fun withoutAConnectionTheFaultIsTheConnection() {
        val rest = WebSearch.Rest { 0 }
        repeat(2) { assertEquals(WebSearch.OFFLINE, assertThrows(app.caboose.net.RhException::class.java) { runBlocking { WebSearch.orWikipedia({ rest.ask { throw java.net.UnknownHostException() } }, { throw java.net.UnknownHostException() }, rest::sure) } }.message) }
        assertFalse(rest.away)
        assertEquals("asked again at once", listOf(hit), runBlocking { rest.ask { listOf(hit) } })
    }
    @Test fun whenBothFailTheRefusalIsTheReason() {
        assertThrows(SearchRefused::class.java) { runBlocking { WebSearch.orWikipedia({ throw SearchRefused() }, { error("down") }) } }
        assertThrows(SearchRefused::class.java) { runBlocking { WebSearch.orWikipedia({ throw SearchRefused() }, { emptyList() }) } }
    }

    @Test fun wikipediaPagesGetTheirAddress() {
        val h = WebSearch.parseWikipedia("""{"query":{"search":[{"title":"Railway turntable","snippet":"A <span class=\"searchmatch\">railway</span> turntable"}]}}""")
        assertEquals(listOf(Builtins.Hit("Railway turntable", "https://en.wikipedia.org/wiki/Railway_turntable", "A railway turntable")), h)
        assertEquals(emptyList<Builtins.Hit>(), WebSearch.parseWikipedia("{}"))
    }
}
