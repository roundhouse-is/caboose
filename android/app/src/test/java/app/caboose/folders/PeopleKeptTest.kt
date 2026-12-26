package app.caboose.folders

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.computer.JobNotes
import app.caboose.data.AppDb
import app.caboose.data.Backup
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.Prefs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** What stays of a note from a chat: its card, the message that is still to be read, and nothing in a backup. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class PeopleKeptTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val dao = AppDb.get(ctx).dao(); private val prefs = Prefs.get(ctx); private val saved = prefs.value; private val file = File(ctx.cacheDir, "people-test.cbk")
    private val was = FolderEntry(id = 2, kind = People.DATE, value = "1990-05-20", label = People.BIRTHDAY, about = 1, quote = "")

    @Before fun up(): Unit = runBlocking { prefs.update { it.copy(backupEncrypt = false) }; empty(); dao.upsert(Conversation("c", "Garden", 1_000, 1_000)) }
    @After fun down(): Unit = runBlocking { empty(); file.delete(); prefs.update { saved } }
    private suspend fun empty() { dao.clearMessages(); dao.clearConversations(); PeopleWaits.all(ctx).forEach { PeopleWaits.drop(ctx, it.chat, it.message) } }
    private fun card(state: String, message: Long) = PeopleCard(1, 1, state, 1, "Nele Hartwig", listOf(PersonNote(People.LIKE, "Tulips")), was = listOf(was), message = message)
    private suspend fun put(role: String, text: String, kind: String = "text") = dao.insert(Message(conversationId = "c", role = role, content = text, createdAt = 1_000, kind = kind))

    @Test fun aBackupLeavesTheCardsOut() = runBlocking {
        for (pass in listOf(null, "a good passphrase")) {
            empty(); dao.upsert(Conversation("c", "Garden", 1_000, 1_000))
            val m = put("user", "Good morning"); put("system", card(PeopleCard.KEPT, m).text(), FolderTool.KIND)
            Backup.build(ctx, pass, file); empty(); Backup.restore(ctx, file, pass)
            assertEquals("pass: $pass", listOf("Good morning"), dao.messagesOnce("c").map { it.content })
        }
    }

    @Test fun aCardGoesAlongToTheMessageThatIsAskedAgain() = runBlocking {
        val other = put("system", card(PeopleCard.KEPT, 7).text(), FolderTool.KIND); val own = put("system", card(PeopleCard.UNDONE, PeopleCard.NEWEST).text(), FolderTool.KIND)
        val m = put("user", "Nele likes tulips"); JobNotes.below(dao, "c", listOf(other, own))
        assertEquals(listOf(7L, m), dao.messagesOnce("c").filter { it.id > m }.map { PeopleCard.of(it.content)!!.message })
    }

    @Test fun aMessageWaitsUntilItIsRead() {
        PeopleWaits.put(ctx, PeopleWaits.One("c", 1)); PeopleWaits.put(ctx, PeopleWaits.One("c", 2, asked = true)); PeopleWaits.put(ctx, PeopleWaits.One("c", 1, again = true))
        assertEquals(listOf(PeopleWaits.One("c", 2, asked = true), PeopleWaits.One("c", 1, again = true)), PeopleWaits.all(ctx))
        PeopleWaits.drop(ctx, "c", 1); PeopleWaits.drop(ctx, "c", 2); assertTrue(PeopleWaits.all(ctx).isEmpty())
    }
}
