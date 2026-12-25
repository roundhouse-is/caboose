package app.caboose

import app.caboose.agent.Closing
import app.caboose.agent.Fixtures
import app.caboose.agent.Tier
import app.caboose.agent.ToolRegistry
import app.caboose.data.one
import app.caboose.net.ChatEvent
import app.caboose.net.Rh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit

/** The tests hold on a machine where another program sends `GET /` to every new port. */
class MockWebServerTest {
    private val http = OkHttpClient()
    private fun get(s: MockWebServer, path: String) = http.newCall(Request.Builder().url(s.url(path)).build()).execute().use { it.code to it.body.string() }
    private fun probe(s: MockWebServer) = get(s, "/").first
    private fun chat(s: MockWebServer): String {
        val out = StringBuilder()
        runBlocking { Rh(one(url = s.url("/").toString(), key = "k"), quietMs = NO_LOOK).chat("m", JsonArray(emptyList()), null, "s") { if (it is ChatEvent.Delta) out.append(it.text) } }
        return out.toString()
    }
    private fun words(text: String) = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"$text\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")

    @Test(timeout = 20_000) fun aProbeTakesNoAnswerBeforeBetweenAndAfterRequests() = MockWebServer().use { s ->
        s.enqueue(words("one")); s.enqueue(words("two"))
        assertEquals(404, probe(s)); assertEquals("one", chat(s))
        assertEquals(404, probe(s)); assertEquals("two", chat(s))
        assertEquals(404, probe(s))
        assertEquals(2, s.requestCount)
        repeat(2) { assertEquals("POST /v1/chat/completions HTTP/1.1", s.takeRequest().requestLine) }
        assertNull(s.takeRequest(0, TimeUnit.MILLISECONDS))
    }

    /** The second answer was taken while the app waited for the first, and the app then waited for ever. */
    @Test(timeout = 20_000) fun aProbeDuringARequestLeavesTheNextAnswer() = MockWebServer().use { s ->
        s.enqueue(MockResponse().setResponseCode(400).setBody("{\"error\":{\"message\":\"tool_choice\"}}").setHeadersDelay(500, TimeUnit.MILLISECONDS))
        s.enqueue(words("Fine."))
        val tools = ToolRegistry.render(listOf(Fixtures.tool("web_search")), Tier.Full); val out = StringBuilder()
        runBlocking {
            val closing = launch(Dispatchers.IO) {
                Closing.run(Rh(one(url = s.url("/").toString(), key = "k"), quietMs = NO_LOOK), "m", emptyList(), tools, "s", "interactive", null, emptyList()) { if (it is ChatEvent.Delta) out.append(it.text) }
            }
            s.takeRequest(); probe(s)
            closing.join()
        }
        assertEquals("Fine.", out.toString()); assertEquals(2, s.requestCount)
    }

    @Test(timeout = 20_000) fun aProbeDoesNotReachTheTestsOwnDispatcher() = MockWebServer().use { s ->
        val seen = java.util.Collections.synchronizedList(mutableListOf<String?>())
        s.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse { seen += request.path; return MockResponse().setBody("page") } }
        assertEquals(404, probe(s)); assertEquals(200 to "page", get(s, "/page")); assertEquals(404, probe(s))
        assertEquals(listOf<String?>("/page"), seen)
    }

    @Test(timeout = 20_000) fun aRequestWithNoAnswerLeftEndsAtOnce() = MockWebServer().use { s ->
        s.enqueue(MockResponse().setBody("page"))
        assertEquals(200 to "page", get(s, "/page")); assertEquals(500 to "The test has no answer left.", get(s, "/page"))
    }

    /** `localhost` is `[::1]` too. A program that listens there on the same port and says nothing held a test for ever. */
    @Test(timeout = 20_000) fun aSilentProgramAtTheOtherLocalhostIsNotAsked() = MockWebServer().use { s ->
        s.enqueue(MockResponse().setBody("page")); s.start()
        val url = s.url("/page"); assertEquals("127.0.0.1", url.host)
        runCatching { ServerSocket(url.port, 1, InetAddress.getByName("::1")) }.getOrNull().use { assertEquals(200 to "page", get(s, "/page")) }
    }
}
