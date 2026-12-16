package app.caboose.ui

import app.caboose.folders.PaperMarkFiles
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** The cases of paper-marks.json, which the iPhone reads too, and the size of the small picture at each text size. */
class PaperLookTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/paper-marks.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
    private fun JsonObject.b(k: String) = this[k]!!.jsonPrimitive.boolean
    private fun JsonObject.i(k: String) = this[k]!!.jsonPrimitive.int
    private fun JsonObject.l(k: String) = this[k]!!.jsonArray
    private fun cases(k: String) = doc.l(k).map { it.jsonObject }

    @Test fun eachKindGetsItsMark() = cases("marks").forEach { c ->
        assertEquals(c.s("case"), c.s("mark"), PaperMarkFiles.mark(c.s("kind").ifEmpty { null }).name.lowercase())
    }

    @Test fun theViewerGoesThroughThePapersInTheirOrder() = cases("viewer").forEach { c ->
        val papers = c.l("papers").map { it.jsonObject.let { p -> p.b("file") to p.b("words") } }
        val items = PaperLook.items(papers)
        assertEquals(c.s("case"), c.l("items").map { it.jsonPrimitive.int }, items)
        val at = items.indexOf(c.i("tapped"))
        assertEquals(c.s("case"), c.i("at"), at)
        assertEquals(c.s("case"), c.s("says"), PaperLook.says(at, items.size))
        assertEquals(c.s("case"), c.b("next"), at < items.lastIndex)
        assertEquals(c.s("case"), c.b("previous"), at > 0)
    }

    @Test fun eachPaperOffersWhatItHas() = cases("actions").forEach { c ->
        assertEquals(c.s("case"), c.l("bar").map { it.jsonPrimitive.content }, PaperLook.bar(c.b("file"), c.b("words")))
        assertEquals(c.s("case"), c.l("menu").map { it.jsonPrimitive.content }, PaperLook.menu(c.b("file"), c.b("words"), c.b("open")))
    }

    @Test fun theRowSaysThePagesOnceTheFirstIsDrawn() = cases("details").forEach { c ->
        assertEquals(c.s("case"), c.s("detail"), PaperLook.detail(c["name"]?.jsonPrimitive?.content, c.s("kind"), c["pages"]?.jsonPrimitive?.int, c.s("size")))
    }

    @Test fun thePictureStandsBesideTheWordsAndGrowsWithThem() {
        assertEquals(PaperLook.Size(64f, 64f, false), PaperLook.size(1f))
        assertEquals(PaperLook.Size(64f, 64f, false), PaperLook.size(0.85f))
        PaperLook.size(1.3f).let { assertFalse(it.above); assertEquals(83.2f, it.w, 0.01f); assertEquals(it.w, it.h, 0f) }
    }

    @Test fun atTheLargestTextThePictureGoesAboveTheWords() {
        for (scale in listOf(1.5f, 1.8f, 2f)) assertEquals("$scale", PaperLook.Size(168f, 112f, true), PaperLook.size(scale))
    }

    @Test fun libraryShowsTwoPicturesARowAtTheLargestText() {
        assertEquals(3, Adaptive.tiles(1f)); assertEquals(3, Adaptive.tiles(1.3f))
        assertEquals(2, Adaptive.tiles(1.5f)); assertEquals(2, Adaptive.tiles(2f))
    }
}
