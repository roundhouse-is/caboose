package app.caboose.weather

import app.caboose.MockWebServer
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** MET's terms: an agent that names the app, no new request before Expires, If-Modified-Since after it. */
class MetClientTest {
    private val server = MockWebServer()
    private var now = Instant.parse("2026-12-21T09:02:00Z").toEpochMilli()
    private lateinit var met: MetClient
    private fun http(ms: Long) = DateTimeFormatter.RFC_1123_DATE_TIME.format(Instant.ofEpochMilli(ms).atOffset(ZoneOffset.UTC))
    private fun answer(body: String, expiresIn: Long, modified: String = "Mon, 21 Dec 2026 08:40:00 GMT") =
        MockResponse().setBody(body).setHeader("Content-Type", "application/json").setHeader("Expires", http(now + expiresIn)).setHeader("Last-Modified", modified)

    @Before fun start() { server.start(); met = MetClient({ server.url("/met").toString().trimEnd('/') }, clock = { now }) }
    @After fun stop() = server.shutdown()

    @Test fun aFreshAnswerIsUsedAgainWithoutAsking() = runBlocking {
        server.enqueue(answer("""{"a":1}""", 30 * 60_000L))
        assertEquals("""{"a":1}""", met.forecast(59.91273, 10.74609))
        val r = server.takeRequest()
        assertEquals("/met/weatherapi/locationforecast/2.0/complete?lat=59.91&lon=10.75", r.path)
        val agent = r.getHeader("User-Agent").orEmpty()
        assertTrue(agent, agent.startsWith("Caboose/") && "https://caboose.roundhouse.is/" in agent)
        assertNull(r.getHeader("If-Modified-Since"))
        now += 20 * 60_000L
        assertEquals("""{"a":1}""", met.forecast(59.9102, 10.7497))
        assertEquals(1, server.requestCount)
    }

    @Test fun anOldAnswerIsAskedForWithItsDate() = runBlocking {
        server.enqueue(answer("""{"a":1}""", 10 * 60_000L))
        met.forecast(59.91, 10.75); server.takeRequest()
        now += 11 * 60_000L
        server.enqueue(MockResponse().setResponseCode(304).setHeader("Expires", http(now + 30 * 60_000L)))
        assertEquals("""{"a":1}""", met.forecast(59.91, 10.75))
        assertEquals("Mon, 21 Dec 2026 08:40:00 GMT", server.takeRequest().getHeader("If-Modified-Since"))
        // The 304 gave a new Expires, so nothing is asked before it.
        now += 20 * 60_000L
        assertEquals("""{"a":1}""", met.forecast(59.91, 10.75))
        assertEquals(2, server.requestCount)
        now += 11 * 60_000L
        server.enqueue(answer("""{"a":2}""", 30 * 60_000L, "Mon, 21 Dec 2026 09:40:00 GMT"))
        assertEquals("""{"a":2}""", met.forecast(59.91, 10.75))
        assertEquals("Mon, 21 Dec 2026 08:40:00 GMT", server.takeRequest().getHeader("If-Modified-Since"))
    }

    @Test fun eachPlaceHasItsOwnAnswer() = runBlocking {
        server.enqueue(answer("""{"a":1}""", 30 * 60_000L)); server.enqueue(answer("""{"b":1}""", 30 * 60_000L))
        assertEquals("""{"a":1}""", met.forecast(59.91, 10.75))
        assertEquals("""{"b":1}""", met.forecast(41.62, -88.21))
        assertEquals(2, server.requestCount)
    }

    @Test fun aRefusalOrAnErrorIsAFault() = runBlocking {
        for (code in listOf(403, 429, 500)) {
            server.enqueue(MockResponse().setResponseCode(code).setBody("no"))
            assertThrows("$code", MetFault::class.java) { runBlocking { met.forecast(10.0 + code / 100.0, 10.0) } }
        }
    }
}
