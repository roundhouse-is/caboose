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

/** The Chat tab's routes: the list is the root, a chat is pushed over it, and back returns where it came from. */
class ChatNavTest {
    private fun dest(source: String) = if (source.startsWith("folder/")) "folder/{id}?at={at}" else source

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

    @Test fun anOrderOpenedFromAFolderGoesBackToThatFolderThenToWhereTheFolderCameFrom() {
        rule.runOnIdle { ChatNav.openFolder(nav, 1, "") }
        rule.waitForIdle()
        rule.runOnIdle { ChatNav.openFolder(nav, 2, "") }
        rule.waitForIdle()
        assertEquals(listOf(ChatNav.CHATS, "folder/{id}?at={at}", "folder/{id}?at={at}"), routes())
        assertEquals("2", rule.runOnIdle { nav.currentBackStackEntry?.arguments?.getString("id") })
        rule.runOnIdle { nav.popBackStack() }
        rule.waitForIdle()
        assertEquals("1", rule.runOnIdle { nav.currentBackStackEntry?.arguments?.getString("id") })
        rule.runOnIdle { nav.popBackStack() }
        rule.waitForIdle()
        assertEquals(listOf(ChatNav.CHATS), routes())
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

    @Test fun openingTheSameFolderTwiceStaysOneEntry() {
        rule.runOnIdle { ChatNav.openFolder(nav, 1, ""); ChatNav.openFolder(nav, 1, "x") }
        rule.waitForIdle()
        assertEquals(listOf(ChatNav.CHATS, "folder/{id}?at={at}"), routes())
    }

    @Test fun aChatFromLibraryTimetableOrFolderGoesBackWhereItCameFrom() {
        for (source in listOf("library", "timetable", "folder/1?at=")) {
            rule.runOnIdle {
                while (nav.popBackStack()) { }
                nav.navigate(ChatNav.CHATS)
                nav.navigate(source)
                ChatNav.goChat(nav)
            }
            rule.waitForIdle()
            val before = routes()
            assertEquals("from $source", listOf(ChatNav.CHATS, dest(source), ChatNav.CHAT), before)
            rule.runOnIdle { nav.popBackStack() }
            rule.waitForIdle()
            assertEquals("back from $source", listOf(ChatNav.CHATS, dest(source)), routes())
        }
    }

    @Test fun aNoticeWidgetOrShareBuildsChatsUnderTheChat() {
        for (source in listOf("library", "tools", "folder/1?at=")) {
            rule.runOnIdle {
                while (nav.popBackStack()) { }
                nav.navigate(ChatNav.CHATS)
                nav.navigate(source)
                ChatNav.noticeChat(nav)
            }
            rule.waitForIdle()
            assertEquals("notice over $source", listOf(ChatNav.CHATS, ChatNav.CHAT), routes())
        }
        // Even from a chat opened by a folder, a notice rebuilds the list under it.
        rule.runOnIdle {
            while (nav.popBackStack()) { }
            nav.navigate(ChatNav.CHATS)
            nav.navigate("folder/1?at=")
            nav.navigate(ChatNav.CHAT)
            ChatNav.noticeChat(nav)
        }
        rule.waitForIdle()
        assertEquals(listOf(ChatNav.CHATS, ChatNav.CHAT), routes())
    }

    @Test fun tappingChatInAChatGoesToTheListAndChatKeepsItsStateAcrossTabs() {
        rule.runOnIdle {
            ChatNav.startChat(nav)
            ChatNav.goChat(nav)
        }
        rule.waitForIdle()
        assertEquals(listOf(ChatNav.CHATS, ChatNav.CHAT), routes())
        rule.runOnIdle { ChatNav.toChatTab(nav) }
        rule.waitForIdle()
        assertEquals(listOf(ChatNav.CHATS), routes())

        rule.runOnIdle { ChatNav.startChat(nav); ChatNav.toTab(nav, "library") }
        rule.waitForIdle()
        assertEquals(listOf(ChatNav.CHATS, ChatNav.CHAT, "library"), routes())
        rule.runOnIdle { ChatNav.toChatTab(nav) }
        rule.waitForIdle()
        assertEquals("the Chat tab returns to the open chat", listOf(ChatNav.CHATS, ChatNav.CHAT), routes())
        rule.runOnIdle { ChatNav.toChatTab(nav) }
        rule.waitForIdle()
        assertEquals("a second tap on Chat goes to the list", listOf(ChatNav.CHATS), routes())

        rule.runOnIdle { ChatNav.toTab(nav, "tools") }
        rule.waitForIdle()
        assertEquals(listOf(ChatNav.CHATS, "tools"), routes())
        rule.runOnIdle { ChatNav.toChatTab(nav) }
        rule.waitForIdle()
        assertEquals(listOf(ChatNav.CHATS), routes())
    }

    @Test fun aTalkFromTheTabLandsOnChats() {
        rule.runOnIdle {
            ChatNav.startChat(nav)
            ChatNav.toTab(nav, "live")
            ChatNav.toChatList(nav)
        }
        rule.waitForIdle()
        assertEquals(listOf(ChatNav.CHATS), routes())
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
