package app.caboose.net

import app.caboose.agent.ListState
import app.caboose.agent.Overflow
import app.caboose.agent.PhotoRefusal
import app.caboose.data.ModelJob
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** The cases in `chatgpt.json`, which both apps read. */
class ResponsesTest {
    private val cases = Json.parseToJsonElement(javaClass.getResource("/chatgpt.json")!!.readText()).jsonObject
    private fun each(name: String, f: (JsonObject) -> Unit) = cases.getValue(name).jsonArray.forEach { f(it.jsonObject) }
    private val JsonObject.name get() = text("name")!!
    private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

    private fun body(c: JsonObject) = ResponsesBody.of("m", c.getValue("messages").jsonArray, c["tools"] as? JsonArray, c.text("choice") ?: "auto").toString()

    @Test fun everyRequestIsWrittenByteForByte() = each("requests") { assertEquals(it.name, it.getValue("body").toString(), body(it)) }

    @Test fun oneTurnIsTheBeginningOfTheNext() {
        val two = cases.getValue("requests").jsonArray.take(2).map { body(it.jsonObject) }
        assertTrue(two[1].startsWith(two[0].removeSuffix("]}")))
    }
    @Test fun nothingIsSentThatThisWayRefuses() {
        val no = setOf("background", "conversation", "max_output_tokens", "max_tool_calls", "metadata", "moderation", "multi_agent", "prompt", "prompt_cache_retention", "safety_identifier", "temperature", "top_logprobs", "top_p", "truncation", "user", "previous_response_id")
        each("requests") { c ->
            val b = Json.parseToJsonElement(body(c)).jsonObject
            assertTrue(c.name, (b.keys intersect no).isEmpty()); assertEquals("false", b["store"].toString()); assertEquals("true", b["stream"].toString())
            assertTrue(c.name, b.getValue("input").jsonArray.none { it.jsonObject["role"]?.jsonPrimitive?.content == "system" })
        }
    }
    @Test fun aLongIdOfAnotherServerIsShortenedTheSameWayInBothPlaces() {
        val long = "x".repeat(90)
        val input = ResponsesBody.of("m", Json.parseToJsonElement("""[{"role":"assistant","content":"","tool_calls":[{"id":"$long","function":{"name":"a","arguments":"{}"}}]},{"role":"tool","tool_call_id":"$long","content":"1"}]""").jsonArray, null).getValue("input").jsonArray
        val ids = input.map { it.jsonObject.text("call_id")!! }
        assertEquals(ids[0], ids[1]); assertTrue(ids[0].length <= 64)
    }

    private fun shown(e: ChatEvent): JsonObject = buildJsonObject {
        when (e) {
            is ChatEvent.Delta -> put("text", e.text)
            is ChatEvent.Reasoning -> put("thinking", e.text)
            is ChatEvent.Writing -> { put("writing", e.index); put("name", e.name); put("delta", e.delta) }
            is ChatEvent.Calls -> put("calls", JsonArray(e.calls.map { c -> JsonArray(listOf(c.id, c.name, c.args).map(::JsonPrimitive)) }))
            is ChatEvent.Usage -> put("usage", JsonArray(listOf(e.prompt, e.cached, e.completion).map(::JsonPrimitive)))
            is ChatEvent.Done -> { put("done", e.finish); put("model", e.model) }
            ChatEvent.Unsaid -> put("unsaid", true)
        }
    }
    @Test fun everyStreamIsRead() = each("streams") { c ->
        val r = ResponsesReader()
        val events = c.getValue("lines").jsonArray.flatMap { r.take(it.jsonPrimitive.content) }.map(::shown)
        assertEquals(c.name, c.getValue("events").toString(), JsonArray(events).toString())
        val end = r.end
        assertEquals(c.name, c.text("end"), when (end) { null -> null; ResponsesReader.End.Whole -> "whole"; is ResponsesReader.End.Short -> "short"; is ResponsesReader.End.Failed -> "failed"; is ResponsesReader.End.Broken -> "broken" })
        if (end is ResponsesReader.End.Failed) {
            val f = ChatGptFault.of("s", 0, end.error, end.said)
            c.text("why")?.let { assertEquals(c.name, it, (f as ServiceFault).why.name) }
            c.text("status")?.let { assertEquals(c.name, it.toInt(), f.code) }
        }
    }

    @Test fun everyErrorIsPutIntoWords() = each("errors") { c ->
        val b = c.getValue("body").jsonObject; val e = b["error"] ?: b["detail"]
        val said = (e as? JsonObject)?.text("message") ?: (e as JsonPrimitive).content
        val f = ChatGptFault.of("s", c.text("status")!!.toInt(), e, said, c.text("request"))
        assertEquals(c.name, c.text("why"), (f as? ServiceFault)?.why?.name)
        c.text("says")?.let { assertTrue("${c.name}: ${f.message}", it in f.message!!) }
        assertEquals(c.name, c["again"] != null, (f as? ServiceFault)?.why == ServiceFault.Why.Later)
        assertEquals(c.name, c["photo"] != null, PhotoRefusal.told(f.code, f.said))
        assertEquals(c.name, c["long"] != null, Overflow.parse(f.code, f.said) != null)
        assertFalse("no word of the code for a person: ${f.message}", "subscription_sharing" in f.message!!)
        if (f is ServiceFault) assertTrue("${c.name}: ${f.message}", f.message!!.endsWith(ServiceFault.KEPT))
    }

    @Test fun theListKeepsTheOrderAndTheNamesOfOpenAI() {
        val m = cases.getValue("models").jsonObject
        val l = ChatGpt.list(m.getValue("body").toString())!!
        assertEquals(m.getValue("shown").jsonArray.map { it.jsonArray.map { x -> x.jsonPrimitive.content } }, l.forJob(ModelJob.Chat).map { listOf(it.id, l.title(it.id)) })
        assertEquals(ListState.Full, l.state); assertTrue(l.models.all { it.tools == true && it.vision == null })
        ModelJob.entries.filter { it != ModelJob.Chat && it != ModelJob.Second && it != ModelJob.Research }.forEach { assertTrue(it.name, l.forJob(it).isEmpty()) }
        assertNull(ChatGpt.list("""{"data":[]}""")); assertNull(ChatGpt.list("<html>"))
    }
}
