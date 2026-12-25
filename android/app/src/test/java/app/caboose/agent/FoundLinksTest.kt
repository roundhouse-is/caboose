package app.caboose.agent

import app.caboose.browser.ReadPageCard
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** The cases of `found-links.json`, which the iPhone reads too. */
class FoundLinksTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/found-links.json")!!.readText()).jsonObject
    private fun list(k: String) = v.getValue(k).jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()

    @Test fun anAddressCountsOnlyWhenARealSourceGaveIt() {
        val found = FoundLinks.of(
            list("steps").mapIndexed { i, s -> ToolStep("$i", "web", status = s.s("state"), sources = s["sources"]?.jsonArray.orEmpty().map { SearchSource("A page", it.jsonPrimitive.content) },
                readPage = s["read"]?.let { ReadPageCard(s.s("read"), "", failed = s["readFailed"]?.jsonPrimitive?.boolean ?: false) }) },
            list("calls").mapIndexed { i, c -> KeptCall("$i", c.s("name"), c.s("args"), c.s("result")) },
            v.getValue("person").jsonArray.map { it.jsonPrimitive.content }, list("papers").map { FoundLinks.Paper(it.s("name"), it.s("text")) })
        val wrong = list("cases").filter { c -> FoundLinks.pick(c.s("link"), found).let { (it?.url.orEmpty() to it?.from?.name?.lowercase().orEmpty()) != c.s("expect") to c.s("from") } }
        assertEquals("", wrong.joinToString("\n") { "${it.s("name")}: ${FoundLinks.pick(it.s("link"), found)}" })
        assertNull("nothing remembered", FoundLinks.pick("https://teehaus-nord.example/alma", emptyList()))
    }
}
