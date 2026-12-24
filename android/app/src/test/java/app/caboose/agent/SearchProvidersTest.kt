package app.caboose.agent

import app.caboose.data.SearchLogin
import app.caboose.data.Settings
import app.caboose.ui.searchReady
import app.caboose.ui.searchState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import app.caboose.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class SearchProvidersTest {
    private val srv = MockWebServer()
    private var answer = MockResponse().setBody("{}")
    private val seen = java.util.concurrent.CopyOnWriteArrayList<RecordedRequest>()
    private val http = OkHttpClient()

    @Before fun up() {
        srv.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse { if (request.path!!.contains("search")) seen += request; return answer } }
        srv.start()
    }
    @After fun down() = srv.shutdown()

    private fun ask(k: SearchKind, body: String, key: String = "k-1"): List<Builtins.Hit> = runBlocking {
        answer = MockResponse().setBody(body); SearchProvider(k, SearchLogin(srv.url("/base/").toString(), key), http).hits(" heat pump ")
    }
    private fun why(k: SearchKind, r: MockResponse, key: String = "k-1"): String = runBlocking {
        answer = r; try { SearchProvider(k, SearchLogin(srv.url("/").toString(), key), http).hits("q"); "" } catch (e: SearchFault) { e.why }
    }

    @Test fun kagi() {
        val h = ask(SearchKind.Kagi, """{"meta":{},"data":{"search":[{"url":"https://a.example/1","title":"A","snippet":"<strong>Heat</strong> pumps, today&#39;s"},{"url":"","title":"No address"}],"news":[{"url":"https://n.example"}]}}""")
        assertEquals(listOf(Builtins.Hit("A", "https://a.example/1", "Heat pumps, today's", service = "Kagi")), h)
        val r = seen.single(); assertEquals("/base/search", r.path); assertEquals("POST", r.method); assertEquals("Bearer k-1", r.getHeader("Authorization"))
        assertEquals("heat pump", Json.parseToJsonElement(r.body.readUtf8()).jsonObject["query"]!!.jsonPrimitive.content)
    }
    @Test fun tavily() {
        assertEquals("text", ask(SearchKind.Tavily, """{"results":[{"url":"https://a.example/1","title":"A","content":"text","score":0.9}]}""").single().snippet)
        val b = Json.parseToJsonElement(seen.single().body.readUtf8()).jsonObject; assertEquals(6, b["max_results"]!!.jsonPrimitive.int)
    }
    @Test fun staan() {
        assertEquals("https://a.example/1", ask(SearchKind.Staan, """{"web":{"results":[{"url":"https://a.example/1","title":"A","snippet":"s"}]}}""").single().url)
        val u = seen.single().requestUrl!!; assertEquals("/base/search/web", u.encodedPath); assertEquals("heat pump", u.queryParameter("q"))
        assertEquals("de-de", SearchProvider.market("de")); assertEquals("en-gb", SearchProvider.market("ml"))
    }
    @Test fun searxngNeedsNoKey() {
        assertEquals("c", ask(SearchKind.Searxng, """{"results":[{"url":"https://a.example/1","title":"A","content":"c"}]}""", key = "").single().snippet)
        val r = seen.single(); assertNull(r.getHeader("Authorization")); assertEquals("json", r.requestUrl!!.queryParameter("format"))
    }
    @Test fun nothingFoundIsNotAFaultButAnotherFormatIs() {
        assertTrue(ask(SearchKind.Tavily, """{"results":[]}""").isEmpty())
        assertEquals("its answer had no results list", why(SearchKind.Kagi, MockResponse().setBody("""{"results":[]}""")))
        assertEquals("its answer could not be read", why(SearchKind.Searxng, MockResponse().setBody("<html>")))
    }
    @Test fun faultsAreInPlainWordsAndNeverHoldTheKey() {
        assertEquals("it did not accept the key", why(SearchKind.Kagi, MockResponse().setResponseCode(401).setBody("k-1 is bad")))
        assertTrue(why(SearchKind.Searxng, MockResponse().setResponseCode(403), key = "").contains("json"))
        assertEquals("there is no credit left", why(SearchKind.Tavily, MockResponse().setResponseCode(432)))
        assertEquals("there were too many searches at once", why(SearchKind.Staan, MockResponse().setResponseCode(429)))
        assertEquals("it needs a key", why(SearchKind.Kagi, MockResponse(), key = ""))
        assertEquals("the key has a character that does not belong there", why(SearchKind.Kagi, MockResponse(), key = "a\u2026b"))
        runBlocking { try { SearchProvider(SearchKind.Searxng, SearchLogin("not an address"), http).hits("q"); fail() } catch (e: SearchFault) { assertEquals("its address is not valid", e.why) } }
        assertFalse(SearchLogin("https://a", "secret").toString().contains("secret"))
    }
    @Test fun aServiceThatFailsIsAskedOnceAndTold() = runBlocking {
        var calls = 0; val usual = Builtins.Hit("Usual", "https://u.example", "", service = "Parallel")
        val s = Settings(searchBy = "kagi", searchLogins = mapOf("kagi" to SearchLogin(key = "k")))
        val by = Searching(s, call = { k, _, _, _ -> if (k == SearchKind.Kagi) { calls++; throw SearchFault("it did not accept the key", refused = true, kind = SearchFaultKind.KeyRefused) } else { assertEquals(SearchKind.Parallel, k); listOf(usual) } })
        assertEquals(usual, by.hits("q").single())
        assertEquals(1, calls); assertEquals("Kagi did not accept the key, so Parallel answered.", by.trace!!.note)
        assertTrue(by.notes().isNotEmpty())
        val fine = Searching(Settings(), call = { _, _, _, _ -> throw CancellationException() })
        try { fine.hits("q"); fail() } catch (e: CancellationException) { }
    }
    @Test fun theChoiceIsKeptWithAKeyPerService() {
        val m = mapOf("kagi" to SearchLogin(key = "a"), "searxng" to SearchLogin("https://s.example"))
        assertEquals(m, SearchLogin.read(SearchLogin.write(m))); assertTrue(SearchLogin.read("broken").isEmpty())
        val s = Settings(searchBy = "kagi", searchLogins = m)
        assertEquals("Kagi", searchState(s)); assertEquals("Free, nothing to set up", searchState(s.copy(searchBy = "gone"))); assertEquals("Tavily", searchState(s.copy(searchBy = "tavily")))
        assertEquals("the key stays when the address is the same", "a", SearchLogin.restored(mapOf("kagi" to ""), m)["kagi"]!!.key)
        assertEquals("a key never goes to another address", "", SearchLogin.restored(mapOf("kagi" to "https://else.example"), m)["kagi"]!!.key)
    }
    @Test fun savingNeedsWhatTheServiceNeeds() {
        assertTrue(searchReady(SearchKind.Kagi, "", true)); assertFalse(searchReady(SearchKind.Kagi, "", false))
        assertFalse(searchReady(SearchKind.Searxng, "", true)); assertTrue(searchReady(SearchKind.Searxng, "http://10.0.0.2:8080", false))
    }
}
