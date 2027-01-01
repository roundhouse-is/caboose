package app.caboose.ui

import android.app.Application
import android.provider.CalendarContract
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
import app.caboose.agent.AgentEvent
import app.caboose.agent.ToolEnv
import app.caboose.agent.ToolStep
import app.caboose.calendar.*
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.mail.MailAccount
import app.caboose.mail.MailHub
import app.caboose.mail.MailPrefs
import app.caboose.mail.MailState
import app.caboose.net.Json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.TimeZone

/** The card of an event after it was written: what a tap saves, what one Undo takes back, and what it says when the world changed. On the phone and in an account. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class EventDeskTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val zone = ZoneId.of("Europe/Berlin"); private val usual = TimeZone.getDefault()
    private lateinit var phone: PhoneCalendars; private var dav: DavServer? = null
    private val dao get() = AppDb.get(app).dao(); private var calls = 0
    private val said = ArrayList<String>(); private var desk = desk()
    private val fixedNow get() = ms("2026-12-28T12:00")
    private fun desk() = EventDesk(app, CoroutineScope(Dispatchers.Unconfined), { AppDb.get(app) }, { said += it }, clock = { fixedNow }) { _, _ -> }

    @Before fun up() {
        TimeZone.setDefault(TimeZone.getTimeZone(zone)); TestKeyStore.install()
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR)
    }
    @After fun down() { TimeZone.setDefault(usual); clear() }
    private fun clear() = runBlocking { dao.clearMessages(); dao.clearConversations(); MailHub.accounts(app).let { a -> a.all.forEach { a.remove(it.id) } }; dav?.web?.shutdown(); dav = null }
    private fun ms(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()

    private suspend fun start(account: Boolean) {
        clear(); calls = 0; said.clear(); desk = desk(); phone = PhoneCalendars().also { it.onCreate() }
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, phone)
        if (!account) { phone.calendar(1, "Family"); phone.event(1, "Choir", ms("2027-01-08T19:00"), ms("2027-01-08T20:00"), "eventLocation" to "Old hall") }
        else {
            val d = DavServer(); dav = d; d.set("/cal/choir.ics", IcalWrite.event("choir", "Choir", ms("2027-01-08T19:00"), ms("2027-01-08T20:00"), false, "Old hall", "", zone, null))
            MailHub.accounts(app).save(MailAccount(address = "me@example.test", imapHost = "imap.example.test", smtpHost = "smtp.example.test", secret = "x"), "", 1).store.update { MailPrefs(state = MailState.write(MailState.Connected), caldavCalendars = listOf(d.calendar)) }
        }
        Prefs.get(app).update { it.copy(calendarTo = 0, remoteCalendarTo = "") }; dao.upsert(Conversation("c", "Music lessons", 1, 1))
    }
    private suspend fun events() = CalendarRead.occurrences(app, TimeWindow(LocalDate.parse("2027-01-01").atStartOfDay(zone), LocalDate.parse("2027-02-01").atStartOfDay(zone)), CalendarRead.calendars(app)) +
        CalendarHub.occurrences(app, Instant.ofEpochMilli(ms("2027-01-01T00:00")), Instant.ofEpochMilli(ms("2027-02-01T00:00")), emptySet(), zone).first
    private suspend fun calendar() = events().sortedBy { it.begin }.map { "${it.title} ${Instant.ofEpochMilli(it.begin).atZone(zone).toLocalDateTime()} ${it.place}".trim() }
    private suspend fun id(title: String) = EventId.of(events().single { it.title == title })

    private suspend fun act(name: String, a: String) {
        var shown: AgentEvent.Events? = null; val env = ToolEnv(app, AppDb.get(app), Prefs.get(app), { if (it is AgentEvent.Events) shown = it }, call = "call-${++calls}"); val o = Json.parseToJsonElement(a).jsonObject
        if (name == CalendarAdd.NAME) CalendarAdd.run(CalendarAdd.pin(app, name, o, true), env) else CalendarChange.run(CalendarChange.pin(app, name, o, true), env)
        dao.insert(Message(conversationId = "c", role = "system", content = shown!!.text, createdAt = System.currentTimeMillis(), kind = CalendarAdd.KIND, made = shown!!.made))
    }
    private suspend fun answer() = dao.insert(Message(conversationId = "c", role = "assistant", content = "Done.", createdAt = System.currentTimeMillis(), toolJson = SavedSteps.encode((1..calls).map { ToolStep("call-$it", CalendarAdd.LABEL, status = "done", decision = "auto") })))
    private suspend fun lessons(vararg start: String) = act(CalendarAdd.NAME, """{"events":[${start.withIndex().joinToString(",") { (i, s) -> """{"title":"Lesson ${i + 1}","start":"$s","location":"Lindenweg 4"}""" }}]}""")
    private suspend fun group(): EventGroup = EventResults.of(dao.messagesOnce("c")).single().also { desk.look(it) }
    private fun now(g: EventGroup) = desk.now.value[g.id]!!
    private fun there(g: EventGroup, i: Int = 0) = now(g).looked[g.events[i].key] as Looked.There
    private suspend fun tap(c: EventChange) { val g = group(); desk.save(g, listOf(g.events[0].key), c) }
    private fun foot(g: EventGroup) = EventResults.did(g, true, fixedNow, zone)

    @Test fun eachTapIsSavedAndEachUndoTakesBackOne() = runBlocking {
        for (account in listOf(false, true)) {
            start(account); val was = calendar(); lessons("2027-01-07T16:15"); answer(); val added = calendar()
            assertEquals("Added, auto mode", foot(group()))
            tap(EventChange(start = LocalTime.of(16, 30))); var g = group()
            assertEquals("Saved. It was 16:15", foot(g)); assertTrue("Lesson 1 2027-01-07T16:30 Lindenweg 4" in calendar()); assertEquals(ms("2027-01-07T16:30"), there(g).o.begin)
            tap(EventChange(title = "Cello lesson")); tap(EventChange(place = "Studio 2")); tap(EventChange(day = LocalDate.parse("2027-01-14")))
            assertEquals("Saved. It was Thu 7 Jan 2027", foot(group())); assertTrue("Cello lesson 2027-01-14T16:30 Studio 2" in calendar())
            // The model reads how it stands now, with the name that a call takes.
            val tail = EventResults.tail(dao.messagesOnce("c"), emptyList(), zone); assertTrue(tail, "\"Lesson 1\" is now called \"Cello lesson\", Thu 14 Jan 2027, 16:30 to 17:30, at Studio 2" in tail && "{id: ${id("Cello lesson")}}" in tail)
            repeat(4) { desk.back(group()) }
            assertEquals(added, calendar()); assertEquals("Added, auto mode", foot(group())); assertTrue("$said", said.isEmpty()); assertTrue(dao.messagesOnce("c").none { it.kind == CalendarAdd.OUT })
            desk.back(group()); assertEquals(was, calendar()); assertEquals(listOf("The event is out of your calendar again."), said)
            assertTrue(EventResults.of(dao.messagesOnce("c")).isEmpty()); assertEquals(listOf("The event is out of your calendar again."), dao.messagesOnce("c").filter { it.kind == CalendarAdd.OUT }.map { it.content })
        }
    }

    @Test fun oneUndoTakesBackTheWholeAnswer() = runBlocking {
        for (account in listOf(false, true)) {
            start(account); val was = calendar(); lessons("2027-01-07T15:30", "2027-01-07T16:15", "2027-01-07T17:00")
            act(CalendarChange.NAME, """{"changes":[{"id":"${id("Lesson 1")}","remove":true},{"id":"${id("Lesson 3")}","remove":true}]}"""); act(CalendarChange.NAME, """{"changes":[{"id":"${id("Lesson 2")}","end":"17:00"}]}"""); answer()
            val g = group(); assertEquals(listOf("Lesson 2"), g.events.map { it.last.title }); assertEquals(3, g.step.size)
            desk.back(g); assertEquals(was, calendar()); assertEquals(listOf("The event is out of your calendar again."), said)
            assertEquals(listOf("The event is out of your calendar again."), dao.messagesOnce("c").filter { it.kind != "text" }.map { it.content })
        }
    }

    @Test fun theReminderChangesAndComesBack() = runBlocking {
        for (account in listOf(false, true)) {
            start(account); lessons("2027-01-07T16:15"); answer(); assertEquals(EventCard.NONE, there(group()).remind)
            tap(EventChange(reminder = 60)); assertEquals(60, there(group()).remind); assertEquals("Saved. It had no reminder", foot(group()))
            dav?.let { assertTrue(it.events.values.any { i -> "TRIGGER:-PT60M" in i }) }
            tap(EventChange(reminder = 15)); assertEquals(15, there(group()).remind); assertEquals("Saved. The reminder was 1 hour before", foot(group()))
            tap(EventChange(reminder = EventCard.EVENING)); assertEquals(22 * 60 + 15, there(group()).remind)
            desk.back(group()); assertEquals(15, there(group()).remind); desk.back(group()); assertEquals(60, there(group()).remind)
            desk.back(group()); assertEquals(EventCard.NONE, there(group()).remind); desk.back(group()); assertEquals(1, calendar().size)
        }
    }

    @Test fun privateAndBack() = runBlocking {
        start(false); act(CalendarAdd.NAME, """{"events":[{"title":"Cello lesson","start":"2027-01-07T16:15","notes":"Bring the new score"}]}"""); answer()
        tap(EventChange(private = true)); assertEquals("Appointment", there(group()).o.title); assertEquals("", there(group()).o.notes)
        tap(EventChange(private = false)); assertEquals("Cello lesson", there(group()).o.title); assertEquals("Bring the new score", there(group()).o.notes)
    }

    @Test fun whatIsNotSavedIsSaidAndTriedAgain() = runBlocking {
        start(true); lessons("2027-01-07T16:15"); answer(); val d = dav!!; group(); d.good = d.writes.size; d.away = true
        val before = calendar(); tap(EventChange(start = LocalTime.of(16, 30))); val g = group(); val f = now(g).fault!!
        assertEquals("16:30 is not saved. The calendar of your mail account cannot be reached.", f.said); assertEquals(before, calendar()); assertEquals(1, g.rows.size); assertEquals(ms("2027-01-07T16:15"), there(g).o.begin)
        d.good = Int.MAX_VALUE; f.again!!(); val end = System.nanoTime() + 10_000_000_000L
        while ("Lesson 1 2027-01-07T16:30 Lindenweg 4" !in calendar()) { check(System.nanoTime() < end) { "not saved in 10 s" }; kotlinx.coroutines.delay(20) }
    }

    @Test fun whatSomebodyChangedOrDeletedSinceIsShownAsItIs() = runBlocking {
        for (account in listOf(false, true)) {
            start(account); lessons("2027-01-07T16:15"); answer(); val g = group(); val at = System.currentTimeMillis()
            // The card on the screen still has the old time, so a tap says so and saves nothing.
            byHand("16:15" to "17:00", "17:15" to "18:00"); desk.save(g, listOf(g.events[0].key), EventChange(by = 15))
            assertEquals("It was changed in your calendar just now, so nothing is saved.", now(g).fault!!.said); assertEquals(1, group().rows.size)
            assertEquals("Changed in your calendar since. It was 16:15.", EventResultWords.changed(g.events[0].last, there(g), at, zone))
            if (account) dav!!.events.keys.removeAll { it != "/cal/choir.ics" } else phone.db.execSQL("DELETE FROM events WHERE title = 'Lesson 1'")
            val out = group(); assertEquals(Looked.Gone, now(out).looked.values.single()); assertEquals("Not in your calendar any more", EventResultWords.top(out, now(out), at, zone).first)
            desk.again(out, out.events[0]); val end = System.nanoTime() + 10_000_000_000L
            while (calendar().none { "Lesson 1 2027-01-07T16:15 Lindenweg 4" == it }) { check(System.nanoTime() < end) { "not there in 10 s" }; kotlinx.coroutines.delay(20) }
            while (group().rows.size < 2) { check(System.nanoTime() < end) { "no row in 10 s" }; kotlinx.coroutines.delay(20) }
            val back = group(); assertEquals("Added again", foot(back)); assertEquals("In your calendar", EventResultWords.top(back, now(back), at, zone).first); assertEquals(1, back.events.size)
            desk.back(back); assertEquals(1, calendar().size)
        }
    }
    private fun byHand(vararg t: Pair<String, String>) { val d = dav
        if (d == null) phone.db.execSQL("UPDATE events SET dtstart = dtstart + 2700000, dtend = dtend + 2700000 WHERE title = 'Lesson 1'")
        else { val (path, ics) = d.events.entries.single { "SUMMARY:Lesson 1" in it.value }.toPair(); d.set(path, t.toList().reversed().fold(ics) { i, (a, b) -> i.replace("T${a.replace(":", "")}00", "T${b.replace(":", "")}00") }) } }

    @Test fun anEventWithOtherPeopleWaitsForTheYes() = runBlocking {
        start(false); val choir = phone.rows("_id", "title").single()[0]!!
        phone.db.execSQL("INSERT INTO attendees (event_id, attendeeName, attendeeEmail) VALUES ($choir, 'Mara Quist', 'mara@example.test'), ($choir, 'Jonas Feld', 'jonas@example.test')")
        act(CalendarChange.NAME, """{"changes":[{"id":"${id("Choir")}","location":"New hall"}]}"""); answer(); val was = calendar()
        tap(EventChange(start = LocalTime.of(19, 30))); var g = group(); val h = now(g).held!!
        assertEquals(was, calendar()); assertEquals("Not saved yet", EventResultWords.top(g, now(g), 0, zone).first); assertEquals(listOf("Mara Quist", "Jonas Feld"), h.was.facts!!.people)
        assertEquals("It is at 19:00 until you save. Your calendar may then write to both.", EventResultWords.until(EventResults.was(h.was.seen, Seen.of(h.now, h.remind), 0, zone), 2))
        // Several changes, one mail.
        tap(EventChange(by = 15)); assertEquals(was, calendar()); assertEquals(ms("2027-01-08T19:45"), now(g).held!!.now.begin)
        desk.leave(g); assertNull(now(g).held); tap(EventChange(start = LocalTime.of(20, 0))); g = group(); desk.send(g)
        val end = System.nanoTime() + 10_000_000_000L; while (calendar() == was) { check(System.nanoTime() < end) { "not saved in 10 s" }; kotlinx.coroutines.delay(20) }
        assertEquals(listOf("Choir 2027-01-08T20:00 New hall"), calendar())
    }

    @Test fun takenOutByATapAndPutBack() = runBlocking {
        for (account in listOf(false, true)) {
            start(account); lessons("2027-01-07T16:15"); answer(); val was = calendar(); var g = group(); desk.save(g, listOf(g.events[0].key), null)
            assertEquals(1, calendar().size); g = group(); assertEquals("Taken out", foot(g)); assertEquals("Taken out of your calendar", EventResultWords.top(g, now(g), 0, zone).first)
            assertTrue("is out of the calendar." in EventResults.tail(dao.messagesOnce("c"), emptyList(), zone))
            desk.back(g); assertEquals(was, calendar()); assertEquals("Added, auto mode", foot(group()))
        }
    }

    /** Red while EventDesk held one chat-wide lock across calendars and gave no immediate undoing state. */
    @Test fun anUndoOnAnotherCalendarDoesNotWaitInTheDesk() = runBlocking {
        start(true); lessons("2027-01-07T16:15"); answer()
        phone.calendar(1, "Family")
        val phoneAt = ms("2027-01-09T10:00"); val nowMs = System.currentTimeMillis()
        val phoneId = phone.event(1, "Tea", phoneAt, phoneAt + 3_600_000)
        dao.insert(Message(conversationId = "c", role = "user", content = "Another", createdAt = nowMs))
        dao.insert(Message(conversationId = "c", role = "system", content = "Added 1 event to Family\nTea", createdAt = nowMs + 1, kind = CalendarAdd.KIND, made = UndoChain.encode(listOf(Written(phoneId, "Tea", phoneAt, "call-phone")))))
        dao.insert(Message(conversationId = "c", role = "assistant", content = "Done.", createdAt = nowMs + 2, toolJson = SavedSteps.encode(listOf(ToolStep("call-phone", CalendarAdd.LABEL, status = "done", decision = "auto")))))
        val groups = EventResults.of(dao.messagesOnce("c"))
        assertEquals(2, groups.size)
        val gRemote = groups[0]; val gPhone = groups[1]
        desk.look(gRemote); desk.look(gPhone)
        val started = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        dav!!.before = { started.countDown(); release.await(5, java.util.concurrent.TimeUnit.SECONDS) }
        val remoteJob = async(kotlinx.coroutines.Dispatchers.IO) { desk.back(gRemote) }
        try {
            assertTrue("remote undo did not reach server", started.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue("remote card should mark undoing immediately", now(gRemote).undoing)
            assertTrue("remote card should mark saving immediately", now(gRemote).saving)
            val phoneBack = kotlinx.coroutines.withTimeout(3_000) { desk.back(gPhone) }
            assertNotNull(phoneBack)
            assertTrue(phoneBack!!.outs.single().out)
            assertTrue("remote card should still be undoing after phone finishes", now(gRemote).undoing)
            assertTrue("phone event should be gone before remote finishes", phone.rows("title").isEmpty())
        } finally {
            release.countDown()
        }
        val remoteBack = remoteJob.await()
        assertNotNull(remoteBack)
        assertTrue(remoteBack!!.outs.single().out)
        assertFalse(now(gRemote).undoing)
        assertFalse(now(gRemote).saving)
    }
}
