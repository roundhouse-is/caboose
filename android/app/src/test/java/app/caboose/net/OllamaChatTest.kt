package app.caboose.net

import app.caboose.NO_LOOK
import app.caboose.agent.Catalog
import app.caboose.agent.Overflow
import app.caboose.agent.SavedList
import app.caboose.agent.userImageMessage
import app.caboose.data.ModelServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class OllamaChatTest {
    @After fun reset() { Catalog.lists.value.keys.forEach { Catalog.forget(it) } }
    private fun json(s: String) = Json.parseToJsonElement(s)
    private val chat = JsonArray(listOf(json("""{"role":"system","content":"S"}"""), userImageMessage("What is it?", "iVBORabc"),
        json("""{"role":"assistant","content":null,"tool_calls":[{"id":"c1","type":"function","function":{"name":"battery","arguments":"{\"b\":1,\"a\":[2]}"}}]}"""),
        json("""{"role":"tool","tool_call_id":"c1","content":"80%"}""")))

    @Test fun aChatIsSaidInTheWordsOfOllama() {
        val b = OllamaChat.body("m", chat, json("""[{"type":"function"}]""").jsonArray, 32_768, 100)
        assertEquals(json("""{"model":"m","stream":true,"truncate":false,"messages":[{"role":"system","content":"S"},{"role":"user","content":"What is it?","images":["iVBORabc"]},
            {"role":"assistant","content":"","tool_calls":[{"id":"c1","function":{"name":"battery","arguments":{"b":1,"a":[2]}}}]},{"role":"tool","content":"80%","tool_call_id":"c1","tool_name":"battery"}],
            "tools":[{"type":"function"}],"options":{"num_ctx":32768,"num_predict":100}}"""), b)
        assertTrue("the order of the arguments stays, or the model reads it all again", """{"b":1,"a":[2]}""" in b.toString())
        assertEquals(json("""{"model":"m","stream":true,"truncate":false,"messages":[]}"""), OllamaChat.body("m", JsonArray(emptyList()), null, 0, null))
    }

    private fun ask(answer: MockResponse, loaded: Boolean = true, program: HomeProgram? = HomeProgram.Ollama): Triple<List<ChatEvent>, Throwable?, Pair<String, JsonObject>> = app.caboose.MockWebServer().use { s ->
        s.enqueue(answer); val sv = ModelServer("first", s.url("/").toString().trimEnd('/')); val got = mutableListOf<ChatEvent>()
        Catalog.put("first", SavedList(listOf(RhModel("m", "text", "m", false, ctx = 32_768, loaded = loaded)), url = sv.url, program = program))
        val e = runCatching { runBlocking { Rh(sv, quietMs = NO_LOOK).chat("m", chat, null, "s") { got += it } } }.exceptionOrNull()
        Triple(got, e, s.takeRequest().let { it.path!! to json(it.body.readUtf8()).jsonObject })
    }
    private fun lines(vararg l: String) = MockResponse().setBody(l.joinToString("\n") + "\n")

    @Test fun anAnswerIsReadLineByLine() {
        val (got, e, sent) = ask(lines("""{"model":"m","message":{"role":"assistant","content":"","thinking":"Hm"},"done":false}""", """{"model":"m","message":{"role":"assistant","content":"Hel"},"done":false}""", """{"model":"m","message":{"role":"assistant","content":"lo"},"done":false}""",
            """{"model":"m","message":{"role":"assistant","content":""},"done":true,"done_reason":"stop","prompt_eval_count":1511,"prompt_eval_cached_count":1492,"eval_count":7}"""))
        assertNull(e); assertEquals("/api/chat", sent.first); assertEquals(32_768, sent.second["options"]!!.jsonObject["num_ctx"]!!.jsonPrimitive.int)
        assertEquals(listOf(ChatEvent.Reasoning("Hm"), ChatEvent.Delta("Hel"), ChatEvent.Delta("lo"), ChatEvent.Usage(1511, 1492, 7), ChatEvent.Done("stop", "m")), got)
    }
    @Test fun aServerThatSaysNothingAboutItsCacheIsTakenAtItsWord() {
        fun told(line: String, program: HomeProgram?) = ask(lines(line), program = program).first.filterIsInstance<ChatEvent.Usage>().single().told
        assertFalse(told("""{"message":{"content":"a"},"done":true,"prompt_eval_count":9,"eval_count":1}""", HomeProgram.Ollama))
        assertTrue(told("""{"message":{"content":"a"},"done":true,"prompt_eval_count":9,"prompt_eval_cached_count":0,"eval_count":1}""", HomeProgram.Ollama))
        assertFalse(told("""data: {"choices":[],"usage":{"prompt_tokens":9,"completion_tokens":1}}""", null))
        assertTrue(told("""data: {"choices":[],"usage":{"prompt_tokens":9,"completion_tokens":1,"prompt_tokens_details":{"cached_tokens":0}}}""", null))
        assertTrue(told("""data: {"choices":[],"timings":{"prompt_n":9,"cache_n":0,"predicted_n":1}}""", null))
    }
    @Test fun toolCallsKeepTheirOrderAndTheirNames() {
        val (got, e) = ask(lines("""{"message":{"content":"","tool_calls":[{"id":"x","function":{"index":0,"name":"battery","arguments":{"z":1,"a":2}}}]},"done":false}""", """{"message":{"content":"","tool_calls":[{"function":{"index":0,"name":"time","arguments":{}}}]},"done":false}""", """{"message":{"content":""},"done":true,"done_reason":"stop"}"""))
        assertNull(e); assertEquals(listOf(ToolCall("x", "battery", """{"z":1,"a":2}"""), ToolCall("call_1", "time", "{}")), got.filterIsInstance<ChatEvent.Calls>().single().calls)
    }
    /** Recorded: without `truncate: false` the start of the chat would be gone and nobody told. */
    @Test fun aChatThatIsTooLongIsRefused() {
        val said = json(javaClass.getResource("/servers/ollama/error-too-long-asked.json")!!.readText()).jsonObject.getValue("body").toString()
        listOf(MockResponse().setResponseCode(400).setBody(said), lines(said)).forEach { r ->
            val e = ask(r).second as RhException; assertTrue(e.message, "4096" in e.message!!); if (e.code == 400) assertEquals(Overflow(4_096), Overflow.parse(e.code, e.message)) }
    }
    @Test fun anAnswerThatStopsInTheMiddleIsCut() = assertTrue(ask(lines("""{"message":{"content":"Hel"},"done":false}""")).second is CutOff)
    @Test fun aWindowThatIsNotKnownIsNotGuessed() = assertNull(ask(lines("""{"message":{"content":"a"},"done":true}"""), loaded = false).third.second["options"])
    @Test fun everyOtherServerIsAskedAsBefore() = listOf(null, HomeProgram.Lemonade, HomeProgram.LmStudio).forEach {
        val (path, body) = ask(MockResponse().setBody("data: [DONE]\n"), program = it).third; assertEquals("/v1/chat/completions", path); assertFalse("options" in body) }
}
