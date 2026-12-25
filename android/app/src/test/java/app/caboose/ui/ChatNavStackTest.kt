package app.caboose.ui

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.navigation.NavController
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.folders.FolderStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The Chat tab's back stack follows the shared cases in chat-nav.json, on a real NavController under Robolectric. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ChatNavStackTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var nav: NavController
    private val start = MutableStateFlow<FolderStart?>(null)
    private val doc = Json.parseToJsonElement(javaClass.getResource("/chat-nav.json")!!.readText()).jsonObject

    private fun host() {
        rule.setContent {
            CabooseTheme("light") {
                val n = rememberNavController()
                SideEffect { nav = n }
                LaunchedEffect(Unit) { ChatNav.holdStart(n, start) }
                CabooseNavHost(n, startDestination = ChatNav.CHATS) {
                    composable(ChatNav.CHATS) { Text("Chats") }
                    composable(ChatNav.CHAT) { Text("Chat") }
                    for (r in listOf("library", "timetable", "tools", "live", "settings", ChatNav.NEW_FOLDER)) composable(r) { Text(r) }
                    composable("folder/{id}?at={at}") { Text("Folder") }
                }
            }
        }
        rule.waitForIdle()
    }

    /** The stack in the words of the cases: a folder with its id. */
    @android.annotation.SuppressLint("RestrictedApi")
    private fun stack() = rule.runOnIdle {
        nav.currentBackStack.value.mapNotNull { e ->
            when (val r = e.destination.route) {
                null -> null
                ChatNav.CHATS -> "chats"
                ChatNav.CHAT -> "chat"
                "folder/{id}?at={at}" -> "folder:" + e.arguments?.getString("id")
                else -> r
            }
        }
    }

    private fun route(name: String) = if (name.startsWith("folder:")) "folder/${name.substringAfter(':')}?at=" else name

    @Test fun followsTheSharedCases() {
        host()
        for (c in doc["cases"]!!.jsonArray.map { it.jsonObject }) {
            val name = c["name"]!!.jsonPrimitive.content
            val from = c["from"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
            rule.runOnIdle { while (nav.popBackStack()) { }; nav.navigate(ChatNav.CHATS); from.forEach { nav.navigate(route(it)) } }
            rule.waitForIdle()
            for ((i, s) in c["steps"]!!.jsonArray.map { it.jsonObject }.withIndex()) {
                val step = s["do"]!!.jsonPrimitive.content
                val arg = step.substringAfter(':', "")
                var left = false
                rule.runOnIdle {
                    when (step.substringBefore(':')) {
                        "startChat" -> ChatNav.startChat(nav)
                        "goChat" -> ChatNav.goChat(nav)
                        "noticeChat" -> ChatNav.noticeChat(nav)
                        "openFolder" -> ChatNav.openFolder(nav, arg.toLong(), "")
                        "toChatList" -> ChatNav.toChatList(nav)
                        "toChatTab" -> ChatNav.toChatTab(nav)
                        "toTab" -> ChatNav.toTab(nav, arg)
                        "back" -> left = !nav.popBackStack()
                        else -> error("$name: no step $step")
                    }
                }
                rule.waitForIdle()
                val want = s["stack"]?.jsonArray?.map { it.jsonPrimitive.content }
                assertEquals("$name, step $i leaves", s["leaves"]?.jsonPrimitive?.boolean == true, left)
                if (want != null) assertEquals("$name, step $i: $step", want, stack())
            }
        }
    }

    private fun on(act: () -> Unit) { rule.runOnIdle(act); rule.waitForIdle() }

    @Test fun aDetourFromANewFolderComesBackToIt() {
        host(); val s = FolderStart(step = 2, about = "Flat deposit")
        on { start.value = s }
        on { nav.navigate("settings") }
        assertEquals(listOf("chats", ChatNav.NEW_FOLDER, "settings"), stack())
        on { nav.popBackStack() }
        assertEquals(listOf("chats", ChatNav.NEW_FOLDER), stack()); assertEquals(s, start.value)
        on { start.value = null }
        assertEquals("closed, its page goes too", listOf("chats"), stack())
        on { start.value = s }
        assertEquals("and it opens again", listOf("chats", ChatNav.NEW_FOLDER), stack())
    }

    @Test fun backFromANewFolderEndsIt() {
        host(); on { start.value = FolderStart() }; on { nav.popBackStack() }
        assertNull(start.value); assertEquals(listOf("chats"), stack())
    }

    /** A notice opens a chat, or a tab is tapped, while Settings lies over the new folder. */
    @Test fun goingElsewhereFromADetourEndsTheNewFolder() {
        host()
        for (elsewhere in listOf<() -> Unit>({ ChatNav.noticeChat(nav) }, { ChatNav.toChatList(nav) }, { ChatNav.toTab(nav, "timetable") })) {
            on { ChatNav.toChatList(nav); start.value = FolderStart(about = "Flat deposit") }
            on { nav.navigate("settings") }; on(elsewhere)
            assertNull(start.value); assertFalse(ChatNav.NEW_FOLDER in stack())
        }
    }

    /** The list of Tidy up lies over a page that stays on the way back, so it ends by the same steps without losing that page. */
    @Test fun theListOfTidyUpSurvivesALookAndEndsElsewhere() {
        host(); val held = TidyHeld()
        assertFalse(held.open())
        on { held.begin(); ChatNav.openFolder(nav, 5) }; on { nav.popBackStack() }
        assertTrue("back from a look", held.open()); assertFalse("a card in the same chat is not open", held.open("card"))
        for (elsewhere in listOf<() -> Unit>({ ChatNav.noticeChat(nav) }, { ChatNav.toChatList(nav) }, { ChatNav.toChatTab(nav) }, { ChatNav.toTab(nav, "timetable") })) {
            on { ChatNav.toChatList(nav); held.begin(); ChatNav.openFolder(nav, 5) }
            assertTrue(held.open()); on(elsewhere); assertFalse(held.open())
        }
        on { held.begin(); held.close() }; assertFalse(held.open())
    }

    @Test fun aFolderThatIsMadeWhileThePersonIsElsewhereEndsAfterwards() {
        host(); on { start.value = FolderStart(line = "Starting") }; on { ChatNav.noticeChat(nav) }
        assertEquals("Starting", start.value?.line)
        on { start.value = start.value?.copy(line = "", fault = "No connection.") }
        assertNull(start.value); assertEquals(listOf("chats", "chat"), stack())
    }

    @Test fun onlySettingsAServerAndANewFolderAreDetours() {
        for (r in listOf("settings", "settings/connections", "server/{id}", ChatNav.NEW_FOLDER)) assertTrue(r, ChatNav.detour(r))
        for (r in listOf(ChatNav.CHATS, ChatNav.CHAT, "library", "live", "timetable", "folder/{id}?at={at}")) assertFalse(r, ChatNav.detour(r))
    }
}
