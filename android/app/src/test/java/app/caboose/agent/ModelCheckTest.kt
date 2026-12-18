package app.caboose.agent

import app.caboose.MockWebServer
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.data.one
import app.caboose.net.Rh
import app.caboose.net.RhModel
import app.caboose.net.ToolCheck
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Test

/** `tool-probe.json` is shared with the iPhone app. A stand-in server checks the three model behaviours. */
class ModelCheckTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/tool-probe.json")!!.readText()).jsonObject
    private val cases = all.getValue("cases").jsonArray.map { it.jsonObject }

    private fun ModelCheck.Companion.of(o: JsonObject) = ModelCheck(
        tools = o.getValue("tools").jsonPrimitive.content,
        json = o.getValue("json").jsonPrimitive.boolean,
        photo = o.getValue("photo").jsonPrimitive.content,
    )

    @Test fun plainLinesAndSelfHelpSummaryMatchTheSharedCases() {
        assertTrue(cases.isNotEmpty())
        cases.forEach { c ->
            val check = ModelCheck.of(c.getValue("check").jsonObject)
            assertEquals(c.getValue("name").jsonPrimitive.content, c.getValue("lines").jsonArray.map { it.jsonPrimitive.content }, check.lines())
            assertEquals(c.getValue("name").jsonPrimitive.content, c.getValue("summary").jsonPrimitive.content, check.summary())
        }
    }

    @Test fun aMeasuredCheckBeatsTheListAndHidesOrOffersFeatures() {
        val srv = ModelServer("first", "http://127.0.0.1:1")
        cases.forEach { c ->
            val name = c.getValue("name").jsonPrimitive.content
            val model = c.getValue("model").jsonPrimitive.content
            val check = ModelCheck.of(c.getValue("check").jsonObject)
            val listed = c.getValue("listed").jsonObject
            val modelRow = RhModel(model, "text", model, alias = false,
                tools = listed.getValue("tools").jsonPrimitive.boolean,
                vision = listed.getValue("vision").jsonPrimitive.boolean)
            val list = SavedList(models = listOf(modelRow), state = ListState.Full, url = srv.url, checks = mapOf(model to check))
            val s = Settings(servers = listOf(srv), jobs = mapOf(ModelJob.Chat to app.caboose.data.JobPick(srv.id, model)))
            val caps = Caps.of(s, mapOf(srv.id to list), phone = false)
            val want = c.getValue("caps").jsonObject
            assertEquals("$name tools", want.getValue("tools").jsonPrimitive.boolean, caps.tools)
            assertEquals("$name research", want.getValue("research").jsonPrimitive.boolean, caps.research)
            assertEquals("$name vision", want.getValue("vision").jsonPrimitive.boolean, caps.vision)
            assertEquals("$name visionKnown", want.getValue("visionKnown").jsonPrimitive.boolean, caps.visionKnown)
            assertEquals("$name words", c.getValue("words").jsonPrimitive.boolean, Router.wordsAllowed(list, model))
            val measured = if (check.tools == ModelCheck.YES) Tri.Yes else Tri.No
            assertEquals("$name measured support", measured, Router.toolSupport(Tri.Unknown, model, list.models, measured))
        }
    }

    @Test fun aModelThatCallsToolsIsMeasuredYes() = MockWebServer().use { s ->
        val bodies = java.util.Collections.synchronizedList(mutableListOf<JsonObject>())
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                bodies += body
                val tools = body["tools"] as? JsonArray
                return when {
                    !tools.isNullOrEmpty() -> sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"probe_value","arguments":"{\"value\":\"ok\"}"}}]}}]}""", """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""")
                    body.toString().contains("image_url") -> sse("""{"choices":[{"delta":{"content":"red"}}]}""")
                    else -> sse("""{"choices":[{"delta":{"content":"{\"ok\": true}"}}]}""")
                }
            }
        }
        val check = runBlocking { ToolCheck.check(Rh(ModelServer("x", s.url("/").toString(), key = "k")), "lantern-call", null) }
        val want = case("calls_tools")
        assertEquals(ModelCheck.of(want.getValue("check").jsonObject), check.copy(at = 0))
        assertEquals(3, bodies.size)
        assertTrue("tool probe sends one tool", (bodies[0]["tools"] as JsonArray).size == 1)
        assertTrue("photo probe sends a photo", bodies[2].toString().contains("image_url"))
    }

    @Test fun aModelThatWritesTheCallAsTextIsMeasuredText() = MockWebServer().use { s ->
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                val text = when {
                    body["tools"] != null -> """probe_value(value="ok")"""
                    body.toString().contains("image_url") -> "red"
                    else -> """{"ok": true}"""
                }
                val quoted = Json.encodeToString(JsonPrimitive(text))
                return sse("""{"choices":[{"delta":{"content":$quoted}}]}""")
            }
        }
        val check = runBlocking { ToolCheck.check(Rh(ModelServer("x", s.url("/").toString(), key = "k")), "harbor-text", null) }
        val want = case("writes_call_as_text")
        assertEquals(ModelCheck.of(want.getValue("check").jsonObject), check.copy(at = 0))
        assertFalse("words are allowed for a text-call model", !Router.wordsAllowed(SavedList(checks = mapOf("harbor-text" to check)), "harbor-text"))
    }

    @Test fun aModelThatRefusesIsMeasuredNoAndHidesTools() = MockWebServer().use { s ->
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                return when {
                    body["tools"] != null -> MockResponse().setResponseCode(400).setBody("""{"error":{"message":"tools are not supported"}}""")
                    body.toString().contains("image_url") -> MockResponse().setResponseCode(400).setBody("""{"error":{"message":"image input is not supported"}}""")
                    else -> sse("""{"choices":[{"delta":{"content":"I can answer only in words."}}]}""")
                }
            }
        }
        val list = SavedList(models = listOf(RhModel("copper-refuse", "text", "copper-refuse", alias = false, tools = true, vision = true)), state = ListState.Full, url = "http://127.0.0.1:1")
        val check = runBlocking { ToolCheck.check(Rh(ModelServer("x", s.url("/").toString(), key = "k")), "copper-refuse", list) }
        val want = case("refuses")
        assertEquals(ModelCheck.of(want.getValue("check").jsonObject), check.copy(at = 0))
        assertFalse(Router.wordsAllowed(SavedList(checks = mapOf("copper-refuse" to check)), "copper-refuse"))
    }

    @Test fun aListThatSaysNoPhotoSkipsThePhotoRequest() = MockWebServer().use { s ->
        val bodies = java.util.Collections.synchronizedList(mutableListOf<JsonObject>())
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                bodies += body
                val text = if (body["tools"] != null) """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c","function":{"name":"probe_value","arguments":"{\"value\":\"ok\"}"}}]}}]}"""
                    else """{"choices":[{"delta":{"content":"{\"ok\": true}"}}]}"""
                return sse(text, """{"choices":[{"delta":{},"finish_reason":"stop"}]}""")
            }
        }
        val list = SavedList(models = listOf(RhModel("delta-unknown", "text", "delta-unknown", alias = false, vision = false)), state = ListState.Full)
        val check = runBlocking { ToolCheck.check(Rh(ModelServer("x", s.url("/").toString(), key = "k")), "delta-unknown", list) }
        val want = case("server_says_no_photo")
        assertEquals(ModelCheck.of(want.getValue("check").jsonObject), check.copy(at = 0))
        assertEquals(2, bodies.size)
        assertFalse(bodies.any { it.toString().contains("image_url") })
    }

    private fun case(name: String) = cases.single { it.getValue("name").jsonPrimitive.content == name }

    private fun sse(vararg chunks: String): MockResponse = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
        chunks.joinToString("\n\n") { "data: $it" } + "\n\ndata: [DONE]\n\n")
}
