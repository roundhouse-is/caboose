package app.caboose.documents

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** The cases both apps are held to. */
class DocVectorsTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/documents.json")!!.readText()).jsonObject
    private fun each(k: String, f: (JsonObject) -> Unit) = all.getValue(k).jsonArray.map { it.jsonObject }.also { assertTrue(it.isNotEmpty()) }.forEach(f)
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun changes(o: JsonObject) = (o["change"] as? JsonArray).orEmpty().map { c -> c.jsonArray.map { it.jsonPrimitive.content }.let { (how, what, put) -> when (how) { "find" -> Change.Find(what, put); "part" -> Change.Part(what, put); else -> Change.End(put) } } }

    @Test fun callsAreReadAlike() = each("calls") { o ->
        val why = o.s("why"); val c = DocCall.read(o.s("raw")!!)
        if (o["none"] != null) { assertNull(why, c); return@each }
        assertNotNull(why, c); c!!
        assertEquals(why, o.s("name"), c.name); assertEquals(why, o.s("line"), c.about); assertEquals(why, o.s("kind"), c.kind)
        assertEquals(why, o.s("text"), c.text); assertEquals(why, o["closed"]!!.jsonPrimitive.boolean, c.closed); assertEquals(why, changes(o), c.changes)
        val fault = o.s("fault")
        if (fault == null) { assertNull(why, c.fault); assertEquals("$why, and back", c.copy(closed = true), DocCall.read(c.json())) } else assertTrue(why + ": " + c.fault, fault in c.fault!!)
    }

    @Test fun changesAreMadeAlike() = each("changes") { o ->
        val out = DocEdit.apply(o.s("text")!!, o.s("kind") ?: DocKind.MARKDOWN, changes(o)); val fault = o.s("fault")
        if (fault == null) assertEquals(o.s("why"), DocEdit.Out.Done(o.s("out")!!), out)
        else assertTrue(o.s("why") + ": $out", out is DocEdit.Out.Fault && fault in out.line)
    }

    @Test fun aCutTextEndsAtAWholePlace() = each("cut") { assertEquals(it.s("out"), DocEdit.cutBack(it.s("text")!!, it.s("kind") ?: DocKind.MARKDOWN)) }

    @Test fun partsAreCountedAlike() = each("parts") { o ->
        val t = o.s("text")!!; val p = DocParts.of(t, o.s("kind") ?: DocKind.MARKDOWN)
        assertEquals(o["parts"]!!.jsonArray.map { it.jsonPrimitive.content }, p.map { DocParts.names(listOf(it)) })
        assertEquals("nothing is left out", t, p.joinToString("") { t.substring(it.from, it.to) })
    }

    @Test fun ticksAreSetAlike() = each("ticks") { assertEquals(it.s("out"), Ticks.flip(it.s("text")!!, it["nth"]!!.jsonPrimitive.int)) }

    @Test fun aLongPartIsCutBetweenParagraphs() {
        val t = "# A\n\n" + (1..60).joinToString("\n\n") { "Paragraph $it. " + "word ".repeat(20).trim() } + "\n\n# B\n\nb"
        val p = DocParts.of(t, DocKind.MARKDOWN)
        assertTrue(p.size > 3 && p.all { it.to - it.from <= DocParts.MAX }); assertEquals(t, p.joinToString("") { t.substring(it.from, it.to) })
        assertTrue(p.drop(1).all { t.substring(it.from).startsWith("Paragraph") || t.substring(it.from).startsWith("# B") })
        val long = DocParts.of("x".repeat(9_000), DocKind.TEXT); assertEquals(9_000, long.last().to)
    }
}
