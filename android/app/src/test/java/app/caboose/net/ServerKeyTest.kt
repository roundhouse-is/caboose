package app.caboose.net

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class ServerKeyTest {
    private fun ask(stored: String, vararg replies: MockResponse): MockWebServer {
        val srv = MockWebServer(); srv.start(); replies.forEach(srv::enqueue)
        runCatching { runBlocking { McpClient(srv.url("/mcp").toString(), stored).tools() } }
        return srv
    }

    @Test fun aNamedHeaderCarriesTheKeyAsTyped() {
        val srv = ask(ServerKey.store("X-Api-Key", " abc "), MockResponse().setResponseCode(500))
        val r = srv.takeRequest(); srv.shutdown()
        assertEquals("abc", r.getHeader("X-Api-Key")); assertNull(r.getHeader("Authorization"))
    }

    @Test fun withoutANameTheKeyIsABearerToken() {
        val srv = ask(ServerKey.store("", "abc"), MockResponse().setResponseCode(500))
        assertEquals("Bearer abc", srv.takeRequest().getHeader("Authorization")); srv.shutdown()
    }

    @Test fun aNamedKeyFollowsNoRedirect() {
        val srv = ask("X-Api-Key: abc", MockResponse().setResponseCode(307).setHeader("Location", "/other"), MockResponse().setResponseCode(500))
        assertEquals(1, srv.requestCount); srv.shutdown()
    }

    @Test fun storedFormsRoundTrip() {
        assertNull(ServerKey.of("")); assertEquals("", ServerKey.store("", ""))
        assertEquals(ServerKey("X-Api-Key", "a: b"), ServerKey.of(ServerKey.store("X-Api-Key:", "a: b")))
        assertEquals("Bearer a:b", ServerKey.of("a:b")!!.value)
    }

    @Test fun badFieldsAreCaughtBeforeSaveAndTheKeyIsNotRepeated() {
        assertNull(ServerKey.problem("", "")); assertNull(ServerKey.problem("X-Api-Key", "abc"))
        listOf("X Api" to "secret", "Host" to "secret", "X-Api-Key" to "", "X-Api-Key" to "sec\nret").forEach { (h, k) ->
            val p = ServerKey.problem(h, k)
            assertNotNull("$h", p); assertFalse(p!!.contains("secret"))
        }
        assertFalse(ServerKey("X-Api-Key", "secret").toString().contains("secret"))
    }
}
