package app.caboose.ui

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.navigation.NavController
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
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
    private val doc = Json.parseToJsonElement(javaClass.getResource("/chat-nav.json")!!.readText()).jsonObject

    private fun host() {
        rule.setContent {
            CabooseTheme("light") {
                val n = rememberNavController()
                SideEffect { nav = n }
                CabooseNavHost(n, startDestination = ChatNav.CHATS) {
                    composable(ChatNav.CHATS) { Text("Chats") }
                    composable(ChatNav.CHAT) { Text("Chat") }
                    for (r in listOf("library", "timetable", "tools", "live")) composable(r) { Text(r) }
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
}
