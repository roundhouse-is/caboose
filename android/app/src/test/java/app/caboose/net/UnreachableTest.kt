package app.caboose.net

import app.caboose.data.Settings
import app.caboose.data.one
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import okhttp3.mockwebserver.MockResponse
import app.caboose.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

/** A message may go back to the queue only when the gateway cannot have seen it. */
class UnreachableTest {
    private fun fail(url: String): Throwable = runBlocking {
        runCatching { Rh(one(url = url, key = "k")).chat("m", JsonArray(emptyList()), null, "s") { } }.exceptionOrNull()!!
    }

    @Test fun aRefusedConnectionIsUnreachable() {
        val s = MockWebServer().apply { start() }; val url = s.url("/").toString(); s.shutdown()
        assertTrue(fail(url) is Unreachable)
    }
    @Test fun aNameThatDoesNotResolveIsUnreachable() = assertTrue(fail("http://gateway.invalid") is Unreachable)

    @Test fun aConnectionLostAfterTheRequestWasSentIsNot() = MockWebServer().use { s ->
        repeat(4) { s.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)) }
        val e = fail(s.url("/").toString())
        assertTrue(e is IOException); assertFalse(e is Unreachable)
        assertTrue(s.requestCount >= 1)
    }
    @Test fun anAnswerWithAnErrorIsNot() = MockWebServer().use { s ->
        s.enqueue(MockResponse().setResponseCode(503).setBody("busy"))
        val e = fail(s.url("/").toString())
        assertTrue(e is RhException); assertEquals(503, (e as RhException).code)
    }

    /** Takes one request, sends [answer], then says nothing more. With [gone] it also stops listening, as when the network drops under a VPN. */
    private fun silent(answer: String, gone: Boolean, then: (String) -> Throwable?): Throwable? {
        val srv = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1")); val held = mutableListOf<java.net.Socket>()
        val t = kotlin.concurrent.thread(isDaemon = true) {
            runCatching {
                fun next() = srv.accept().also { held += it }.let { it to it.getInputStream().bufferedReader().readLine() }
                val c = generateSequence(::next).first { (_, line) -> line?.startsWith("GET / ") != true }.first // another program on the machine may ask first
                c.getOutputStream().apply { write(answer.toByteArray()); flush() }
                if (gone) srv.close() else while (true) held += srv.accept()
            }
        }
        return try { then("http://127.0.0.1:${srv.localPort}") } finally { srv.close(); held.forEach { it.close() }; t.join(2000) }
    }
    private fun quick(url: String, got: MutableList<ChatEvent> = mutableListOf()) = runBlocking {
        kotlinx.coroutines.withTimeoutOrNull(6_000) { runCatching { Rh(one(url = url, key = "k"), quietMs = 200).chat("m", JsonArray(emptyList()), null, "s") { got += it } }.exceptionOrNull() }
    }
    private val head = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n\r\n"

    @Test(timeout = 15_000) fun aGatewayThatGoesAwayBeforeItAnswersIsUnreachable() = assertTrue(silent("", gone = true) { quick(it) } is Unreachable)

    @Test(timeout = 15_000) fun aGatewayThatGoesAwayMidAnswerEndsTheAnswer() {
        val got = mutableListOf<ChatEvent>()
        val e = silent(head + "data: {\"choices\":[{\"delta\":{\"content\":\"Hel\"}}]}\n\n", gone = true) { quick(it, got) }
        assertTrue("$e", e is IOException); assertFalse(e is Unreachable); assertEquals(listOf<ChatEvent>(ChatEvent.Delta("Hel")), got)
    }
    /** Thinking for a long time is not a fault while new connections are still taken, even ones that get no answer. */
    @Test(timeout = 15_000) fun aSlowGatewayIsLeftAlone() = assertNull(silent("", gone = false) { quick(it) })

    @Test(timeout = 5_000) fun stopEndsAnAnswerThatWentSilent() {
        silent(head + "data: {\"choices\":[{\"delta\":{\"content\":\"Hel\"}}]}\n\n", gone = false) { url ->
            runBlocking {
                val first = kotlinx.coroutines.CompletableDeferred<Unit>()
                val j = launch(Dispatchers.Default) { Rh(one(url = url, key = "k")).chat("m", JsonArray(emptyList()), null, "s") { first.complete(Unit) } }
                first.await(); kotlinx.coroutines.delay(300) // until the next read is waiting
                j.cancelAndJoin()
            }
            null
        }
    }
}
