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
