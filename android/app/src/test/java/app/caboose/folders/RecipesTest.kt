package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test

/** The block catalogue and the recipe schema, as recipes.json says. The iPhone reads the same cases. */
class RecipesTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/recipes.json")!!.readText()).jsonObject
    private fun strings(e: JsonElement) = e.jsonArray.map { it.jsonPrimitive.content }

    @Test fun `the catalogue has the blocks and settings of the shared table`() {
        assertEquals(all.getValue("blocks").jsonObject.mapValues { strings(it.value) }, Recipes.BLOCKS)
    }

    @Test fun `the fixed lists are those of the shared table`() {
        val l = all.getValue("lists").jsonObject
        assertEquals(strings(l.getValue("actions")), Recipes.ACTIONS)
        assertEquals(strings(l.getValue("groups")), Recipes.GROUPS)
        assertEquals(strings(l.getValue("sorts")), Recipes.SORTS)
        assertEquals(strings(l.getValue("dates")), Recipes.DATES)
        assertEquals(strings(l.getValue("periods")), Recipes.PERIODS)
        assertEquals(strings(l.getValue("by")), Recipes.BY)
        assertEquals(strings(l.getValue("sections")), Recipes.SECTIONS)
    }

    @Test fun `a recipe passes the schema or names its first fault`() = all.getValue("check").jsonArray.forEach { c ->
        val o = c.jsonObject; val r = o.getValue("recipe")
        val got = Recipes.check(if (r is JsonPrimitive) r.content else r.toString())
        assertEquals(o["id"]!!.jsonPrimitive.content, o.getValue("fault").jsonPrimitive.content, got.fault)
        assertEquals(o["id"]!!.jsonPrimitive.content, o.getValue("ok").jsonPrimitive.boolean, got.recipe != null)
    }

    @Test fun `the built-in recipes are those of the shared table and pass`() = all.getValue("builtin").jsonObject.forEach { (kind, r) ->
        val mine = Recipes.builtin(kind)!!
        assertEquals(kind, Recipes.check(r.toString()).recipe, mine)
        assertEquals(kind, mine, Recipes.check(Recipes.text(mine)).recipe)
    }

    @Test fun `a kind without a recipe has none`() = assertEquals(null, Recipes.builtin("general"))
}
