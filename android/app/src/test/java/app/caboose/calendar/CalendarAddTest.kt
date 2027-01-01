package app.caboose.calendar

import app.caboose.agent.Builtins
import app.caboose.agent.ToolRegistry
import app.caboose.agent.ToolStep
import app.caboose.agent.Tier
import app.caboose.net.RhException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class CalendarAddTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val ny = ZoneId.of("America/New_York")
    private fun args(s: String) = Json.parseToJsonElement(s).jsonObject
    private fun all(s: String, z: ZoneId = berlin) = CalendarAdd.events(args("""{"events":[$s]}"""), z)
    private fun one(s: String, z: ZoneId = berlin) = all(s, z).single()
    private fun ms(s: String, z: ZoneId = berlin) = LocalDateTime.parse(s).atZone(z).toInstant().toEpochMilli()
    private fun utc(s: String) = LocalDate.parse(s).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private fun card(new: List<NewEvent>, into: String? = "Family", there: List<Occurrence> = emptyList(), now: Long = 0) = CalendarAdd.card(new, into, berlin, now) { there }

    @Test fun timesAreThoseOfThePhoneAndAnHourWithoutAnEnd() {
        val e = one("""{"title":"Parents evening","start":"2027-01-12T19:00"}""")
        assertEquals(ms("2027-01-12T19:00"), e.begin); assertEquals(3_600_000, e.end - e.begin); assertFalse(e.allDay)
        assertEquals("Tue 12 Jan 2027, 19:00 to 20:00", CalendarAdd.time(e, berlin))
    }

    @Test fun aDateAloneIsAllDayInUtcWhereverThePhoneIs() {
        for (z in listOf(berlin, ny, ZoneId.of("Pacific/Auckland"))) {
            val e = one("""{"title":"Holidays","start":"2027-03-26","end":"2027-04-05"}""", z)
            assertTrue(e.allDay); assertEquals(utc("2027-03-26"), e.begin); assertEquals("the day after the last one", utc("2027-04-06"), e.end)
            assertEquals("Fri 26 Mar 2027 to Mon 5 Apr 2027, all day", CalendarAdd.time(e, z))
        }
        assertEquals("Fri 26 Mar 2027, all day", CalendarAdd.time(one("""{"title":"Trip","start":"2027-03-26"}"""), berlin))
    }

    @Test fun anotherTimeZoneIsKeptAndBothTimesAreShown() {
        val e = one("""{"title":"Call","start":"2027-01-12T09:00","zone":"America/New_York"}""")
        assertEquals(ms("2027-01-12T09:00", ny), e.begin); assertEquals(ny, e.zone)
        assertEquals("Tue 12 Jan 2027, 09:00 to 10:00, New York time. Here that is Tue 12 Jan 2027, 15:00 to 16:00", CalendarAdd.time(e, berlin))
        assertEquals("the same clock needs no second time", "Tue 12 Jan 2027, 09:00 to 10:00", CalendarAdd.time(one("""{"title":"Call","start":"2027-01-12T09:00","zone":"Europe/Paris"}"""), berlin))
        val est = one("""{"title":"Talk","start":"2027-01-12T19:00","zone":"EST"}""")
        assertEquals("Tue 12 Jan 2027, 19:00 to 20:00, UTC-05:00 time. Here that is Wed 13 Jan 2027, 01:00 to 02:00", CalendarAdd.time(est, berlin))
        val utcEv = one("""{"title":"Ping","start":"2027-01-12T19:00","zone":"UTC"}""")
        assertEquals("Tue 12 Jan 2027, 19:00 to 20:00, UTC time. Here that is Tue 12 Jan 2027, 20:00 to 21:00", CalendarAdd.time(utcEv, berlin))
        assertEquals(berlin, CalendarAdd.storageZone(est.zone, berlin))
        assertEquals(berlin, CalendarAdd.storageZone(utcEv.zone, berlin))
        assertEquals(ny, CalendarAdd.storageZone(ny, berlin))
        val ics = IcalWrite.event("u@caboose", est.title, est.begin, est.end, false, "", "", CalendarAdd.storageZone(est.zone, berlin))
        assertTrue(ics, "DTSTART;TZID=Europe/Berlin:20270113T010000" in ics)
        assertFalse(ics, "TZID=-05:00" in ics)
    }

    @Test fun foreignTimeZonesConvertDeterministically() {
        val cases = Json.parseToJsonElement(javaClass.getResource("/event-zones.json")!!.readText()).jsonObject["convert"]!!.jsonArray.map { it.jsonObject }
        for (c in cases) {
            val say = c["say"]!!.jsonPrimitive.content
            val e = CalendarAdd.events(Json.parseToJsonElement("""{"events":[${c["event"]!!.jsonObject}]}""").jsonObject, berlin).single()
            assertEquals("$say begin", Instant.parse(c["begin"]!!.jsonPrimitive.content).toEpochMilli(), e.begin)
            assertEquals("$say end", Instant.parse(c["end"]!!.jsonPrimitive.content).toEpochMilli(), e.end)
        }
        assertTrue(assertThrows(RhException::class.java) { CalendarAdd.zoneId("Narnia", berlin) }.message!!.contains("Narnia"))
    }

    @Test fun theClocksGoingForwardAndBack() {
        val gap = one("""{"title":"Night train","start":"2027-03-28T02:30"}""")
        assertTrue(gap.moved); assertEquals("Sun 28 Mar 2027, 03:30 to 04:30", CalendarAdd.time(gap, berlin)); assertTrue(card(listOf(gap)).contains("Check: The clocks go forward"))
        val over = one("""{"title":"Shift","start":"2027-10-31T01:00","end":"2027-10-31T04:00"}""")
        assertFalse(over.moved); assertEquals("that night has an hour more", 4 * 3_600_000L, over.end - over.begin)
        // The day after the change is still at the same time on the clock.
        assertEquals(Instant.parse("2027-03-29T07:00:00Z").toEpochMilli(), one("""{"title":"School","start":"2027-03-29T09:00"}""").begin)
    }

    @Test fun theWeekdayOfTheSourceMustFitTheDate() {
        fun e(w: String, d: String = "2027-01-12T09:00") = one("""{"title":"Trip","start":"$d","weekday":"$w"}""")
        for (w in listOf("Tuesday", "tue", "Dienstag", "Di.", "mardi", "martes", "")) assertFalse(w, CalendarAdd.doubtful(e(w)))
        for (w in listOf("Wednesday", "Mittwoch", "jeudi")) assertTrue(w, CalendarAdd.doubtful(e(w)))
        assertFalse("not a weekday", CalendarAdd.doubtful(e("soon")))
        assertFalse("Thursday in German, Sunday in Spanish", CalendarAdd.doubtful(e("Do", "2027-01-14"))); assertTrue(CalendarAdd.doubtful(e("Do", "2027-01-15")))
        assertTrue(card(listOf(e("Friday"))).contains("Check: The source says Friday, but the date is a Tuesday. Which day is it?"))
    }

    @Test fun aDateInDoubtIsAskedAboutWhateverIsAllowed() {
        val bad = """{"events":[{"title":"A","start":"2027-01-12","weekday":"Friday"}],"calendar_id":3}"""
        assertTrue(CalendarAdd.mustAsk("calendar_add", args(bad)))
        assertFalse(CalendarAdd.mustAsk("calendar_add", args(bad.replace("Friday", "Tuesday"))))
        assertFalse("the calendar app shows it and the user saves there", CalendarAdd.mustAsk("calendar_add", args(bad.replace(""","calendar_id":3""", ""))))
        assertFalse(CalendarAdd.mustAsk("alarm_set", args(bad)))
    }

    /** Monday 14 December 2026, 10:00. */
    private val today = ms("2026-12-14T10:00")
    private fun others(vararg events: String) = all(events.joinToString(",")).map { CalendarAdd.others(it, today, berlin).map(LocalDate::toString) }
    private fun trip(start: String, more: String = "") = """{"title":"Trip","start":"$start"$more}"""

    @Test fun aWeekdayThatDoesNotFitOffersItsDays() {
        assertEquals(listOf(listOf("2026-12-18", "2026-12-17")), others(trip("2026-12-18T15:00", ""","end":"2026-12-18T16:00","weekday":"Thursday"""")))
        assertEquals("the same date in another year, as that is the usual mistake", listOf(listOf("2026-01-14", "2027-01-14")), others(trip("2026-01-14T19:00", ""","weekday":"Thursday"""")))
        assertEquals("a day that fits needs no pick", listOf(listOf("2026-12-19")), others(trip("2026-12-19", ""","weekday":"Saturday"""")).map { it.take(1) })
        assertTrue(EventCard(args("""{"events":[${trip("2026-12-19", ""","weekday":"Saturday"""")}]}"""), null, berlin, today) { emptyList() }.state.value.events.single().days.isEmpty())
    }

    @Test fun noOtherDayIsOver() {
        // Sunday the 13th is over, Monday the 14th is today.
        assertEquals(listOf(listOf("2026-12-12", "2026-12-14")), others(trip("2026-12-12", ""","weekday":"Monday"""")))
    }

    private fun settled(a: kotlinx.serialization.json.JsonObject, picks: Map<Int, LocalDate>) = EventCard(a, "Family", berlin, today) { emptyList() }.also { p -> picks.forEach { (i, d) -> p.change(EventChange(i, day = d)) } }.add()!!

    @Test fun aPickMovesTheStartAndTheEndTogether() {
        val a = args("""{"events":[${trip("2026-12-18T15:00", ""","end":"2026-12-18T16:00","weekday":"Thursday"""")},{"title":"Day","start":"2026-12-19","end":"2026-12-20","weekday":"Sat"}],"calendar":"Family"}""")
        val s = settled(a, mapOf(0 to LocalDate.parse("2026-12-17")))
        val e = CalendarAdd.events(s, berlin)
        assertEquals(ms("2026-12-17T15:00"), e[0].begin); assertEquals(ms("2026-12-17T16:00"), e[0].end)
        assertFalse("the day is settled", CalendarAdd.doubtful(e[0])); assertEquals(CalendarAdd.events(a, berlin)[1].begin, e[1].begin)
        assertEquals("Family", (s["calendar"] as kotlinx.serialization.json.JsonPrimitive).content)
        assertNull("the day is still open", EventCard(a, "Family", berlin, today) { emptyList() }.add())
        val clear = args(trip("2026-12-18T15:00", "")); assertEquals("nothing changed", clear, settled(clear, emptyMap()))
        // The clock stays right over the change of clocks.
        val c = settled(args(trip("2027-03-28T09:00", ""","weekday":"Saturday"""")), mapOf(0 to LocalDate.parse("2027-03-27")))
        assertEquals(ms("2027-03-27T09:00"), CalendarAdd.events(c, berlin)[0].begin)
        // A call that is one event itself.
        assertEquals(utc("2026-12-17"), CalendarAdd.events(settled(args(trip("2026-12-18", ""","weekday":"Thursday"""")), mapOf(0 to LocalDate.parse("2026-12-17"))), berlin)[0].begin)
    }

    @Test fun theMainButtonWaitsForADayAndTheCalendarIsLookedAtAgain() = kotlinx.coroutines.runBlocking {
        val call = args("""{"events":[${trip("2026-12-18T15:00", ""","weekday":"Thursday"""")}]}""")
        val clash = at("Dentist", "2026-12-17T15:30", "2026-12-17T16:30")
        fun card() = EventCard(call, "Family", berlin, today) { e -> if (e.begin == clash.begin - 1_800_000L) listOf(clash) else emptyList() }
        val p = card(); p.look()
        assertEquals(1, p.state.value.open); assertNull(p.add())
        assertTrue(p.summary().contains("Check: The source says Thursday, but the date is a Friday. Which day is it?"))
        p.change(EventChange(day = LocalDate.parse("2026-12-17"))); p.look()
        assertEquals(0, p.state.value.open)
        assertTrue(p.summary().contains("Same time as Dentist")); assertFalse(p.summary().contains("Which day"))
        assertEquals(ms("2026-12-17T15:00"), CalendarAdd.events(p.add()!!, berlin)[0].begin)
        val q = card(); q.change(EventChange(day = LocalDate.parse("2026-12-18"))); assertEquals(ms("2026-12-18T15:00"), CalendarAdd.events(q.add()!!, berlin)[0].begin)
        assertFalse(CalendarAdd.mustAsk("calendar_add", q.add()!!))
    }

    @Test fun theModelReadsThatTheEventsAreOutAgain() {
        val kept = app.caboose.agent.KeptTurn(rounds = listOf(app.caboose.agent.KeptRound("", listOf(
            app.caboose.agent.KeptCall("c1", "calendar_add", "{}", "Added 2 events to Family."), app.caboose.agent.KeptCall("c2", "web_search", "{}", "Found")))))
        val a = Written(1, "Swimming", 0, "c1"); val b = Written(2, "Dentist", 0, "c1")
        val now = kept.answering("c1", CalendarAdd.takenBack(listOf(a, b), listOf(a, b)))!!
        assertEquals("Added, but the user took it out of the calendar again.", now.rounds[0].calls[0].result)
        assertEquals("the other call is as it was", "Found", now.rounds[0].calls[1].result)
        assertEquals(kept.rounds[0].calls[0].args, now.rounds[0].calls[0].args)
        assertNull(kept.answering("c9", "x"))
        val twice = kept.copy(rounds = kept.rounds + kept.rounds).answering("c1", "x")!!.rounds.flatMap { it.calls }.filter { it.id == "c1" }.map { it.result }
        assertEquals("a server that gives every round the same ids", listOf(kept.rounds.flatMap { it.calls }.first { it.id == "c1" }.result, "x"), twice)
        assertEquals("Added, but the user took 1 of 2 out of the calendar again. Left alone, maybe changed or deleted since: Dentist.", CalendarAdd.takenBack(listOf(a, b), listOf(a)))
    }

    @Test fun theNoteStandsUnderTheAnswerThatAddedTheEvents() {
        fun m(id: Long, role: String, kind: String = "text") = app.caboose.data.Message(id = id, conversationId = "c", role = role, content = "", createdAt = id, kind = kind)
        val all = listOf(m(1, "user"), m(2, "system", CalendarAdd.OUT), m(3, "assistant"), m(4, "user"), m(5, "system", CalendarAdd.OUT))
        assertEquals("the last note has no answer after it, so it stands where it is", mapOf(2L to 3L), CalendarAdd.placed(all))
    }

    private fun at(t: String, b: String, e: String, free: Boolean = false, answer: Int = 0) = Occurrence(t, ms(b), ms(e), free = free, answer = answer)

    @Test fun onlyWhatTakesTheSameTimeClashes() {
        val e = one("""{"title":"Dentist","start":"2027-01-12T10:00","end":"2027-01-12T11:00"}""")
        val there = listOf(at("Before", "2027-01-12T09:00", "2027-01-12T10:00"), at("Swimming", "2027-01-12T10:30", "2027-01-12T11:30"), at("After", "2027-01-12T11:00", "2027-01-12T12:00"),
            at("Free", "2027-01-12T10:00", "2027-01-12T11:00", free = true), at("No thanks", "2027-01-12T10:00", "2027-01-12T11:00", answer = 2),
            Occurrence("Away", utc("2027-01-11"), utc("2027-01-13"), allDay = true), Occurrence("Gone", utc("2027-01-10"), utc("2027-01-12"), allDay = true))
        assertEquals(listOf("Swimming", "Away"), CalendarAdd.clashes(e, there, berlin).map { it.title })
        val holiday = one("""{"title":"Holidays","start":"2027-01-12"}""")
        assertEquals(listOf("Away"), CalendarAdd.clashes(holiday, there, berlin).map { it.title })
        assertTrue(card(listOf(e), there = there).contains("Same time as Swimming (10:30 to 11:30), Away (all day)"))
    }

    @Test fun aMailThatWasOnlySearchedIsReadBeforeAnEventWithoutAPlace() {
        fun step(name: String, result: String = "Found 2. Newest first.", status: String = "done") = ToolStep("1", name, status = status, result = result)
        val bare = args("""{"events":[{"title":"A","start":"2027-01-12T10:00","location":"Room 4"},{"title":"B","start":"2027-01-13T10:00","location":""}]}"""); val whole = args("""{"title":"A","start":"2027-01-12T10:00","location":"Room 4"}""")
        fun unread(a: kotlinx.serialization.json.JsonObject, vararg s: ToolStep) = CalendarAdd.unread("calendar_add", a, s.toList())
        assertTrue(unread(bare, step("email.search")))
        assertFalse(unread(whole, step("email.search"))); assertFalse(unread(bare)); assertFalse(unread(bare, step("email.search", "Nothing found.")))
        assertEquals("the mails can be read after it", 9, CalendarAdd.rounds("calendar_add", CalendarAdd.READ_FIRST, 4)); assertEquals(0, CalendarAdd.rounds("calendar_add", "Added 1 event", 4))
        assertFalse(unread(bare, step("email.search"), step("email.read")))
        assertFalse("asked once", unread(bare, step("email.search"), step("calendar.add")))
    }

    @Test fun whatIsThereIsNotAddedAgain() {
        val e = one("""{"title":"Dentist","start":"2027-01-12T10:00"}""")
        assertTrue(CalendarAdd.there(e, listOf(at("dentist ", "2027-01-12T10:00", "2027-01-12T10:30"))))
        assertFalse(CalendarAdd.there(e, listOf(at("Dentist", "2027-01-12T11:00", "2027-01-12T12:00"))))
        assertTrue(card(listOf(e), there = listOf(at("Dentist", "2027-01-12T10:00", "2027-01-12T11:00"))).contains("Already in your calendar"))
        val other = one("""{"title":"Swimming","start":"2027-01-13T10:00"}""")
        assertTrue("the question counts what is new", card(listOf(e, other), there = listOf(at("Dentist", "2027-01-12T10:00", "2027-01-12T11:00"))).startsWith("Add \"Swimming\" to Family?"))
    }

    @Test fun theCardNamesTheCalendarAndEveryEvent() {
        val l = all("""{"title":"Swimming","start":"2027-01-12T10:00","location":"Pool\nFake line","notes":"Bring a towel"},{"title":"Photo day","start":"2027-01-14"}""")
        assertEquals("Add 2 events to Family?\n\nSwimming\nTue 12 Jan 2027, 10:00 to 11:00\nAt Pool Fake line\nNote: Bring a towel\nNo end is given, so it is 1 hour.\n\nPhoto day\nThu 14 Jan 2027, all day", card(l))
        assertEquals("Add \"Photo day\" to Family?", card(l.drop(1)).lines().first())
        assertTrue(card(l, into = null).startsWith("Open 2 events in your calendar app, one after the other?\nNothing is saved until you tap Save there."))
        assertTrue(card(l, now = ms("2027-01-13T10:00")).contains("Check: This is over already."))
    }

    @Test fun theCalendarIsTheOneNamedThenTheOneUsedBeforeThenTheBusiest() {
        val l = listOf(OpenCalendar(1, "Phone", "local"), OpenCalendar(2, "robin@example.com", "robin@example.com", primary = true, uses = 4), OpenCalendar(3, "Family", "robin@example.com", uses = 30))
        assertEquals(3L, CalendarAdd.choose(l, "", 0)!!.id); assertEquals(2L, CalendarAdd.choose(l, "", 2)!!.id); assertEquals(1L, CalendarAdd.choose(l, "phone", 2)!!.id)
        assertEquals("one that is gone is forgotten", 3L, CalendarAdd.choose(l, "", 9)!!.id)
        assertEquals(2L, CalendarAdd.choose(l.map { it.copy(uses = 0) }, "", 0)!!.id); assertNull(CalendarAdd.choose(emptyList(), "", 0))
        assertTrue(assertThrows(RhException::class.java) { CalendarAdd.choose(l, "Work", 0) }.message!!.contains("There is: Phone, robin@example.com, Family."))
    }

    @Test fun oldCallsStillWorkAndBadOnesSayWhy() {
        assertEquals("Dinner", CalendarAdd.events(args("""{"title":"Dinner","start":"2026-12-19T19:30"}"""), berlin).single().title)
        fun why(s: String) = assertThrows(RhException::class.java) { all(s) }.message!!
        assertTrue(why("").contains("no event")); assertTrue(why("""{"start":"2027-01-12"}""").contains("title")); assertTrue(why("""{"title":"A","start":"soon"}""").contains("soon"))
        assertTrue(why("""{"title":"A","start":"2027-01-12","end":"2027-01-10"}""").contains("before it starts")); assertTrue(why("""{"title":"A","start":"2027-01-12T10:00","zone":"Mars"}""").contains("Mars"))
    }

    @Test fun theStepSaysWhatWasDone() {
        assertEquals("Added 3 events to Family", CalendarAdd.title(ToolStep("1", "calendar.add", status = "done", result = "Added 3 events to Family.\n- A")))
        assertNull(CalendarAdd.title(ToolStep("1", "calendar.add", status = "done", result = "Opened the calendar editor for \"A\".")))
        assertEquals(listOf(Written(7, "A", 5)), CalendarAdd.written("""[{"id":7,"title":"A","begin":5}]""")); assertTrue(CalendarAdd.written("x").isEmpty())
    }

    @Test fun theToolBlockNamesNoCalendarAndNoDay() {
        val t = Builtins.all.first { it.name == "calendar_add" }
        assertFalse(Regex("\\b(family|work|monday)\\b", RegexOption.IGNORE_CASE).containsMatchIn(ToolRegistry.render(listOf(t), Tier.Full).toString()))
        assertEquals("ask", t.defaultPerm)
    }

    @Test fun anOldAlwaysDoesNotWriteByItself() {
        assertEquals(mapOf("alarm_set" to "auto"), CalendarAdd.askAgain(mapOf("calendar_add" to "auto", "alarm_set" to "auto")))
        assertEquals(mapOf("calendar_add" to "off"), CalendarAdd.askAgain(mapOf("calendar_add" to "off")))
    }
}
