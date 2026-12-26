package app.caboose.ui

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.actions.ActionBoard
import app.caboose.browser.BrowserPrivateBuild
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Pages read for an answer join its one source line: no card, the line opens them first, a hold offers Open in browser and Copy link. Invented data. */
class ReadSourcesUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null

    private fun seed(theme: String) = runBlocking {
        val now = System.currentTimeMillis()
        AppDb.get(app).dao().let { d ->
            d.clearMessages(); d.clearConversations()
            d.upsert(Conversation(CHAT, BrowserPrivateBuild.TRAIN_TITLE, now - 60_000, now))
            d.insert(Message(conversationId = CHAT, role = "user", content = BrowserPrivateBuild.TRAIN_ASK, createdAt = now - 50_000))
            d.insert(Message(conversationId = CHAT, role = "assistant", content = BrowserPrivateBuild.TRAIN_ANSWER, createdAt = now - 40_000,
                toolJson = SavedSteps.encode(BrowserPrivateBuild.trainSteps())))
        }
        Prefs.get(app).update { it.copy(servers = emptyList(), jobs = emptyMap(), onboarded = true, theme = theme, connectedLine = false) }
    }

    @After fun tidy() = runBlocking { fontScale(1f); AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations() } }

    private fun fontScale(value: Float) {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("settings put system font_scale $value")).use { it.readBytes() }
        val end = SystemClock.uptimeMillis() + 10_000
        while (kotlin.math.abs(ctx.resources.configuration.fontScale - value) > 0.05f) { check(SystemClock.uptimeMillis() < end) { "font_scale $value" }; SystemClock.sleep(40) }
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        runCatching { inst.uiAutomation.waitForIdle(500, 5_000) }
        val b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun chat(theme: String) {
        seed(theme)
        lateinit var vmApp: AppVm
        lateinit var vmChat: ChatVm
        page.runOnIdle { vmApp = AppVm(app).withPage(); vmChat = ChatVm(app, SavedStateHandle()).withPage() }
        page.setContent { CabooseTheme(theme) { Box(Modifier.fillMaxSize()) { ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0)) } } }
        page.runOnIdle { vmChat.open(CHAT) }
        page.waitUntil(10_000) { page.onAllNodesWithText(LINE).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun count(text: String) = page.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size

    @Test fun readPagesJoinTheSourceLine() {
        chat("light")
        assertEquals("no read card", 0, count("READ A PAGE"))
        assertEquals("no word count", 0, count("1,240 words"))
        page.onNodeWithText(LINE).performScrollTo().performClick()
        page.onNodeWithText("READ FOR THIS ANSWER").performScrollTo().assertIsDisplayed()
        page.onNodeWithText("ALSO FOUND").performScrollTo().assertIsDisplayed()
        // A page that was read is listed once, under what was read, not again under what was found.
        assertEquals(1, count(TIMETABLE))
        page.onNodeWithText("Ashcombe station: platforms and step-free access").performScrollTo().assertIsDisplayed()
        val row = page.onNode(SemanticsMatcher("row of $TIMETABLE") { n ->
            SemanticsActions.OnLongClick in n.config && n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.any { it.text == TIMETABLE } == true
        }, useUnmergedTree = false)
        row.assert(SemanticsMatcher("has Copy link action") { n -> n.config.getOrNull(SemanticsActions.CustomActions)?.any { it.label == "Copy link" } == true })
        row.performTouchInput { longClick() }
        page.onNodeWithText("Open in browser").assertIsDisplayed()
        page.onNodeWithText("Copy link").assertIsDisplayed().performClick()
        page.waitUntil(5_000) { count("Copy link") == 0 }
    }

    private fun shots(scale: Float, theme: String, tag: String) {
        fontScale(scale)
        chat(theme)
        page.onNodeWithText(LINE).performScrollTo()
        shot("android-readsources-$tag-closed")
        page.onNodeWithText(LINE).performClick()
        page.onNodeWithText("READ FOR THIS ANSWER").performScrollTo()
        shot("android-readsources-$tag-open")
        page.onNodeWithText("Powered by Brave").performScrollTo()
        shot("android-readsources-$tag-open-end")
    }

    @Test fun shotsNormalLight() { if (!shots) return; shots(1f, "light", "normal-light") }
    @Test fun shotsLargestDark() { if (!shots) return; shots(2f, "dark", "largest-dark") }

    private companion object {
        const val CHAT = "read-sources"
        const val LINE = "Searched with Brave · 6 results · read 2 pages"
        const val TIMETABLE = "Line 4 timetable: Ashcombe to Lower Wenvale"
    }
}
