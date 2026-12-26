package app.caboose.ui

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.actions.ActionBoard
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.data.ModelJob
import app.caboose.folders.Folder
import app.caboose.folders.FolderChats
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderTool
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Pictures of the chat, Chats, Recent chats and Chats after Live, light and dark, normal and largest text. */
class ChatNavShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val now = System.currentTimeMillis()

    @Before fun seed() = runBlocking {
        var c1Answer = 0L
        var liveAnswer = 0L
        AppDb.get(app).dao().let { d ->
            d.clearMessages(); d.clearConversations()
            d.upsert(Conversation("c1", "Boiler service quote", now, now - 10_000))
            d.upsert(Conversation("c2", "Train to Harrowmere on Friday", now, now - 20_000))
            d.upsert(Conversation("c3", "Tax letter from the city", now, now - 3 * 86_400_000L))
            d.upsert(Conversation("c4", "A gift for Mia", now, now - 4 * 86_400_000L))
            d.upsert(Conversation("c5", "Pasta for six", now, now - 5 * 86_400_000L))
            d.upsert(Conversation("c6", "Bike repair", now, now - 20 * 86_400_000L))
            d.upsert(Conversation("c7", "Old note", now, now - 30 * 86_400_000L))
            d.upsert(Conversation("live", "A later train to Harrowmere", now, now - 40 * 86_400_000L))
            d.insert(Message(conversationId = "c1", role = "user", content = "Is 240 € fair for a yearly boiler service?", createdAt = now))
            c1Answer = d.insert(Message(conversationId = "c1", role = "assistant", content = "For a gas boiler with a flue check, quotes in your area mostly run from 180 to 260 €. Yours is inside that, near the top.", createdAt = now + 1000))
            d.insert(Message(conversationId = "c2", role = "user", content = "Which trains get me to Harrowmere before noon?", createdAt = now))
            d.insert(Message(conversationId = "c2", role = "assistant", content = "Three run before noon: 07:42, 08:42 and 09:42.", createdAt = now + 1000))
            d.insert(Message(conversationId = "c3", role = "user", content = "What does the letter want?", createdAt = now))
            d.insert(Message(conversationId = "live", role = "user", content = "Is there a later train to Harrowmere?", createdAt = now))
            liveAnswer = d.insert(Message(conversationId = "live", role = "assistant", content = "There is one at 14:05.", createdAt = now + 1000))
        }
        FolderDesk.dao(ctx).clear()
        val fid = FolderDesk.dao(ctx).insert(Folder(name = "Trip to Harrowmere", state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now))
        FolderChats.mark(ctx, "c2", FolderTool.card(Folder(id = fid, name = "Trip to Harrowmere", state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now)))
        Prefs.get(app).update { it.copy(servers = emptyList(), jobs = emptyMap(), theme = "system", connectedLine = false,
            chatSeen = mapOf("c1" to c1Answer, "live" to liveAnswer, "c3" to Long.MAX_VALUE),
            chatUsed = mapOf("c1" to now, "c2" to now - 1_000, "c3" to now - 3 * 86_400_000L, "c4" to now - 4 * 86_400_000L, "c5" to now - 5 * 86_400_000L, "c6" to now - 20 * 86_400_000L, "c7" to now - 30 * 86_400_000L, "live" to now - 40 * 86_400_000L)) }
    }

    @After fun tidy() = runBlocking {
        AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations() }
        FolderDesk.dao(ctx).clear()
        Prefs.get(app).update { it.copy(chatSeen = emptyMap(), chatUsed = emptyMap()) }
    }

    private fun shot(name: String, full: Boolean = false) {
        if (!shots) return
        page.waitForIdle()
        val b = if (full) inst.uiAutomation.takeScreenshot() else page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        lateinit var vmApp: AppVm
        lateinit var vmChat: ChatVm
        page.runOnIdle {
            vmApp = AppVm(app).withPage()
            vmChat = ChatVm(app, SavedStateHandle()).withPage()
        }
        val screen = mutableStateOf("chat")
        val marked = mutableStateOf<String?>("c1")
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    key(screen.value) { when (screen.value) {
                        "chat" -> androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f)) { ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0)) }
                            NavBar("chat", live = true) { }
                        }
                        "chats" -> androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f)) { ChatsScreen(vmChat, markedId = null, onOpenChat = {}, onOpenTemporary = {}, onNewChat = {}, onDocument = {}) }
                            NavBar("chat", live = true) { }
                        }
                        "sheet" -> Box(Modifier.fillMaxSize()) {
                            androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
                                Box(Modifier.weight(1f)) { ChatsScreen(vmChat, markedId = null, onOpenChat = {}, onOpenTemporary = {}, onNewChat = {}, onDocument = {}) }
                                NavBar("chat", live = true) { }
                            }
                            RecentChatsSheet(currentId = "c1", onDismiss = {}, onOpenChat = {}, onSearch = {}, onAll = {})
                        }
                        "live" -> androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f)) { ChatsScreen(vmChat, markedId = marked.value, onOpenChat = {}, onOpenTemporary = {}, onNewChat = {}, onDocument = {}) }
                            NavBar("chat", live = true) { }
                        }
                    } }
                }
            }
        }
        page.runOnIdle { vmChat.open("c1") }
        page.waitUntil(5_000) { page.onAllNodesWithText("Boiler service quote").fetchSemanticsNodes().isNotEmpty() }
        shot("chat-$tag-chat")
        page.runOnIdle { screen.value = "chats" }
        page.waitUntil(5_000) { page.onAllNodesWithText("CHATS").fetchSemanticsNodes().isNotEmpty() }
        shot("chats-$tag-chats")
        page.runOnIdle { screen.value = "sheet" }
        page.waitForIdle()
        shot("chats-$tag-recent", full = true)
        // Chats after Live: its saved talk is on top and marked.
        runBlocking { AppDb.get(app).dao().conversation("live")?.let { c -> AppDb.get(app).dao().upsert(c.copy(updatedAt = now + 60_000)) } }
        page.runOnIdle { marked.value = "live"; screen.value = "live" }
        page.waitUntil(5_000) { page.onAllNodesWithText("CHATS").fetchSemanticsNodes().isNotEmpty() }
        page.waitForIdle()
        shot("chats-$tag-after-live")
    }

    @Test fun lightNormal() = tour("light", 1f, "light-normal")
    @Test fun darkNormal() = tour("dark", 1f, "dark-normal")
    @Test fun lightLargest() = tour("light", 2f, "light-largest")
    @Test fun darkLargest() = tour("dark", 2f, "dark-largest")
}
