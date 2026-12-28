package app.caboose.asks

import app.caboose.net.Scored
import app.caboose.net.Word
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The words and the readings of `spoken-judge.json`, which the iPhone has too. */
class SpokenJudgeTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/spoken-judge.json")!!.readText()).jsonObject
    private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

    @Test fun `the questions are those of the vectors`() {
        assertEquals(listOf(v.text("means"), v.text("besides"), v.text("named"), v.text("agrees"), v.text("sort"), v.text("rest")),
            listOf(SpokenJudge.MEANS, SpokenJudge.BESIDES, SpokenJudge.NAMED, SpokenJudge.AGREES, SpokenJudge.SORT, SpokenJudge.REST))
        assertEquals(v["options"]!!.jsonArray.map { it.jsonArray[0].jsonPrimitive.content to it.jsonArray[1].jsonPrimitive.content }, SpokenJudge.OPTIONS.toList())
    }

    @Test fun `only three that say yes are a yes`() {
        for (c in v["read"]!!.jsonArray.map { it.jsonObject }) {
            val scored = when (val s = c["scored"]!!) {
                is JsonObject -> Scored.Of(buildJsonObject {
                    put("means", buildJsonObject { put("probabilities", s["means"]!!) })
                    for (k in listOf("besides", "named")) put(k, buildJsonObject { put("noul", s[k]!!) })
                })
                else -> if (s.jsonPrimitive.content == "missing") Scored.Missing else Scored.Silent
            }
            val word = c.text("agrees")?.let { a -> Word.entries.first { it.name.equals(a, true) } }
            assertEquals(c.text("name"), Reply.valueOf(c.text("reply")!!.uppercase()), SpokenJudge.read(c.text("sorted"), word, scored, c.text("rest")))
        }
    }

    @Test fun `one check is enough for what can be taken back`() = runBlocking {
        for (c in v["light"]!!.jsonArray) assertEquals("$c", c.jsonArray[1].jsonPrimitive.content.uppercase(), SpokenJudge.read(c.jsonArray[0].jsonPrimitive.contentOrNull).name)
        assertEquals(v["whole"]!!.jsonArray.associate { it.jsonArray[0].jsonPrimitive.content to it.jsonArray[1].jsonPrimitive.content }, SpokenJudge.WHOLE)
        val asked = mutableListOf<String>()
        val reply = SpokenJudge.ask("Shall I add it?", "Ja, trag's ein.", light = true, SpokenJudge.Judges(
            decide = { _, _, _ -> asked += "scores"; Scored.Missing }, word = { _, _, _ -> asked += "word"; Word.No }, sort = { system, data, _ -> asked += if (system == SpokenJudge.SORT) "sort" else "rest"; assertTrue(data, "to your calendar?" in data); "yes" }))
        assertEquals(Reply.YES to listOf("sort"), reply to asked)
    }

    @Test fun `a check that never answers is asked once more, and no third time`() = runTest {
        var n = 0
        assertEquals("yes", SpokenJudge.asked { if (++n == 1) awaitCancellation() else "yes" }); assertEquals(2 to SpokenJudge.AGAIN_MS, n to testScheduler.currentTime)
        n = 0; assertEquals("slow", SpokenJudge.asked { if (++n == 1) { delay(2_000); "slow" } else awaitCancellation() }); assertEquals(2, n)
        n = 0; assertEquals("quick", SpokenJudge.asked { n++; "quick" }); assertEquals(1, n)
        n = 0; assertEquals(null, SpokenJudge.asked<String> { n++; null }); assertEquals(2, n)
    }

    @Test fun `the judges get the question and the words, and nothing of a card`() = runBlocking {
        val seen = mutableListOf<String>()
        val reply = SpokenJudge.ask("Shall I send it?", "Ja, schick sie ab, Müller 東京", light = false, SpokenJudge.Judges(
            decide = { _, state, _ -> seen += state.toString(); Scored.Missing },
            word = { _, data, _ -> seen += data; Word.Yes },
            sort = { system, data, _ -> seen += data; if (system == SpokenJudge.REST) "none" else "yes" }))
        assertEquals(Reply.YES, reply)
        assertEquals(List(4) { """{"asked":"Shall I send it?","said":"Ja, schick sie ab, Müller 東京"}""" }, seen)
    }
}
