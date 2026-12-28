package app.caboose.ui

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Who gets the height in Live, by the vectors that the iPhone reads too. */
class LiveRoomTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/live-room.json")!!.readText()).jsonObject
    private fun each(name: String) = all[name]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.f(k: String) = this[k]!!.jsonPrimitive.float

    @Test fun theRoomIsGivenAsOnTheOtherPhone() {
        assertTrue(each("cases").size > 9)
        for (c in each("cases")) {
            val want = LiveRoom.Place(c["shown"]!!.jsonPrimitive.boolean, c.f("top"), c.f("words"), c.f("more"))
            assertEquals(c["name"].toString(), want, LiveRoom.place(c.f("room"), c.f("picture"), c.f("tag"), c.f("line"), c["lines"]!!.jsonPrimitive.int, c.f("asks"), c.f("rest")))
        }
        for (s in each("sizes")) { assertEquals(s.f("dial"), LiveRoom.dial(s.f("window"), s["big"]!!.jsonPrimitive.boolean), 0f); assertEquals(s["lines"]!!.jsonPrimitive.int, LiveRoom.lines(s.f("window"))) }
        for (m in each("most")) assertEquals(m.f("most"), LiveRoom.most(m.f("room"), m.f("tag"), m.f("line"), m.getValue("big").jsonPrimitive.boolean), 0.01f)
    }

    /** The words that a person reads do not get another size or place because more of them come. */
    @Test fun anAnswerThatGrowsIsTheSameAnswer() {
        val a = LiveAnswer("The first train"); val b = a.next("The first train leaves at eight.")
        assertSame(a, b); assertTrue(b.grew); assertEquals("The first train", b.first)
        val c = b.next("You change once."); assertNotSame(b, c); assertFalse(c.grew)
        assertFalse("nothing was there yet", LiveAnswer("").next("Hello").grew)
    }
}
