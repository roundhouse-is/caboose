package app.caboose.calendar

import app.caboose.agent.ToolStep
import android.app.Application
import android.content.ContentValues
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
import app.caboose.agent.AgentEvent
import app.caboose.agent.Builtins
import app.caboose.agent.StepText
import app.caboose.agent.ToolEnv
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.mail.MailAccount
import app.caboose.mail.MailHub
import app.caboose.mail.MailPrefs
import app.caboose.mail.MailState
import app.caboose.net.RhException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

/** Changing, moving and taking out, in the calendars of the phone and through an account, with the way back. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class CalendarChangeTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val zone = ZoneId.of("Europe/Berlin"); private val usual = TimeZone.getDefault()
    private val phone = PhoneCalendars().also { it.onCreate() }
    private var shown: AgentEvent.Events? = null
    private val env = ToolEnv(app, AppDb.get(app), Prefs.get(app), { if (it is AgentEvent.Events) shown = it }, call = "c1")
    private fun ms(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
    private fun args(s: String) = Json.parseToJsonElement(s).jsonObject
    private val v = Json.parseToJsonElement(javaClass.getResource("/calendar-change.json")!!.readText()).jsonObject
    private fun text(say: String) = v["ics"]!!.jsonArray.map { it.jsonObject }.first { it["say"]!!.jsonPrimitive.content == say }["ics"]!!.jsonArray.joinToString("") { it.jsonPrimitive.content + "\r\n" }

    @Before fun up() {
        TimeZone.setDefault(TimeZone.getTimeZone(zone)); TestKeyStore.install()
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR)
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, phone)
        phone.calendar(1, "Family"); phone.calendar(2, "Holidays", Calendars.CAL_ACCESS_READ)
    }
    @After fun down() { TimeZone.setDefault(usual); MailHub.accounts(app).let { a -> a.all.forEach { a.remove(it.id) } } }

    private fun id(title: String, day: String = "2027-01-01", to: String = "2027-03-01"): String = runBlocking {
        val text = CalendarRead.run(args("""{"from":"$day","to":"$to"}"""), env)
        text.lines().first { ": $title" in it }.let { Regex("\\{id: ([^}]*)\\}").find(it)!!.groupValues[1] }
    }
    private fun change(vararg c: String) = args("""{"changes":[${c.joinToString(",")}]}""")
    private suspend fun card(a: JsonObject) = CalendarChange.summary(app, CalendarChange.pin(app, CalendarChange.NAME, a, attended = true))
    private suspend fun go(a: JsonObject): String { CalendarChange.pin(app, CalendarChange.NAME, a, attended = true); return CalendarChange.run(a, env) }
    private suspend fun back(): String { val made = CalendarAdd.written(shown!!.made); return CalendarAdd.undone(made, CalendarAdd.takeOut(app, shown!!.made)!!) }
    private fun why(a: JsonObject) = assertThrows(RhException::class.java) { runBlocking { CalendarChange.pin(app, CalendarChange.NAME, a, attended = true) } }.message!!
    private fun choir() = phone.event(1, "Choir", ms("2027-01-04T19:00"), ms("2027-01-04T20:30"), "dtend" to null, "duration" to "P5400S", "rrule" to "FREQ=WEEKLY;COUNT=20")
    private fun days(from: String = "2027-01-01", to: String = "2027-02-01") = CalendarRead.occurrences(app, TimeWindow(java.time.LocalDate.parse(from).atStartOfDay(zone), java.time.LocalDate.parse(to).atStartOfDay(zone)), CalendarRead.calendars(app)).filter { it.begin < ms("${to}T00:00") }.map { "${it.title} ${java.time.Instant.ofEpochMilli(it.begin).atZone(zone).toLocalDateTime()}" + if (it.place.isEmpty()) "" else " ${it.place}" }

    @Test fun theSameEventWithAMadeUpZoneIsNoSecondOne() = runBlocking {
        phone.event(1, "Dentist", ms("2027-01-07T15:00"), ms("2027-01-07T16:00"))
        fun a(more: String) = args("""{"events":[{"title":"dentist","start":"2027-01-07T15:00","zone":"Europe/London"$more}]}""")
        assertNull(CalendarAdd.first(app, CalendarAdd.NAME, a(""), emptyList()))
        assertThrows(NothingToDo::class.java) { runBlocking { CalendarAdd.pin(app, CalendarAdd.NAME, a(""), attended = true) } }
        val card = CalendarAdd.summary(app, CalendarAdd.pin(app, CalendarAdd.NAME, a(""","location":"Hafenstraße 3""""), attended = true)); assertTrue(card, "New place: Hafenstraße 3" in card)
    }

    @Test fun oneDayOfASeriesThatItsAccountDoesNotKnowYetIsLeftAlone() = runBlocking {
        phone.calendar(3, "Studio", type = "com.example"); val e = phone.event(3, "Yoga", ms("2027-01-05T08:00"), 0, "dtend" to null, "duration" to "P3600S", "rrule" to "FREQ=WEEKLY;COUNT=20")
        val a = change("""{"id":"${id("Yoga")}","remove":true}""")
        assertTrue(assertThrows(RhException::class.java) { runBlocking { go(a) } }.message!!.startsWith("This series is not with its calendar account yet"))
        phone.db.execSQL("UPDATE events SET _sync_id = 'x1' WHERE _id = $e"); go(a); assertEquals(3, days().count { "Yoga" in it })
    }

    @Test fun aNewEventBesideOneOfThatNameIsLookedAtFirstAndOnlyOnce() = runBlocking {
        choir(); val a = args("""{"title":"Choir","start":"2027-01-11T20:00"}""")
        val said = CalendarAdd.first(app, CalendarAdd.NAME, a, emptyList())!!
        assertTrue(said, "- Choir, Mon 11 Jan 2027, 19:00 to 20:30 {id: ${id("Choir", "2027-01-11")}}" in said)
        assertNull(CalendarAdd.first(app, CalendarAdd.NAME, a, listOf(ToolStep("1", CalendarAdd.LABEL, status = "done", result = said))))
        // A call that went back for its day or its time is no earlier look at the day: red while it was one, and the lesson stood twice then.
        val back = ToolStep("2", CalendarAdd.LABEL, status = "done", result = "Nothing was added yet. The day does not fit.", corrected = "The paper says 7 January, not 11 January.")
        assertEquals(said, CalendarAdd.first(app, CalendarAdd.NAME, a, listOf(back)))
        assertNull(CalendarAdd.first(app, CalendarAdd.NAME, a, listOf(back, ToolStep("1", CalendarAdd.LABEL, status = "done", result = said))))
        assertNull("another day", CalendarAdd.first(app, CalendarAdd.NAME, args("""{"title":"Choir","start":"2027-01-12T20:00"}"""), emptyList()))
    }

    /** Red while a step under the card showed the line for the model: "The user sees the event on a card ... Do not say these again". */
    @Test fun theLineForTheModelAfterAnEventIsNotShownInItsStep() {
        val said = "Changed 1 event.\n- Dentist, Thu 7 Jan 2027, 16:00 {id: a1b2}\n${CalendarChange.SEEN}"
        assertTrue(StepText.FOR_MODEL + "The user sees" in said)
        assertEquals("Changed 1 event.\n- Dentist, Thu 7 Jan 2027, 16:00", StepText.shown(CalendarChange.LABEL, said))
        // The same in a chat saved before the mark.
        assertEquals("Changed 1 event.\n- Dentist, Thu 7 Jan 2027, 16:00", StepText.shown(CalendarChange.LABEL, said.replace(StepText.FOR_MODEL, "")))
    }

    @Test fun severalAtOnceWithOneCardAndOneWayBack() = runBlocking {
        phone.event(1, "Dentist", ms("2027-01-07T15:00"), ms("2027-01-07T15:45"), "description" to "Bring the card"); phone.event(1, "Swimming", ms("2027-01-08T10:00"), ms("2027-01-08T11:00")); phone.event(1, "Lunch", ms("2027-01-07T16:15"), ms("2027-01-07T17:00"))
        val before = phone.rows("title", "dtstart", "dtend", "eventLocation", "description")
        val a = change("""{"id":"${id("Dentist")}","start":"16:00","location":"Hafenstraße 3"}""", """{"id":"${id("Swimming")}","remove":true}""")
        assertEquals("""
            Change "Dentist" in Family and take "Swimming" out?

            Dentist
            Before: Thu 7 Jan 2027, 15:00 to 15:45
            Now: Thu 7 Jan 2027, 16:00 to 16:45
            New place: Hafenstraße 3
            Same time as Lunch (16:15 to 17:00)

            Swimming
            Fri 8 Jan 2027, 10:00 to 11:00
            Goes out of the calendar.
        """.trimIndent(), card(a))
        val said = go(a)
        assertTrue(said, said.startsWith("Changed 1 event and took 1 out.\n- Dentist, Thu 7 Jan 2027, 16:00 to 16:45, at Hafenstraße 3 {id: "))
        assertEquals(listOf(listOf("Dentist", "${ms("2027-01-07T16:00")}", "${ms("2027-01-07T16:45")}", "Hafenstraße 3", "Bring the card"), listOf("Lunch", "${ms("2027-01-07T16:15")}", "${ms("2027-01-07T17:00")}", null, null)), phone.rows("title", "dtstart", "dtend", "eventLocation", "description"))
        assertEquals("Your calendar is as it was before.", back()); assertEquals(before, phone.rows("title", "dtstart", "dtend", "eventLocation", "description"))
    }

    @Test fun theIdOfTheAnswerAndTheOneBeforeItBothStillMeanTheEvent() = runBlocking {
        phone.event(1, "Dentist", ms("2027-01-07T15:00"), ms("2027-01-07T15:45")); val first = id("Dentist")
        val second = Regex("\\{id: ([^}]*)\\}").find(go(change("""{"id":"$first","start":"16:00"}""")))!!.groupValues[1]
        assertEquals(second, id("Dentist")); assertNotEquals(first, second)
        go(change("""{"id":"$first","location":"Hafenstraße 3"}""")); assertEquals(listOf("Dentist 2027-01-07T16:00 Hafenstraße 3"), days())
    }

    @Test fun anEventThatSomebodyMovedOrThatNeverWasIsNotTouched() = runBlocking {
        val e = phone.event(1, "Physio", ms("2027-01-07T15:00"), ms("2027-01-07T15:45")); val old = id("Physio")
        phone.db.execSQL("UPDATE events SET dtstart = dtstart + 3600000, dtend = dtend + 3600000 WHERE _id = $e")
        for (x in listOf(old, "2027-01-07-physio", "")) assertTrue(why(change("""{"id":"$x","remove":true}""")).contains("Do not ask the user for an id"))
        // Undo leaves alone what somebody changed after Caboose did.
        go(change("""{"id":"${id("Physio")}","location":"Hafenstraße 3"}""")); phone.db.execSQL("UPDATE events SET title = 'Doctor' WHERE _id = $e")
        assertEquals("0 of 1 are as before. Changed or deleted since, so left alone: Physio.", back())
    }

    @Test fun aPlaceANoteOrAnEndThatThePersonWroteSinceIsNotWrittenOver() = runBlocking {
        val e = phone.event(1, "Physio", ms("2027-01-07T15:00"), ms("2027-01-07T15:45"), "eventLocation" to "Town hall")
        fun now() = phone.rows("eventLocation", "description", "dtend").single()
        val stays = "0 of 1 are as before. Changed or deleted since, so left alone: Physio."
        go(change("""{"id":"${id("Physio")}","location":"Hafenstraße 3","notes":"Bring the card"}"""))
        phone.db.execSQL("UPDATE events SET eventLocation = 'Hafenstraße 5' WHERE _id = $e"); var was = now()
        assertEquals(stays, back()); assertEquals(was, now())
        go(change("""{"id":"${id("Physio")}","start":"16:00"}""")); phone.db.execSQL("UPDATE events SET dtend = dtend + 900000 WHERE _id = $e"); was = now()
        assertEquals(stays, back()); assertEquals(was, now())
        // A note of the person beside another change is not in the way, and stays.
        go(change("""{"id":"${id("Physio")}","location":"Café Müller"}""")); phone.db.execSQL("UPDATE events SET description = 'Third floor' WHERE _id = $e")
        assertEquals("Your calendar is as it was before.", back()); assertEquals(listOf("Hafenstraße 5", "Third floor"), now().take(2))
    }

    @Test fun oneDayOfASeriesOrAllOfThem() = runBlocking {
        choir(); val days = days()
        val one = change("""{"id":"${id("Choir", "2027-01-11", "2027-01-11")}","start":"20:00"}""")
        assertTrue(card(one), card(one).contains("Check: This repeats. Only this day changes."))
        go(one); assertEquals(listOf("Choir 2027-01-04T19:00", "Choir 2027-01-11T20:00", "Choir 2027-01-18T19:00", "Choir 2027-01-25T19:00"), days())
        assertTrue(why(change("""{"id":"${id("Choir", "2027-01-18", "2027-01-18")}","start":"18:00","series":"all"}""")).contains("only to another time on the same days"))
        back(); assertEquals(days, days())
    }

    @Test fun aDayThatWasChangedAloneAndThenTakenOutComesBack() = runBlocking {
        choir(); go(change("""{"id":"${id("Choir", "2027-01-11", "2027-01-11")}","start":"20:00"}""")); val days = days()
        go(change("""{"id":"${id("Choir", "2027-01-11", "2027-01-11")}","remove":true}""")); assertEquals(days.filter { "-11T" !in it }, days())
        back(); assertEquals(days, days())
    }

    @Test fun aWholeSeriesMovesAndGoesAndComesBack() = runBlocking {
        val e = choir(); phone.insert(CalendarContract.Reminders.CONTENT_URI, ContentValues().apply { put("event_id", e); put("minutes", 30); put("method", 1) }); val days = days()
        val all = change("""{"id":"${id("Choir", "2027-01-11", "2027-01-11")}","start":"18:30","location":"Town hall","series":"all"}""")
        assertTrue(card(all).contains("Check: This repeats. All of its days change, past ones too."))
        go(all); assertEquals(listOf("04", "11", "18", "25").map { "Choir 2027-01-${it}T18:30 Town hall" }, days()); back(); assertEquals("and its old name is good again", days, days())
        go(change("""{"id":"${id("Choir", "2027-01-11", "2027-01-11")}","remove":true}""")); assertEquals(days.filter { "-11T" !in it }, days()); back(); assertEquals(days, days())
        Unit
    }

    @Test fun aSeriesThatWasTakenOutComesBackWithItsAlerts() = runBlocking {
        val e = choir(); phone.insert(CalendarContract.Reminders.CONTENT_URI, ContentValues().apply { put("event_id", e); put("minutes", 30); put("method", 1) }); val days = days()
        go(change("""{"id":"${id("Choir", "2027-01-11", "2027-01-11")}","remove":true,"series":"all"}""")); assertTrue(days().isEmpty())
        assertEquals("Your calendar is as it was before.", back()); assertEquals(days, days())
        assertTrue(phone.db.rawQuery("SELECT 1 FROM reminders JOIN events ON events._id = event_id WHERE minutes = 30", null).use { it.moveToFirst() })
    }

    @Test fun aCalendarThatCanOnlyBeReadSaysSo() = runBlocking {
        phone.event(2, "Epiphany", ms("2027-01-06T00:00"), ms("2027-01-06T01:00"))
        assertTrue(why(change("""{"id":"${id("Epiphany")}","remove":true}""")).startsWith("\"Epiphany\" is in a calendar that can only be read (Holidays)"))
    }

    @Test fun anEventOfSomebodyElseSaysWhatHappens() = runBlocking {
        val e = phone.event(1, "Planning", ms("2027-01-14T11:00"), ms("2027-01-14T12:00"), "organizer" to "priya@example.test")
        for ((n, m) in listOf("Priya Nair" to "priya@example.test", "Me" to "me@example.test")) phone.insert(CalendarContract.Attendees.CONTENT_URI, ContentValues().apply { put("event_id", e); put("attendeeName", n); put("attendeeEmail", m) })
        assertTrue(card(change("""{"id":"${id("Planning")}","location":"Room Birke"}""")).contains("Check: Priya Nair invited you. This changes your own calendar"))
    }

    @Test fun nothingNewIsNoFault() = runBlocking {
        phone.event(1, "Dentist", ms("2027-01-07T15:00"), ms("2027-01-07T15:45"), "eventLocation" to "Hafenstraße 3")
        assertThrows(NothingToDo::class.java) { runBlocking { CalendarChange.pin(app, CalendarChange.NAME, change("""{"id":"${id("Dentist")}","location":"Hafenstraße 3"}"""), true) } }
        val e = assertThrows(NothingToDo::class.java) { runBlocking { CalendarAdd.pin(app, CalendarAdd.NAME, args("""{"events":[{"title":"Dentist","start":"2027-01-07T15:00"}]}"""), true) } }
        assertEquals("Already in the calendar, so nothing was added: Dentist.", e.message)
    }

    /** Years ahead, as an event that is over says so on the card. */
    @Test fun addingWhatIsThereWithAPlaceChangesIt() = runBlocking {
        phone.event(1, "Dentist", ms("2038-01-07T15:00"), ms("2038-01-07T15:45"))
        val a = CalendarAdd.pin(app, CalendarAdd.NAME, args("""{"events":[{"title":"Dentist","start":"2038-01-07T15:00","location":"Hafenstraße 3"},{"title":"Swimming","start":"2038-01-08T10:00"}]}"""), true)
        assertEquals("""
            Add "Swimming" to Family and change 1 that is there?

            Dentist
            Thu 7 Jan 2038, 15:00 to 15:45
            New place: Hafenstraße 3

            Swimming
            Fri 8 Jan 2038, 10:00 to 11:00
            No end is given, so it is 1 hour.
            No place is given.
        """.trimIndent(), CalendarAdd.summary(app, a))
        val said = CalendarAdd.run(a, env)
        assertTrue(said, said.startsWith("Added 1 event to Family and changed 1.\n") && "Without a place: Swimming." in said)
        assertEquals(listOf("Dentist 2038-01-07T15:00 Hafenstraße 3", "Swimming 2038-01-08T10:00"), days("2038-01-01", "2038-02-01"))
        assertEquals("Added 1 event to Family and changed 1", CalendarAdd.added(said))
        // The line about the place is for the model: a step shows none of it, also one saved before it carried the mark. Red while it showed.
        assertTrue(said, "${StepText.FOR_MODEL}Without a place: Swimming." in said)
        assertFalse(StepText.shown(CalendarAdd.LABEL, said), "Without a place" in StepText.shown(CalendarAdd.LABEL, said))
        assertFalse("Without a place" in StepText.shown(CalendarAdd.LABEL, said.replace(StepText.FOR_MODEL, "")))
        assertEquals("the id of a new event is the one that reading gives", id("Swimming", "2038-01-01", "2038-02-01"), Regex("Swimming.*\\{id: ([^}]*)\\}").find(said)!!.groupValues[1])
        back(); assertEquals(listOf("Dentist 2038-01-07T15:00"), days("2038-01-01", "2038-02-01"))
    }

    /** The reminder that the person asked for, in the chat or on the card, is written, and one that nobody asked for is not made up. */
    @Test fun aNewEventGetsTheReminderOfTheCard() = runBlocking {
        val a = CalendarAdd.pin(app, CalendarAdd.NAME, args("""{"events":[{"title":"Choir","start":"2027-01-07T18:00","reminder":"5"},{"title":"Swimming","start":"2027-01-08T10:00"},{"title":"Fair","start":"2027-01-09","reminder":"08:00"},{"title":"Lunch","start":"2027-01-10T12:00"}]}"""), true)
        val card = CalendarAdd.cardOf(app, a)
        assertEquals(listOf("5 min before", "Up to the calendar", "On the day at 08:00", "Up to the calendar"), card.state.value.events.map(card::reminder))
        card.change(EventChange(event = 1, reminder = 60)); CalendarAdd.run(card.add()!!, env)
        assertEquals(listOf("Choir 5", "Swimming 60", "Fair -480"), phone.db.rawQuery("SELECT title, minutes FROM reminders JOIN events ON events._id = event_id", null).use { c -> buildList { while (c.moveToNext()) add("${c.getString(0)} ${c.getInt(1)}") } })
        assertEquals(4, CalendarAdd.takeOut(app, shown!!.made)!!.size)
    }

    /** In auto mode nobody sees the card, so the write itself keeps the kind and the reason out and says what it did. */
    @Test fun aCallWithoutACardIsWrittenAsItWasAsked(): Unit = runBlocking {
        val said = CalendarAdd.run(CalendarAdd.pin(app, CalendarAdd.NAME, args("""{"events":[{"title":"Cardiology, Dr Miller","start":"2027-01-07T18:00","notes":"The heart","hide_title":true,"reminder":"1 hour before"}]}"""), true), env)
        assertEquals(listOf("Appointment 2027-01-07T18:00"), days())
        assertFalse("${phone.rows("description")}", "heart" in "${phone.rows("description")}")
        assertTrue(said, "Appointment" in said && "Reminder: 1 hour before" in said && "is private, as the user asked" in said && "heart" !in said && "Cardiology" !in said)
        assertTrue(shown!!.text, "Reminder: 1 hour before" in shown!!.text)
        assertThrows(RhException::class.java) { CalendarAdd.events(args("""{"events":[{"title":"Choir","start":"2027-01-07T18:00","reminder":"soon"}]}""")) }
    }

    // ---- through an account ----

    /** A calendar that says which reminder it gives new events gets that one, also where no card asked. "No reminder" takes it off. */
    @Test fun aNewEventOfAnAccountGetsTheReminderOfItsCalendar() = runBlocking {
        val dav = DavServer(); account(dav, dav.calendar.copy(usual = UsualReminder(30)))
        val a = CalendarAdd.pin(app, CalendarAdd.NAME, args("""{"calendar":"Work","events":[{"title":"Choir","start":"2027-01-07T18:00"},{"title":"Swimming","start":"2027-01-08T10:00"},{"title":"Fair","start":"2027-01-09"}]}"""), true)
        val card = CalendarAdd.cardOf(app, a); assertEquals("30 min before", card.reminder(card.state.value.events[0]))
        card.change(EventChange(event = 1, reminder = EventCard.NONE)); CalendarAdd.run(card.add()!!, env)
        assertEquals(mapOf("Choir" to 30, "Swimming" to null, "Fair" to null), dav.events.values.associate { Regex("SUMMARY:(.*)").find(it)!!.groupValues[1].trim() to IcalWrite.minutes(it) })
        assertEquals("the reminder is no change of somebody else", 3, CalendarAdd.takeOut(app, shown!!.made)!!.size)
    }

    private fun account(dav: DavServer, calendar: RemoteCalendar = dav.calendar) {
        val core = MailHub.accounts(app).save(MailAccount(address = "me@example.test", imapHost = "imap.example.test", smtpHost = "smtp.example.test", secret = "x"), "", 1)
        core.store.update { MailPrefs(state = MailState.write(MailState.Connected), caldavCalendars = listOf(calendar)) }
    }
    private val rich get() = text("One day of a series gets a text of its own")

    @Test fun aChangeThroughAnAccountKeepsThePeopleTheRepeatAndTheAlarms() = runBlocking {
        for (tells in listOf(true, false)) {
            val dav = DavServer(tells); dav.set("/cal/a.ics", rich); account(dav)
            val a = change("""{"id":"${id("Choir", "2027-01-11", "2027-01-11")}","location":"Town hall","series":"all"}""")
            assertTrue(card(a), listOf("Change \"Choir\" in Work?", "Check: This repeats. All of its days change", "Check: 1 other person is invited").all { it in card(a) })
            go(a); val now = dav.events.getValue("/cal/a.ics")
            for (l in rich.split("\r\n")) assertTrue("$l is gone", l in now)
            assertTrue("LOCATION:Town hall" in now); assertNotNull("the write names the ETag that was read", dav.writes.single().second)
            assertEquals("Your calendar is as it was before.", back()); assertEquals(rich.replace("\r\n", "\n"), dav.events.getValue("/cal/a.ics").replace("\r\n", "\n"))
            down(); up2()
        }
    }
    private fun up2() { TimeZone.setDefault(TimeZone.getTimeZone(zone)) }

    @Test fun twoDaysOfOneSeriesComeBackToo() = runBlocking {
        val dav = DavServer(); dav.set("/cal/a.ics", rich); account(dav)
        go(change("""{"id":"${id("Choir", "2027-01-11", "2027-01-11")}","start":"20:00"}""", """{"id":"${id("Choir", "2027-02-01", "2027-02-01")}","remove":true}"""))
        assertEquals(2, dav.writes.size); assertEquals("Your calendar is as it was before.", back()); assertEquals(rich.replace("\r\n", "\n"), dav.events.getValue("/cal/a.ics").replace("\r\n", "\n"))
    }

    @Test fun whatSomebodyChangesMeanwhileIsNotWrittenOver() = runBlocking {
        val dav = DavServer(); val one = text("A place is one new line, and all else stays as it was"); dav.set("/cal/a.ics", one); account(dav)
        val a = change("""{"id":"${id("Dentist")}","location":"Town hall"}""")
        dav.before = { dav.set("/cal/a.ics", one.replace("teal", "red")); dav.before = {} }
        assertTrue(assertThrows(RhException::class.java) { runBlocking { go(a) } }.message!!.contains("changed in the calendar"))
        assertEquals(one.replace("teal", "red"), dav.events.getValue("/cal/a.ics"))
        // The same for the way back.
        go(change("""{"id":"${id("Dentist")}","location":"Town hall"}""")); val by = dav.events.getValue("/cal/a.ics").replace("red", "blue"); dav.set("/cal/a.ics", by)
        assertEquals("0 of 1 are as before. Changed or deleted since, so left alone: Dentist.", back()); assertEquals(by, dav.events.getValue("/cal/a.ics"))
    }

    @Test fun oneThatFailsPutsTheOthersBack() = runBlocking {
        phone.event(1, "Swimming", ms("2027-01-08T10:00"), ms("2027-01-08T11:00")); val dav = DavServer(); dav.set("/cal/a.ics", text("A place is one new line, and all else stays as it was")); account(dav); dav.good = 0
        val a = change("""{"id":"${id("Swimming")}","remove":true}""", """{"id":"${id("Dentist")}","location":"Town hall"}""")
        assertThrows(RhException::class.java) { runBlocking { go(a) } }
        assertEquals(listOf("Swimming 2027-01-08T10:00"), days())
    }

    @Test fun anEventOfAnAccountIsTakenOutAndComesBack() = runBlocking {
        val dav = DavServer(); val one = text("A place is one new line, and all else stays as it was"); dav.set("/cal/a.ics", one); account(dav)
        go(change("""{"id":"${id("Dentist")}","remove":true}""")); assertTrue(dav.events.isEmpty())
        back(); assertEquals(one.replace("\r\n", "\n"), dav.events.getValue("/cal/a.ics").replace("\r\n", "\n"))
    }

    @Test fun theCardOfANewEventSeesTheCalendarsOfAccounts() = runBlocking {
        val dav = DavServer(); dav.set("/cal/a.ics", text("A place is one new line, and all else stays as it was")); account(dav)
        val a = CalendarAdd.pin(app, CalendarAdd.NAME, args("""{"events":[{"title":"Call","start":"2027-01-07T15:30","location":"Phone"}]}"""), true)
        assertTrue(CalendarAdd.summary(app, a), CalendarAdd.summary(app, a).contains("Same time as Dentist (15:00 to 15:45)"))
        // What is there already is seen in them too, and gets its place there.
        val b = CalendarAdd.pin(app, CalendarAdd.NAME, args("""{"events":[{"title":"Dentist","start":"2027-01-07T15:00","location":"Hafenstraße 3"}]}"""), true)
        CalendarAdd.run(b, env); assertTrue("LOCATION:Hafenstraße 3" in dav.events.getValue("/cal/a.ics")); assertTrue(days().isEmpty())
    }

    @Test fun aLostAnswerIsNoLostChange() = runBlocking {
        val dav = DavServer(); val one = text("A place is one new line, and all else stays as it was"); dav.set("/cal/a.ics", one); account(dav); dav.lose = true
        val said = go(change("""{"id":"${id("Dentist")}","location":"Town hall"}""")); assertTrue(said, said.startsWith("Changed 1 event."))
        assertTrue("LOCATION:Town hall" in dav.events.getValue("/cal/a.ics")); assertEquals("Your calendar is as it was before.", back())
    }

    @Test fun undoInAChatFromAnotherPhoneTouchesNothingElse() = runBlocking {
        phone.event(1, "Swimming", ms("2027-01-08T10:00"), ms("2027-01-08T11:00")); choir()
        go(change("""{"id":"${id("Swimming")}","remove":true}""", """{"id":"${id("Choir", "2027-01-11", "2027-01-11")}","remove":true}"""))
        // The numbers of the other phone mean another calendar and another event here.
        phone.db.execSQL("UPDATE calendars SET account_name = 'other@example.test' WHERE _id = 1"); phone.db.execSQL("UPDATE events SET title = 'Rent' WHERE original_id IS NOT NULL")
        val there = phone.rows("title", "dtstart", "eventStatus")
        assertEquals("0 of 2 are as before. Changed or deleted since, so left alone: Swimming, Choir.", back()); assertEquals(there, phone.rows("title", "dtstart", "eventStatus"))
    }

    @Test fun aSeriesWithALastDayKeepsItWhenAllMove() = runBlocking {
        phone.event(1, "Choir", ms("2027-01-04T19:00"), ms("2027-01-04T20:30"), "dtend" to null, "duration" to "P5400S", "rrule" to "FREQ=WEEKLY;UNTIL=20270201T180000Z")
        go(change("""{"id":"${id("Choir", "2027-01-11", "2027-01-11")}","start":"20:00","series":"all"}"""))
        assertEquals("FREQ=WEEKLY;UNTIL=20270201T190000Z", phone.rows("rrule").single().single()); back(); assertEquals("FREQ=WEEKLY;UNTIL=20270201T180000Z", phone.rows("rrule").single().single())
    }

    @Test fun addingByItselfStillAsksWhenOtherPeopleAreThere() = runBlocking {
        val e = phone.event(1, "Planning", ms("2027-01-14T11:00"), ms("2027-01-14T12:00")); val a = args("""{"events":[{"title":"Planning","start":"2027-01-14T11:00","location":"Room Birke"}]}""")
        assertFalse(CalendarAdd.tells(app, CalendarAdd.NAME, a))
        phone.insert(CalendarContract.Attendees.CONTENT_URI, ContentValues().apply { put("event_id", e); put("attendeeName", "Priya Nair"); put("attendeeEmail", "priya@example.test") })
        assertTrue(CalendarAdd.tells(app, CalendarAdd.NAME, a)); assertFalse(CalendarAdd.tells(app, CalendarAdd.NAME, args("""{"events":[{"title":"Planning","start":"2027-01-14T11:00"}]}""")))
    }

    @Test fun removeWithNewFieldsIsRejectedAndEchoedOldFieldsStillDelete() = runBlocking {
        phone.event(1, "Dentist", ms("2027-01-07T15:00"), ms("2027-01-07T16:00"))
        val badStart = change("""{"id":"${id("Dentist")}","remove":true,"start":"2027-01-08T10:00"}""")
        val msg = assertThrows(RhException::class.java) { runBlocking { go(badStart) } }.message!!
        assertTrue(msg, "calendar_add" in msg && "remove: true" in msg)
        val badTitle = change("""{"id":"${id("Dentist")}","remove":true,"title":"Haircut"}""")
        assertThrows(RhException::class.java) { runBlocking { go(badTitle) } }
        assertEquals(listOf("Dentist 2027-01-07T15:00"), days())
        val echoed = change("""{"id":"${id("Dentist")}","remove":true,"title":"Dentist","start":"2027-01-07T15:00"}""")
        assertTrue(go(echoed).startsWith("Took 1 event out of the calendar."))
        assertTrue(days().isEmpty())
        assertTrue("from/to" in CalendarChange.DESCRIPTION && "contacts" in CalendarChange.DESCRIPTION)
        val readDesc = Builtins.all.first { it.name == CalendarRead.NAME }.description
        assertTrue("without from or to" in readDesc)
    }
}
