package app.caboose.agent

import app.caboose.NO_LOOK
import app.caboose.MockWebServer
import app.caboose.data.one
import app.caboose.net.ChatEvent
import app.caboose.net.Rh
import app.caboose.net.RhException
import app.caboose.net.RhModel
import app.caboose.net.ToolCall
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.*
import org.junit.Test

class StrictToolsTest {
    private fun j(s: String) = Json.parseToJsonElement(s).jsonObject
    private fun fn(name: String, params: String) = buildJsonObject {
        put("type", "function")
        put("function", buildJsonObject { put("name", name); put("description", "d"); put("parameters", j(params)) })
    }
    private val search = fn("mail_search", """{"type":"object","properties":{"query":{"type":"string","default":"x","minLength":1},"limit":{"type":"integer"},"box":{"type":"string","enum":["inbox","sent"]},"since":{"type":"object","properties":{"day":{"type":"string"}}}},"required":["query"]}""")
    private fun params(t: JsonElement) = t.jsonObject["function"]!!.jsonObject["parameters"]!!.jsonObject

    @Test fun everyPropertyIsRequiredAndTheOptionalOnesTakeNull() {
        val f = StrictTools.of(JsonArray(listOf(search))).single().jsonObject["function"]!!.jsonObject
        assertEquals(JsonPrimitive(true), f["strict"])
        val p = f["parameters"]!!.jsonObject
        assertEquals(JsonPrimitive(false), p["additionalProperties"])
        assertEquals(listOf("query", "limit", "box", "since"), p["required"]!!.jsonArray.map { it.jsonPrimitive.content })
        val props = p["properties"]!!.jsonObject
        assertEquals(j("""{"type":"string"}"""), props["query"])
        assertEquals(j("""{"type":["integer","null"]}"""), props["limit"])
        assertEquals(j("""{"type":["string","null"],"enum":["inbox","sent",null]}"""), props["box"])
        // A nested object is closed too, and its own optional keys take null.
        assertEquals(j("""{"type":["object","null"],"properties":{"day":{"type":["string","null"]}},"required":["day"],"additionalProperties":false}"""), props["since"])
    }

    @Test fun theSameToolsGiveTheSameBytesInEveryTurn() {
        val spec = JsonArray(listOf(search, fn("none", """{"type":"object","properties":{}}""")))
        val a = StrictTools.of(spec).toString()
        val b = StrictTools.of(Json.parseToJsonElement(spec.toString()).jsonArray).toString()
        assertEquals(a, b)
        // Strict once more changes nothing, so a block that went out strict is what it was.
        assertEquals(a, StrictTools.of(StrictTools.of(spec)).toString())
    }

    @Test fun aToolWithFreeKeysGoesWithoutStrictModeAndTheOthersWithIt() {
        val open = fn("mcp_run", """{"type":"object","properties":{"args":{"type":"object","description":"Any fields"}}}""")
        val loose = fn("loose", """{"type":"object","properties":{"a":{"type":"string"}},"additionalProperties":true}""")
        val out = StrictTools.of(JsonArray(listOf(open, loose, search)))
        assertEquals(open, out[0]); assertEquals(loose, out[1])
        assertEquals(JsonPrimitive(true), out[2].jsonObject["function"]!!.jsonObject["strict"])
    }

    @Test fun aToolWithoutParametersIsAClosedEmptyObject() {
        val p = params(StrictTools.of(JsonArray(listOf(fn("now", """{"type":"object"}""")))).single())
        assertEquals(j("""{"type":"object","properties":{},"required":[],"additionalProperties":false}"""), p)
    }

    @Test fun theNullsOfALeftOutPropertyAreNotPassedOn() {
        val c = StrictTools.unnull(ToolCall("1", "mail_search", """{"query":"bills","limit":null,"since":{"day":null}}"""))
        assertEquals(j("""{"query":"bills","since":{}}"""), j(c.args))
    }

    @Test fun aPlaceCalledNullIsLeftOut() {
        fun args(a: String) = StrictTools.placed(ToolCall("1", "location_read", a)).args
        assertEquals("{}", args("""{"from":"null","to":"null"}""")); assertEquals("{}", args("""{"place":null}"""))
        for (a in listOf("""{"to":"Nullweg 3"}""", """{"query":"null","place":"Selvhaven"}""", "", "not json")) assertEquals(a, args(a))
    }

