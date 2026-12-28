package app.caboose.agent

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.caboose.data.AppDb
import app.caboose.data.Message
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Go on under an answer that broke off in a sentence. The cases of `go-on.json` are for both apps. Invented data. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class GoOnTest {
    @Test fun whatStaysOfACutAnswer() {
        for (c in Json.parseToJsonElement(javaClass.getResource("/go-on.json")!!.readText()).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }) {
            fun s(k: String) = c.getValue(k).jsonPrimitive.content
            assertEquals(s("name"), s("stays") to c.getValue("whole").jsonPrimitive.boolean, GoOn.whole(s("text")))
        }
        assertFalse("so much is not taken back", GoOn.whole("It began. " + "and on ".repeat(80)).second)
    }

    private fun row(role: String, text: String, at: Long, kind: String = "text", path: String? = null) = Message(conversationId = "c", role = role, content = text, createdAt = at, kind = kind, mediaPath = path)

    /** Red while the broken sentence stayed behind and the model was only told to go on. */
    @Test fun theBrokenSentenceIsTakenBackWithTheFirstNewWords() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDb::class.java).allowMainThreadQueries().build(); val dao = db.dao()
        dao.insert(row("user", "What do I need", 1)); val was = "You need:\n- flour\n- two eg"; dao.insert(row("assistant", was, 2)); dao.insert(Fault.row("c", "The connection was lost.", partial = true).copy(createdAt = 3))
        assertNull("nobody asked to go on", GoOn.broken(db, dao.messagesOnce("c")))
        dao.insert(row("user", Fault.GO_ON, 4)); val b = GoOn.broken(db, dao.messagesOnce("c"))!!
        // Red while the end of the message was made from what was left: the model was told that the flour is not there.
        assertTrue(b.tail, "- flour\"" in b.tail && "next in the same part" in b.tail)
        assertEquals("You need:\n- flour", b.view(dao.messagesOnce("c"))[1].content)
        assertEquals("nothing is lost before an answer comes", was, dao.messagesOnce("c")[1].content)
        b.settle(db); assertEquals("You need:\n- flour", dao.messagesOnce("c")[1].content)
        b.undo(db); assertEquals(was, dao.messagesOnce("c")[1].content); b.settle(db)
        dao.insert(row("assistant", "- two eggs", 5)); dao.insert(row("user", Fault.GO_ON, 6)); assertNull("that answer was whole", GoOn.broken(db, dao.messagesOnce("c")))
        db.close()
    }

    /** What the model wrote before a call is sent again with that call, and the answer without it. */
    @Test fun theWordsBeforeACallStay() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDb::class.java).allowMainThreadQueries().build(); val dao = db.dao()
        val q = dao.insert(row("user", "Tell me of the ship", 1)); val said = "I look. In the book it"
        dao.insert(row("assistant", "$said says", 2)); dao.insert(Fault.row("c", "The connection was lost.", partial = true).copy(createdAt = 3))
        db.turns().put(app.caboose.data.TurnLog(q, "c", rounds = KeptTurn(rounds = listOf(KeptRound(said, listOf(KeptCall("1", "web_read", "{}", "A page"))))).encode()))
        dao.insert(row("user", Fault.GO_ON, 4)); val b = GoOn.broken(db, dao.messagesOnce("c"))!!
        b.settle(db); assertEquals("$said says", dao.messagesOnce("c")[1].content); assertTrue(b.tail, "it says\"" in b.tail && "very next word" in b.tail)
        db.close()
    }
}
