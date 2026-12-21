package app.caboose.notforme

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** Identity, the search filter, the tail line and the fold, by `not-for-me.json`, which the iPhone app runs too. */
class NotForMeTest {
    private val v = Json.parseToJsonElement(NotForMeTest::class.java.getResource("/not-for-me.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = get(k)?.takeIf { it != JsonNull }?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun cases(k: String) = v.getValue(k).jsonArray.map { it.jsonObject }
    private fun place(o: JsonObject) = NotForMe.Place(o.s("name"), o.s("address"), o.s("host"), o.s("phone"), o.s("reason"), o["at"]?.jsonPrimitive?.long ?: 0L)
    private val list get() = cases("list").map(::place)

    @Test fun normalises() {
        for (c in cases("flat")) assertEquals(c.s("in"), c.s("want"), NotForMe.flat(c.s("in")))
        for (c in cases("name")) assertEquals(c.s("in"), c.s("want"), NotForMe.name(c.s("in")))
        for (c in cases("host")) assertEquals(c.s("in"), c.s("want"), NotForMe.host(c.s("in")))
        for (c in cases("phone")) assertEquals(c.s("in"), c.s("want"), NotForMe.phone(c.s("in")))
    }

    @Test fun matchesByIdentity() {
        for (c in cases("same")) {
            val a = place(c.getValue("a").jsonObject); val b = place(c.getValue("b").jsonObject)
            assertEquals(c.s("why"), c.getValue("want").jsonPrimitive.boolean, NotForMe.same(a, b))
            assertEquals(c.s("why") + ", turned round", c.getValue("want").jsonPrimitive.boolean, NotForMe.same(b, a))
        }
    }

    @Test fun searchResultsLeaveOutThePlaces() {
        val hits = cases("hits")
        val got = NotForMe.filter(hits, list, { it.s("title") }, { it.s("url") }, { it.s("snippet") })
        for (h in hits) assertEquals(h.s("why"), h.getValue("out").jsonPrimitive.boolean, h !in got.kept)
        assertEquals(v.getValue("left_out").jsonArray.map { it.jsonPrimitive.content }, got.leftOut)
        assertEquals(hits, NotForMe.filter(hits, emptyList(), { it.s("title") }, { it.s("url") }, { it.s("snippet") }).kept)
        for (c in cases("left_out_line")) assertEquals(c.s("want"), NotForMe.leftOutLine(c.getValue("n").jsonPrimitive.int))
    }

    @Test fun aHeldChipFindsItsPlace() {
        val brenner = list.first()
        for (c in cases("chip_is")) assertEquals(c.s("chip"), c.getValue("want").jsonPrimitive.boolean, NotForMe.chipIs(c.s("chip"), brenner))
        val sources = cases("sources").map { it.s("title") to it.s("url") }
        for (c in cases("chip_source")) assertEquals(c.s("chip"), c["want"]?.jsonPrimitive?.intOrNull, NotForMe.chipSource(c.s("chip"), sources))
        for (c in cases("title_name")) assertEquals(c.s("title"), c.s("want"), NotForMe.titleName(c.s("title")))
    }

    @Test fun theTailNamesThemNewestFirst() {
        assertEquals(v.s("tail"), NotForMe.tail(list.reversed()))
        assertEquals(v.s("tail_empty"), NotForMe.tail(emptyList()))
        val many = (1..30).map { NotForMe.Place("Place $it", at = it.toLong()) }
        val line = NotForMe.tail(many)
        assertEquals(v.getValue("tail_max").jsonPrimitive.int, line.count { it == ';' } + 1)
        assert(line.contains("Place 30") && !line.contains("Place 10;"))
    }

    @Test fun theWords() {
        val n = v.getValue("note").jsonObject
        assertEquals(n.s("want"), NotForMe.note(n.s("name")))
        assertEquals(n.s("sheet"), NotForMe.sheetLine(n.s("name")))
        for (c in cases("receipt")) assertEquals(c.s("want"), NotForMe.receipt(list.first(), c.getValue("again").jsonPrimitive.boolean))
        v.getValue("hidden_line").jsonObject.let { assertEquals(it.s("want"), NotForMe.hiddenLine(it.getValue("n").jsonPrimitive.int)) }
        v.getValue("part_title").jsonObject.let { assertEquals(it.s("want"), NotForMe.partTitle(it.getValue("n").jsonPrimitive.int)) }
    }

    @Test fun farAndUnknownFoldIntoOneLastRow() {
        for (c in cases("fold")) {
            val km = c.getValue("km").jsonArray.map { it.jsonPrimitive.doubleOrNull }
            val f = NotForMe.fold(km, c.getValue("radius").jsonPrimitive.double)
            assertEquals("$km", c.getValue("shown").jsonArray.map { it.jsonPrimitive.int }, f.shown)
            assertEquals("$km", c.getValue("rest").jsonArray.map { it.jsonPrimitive.int }, f.rest)
            assertEquals("$km", c.s("line"), f.restLine)
        }
        for (c in cases("radius")) assertEquals(c.getValue("want").jsonPrimitive.double, NotForMe.radius(c["search"]?.jsonPrimitive?.doubleOrNull), 0.0)
        for (c in cases("km")) assertEquals(c.s("want"), NotForMe.km(c.getValue("m").jsonPrimitive.double))
    }

    @Test fun anOpenedDoctorSaysWhatWasNotFoundOnce() {
        for (c in cases("not_found")) {
            val read = c.s("read").ifEmpty { null }?.let { LocalDate.parse(it) }
            assertEquals(c.s("want"), NotForMe.notFoundLine(c.getValue("missing").jsonArray.map { it.jsonPrimitive.content }, c.getValue("pages").jsonPrimitive.int, c.getValue("flagged").jsonPrimitive.boolean, read))
        }
        for (c in cases("folded")) assertEquals(c.s("want"), NotForMe.foldedLine(c.s("distance"), c.getValue("facts").jsonArray.map { it.jsonPrimitive.content }, c.s("flag")))
    }
}
