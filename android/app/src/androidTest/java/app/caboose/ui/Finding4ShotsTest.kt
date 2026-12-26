package app.caboose.ui

import android.graphics.Bitmap
import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.actions.ActionBoard
import app.caboose.agent.Catalog
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.FolderDesk
import app.caboose.net.RhModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Pictures of the Chats bar and a chat at the largest text, light and dark. */
class Finding4ShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null

    @Before fun seed() { runBlocking {
        AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations(); d.clearServers() }
        FolderDesk.dao(ctx).clear()
        Catalog.forget(ModelServer.FIRST)
        val server = ModelServer(ModelServer.FIRST, "http://10.0.2.2:18099/", "Roundhouse")
        Catalog.put(ModelServer.FIRST, SavedList(models = listOf(RhModel("small-9b", "text", "Small 9b", alias = false, tools = true)), state = ListState.Full), keep = false)
        Prefs.get(app).update { it.copy(servers = listOf(server), theme = "system").choose(ModelJob.Chat, "small-9b") }
        GatewayLink.set(ModelServer.FIRST, Link.Ok, "1 model")
        val now = System.currentTimeMillis()
        AppDb.get(app).dao().upsert(Conversation("c1", "Ferry to Example Island and the Long Crossing", now, now))
        AppDb.get(app).dao().insert(Message(conversationId = "c1", role = "user", content = "When does the ferry leave?", createdAt = now))
        AppDb.get(app).dao().insert(Message(conversationId = "c1", role = "assistant", content = "At 9:15 and 16:40.", createdAt = now + 1000, model = "small-9b"))
    } }

    @After fun tidy() { runBlocking {
        AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations(); d.clearServers() }
        FolderDesk.dao(ctx).clear()
        Catalog.forget(ModelServer.FIRST)
    } }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        lateinit var vmApp: AppVm
        lateinit var vmChat: ChatVm
        page.runOnIdle { vmApp = AppVm(app).withPage(); vmChat = ChatVm(app, SavedStateHandle()).withPage() }
        val screen = mutableStateOf("chats")
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) {
                CabooseTheme(theme) {
                    key(screen.value) {
                        Box(Modifier.fillMaxSize()) {
                            androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
                                Box(Modifier.weight(1f)) {
                                    if (screen.value == "chats") ChatsScreen(vmChat, markedId = null, onOpenChat = {}, onOpenTemporary = {}, onNewChat = {}, onDocument = {})
                                    else ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0))
                                }
                                if (Chrome.tabsVisible(screen.value, big = scale > 1.3f)) NavBar("chats", live = true) {}
                            }
                        }
                    }
                }
            }
        }
        page.runOnIdle { GatewayLink.set(ModelServer.FIRST, Link.Ok, "1 model") }
        page.waitUntil(5_000) { page.onAllNodesWithText("CHATS").fetchSemanticsNodes().isNotEmpty() }
        shot("chats-$tag")
        page.runOnIdle { vmChat.open("c1"); screen.value = "chat" }
        page.waitUntil(5_000) { page.onAllNodesWithText("ferry leave", substring = true).fetchSemanticsNodes().isNotEmpty() }
        shot("chat-$tag")
        page.runOnIdle { GatewayLink.set(ModelServer.FIRST, Link.Down, "Cannot reach the server.") }
        page.waitUntil(5_000) { page.onAllNodesWithText("Try again").fetchSemanticsNodes().isNotEmpty() }
        shot("chat-offline-$tag")
        page.runOnIdle { GatewayLink.set(ModelServer.FIRST, Link.Ok, "1 model") }
        if (scale > 1.3f) {
            page.onNodeWithText("Menu").performClick()
            page.waitUntil(5_000) { page.onAllNodesWithText("New chat").fetchSemanticsNodes().isNotEmpty() }
            screen("chat-menu-$tag")
            page.runOnIdle { screen.value = "chats" }
            page.onNodeWithText("Menu").performClick()
            page.waitUntil(5_000) { page.onAllNodesWithText("Settings").fetchSemanticsNodes().isNotEmpty() }
            screen("chats-menu-$tag")
        }
    }

    /** A picture of the whole screen, popups included. */
    private fun screen(name: String) {
        if (!shots) return
        page.waitForIdle()
        val b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun lightNormal() = tour("light", 1f, "light-normal")
    @Test fun darkNormal() = tour("dark", 1f, "dark-normal")
    @Test fun lightLargest() = tour("light", 2f, "light-largest")
    @Test fun darkLargest() = tour("dark", 2f, "dark-largest")
}
