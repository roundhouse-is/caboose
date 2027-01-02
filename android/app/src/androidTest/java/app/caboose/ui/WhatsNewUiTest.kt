package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.BuildConfig
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Memory
import app.caboose.data.Prefs
import app.caboose.folders.FolderDesk
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** The line on Chats after an update, the page it opens and the row under More. With `-e shots` it also takes pictures. */
class WhatsNewUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val prefs = Prefs.get(ctx)
    private val was = prefs.value
    private val line = "Caboose was updated. What's new"
    private val cross = "Close: Caboose was updated"
    private val now = System.currentTimeMillis()

    @Before fun seed() = runBlocking {
        clear()
        val d = AppDb.get(app).dao()
        d.upsert(Conversation("c1", "Boiler service quote", now, now))
        d.upsert(Conversation("c2", "Train to Harrowmere", now, now - 86_400_000L))
        d.insert(Memory(text = "The boiler service is each autumn", source = "learned", createdAt = now))
        had("0.17.0")
    }

    @After fun tidy() = runBlocking { clear(); prefs.update { it.copy(newsSeen = was.newsSeen) }; prefs.keep(ran); prefs.keepNewsWindow(window) }

    private val ran = prefs.ran
    private val window = prefs.newsWindow
    private fun had(version: String) { prefs.update { it.copy(newsSeen = version) }; prefs.keep(ran.copy(before = version)); prefs.clearNewsWindow() }

    private suspend fun clear() { AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations(); d.clearMemories() }; FolderDesk.dao(ctx).clear() }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val screen = mutableStateOf("chats")
    private var opened = 0

    private fun show(theme: String = "light", scale: Float = 1f) {
        lateinit var chat: ChatVm
        lateinit var vm: AppVm
        page.runOnIdle { chat = ChatVm(app, SavedStateHandle()).withPage(); vm = AppVm(app).withPage() }
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalConfiguration provides c, LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    Box(Modifier.fillMaxSize()) {
                        val cfg = LocalConfiguration.current
                        when (screen.value) {
                            "chats" -> ChatsScreen(chat, markedId = null, onOpenChat = {}, onOpenTemporary = {}, onNewChat = {}, onDocument = {}, onNews = { opened++; screen.value = "What's new" })
                            "sidebar" -> NavSidebar("chat", live = false, openId = "c1", onGo = {}, onPalette = {}, onNewChat = {}, onOpen = {}, onTrack = null, onDelete = {}, onNews = { opened++ })
                            else -> SettingsPanes(Win(cfg.screenWidthDp, cfg.screenHeightDp, scale), vm, start = screen.value, onBack = { screen.value = "chats" }, onServer = {})
                        }
                    }
                }
            }
        }
        page.waitUntil(5_000) { page.onAllNodesWithText("Boiler service quote").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun top(text: String) = page.onNodeWithText(text).fetchSemanticsNode().positionInRoot.y

    @Test fun theCrossEndsTheLineAndNothingMoves() {
        show()
        page.onNodeWithText(line).assertIsDisplayed()
        val at = top("About me") to top("Boiler service quote")
        page.onNodeWithContentDescription(cross).performClick()
        page.waitForIdle()
        page.onAllNodesWithText(line).assertCountEquals(0)
        assertEquals(at, top("About me") to top("Boiler service quote"))
        assertEquals(BuildConfig.VERSION_NAME, prefs.value.newsSeen)
        // The next time Chats is opened the room is gone too.
        page.runOnIdle { screen.value = "Look" }
        page.waitForIdle()
        page.runOnIdle { screen.value = "chats" }
        page.waitUntil(5_000) { page.onAllNodesWithText("About me").fetchSemanticsNodes().isNotEmpty() }
        assert(top("About me") < at.first)
        // The cross ends the line only: the page still says what was there before.
        page.runOnIdle { screen.value = "What's new" }
        page.waitUntil(5_000) { page.onAllNodesWithText("You had 0.17.0 before").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun theLineOpensThePageWithTheRuleOnce() {
        show()
        page.onNodeWithText(line).performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("You had 0.17.0 before").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("0.17.0").performScrollTo().assertIsDisplayed()
        page.onAllNodesWithText("Android:", substring = true).assertCountEquals(0)
        assertEquals(BuildConfig.VERSION_NAME, prefs.value.newsSeen)
        page.onNodeWithContentDescription("Back").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("About me").fetchSemanticsNodes().isNotEmpty() }
        page.onAllNodesWithText(line).assertCountEquals(0)
        page.runOnIdle { screen.value = "More" }
        page.waitUntil(5_000) { page.onAllNodesWithText("What's new").fetchSemanticsNodes().isNotEmpty() }
        page.onNode(hasText("What's new") and hasClickAction()).performScrollTo().performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("0.17.0").fetchSemanticsNodes().isNotEmpty() }
        page.onAllNodesWithText("You had 0.17.0 before").assertCountEquals(0)
    }

    @Test fun theSideListHasTheLineToo() {
        screen.value = "sidebar"
        show()
        val at = top("Boiler service quote")
        page.onNodeWithText(line).performClick()
        assertEquals(1, opened)
        page.onNodeWithContentDescription(cross).performClick()
        page.waitForIdle()
        page.onAllNodesWithText(line).assertCountEquals(0)
        assertEquals(at, top("Boiler service quote"))
    }

    @Test fun nothingIsSaidOnceItWasSeen() {
        prefs.update { it.copy(newsSeen = BuildConfig.VERSION_NAME) }
        show()
        page.onAllNodesWithText(line).assertCountEquals(0)
    }

    /** Pictures only. */
    private fun tour(theme: String, scale: Float, tag: String) {
        org.junit.Assume.assumeTrue(shots)
        show(theme, scale)
        shot("chats-$tag")
        page.onNodeWithText(line).performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("You had 0.17.0 before").fetchSemanticsNodes().isNotEmpty() }
        shot("page-$tag")
        page.onNodeWithText("You had 0.17.0 before").performScrollTo()
        shot("page-rule-$tag")
        page.onNodeWithText("Sending a file to another app works again.").performScrollTo()
        shot("page-end-$tag")
        page.runOnIdle { screen.value = "chats" }
        page.waitForIdle()
        page.runOnIdle { screen.value = "More" }
        page.waitUntil(5_000) { page.onAllNodesWithText("About").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("About").performScrollTo()
        shot("more-$tag")
        had("0.17.0")
        page.runOnIdle { screen.value = "chats" }
        page.waitUntil(5_000) { page.onAllNodesWithText(line).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithContentDescription(cross).performClick()
        shot("chats-closed-$tag")
    }

    @Test fun picturesLightNormal() = tour("light", 1f, "light-normal")
    @Test fun picturesDarkNormal() = tour("dark", 1f, "dark-normal")
    @Test fun picturesLightLargest() = tour("light", 2f, "light-largest")
    @Test fun picturesDarkLargest() = tour("dark", 2f, "dark-largest")
}
