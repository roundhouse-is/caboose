package app.caboose.ui

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules of `tables.json`, which the iPhone runs too. */
class TableShapeTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/tables.json")!!.readText()).jsonObject
    private fun all(key: String) = v.getValue(key).jsonArray.map { it.jsonObject }
    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content
    private fun table(md: String) = parseBlocks(md).single() as Block.Table
    private fun cell(s: String) = plain(s).let { p -> TableShape.cell(p) { a, b -> (b - a).toFloat() } }
    private fun fit(t: Block.Table) = TableShape.Fit(t.cols.map(::cell), t.rows.map { r -> r.map(::cell) }, numeric(t.rows), 1f, 2f)

    @Test fun aNumberMayCarryItsSign() {
        v.getValue("numbers").jsonArray.map { it.jsonPrimitive.content }.forEach { assertEquals(it, setOf(0), numeric(listOf(listOf(it)))) }
        v.getValue("words").jsonArray.map { it.jsonPrimitive.content }.forEach { assertEquals(it, emptySet<Int>(), numeric(listOf(listOf(it)))) }
    }

    @Test fun theWidthDecides() = all("shapes").forEach { c ->
        val f = fit(table(c.str("table")))
        c.getValue("want").jsonObject.forEach { (at, want) -> assertEquals("${c.str("name")}, $at", want.jsonPrimitive.content, f.shape(at.trimEnd('+').toFloat(), at.endsWith("+")).name.lowercase()) }
    }

    @Test fun aTableThatIsWrittenBecomesAListOnceAndStaysOne() = all("shapes").forEach { c ->
        val t = table(c.str("table"))
        for (width in 10..90) for (big in listOf(false, true)) {
            val seen = (0..t.rows.size).map { n -> fit(t.copy(rows = t.rows.take(n))).shape(width.toFloat(), big) }
            assertEquals("${c.str("name")}, $width", seen.sorted(), seen)
        }
    }

    @Test fun theColumnsFillTheWidthAndNoCellTakesThreeLines() = all("shapes").forEach { c ->
        val t = table(c.str("table")); val f = fit(t)
        for (width in 10..90) if (t.cols.size > 1 && f.shape(width.toFloat(), false) == TableShape.Shape.Table) {
            val w = f.widths(width.toFloat())
            assertTrue("${c.str("name")}, $width", w.sum() + 2 * (w.size - 1) <= width + 0.01f)
            (t.rows + listOf(t.cols)).forEach { r -> r.forEachIndexed { i, x -> assertTrue("$x at ${w[i]}", cell(x).need <= w[i] + 0.01f) } }
        }
    }

    @Test fun onlyLongTextWraps() = all("widths").forEach { c ->
        assertEquals(c.str("name"), c.getValue("want").jsonArray.map { it.jsonPrimitive.float }, fit(table(c.str("table"))).widths(c.getValue("width").jsonPrimitive.float))
    }

    @Test fun aListHasATitleAPriceAndTheRest() = all("lists").forEach { c ->
        val name = c.str("name"); val t = table(c.str("table"))
        val roles = TableShape.Roles(t.cols, t.rows)
        assertEquals(name, c["title"]?.jsonPrimitive?.int ?: 0, roles.title)
        assertEquals(name, c["above"]?.jsonArray?.map { it.jsonPrimitive.contentOrNull } ?: t.rows.map { null }, roles.above)
        assertEquals(name, c.getValue("lead").jsonPrimitive.intOrNull, roles.lead)
        assertEquals(name, c.getValue("rest").jsonArray.map { r -> r.jsonArray.map { it.jsonPrimitive.int } }, t.rows.map { roles.rest(it) })
        assertEquals(name, c.getValue("marked").jsonArray.map { it.jsonPrimitive.int }.toSet(), roles.marked)
        assertEquals(name, c.getValue("links").jsonArray.map { it.jsonPrimitive.contentOrNull }, t.rows.map { TableShape.link(it) })
        assertEquals(name, c.getValue("said").jsonArray.map { it.jsonPrimitive.content }, t.rows.mapIndexed { i, r -> spokenRow(t.cols.map(::plain), r.map(::plain), roles.title, roles.above[i]) })
    }

    @Test fun aRowIsShownOnceItIsWhole() = all("live").forEach { assertEquals(it.str("shown"), TableShape.settled(it.str("text"), it["ended"]?.jsonPrimitive?.boolean ?: false)) }
}
