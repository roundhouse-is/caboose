package app.caboose.ui

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelProbeTest {
    private fun s(o: kotlinx.serialization.json.JsonObject, k: String, d: String = "") = o[k]?.takeIf { it.toString() != "null" }?.jsonPrimitive?.content ?: d

    @Test fun modelProbeFollowsTheSharedCases() {
        val doc = Json.parseToJsonElement(javaClass.getResource("/model-probe.json")!!.readText()).jsonObject
        for (el in doc.getValue("cases").jsonArray) {
            val c = el.jsonObject
            val id = c.getValue("id").jsonPrimitive.content
            val models = c.getValue("models").jsonArray.map { e -> val o = e.jsonObject; ProbeModel(o.getValue("id").jsonPrimitive.content, o.getValue("text").jsonPrimitive.boolean) }
            val outcomes = c.getValue("outcomes").jsonObject.mapValues { it.value.toString().trim('"') }
            val got = ModelProbe.rule(models, s(c, "chatModel"), outcomes)
            val exp = c.getValue("expect").jsonObject
            assertEquals("$id: order", exp.getValue("order").jsonArray.map { it.jsonPrimitive.content }, got.order)
            assertEquals("$id: kept", exp["kept"]?.takeIf { it.toString() != "null" }?.jsonPrimitive?.content, got.kept)
            val card = exp.getValue("card").jsonObject
            assertEquals("$id: tone", card.getValue("tone").jsonPrimitive.content, got.card.tone)
            assertEquals("$id: title", card.getValue("title").jsonPrimitive.content, got.card.title)
            assertEquals("$id: line", card.getValue("line").jsonPrimitive.content, got.card.line)
        }
    }
}
