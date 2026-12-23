package app.caboose.ui

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
import app.caboose.audio.Listen
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Prefs
import app.caboose.turns.Away
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** What the chat view model keeps when a new or temporary chat is left. Robolectric runs it on the main looper of the test. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ChatVmNavTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val store = ViewModelStore()

    private fun vm(key: String = "chat"): ChatVm = ViewModelProvider(store, object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(c: Class<T>): T = ChatVm(app, SavedStateHandle()) as T
    }).get(key, ChatVm::class.java)

    /** Runs the main looper until [done], with a bound that only matters on failure. Room and the turn answer on other threads. */
    private fun until(done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000L
        while (!done()) { check(System.nanoTime() < end) { "not reached in 10 s" }; shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)) }
    }

    @Before fun clean() = runBlocking {
        TestKeyStore.install()
        // A sent message writes the journal, which CabooseApp sets up. Without it the turn fails into the next test that runs.
        Away.attach(app)
        AppDb.get(app).dao().clearMessages(); AppDb.get(app).dao().clearConversations()
        Prefs.get(app).update { it.copy(chatSeen = emptyMap(), chatUsed = emptyMap()) }
    }

    @After fun tidy() {
        store.clear()
        runBlocking { AppDb.get(app).dao().clearMessages(); AppDb.get(app).dao().clearConversations() }
    }

    @Test fun anEmptyNewChatAddsNoRowAndKeepsTheDraft() {
        lateinit var chat: ChatVm
        chat = vm()
        chat.newChat(); chat.typed("A draft for later")
        runBlocking { assertEquals(0, AppDb.get(app).dao().allConversations().size) }
        // Back to the list does not touch the chat view model: still no chat and the draft stays.
        assertNull(chat.convId.value)
        assertTrue(chat.messages.value.isEmpty())
        chat.newChat()
        assertEquals("A draft for later", chat.draft.value)
        assertTrue(runBlocking { AppDb.get(app).dao().allConversations().isEmpty() })
    }

    @Test fun aTemporaryChatStaysUntilAnotherChatOpens() {
        val now = System.currentTimeMillis()
        runBlocking { AppDb.get(app).dao().upsert(Conversation("saved", "Saved chat", now, now)) }
        lateinit var chat: ChatVm
        chat = vm()
        chat.newTemporaryChat(); chat.send("Secret words", emptyList(), "Text")
        // The messages are only read while someone looks at them, as the chat screen does.
        val looking = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch { chat.messages.collect {} }
        until { chat.messages.value.isNotEmpty() }
        looking.cancel()
        chat.cancel()
        val tempId = chat.convId.value
        assertTrue(chat.temporary.value); assertNotNull(tempId)
        // Not in the saved database, and looking at the list does not drop it.
        assertTrue(runBlocking { AppDb.get(app).dao().allConversations().none { it.id == tempId } })
        assertTrue(chat.temporary.value); assertEquals(tempId, chat.convId.value)
        // Another chat ends it.
        chat.open("saved"); until { chat.convId.value == "saved" }
        assertFalse(chat.temporary.value)
        assertEquals("saved", chat.convId.value)
    }

    /** The app has a model for the chat and one for the questions of a folder page. */
    @Test fun aSoundThatCannotStartIsSaidOnceAndOnlyWhereThePersonIs() {
        val chat = vm(); val exchange = vm("exchange")
        val screen = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val folder = screen.launch { exchange.hearTrouble() }
        Listen.play(app, "/gone/read_1.m4a", "Title", null)
        until { exchange.notice.replayCache.isNotEmpty() }
        // The words come first, then the playback ends.
        runBlocking { Listen.join() }
        assertEquals(listOf("The sound could not be played."), exchange.notice.replayCache)
        assertNull(Listen.now.value)
        folder.cancel()
        // No chat shows, so nobody is told, now or when one opens.
        Listen.play(app, "/gone/read_2.m4a", "Title", null)
        runBlocking { Listen.join() }
        val opened = screen.launch { chat.hearTrouble() }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(emptyList<String>(), chat.notice.replayCache)
        opened.cancel()
    }
}
