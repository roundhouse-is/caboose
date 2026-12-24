package app.caboose.agent

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.data.Conversation
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A server that keeps what it has read goes on from there with the first question of the next day. The iPhone app has the same test. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class NewChatHeadTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val db = TempChat.memoryDb(ctx)
    private val budget = Budget.forCtx(32_768)

    @Before fun up() = app.caboose.TestKeyStore.install()
    @After fun down() = db.close()

    private suspend fun chat(id: String, sys: String = ""): String {
        db.dao().upsert(Conversation(id, "Chat", 1, 1, sys = sys))
        return ContextEngine(ctx, db).system(id, budget) { "SKILLS" }
    }

    @Test fun aNewChatSendsNoDateBeforeItsFirstMessage() = runBlocking {
        val one = chat("one")
        assertEquals(one, chat("two")); assertTrue(one.endsWith("SKILLS"))
        val day = LocalDate.now()
        for (f in listOf("yyyy", "MMMM", "EEEE")) assertFalse("it names the $f of today", " " + day.format(DateTimeFormatter.ofPattern(f, Locale.ENGLISH)) in one)
        val friday = ZonedDateTime.of(2026, 12, 11, 10, 0, 0, 0, ZoneId.of("Z"))
        assertTrue("the message has it", "Now: Fri 11 Dec 2026, 10:00 Z." in buildTail("Good morning", one, emptyList(), friday))
    }

    @Test fun aChatThatExistsKeepsItsText() = runBlocking {
        val old = "You are Caboose.\nChat started Friday 11 December 2026 (Z)."
        assertEquals(old, chat("old", old)); assertEquals(old, ContextEngine(ctx, db).system("old", budget) { "OTHER SKILLS" })
    }
}
