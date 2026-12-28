package app.caboose.calendar

import android.app.Application
import android.provider.CalendarContract
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
import app.caboose.data.Message
import app.caboose.mail.MailAccount
import app.caboose.mail.MailHub
import app.caboose.mail.MailPrefs
import app.caboose.mail.MailState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Undo on the cards that version 0.20.0 stored, which do not say whether an event was added or changed. The rows are from its own database. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class OldCardUndoTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val phone = PhoneCalendars().also { it.onCreate() }
    private val dav = DavServer()
    private var account = ""
    private val cards = Json.parseToJsonElement(javaClass.getResource("/calendar-cards-0200.json")!!.readText()).jsonObject["cards"]!!.jsonArray.map { it.jsonObject }

    @Before fun up() {
        TestKeyStore.install()
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR)
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, phone)
        phone.calendar(1, "Alex")
        val core = MailHub.accounts(app).save(MailAccount(address = "alex@post.example", imapHost = "imap.post.example", smtpHost = "smtp.post.example", secret = "x"), "", 1)
        account = core.id
        core.store.update { MailPrefs(state = MailState.write(MailState.Connected), caldavCalendars = listOf(RemoteCalendar(dav.calendar.href, "Home", dav.calendar.href, account = "alex@post.example"))) }
    }
    @After fun down() { MailHub.accounts(app).let { a -> a.all.forEach { a.remove(it.id) } } }

    /** The rows of a chat as they were stored, with the server and the account of this test. The events of the card stand on the server as the app left them. */
    private fun chat(say: String, more: String = "", id: (String) -> String = { it }): List<Message> {
        val rows = cards.first { it["say"]!!.jsonPrimitive.content == say }["rows"]!!.jsonArray.map { it.jsonObject }
        fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull
        return rows.map { r ->
            var made = r.s("made")
            if (made != null) for (w in CalendarAdd.written(made).filter { it.remoteHref.isNotEmpty() }) {
                val path = "/cal/" + w.remoteHref.substringAfterLast('/')
                dav.set(path, ics(w.uid, w.title, w.begin, more))
                made = made!!.replace(w.remoteEtag.replace("\"", "\\\""), dav.tag(path).replace("\"", "\\\""))
            }
            made = made?.replace("https://post.example/cal/alex/home/", dav.calendar.href)?.replace("\"remoteAccount\":\"5\"", "\"remoteAccount\":\"$account\"")
            Message(id = r.s("id")!!.toLong(), conversationId = "c", role = r.s("role")!!, content = r.s("content").orEmpty(), createdAt = 1, kind = r.s("kind")!!, made = made?.let(id), toolJson = r.s("toolJson")?.let(id))
        }
    }
    private fun ics(uid: String, title: String, begin: Long, more: String): String { val day = begin % 86_400_000 == 0L
        return IcalWrite.event(uid, title, begin, begin + if (day) 86_400_000 else 3_600_000, day, "", "").replace("END:VEVENT", more + "END:VEVENT") }
    private val guests = "RRULE:FREQ=WEEKLY\r\nATTENDEE;CN=Lena Müller:mailto:lena@post.example\r\n"
    private fun card(l: List<Message>) = l.first { it.kind == CalendarAdd.KIND }
    /** The tap, as the chat does it. */
    private fun tap(l: List<Message>): String = runBlocking {
        val m = card(l); val given = CalendarAdd.given(l, m)
        CalendarAdd.undone(CalendarAdd.written(m.made), CalendarAdd.takeOut(app, m.made, given)!!, given)
    }

    @Test fun anEventThatAnOldCardChangedStays() {
        for (say in listOf("changed, once", "changed, a series with guests")) {
            val l = chat(say, guests); val before = dav.events.toMap(); dav.writes.clear()
            assertFalse(say, CalendarAdd.undoes(l, card(l)))
            assertEquals(say, "This was changed before version 0.21.0, and Caboose does not know what it was before. Change it back in the calendar.", tap(l))
            assertEquals(say, emptyList<Any>(), dav.writes); assertEquals(say, before, dav.events.toMap()); dav.events.clear()
        }
    }

    @Test fun whatAnOldCardAddedIsStillTakenOut() {
        val one = chat("added"); assertTrue(CalendarAdd.undoes(one, card(one))); assertEquals("The event is out of your calendar again.", tap(one)); assertTrue(dav.events.isEmpty())
        val two = chat("added, two"); assertTrue(CalendarAdd.undoes(two, card(two))); assertEquals("2 events are out of your calendar again.", tap(two)); assertTrue(dav.events.isEmpty())
    }

    @Test fun anOldChangeOfAnEventThatCabooseAddedIsNoAddedEvent() {
        // The event has a uid of Caboose, and the call names it.
        val own = "00000000-0000-4000-8000-000000000001@caboose"
        val l = chat("changed, once") { it.replace("plan-1", own) }; dav.writes.clear()
        assertFalse(CalendarAdd.undoes(l, card(l))); tap(l); assertEquals(emptyList<Any>(), dav.writes)
    }

    /** Live wrote the card first, then what the person said, then the answer. An answer that failed left no step at all. */
    @Test fun anOldChangeInLiveIsNoAddedEvent() {
        val own = "00000000-0000-4000-8000-000000000001@caboose"; val l = chat("changed, once") { it.replace("plan-1", own) }; val m = card(l)
        val (said, answer) = l.first { it.role == "user" } to l.first { it.role == "assistant" }
        for ((how, rows) in mapOf("Live" to listOf(m, said.copy(id = m.id + 1), answer.copy(id = m.id + 2)), "no answer" to listOf(said, m))) {
            dav.writes.clear(); assertFalse(how, CalendarAdd.undoes(rows, card(rows))); tap(rows); assertEquals(how, emptyList<Any>(), dav.writes)
        }
    }

    @Test fun eachEventOfAnOldCardStandsByItself() {
        val l = chat("added, two"); val m = card(l); val (one, two) = CalendarAdd.written(m.made)
        // The same call changed the second one.
        val mixed = m.copy(made = m.made!!.replace(two.uid, "car-1")); val all = l.map { if (it.id == m.id) mixed else it }
        assertTrue(CalendarAdd.undoes(all, mixed))
        assertEquals("1 of 2 is out again. The other was changed before version 0.21.0, and Caboose does not know what it was before. Change it back in the calendar.", tap(all))
        assertEquals(listOf("Car inspection"), dav.events.values.map { Regex("SUMMARY:(.*?)\r?\n").find(it)!!.groupValues[1] })
        assertEquals("Added, but the user took 1 of 2 out of the calendar again. Left alone, maybe changed or deleted since: Car inspection.", CalendarAdd.takenBack(listOf(one, two), listOf(one)))
    }

    @Test fun withoutAConnectionNothingIsSaidToBeChangedAndTheNextTryGoesOn() = runBlocking {
        val l = chat("added, two"); val m = card(l); val at = dav.calendar.href.toHttpUrl(); val later = ArrayList<Written>()
        val away = m.made!!.replace(":${at.port}/", ":1/")
        assertEquals(emptyList<Written>(), CalendarAdd.takeOut(app, away, later = later)); assertEquals(CalendarAdd.written(away), later)
        val was = ics("tea-1", "Tea", 1_799_330_400_000, ""); later.clear()
        val change = Written(0, "Tea", 1_799_330_400_000, "c", "http://${at.host}:1/cal/tea.ics", "\"1\"", account, dav.calendar.href, "tea-1", Written.CHANGED, ics = was)
        assertEquals(emptyList<Written>(), CalendarAdd.takeOut(app, Json.encodeToString(listOf(change)), later = later)); assertEquals(listOf(change), later)
        assertEquals("2 events are out of your calendar again.", tap(l))
        // One was changed, one waits for the connection: both stay on the card, or the last note would say that all are out.
        val (a, b) = CalendarAdd.written(m.made); val third = b.copy(title = "Tea")
        assertEquals(listOf(a, b.copy(remoteEtag = "2")), CalendarAdd.left(listOf(a, b, third), listOf(third), listOf(b.copy(remoteEtag = "2"))))
        assertEquals("1 of 2 is out again. Changed or deleted since, so left alone: ${a.title}. Ask here to take out what is left.", CalendarAdd.undone(listOf(a, b), listOf(b)))
    }

    @Test fun whatThePersonChangedSinceStays() {
        val l = chat("added"); val path = dav.events.keys.single(); dav.set(path, dav.events.getValue(path).replace("Birthday of Jonas", "Birthday in the Café"))
        assertEquals("0 of 1 are out again. Changed or deleted since, so left alone: Birthday of Jonas. Ask here to take out what is left.", tap(l)); assertEquals(setOf(path), dav.events.keys)
    }

    @Test fun withoutATagTheEventItselfSaysWhetherItIsAsAdded() {
        fun bare(more: String = "", edit: (String) -> String = { it }): Set<String> {
            dav.events.clear(); val l = chat("added", more); val path = dav.events.keys.single(); dav.set(path, edit(dav.events.getValue(path)))
            val m = card(l); tap(l.map { if (it.id == m.id) m.copy(made = Json.encodeToString(CalendarAdd.written(m.made).map { w -> w.copy(remoteEtag = "") })) else it }); return dav.events.keys.toSet()
        }
        assertTrue("as it was added", bare().isEmpty())
        assertEquals("with guests", 1, bare(guests).size)
        assertEquals("another name", 1, bare { it.replace("Birthday of Jonas", "Birthday in the Café") }.size)
        assertEquals("another time", 1, bare { it.replace(Regex("DTSTART[^\r]*"), "DTSTART:20270401T100000Z").replace(Regex("DTEND[^\r]*"), "DTEND:20270401T110000Z") }.size)
    }

    /** A card of this version, with the text from before. The event stands on the server as somebody wrote it since. */
    @Test fun whatSomebodyWroteSinceIsNotWrittenOverWithoutATag() = runBlocking {
        val was = ics("tea-1", "Tea", 1_799_330_400_000, ""); val since = was.replace("Tea", "Tea at the Café"); val at = dav.calendar.href + "tea.ics"
        for (how in listOf(Written.OUT, Written.CHANGED)) {
            val w = Written(0, "Tea", 1_799_330_400_000, "c", at, "", account, dav.calendar.href, "tea-1", how, ics = was)
            dav.set("/cal/tea.ics", since); assertEquals(how, 0, CalendarAdd.undo(app, Json.encodeToString(listOf(w)))); assertEquals(how, since, dav.events["/cal/tea.ics"])
        }
        dav.events.clear(); val out = Written(0, "Tea", 1_799_330_400_000, "c", at, "", account, dav.calendar.href, "tea-1", Written.OUT, ics = was)
        assertEquals(1, CalendarAdd.undo(app, Json.encodeToString(listOf(out)))); assertEquals(was, dav.events["/cal/tea.ics"])
    }

    @Test fun anEventOfThePhoneStaysOnceOtherPeopleAreInvited() {
        fun lunch(): Pair<List<Message>, Long> { val l = chat("added on the phone"); val w = CalendarAdd.written(card(l).made).single()
            val id = phone.event(1, w.title, w.begin, w.begin + 3_600_000); return l.map { m -> m.copy(made = m.made?.replace("\"id\":3", "\"id\":$id")) } to id }
        val (plain, _) = lunch(); assertTrue(CalendarAdd.undoes(plain, card(plain))); assertEquals("The event is out of your calendar again.", tap(plain))
        val (invited, id) = lunch(); phone.db.execSQL("INSERT INTO attendees (event_id, attendeeName, attendeeEmail) VALUES ($id, 'Lena Müller', 'lena@post.example')")
        assertEquals("0 of 1 are out again. Changed or deleted since, so left alone: Lunch with Lena. Ask here to take out what is left.", tap(invited))
        val (weekly, again) = lunch(); phone.db.execSQL("UPDATE events SET rrule = 'FREQ=WEEKLY' WHERE _id = $again")
        assertEquals("0 of 1 are out again. Changed or deleted since, so left alone: Lunch with Lena. Ask here to take out what is left.", tap(weekly))
    }
}
