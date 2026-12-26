package app.caboose.ui

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Memory
import app.caboose.data.Prefs
import app.caboose.folders.FolderDesk
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** One search box on Chats finds chats, folders, files and About me. */
class SearchUiTest {
    @get:Rule val rule = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application

    @Before fun clean() = runBlocking {
        val db = AppDb.get(app)
        db.dao().let { d -> d.clearMessages(); d.clearConversations(); d.clearMemories() }
        db.documents().clear()
        FolderDesk.dao(ctx).clear()
        Prefs.get(ctx).update { it.copy(chatSeen = emptyMap(), chatUsed = emptyMap()) }
    }

    @After fun tidy() = runBlocking {
        val db = AppDb.get(app)
        db.dao().let { d -> d.clearMessages(); d.clearConversations(); d.clearMemories() }
        db.documents().clear()
        FolderDesk.dao(ctx).clear()
    }

    @Test fun oneBoxFindsAMemoryAndAChat() { runBlocking {
        val dao = AppDb.get(app).dao()
        dao.upsert(Conversation("c1", "Boiler service quote", 1, 2_000L))
        dao.insert(Memory(text = "The boiler service is each autumn", source = "learned", createdAt = 1_000L))
        lateinit var chat: ChatVm
        inst.runOnMainSync { chat = ChatVm(app, SavedStateHandle()).withPage() }
        rule.setContent {
            CabooseTheme("light") { ChatsScreen(chat, markedId = null, onOpenChat = {}, onOpenTemporary = {}, onNewChat = {}, onDocument = {}) }
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Boiler service quote").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("About me").assertExists()
        rule.onNodeWithText("Files").assertExists()
        rule.onNodeWithContentDescription("Search chats, folders, files and About me").performTextInput("boiler")
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Chats · 1", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("About me · 1", ignoreCase = true).assertExists()
        rule.onNodeWithText("The boiler service is each autumn").assertExists()
        rule.onAllNodesWithText("Boiler service quote").assertCountEquals(1)
    } }
}
