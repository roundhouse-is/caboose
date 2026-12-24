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
import okhttp3.RequestBody.Companion.toRequestBody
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

    @Test fun memAndASearchServerSayWhereTheySendUs() {
        val to = away.removeSuffix("/taken")
        sent("$to/memories/search", 301)
        val mem = runCatching { runBlocking { MemClient(base, "nmem_testkey").search("tides") } }.exceptionOrNull()
        assertTrue("$mem", mem is MemException && "to $to." in mem.message.orEmpty())
        sent("$to/search", 301)
        val search = runCatching { runBlocking { SearchProvider(SearchKind.Searxng, SearchLogin(base, "k"), http).hits("tides") } }.exceptionOrNull()
        assertTrue("$search", search is SearchFault && "to $to." in search.why && !search.refused)
        // A server cannot write this header itself.
        home.enqueue(MockResponse().setResponseCode(304).setHeader("X-Caboose-Elsewhere", away))
        val forged = runCatching { runBlocking { MemClient(base, "nmem_testkey").search("tides") } }.exceptionOrNull()
        assertEquals("Mem answered 304.", forged?.message)
        assertEquals(0, stranger.requestCount)
    }

    /** Red while a POST went on as a GET, whose answer looked like success. */
    @Test fun aPostStaysAPostOrIsNotSentOn() {
        for (code in listOf(301, 302)) {
            sent("$away/memories", code)
            val e = runCatching { runBlocking { MemClient(base, "").save("The rope came on Monday.") } }.exceptionOrNull()
            assertTrue("$e", e is MemException && "to $away." in e.message.orEmpty())
            sent("$away/v1/chat/completions", code)
            val m = runBlocking { Rh(app.caboose.data.ModelServer("x", base)).test("m") }
            assertEquals("The server sends Caboose on to $away. If that is its address now, enter it in Settings.", m)
        }
        assertEquals(0, stranger.requestCount)
        val post = okhttp3.Request.Builder().url("http://mem.example/memories").post("{}".toRequestBody()).build()
        fun led(to: String, code: Int, was: okhttp3.Request = post) =
            SameHost.led(was.url, okhttp3.Response.Builder().request(was).protocol(okhttp3.Protocol.HTTP_1_1).message("").code(code).header("Location", to).build(), strict = false)
        // OkHttp sends the same request again after a 308.
        for (code in listOf(301, 302)) led("https://mem.example/memories", code).let { assertEquals(308 to "https://mem.example/memories", it.code to it.header("Location")) }
        for (to in listOf("https://www.mem.example/memories", "/memories/")) led(to, 301).let { assertEquals(to, 301 to null, it.code to it.header("Location")) }
        assertEquals("a 303 asks for a GET", "/done", led("/done", 303).header("Location"))
        assertEquals("/there", led("/there", 301, okhttp3.Request.Builder().url("http://mem.example/a").build()).header("Location"))
    }

    /** Red while a 307 or 308 took the conversation to the other host. */
    @Test fun aConversationDoesNotLeaveItsHost() {
        for (code in listOf(307, 308)) {
            stranger.enqueue(MockResponse().setBody("{}"))
            sent("$away/v1/chat/completions", code)
            val m = runBlocking { Rh(app.caboose.data.ModelServer("x", base)).test("m") }
            assertEquals("The server sends Caboose on to $away. If that is its address now, enter it in Settings.", m)
        }
        assertEquals(0, stranger.requestCount)
        assertEquals(listOf("POST", "POST"), List(2) { home.takeRequest().method })
        val post = okhttp3.Request.Builder().url("http://mem.example/memories").post("{}".toRequestBody()).build()
        fun led(to: String, was: okhttp3.Request = post) =
            SameHost.led(was.url, okhttp3.Response.Builder().request(was).protocol(okhttp3.Protocol.HTTP_1_1).message("").code(307).header("Location", to).build(), strict = false).header("Location")
        for (to in listOf("https://mem.example/memories", "/there")) assertEquals(to, led(to))
        assertNull(led("https://www.mem.example/memories"))
        assertNull("never back to http", led("http://mem.example/memories", post.newBuilder().url("https://mem.example/memories").build()))
        assertEquals("a question without a body goes on", "https://other.example/", led("https://other.example/", okhttp3.Request.Builder().url("http://mem.example/a").build()))
    }

    /** Red while OkHttp followed one 307 after the other. The iPhone sends it on once too, see RedirectChainTests. */
    @Test fun aPostIsSentOnOnce() {
        sent("/one"); sent("/two"); home.enqueue(MockResponse().setBody("{}"))
        val e = runCatching { runBlocking { MemClient(base, "").save("The rope came on Monday.") } }.exceptionOrNull()
        assertEquals("$e", 307, (e as? MemException)?.code)
        assertEquals(2, home.requestCount)
        home.takeRequest(); assertEquals("/one", home.takeRequest().path)
        sent("/one", 307); sent("/two", 307)
        assertEquals("The server sends Caboose on to $base/two and gives no answer. Its settings need a look.", runBlocking { Rh(app.caboose.data.ModelServer("x", base)).test("m") })
    }

    /** Red while OkHttp's own rule stood, which drops the key when the scheme changes. */
    @Test fun aKeyGoesFromHttpToHttpsOfItsHostAndNeverBack() {
        fun ask(url: String, key: String? = null) = okhttp3.Request.Builder().url(url).apply { key?.let { header("Authorization", it) } }.build()
        val was = ask("http://search.example/search", "Bearer k")
        fun key(from: okhttp3.Request, to: String) = SameHost.keyed(from, ask(to)).header("Authorization")
        assertEquals("Bearer k", key(was, "https://search.example/search"))
        assertNull(key(was, "https://www.search.example/search"))
        assertNull(key(ask("https://search.example/search", "Bearer k"), "http://search.example/search"))
        assertNull(key(ask("http://search.example/search"), "https://search.example/search"))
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
