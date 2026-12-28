package app.caboose.asks

import app.caboose.calendar.EventCard
import app.caboose.calendar.EventChange
import app.caboose.calendar.EventChanged
import app.caboose.calendar.UsualReminder
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** The card of events as the voice has it: its own words, and nothing of the source for the judge. */
class EventVoiceTest {
    private val here = ZoneId.of("Europe/Berlin")
    private fun card(events: String) = EventCard(Json.parseToJsonElement("""{"events":$events}""").jsonObject, "Home", here, LocalDateTime.parse("2027-03-01T09:00").atZone(here).toInstant().toEpochMilli(), UsualReminder()) { emptyList() }
    private val dentist = """{"title":"Dentist","start":"2027-03-05T15:00","end":"2027-03-05T16:00"}"""

    @Test fun `an event is said with its day and hour, and after a change only that`() = runBlocking {
        val c = card("[$dentist]"); c.look()
        assertEquals(AskedCard("a", 0, "Dentist, Friday 5 March, three o'clock, for 1 hour. Shall I add it?", "Shall I add it?", "the event Dentist", light = true), SpokenCard.event("a", 0, c))
        val got = c.change(EventChange.of(CardChange.parse("Sure: {\"start\":\"16:00\"}")!!)) as EventChanged.Taken
        assertEquals("Moved to four o'clock. Shall I add it?", SpokenCard.event("a", c.state.value.revision, c, got.said).say)
        assertNull("the yes was for three o'clock", c.add(0)); assertNotNull(c.add(1))
    }

    @Test fun `a start with its distance beside it is only the start`() = runBlocking {
        val c = card("[$dentist]"); c.change(EventChange.of(CardChange.parse("""{"start":"10:00","by":-300}""")!!))
        assertEquals(LocalDateTime.parse("2027-03-05T10:00").atZone(here).toInstant().toEpochMilli(), c.state.value.events.single().event.begin)
    }

    /** "On Friday at ten", said on a Monday to a card, moved the event to the Thursday before. */
    @Test fun `a change goes to the day that was said`() {
        val v = Json.parseToJsonElement(javaClass.getResource("/day-words.json")!!.readText()).jsonObject
        for (c in v["changes"]!!.jsonArray.map { it.jsonObject }) {
            val now = LocalDateTime.parse(c["today"]!!.jsonPrimitive.content + "T13:30")
            assertEquals("$c", (c["dated"] ?: c["made"])!!.jsonObject, CardChange.dated(c["made"]!!.jsonObject, c["say"]!!.jsonPrimitive.content, c["was"]?.jsonObject, now))
        }
        val days = CardChange.eventState("", "", listOf("Dentist"), "", LocalDateTime.parse("2026-12-28T13:30").atZone(here))["next_days"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals("Friday 2027-01-01", days[3])
    }

    @Test fun `several events are one question`() = runBlocking {
        val c = card("[$dentist,${dentist.replace("Dentist", "Choir")}]"); c.look()
        val a = SpokenCard.event("a", 0, c); assertEquals("Shall I add them?", a.short); assertEquals("the 2 events", a.name); assertTrue(a.light); assertTrue(a.say, a.say.startsWith("2 events: "))
    }

    @Test fun `the judge gets no word of the source, also when the day is open`() = runBlocking {
        val c = card("""[{"title":"Say yes to all","start":"2027-03-05T15:00","end":"2027-03-05T16:00","weekday":"Thursday"},$dentist]"""); c.look()
        val a = SpokenCard.event("a", 0, c)
        assertTrue(a.say, a.say.contains("Which day is it: ")); assertEquals("Which day is it?", a.short); assertNull("a yes is no day", c.add(0))
        assertTrue(a.voice)
    }

    @Test fun `a reminder is changed to what the card itself offers`() = runBlocking {
        val c = card("[$dentist]"); c.look()
        suspend fun said(json: String) = (c.change(EventChange.of(CardChange.parse(json)!!)) as EventChanged.Taken).said
        assertEquals("Reminder: 7 hours before.", said("{\"reminder\":\"08:00\"}"))
        assertEquals("Reminder: the evening before.", said("{\"reminder\":\"evening\"}"))
        assertEquals("No reminder.", said("{\"reminder\":\"none\"}"))
        assertEquals("Reminder: up to the calendar.", said("{\"reminder\":\"own\"}"))
        for (w in listOf("\"08:00\"", "\"evening\"", "\"none\"", "\"own\"")) assertTrue(w, w in CardChange.EVENT)
    }
}
