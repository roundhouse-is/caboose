package app.caboose.net

import app.caboose.MockWebServer
import app.caboose.agent.PageReaders
import app.caboose.agent.SearchKind
import app.caboose.agent.SearchProvider
import app.caboose.data.FakePrefs
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.SearchLogin
import app.caboose.data.Settings
import app.caboose.mail.PlainBox
import app.caboose.mem.MemClient
import app.caboose.realtime.RtProbeWire
import app.caboose.skills.MemSkillsClient
import app.caboose.ui.Pasted
import app.caboose.ui.ServerForm
import app.caboose.ui.ServerLogic
import app.caboose.ui.findHome
import app.caboose.ui.serverCard
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** The shared list `copied-keys.json`, at every door a key goes through: typed in a field, and stored by an earlier version. */
class CopiedKeysTest {
    private val list = Json.parseToJsonElement(javaClass.getResource("/copied-keys.json")!!.readText()).jsonObject
    private val says = list["says"]!!.jsonPrimitive.content
    private fun rows(k: String) = list[k]!!.jsonArray.map { it.jsonObject.mapValues { (_, v) -> v.jsonPrimitive.content } }
    private val bad = rows("bad").map { it.getValue("typed") }

    private val seen = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val srv = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                request.headers.forEach { (_, v) -> seen += v }
                return if (request.path == "/v1/models") MockResponse().setBody("""{"data":[{"id":"m"}]}""") else MockResponse().setResponseCode(404)
            }
        }
        start()
    }
    private val url = srv.url("/").toString().trimEnd('/')
    @After fun down() { srv.shutdown() }

    /** Runs [ask] with every bad key. It ends with a fault that says so, no part of the key is in it, and nothing of the key was sent. */
    private fun refuses(door: String, ask: suspend (String) -> Unit) = bad.forEach { k ->
        val e = runCatching { runBlocking { ask(k) } }.exceptionOrNull()
        assertNotNull("$door took the key", e)
        assertFalse("$door ends the app with $e", e is IllegalArgumentException)
        assertFalse(door, e!!.message.orEmpty().contains("sk-live"))
        assertTrue("$door says: ${e.message}", e.message.orEmpty().contains(says.substringBefore(".").removePrefix("The ")))
        assertFalse(door, seen.any { "sk-live" in it })
    }

    @Test fun everyRequestWithSuchAKeyEndsWithAReason() {
        refuses("a model server") { Rh(ModelServer("a", url, key = it)).models() }
        refuses("a service") { McpClient("$url/mcp", it).tools() }
        refuses("a service with a header of its own") { McpClient("$url/mcp", "X-Api-Key: $it").tools() }
        refuses("Mem") { MemClient(url, it).check() }
        refuses("the skills of Mem") { MemSkillsClient(url, it).list() }
        refuses("a search") { SearchProvider(SearchKind.Brave, SearchLogin(url, it)).hits("turntable") }
        refuses("a search service over MCP") { SearchProvider(SearchKind.Exa, SearchLogin(url, it)).hits("turntable") }
        refuses("a page reader") { PageReaders.read(SearchKind.Firecrawl, SearchLogin(url, it), "https://example.org") }
        refuses("a page reader over MCP") { PageReaders.read(SearchKind.Exa, SearchLogin(url, it), "https://example.org") }
    }

    /** These answer with a value and are asked in the background, where an exception would have nobody to catch it. */
    @Test fun whatRunsByItselfDoesNotThrow() = runBlocking {
        bad.forEach { k ->
            val sv = ModelServer("a", url, key = k)
            assertEquals("asked again once the key is right", Embedded.Busy, Embed(sv, "/v1/embeddings").of("m", listOf("x"), 2_000, "background"))
            assertFalse(Decide(sv, "m").works())
            assertNull(OpenRouter.account(Http.client, url, k).account)
            RtProbeWire.endpoint(sv, 2_000); RtProbeWire.model(sv, "m", 2_000)
        }
        assertFalse(seen.any { "sk-live" in it })
    }

    @Test fun theFieldsOfAModelServerSaySoAndKeepNothing() = runBlocking {
        bad.forEach { k ->
            for (home in listOf(false, true)) {
                val f = ServerForm(null).also { it.url = url; it.key = k }
                if (home) f.findHome() else f.check(Settings(), null)
                assertNull("nothing to save", f.list)
                assertEquals(says, serverCard(f)!!.let { it.title + " " + it.body }.replace("there Copy", "there. Copy"))
                assertEquals("the person can correct it", k, f.key)
            }
        }
        assertFalse(seen.any { "sk-live" in it })
    }

    @Test fun kagiSaysSoToo() = runBlocking { bad.forEach { assertEquals(KagiAuth.KeyCheck.Failed(says), KagiAuth.checkKey(it, "$url/kagi")) } }

    @Test fun theFormOfAServiceSaysSo() = bad.forEach { assertEquals(says, ServerKey.problem("", it)) }

    @Test fun whatCopyingPutAroundAKeyIsTakenOff() = runBlocking {
        rows("clean").forEach { r ->
            val typed = r.getValue("typed"); val key = r.getValue("key"); val name = r.getValue("name")
            assertNull(name, ServerKey.problem("", typed)); assertEquals(name, key, ServerKey.store("", typed)); assertEquals(name, "X-Api-Key: $key", ServerKey.store("X-Api-Key", typed))
            seen.clear()
            val f = ServerForm(null).also { it.url = url; it.key = typed }; f.check(Settings(), null)
            assertNotNull(name, f.list); assertTrue(name, "Bearer $key" in seen)
            val p = Prefs(FakePrefs(), PlainBox()); p.update { it.at(url, typed).copy(memKey = typed) }
            assertEquals(name, key, p.value.key); assertEquals(name, key, p.value.memKey)
            assertTrue(name, KagiAuth.looksLikeKey(typed))
            assertEquals(name, key.replace("sk-live-", "rh_"), Pasted.of(typed.replace("sk-live-", "rh_")).key)
        }
    }
}
