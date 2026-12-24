package app.caboose.net

import app.caboose.MockWebServer
import app.caboose.agent.SearchFault
import app.caboose.agent.SearchKind
import app.caboose.agent.SearchProvider
import app.caboose.data.OAuthRecord
import app.caboose.data.SearchLogin
import app.caboose.drive.DriveAccount
import app.caboose.drive.DriveAuth
import app.caboose.drive.DriveHosts
import app.caboose.mem.MemClient
import app.caboose.mem.MemException
import app.caboose.skills.MemSkillsClient
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** A key stays with the server it was given for. The stranger is another name of this computer, and records what reaches it. */
class SameHostTest {
    private val home = MockWebServer(); private val stranger = MockWebServer()
    private val http = OkHttpClient()
    private val base get() = "http://127.0.0.1:${home.url("/").port}"
    private val away get() = "http://localhost:${stranger.url("/").port}/taken"

    @Before fun up() { home.start(); stranger.start() }
    @After fun down() { home.shutdown(); stranger.shutdown() }

    private fun sent(to: String, code: Int = 307) = home.enqueue(MockResponse().setResponseCode(code).setHeader("Location", to))
    private fun code(what: suspend () -> Unit): Int = try { runBlocking { what() }; 200 } catch (e: MemException) { e.code }

    @Test fun memDoesNotFollowToAnotherHost() {
        for (code in listOf(301, 302, 303, 307, 308)) {
            sent(away, code); stranger.enqueue(MockResponse().setBody("[]"))
            assertEquals("said as it is", code, code { MemClient(base, "nmem_testkey").search("tokens") })
            sent(away, code)
            runCatching { runBlocking { MemSkillsClient(base, "nmem_testkey").list() } }
        }
        assertEquals("nothing reached the stranger", 0, stranger.requestCount)
    }

    @Test fun memFollowsInsideItsHost() {
        sent("$base/elsewhere/search"); home.enqueue(MockResponse().setBody("""[{"memory":{"id":"m1","title":"T","content":"Müller"}}]"""))
        assertEquals(listOf("Müller"), runBlocking { MemClient(base, "nmem_testkey").search("tokens") }.map { it.content })
        home.takeRequest()
        assertEquals("nmem_testkey", home.takeRequest().getHeader("X-NMEM-API-Key"))
    }

    @Test fun aSearchKeyIsNotTakenAlong() {
        sent(away, 302); stranger.enqueue(MockResponse().setBody("""{"web":{"results":[]}}"""))
        val e = runCatching { runBlocking { SearchProvider(SearchKind.Brave, SearchLogin(base, "brave-key"), http).hits("tides") } }.exceptionOrNull()
        assertTrue("$e", e is SearchFault)
        assertEquals(0, stranger.requestCount)
    }

    @Test fun aSearchWithoutAKeyIsFollowedAsBefore() {
        sent(away, 302); stranger.enqueue(MockResponse().setBody("""{"results":[{"title":"Tides","url":"https://example.org/tides","content":"High at noon"}]}"""))
        assertEquals(1, runBlocking { SearchProvider(SearchKind.Searxng, SearchLogin(base), http).hits("tides") }.size)
    }

    @Test fun aCodeOrATokenIsNotTakenAlong() {
        val record = OAuthRecord(base, base, base, "$base/authorize", "$base/token", "client-1", "", "")
        sent(away); sent(away)
        val answer = MockResponse().setBody("""{"access_token":"a","refresh_token":"b","expires_in":3600}""")
        repeat(4) { stranger.enqueue(answer) }
        assertTrue(runCatching { runBlocking { OAuthEngine(http).exchange(record, "code-1", "verifier-1") } }.isFailure)
        assertTrue(runCatching { runBlocking { OAuthEngine(http).refresh(record, "refresh-1") } }.isFailure)
        sent(away)
        runBlocking { DriveAuth.refresh(http, DriveHosts(base, "$base/token", base, base), DriveAccount("alex@example.com", "client-1", "", "refresh-1", 0, ""), 0) }
        sent(away)
        assertTrue(runCatching { runBlocking { OpenRouter.key(http, base, "code-1", "verifier-1") } }.isFailure)
        assertEquals(0, stranger.requestCount)
    }
}
