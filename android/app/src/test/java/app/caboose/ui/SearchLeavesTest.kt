package app.caboose.ui

import app.caboose.agent.SearchKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The page of a search service says all that goes along with the words, and nothing that does not. No request leaves the test. */
class SearchLeavesTest {
    private val both = " Your country, or that of a place you named, and your language go with them."
    private val country = " Your country, or that of a place you named, goes with them."

    @Test fun aServiceThatTakesACountryAndALanguageSaysSo() {
        for (k in listOf(SearchKind.Brave, SearchKind.Mojeek, SearchKind.Tavily, SearchKind.Staan, SearchKind.Searxng, SearchKind.DuckDuckGo)) assertTrue("$k", both in leaves(k))
        for (k in listOf(SearchKind.Kagi, SearchKind.Firecrawl)) assertTrue("$k", country in leaves(k))
        assertTrue(" Your language goes with them." in leaves(SearchKind.Wikipedia))
    }

    @Test fun aServiceThatTakesNoneDoesNotClaimIt() {
        for (k in listOf(SearchKind.Exa, SearchKind.Parallel)) assertFalse("$k", "with them" in leaves(k))
        assertEquals("The words searched for go from this phone to Exa, never through your server. Exa may keep the words searched for and train on them. The query is cut at 400 characters, and the app sends its name and version and your key if you gave one.", leaves(SearchKind.Exa))
    }
}
