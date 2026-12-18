package app.caboose.ui

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Prefs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class ChatVmNavTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app get() = inst.targetContext.applicationContext as Application
    private val store = ViewModelStore()

    private fun vm(): ChatVm = ViewModelProvider(store, object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(c: Class<T>): T = ChatVm(app, SavedStateHandle()) as T
    }).get(ChatVm::class.java)

    @Before fun clean() = runBlocking {
        AppDb.get(app).dao().clearMessages(); AppDb.get(app).dao().clearConversations()
        Prefs.get(app).update { it.copy(chatSeen = emptyMap(), chatUsed = emptyMap()) }
    }

    @After fun tidy() {
        inst.runOnMainSync { store.clear() }
        runBlocking { AppDb.get(app).dao().clearMessages(); AppDb.get(app).dao().clearConversations() }
    }

    @Test fun anEmptyNewChatAddsNoRowAndKeepsTheDraft() {
        lateinit var chat: ChatVm
        inst.runOnMainSync { chat = vm() }
        inst.runOnMainSync { chat.newChat(); chat.typed("A draft for later") }
        runBlocking { assertEquals(0, AppDb.get(app).dao().allConversations().size) }
        // Back to the list does not touch the chat view model: still no chat and the draft stays.
        assertNull(chat.convId.value)
        assertTrue(chat.messages.value.isEmpty())
        inst.runOnMainSync { chat.newChat() }
        assertEquals("A draft for later", chat.draft.value)
        assertTrue(runBlocking { AppDb.get(app).dao().allConversations().isEmpty() })
    }

    @Test fun aTemporaryChatStaysUntilAnotherChatOpens() {
        val now = System.currentTimeMillis()
        runBlocking { AppDb.get(app).dao().upsert(Conversation("saved", "Saved chat", now, now)) }
        lateinit var chat: ChatVm
        inst.runOnMainSync { chat = vm() }
        inst.runOnMainSync { chat.newTemporaryChat(); chat.send("Secret words", emptyList(), "Text") }
        runBlocking { withTimeout(10_000) { chat.messages.first { it.isNotEmpty() } } }
        inst.runOnMainSync { chat.cancel() }
        val tempId = chat.convId.value
        assertTrue(chat.temporary.value); assertNotNull(tempId)
        // Not in the saved database, and looking at the list does not drop it.
        assertTrue(runBlocking { AppDb.get(app).dao().allConversations().none { it.id == tempId } })
        assertTrue(chat.temporary.value); assertEquals(tempId, chat.convId.value)
        // Another chat ends it.
        inst.runOnMainSync { chat.open("saved") }
        assertFalse(chat.temporary.value)
        assertEquals("saved", chat.convId.value)
    }
}
