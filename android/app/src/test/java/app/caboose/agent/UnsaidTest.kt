package app.caboose.agent

import app.caboose.calendar.CalendarAdd
import app.caboose.calendar.EventCard
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test

/** Fields that a model fills in with nothing. Shared with the iPhone app. */
class UnsaidTest {
    @Test fun aFieldThatSaysNothingIsLeftOut() {
        val v = Json.parseToJsonElement(javaClass.getResource("/unsaid.json")!!.readText()).jsonObject
        assertEquals(v["none"]!!.jsonPrimitive.int, EventCard.NONE)
        for (c in v["cases"]!!.jsonArray.map { it.jsonObject }) {
            val tool = c["tool"]!!.jsonPrimitive.content; val got = Unsaid.drop(tool, c["given"]!!.jsonObject)
            assertEquals("$c", c["left"] ?: c["given"], got)
            // The call can be read then.
            if (tool == CalendarAdd.NAME) assertEquals("$c", c["reminder"]?.jsonPrimitive?.int, CalendarAdd.events(got).single().reminder)
        }
    }
}
