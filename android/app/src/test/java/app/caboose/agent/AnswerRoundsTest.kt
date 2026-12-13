package app.caboose.agent

import app.caboose.net.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** `answer-rounds.json` says how the rounds of an answer are joined and how they are told apart again. The iPhone app runs the same cases. */
class AnswerRoundsTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/answer-rounds.json")!!.readText()).jsonObject
    private fun cases(k: String, n: Int) = all.getValue(k).jsonArray.map { it.jsonObject }.also { assertEquals(n, it.size) }
    private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content

    @Test fun roundsAreJoinedTheSameWay() {
        for (c in cases("shown", 7)) {
            val s = Said()
            assertEquals(c.s("answer"), c.getValue("rounds").jsonArray.joinToString("") { r -> s.round(); r.jsonArray.joinToString("") { s.add(it.jsonPrimitive.content) } })
        }
    }
    @Test fun theLastPartIsFoundTheSameWay() {
        for (c in cases("rest", 6)) {
            val rounds = c.getValue("rounds").jsonArray.map { KeptRound(it.jsonPrimitive.content, listOf(KeptCall("a", "web_fetch", "{}", "x"))) }
            assertEquals(c.s("rest"), KeptTurn(c.s("lead"), rounds, apart = true).rest(c.s("answer")))
        }
    }
}
