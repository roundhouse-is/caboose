package app.caboose.mem

import app.caboose.data.Settings
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class MemClientTest {
    private lateinit var srv: MockWebServer
    private fun base() = srv.url("/").toString().trimEnd('/')
    private fun cfg(on: Boolean = true) = Settings(memOn = on, memUrl = base(), memKey = "nmem_testkey")

    @Before fun up() { srv = MockWebServer(); srv.start() }
    @After fun down() { srv.shutdown() }

    @Test fun searchSendsKeyBothWaysAndParsesHits() = runBlocking {
        srv.enqueue(MockResponse().setBody("""[{"memory":{"id":"m1","title":"Tokens","content":"Keep tokens on the phone"},"similarity_score":0.9},{"memory":null}]"""))
        val hits = MemClient(base(), "nmem_testkey").search("tokens", 3)
        val r = srv.takeRequest()
        assertEquals("/memories/search", r.path)
        assertEquals("Bearer nmem_testkey", r.getHeader("Authorization"))
        assertEquals("nmem_testkey", r.getHeader("X-NMEM-API-Key"))
        val body = Json.parseToJsonElement(r.body.readUtf8()).jsonObject
        assertEquals("tokens", body["query"]!!.jsonPrimitive.content)
        assertFalse("default space only", body.containsKey("space_id"))
        assertEquals(listOf(MemHit("m1", "Tokens", "Keep tokens on the phone")), hits)
    }

    @Test fun aMalformedAddressIsUnreachableAndNotACrash() = runBlocking {
        assertEquals(MemStatus.Unreachable, MemHub.check(Settings(memOn = true, memUrl = "https://mem. example. net", memKey = "k")))
    }

    @Test fun saveDecisionWritesTypeDecisionAndReturnsId() = runBlocking {
        srv.enqueue(MockResponse().setBody("""{"action":"created","memory":{"id":"abc123"}}"""))
        val id = MemClient(base(), "k").saveDecision("Keep tokens", "On the phone.")
        val r = srv.takeRequest()
        assertEquals("POST", r.method); assertEquals("/memories", r.path)
        val b = Json.parseToJsonElement(r.body.readUtf8()).jsonObject
        assertEquals("decision", b["unit_type"]!!.jsonPrimitive.content)
        assertEquals("Keep tokens", b["title"]!!.jsonPrimitive.content)
        assertEquals("abc123", id)
    }

    @Test fun deleteUsesTheId() = runBlocking {
        srv.enqueue(MockResponse().setBody("{}"))
        MemClient(base(), "k").delete("abc 1")
        val r = srv.takeRequest(); assertEquals("DELETE", r.method); assertEquals("/memories/abc+1", r.path)
    }

    @Test fun refusedKeyIsKeyRefused() {
        srv.enqueue(MockResponse().setResponseCode(401))
        val e = runCatching { runBlocking { MemClient(base(), "bad").search("x") } }.exceptionOrNull() as MemException
        assertEquals(MemException.Kind.KeyRefused, e.kind)
        assertFalse(e.message!!.contains("bad"))
    }

    @Test fun deadServerIsUnreachable() {
        val url = base(); srv.shutdown()
        val e = runCatching { runBlocking { MemClient(url, "k").search("x") } }.exceptionOrNull() as MemException
        assertEquals(MemException.Kind.Unreachable, e.kind)
    }

    @Test fun checkReadsWorkingMemoryBecauseHealthNeedsNoKey() = runBlocking {
        srv.enqueue(MockResponse().setBody("""{"status":"ok"}"""))
        srv.enqueue(MockResponse().setResponseCode(403))
        MemHub.check(cfg())
        assertEquals(MemStatus.KeyRefused, MemHub.status.value)
        assertEquals("/health", srv.takeRequest().path); assertEquals("/agent/working-memory", srv.takeRequest().path)
    }

    @Test fun switchOffMeansNoCallsOfAnyKind() = runBlocking {
        val s = cfg(on = false)
        assertNull(MemHub.bundle(s)); assertTrue(MemHub.matches(s, "tokens please").isEmpty()); assertTrue(MemHub.card(s).isEmpty())
        assertEquals(0, srv.requestCount)
    }

    @Test fun bundleIsCappedAndNullWhenDown() = runBlocking {
        srv.enqueue(MockResponse().setBody("""{"content":"${"x".repeat(5000)}"}"""))
        assertEquals(1_200, MemHub.bundle(cfg())!!.length)
        srv.enqueue(MockResponse().setResponseCode(500))
        assertNull(MemHub.bundle(cfg()))
    }

    @Test fun offlineMeansNoAnswerNotAnEmptyOne() = runBlocking {
        assertFalse("switched off", MemHub.read(cfg(on = false)).offline)
        srv.enqueue(MockResponse().setBody("""{"content":""}"""))
        assertEquals(MemHub.Bundle(null, false), MemHub.read(cfg()))
        srv.enqueue(MockResponse().setResponseCode(500))
        assertEquals(MemHub.Bundle(null, true), MemHub.read(cfg()))
    }

    @Test fun aSilentMemHoldsTheFirstMessageForThreeSecondsAtMost() = runBlocking {
        srv.enqueue(MockResponse().setBody("{}").setHeadersDelay(6, java.util.concurrent.TimeUnit.SECONDS))
        val t = System.nanoTime()
        assertNull(MemHub.bundle(cfg()))
        assertTrue((System.nanoTime() - t) / 1_000_000 < 4_500)
    }

    @Test fun stoppingATurnIsNotOffline() = runBlocking {
        srv.enqueue(MockResponse().setBody("{}").setHeadersDelay(2, java.util.concurrent.TimeUnit.SECONDS))
        var got: MemHub.Bundle? = null
        val job = launch(kotlinx.coroutines.Dispatchers.Default) { got = MemHub.read(cfg()) }
        kotlinx.coroutines.delay(300); job.cancelAndJoin()
        assertNull(got)
    }

    @Test fun parsing() {
        assertEquals("Focus", MemParse.workingMemory("""{"content":"Focus"}"""))
        assertEquals("Deep", MemParse.workingMemory("""{"data":{"briefing":"Deep"}}"""))
        assertNull(MemParse.workingMemory("""{"n":1}""")); assertNull(MemParse.workingMemory("not json"))
        assertEquals(listOf("Fix the hang: root cause"), MemParse.cardLines("**Fix the hang**: root cause"))
        // The card has its own title, and a heading alone says nothing.
        assertEquals(listOf("Focus: x", "Open: y"), MemParse.cardLines("# Today\n\n- Focus: x\n- Open: y\n"))
        assertEquals(listOf("Book the train"), MemParse.cardLines("Working Memory -- 2026-12-12\n\n## Focus Areas\n- Book the train"))
        assertEquals(listOf("1. Check the pilot", "2. Book"), MemParse.cardLines("1. **Check** the [pilot](nowledgemem://memory/1)\n   See: [Pilot](nowledgemem://memory/1)\n2. Book"))
        assertEquals(listOf("See: Pilot"), MemParse.cardLines("See: [Pilot](nowledgemem://memory/1)"))
        assertEquals(listOf("Only a heading"), MemParse.cardLines("## Only a heading"))
        assertEquals("Keep tokens on the phone.", MemParse.decisionTitle("Keep tokens on the phone. Because of risk."))
        assertEquals(80, MemParse.decisionTitle("a".repeat(200)).length)
    }
}
