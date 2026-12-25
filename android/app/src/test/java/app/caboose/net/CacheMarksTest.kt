package app.caboose.net

import app.caboose.NO_LOOK
import app.caboose.data.ModelServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import app.caboose.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** Claude models read an unchanged start of the prompt from a cache only when a mark says where it ends. */
class CacheMarksTest {
    @After fun reset() { ServiceBuild.base = "" }
    private fun msg(role: String, text: String) = buildJsonObject { put("role", role); put("content", text) }
    private val sys = msg("system", "You are Caboose."); private val u1 = msg("user", "Hello"); private val a1 = msg("assistant", "Hi")
    private val call = Json.parseToJsonElement("""{"role":"assistant","content":null,"tool_calls":[{"id":"1"}]}"""); private val result = Json.parseToJsonElement("""{"role":"tool","tool_call_id":"1","content":"12"}""")
    private val turn1 = JsonArray(listOf(sys, msg("user", "Hello [time 10:00]")))
    private val turn2 = JsonArray(listOf(sys, u1, a1, msg("user", "And now? [time 10:05]")))
    private fun strip(e: JsonElement): JsonElement = when (e) { is JsonObject -> JsonObject(e.filterKeys { it != "cache_control" }.mapValues { strip(it.value) }); is JsonArray -> JsonArray(e.map(::strip)); else -> e }
    private fun marked(a: JsonArray) = a.indices.filter { "cache_control" in a[it].toString() }

    @Test fun theMarksEndWhatTheNextTurnSendsAgain() {
        assertEquals(listOf(0), marked(CacheMarks.mark(turn1))); assertEquals("not on the newest message, whose tail changes", listOf(0, 2), marked(CacheMarks.mark(turn2)))
        assertEquals("the same place during tool rounds", listOf(0, 2), marked(CacheMarks.mark(JsonArray(turn2 + call + result))))
    }
    @Test fun aMovedMarkLeavesTheRestAsItWas() {
        val next = JsonArray(listOf(sys, u1, a1, msg("user", "And now?"), msg("assistant", "Later"), msg("user", "Bye [time 10:09]")))
        val before = strip(CacheMarks.mark(turn2)).jsonArray; val after = strip(CacheMarks.mark(next)).jsonArray
        assertEquals(before.take(3).toString(), after.take(3).toString())
    }
    @Test fun aMessageWithoutTextIsNeverMarked() {
        val all = JsonArray(listOf(sys, u1, call, result, msg("user", "x")))
        assertEquals(listOf(0, 1), marked(CacheMarks.mark(all))); assertEquals(result, CacheMarks.mark(all)[3])
        assertTrue(CacheMarks.rounds(JsonArray(listOf(sys, u1, call, result)))); assertFalse(CacheMarks.rounds(turn2))
    }

    private fun body(api: (MockWebServer) -> String, model: String, msgs: JsonArray = turn2) = MockWebServer().use { s ->
        s.enqueue(MockResponse().setBody("data: [DONE]\n\n")); val url = api(s)
        runBlocking { Rh(ModelServer("x", url), quietMs = NO_LOOK).chat(model, msgs, null, "s") { } }; s.takeRequest().body.readUtf8()
    }
    private val router = { s: MockWebServer -> ServiceBuild.base = s.url("/").toString().trimEnd('/'); Service.OpenRouter.api }
    @Test fun onlyClaudeAtOpenRouterGetsThem() {
        assertTrue("cache_control" in body(router, "anthropic/claude-x")); assertTrue("cache_control" in body(router, "~anthropic/claude-latest"))
        assertFalse("cache_control" in body(router, "openrouter/auto")); ServiceBuild.base = ""
        assertFalse("cache_control" in body({ it.url("/").toString() }, "anthropic/claude-x"))
        val own = Json.parseToJsonElement(body({ it.url("/").toString() }, "m")).jsonObject; assertEquals("other servers get the messages as they are", turn2, own["messages"])
        assertNull(Json.parseToJsonElement(body(router, "anthropic/claude-x")).jsonObject["cache_control"])
        assertNotNull(Json.parseToJsonElement(body(router, "anthropic/claude-x", JsonArray(turn2 + call + result))).jsonObject["cache_control"])
    }
}
