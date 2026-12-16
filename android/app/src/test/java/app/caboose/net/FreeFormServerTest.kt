package app.caboose.net

import app.caboose.MockWebServer
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Test

/** A server that somebody types: Caboose finds where its endpoints are, with `/v1` or right under the address. */
class FreeFormServerTest {
    private val list = """{"data":[{"id":"glm","object":"model"}]}"""
    private val words = MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"choices\":[{\"delta\":{\"content\":\"OK\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")

    /** A server that answers only at [root]: its list at `root/models`, its chats at `root/chat/completions`. */
    private fun server(root: String) = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = when (request.path) {
                "$root/models" -> MockResponse().setBody(list)
                "$root/chat/completions" -> words
                else -> MockResponse().setResponseCode(404).setBody("""{"error":"Not found"}""")
            }
        }
    }

    private fun lookAndChat(root: String, typed: String): Pair<Checked, List<String>> = server(root).use { s ->
        val at = s.url(typed).toString().trimEnd('/')
        runBlocking {
            val c = Rh(ModelServer("", at)).look()
            val saved = ModelServer("x", at, paths = (c as? Checked.Listed)?.paths.orEmpty())
            if (c is Checked.Listed) Rh(saved).chat("glm", JsonArray(emptyList()), null, "s") { }
            c to List(s.requestCount) { s.takeRequest().path!! }
        }
    }

    @Test fun aServerWithV1KeepsTheUsualPaths() {
        val (c, asked) = lookAndChat("/v1", "/")
        assertTrue(c is Checked.Listed); assertEquals(emptyMap<String, String>(), (c as Checked.Listed).paths)
        // A list of names only is followed by questions about the program behind it, see HomeReader.
        assertEquals("/v1/models", asked.first()); assertEquals("/v1/chat/completions", asked.last()); assertFalse("/models" in asked)
    }

    @Test fun aServerWithoutV1IsFoundAndKeptSo() {
        val (c, asked) = lookAndChat("/api/paas/v4", "/api/paas/v4")
        assertEquals("/models", (c as Checked.Listed).paths[ModelServer.LIST]); assertEquals("/chat/completions", c.paths[ModelJob.Chat.key])
        assertEquals(listOf("/api/paas/v4/v1/models", "/api/paas/v4/models"), asked.take(2)); assertEquals("/api/paas/v4/chat/completions", asked.last())
    }

    @Test fun anAddressWithNoServerSaysSo() {
        val (c, asked) = lookAndChat("/elsewhere", "/")
        assertEquals(Checked.NoList, c); assertEquals("it looked in both places", listOf("/v1/models", "/models"), asked)
    }

    @Test fun aKnownServiceIsNeverAskedWithoutV1() = server("/x").use { s ->
        ServiceBuild.base = s.url("/").toString().trimEnd('/')
        try { assertEquals(Checked.NoList, runBlocking { Rh(ModelServer("", Service.of("mistral")!!.api, key = "k")).look() }); assertEquals(1, s.requestCount) } finally { ServiceBuild.base = "" }
    }
}
