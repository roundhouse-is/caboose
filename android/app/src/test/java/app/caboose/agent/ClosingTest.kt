package app.caboose.agent

import app.caboose.NO_LOOK
import app.caboose.browser.BrowserTools
import app.caboose.data.one
import app.caboose.net.ChatEvent
import app.caboose.net.Rh
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import app.caboose.MockWebServer
import org.junit.Assert.*
import org.junit.Test

/** A turn whose tool rounds are used up still ends with words. */
class ClosingTest {
    private val tools = ToolRegistry.render(listOf(Fixtures.tool("web_search")), Tier.Full)
    private val sent = listOf(buildJsonObject { put("role", "system"); put("content", "sys") }, buildJsonObject { put("role", "user"); put("content", "look it up") })
    private val steps = listOf(ToolStep("1", "web.search", status = "done"), ToolStep("2", "web.fetch", status = "failed"))

    private fun sse(delta: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"choices\":[{\"delta\":$delta,\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
    private fun close(vararg replies: MockResponse): Pair<String, List<JsonObject>> = MockWebServer().use { s ->
        replies.forEach { s.enqueue(it) }
        val out = StringBuilder()
        runBlocking { Closing.run(Rh(one(url = s.url("/").toString(), key = "k"), quietMs = NO_LOOK), "m", sent, tools, "s", "interactive", null, steps) { if (it is ChatEvent.Delta) out.append(it.text); assertFalse(it is ChatEvent.Calls) } }
        val bodies = generateSequence { s.takeRequest(0, java.util.concurrent.TimeUnit.MILLISECONDS) }.filter { it.method == "POST" }.map { Json.parseToJsonElement(it.body.readUtf8()).jsonObject }.toList()
        out.toString() to bodies
    }

    @Test fun theModelIsAskedForWordsAndTheHeadOfThePromptStays() {
        val (text, bodies) = close(sse("{\"content\":\"Here is what I found.\"}"))
        assertEquals("Here is what I found.", text)
        val b = bodies.single()
        assertEquals("none", b["tool_choice"]!!.jsonPrimitive.content)
        assertEquals(tools, b["tools"])
        assertEquals(sent, b["messages"]!!.jsonArray.dropLast(1))
        assertEquals("user", b["messages"]!!.jsonArray.last().jsonObject["role"]!!.jsonPrimitive.content)
    }

    @Test fun aModelThatStillOnlyCallsToolsGetsTheAppsOwnWords() {
        val (text, _) = close(sse("{\"tool_calls\":[{\"index\":0,\"id\":\"c\",\"function\":{\"name\":\"web_search\",\"arguments\":\"{}\"}}]}"))
        assertTrue(text, text.contains("These steps ran: web.search.") && text.contains("These did not: web.fetch."))
    }

    @Test fun aServerThatRefusesToolChoiceIsAskedWithoutTools() {
        val (text, bodies) = close(MockResponse().setResponseCode(400).setBody("{\"error\":{\"message\":\"tool_choice\"}}"), sse("{\"content\":\"Fine.\"}"))
        assertEquals("Fine.", text); assertEquals(2, bodies.size); assertNull(bodies[1]["tools"])
    }

    @Test fun aRefusalIsToldInTheAnswer() {
        val (text, _) = close(MockResponse().setResponseCode(503).setBody("{\"error\":{\"message\":\"No capacity.\"}}"))
        assertTrue(text, text.contains("The server said: No capacity."))
    }

    @Test fun aBrowserTaskGetsMoreRoundsThanAnOrdinaryTurn() {
        val b = Budget.forCtx(131_072)
        assertTrue(BrowserTools.rounds("browser_click", b.ctx, b.toolResultChars) > 2 * b.maxRounds)
        assertEquals(0, BrowserTools.rounds("web_search", b.ctx, b.toolResultChars))
        for (ctx in listOf(8_192, 16_384, 32_768, 131_072, 1_000_000)) {
            val x = Budget.forCtx(ctx); val r = BrowserTools.rounds("browser_open", ctx, x.toolResultChars)
            assertTrue("$ctx $r", r * estTokens("x".repeat(minOf(x.toolResultChars, 11_600))) <= ctx * 0.6)
        }
    }

    @Test fun everyTierIsToldToKeepToTheLanguageOfTheUser() {
        Tier.entries.forEach { assertTrue(it.name, "language of the user's newest message" in ContextEngine.template(it)) }
    }
}
