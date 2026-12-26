package app.caboose.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performSemanticsAction
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.actions.ActionBoard
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Pictures of chips in an answer: at rest, copied, a held code and a held address, light and dark, normal and largest text. */
class ChipsShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null

    @Before fun seed() = runBlocking { ChipSeed.seed(app) }
    @After fun tidy() = runBlocking { fontScale(1f); ChipSeed.clear(app) }

    private fun fontScale(value: Float) {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("settings put system font_scale $value")).use { it.readBytes() }
        val end = SystemClock.uptimeMillis() + 10_000
        while (kotlin.math.abs(ctx.resources.configuration.fontScale - value) > 0.05f) { check(SystemClock.uptimeMillis() < end) { "font_scale $value" }; SystemClock.sleep(40) }
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        // The screen is drawn a moment after the tree is ready; this waits for it to settle, bounded.
        runCatching { inst.uiAutomation.waitForIdle(500, 5_000) }
        val b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun sheet(open: Boolean) = page.waitUntil(5_000) { page.onAllNodesWithText("Select text").fetchSemanticsNodes().isNotEmpty() == open }

    /** The end of the chat runs on behind the message box, which would take the touch: the words are moved up to stand clear of it. */
    private fun above(n: SemanticsNodeInteraction, find: String) {
        val box = page.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot.top - 200f
        val y = n.fetchSemanticsNode().positionInRoot.y + ChipSeed.at(n, find).y
        if (y <= box) return
        val i = page.onAllNodes(hasScrollAction()).fetchSemanticsNodes().withIndex().maxBy { it.value.boundsInRoot.height }.index
        page.onAllNodes(hasScrollAction())[i].performSemanticsAction(SemanticsActions.ScrollBy) { by -> by(0f, y - box) }
        page.waitForIdle()
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        lateinit var vmApp: AppVm
        lateinit var vmChat: ChatVm
        page.runOnIdle { vmApp = AppVm(app).withPage(); vmChat = ChatVm(app, SavedStateHandle()).withPage() }
        // The phone's own text size, so that the sheet, a window of its own, grows with the words too.
        fontScale(scale)
        page.setContent { CabooseTheme(theme) { Box(Modifier.fillMaxSize()) { ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0)) } } }
        page.runOnIdle { vmChat.open(ChipSeed.CHAT) }
        page.waitUntil(10_000) { page.onAllNodesWithText("Your trip on Fri 8 Jan:").fetchSemanticsNodes().isNotEmpty() }
        ChipSeed.noteGone(inst)
        shot("android-chat-$tag")

        fun hold(find: String, name: String, select: Boolean = false) {
            val n = page.onNode(hasText(find, substring = true), useUnmergedTree = true)
            n.performScrollTo()
            above(n, find)
            n.performTouchInput { longClick(ChipSeed.at(n, find)) }
            sheet(true)
            shot("android-held-$name-$tag")
            if (select) { page.onNodeWithText("Select text").performClick(); page.waitForIdle(); shot("android-select-$name-$tag") }
            inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            sheet(false)
        }
        hold("IC 2417", "code", select = true)
        hold("Pier Street", "address")
        hold("7946", "phone")
        shot("android-chat-end-$tag")

        val train = page.onNode(hasText("IC 2417", substring = true), useUnmergedTree = true)
        train.performScrollTo(); above(train, "IC 2417")
        // The green lasts 1.5 seconds of the test's clock, which stands still while the phone shows its own note of the copy.
        page.mainClock.autoAdvance = false
        train.performTouchInput { click(ChipSeed.at(train, "IC 2417")) }
        page.mainClock.advanceTimeBy(200)
        val end = SystemClock.uptimeMillis() + 5_000
        while (!ChipSeed.systemNote(inst) && SystemClock.uptimeMillis() < end) SystemClock.sleep(50)
        shot("android-copied-$tag")
        page.mainClock.autoAdvance = true
    }

    @Test fun normalLight() = tour("light", 1f, "light-normal")
    @Test fun normalDark() = tour("dark", 1f, "dark-normal")
    @Test fun largestLight() = tour("light", 2f, "light-largest")
    @Test fun largestDark() = tour("dark", 2f, "dark-largest")
}
