package app.caboose.net

import app.caboose.MockWebServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** MCP 2026-07-28 and the fall back to 2025-03-26, from the shared vectors in `mcp-versions.json`. MCPVersionsTests runs them on iPhone. */
class McpVersionsTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/mcp-versions.json")!!.readText()).jsonObject
    private val recorded = v["server"]!!.jsonObject
    private val srv = MockWebServer()
    private val seen = java.util.Collections.synchronizedList(mutableListOf<RecordedRequest>())
    /** Per method, what the stand-in answers. Null for the recorded answer. */
    private var own: (String, JsonObject) -> MockResponse? = { _, _ -> null }

    @Before fun up() {
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request
                val o = Json.parseToJsonElement(request.body.clone().readUtf8()).jsonObject; val m = o["method"]!!.jsonPrimitive.content
                own(m, o)?.let { return it }
                return ok(o, recorded[m] ?: return MockResponse().setResponseCode(404))
            }
        }
        srv.start()
    }
    @After fun down() = srv.shutdown()
    private fun ok(o: JsonObject, result: JsonElement) = MockResponse().setHeader("Content-Type", "application/json").setBody("""{"jsonrpc":"2.0","id":${o["id"]},"result":$result}""")
    /** The client remembers what each address speaks while the app runs, so each test has an address of its own. */
    private fun fresh() = srv.url("/mcp/" + java.util.UUID.randomUUID()).toString()
    private val c by lazy { McpClient(fresh(), "") }
    private fun methods() = seen.map { Json.parseToJsonElement(it.body.clone().readUtf8()).jsonObject["method"]!!.jsonPrimitive.content }

    @Test fun theVersionComesFromTheAnswerToDiscover() {
        for (e in v["eras"]!!.jsonArray.map { it.jsonObject }) {
            val era = McpClient.era(e["code"]!!.jsonPrimitive.int, e["body"] as? JsonObject)
            assertEquals(e["why"]!!.jsonPrimitive.content, e["era"]!!.jsonPrimitive.contentOrNull, era)
        }
    }

    @Test fun headerValuesAreEncodedAsTheSpecificationSays() {
        for (e in v["headers"]!!.jsonArray.map { it.jsonObject }) assertEquals(e["header"]!!.jsonPrimitive.content, McpClient.header(e["value"]!!.jsonPrimitive.content))
    }

    @Test fun onlyMarksOnPlainArgumentsAreMirrored() {
        for (e in v["mirrors"]!!.jsonArray.map { it.jsonObject }) {
            val want = (e["mirrored"] as? JsonArray)?.map { p -> p.jsonArray[0].jsonPrimitive.content to p.jsonArray[1].jsonArray.map { it.jsonPrimitive.content } }
            assertEquals(e["why"]!!.jsonPrimitive.content, want, McpClient.mirrored(e["schema"]!!.jsonObject))
        }
    }

    @Test fun aNewerServerIsAskedWithoutASession() = runBlocking {
        val tools = c.tools()
        assertEquals("a tool with a mark that breaks a rule is left out", listOf("find_plant"), tools.map { it.name })
        assertEquals("Maidenhair fern, bed 4.", c.call("find_plant", buildJsonObject { put("bed", "4"); put("q", "fern") }))
        assertEquals(listOf("server/discover", "tools/list", "tools/call"), methods())
        val call = seen.last()
        assertEquals("2026-07-28", call.getHeader("MCP-Protocol-Version"))
        assertEquals("tools/call", call.getHeader("Mcp-Method"))
        assertEquals("find_plant", call.getHeader("Mcp-Name"))
        assertEquals("4", call.getHeader("Mcp-Param-Bed"))
        assertNull(call.getHeader("Mcp-Session-Id"))
        val meta = Json.parseToJsonElement(call.body.clone().readUtf8()).jsonObject["params"]!!.jsonObject["_meta"]!!.jsonObject
        assertEquals("2026-07-28", meta["io.modelcontextprotocol/protocolVersion"]!!.jsonPrimitive.content)
        assertEquals(McpProbe("2026-07-28", false, true), c.probe())
    }

    @Test fun anOlderServerGetsItsSession() = runBlocking {
        own = { m, o ->
            when (m) {
                "server/discover" -> MockResponse().setResponseCode(400).setBody("""{"jsonrpc":"2.0","error":{"code":-32000,"message":"Bad Request: No valid session ID provided"},"id":null}""")
                "initialize" -> ok(o, buildJsonObject { put("protocolVersion", "2025-03-26") }).setHeader("Mcp-Session-Id", "s1")
                "notifications/initialized" -> MockResponse().setResponseCode(202)
                "tools/list" -> ok(o, Json.parseToJsonElement("""{"tools":[{"name":"water","inputSchema":{"type":"object","properties":{"w":{"type":"number","x-mcp-header":"W"}}}}]}"""))
                else -> ok(o, Json.parseToJsonElement("""{"content":[{"type":"text","text":"done"}]}"""))
            }
        }
        assertEquals(McpProbe("2025-03-26", false, false), c.probe())
        assertEquals("done", c.call("water", buildJsonObject { put("w", 2) }))
        assertEquals(listOf("server/discover", "initialize", "notifications/initialized", "tools/list", "tools/call"), methods())
        assertEquals("s1", seen.last().getHeader("Mcp-Session-Id")); assertEquals("2025-03-26", seen.last().getHeader("MCP-Protocol-Version"))
        assertNull(seen.last().getHeader("Mcp-Method"))
        assertTrue(c.skills().isEmpty())
    }

    @Test fun aServerThatWantsASignInSaysSo() = runBlocking {
        own = { _, _ -> MockResponse().setResponseCode(401) }
        assertEquals(McpProbe(null, true, false), c.probe())
    }

    @Test fun aServerThatWantsAnotherHeaderIsListedAgainAndAskedOnceMore() = runBlocking {
        var refusals = 0
        own = { m, o -> if (m == "tools/call" && refusals++ == 0) MockResponse().setResponseCode(400).setBody("""{"jsonrpc":"2.0","id":${o["id"]},"error":{"code":-32020,"message":"Header mismatch"}}""") else null }
        assertEquals("Maidenhair fern, bed 4.", c.call("find_plant", buildJsonObject { put("bed", "4") }))
        assertEquals(listOf("server/discover", "tools/call", "tools/list", "tools/call"), methods())
        assertEquals("4", seen.last().getHeader("Mcp-Param-Bed"))
    }

    @Test fun aServerThatDropsTheVersionIsAskedAgain() = runBlocking {
        c.tools()
        var refusals = 0
        own = { m, o -> if (m == "tools/call" && refusals++ == 0) MockResponse().setResponseCode(400).setBody("""{"jsonrpc":"2.0","id":${o["id"]},"error":{"code":-32022,"message":"Unsupported protocol version","data":{"supported":["2026-07-28"]}}}""") else null }
        assertEquals("Maidenhair fern, bed 4.", c.call("find_plant", buildJsonObject { }))
        assertEquals(listOf("server/discover", "tools/list", "tools/call", "server/discover", "tools/call"), methods())
    }

    @Test fun skillsAreListedAndAFileIsTakenOnlyWhenItsDigestFits() = runBlocking {
        val skills = c.skills()
        assertEquals("an entry without a manifest is dropped", listOf("plant-care", "daily-note"), skills.map { it.name })
        assertNull(skills[1].files)
        val md = skills[0].files!!.first()
        assertTrue(String(c.file(md)).startsWith("---\nname: plant-care"))
        assertEquals("skill://plant-care/SKILL.md", seen.last().getHeader("Mcp-Name"))
        own = { m, o -> if (m == "resources/read") ok(o, recorded["changed"]!!) else null }
        assertTrue(runCatching { c.file(md) }.exceptionOrNull() is RhException)
    }

    @Test fun theVersionIsKeptWithTheSavedEntryAndNotAskedAgain() = runBlocking {
        val heard = mutableListOf<String>()
        McpClient(fresh(), "", speaks = "", heard = { heard += it }).tools()
        assertEquals(listOf("2026-07-28"), heard)
        seen.clear()
        assertEquals("Maidenhair fern, bed 4.", McpClient(fresh(), "", speaks = "2026-07-28", heard = { heard += it }).call("find_plant", buildJsonObject { }))
        assertEquals("a restart asks no server/discover", listOf("tools/call"), methods())
        assertEquals(1, heard.size)
    }

    @Test fun aSavedVersionThatFailsIsAskedAgain() = runBlocking {
        val heard = mutableListOf<String>()
        assertEquals(listOf("find_plant"), McpClient(fresh(), "", speaks = "2025-03-26", heard = { heard += it }).tools().map { it.name })
        assertEquals(listOf("initialize", "server/discover", "tools/list"), methods())
        assertEquals(listOf("2026-07-28"), heard)
    }

    @Test fun aServerThatSpeaksOnlyTheNewVersionNeedsNoSignInForTheCheck() = runBlocking {
        own = { m, o -> if (m == "initialize") ok(o, buildJsonObject { }).setBody("""{"jsonrpc":"2.0","id":${o["id"]},"error":{"code":-32022,"message":"Unsupported protocol version","data":{"supported":["2026-07-28"]}}}""").setResponseCode(400) else null }
        assertEquals(Probe.Open, OAuthEngine(Http.client).probe(fresh()))
        assertFalse("initialize" in methods())
    }

    @Test fun aSignInSaysWhereToGo() = runBlocking {
        own = { _, _ -> MockResponse().setResponseCode(401).setHeader("WWW-Authenticate", "Bearer resource_metadata=\"https://auth.example.org/meta\"") }
        val p = c.probe()
        assertTrue(p.signIn); assertEquals("https://auth.example.org/meta", WwwAuthenticate.parse(p.challenge).resourceMetadata)
    }
}
