package app.caboose.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.hasText
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.Catalog
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.FolderDesk
import app.caboose.net.RhModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class SettingsUiTest {
    @get:Rule val rule = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application

    @Before fun clean() = runBlocking {
        AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations(); d.clearServers() }
        FolderDesk.dao(ctx).clear()
        Catalog.forget(ModelServer.FIRST)
        val server = ModelServer(ModelServer.FIRST, "https://roundhouse.invalid", "Roundhouse")
        val models = listOf(RhModel("chat", "text", "Chat", alias = false, tools = true))
        Catalog.put(ModelServer.FIRST, SavedList(models = models, state = ListState.Full), keep = false)
        Prefs.get(ctx).update { it.copy(servers = listOf(server), autoMode = false).choose(ModelJob.Chat, "chat") }
    }

    @After fun tidy() = runBlocking {
        AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations(); d.clearServers() }
        FolderDesk.dao(ctx).clear()
        Catalog.forget(ModelServer.FIRST)
    }

    @Test fun connectionsIsReachedFromThePlusSheet(): Unit = runBlocking {
        AppDb.get(app).dao().upsert(Conversation("menu", "New chat", 1L, 2L))
        lateinit var vmApp: AppVm
        lateinit var vmChat: ChatVm
        val reached = java.util.concurrent.atomic.AtomicInteger(0)
        rule.runOnIdle {
            vmApp = AppVm(app).withPage()
            vmChat = ChatVm(app, SavedStateHandle()).withPage()
        }
        rule.setContent {
            CabooseTheme("light") { ChatScreen(vmChat, vmApp, onConnections = { reached.incrementAndGet() }, onLibrary = null, onTalk = {}) }
        }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Add").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Search, memory, mail and services").fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasText("Connections") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(3_000) { reached.get() == 1 }
        assertEquals(1, reached.get())
    }

    @Test fun noGearOutsideChats(): Unit = runBlocking {
        AppDb.get(app).dao().upsert(Conversation("menu", "Boiler service quote", 1L, 2L))
        lateinit var vmApp: AppVm
        lateinit var vmChat: ChatVm
        rule.runOnIdle {
            vmApp = AppVm(app).withPage()
            vmChat = ChatVm(app, SavedStateHandle()).withPage()
        }
        val screen = mutableStateOf("chats")
        rule.setContent {
            CabooseTheme("light") {
                key(screen.value) {
                    Column {
                        when (screen.value) {
                            "chats" -> ChatsScreen(vmChat, markedId = null, onOpenChat = {}, onOpenTemporary = {}, onNewChat = {}, onDocument = {})
                            "chat" -> ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {})
                            else -> TimetableScreen(vmApp, Win(411, 900, 1f), onSettings = {}, onOpenChat = {})
                        }
                    }
                }
            }
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("CHATS").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Settings").assertExists()
        rule.runOnIdle { screen.value = "chat" }
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription("More for this chat").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithContentDescription("Settings").assertCountEquals(0)
        rule.onNodeWithContentDescription("More for this chat").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Auto mode").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("Settings").assertCountEquals(0)
        rule.runOnIdle { screen.value = "timetable" }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("TIMETABLE").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithContentDescription("Settings").assertCountEquals(0)
    }
}
