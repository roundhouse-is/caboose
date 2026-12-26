package app.caboose.calendar

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId

/** A time zone that no source names is left out, with the cases that both apps share. */
class EventZonesTest {
    private val cases = Json.parseToJsonElement(javaClass.getResource("/event-zones.json")!!.readText()).jsonObject["cases"]!!.jsonArray.map { it.jsonObject }

    @Test fun aZoneStaysOnlyWhenASourceNamesIt() = runBlocking {
        for (c in cases) {
            val say = c["say"]!!.jsonPrimitive.content; val tool = c["tool"]!!.jsonPrimitive.content; val event = c["event"]!!.jsonObject; var asked = false
            val a = JsonObject(mapOf((if (tool == "calendar_add") "events" else "changes") to JsonArray(listOf(event))))
            val got = EventZones.settle(tool, a, { c["texts"]!!.jsonArray.map { it.jsonPrimitive.content } }, { asked = true; c["judge"]!!.jsonPrimitive.booleanOrNull }, ZoneId.of("Europe/Berlin"))
            assertEquals(say, if (c["keep"]!!.jsonPrimitive.boolean) event else c["now"], got.values.single().jsonArray.single())
            c["asked"]?.let { assertEquals("$say, asked", it.jsonPrimitive.boolean, asked) }
        }
    }

    @Test fun whatACalendarToolSaidProvesNothing() {
        fun call(tool: String, result: String) = app.caboose.agent.KeptCall("1", tool, "{}", result)
        assertEquals(listOf("At 10:00 in Kyoto"), EventZones.read(listOf(call("calendar_add", "10:00, New York time"), call("email_read", "At 10:00 in Kyoto"))))
    }

    @Test fun thePlaceMustStandInATextAndHaveThoseClocks() = runBlocking {
        fun case(vararg texts: String) = EventZones.Asked("Check-in", "Tokyo, Japan Time, Asia/Tokyo", listOf("Tokyo"), texts.toList())
        suspend fun ask(q: EventZones.Asked, place: String?, clocks: app.caboose.net.Word?): Pair<Boolean?, Int> { var n = 0; return EventZones.judge({ _, _ -> place }) { _, _ -> n++; clocks }(q) to n }
        assertEquals(true to 1, ask(case("Hotel Kamo, Kyoto"), "Kyoto.", app.caboose.net.Word.Yes))
        assertEquals(true to 0, ask(case("Hotel Kamo, Tokyo, Japan"), "Tokyo, Japan", null))
        for (no in listOf(app.caboose.net.Word.No, app.caboose.net.Word.Unsure)) assertEquals(false to 1, ask(case("Dentist in Hamburg"), "Hamburg", no))
        for (made in listOf("none", "", "Tokyo")) assertEquals(made, false to 0, ask(case("Dentist at nine"), made, app.caboose.net.Word.Yes))
        assertEquals(null to 0, ask(case("Dentist in Hamburg"), null, null))
    }
}
