package app.caboose.agent

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.TurnLog
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** A long chat with many pages. Its links are read once for a turn, and what the turn adds costs only its own part. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class FoundLinksSpeedTest {
    @Test fun aLongChatIsReadOnce() = runBlocking {
        val db = TempChat.memoryDb(ApplicationProvider.getApplicationContext()); val dao = db.dao()
        dao.upsert(Conversation("long", "Long", 1, 1))
        for (n in 1..250) {
            val id = dao.insert(Message(conversationId = "long", role = if (n % 2 == 1) "user" else "assistant", content = "Message $n, see shop$n.example/tea", createdAt = n.toLong()))
            val page = "URL: https://shop$n.example/all\n" + (1..200).joinToString("\n") { "- Tea $it for 4.50 EUR, black, 100 g: https://shop$n.example/tea/$it?size=100&x=caf%C3%A9 and some more words about it, so that the page is long." }
            db.turns().put(TurnLog(id, "long", rounds = KeptTurn(rounds = listOf(KeptRound("", listOf(KeptCall("c$n", "web_fetch", "{}", page))))).encode()))
        }
        val t0 = System.nanoTime(); val before = FoundLinks.before(db, "long", ""); val first = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)
        val new = KeptCall("n", "web_fetch", "{}", "URL: https://new.example/a\n\n- https://new.example/b")
        val t1 = System.nanoTime(); val known = before.with(emptyList(), listOf(new)); val again = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t1)
        println("Links of a long chat: $first ms, with a new call $again ms")
        for (u in listOf("https://shop250.example/tea/200?size=100&x=caf%c3%a9", "https://shop1.example/tea", "https://new.example/b")) assertTrue(u, known.pick(u) != null)
        assertEquals(null, known.pick("https://shop1.example/tea/201?size=100"))
        // The first costs most. A new call never reads the chat again.
        assertTrue("$again ms after $first ms", again < 200 + first / 4)
        db.close()
    }
}
