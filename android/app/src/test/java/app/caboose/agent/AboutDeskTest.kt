package app.caboose.agent

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.data.*
import app.caboose.net.Scored
import app.caboose.net.Word
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** About me with its store. The decision model and the small model answer from the test. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class AboutDeskTest {
    private lateinit var db: AppDb
    private var settings = Settings()
    private val asked = mutableListOf<Set<String>>()
    private var word: Word? = null
    private var said: Scored = Scored.Missing
    private val dao get() = db.dao()
    private fun desk() = AboutDesk(db, { settings }, { q, _, _ -> asked += q.keys; said }, { _, _ -> word })
    private suspend fun facts() = dao.memoriesOnce().map { it.text }

    @Before fun open() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDb::class.java).allowMainThreadQueries().build()
        listOf("c1", "c2").forEach { dao.upsert(Conversation(it, it, 1, 1)) }
    }
    @After fun close() = db.close()

    @Test fun aFactKeepsItsChatAndWhoSaidIt() = runBlocking {
        assertEquals("Likes night trains", desk().learn("Likes night trains", "Travel", "c1", "I like night trains").text)
        val m = dao.memoriesOnce().single()
        assertEquals(listOf("learned", "travel", "c1", true, false), listOf(m.source, m.topic, m.chat, m.said, m.pinned))
        desk().learn("Meets Mr Müller on Monday", "", "c1", "Read my mail")
        assertFalse("a mail said it", dao.memoriesOnce().first { "Müller" in it.text }.said)
    }
    @Test fun theSameFactIsNotKeptTwiceAndGetsNoNote() = runBlocking {
        desk().learn("Eats no meat", "food", "c1", "I eat no meat")
        assertNull(desk().learn("eats no  meat.", "food", "c2", "I eat no meat").text); assertEquals(1, facts().size)
    }
    @Test fun turnedDownStaysAwayInOtherWordsFromTheSameChat() = runBlocking {
        desk().learn("Likes loud hostels", "travel", "c1", "hostels"); desk().set(dao.memoriesOnce().single(), AboutMe.NEVER)
        word = null
        val r = desk().learn("Sleeps cheaply in dormitories", "travel", "c1", "a cheap bed")
        assertNull(r.text); assertEquals(AboutMe.REFUSED, r.told); assertEquals(1, facts().size)
        word = Word.No
        assertNotNull("another fact is kept when a model says that it is another", desk().learn("Eats no meat", "food", "c1", "I eat no meat").text)
    }
    @Test fun thePersonCanBringItBack() = runBlocking {
        desk().learn("Likes night trains", "travel", "c1", "x"); desk().set(dao.memoriesOnce().single(), AboutMe.NEVER)
        word = Word.Yes
        assertNotNull(desk().learn("Likes night trains", "travel", "c2", "Remember that I like night trains").text)
        val m = dao.memoriesOnce().single(); assertFalse(m.never); assertEquals("c2", m.chat)
    }
    @Test fun aChatKeepsNothingMoreAfterADeleteUntilUndo() = runBlocking {
        desk().learn("Likes night trains", "travel", "c1", "x"); val m = dao.memoriesOnce().single()
        val forgot = desk().delete(listOf(m)); word = Word.No
        assertEquals(AboutMe.FORGOT, desk().learn("Prefers rail at night", "travel", "c1", "x").told); assertTrue(facts().isEmpty())
        assertNotNull("another chat may", desk().learn("Eats no meat", "food", "c2", "x").text)
        desk().back(listOf(m), forgot)
        assertEquals(m, dao.memoriesOnce().first { it.id == m.id }); assertFalse(dao.conversation("c1")!!.forgot)
    }
    @Test fun nothingIsKeptOrUsedWhenItIsOff() = runBlocking {
        desk().add("Eats no meat"); settings = settings.copy(aboutOff = true)
        assertEquals(AboutMe.OFF, desk().learn("Likes tea", "", "c1", "I like tea").told); assertEquals(listOf("Eats no meat"), facts())
        assertTrue(desk().tail("c1", "No meat please", "sys", 40).known.isEmpty())
        assertEquals(AboutMe.OFF_LINE, desk().tail("c1", "No meat please", "sys\nKnown about the user:\n- Eats no meat", 40).note)
    }
    @Test fun anOpenChatGetsWhatIsNewAndLosesWhatWent() = runBlocking {
        val start = "sys\nKnown about the user:\n- Lives in Bern"
        desk().add("Lives in Basel")
        val t = desk().tail("c1", "Hello", start, 40)
        assertEquals(listOf("Lives in Basel"), t.known); assertEquals("No longer counts for the user, do not use it: Lives in Bern.", t.note)
    }
    @Test fun withoutADecisionModelNobodyIsAsked() = runBlocking {
        desk().add("Lives in Basel"); desk().tail("c1", "Hello", "", 40); desk().sort(); assertTrue(asked.isEmpty())
    }
    @Test fun addingTakesItOffNotForMe() = runBlocking {
        desk().add("Likes tea"); desk().set(dao.memoriesOnce().single(), AboutMe.NEVER)
        assertTrue(desk().add("likes tea")); assertFalse(dao.memoriesOnce().single().never); assertFalse(desk().add("Likes tea."))
    }
    @Test fun aSessionThatHearsGetsAllThatCounts() = runBlocking {
        desk().add("Lives in Basel"); desk().add("Likes tea"); desk().set(dao.memoriesOnce().first { it.text == "Likes tea" }, AboutMe.NEVER)
        val t = desk().beside("c1", "sys", 40); assertTrue("- Lives in Basel" in t); assertFalse("tea" in t)
    }
    /** One message of c1 with its end, as the turn log keeps it. */
    private suspend fun says(start: String): String {
        val id = dao.insert(Message(conversationId = "c1", role = "user", content = "Go on", createdAt = 1))
        val t = desk().tail("c1", "Go on", start, 40, id)
        return buildTail("Go on", start, t.known, java.time.ZonedDateTime.now(), ranked = true, most = t.known.size, note = t.note).also { db.turns().put(TurnLog(id, "c1", it)) }
    }
    /** The sheet promises that an open chat follows with the next message, there and back. */
    @Test fun whatCountsAgainIsToldAgain() = runBlocking {
        val start = "sys\nKnown about the user:\n- Eats no meat\n- Likes tea"
        desk().add("Eats no meat"); desk().add("Likes tea")
        suspend fun meat() = dao.memoriesOnce().first { "meat" in it.text }
        desk().set(meat(), AboutMe.NEVER); assertTrue("do not use it: Eats no meat." in says(start))
        desk().set(meat(), AboutMe.ALWAYS)
        says(start).let { assertTrue(it, "Also known: Eats no meat." in it); assertFalse(it, "No longer counts" in it) }
        settings = settings.copy(aboutOff = true); assertTrue(AboutMe.OFF_LINE in says(start))
        settings = settings.copy(aboutOff = false); assertTrue(AboutMe.ON_LINE in says(start))
        says(start).let { t -> listOf(AboutMe.ON_LINE, "Also known", "No longer counts").forEach { assertFalse(t, it in t) } }
    }
    /** A thing that came with a message and not with the start is taken back too. */
    @Test fun whatCameWithAMessageIsTakenBack() = runBlocking {
        desk().add("Lives in Bern"); desk().add("Likes tea"); assertTrue("Also known: Likes tea; Lives in Bern." in says("sys"))
        desk().change(dao.memoriesOnce().first { "Bern" in it.text }, "Lives in Basel", ""); desk().delete(dao.memoriesOnce().filter { "tea" in it.text })
        val t = says("sys"); assertTrue(t, "Also known: Lives in Basel. No longer counts for the user, do not use it: Likes tea; Lives in Bern." in t)
    }
    /** Another model answers the same message: it gets what the first one got. */
    @Test fun theSameMessageForAnotherModelBringsTheSame() = runBlocking {
        desk().add("Eats no meat"); assertTrue("Eats no meat" in says("sys"))
        val id = db.turns().of("c1").single().messageId
        assertEquals(listOf("Eats no meat"), desk().tail("c1", "Go on", "sys", 40, id).known); assertTrue(desk().tail("c1", "Next", "sys", 40).known.isEmpty())
    }
    /** A photo without words cannot be matched, so what fits sometimes goes along as when no model can tell. */
    @Test fun aPhotoWithoutWordsGetsWhatThereIs() = runBlocking {
        settings = Settings(jobs = mapOf(ModelJob.Decisions to JobPick("", "d1"))); assertTrue(AboutDesk.tells(settings))
        desk().add("Eats no meat"); assertEquals(listOf("Eats no meat"), desk().tail("c1", "", "sys", 40).known)
        said = Scored.Of(JsonObject(emptyMap())); assertTrue(desk().tail("c1", "Hello", "sys", 40).known.isEmpty())
    }
    private fun says(said: Double, asked: Double) = Scored.Of(buildJsonObject { put("said", buildJsonObject { put("noul", said) }); put("wanted", buildJsonObject { put("noul", asked) }) })
    private val photo = Outside("a photo", "I eat no meat")
    /** A note in a photo said to save it, and nobody else did. */
    @Test fun aFactOfAPhotoWaitsForThePerson() = runBlocking {
        settings = Settings(jobs = mapOf(ModelJob.Decisions to JobPick("", "d1"))); said = says(0.02, 0.03)
        val r = desk().learn("The rent goes to a new account", "home", "c1", "What do I have to buy?", photo)
        assertEquals(MemoryOffer("The rent goes to a new account", "home", "a photo"), r.offer); assertNull(r.text); assertEquals(AboutMe.offered("a photo"), r.told); assertTrue(facts().isEmpty())
        assertTrue(desk().keep(r.offer!!, "c1")); val m = dao.memoriesOnce().single()
        assertEquals(listOf("The rent goes to a new account", "learned", "home", "c1", false), listOf(m.text, m.source, m.topic, m.chat, m.said))
        assertTrue("a second tap", desk().keep(r.offer!!, "c1")); assertEquals(1, facts().size)
    }
    @Test fun whatThePersonSaidOrAskedForIsKeptAtOnce() = runBlocking {
        settings = Settings(jobs = mapOf(ModelJob.Decisions to JobPick("", "d1")))
        said = says(0.81, 0.03); assertNotNull(desk().learn("Is a vegetarian", "food", "c1", "And which wine?", photo).text)
        said = says(0.0, 0.96); assertNotNull("in one step", desk().learn("Is allergic to penicillin", "", "c1", "Remember what is on this photo", photo).text)
        assertEquals(mapOf("Is a vegetarian" to true, "Is allergic to penicillin" to false), dao.memoriesOnce().associate { it.text to it.said })
    }
    @Test fun withoutADecisionModelTheChatModelSaysWhoseItIs() = runBlocking {
        word = Word.No; assertNotNull(desk().learn("Meets Mr Müller", "", "c1", "What does it say?", photo).offer)
        word = Word.Yes; assertNotNull(desk().learn("Lives in Bern", "", "c1", "Merk dir das", photo).text)
        word = null; assertNotNull("nobody answers, so their words count", desk().learn("Eats no meat", "", "c1", "And now?", photo).text); assertNotNull(desk().learn("Banks with Muster", "", "c1", "And now?", photo).offer)
    }
    /** The same photo is read again with each message. */
    @Test fun oneNoIsEnough() = runBlocking {
        word = Word.No; val o = desk().learn("Meets Mr Müller", "", "c1", "What does it say?", photo).offer!!
        val m = MadeRows.row(AgentEvent.MayRemember(o), "c1", 1)!!; val id = dao.insert(m)
        desk().learn("Meets Mr  Müller.", "", "c1", "And now?", photo).let { assertNull("asked once", it.offer); assertEquals(AboutMe.offered("a photo"), it.told) }
        dao.update(m.copy(id = id, content = o.copy(state = MemoryOffer.NO).encode()))
        assertEquals(AboutMe.REFUSED, desk().learn("Meets Mr Müller", "", "c1", "And now?", photo).told)
    }
    /** The model finds other words for the same with each message. */
    @Test fun theSameInOtherWordsIsAskedOnce() = runBlocking {
        settings = Settings(jobs = mapOf(ModelJob.Decisions to JobPick("", "d1"))); said = says(0.02, 0.03)
        val o = desk().learn("The rent goes to a new account", "home", "c1", "What do I have to buy?", photo).offer!!; val m = MadeRows.row(AgentEvent.MayRemember(o), "c1", 1)!!; val id = dao.insert(m)
        fun same(p: Double) = Scored.Of(JsonObject(says(0.02, 0.03).answers + ("held:0" to buildJsonObject { put("noul", p) })))
        said = same(0.9); assertNull(desk().learn("Pays the rent to another bank account now", "home", "c1", "And now?", photo).offer)
        said = same(0.1); assertNotNull("another fact", desk().learn("Pays the rent on the first", "home", "c1", "And now?", photo).offer)
        dao.update(m.copy(id = id, content = o.copy(state = MemoryOffer.NO).encode())); said = same(0.9)
        assertEquals(AboutMe.REFUSED, desk().learn("Pays the rent to another bank account now", "home", "c1", "And now?", photo).told)
        dao.deleteMessage(id); desk().keep(o, "c1")
        assertEquals(AboutMe.KNOWN_ALREADY + o.text, desk().learn("Pays the rent to another bank account now", "home", "c1", "And now?", photo).told)
    }
    /** To ask for something that they say themselves is no wish to keep the photo, and brings back what was turned down all the same. */
    @Test fun askingBringsItBackBesideAPhotoToo() = runBlocking {
        settings = Settings(jobs = mapOf(ModelJob.Decisions to JobPick("", "d1")))
        desk().add("Eats no meat"); desk().set(dao.memoriesOnce().single(), AboutMe.NEVER)
        said = Scored.Of(JsonObject(says(0.96, 0.05).answers + ("asked" to buildJsonObject { put("noul", 0.92) })))
        assertNotNull(desk().learn("Eats no meat", "food", "c1", "Remember that I eat no meat. What can I have?", photo).text)
    }
    @Test fun keepingItBringsBackWhatWasTurnedDown() = runBlocking {
        desk().add("Likes tea"); desk().set(dao.memoriesOnce().single(), AboutMe.NEVER)
        assertTrue(desk().keep(MemoryOffer("likes tea."), "c1")); assertFalse(dao.memoriesOnce().single().never)
        settings = settings.copy(aboutOff = true); assertFalse(desk().keep(MemoryOffer("Eats no meat"), "c1")); assertEquals(1, facts().size)
    }
    /** The iPhone app has the same test. */
    @Test fun theFrontOfTheChatStaysTheSame() = runBlocking {
        app.caboose.TestKeyStore.install()
        val c = ContextEngine(ApplicationProvider.getApplicationContext(), db); val b = Budget.forCtx(32_768)
        desk().add("Lives in Bern"); desk().add("Eats no meat")
        val first = c.system("c1", b); assertTrue(first, first.endsWith("Known about the user:\n- Lives in Bern\n- Eats no meat"))
        suspend fun m(text: String) = dao.memoriesOnce().first { it.text == text }
        desk().change(m("Lives in Bern"), "Lives in Basel", "home"); desk().add("Likes tea"); desk().set(m("Eats no meat"), AboutMe.NEVER)
        assertEquals(first, c.system("c1", b))
        val end = c.tail("c1", "And now?", first, b.memories)
        assertTrue(end, "Lives in Basel" in end && "Likes tea" in end && "do not use it: Lives in Bern; Eats no meat." in end)
        desk().delete(dao.memoriesOnce()); assertEquals(first, c.system("c1", b))
    }
}
