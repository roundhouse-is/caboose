package app.caboose.calendar

import app.caboose.ui.EventCardWords
import app.caboose.net.RhException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

/** The card that asks before `calendar_add`, with the cases of `event-card.json` that both phones run. */
class EventCardTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val v = Json.parseToJsonElement(javaClass.getResource("/event-card.json")!!.readText()).jsonObject
    private fun ms(s: String) = LocalDateTime.parse(s).atZone(berlin).toInstant().toEpochMilli()
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private val now = ms(v.s("now")!!)
    private val there = v["there"]!!.jsonArray.map { it.jsonObject }.map { Occurrence(it.s("title")!!, ms(it.s("start")!!), ms(it.s("end")!!)) }
    private fun card(c: JsonObject) = EventCard(JsonObject(mapOf("events" to c["events"]!!, "calendar_id" to JsonPrimitive(3))), "Home", berlin, now, UsualReminder(c.s("usual")?.toInt())) { e -> there.filter { it.begin < e.end && it.end > e.begin } }
    private fun of(events: String) = card(Json.parseToJsonElement("""{"events":$events}""").jsonObject)
    private fun EventCard.does(c: JsonObject) = try { change(EventChange.of(c)) } catch (e: RhException) { EventChanged.Refused(e.message.orEmpty()) }

    @Test fun theSharedCases() = runBlocking {
        for (c in v["cases"]!!.jsonArray.map { it.jsonObject }) {
            val say = c.s("say"); val p = card(c); p.look()
            for (x in c["changes"]!!.jsonArray.map { it.jsonObject }) {
                val before = p.state.value; val got = p.does(JsonObject(x - "said" - "no")); p.look()
                if ("no" in x) { assertEquals(say, EventChanged.Refused(x.s("no")!!), got); assertEquals("$say: nothing changed", before, p.state.value) }
                else { assertTrue("$say: $got", got is EventChanged.Taken); x.s("said")?.let { assertEquals(say, EventChanged.Taken(it), got) } }
            }
            c.s("spoken")?.let { assertEquals(say, it, p.spoken()) }; c.s("told")?.let { assertEquals(say, it, p.told()) }
            c.s("reminder")?.let { assertEquals(say, it, p.reminder(p.state.value.events[0])) }
            val call = p.add(); val want = c["want"]
            if (want is JsonNull) assertNull(say, call) else {
                assertEquals(say, want, call!!["events"]); assertEquals("$say: the rest of the call", JsonPrimitive(3), call["calendar_id"])
                // What is written is what the card showed.
                assertEquals(say, p.state.value.kept.map { it.event.copy(said = "", private = false, moved = false) }, CalendarAdd.events(call, berlin).map { it.copy(said = "") })
                assertFalse(say, CalendarAdd.mustAsk(CalendarAdd.NAME, call))
            }
        }
    }

    @Test fun aYesCountsOnceAndOnlyForWhatWasHeard() = runBlocking {
        val p = of("""[{"title":"Dentist","start":"2027-03-05T10:00","end":"2027-03-05T11:00"}]"""); p.look()
        val heard = p.state.value.revision
        p.change(EventChange(by = 60))
        assertNull("the card changed after the question", p.add(heard)); assertFalse(p.state.value.closed)
        val call = p.add(p.state.value.revision)!!
        assertEquals(EventChanged.Refused("This card is answered already."), p.change(EventChange(by = 60)))
        assertEquals("a second yes is the same call", call, p.add())
        val no = of("""[{"title":"Dentist","start":"2027-03-05T10:00"}]"""); no.close(); assertNull("no yes after a no", no.add())
    }

    @Test fun lookingDoesNotCountAsAChange() = runBlocking {
        val p = of("""[{"title":"Dentist","start":"2027-03-04T14:30","end":"2027-03-04T15:30"}]"""); p.look()
        assertEquals(0, p.state.value.revision); assertEquals(listOf("Call with Ida"), p.clash(0).map { it.title })
        p.change(EventChange(day = LocalDate.parse("2027-03-05"))); assertTrue("not looked at yet", p.clash(0).isEmpty()); assertEquals(1, p.state.value.revision)
        p.look(); assertEquals(1, p.state.value.revision); assertTrue(p.clash(0).isEmpty())
        assertTrue(p.summary(), p.summary().contains("Fri 5 Mar 2027, 14:30 to 15:30"))
    }

    /** The other name of an event that is there would add it twice, and its people would not be told of. */
    @Test fun anEventThatIsThereIsNotEditedHere() = runBlocking {
        val p = EventCard(Json.parseToJsonElement("""{"events":[{"title":"Choir","start":"2027-03-04T18:00","location":"Hall"}]}""").jsonObject, "Home", berlin, now) { there }
        p.look()
        assertTrue(p.state.value.events[0].fixed); assertEquals("Shall I change it?", p.question())
        assertTrue(p.change(EventChange(by = 15)) is EventChanged.Refused)
        assertTrue(p.summary(), p.summary().contains("Hall")); assertNotNull(p.add())
    }

    /** The question where only two lines have room: with the day and the start when there is one new event, and as it is else. */
    @Test fun theBriefQuestionNamesTheDay() = runBlocking {
        fun card(events: String, into: String? = "Home") = EventCard(Json.parseToJsonElement("""{"events":$events}""").jsonObject, into, berlin, now) { there }
        fun brief(c: EventCard) = EventCardWords.brief(c, c.state.value)
        val one = """{"title":"Viewing","start":"2027-03-02T14:30"}"""
        assertEquals("Add Tue 2 Mar, 14:30?", brief(card("[$one]"))); assertEquals("Open Tue 2 Mar, 14:30?", brief(card("[$one]", into = null)))
        assertEquals("Add Sat 6 Mar, all day?", brief(card("""[{"title":"Fair","start":"2027-03-06"}]""")))
        assertEquals("Add Sat 6 Mar to Mon 8 Mar?", brief(card("""[{"title":"Fair","start":"2027-03-06","end":"2027-03-08"}]""")))
        assertEquals("Add Tue 2 Mar, 14:30 Lisbon time?", brief(card("""[{"title":"Viewing","start":"2027-03-02T14:30","zone":"Europe/Lisbon"}]""")))
        assertEquals("Add Sun 2 Jan 2028, 14:30?", brief(card("""[{"title":"Viewing","start":"2028-01-02T14:30"}]""")))
        val two = card("""[$one,{"title":"Fair","start":"2027-03-06"}]"""); assertEquals("Add 2 events to your calendar?", brief(two))
        assertEquals("the button has the verb", "Tue 2 Mar, 14:30?", card("[$one]").let { EventCardWords.brief(it, it.state.value, verb = false) })
        two.change(EventChange(1, out = true)); assertEquals("Add Tue 2 Mar, 14:30?", brief(two))
        val there = card("""[{"title":"Choir","start":"2027-03-04T18:00","location":"Hall"}]"""); there.look(); assertEquals("Change this in your calendar?", brief(there))
        assertEquals("under it stands the name", listOf("Viewing", "Choir"), listOf(two, there).map { EventCardWords.named(it.state.value) }); assertEquals("", EventCardWords.named(card("""[$one,{"title":"Fair","start":"2027-03-06"}]""").state.value))
    }

    /** What a CalDAV server states as the default of a calendar, and that our own alarm reads back as the same. */
    @Test fun theAlarmOfTheCalendar() {
        for (c in v["alarms"]!!.jsonArray.map { it.jsonObject }) assertEquals(c.s("alarm"), c.s("minutes")?.toInt(), IcalWrite.minutes(c.s("alarm")!!))
        for (m in listOf(15, 0, 1_440, -540)) assertEquals(m, IcalWrite.minutes(IcalWrite.event("u", "Choir", now, now + 60_000, false, "", "", berlin, m)))
        assertFalse("VALARM" in IcalWrite.event("u", "Choir", now, now + 60_000, false, "", "", berlin))
        assertEquals("a calendar that says it gives none", listOf(EventCard.NONE, null), listOf("BEGIN:VALARM\r\nACTION:NONE\r\nTRIGGER:-PT15M\r\nEND:VALARM", "").map(IcalWrite::usual))
    }
    @Test fun remindersInWords() {
        assertEquals(listOf("At the start", "15 min before", "1 hour before", "2 hours before", "90 min before", "1 day before", "1 week before"), listOf(0, 15, 60, 120, 90, 1_440, 10_080).map { EventCard.before(it, false) })
        assertEquals(listOf("On the day at 09:00", "The evening before", "The day before at 09:00", "2 days before at 09:00"), listOf(-540, 360, 900, 2_340).map { EventCard.before(it, true) })
    }
}
