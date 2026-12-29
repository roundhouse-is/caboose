package app.caboose.calendar

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** The day of an event against what the person said. Shared with the iPhone app. */
class EventDayTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/event-day.json")!!.readText()).jsonObject

    @Test fun theDayOfAnEventIsPutRightBeforeAnybodyIsAsked() {
        for (c in v["cases"]!!.jsonArray.map { it.jsonObject }) {
            val tool = c["tool"]?.jsonPrimitive?.content ?: CalendarAdd.NAME; val list = if (tool == CalendarAdd.NAME) "events" else "changes"
            val call = buildJsonObject { putJsonArray(list) { add(c["given"]!!) } }
            val got = EventDay.settle(tool, call, c["said"]!!.jsonArray.map { it.jsonPrimitive.content }, c["sourced"]?.jsonPrimitive?.boolean == true, LocalDate.parse(v["today"]!!.jsonPrimitive.content), c["read"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty())
            assertEquals("$c", c["settled"] ?: c["given"], got[list]!!.jsonArray.single())
        }
    }

    /** Red while only what came with the last message counted: the weekday of a letter from one message before was dropped, and nobody was asked. */
    @Test fun aPhotoOfAnEarlierMessageStillHasItsOwnDays() {
        for (c in v["sources"]!!.jsonArray.map { it.jsonObject }) assertEquals("$c", c["sent"]!!.jsonPrimitive.boolean, EventDay.sent(c["chat"]!!.jsonArray.map { it.jsonPrimitive.content.replace('_', '.') }))
        for (c in v["pictured"]!!.jsonArray.map { it.jsonObject }) assertEquals("$c", c["is"]!!.jsonPrimitive.boolean, EventDay.pictured(c["chat"]!!.jsonArray.map { it.jsonPrimitive.content }, c["names"]!!.jsonPrimitive.boolean))
    }

    /** "Lunch with Mara tomorrow" got the minute of the clock. */
    @Test fun theTimeOfTheClockIsNoTimeOfAnEvent() {
        for (c in v["clock"]!!.jsonArray.map { it.jsonObject }) {
            val now = LocalDateTime.parse("2026-12-28T" + c["now"]!!.jsonPrimitive.content)
            assertEquals("$c", c["only"]!!.jsonPrimitive.boolean, EventDay.onlyNow(CalendarAdd.NAME, LocalDateTime.parse(c["at"]!!.jsonPrimitive.content), c["say"]!!.jsonPrimitive.content, now))
        }
    }
}
