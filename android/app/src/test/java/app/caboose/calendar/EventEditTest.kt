package app.caboose.calendar

import app.caboose.net.RhException
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

/** What a change comes to, by the cases that both apps share. */
class EventEditTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/calendar-change.json")!!.readText()).jsonObject
    private val here = ZoneId.of("Europe/Berlin")
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull == true
    private fun cases(k: String) = v[k]!!.jsonArray.map { it.jsonObject }
    private fun ms(s: String) = LocalDateTime.parse(s).atZone(here).toInstant().toEpochMilli()
    private fun utc(d: LocalDate) = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun event(o: JsonElement?): Occurrence? = (o as? JsonObject)?.let { e ->
        val day = e.s("start").length == 10
        Occurrence(e.s("title"), if (day) utc(LocalDate.parse(e.s("start"))) else ms(e.s("start")), if (day) utc(LocalDate.parse(e.s("end")).plusDays(1)) else ms(e.s("end")), day, e.s("place"), e.s("notes"), calendar = e.s("calendar"))
    }
    private fun facts(o: JsonObject) = EventFacts(o.b("repeats"), o["changed"]?.jsonPrimitive?.int ?: 0, o["guests"]?.jsonPrimitive?.int ?: 0, o.s("host"))
    private fun ics(o: JsonElement?) = (o as? JsonArray)?.joinToString("") { it.jsonPrimitive.content + "\r\n" }

    @Test fun anIdIsTheSameOnBothPhones() {
        for (c in cases("ids")) { val id = EventId.of(c.s("key"), c.s("title"), ms(c.s("start"))); assertEquals(c.s("id"), id); assertEquals(ms(c.s("start")), EventId.begin(id)) }
        assertNull(EventId.begin("choir-1@example.test")); assertNull(EventId.begin("2027-01-12-Nele"))
    }

    @Test fun anEventOfTheSameDayWithSuchANameIsTheOneThatIsMeant() {
        for (c in cases("kin")) { val there = c["there"]!!.jsonArray.map { event(it)!! }
            assertEquals(c.s("say"), c["is"]?.let { there[it.jsonPrimitive.int] }, EventEdits.kin(c.s("title"), ms(c.s("start")), there, here)) }
    }

    @Test fun onlyWhatTheCallSaysBecomesAnother() {
        for (c in cases("after")) {
            val e = EventEdits.of(JsonObject(c["edit"]!!.jsonObject + ("id" to JsonPrimitive("x")))).single()
            val got = runCatching { EventEdits.after(event(c["was"])!!, e, here) }
            if ("error" in c) assertTrue(c.s("say"), got.exceptionOrNull()?.message.orEmpty().contains(c.s("error"))) else assertEquals(c.s("say"), event(c["now"]), got.getOrThrow())
        }
    }

    /** Red while a second half after a pause put a second event beside the one of the first half. */
    @Test fun whatCabooseHasJustPutInIsMeantAgain() {
        for (c in cases("corrects")) { val there = c["there"]!!.jsonArray.mapIndexed { i, e -> event(e)!!.copy(uid = "e$i@example.test") }
            val made = c["made"]!!.jsonArray.map { EventId.of(there[it.jsonPrimitive.int]) }.toSet()
            assertEquals(c.s("say"), c["is"]?.let { there[it.jsonPrimitive.int] }, EventEdits.corrects(CalendarAdd.events(c["new"]!!.jsonObject, here).single(), there, made, here)) }
    }

    @Test fun theSameEventAgainIsAChangeWhenItSaysSomethingNew() {
        for (c in cases("again")) {
            val e = CalendarAdd.events(c["new"]!!.jsonObject, here).single(); val was = event(c["was"])!!
            assertTrue(c.s("say"), CalendarAdd.there(e, listOf(was))); assertEquals(c.s("say"), event(c["now"]), EventEdits.again(was, e))
        }
    }

    @Test fun theCardSaysWhatElseHappens() {
        val o = Occurrence("A", 0, 1)
        for (c in cases("checks")) assertEquals(c["facts"].toString(), c["lines"]!!.jsonArray.map { it.jsonPrimitive.content }, EventEdits.checks(if (c.b("out")) null else o, facts(c["facts"]!!.jsonObject), c.b("all"), c.b("kept")))
    }

    @Test fun onlyTheLinesThatChangeAreWrittenOver() {
        for (c in cases("ics")) {
            val got = runCatching { IcalEdit.change(ics(c["ics"])!!, event(c["was"])!!, event(c["now"]), c.b("all"), here) }
            if ("error" in c) { assertTrue(c.s("say"), got.exceptionOrNull() is RhException && got.exceptionOrNull()?.message.orEmpty().contains(c.s("error"))); continue }
            assertEquals(c.s("say"), ics(c["out"]), got.getOrThrow())
            // What was written reads as it was meant.
            got.getOrNull()?.let { text -> event(c["now"])?.let { n -> assertTrue(c.s("say"), Ical.occurrences(text, Instant.ofEpochMilli(n.begin - 1), Instant.ofEpochMilli(n.end), "Work", here).any { it.begin == n.begin && it.end == n.end && it.title == n.title && it.place == n.place }) } }
        }
    }

    @Test fun aDayAtASkippedHourIsChangedAloneOnce() {
        val text = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nBEGIN:VEVENT\r\nUID:swim-9\r\nDTSTART;TZID=Europe/Berlin:20270321T023000\r\nDTEND;TZID=Europe/Berlin:20270321T033000\r\nRRULE:FREQ=WEEKLY;COUNT=3\r\nSUMMARY:Swim\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
        val was = Occurrence("Swim", ms("2027-03-28T03:30"), ms("2027-03-28T04:30"))
        fun day(ics: String, d: String): List<Occurrence> {
            val from = Instant.parse("${d}T00:00:00Z")
            return Ical.occurrences(ics, from, from.plusSeconds(86_400), "Work", here)
        }
        val changed = IcalEdit.change(text, was, was.copy(place = "Pool Nord"), false, here)!!
        assertEquals(listOf("Pool Nord"), day(changed, "2027-03-28").map { it.place })
        assertEquals(1, day(changed, "2027-03-28").count { it.title == "Swim" })
        assertEquals(listOf(""), day(changed, "2027-03-21").map { it.place })
        assertEquals(listOf(""), day(changed, "2027-04-04").map { it.place })
        val removed = IcalEdit.change(text, was, null, false, here)!!
        assertTrue(day(removed, "2027-03-28").isEmpty())
        assertEquals(listOf("Swim"), day(removed, "2027-03-21").map { it.title })
        assertEquals(listOf("Swim"), day(removed, "2027-04-04").map { it.title })
    }

    @Test fun whoIsThereIsReadFromTheTextOfTheEvent() {
        for (c in cases("facts")) assertEquals(c.s("say"), facts(c["facts"]!!.jsonObject), IcalEdit.facts(ics(c["ics"])!!, c["own"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet()))
    }

    @Test fun aLongLineIsFoldedAndNeverWithinALetter() {
        val place = "Straße 東京 📦 Müller Café, " .repeat(12).trim()
        val was = Occurrence("Call", ms("2027-01-07T15:00"), ms("2027-01-07T16:00"))
        val text = IcalEdit.change("BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:u\r\nDTSTART:20270107T140000Z\r\nDTEND:20270107T150000Z\r\nSUMMARY:Call\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n", was, was.copy(place = place), false, here)!!
        assertTrue(text.split("\r\n").all { it.toByteArray().size <= 75 })
        assertEquals(place, Ical.occurrences(text, Instant.ofEpochMilli(was.begin), Instant.ofEpochMilli(was.end), "Work", here).single().place)
    }
}
