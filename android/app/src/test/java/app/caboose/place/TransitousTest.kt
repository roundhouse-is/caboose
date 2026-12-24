package app.caboose.place

import app.caboose.MockWebServer
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** What is read from an answer, and when nobody is asked. The server is one of the test. */
class TransitousTest {
    private val due = Instant.parse("2026-03-17T10:20:00Z"); private val hour = 3_600_000L; private val now = due.toEpochMilli()
    private fun trip(s: Int, a: String, b: String) = """{"duration":$s,"startTime":"2026-03-17T$a:00Z","endTime":"2026-03-17T$b:00Z","legs":[]}"""
    private fun said(code: Int, body: String = "", after: String? = null, way: Way = Way.TRANSIT): Pair<Transitous.Reply, Int> = MockWebServer().use { m ->
        m.start(); m.enqueue(MockResponse().setResponseCode(code).setBody(body).apply { after?.let { setHeader("Retry-After", it) }; if (code == 302) setHeader("Location", m.url("/elsewhere").toString()) })
        runBlocking { Transitous(m.url("/").toString()).ask("54.336,10.140", "54.320,10.140", due, way) } to m.requestCount
    }

    @Test fun theLastOneThatIsThereOnTimeCounts() {
        val body = """{"direct":[${trip(4000, "09:00", "10:06")}],"itineraries":[${trip(1200, "09:30", "09:50")},${trip(1441, "09:50", "10:14")},${trip(600, "10:15", "10:25")}]}"""
        assertEquals(Transitous.Reply.Found(Way.TRANSIT, 25, 30), said(200, body).first)
        assertEquals("on foot", Transitous.Reply.Found(Way.WALK, 67, 67), said(200, body, way = Way.WALK).first)
        assertEquals("nothing goes, so they send the way on foot", Transitous.Reply.Found(Way.WALK, 67, 67), said(200, body.replace("\"itineraries\"", "\"x\"")).first)
        assertEquals("only later ones", Transitous.Reply.Nothing, said(200, """{"direct":[],"itineraries":[${trip(600, "10:15", "10:25")}]}""").first)
    }
    /** What they really sent for two railway stations, see transitous-plan.json. The last train of six that is there by 14:20 goes at 14:04. */
    @Test fun aRealAnswerIsRead() {
        val body = java.io.File("src/test/resources/transitous-plan.json").readText(); val by = Instant.parse("2026-12-24T14:20:00Z")
        fun ask(way: Way, due: Instant = by) = MockWebServer().use { m -> m.start(); m.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(body)); runBlocking { Transitous(m.url("/").toString()).ask("52.525,13.369", "52.510,13.435", due, way) } }
        assertEquals(Transitous.Reply.Found(Way.TRANSIT, 14, 16), ask(Way.TRANSIT)); assertEquals(Transitous.Reply.Found(Way.WALK, 79, 79), ask(Way.WALK))
        assertEquals("the train of 14:04 is too late", Transitous.Reply.Found(Way.TRANSIT, 16, 17), ask(Way.TRANSIT, by.minusSeconds(180)))
    }
    @Test fun whatCannotBeReadIsNoAnswerAndIsNotAskedTwice() {
        for ((code, body) in listOf(200 to "", 200 to "[]", 200 to "<html>", 200 to """{"direct":[{"duration":"x"}]}""", 400 to "{}", 404 to "", 302 to "")) assertEquals("$code $body", Transitous.Reply.Nothing to 1, said(code, body))
        // With a second address to try, the connection breaks after the request went out: the library would send it again.
        val twoAddresses = app.caboose.net.Http.client.newBuilder().dns { java.net.InetAddress.getByName("127.0.0.1").let { a -> listOf(a, java.net.InetAddress.getByAddress("second", a.address)) } }.build()
        MockWebServer().use { m -> m.start(); repeat(3) { m.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST)) }
            assertEquals(Transitous.Reply.Nothing, runBlocking { Transitous(m.url("/").toString(), twoAddresses).ask("54.336,10.140", "54.320,10.140", due, Way.CAR) }); assertEquals(1, m.requestCount) }
    }
    @Test fun theyNameAPauseOrNot() {
        assertEquals(Transitous.Reply.Pause(120), said(429, after = "120").first); assertEquals(Transitous.Reply.Pause(null), said(429).first); assertEquals(Transitous.Reply.Pause(null) to 1, said(503)); assertEquals(Transitous.Reply.Pause(null), said(403).first)
    }

    @Test fun onceForABookingAndTenInADay() {
        var b = TransitousBook(); for (i in 0 until 10) { assertTrue(b.may("w$i", "b$i", now + i, false)); b = TransitousBook.of(b.began("w$i", "b$i", now + i).text, now) }
        assertEquals("the eleventh", false, b.may("w11", "b11", now + hour, false)); assertEquals("nor by a tap", false, b.may("w11", "b11", now + hour, true))
        assertEquals("with the clock put back", false, b.may("w11", "b11", now - 5 * hour, false)); assertEquals("a day later", true, b.may("w11", "b11", now + 25 * hour, false))
        assertEquals("asked before", false, b.may("w1", "b1", now + 25 * hour, false)); assertEquals("the person may", true, b.may("w1", "b1", now + 25 * hour, true))
        val one = TransitousBook().began("w@1", "b", now); assertEquals("another place of the same booking", false, one.may("w@2", "b", now + 599_000, true)); assertEquals(true, one.may("w@2", "b", now + 600_000, true))
    }
    @Test fun aPauseDoublesToADay() {
        var b = TransitousBook(); val got = ArrayList<Long>(); repeat(7) { b = TransitousBook.of(b.ended(Transitous.Reply.Pause(null), now).text, now); got += (b.pause - now) / hour }
        assertEquals(listOf(1L, 2L, 4L, 8L, 16L, 24L, 24L), got); assertEquals(false, b.may("w", "b", now + 23 * hour, true)); assertEquals(true, b.may("w", "b", now + 24 * hour, false))
        assertEquals("they name it", 7_200_000L, TransitousBook().ended(Transitous.Reply.Pause(7200), now).pause - now); assertEquals("never less than ten minutes", 600_000L, TransitousBook().ended(Transitous.Reply.Pause(0), now).pause - now)
        assertEquals(0, b.ended(Transitous.Reply.Found(Way.WALK, 1, 1), now).step)
    }
    @Test fun aBookThatCannotBeReadCountsAsFull() { assertEquals(false, TransitousBook.of("{broken", now).may("w", "b", now, true)); assertEquals(false, TransitousBook.readable("{broken")); assertEquals(true, TransitousBook.readable(TransitousBook().text)); assertEquals(true, TransitousBook.of(null, now).may("w", "b", now, false)) }
}
