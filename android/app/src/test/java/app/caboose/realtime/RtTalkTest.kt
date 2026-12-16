package app.caboose.realtime

import app.caboose.net.parseList
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cases in `realtime.json`, which both apps run. */
class RtTalkTest {
    private val cases = Json.parseToJsonElement(javaClass.getResource("/realtime.json")!!.readText()).jsonObject
    private fun each(k: String) = cases[k]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    private fun config(c: JsonObject) = RtConfig(c.s("instructions"), c["tools"]!!.jsonArray,
        c["history"]!!.jsonArray.map { it.jsonObject.let { h -> h.s("role") to h.s("text") } }, c["rate"]!!.jsonPrimitive.int, c["max_rounds"]!!.jsonPrimitive.int,
        c["transcribe"]?.jsonPrimitive?.contentOrNull)

    private fun input(e: JsonObject): RtIn = when {
        "server" in e -> RtIn.Server(e["server"]!!.jsonObject)
        "played_ms" in e -> RtIn.Played(e["played_ms"]!!.jsonPrimitive.long)
        "played_all" in e -> RtIn.PlayedAll
        "interrupt" in e -> RtIn.Interrupt
        "results" in e -> RtIn.Results(e["results"]!!.jsonArray.map { it.jsonObject.let { r -> r.s("call_id") to r.s("output") } })
        else -> RtIn.Tail(e.s("tail"))
    }

    private fun turnJson(t: RtTurn) = buildJsonObject {
        put("user", t.user); put("assistant", t.assistant)
        putJsonArray("calls") { t.calls.forEach { c -> addJsonObject { put("call_id", c.callId); put("name", c.name); put("arguments", c.arguments); put("output", c.output) } } }
        put("cut", t.cut)
    }

    @Test fun everyTalkSendsAndSavesWhatItsCaseSays() {
        assertTrue(each("talks").size >= 12)
        for (case in each("talks")) {
            val name = case.s("name")
            val talk = RtTalk(config(case["config"]!!.jsonObject))
            val sent = mutableListOf<JsonElement>(); val effects = mutableListOf<String>(); val turns = mutableListOf<JsonElement>()
            for (e in case["events"]!!.jsonArray) for (o in talk.step(input(e.jsonObject))) when (o) {
                is RtOut.Send -> sent += o.event
                RtOut.Ready -> effects += "ready"
                RtOut.NeedTail -> effects += "tail"
                is RtOut.Play -> effects += "play ${o.pcm.size}"
                RtOut.Stop -> effects += "stop"
                is RtOut.Calls -> effects += "calls " + o.calls.joinToString(",") { it.name }
                is RtOut.Saved -> { effects += "turn"; turns += turnJson(o.turn) }
                is RtOut.Failed -> effects += "failed ${o.code}"
            }
            assertEquals(name, case["sent"]!!.jsonArray.toList(), sent)
            assertEquals(name, case["effects"]!!.jsonArray.map { it.jsonPrimitive.content }, effects)
            assertEquals(name, case["turns"]!!.jsonArray.toList(), turns)
        }
    }

    @Test fun aRealtimeModelIsFoundOnlyFromWhatTheListStates() {
        for (case in each("lists")) {
            val found = parseList(case["body"]!!.toString())!!.models.filter { it.realtime }.map { it.id }
            assertEquals(case.s("name"), case["candidates"]!!.jsonArray.map { it.jsonPrimitive.content }, found)
        }
    }

    @Test fun aChatToolBecomesARealtimeTool() {
        for (case in each("tools")) assertEquals(case.s("name"), case["realtime"], RtWire.tool(case["chat"]!!.jsonObject))
    }

    @Test fun theAskToolIsTheSameInBothApps() = assertEquals(cases["ask"], RtWire.askTool)

    @Test fun aCutAnswerKeepsTheWholeWordsThatWereHeard() {
        for (case in each("cut")) assertEquals(case.s("text"), case.s("kept"), RtWire.kept(case.s("text"), case["played_ms"]!!.jsonPrimitive.long, case["received_ms"]!!.jsonPrimitive.long))
    }
}
