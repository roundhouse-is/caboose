package app.caboose.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.lifecycle.SavedStateHandle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.ToolStep
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.folders.FolderDesk
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class ChatsUiTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefs get() = Prefs.get(ctx)

    @Before fun clean() = runBlocking {
        AppDb.get(ctx).dao().clearMessages(); AppDb.get(ctx).dao().clearConversations()
        FolderDesk.dao(ctx).clear()
        prefs.update { it.copy(chatSeen = emptyMap(), chatUsed = emptyMap()) }
    }

    @After fun tidy() = runBlocking {
        AppDb.get(ctx).dao().clearMessages(); AppDb.get(ctx).dao().clearConversations()
        FolderDesk.dao(ctx).clear()
        prefs.update { it.copy(chatSeen = emptyMap(), chatUsed = emptyMap()) }
    }

    private fun seed(vararg chats: Conversation) = runBlocking {
        AppDb.get(ctx).dao().let { d -> chats.forEach { d.upsert(it) } }
    }

    @Test fun aRowShowsTheDotTheLampTheFolderAndTheMark() {
        var opened = 0
        rule.setContent {
            CabooseTheme("light") {
                Column {
                    ChatRow(Conversation("a", "Tax letter from the city", 1, 10), "10:42", folderName = "Boiler repair", unseen = true, marked = true, onOpen = { opened++ }, onPin = {}, onTrack = null, onDelete = {})
                    ChatRow(Conversation("b", "Train to Harrowmere", 1, 9), "", writing = true, onOpen = {}, onPin = {}, onTrack = null, onDelete = {})
                    TemporaryChatRow(writing = false, marked = true, onOpen = {})
                }
            }
        }
        rule.onNodeWithText("Answer ready").assertExists()
        rule.onNodeWithContentDescription("Answer ready").assertExists()
        rule.onNodeWithText("Boiler repair").assertExists()
        rule.onNodeWithText("Temporary chat").assertExists()
        rule.onNodeWithText("Not saved. Gone when you open another chat", substring = true).assertExists()
        rule.onNodeWithContentDescription("Temporary chat. Not saved. Gone when you open another chat.").assertExists()
        rule.onNodeWithText("Train to Harrowmere").assertExists()
        rule.onNodeWithText("Writing an answer").assertExists()
        rule.onNode(hasText("Tax letter from the city") and hasClickAction()).assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        rule.onNodeWithText("Tax letter from the city").performClick()
        assertEquals(1, opened)
    }

    @Test fun aRowShowsTheFirstLineOfTheLastAnswerAndSearchShowsTheMatchingLine() {
        seed(Conversation("c1", "What is a turntable?", 1, 1_700_000_000_000L))
        runBlocking {
            AppDb.get(ctx).dao().insert(Message(conversationId = "c1", role = "user", content = "How do engines work?", createdAt = 1_700_000_000_000L))
            AppDb.get(ctx).dao().insert(Message(conversationId = "c1", role = "assistant", content = "**Steam engines** turn heat into motion.\n\nThey were used in trains.",
                createdAt = 1_700_000_001_000L, toolJson = SavedSteps.encode(listOf(ToolStep(id = "1", name = "alarm_set", status = "done")))))
            prefs.update { it.copy(chatSeen = mapOf("c1" to Long.MAX_VALUE)) }
        }
        lateinit var chat: ChatVm
        InstrumentationRegistry.getInstrumentation().runOnMainSync { chat = ChatVm(ctx.applicationContext as Application, SavedStateHandle()).withPage() }
        rule.setContent { CabooseTheme("light") { ChatsScreen(chat, markedId = null, onOpenChat = {}, onOpenTemporary = {}, onNewChat = {}, onDocument = {}) } }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("What is a turntable?").fetchSemanticsNodes().isNotEmpty() }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Steam engines turn heat into motion.", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("Set an alarm", substring = true).assertCountEquals(0)
        rule.onNodeWithContentDescription("Search chats, folders, files and About me").performTextInput("engines")
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Steam engines turn heat into motion.", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Steam engines turn heat into motion.", substring = true).assertExists()
    }

    @Test fun theRowJustLeftIsMarkedAndTakesFocus() {
        seed(Conversation("c1", "Boiler service quote", 1, 20), Conversation("c2", "Train to Harrowmere on Friday", 1, 10))
        lateinit var chat: ChatVm
        InstrumentationRegistry.getInstrumentation().runOnMainSync { chat = ChatVm(ctx.applicationContext as Application, SavedStateHandle()).withPage() }
        rule.setContent { CabooseTheme("light") { ChatsScreen(chat, markedId = "c1", onOpenChat = {}, onOpenTemporary = {}, onNewChat = {}, onDocument = {}) } }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Boiler service quote").fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        val row = rule.onNode(hasText("Boiler service quote") and hasClickAction())
        row.assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        row.assertIsFocused()
    }

    @Test fun theChatTabOpensRecentChatsByDragLongPressAndAccessibilityAction() {
        var opened = 0
        rule.setContent { CabooseTheme("light") { NavBar("chat", live = false, onRecent = { opened++ }) { } } }
        val chat = rule.onNodeWithContentDescription("Chats")

        // A short drag does not open it; a drag of 32 dp or more does.
        chat.performTouchInput {
            val d = Offset(centerX, centerY)
            down(d); moveTo(d + Offset(0f, -20f), 100); up()
        }
        rule.waitForIdle(); assertEquals(0, opened)
        chat.performTouchInput { swipeUp(durationMillis = 150) }
        rule.waitForIdle(); assertEquals(1, opened)

        chat.performTouchInput { longClick() }
        rule.waitForIdle(); assertEquals(2, opened)

        val action = rule.onNodeWithContentDescription("Chats").fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty().single()
        assertEquals("Recent chats", action.label)
        rule.runOnIdle { action.action() }
        assertEquals(3, opened)

        // Another tab does not have the gesture.
        rule.onNodeWithContentDescription("Timetable").performTouchInput { swipeUp(durationMillis = 150) }
        rule.waitForIdle(); assertEquals(3, opened)
    }

    @Test fun draggingUpFromTheChatTabOpensRecentChats() {
        var opened = 0
        rule.setContent { CabooseTheme("light") { NavBar("chats", live = false, onRecent = { opened++ }) { } } }
        rule.onNodeWithContentDescription("Chats").performTouchInput { swipeUp(durationMillis = 150) }
        rule.waitForIdle(); assertEquals(1, opened)
    }

    @Test fun theRecentChatsSheetFollowsTheTextSizeWithoutTruncating() {
        val now = 1_700_000_000_000L
        seed(Conversation("c1", "Train to Harrowmere on Friday morning", now, now + 1000L))
        val scale = mutableFloatStateOf(1f)
        rule.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale.floatValue)) {
                CabooseTheme("light") { RecentChatsSheet(currentId = "c1", onDismiss = {}, onOpenChat = {}, onSearch = {}, onAll = {}) }
            }
        }
        rule.waitForIdle()
        val title = rule.onNodeWithText("Train to Harrowmere on Friday morning")
        val before = title.fetchSemanticsNode().boundsInRoot.height
        rule.runOnIdle { scale.floatValue = 2f }
        rule.waitForIdle()
        val after = title.fetchSemanticsNode().boundsInRoot.height
        assertTrue("sheet title grows with the text size: $before -> $after", after > before * 1.5f)
        val layouts = mutableListOf<TextLayoutResult>()
        val got = title.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true
        assertTrue("sheet title is laid out without truncation", got && layouts.isNotEmpty() && !layouts.first().hasVisualOverflow)
    }

    @Test fun theRecentChatsSheetShowsSixAndThenSearchAndAll() {
        val now = 1_700_000_000_000L
        seed(*(1..8).map { Conversation("c$it", "Chat $it", now, now + it * 1000L) }.toTypedArray())
        var opened: String? = null; var searched = 0; var all = 0
        rule.setContent {
            CabooseTheme("light") { RecentChatsSheet(currentId = "c8", onDismiss = {}, onOpenChat = { opened = it }, onSearch = { searched++ }, onAll = { all++ }) }
        }
        rule.waitForIdle()
        rule.onNodeWithText("RECENT CHATS").assertExists()
        rule.onNodeWithText("Chat 8").assertExists(); rule.onAllNodesWithText("Chat 3").assertCountEquals(1)
        rule.onAllNodesWithText("Chat 2").assertCountEquals(0); rule.onAllNodesWithText("Chat 1").assertCountEquals(0)
        rule.onNodeWithText("Open now").assertExists()
        rule.onNodeWithText("Chat 8").performClick()
        assertEquals("c8", opened)
        rule.onNodeWithText("Search chats").performClick(); assertEquals(1, searched)
        rule.onNodeWithText("All chats").performClick(); assertEquals(1, all)
    }
}
