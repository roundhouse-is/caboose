package app.caboose.agent

import app.caboose.MockWebServer
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.net.Decide
import app.caboose.net.Scored
import app.caboose.net.Word
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Shared `ask-check.json` vectors and fake-server checks for unasked change-making tool calls. */
class AskCheckTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/ask-check.json")!!.readText()).jsonObject

    private class MemMemo : Sensor.Memo {
        val x = mutableMapOf<String, Set<String>>(); val s = mutableSetOf<String>()
        override fun extras(conv: String) = x[conv]
        override fun seen(conv: String, hash: String) = "$conv:$hash" in s
        override fun save(conv: String, hash: String, extras: Set<String>) { x[conv] = extras; s += "$conv:$hash" }
    }

    @Before fun resetBefore() { Decide.memory = Decide.InMemory() }
    @After fun resetAfter() { Decide.memory = Decide.InMemory() }

    private fun sse(content: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":{\"content\":${Json.encodeToString(JsonPrimitive(content))}},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")

    @Test fun sharedVectorsMatch() {
        assertEquals(v.getValue("question").jsonPrimitive.content, AskCheck.QUESTION)
        assertEquals(v.getValue("skipResult").jsonPrimitive.content, AskCheck.SKIP_RESULT)
        assertEquals(v.getValue("dropBelow").jsonPrimitive.double, AskCheck.DROP_BELOW, 0.0)
        for (c in v.getValue("scores").jsonArray.map { it.jsonObject }) {
            val name = c.getValue("name").jsonPrimitive.content
            val want = c.getValue("drop").jsonPrimitive.boolean
            val p = c["p"]?.jsonPrimitive?.doubleOrNull
            val scored = if (p != null) {
                Scored.Of(buildJsonObject { put(AskCheck.NAME, buildJsonObject { put("noul", p) }) })
            } else {
                Scored.Of(buildJsonObject {})
            }
            assertEquals(name, want, AskCheck.drop(scored))
        }
        assertFalse(AskCheck.drop(Scored.Missing))
        assertFalse(AskCheck.drop(Scored.Silent))
        for (c in v.getValue("words").jsonArray.map { it.jsonObject }) {
            val name = c.getValue("name").jsonPrimitive.content
            val want = c.getValue("drop").jsonPrimitive.boolean
            val word = c["word"]?.jsonPrimitive?.contentOrNull?.let { w ->
                Word.entries.first { it.name.equals(w, ignoreCase = true) }
            }
            assertEquals(name, want, AskCheck.drop(word))
        }
        for (c in v.getValue("states").jsonArray.map { it.jsonObject }) {
            val name = c.getValue("name").jsonPrimitive.content
            val st = AskCheck.state(
                message = c.getValue("message").jsonPrimitive.content,
                previous = c.getValue("previous").jsonPrimitive.content,
                tool = c.getValue("tool").jsonPrimitive.content,
                summary = c.getValue("summary").jsonPrimitive.content,
            )
            assertEquals(name, c.getValue("hasPrevious").jsonPrimitive.boolean, "previous" in st)
            assertEquals(name, c.getValue("message").jsonPrimitive.content, st.getValue("message").jsonPrimitive.content)
            assertEquals(name, c.getValue("tool").jsonPrimitive.content, st.getValue("tool").jsonPrimitive.content)
            assertEquals(name, c.getValue("summary").jsonPrimitive.content, st.getValue("summary").jsonPrimitive.content)
        }
    }

    @Test fun greetingWithCalendarCallIsDroppedByDecisionModel() = MockWebServer().use { s ->
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                assertEquals("/v1/systemone", request.path)
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                assertTrue(body.getValue("questions").jsonObject.containsKey(AskCheck.NAME))
                return MockResponse().setHeader("Content-Type", "application/json")
                    .setBody("""{"answers":{"asked":{"noul":0.02}}}""")
            }
        }
        val srv = ModelServer("first", s.url("/").toString().trimEnd('/'), key = "k")
        var wordCalled = false
        val allowed = runBlocking {
            AskCheck.allow(
                message = "Hi",
                tool = "Add to calendar",
                summary = """Add "Monday 21 Dec" on Mon 21 Dec, 00:00 to 01:00""",
                unrestrained = false,
                decide = { q, st, ms -> Decide(srv, "decision").scores(q, st, ms, "interactive") },
                word = { _, _, _ -> wordCalled = true; Word.No },
            )
        }
        assertFalse(allowed)
        assertFalse(wordCalled)
        assertEquals(1, s.requestCount)
    }

    @Test fun askedCalendarCallIsAllowedByDecisionModel() = MockWebServer().use { s ->
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setHeader("Content-Type", "application/json")
                    .setBody("""{"answers":{"asked":{"noul":0.92}}}""")
        }
        val srv = ModelServer("first", s.url("/").toString().trimEnd('/'), key = "k")
        val allowed = runBlocking {
            AskCheck.allow(
                message = "Add dentist Monday at 9",
                tool = "Add to calendar",
                summary = """Add "Dentist" on Mon 21 Dec, 09:00 to 10:00""",
                unrestrained = false,
                decide = { q, st, ms -> Decide(srv, "decision").scores(q, st, ms, "interactive") },
                word = { _, _, _ -> Word.No },
            )
        }
        assertTrue(allowed)
    }

    @Test fun unrestrainedModelWithoutDeciderUsesWordFallbackAndDropsOnNo() = MockWebServer().use { s ->
        var chatCalls = 0
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/v1/systemone" -> MockResponse().setResponseCode(404).setBody("""{"error":{"message":"not found"}}""")
                else -> {
                    chatCalls++
                    val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                    assertNull(body["tools"])
                    sse("no")
                }
            }
        }
        val srv = ModelServer("first", s.url("/").toString().trimEnd('/'), key = "k")
        val allowed = runBlocking {
            AskCheck.allow(
                message = "Hi",
                tool = "Add to calendar",
                summary = """Add "Monday 21 Dec" on Mon 21 Dec, 00:00 to 01:00""",
                unrestrained = true,
                decide = { q, st, ms -> Decide(srv, null).scores(q, st, ms, "interactive") },
                word = { q, data, ms -> Decide(srv, null).word("omni-2b", q, data, ms, "s.ask", "interactive") },
            )
        }
        assertFalse(allowed)
        assertEquals(1, chatCalls)
    }

    @Test fun uncheckedModelWithoutDeciderMakesNoWordCallAndAllows() = MockWebServer().use { s ->
        var wordCalled = false
        val srv = ModelServer("first", s.url("/").toString().trimEnd('/'), key = "k")
        val allowed = runBlocking {
            AskCheck.allow(
                message = "Hi",
                tool = "Add to calendar",
                summary = """Add "Monday 21 Dec" on Mon 21 Dec, 00:00 to 01:00""",
                unrestrained = false,
                decide = { q, st, ms -> Decide(srv, null).scores(q, st, ms, "interactive") },
                word = { _, _, _ -> wordCalled = true; Word.No },
            )
        }
        assertTrue(allowed)
        assertFalse(wordCalled)
        assertEquals(0, s.requestCount)
    }

    @Test fun gatedSensorAsksForHiAndEmptyBaseHoldsZeroToolsUntilNeeded() = runTest {
        val memo = MemMemo()
        val all = Fixtures.builtins
        val b = Budget.forCtx(131_072).copy(emptyBase = true)
        var asked = 0
        val p1 = Sensor.planWithMail(memo, Settings(), Fixtures.models(), "c", all, listOf("Hi"), false, b, gated = true) { _, text, cands, _ ->
            asked++
            assertEquals("Hi", text)
            assertEquals(all.size, cands.size)
            Verdict(0.02, emptyList())
        }
        assertEquals(1, asked)
        assertTrue(planTools(all, b, p1.extra).isEmpty())

        val p2 = Sensor.planWithMail(memo, Settings(), Fixtures.models(), "c", all, listOf("Hi", "Add dentist tomorrow"), true, b, gated = true) { _, _, _, _ ->
            asked++
            Verdict(0.95, listOf("calendar_add"))
        }
        assertEquals(2, asked)
        assertEquals(listOf("calendar_add"), planTools(all, b, p2.extra).map { it.name })
    }

    /** Red while a message without a decision, and without a word that the rules know, went out with no tools at all. */
    @Test fun aGatedMessageWithoutADecisionGetsWhatChangesNothing() = runTest {
        val memo = MemMemo(); val all = Fixtures.builtins; val b = Budget.forCtx(131_072).copy(emptyBase = true)
        suspend fun plan(texts: List<String>, gated: Boolean = true, m: Sensor.Memo = memo, v: Verdict? = null) =
            Sensor.planWithMail(m, Settings(), Fixtures.models(), "c", all, texts, texts.size > 1, b, gated = gated) { _, _, _, _ -> v }
        val p1 = plan(listOf("Wer ist gerade vorne?"))
        assertEquals(Sensor.undecided, p1.extra.toList())
        assertEquals(Sensor.undecided.toSet(), planTools(all, b, p1.extra).map { it.name }.toSet())
        // The next message has a decision, and what the chat has stays in its place.
        val p2 = plan(listOf("Wer ist gerade vorne?", "Zahnarzt morgen"), v = Verdict(0.95, listOf("calendar_add")))
        assertEquals(Sensor.undecided + "calendar_add", p2.extra.toList())
        // A readable no adds nothing, and a chat with its usual tools gets none of this.
        assertTrue(plan(listOf("Wer ist gerade vorne?"), m = MemMemo(), v = Verdict(0.02, emptyList())).extra.isEmpty())
        assertTrue(plan(listOf("Wer ist gerade vorne?"), gated = false, m = MemMemo()).extra.isEmpty())
    }

    @Test fun minimalAndFullPromptsSayGreetingNeedsNoTool() {
        assertTrue(ContextEngine.template(Tier.Minimal).contains("greeting"))
        assertTrue(ContextEngine.template(Tier.Full).contains("greeting"))
        assertTrue(ContextEngine.template(Tier.Full).contains("not to look around first"))
    }
}