    @Test fun onlyFactsTurnItOn() {
        val m = RhModel("m", "text", "m", false)
        assertFalse(StrictTools.on(Tri.Unknown, m))
        assertFalse(StrictTools.on(Tri.Unknown, null))
        assertTrue(StrictTools.on(Tri.Unknown, m.copy(strict = true)))
        assertTrue(StrictTools.on(Tri.Yes, m))
        assertFalse(StrictTools.on(Tri.No, m.copy(strict = true)))
    }

    @Test fun aRefusalThatNamesStrictIsOne() {
        assertTrue(StrictTools.refused(RhException("Bad", 400, """{"error":{"message":"Unknown parameter: 'tools[0].function.strict'."}}""")))
        assertFalse(StrictTools.refused(RhException("Bad", 400, "tools are not supported")))
        assertFalse(StrictTools.refused(RhException("strict", 500)))
    }

    // A stand-in server for each case: it takes strict mode, or it refuses the word.

    private val ok = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c\",\"function\":{\"name\":\"mail_search\",\"arguments\":\"{\\\"query\\\":\\\"bills\\\",\\\"limit\\\":null}\"}}]},\"finish_reason\":\"tool_calls\"}]}\n\ndata: [DONE]\n\n")
    private val refusal = MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Invalid schema for function 'mail_search': 'strict' is not permitted."}}""")

    private fun send(on: Boolean, known: Tri, vararg replies: MockResponse): Triple<List<JsonObject>, List<Boolean>, List<ToolCall>> = MockWebServer().use { s ->
        replies.forEach { s.enqueue(it) }
        val learned = mutableListOf<Boolean>(); val calls = mutableListOf<ToolCall>()
        val rh = Rh(one(url = s.url("/").toString(), key = "k"), quietMs = NO_LOOK)
        val msgs = JsonArray(listOf(buildJsonObject { put("role", "user"); put("content", "bills?") }))
        val wire = StrictWire(on, known) { learned += it }
        runBlocking { wire.send(JsonArray(listOf(search)), { if (it is ChatEvent.Calls) calls += it.calls }) { t, ev -> rh.chat("m", msgs, t, "s", onEvent = ev) } }
        val bodies = generateSequence { s.takeRequest(0, java.util.concurrent.TimeUnit.MILLISECONDS) }.filter { it.method == "POST" }.map { j(it.body.readUtf8()) }.toList()
        Triple(bodies, learned, calls)
    }
    private fun strictIn(b: JsonObject) = b["tools"]!!.jsonArray.single().jsonObject["function"]!!.jsonObject["strict"]

    @Test fun aServerThatTakesStrictModeGetsItAndItIsRemembered() {
        val (bodies, learned, calls) = send(true, Tri.Unknown, ok)
        assertEquals(1, bodies.size); assertEquals(JsonPrimitive(true), strictIn(bodies[0]))
        assertEquals(listOf(true), learned)
        assertEquals(j("""{"query":"bills"}"""), j(calls.single().args))
    }

    @Test fun aYesThatIsKnownIsNotWrittenAgain() {
        assertEquals(emptyList<Boolean>(), send(true, Tri.Yes, ok).second)
    }

    @Test fun aServerThatRefusesStrictIsAskedOnceMoreWithoutIt() {
        val (bodies, learned, calls) = send(true, Tri.Unknown, refusal, ok)
        assertEquals(2, bodies.size)
        assertEquals(JsonPrimitive(true), strictIn(bodies[0])); assertNull(strictIn(bodies[1]))
        assertEquals(JsonArray(listOf(search)), bodies[1]["tools"])
        assertEquals(listOf(false), learned)
        assertEquals("mail_search", calls.single().name)
    }

    @Test fun aSecondRefusalIsTheTurnsToHear() {
        val e = runCatching { send(true, Tri.Unknown, refusal, refusal) }.exceptionOrNull()
        assertTrue(e is RhException && e.code == 400)
    }

    @Test fun aRefusalOfSomethingElseIsNotSentAgain() {
        val e = runCatching { send(true, Tri.Unknown, MockResponse().setResponseCode(400).setBody("""{"error":{"message":"tools are not supported"}}"""), ok) }.exceptionOrNull()
        assertTrue(e is RhException && e.code == 400)
    }

    @Test fun withoutFactsTheBlockGoesAsItIs() {
        val (bodies, learned, _) = send(false, Tri.Unknown, ok)
        assertEquals(JsonArray(listOf(search)), bodies.single()["tools"]); assertEquals(emptyList<Boolean>(), learned)
    }
}
