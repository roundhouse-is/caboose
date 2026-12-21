package app.caboose.agent

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test

/** Ids in words, from the cases in id_words.json that the iPhone app runs too. */
class IdWordsTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/id_words.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    @Test fun idsReadAsNames() {
        val names = doc["names"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }
        for (c in doc["cases"]!!.jsonArray.map { it.jsonObject }) assertEquals(c.s("about"), c.s("shown"), IdWords.plain(c.s("text"), names))
        for (c in doc["values"]!!.jsonArray.map { it.jsonObject }) assertEquals(c.s("about"), c.s("shown"), IdWords.plain(c.s("text"), names, values = true))
    }

    @Test fun aMailInAResultGivesItsSubject() {
        val f = doc["fence"]!!.jsonObject
        assertEquals(mapOf(f.s("id") to f.s("subject")), IdWords.subjects(listOf(f.s("result"), "No mail found.")))
    }
}
