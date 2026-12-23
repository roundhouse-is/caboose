package app.caboose.calendar

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** The shared calendar repeats in caldav.json: BYSETPOS and the marker for an unreadable repeat. */
class IcalRepeatTest {
    private val vectors = Json.parseToJsonElement(javaClass.getResource("/caldav.json")!!.readText()).jsonObject
    private fun ics(file: String) = javaClass.getResource("/$file")!!.readText()

    @Test fun everyRepeatIsShownMarkedInTheModelResultAndToAPerson() {
        var unreadSeen = 0
        for (v in vectors["ics"]!!.jsonArray.map { it.jsonObject }) {
            val name = v["name"]!!.jsonPrimitive.content
            val from = Instant.parse(v["from"]!!.jsonPrimitive.content)
            val to = Instant.parse(v["to"]!!.jsonPrimitive.content)
            val zone = ZoneId.of(v["zone"]!!.jsonPrimitive.content)
            val calendar = v["calendar"]!!.jsonPrimitive.content
            val got = Ical.occurrences(ics(v["file"]!!.jsonPrimitive.content), from, to, calendar, zone)
            val want = v["expect"]!!.jsonArray.map { it.jsonObject }
            assertEquals("$name count", want.size, got.size)
            val unread = want.count { it["repeatUnread"]?.jsonPrimitive?.booleanOrNull == true }
            unreadSeen += unread
            val w = TimeWindow(from.atZone(zone), to.atZone(zone))
            val now = from.atZone(zone).plusSeconds(1)
            val text = CalendarRead.render(got, w, "", now).first
            val lines = text.lines()
            assertEquals("$name marked lines", unread, lines.count { "repeat could not be read" in it })
            assertTrue("$name marker is not an id or a tag", "repeat could not be read" in CalendarText.shown(text) || unread == 0)
            for ((i, e) in want.withIndex()) {
                if (e["repeatUnread"]?.jsonPrimitive?.booleanOrNull != true) continue
                val title = e["title"]!!.jsonPrimitive.content
                val line = lines.firstOrNull { it.startsWith("- ") && title in it }
                assertNotNull("$name[$i] line for $title", line)
                assertTrue("$name[$i] marked: $line", line!!.contains("(repeat could not be read)"))
                val shownLine = CalendarText.shown(text).lines().firstOrNull { it.startsWith("- ") && title in it }
                assertTrue("$name[$i] shown to a person: $shownLine", shownLine != null && shownLine.contains("(repeat could not be read)"))
            }
        }
        assertTrue("shared unread cases", unreadSeen >= 5)
    }

    @Test fun aClashOnTheAddCardMarksTheUnreadRepeat() {
        val zone = ZoneId.of("Europe/Berlin")
        val got = Ical.occurrences(ics("caldav-repeat-unread.ics"), Instant.parse("2026-01-05T00:00:00Z"), Instant.parse("2026-01-06T00:00:00Z"), "Work", zone)
            .filter { it.title == "Hours" }
        assertEquals(1, got.size)
        val added = CalendarAdd.events(Json.parseToJsonElement("""{"events":[{"title":"Call","start":"2026-01-05T10:15","end":"2026-01-05T10:45"}]}""").jsonObject, zone).single()
        val card = CalendarAdd.card(listOf(added), "Family", zone, 0) { got }
        assertTrue("the clash names the unread repeat: $card", card.contains("Same time as Hours (repeat could not be read) (10:00 to 10:30)"))
    }
}
