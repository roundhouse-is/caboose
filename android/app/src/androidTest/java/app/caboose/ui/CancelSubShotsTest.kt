package app.caboose.ui

import android.content.Intent
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.MainActivity
import app.caboose.browser.Browser
import app.caboose.data.Prefs
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Pictures of the browser panel from Write to cancel on a subscription: light and dark, normal and largest text. */
class CancelSubShotsTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private var scenario: ActivityScenario<MainActivity>? = null
    private var scale = 1f

    @After fun tidy() {
        scenario?.close()
        inst.runOnMainSync { Browser.hide() }
        shell("settings put system font_scale 1.0")
    }

    private fun shell(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes() }

    private fun fontScale(value: Float) {
        scale = value
        shell("settings put system font_scale $value")
        val end = SystemClock.uptimeMillis() + 20_000
        while (true) {
            var ready = false
            runCatching { scenario?.onActivity { a -> ready = a.hasWindowFocus() && a.window.decorView.isShown && kotlin.math.abs(a.resources.configuration.fontScale - value) < 0.05f } }
            if (ready) break
            check(SystemClock.uptimeMillis() < end) { "font_scale $value" }
            SystemClock.sleep(100)
        }
        rule.waitForIdle()
    }

    private fun launch(theme: String) {
        scenario?.close()
        Prefs.get(ctx).update { it.copy(theme = theme, onboarded = true) }
        val i = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("seed_bill", "subscriptions").putExtra("seed_bill_theme", theme)
        val s = ActivityScenario.launch<MainActivity>(i)
        scenario = s
        val end = SystemClock.uptimeMillis() + 20_000
        while (true) {
            var ready = false
            runCatching { s.onActivity { a -> ready = a.hasWindowFocus() && a.window.decorView.isShown } }
            if (ready) break
            check(SystemClock.uptimeMillis() < end) { "window focus" }
            SystemClock.sleep(40)
        }
    }

    private fun waitText(text: String) {
        rule.waitUntil(10_000) {
            rule.onAllNodes(hasText(text, substring = true) or hasContentDescription(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /** The message box stands over the foot of the page, where a tap is for the box. A person scrolls on until the row is clear of it. */
    private fun clearOfTheBox(text: String) {
        val said = hasText(text, substring = true) or hasContentDescription(text, substring = true)
        val row = rule.onAllNodes(said, useUnmergedTree = true).onFirst()
        val box = rule.onAllNodes(hasContentDescription("Message"), useUnmergedTree = true).onFirst().fetchSemanticsNode().boundsInWindow.top
        val under = row.fetchSemanticsNode().let { it.positionInWindow.y + it.size.height } - box
        if (under > 0) rule.onAllNodes(hasScrollAction() and hasAnyDescendant(said), useUnmergedTree = true).onLast().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, under) }
        rule.waitForIdle()
        assertTrue("the row stays under the message box", row.fetchSemanticsNode().let { it.positionInWindow.y + it.size.height } <= box + 1)
    }

    private fun tapText(text: String) {
        val node = rule.onAllNodes(hasText(text, substring = true) or hasContentDescription(text, substring = true), useUnmergedTree = true).onFirst()
        runCatching { node.performScrollTo() }
        node.performClick()
    }

    private fun shot(name: String) {
        if (!shots) return
        rule.waitForIdle()
        runCatching { inst.uiAutomation.waitForIdle(500, 5_000) }
        val b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun capture(theme: String, scale: Float, tag: String) {
        launch(theme)
        if (scale != 1f) fontScale(scale)
        waitText("Your bills")
        waitText(" more")
        clearOfTheBox(" more")
        tapText(" more")
        waitText("StreamBox")
        clearOfTheBox("StreamBox")
        tapText("StreamBox")
        waitText("Write to cancel")
        tapText("Write to cancel")
        waitText("Do what the page asks, then go back to the bill.")
        waitText("Back to the bill")
        assertTrue("the chat words are not shown", rule.onAllNodesWithText("in the chat", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertTrue("no chat return", rule.onAllNodesWithText("Back to the chat", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        shot("android-cancel-panel-$tag")
        tapText("Back to the bill")
        waitText("Write to cancel")
        assertFalse("the bill case stays", rule.onAllNodes(hasText("Write to cancel") or hasContentDescription("Write to cancel"), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun lightNormal() = capture("light", 1f, "light-normal")
    @Test fun darkNormal() = capture("dark", 1f, "dark-normal")
    @Test fun lightLargest() = capture("light", 2f, "light-largest")
    @Test fun darkLargest() = capture("dark", 2f, "dark-largest")
}
