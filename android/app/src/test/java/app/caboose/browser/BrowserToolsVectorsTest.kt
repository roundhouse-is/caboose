package app.caboose.browser

import app.caboose.agent.ToolNames
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** The cases of `browser-tools.json`, which the iPhone app runs too. */
class BrowserToolsVectorsTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/browser-tools.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content

    @Test fun theFourToolsAreTheSameOnBothApps() {
        val want = all.getValue("tools").jsonArray.map { it.jsonObject }
        assertEquals(want.map { it.s("name") }, BrowserTools.all.map { it.name })
        for ((i, w) in want.withIndex()) {
            val t = BrowserTools.all[i]
            assertEquals(w.s("label"), t.label)
            val plain = w.s("plain")
            assertEquals(plain, ToolNames.plain(t.label))
            assertFalse(plain.contains('.') || plain.contains('_'))
            assertEquals(w.s("description"), t.description)
            assertEquals(w.s("risk"), t.risk)
            assertEquals(w.s("defaultPerm"), t.defaultPerm)
            val props = t.schema.getValue("properties").jsonObject
            val req = t.schema["required"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
            val ps = w.getValue("parameters").jsonArray.map { it.jsonObject }
            assertEquals(ps.map { it.s("name") }, props.keys.toList())
            for (p in ps) {
                val o = props.getValue(p.s("name")).jsonObject
                assertEquals(p.s("type"), o.getValue("type").jsonPrimitive.content)
                assertEquals(p.s("description"), o.getValue("description").jsonPrimitive.content)
                assertEquals(p.getValue("required").jsonPrimitive.boolean, p.s("name") in req)
            }
        }
    }
}
