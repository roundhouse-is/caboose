package app.caboose.calendar

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** The shared iCalendar vectors in caldav.json, read by both apps. */
class IcalTest {
    private val vectors = Json.parseToJsonElement(javaClass.getResource("/caldav.json")!!.readText()).jsonObject
    private fun ics(file: String) = javaClass.getResource("/$file")!!.readText()

    @Test fun everySharedCalendarVectorMatches() {
        val all = vectors["ics"]!!.jsonArray
        assertTrue(all.size >= 4)
        for (v in all.map { it.jsonObject }) {
            val name = v["name"]!!.jsonPrimitive.content
            val from = Instant.parse(v["from"]!!.jsonPrimitive.content)
            val to = Instant.parse(v["to"]!!.jsonPrimitive.content)
            val zone = ZoneId.of(v["zone"]!!.jsonPrimitive.content)
            val got = Ical.occurrences(ics(v["file"]!!.jsonPrimitive.content), from, to, v["calendar"]!!.jsonPrimitive.content, zone)
            val want = v["expect"]!!.jsonArray.map { it.jsonObject }
            assertEquals("$name count", want.size, got.size)
            want.forEachIndexed { i, e ->
                val o = got[i]
                assertEquals("$name[$i] uid", e["uid"]!!.jsonPrimitive.content, o.uid)
                assertEquals("$name[$i] title", e["title"]!!.jsonPrimitive.content, o.title)
                assertEquals("$name[$i] allDay", e["allDay"]!!.jsonPrimitive.boolean, o.allDay)
                assertEquals("$name[$i] begin", Instant.parse(e["begin"]!!.jsonPrimitive.content).toEpochMilli(), o.begin)
                assertEquals("$name[$i] end", Instant.parse(e["end"]!!.jsonPrimitive.content).toEpochMilli(), o.end)
                assertEquals("$name[$i] place", e["place"]!!.jsonPrimitive.content, o.place)
            }
        }
    }

    @Test fun anAllDayEventHasItsDatesAndNotTheUtcHour() {
        val from = Instant.parse("2026-12-13T00:00:00Z"); val to = Instant.parse("2026-12-17T00:00:00Z")
        val got = Ical.occurrences(ics("caldav-all-day.ics"), from, to, "Personal", ZoneId.of("Europe/Berlin"))
        assertEquals(1, got.size)
        assertTrue(got.single().allDay)
        assertEquals("School holiday", got.single().title)
        assertEquals("School is closed.", got.single().notes)
    }

    @Test fun aWeeklyEventKeepsItsLocalHourAcrossTheClockChange() {
        val from = Instant.parse("2026-10-18T00:00:00Z"); val to = Instant.parse("2026-11-10T00:00:00Z")
        val got = Ical.occurrences(ics("caldav-recurring.ics"), from, to, "Work", ZoneId.of("Europe/Berlin"))
        assertEquals(listOf("2026-10-19T07:00:00Z", "2026-10-26T08:00:00Z", "2026-11-02T08:00:00Z", "2026-11-09T08:00:00Z"), got.map { Instant.ofEpochMilli(it.begin).toString() })
    }

    @Test fun anOverrideReplacesOneOccurrenceAndExdateRemovesOne() {
        val from = Instant.parse("2026-12-01T00:00:00Z"); val to = Instant.parse("2026-12-06T00:00:00Z")
        val got = Ical.occurrences(ics("caldav-overrides.ics"), from, to, "Home", ZoneId.of("Europe/Berlin"))
        assertEquals(listOf("Gym", "Gym with Sam", "Gym"), got.map { it.title })
        assertEquals("2026-12-02T19:00:00Z", Instant.ofEpochMilli(got[1].begin).toString())
    }

    @Test fun aCustomVtimezoneIsRead() {
        val from = Instant.parse("2026-10-18T00:00:00Z"); val to = Instant.parse("2026-11-03T00:00:00Z")
        val got = Ical.occurrences(ics("caldav-custom-zone.ics"), from, to, "Work", ZoneId.of("Europe/Berlin"))
        assertEquals(listOf("2026-10-19T07:00:00Z", "2026-10-26T08:00:00Z", "2026-11-02T08:00:00Z"), got.map { Instant.ofEpochMilli(it.begin).toString() })
    }

    @Test fun anEventCanBeWrittenAndReadAgain() {
        val zone = ZoneId.of("Europe/Berlin")
        val begin = Instant.parse("2027-01-12T18:00:00Z").toEpochMilli()
        val end = Instant.parse("2027-01-12T19:30:00Z").toEpochMilli()
        val ics = IcalWrite.event("made-1@example.test", "Parents' evening", begin, end, false, "Elm School", "Bring, the form; please", zone)
        assertEquals("made-1@example.test", Ical.uidOf(ics))
        val got = Ical.occurrences(ics, Instant.parse("2027-01-12T00:00:00Z"), Instant.parse("2027-01-13T00:00:00Z"), "Work", zone)
        assertEquals(1, got.size)
        assertEquals("Parents' evening", got.single().title)
        assertEquals("Elm School", got.single().place)
        assertEquals("Bring, the form; please", got.single().notes)
        assertEquals(begin, got.single().begin)
        assertEquals(end, got.single().end)
    }
}
