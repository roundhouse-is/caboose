package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test

/** The row kinds, their fields and what a folder shows of them, as recipes.json says. The iPhone reads the same cases. */
class RowKindsTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/recipes.json")!!.readText()).jsonObject
    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun numbers(a: JsonArray) = a.mapIndexed { i, x -> x.jsonObject.let { o ->
        FolderEntry(id = i + 1L, kind = "number", label = o.str("label")!!, value = o.str("value")!!, quote = "", doubt = o.str("doubt")!!, at = o.getValue("at").jsonPrimitive.long,
            confirmed = o["confirmed"]?.jsonPrimitive?.boolean ?: false)
    } }

    @Test fun `every row kind has the fields and visibility of the shared table`() {
        val want = all.getValue("kinds").jsonObject.mapValues { (_, f) -> f.jsonObject.mapValues { it.value.jsonPrimitive.content } }
        assertEquals(want, RowKinds.all.mapValues { (_, f) -> f.mapValues { it.value.name } })
    }

    @Test fun `a recipe moves a field only towards less`() = all.getValue("lower").jsonArray.forEach { c ->
        val o = c.jsonObject
        assertEquals(o.str("why"), o.getValue("ok").jsonPrimitive.boolean, RowKinds.lower(o.str("kind")!!, o.str("field")!!, Seen.valueOf(o.str("to")!!)))
    }

    @Test fun `only row fields are numbers on top`() = all.getValue("keys").jsonArray.forEach { c ->
        val o = c.jsonObject
        assertEquals(o.str("id"), o.getValue("key").jsonArray.map { it.jsonPrimitive.content }, RowKinds.key(numbers(o.getValue("numbers").jsonArray)).map { it.value })
    }

    @Test fun `a warning field speaks in the row only when it is wrong`() = all.getValue("warnings").jsonArray.forEach { c ->
        val o = c.jsonObject
        assertEquals(o.str("id"), o.getValue("warnings").jsonArray.map { it.jsonPrimitive.content }, RowKinds.warnings(numbers(o.getValue("numbers").jsonArray)))
        // The warning on top carries the This is right of the number it speaks of, one number per warning.
        val warned = RowKinds.warned(numbers(o.getValue("numbers").jsonArray))
        assertEquals(o.str("id"), o.getValue("warnings").jsonArray.map { it.jsonPrimitive.content }, warned.mapNotNull(RowKinds::warning))
    }
}
