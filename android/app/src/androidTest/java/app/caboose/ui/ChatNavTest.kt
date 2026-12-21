package app.caboose.ui

import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavController
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The Chat tab on a screen: a chat over the list, and how fast back takes a page away. The stack rules are in ChatNavStackTest. */
class ChatNavTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var nav: NavController
    private lateinit var back: OnBackPressedDispatcher

    @Before fun setUp() {
        rule.setContent {
            CabooseTheme("light") {
                val navController = rememberNavController()
                val owner = LocalOnBackPressedDispatcherOwner.current
                SideEffect { nav = navController; back = owner!!.onBackPressedDispatcher }
                CabooseNavHost(navController, startDestination = ChatNav.CHATS) {
                    composable(ChatNav.CHATS) { Text("Chats") }
                    composable(ChatNav.CHAT) { Text("Chat") }
                    composable("library") { Text("Library") }
                    composable("timetable") { Text("Timetable") }
                    composable("tools") { Text("Tools") }
                    composable("folder/{id}?at={at}") { Text("Folder") }
                    composable("live") { Text("Live") }
                }
            }
        }
        rule.waitForIdle()
    }

    @android.annotation.SuppressLint("RestrictedApi")
    private fun routes() = rule.runOnIdle { nav.currentBackStack.value.mapNotNull { it.destination.route } }

    @Test fun startGivesChatsThenChatAndBackReturnsToChats() {
        assertEquals(listOf(ChatNav.CHATS), routes())
        rule.runOnIdle { ChatNav.startChat(nav) }
        rule.waitForIdle()
        assertEquals(listOf(ChatNav.CHATS, ChatNav.CHAT), routes())
        rule.runOnIdle { nav.popBackStack() }
        rule.waitForIdle()
        assertEquals(listOf(ChatNav.CHATS), routes())
        val left = rule.runOnIdle { nav.popBackStack() }
        assertFalse("back on the list leaves the app", left)
    }

    @Test fun backSettlesWithinAFadeNotTheDefaultSevenHundredMilliseconds() {
        rule.runOnIdle { ChatNav.openFolder(nav, 1, "") }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.runOnIdle { nav.popBackStack() }
        rule.mainClock.advanceTimeBy(ChatNav.FADE_MS + 100L)
        rule.onNodeWithText("Folder").assertDoesNotExist()
        rule.onNodeWithText("Chats").assertExists()
        rule.mainClock.autoAdvance = true
    }

    @Test fun aBackSwipeLetGoTakesTheFolderAwayAtOnce() {
        rule.runOnIdle { ChatNav.openFolder(nav, 1, "") }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread {
            back.dispatchOnBackStarted(BackEventCompat(1000f, 1300f, 0f, BackEventCompat.EDGE_RIGHT))
            back.dispatchOnBackProgressed(BackEventCompat(600f, 1300f, 0.5f, BackEventCompat.EDGE_RIGHT))
        }
        rule.mainClock.advanceTimeBy(100)
        rule.onNodeWithText("Folder").assertExists()
        rule.runOnUiThread { back.onBackPressed() }
        // Material lets an in-app back finish within about 300 ms of the release; the half not yet swiped takes less.
        rule.mainClock.advanceTimeBy(200)
        rule.onNodeWithText("Folder").assertDoesNotExist()
        rule.mainClock.autoAdvance = true
        assertEquals(listOf(ChatNav.CHATS), routes())
    }
}
