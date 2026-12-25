package app.caboose.ui

import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.DoorBuild
import app.caboose.MainActivity
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The Did not run row after two same-sign trips: Ask another model on the card opens the model picker. */
class SlashGuardUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private var scenario: ActivityScenario<MainActivity>? = null

    @After fun tidy() {
        scenario?.close()
        inst.uiAutomation.executeShellCommand("settings put system font_scale 1.0").close()
    }

    private fun launch() {
        GatewayLink.forget(ModelServer.FIRST)
        Prefs.get(ctx).update { it.copy(theme = "light", onboarded = true) }
        val i = Intent().setClassName(ctx, DoorBuild.DOOR).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("seed_slash", "row").putExtra("seed_slash_theme", "light")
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

    @Test fun aTapOnAskAnotherModelOpensTheModelPicker() {
        launch()
        waitText("DID NOT RUN")
        waitText("Try again")
        rule.waitUntil(15_000) { GatewayLink.of(ModelServer.FIRST) == Link.Down || GatewayLink.of(ModelServer.FIRST) == Link.Ok }
        GatewayLink.set(ModelServer.FIRST, Link.Ok, "2 models")
        rule.waitForIdle()
        assertTrue("the card offers Ask another model", rule.onAllNodesWithText("Ask another model", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue("the row has no Go on", rule.onAllNodesWithText("Go on", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        rule.onAllNodes(hasText("Ask another model"), useUnmergedTree = true).onFirst().performClick()
        waitText("The same question goes to one other model, once.")
        waitText("small-9b")
        assertTrue("the picker is open", rule.onAllNodesWithText("The same question goes to one other model, once.", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }
}
