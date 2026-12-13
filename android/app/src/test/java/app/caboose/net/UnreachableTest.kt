package app.caboose.net

import app.caboose.data.Settings
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

/** A message may go back to the queue only when the gateway cannot have seen it. */
class UnreachableTest {
    private fun fail(url: String): Throwable = runBlocking {
        runCatching { Rh(Settings(url = url, key = "k")).chat("m", JsonArray(emptyList()), null, "s") { } }.exceptionOrNull()!!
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
}
