package app.caboose.net

import app.caboose.NO_LOOK
import app.caboose.MockWebServer
import app.caboose.agent.Catalog
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.one
import app.caboose.ui.ServerLogic
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/**
 * OpenCode Go, against a stand-in that holds to what the service was seen to do: without `x-opencode-session` or with a library's
 * user agent it answers 400 before it reads the key, free models answer 403 to other apps, and the usage page tells a key without Go.
 */
class OpenCodeGoTest {
    @After fun reset() { ServiceBuild.base = ""; Catalog.lists.value.keys.forEach { Catalog.forget(it) } }

    private val go = Service.of("opencode-go")!!
    private val models = javaClass.getResource("/servers/opencode-go/models.json")!!.readText()
    private fun sse(vararg data: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(data.joinToString("") { "data: $it\n\n" })
    private val words = sse("""{"choices":[{"delta":{"content":"OK"},"finish_reason":"stop"}]}""", "[DONE]")

    /** The stand-in. [answer] gets the path of a request that passed the gate. */
    private class StandIn(val answer: (RecordedRequest) -> MockResponse) : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val agent = request.getHeader("User-Agent").orEmpty()
            if (request.getHeader("x-opencode-session").isNullOrBlank() || agent.startsWith("okhttp") || agent.isBlank())
                return MockResponse().setResponseCode(400).setBody("""{"type":"error","error":{"type":"BadRequest","message":"Missing session"}}""")
            if (request.getHeader("Authorization") != "Bearer go-key") return MockResponse().setResponseCode(401).setBody("""{"type":"error","error":{"type":"AuthError","message":"Invalid key"}}""")
            return answer(request)
        }
    }

    private fun <T> withGo(answer: (RecordedRequest) -> MockResponse, block: suspend (MockWebServer, ModelServer) -> T): T = MockWebServer().use { s ->
        s.dispatcher = StandIn(answer)
        ServiceBuild.base = s.url("/").toString().trimEnd('/')
        runBlocking { block(s, ModelServer("go", go.api, "OpenCode Go", key = "go-key")) }
    }
    private fun listed(sv: ModelServer) = Catalog.put(sv.id, parseList(models)!!.copy(url = sv.url), keep = false)
    private val usage = """{"rolling":{"status":"ok","percent":3},"weekly":{"status":"ok","percent":1},"monthly":{"status":"ok","percent":1}}"""

    @Test fun theStandInRefusesWhatHasNoSessionOrNoAgentOfItsOwn() = MockWebServer().use { s ->
        s.dispatcher = StandIn { MockResponse().setBody("{}") }
        val http = okhttp3.OkHttpClient()
        fun code(b: okhttp3.Request.Builder) = http.newCall(b.url(s.url("/v1/usage")).header("Authorization", "Bearer go-key").build()).execute().use { it.code }
        assertEquals("a library's agent and no session", 400, code(okhttp3.Request.Builder()))
        assertEquals("no session", 400, code(okhttp3.Request.Builder().header("User-Agent", Http.agent)))
        assertEquals("a library's agent", 400, code(okhttp3.Request.Builder().header("x-opencode-session", "a")))
        assertEquals(200, code(okhttp3.Request.Builder().header("User-Agent", Http.agent).header("x-opencode-session", "a")))
    }

    @Test fun aKeyIsCheckedOnTheUsagePageAndTheListComesWithEverything() = withGo({ r -> MockResponse().setBody(if (r.path!!.endsWith("/v1/usage")) usage else models) }) { s, sv ->
        val c = Rh(sv).look() as Checked.Listed
        assertEquals(listOf("/opencode-go/v1/models", "/opencode-go/v1/usage"), List(s.requestCount) { s.takeRequest().path })
        assertEquals(23, c.list.forJob(ModelJob.Chat).size)
        assertEquals("only chat: pictures and voice have no model there", listOf(ModelJob.Chat, ModelJob.Second, ModelJob.Research), ModelJob.entries.filter { ServerLogic.can(sv, c.list, it) })
    }

    @Test fun aKeyWithoutGoAndABadKeyAreToldApart() {
        val noGo = MockResponse().setResponseCode(403).setBody("""{"type":"error","error":{"type":"EntitlementError","message":"OpenCode Go subscription required."}}""")
        assertEquals(Checked.NoPlan, withGo({ r -> if (r.path!!.endsWith("/v1/usage")) noGo else MockResponse().setBody(models) }) { _, sv -> Rh(sv).look() })
        val away = MockResponse().setResponseCode(403).setBody("""{"error":{"message":"Not from this network."}}""")
        assertEquals("the place is no lack of a plan", Checked.NotAllowed(" It said: Not from this network."), withGo({ r -> if (r.path!!.endsWith("/v1/usage")) away else MockResponse().setBody(models) }) { _, sv -> Rh(sv).look() })
        assertEquals(Checked.Refused, withGo({ MockResponse().setBody(models) }) { _, sv -> Rh(sv.copy(key = "oc_console")).look() })
        assertEquals(Checked.NeedsKey, withGo({ MockResponse().setBody(models) }) { _, sv -> Rh(sv.copy(key = "")).look() })
    }

    @Test fun everyRequestOfAChatCarriesItsSessionAndOurName() = withGo({ words }) { s, sv ->
        listed(sv)
        repeat(2) { Rh(sv).chat("deepseek-v4.1-flash", JsonArray(emptyList()), null, "chat-41") { } }
        Rh(sv).chat("deepseek-v4.1-flash", JsonArray(emptyList()), null, "chat-42") { }
        val sent = List(3) { s.takeRequest() }
        assertEquals(listOf("chat-41", "chat-41", "chat-42"), sent.map { it.getHeader("x-opencode-session") })
        sent.forEach { r ->
            assertEquals("/opencode-go/openai/v1/chat/completions", r.path)
            assertTrue(r.getHeader("User-Agent")!!, Regex("^Caboose/[^ ]+ \\(Android app; https://caboose\\.roundhouse\\.is/\\)$").matches(r.getHeader("User-Agent")!!))
        }
        assertFalse("the session stays out of the prompt", sent[0].body.readUtf8().contains("chat-41"))
    }

    @Test fun anotherServerGetsNoSessionOfOpenCode() = MockWebServer().use { s ->
        s.enqueue(words)
        runBlocking { Rh(one(url = s.url("/").toString()), quietMs = NO_LOOK).chat("m", JsonArray(emptyList()), null, "chat-41") { } }
        val r = s.takeRequest(); assertNull(r.getHeader("x-opencode-session")); assertTrue(r.getHeader("User-Agent")!!.startsWith("Caboose/"))
    }

    @Test fun aFreeModelThatIsRefusedIsClosedAndSaysWhy() = withGo({ r ->
        if (r.body.peek().readUtf8().contains("iceman")) MockResponse().setResponseCode(403).setBody("""{"type":"error","error":{"type":"ModelError","message":"Free models are only available in OpenCode."}}""") else words
    }) { _, sv ->
        listed(sv)
        assertTrue(Catalog.lists.value[sv.id]!!.forJob(ModelJob.Chat).any { it.id == "iceman-contributor-free" })
        val e = runCatching { Rh(sv).chat("iceman-contributor-free", JsonArray(emptyList()), null, "c") { } }.exceptionOrNull() as ServiceFault
        assertEquals(ServiceFault.Why.Closed, e.why); assertEquals("OpenCode Go lets only its own app use this model. Choose another chat model in Settings. Your message is kept.", e.message)
        val l = Catalog.lists.value[sv.id]!!
        assertTrue(l.closed("iceman-contributor-free")); assertTrue(l.forJob(ModelJob.Chat).none { it.id == "iceman-contributor-free" })
        val s = app.caboose.data.Settings(servers = listOf(sv)).choose(ModelJob.Chat, "iceman-contributor-free")
        assertEquals("OpenCode Go lets only its own app use iceman-contributor-free. Choose another chat model.", ServerLogic.chatGone(s, Catalog.lists.value))
        assertNull("the key is not blamed", runCatching { Rh(sv).chat("deepseek-v4.1-flash", JsonArray(emptyList()), null, "c") { } }.exceptionOrNull())
    }

    @Test fun aModelServedOnlyInResponsesIsAskedThere() = withGo({ sse(
        """{"type":"response.output_text.delta","output_index":0,"content_index":0,"delta":"Hi"}""",
        """{"type":"response.completed","response":{"model":"gpt-6-luna","usage":{"input_tokens":5,"output_tokens":1}}}""") }) { s, sv ->
        listed(sv)
        val out = StringBuilder()
        val tools = buildJsonArray { addJsonObject { put("type", "function"); putJsonObject("function") { put("name", "web_search"); put("parameters", buildJsonObject { put("type", "object") }) } } }
        val messages = buildJsonArray { addJsonObject { put("role", "system"); put("content", "Be brief.") }; addJsonObject { put("role", "user"); put("content", "Hello") } }
        Rh(sv).chat("gpt-6-luna", messages, tools, "chat-7") { if (it is ChatEvent.Delta) out.append(it.text) }
        assertEquals("Hi", out.toString())
        val r = s.takeRequest(); val body = Json.parseToJsonElement(r.body.readUtf8()).jsonObject
        assertEquals("/opencode-go/openai/v1/responses", r.path); assertEquals("chat-7", r.getHeader("x-opencode-session"))
        assertEquals("Be brief.", body["instructions"]!!.jsonPrimitive.content)
        assertEquals("one by one, not in a group of ChatGPT's", "function", body["tools"]!!.jsonArray.single().jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test fun aChatModelInAFormatCabooseDoesNotSpeakIsNotOffered() {
        val l = parseList(models)!!
        val chat = l.forJob(ModelJob.Chat).map { it.id }
        listOf("claude-haiku-5-5", "gemini-4-argon", "qwen3.8-max", "minimax-m3").forEach { assertFalse(it, it in chat) }
        listOf("deepseek-v4.1-flash", "gpt-6-luna", "grok-4.7", "minimax-m4", "kimi-k3").forEach { assertTrue(it, it in chat) }
        assertEquals(listOf(Wire.CHAT, Wire.MESSAGES), l.models.first { it.id == "minimax-m4" }.wires)
    }
}
