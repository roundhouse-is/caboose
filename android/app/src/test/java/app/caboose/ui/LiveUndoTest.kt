package app.caboose.ui

import android.app.Application
import android.os.Looper
import android.provider.CalendarContract
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
import app.caboose.agent.AgentEvent
import app.caboose.agent.ToolEnv
import app.caboose.agent.ToolStep
import app.caboose.audio.Speaker
import app.caboose.calendar.CalendarAdd
import app.caboose.calendar.CalendarChange
import app.caboose.calendar.EventId
import app.caboose.calendar.PhoneCalendars
import app.caboose.calendar.Written
import app.caboose.cards.FactCard
import app.caboose.cards.FactCards
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.remind.PlainReminder
import app.caboose.remind.Reminders
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** After Undo by a tap in Live nothing says any more that the event was added, and what could not be taken back is not told as gone. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class LiveUndoTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val phone = PhoneCalendars().also { it.onCreate() }
    private val dao get() = AppDb.get(app).dao()
    private val at = 1_799_330_400_000

    @Before fun up() {
        TestKeyStore.install()
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR)
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, phone)
        phone.calendar(1, "Home")
        runBlocking { dao.clearMessages(); dao.clearConversations(); dao.upsert(Conversation("c", "Dinner", 1, 1)) }
    }
    @After fun down() = runBlocking { dao.clearMessages(); dao.clearConversations() }

    private val answer = "Dinner is in your calendar."
    /** A talk in which [titles] were added and the answer said so. */
    private fun talk(vararg titles: String, made: List<Written> = titles.map { Written(phone.event(1, it, at, at + 3_600_000), it, at, "call") }): Pair<LiveVm, ToolStep> = runBlocking {
        val head = "Added ${if (titles.size == 1) "1 event" else "${titles.size} events"} to Home"
        val step = ToolStep(id = "call", name = CalendarAdd.LABEL, args = "{}", status = "done", result = "$head.\n- more", decision = "once")
        val live = LiveVm(app, Speaker()); val row = Message(conversationId = "c", role = "system", content = "$head\n" + titles.joinToString("\n") { "$it, Fri 8 Jan 2027, 20:00 to 21:00" }, createdAt = 1, kind = CalendarAdd.KIND, made = Json.encodeToString(made))
        val id = dao.insert(row); dao.insert(Message(conversationId = "c", role = "assistant", content = answer, createdAt = 2, toolJson = SavedSteps.encode(listOf(step))))
        live.cards.stepped(listOf(step)); live.cards.wrote(row.copy(id = id), listOf(step)); live.said.value = answer; live.saying.value = answer
        live to step
    }
    private fun tap(live: LiveVm): LiveCard {
        live.undo("call"); val end = System.nanoTime() + 10_000_000_000L
        while (live.tookBack.value.isEmpty()) { check(System.nanoTime() < end) { "nothing was said in 10 s" }; shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)) }
        return live.cards.list.value.single()
    }
    /** As a restart of the app reads it. */
    private fun stored() = runBlocking { Json.decodeFromString<List<ToolStep>>(dao.messagesOnce("c").first { it.toolJson != null }.toolJson!!).single() }

    @Test fun oneEvent() {
        val (live, step) = talk("Dinner"); val c = tap(live)
        assertTrue(phone.rows("title").isEmpty())
        assertEquals("It is out again.", live.tookBack.value); assertEquals("Taken out again", c.head)
        assertEquals(listOf("Dinner, Fri 8 Jan 2027, 20:00 to 21:00"), c.lines); assertFalse(c.undoes())
        assertEquals("Taken out of your calendar again", CalendarAdd.title(stored())); assertTrue(CalendarAdd.isBack(stored()))
        // An answer that is saved only now says it too.
        assertTrue(CalendarAdd.isBack(live.cards.now(listOf(step)).single()))
    }

    @Test fun allOfSeveral() { val (live) = talk("Dinner", "Tea"); val c = tap(live); assertEquals("They are out again.", live.tookBack.value); assertEquals("Taken out again", c.head) }

    @Test fun oneOfSeveral() {
        val (live) = talk("Dinner", "Tea"); phone.db.execSQL("UPDATE events SET title = 'Tea with Ada' WHERE title = 'Tea'"); val c = tap(live)
        assertEquals("1 of 2 is out again. Changed or deleted since, so left alone: Tea. Ask here to take out what is left.", live.tookBack.value)
        assertEquals("Not all taken back", c.head); assertEquals("Not all taken back", CalendarAdd.title(stored())); assertTrue(c.lines.none { it.startsWith("Added") })
    }

    @Test fun oneThatWasChangedStays() {
        val (live) = talk("Dinner"); phone.db.execSQL("UPDATE events SET title = 'Dinner with Ada'"); val c = tap(live)
        assertEquals(1, phone.rows("title").size); assertEquals("0 of 1 are out again. Changed or deleted since, so left alone: Dinner. Ask here to take out what is left.", live.tookBack.value); assertEquals("Not taken back", c.head)
    }

    @Test fun oneThatWasDeletedInTheCalendarIsNotToldAsThere() {
        val (live) = talk("Dinner"); phone.db.execSQL("DELETE FROM events"); val c = tap(live)
        assertEquals("0 of 1 are out again. Changed or deleted since, so left alone: Dinner. Ask here to take out what is left.", live.tookBack.value); assertEquals("Not taken back", c.head); assertFalse(c.undoes())
    }

    /** Some servers give every round the same ids. Red while the undo before spoke for the event that was added after it. */
    @Test fun addedAgainWithTheSameIdIsIn() {
        val (live, step) = talk("Dinner"); tap(live)
        live.cards.stepped(listOf(step.copy(status = "running", result = "", decision = ""))); live.cards.stepped(listOf(step))
        val row = Message(id = 99, conversationId = "c", role = "system", content = "Added 1 event to Home\nDinner", createdAt = 3, kind = CalendarAdd.KIND); live.cards.wrote(row, listOf(step))
        assertEquals(listOf(step), live.cards.now(listOf(step))); assertEquals("In your calendar", live.cards.list.value.single().head); assertTrue(live.cards.list.value.single().undoes())
    }

    /** Nothing was asked of the calendar, so the event is there and the card keeps its Undo. */
    @Test fun undoThatFails() {
        val (live, step) = talk("Dinner"); shadowOf(app).denyPermissions(android.Manifest.permission.WRITE_CALENDAR); val c = tap(live)
        assertEquals("Android no longer lets Caboose change the calendar. Delete the events there.", live.tookBack.value)
        assertEquals("In your calendar", c.head); assertTrue(c.undoes()); assertTrue(c.lines.first().startsWith("Added 1 event"))
        assertEquals(step.result, stored().result); assertEquals(listOf(step), live.cards.now(listOf(step)))
    }

    private fun tap(live: LiveVm, id: String): String { live.tookBack.value = ""
        live.undo(id); val end = System.nanoTime() + 10_000_000_000L
        while (live.tookBack.value.isEmpty()) { check(System.nanoTime() < end) { "nothing was said in 10 s" }; shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)) }
        return live.tookBack.value
    }

    /** Added in one turn of Live and changed in the next: what each card says after the Undo of either. */
    @Test fun anEventAndItsChange() {
        for (first in listOf("call", "call2")) {
            phone.db.execSQL("DELETE FROM events"); runBlocking { dao.clearMessages() }
            val (live) = talk("Dinner"); val id = phone.rows("_id").single().first()
            val made = runBlocking {
                var shown: AgentEvent.Events? = null
                val env = ToolEnv(app, AppDb.get(app), Prefs.get(app), { if (it is AgentEvent.Events) shown = it }, call = "call2")
                val ref = EventId.of("phone:$id", "Dinner", at); val a = Json.parseToJsonElement("""{"changes":[{"id":"$ref","start":"${Instant.ofEpochMilli(at + 1_800_000).atZone(ZoneId.systemDefault()).toLocalDateTime()}"}]}""") as JsonObject
                val said = CalendarChange.run(CalendarChange.pin(app, CalendarChange.NAME, a, true), env)
                val step = ToolStep(id = "call2", name = CalendarChange.LABEL, args = "{}", status = "done", result = said, decision = "once")
                val row = Message(conversationId = "c", role = "system", content = shown!!.text, createdAt = 3, kind = CalendarAdd.KIND, made = shown!!.made); val n = dao.insert(row)
                dao.insert(Message(conversationId = "c", role = "assistant", content = "It is at half past eight.", createdAt = 4, toolJson = SavedSteps.encode(listOf(step))))
                live.cards.stepped(listOf(step)); live.cards.wrote(row.copy(id = n), listOf(step)); step
            }
            fun heads() = live.cards.list.value.map { it.head }
            assertEquals(listOf("In your calendar", "Changed 1 event"), heads()); assertEquals("calendar.change", made.name)
            // Both are on one card, so its Undo takes back the last step first, whichever of the two calls it goes by.
            assertEquals("This change is taken back.", tap(live, first)); assertEquals(listOf("In your calendar", "This change is taken back"), heads())
            assertEquals(listOf(listOf("$at")), phone.rows("dtstart"))
            assertEquals("It is out again.", tap(live, "call")); assertEquals(listOf("Taken out again", "This change is taken back"), heads())
            assertTrue(phone.rows("title").isEmpty()); assertTrue(live.cards.list.value.none { it.undoes() }); assertTrue(live.cards.list.value.flatMap { it.lines }.none { it.startsWith("Added") || it.startsWith("Changed") })
        }
    }

    /** Red while Live said "It is out again" of a reminder that still stood, with its earlier words. */
    @Test fun aReminderThatGotItsNameLater() {
        val due = System.currentTimeMillis() + 86_400_000; val store = AppDb.get(app).reminders()
        val id = runBlocking { store.clear(); Reminders.add(app, PlainReminder(text = "Pack the train tickets", at = due)) }
        fun step(call: String, title: String, state: String) = ToolStep(id = call, name = "reminder.add", args = "{}", status = "done", result = "Reminder set", decision = "once",
            card = FactCard(FactCard.REMINDER, title = title, ref = "$id", due = due, state = state, was = if (state == FactCard.CHANGED) due else 0, had = if (state == FactCard.CHANGED) "Reminder" else ""))
        val live = LiveVm(app, Speaker()); live.cards.stepped(listOf(step("call", "Reminder", FactCard.SET))); live.cards.stepped(listOf(step("call2", "Pack the train tickets", FactCard.CHANGED)))
        assertEquals(FactCards.SINCE, tap(live, "call"))
        assertEquals("This change is taken back.", tap(live, "call2")); assertEquals("This change is taken back", live.cards.list.value[1].head); assertEquals("Reminder", runBlocking { store.allOnce() }.single().text)
        assertEquals("It is out again.", tap(live, "call")); assertEquals("Taken out again", live.cards.list.value[0].head); assertTrue(runBlocking { store.allOnce() }.isEmpty())
    }

    /** Concurrent Talk anytime calls to chatId create one conversation, never a second chat. */
    @Test fun concurrentChatIdCallsReturnOneConversation() = runBlocking {
        dao.clearConversations()
        val live = LiveVm(app, Speaker())
        try {
            val ids = (1..16).map { i -> async(Dispatchers.Default) { live.chatId("Part $i", "sys") } }.awaitAll()
            assertEquals(1, ids.toSet().size)
            assertEquals(1, dao.allConversations().size)
            assertEquals(ids.first(), dao.allConversations().single().id)
        } finally {
            live.end()
            dao.clearConversations()
        }
    }

    /** A pre-allocated chatId() is reused when saved with a title and by later One at a time turns. */
    @Test fun chatIdReusesPendingIdAcrossTitleAndLaterTurns() = runBlocking {
        dao.clearConversations()
        val live = LiveVm(app, Speaker())
        try {
            val pre = live.chatId()
            assertTrue(dao.allConversations().isEmpty())
            val first = live.chatId("Part 1", "sys")
            val second = live.chatId("Part 2")
            assertEquals(pre, first)
            assertEquals(pre, second)
            assertEquals(1, dao.allConversations().size)
            assertEquals(pre, dao.allConversations().single().id)
            assertEquals("Part 1", dao.allConversations().single().title)
        } finally {
            live.end()
            dao.clearConversations()
        }
    }
}
