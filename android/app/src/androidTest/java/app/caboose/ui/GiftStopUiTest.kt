package app.caboose.ui

import android.content.Intent
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.DoorBuild
import app.caboose.MainActivity
import app.caboose.shop.GiftDesk
import app.caboose.shop.ShopGift
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** A gift row in Your turn: its menu stops the person for good with Undo, and Gift ideas opens a chat with the question. Invented data from `seed_shop`. */
class GiftStopUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private var scenario: ActivityScenario<MainActivity>? = null

    @After fun tidy() {
        scenario?.close()
        fontScale(1f)
        runBlocking { GiftDesk.dao(ctx).clearGifts() }
    }

    private fun shell(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes() }

    private fun fontScale(value: Float) {
        shell("settings put system font_scale $value")
        val end = SystemClock.uptimeMillis() + 10_000
        while (kotlin.math.abs(ctx.resources.configuration.fontScale - value) > 0.05f) { check(SystemClock.uptimeMillis() < end) { "font_scale $value" }; SystemClock.sleep(40) }
    }

    private fun launch(seed: String, theme: String = "light") {
        scenario?.close()
        // The seed sets the look too; set before the launch, so the first screen is not made again under the test.
        app.caboose.data.Prefs.get(ctx).update { it.copy(theme = theme, onboarded = true) }
        val i = Intent().setClassName(ctx, DoorBuild.DOOR).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("seed_shop", seed).putExtra("seed_shop_theme", theme)
        val s = ActivityScenario.launch<MainActivity>(i)
        scenario = s
        val end = SystemClock.uptimeMillis() + 10_000
        while (true) {
            var on = false
            runCatching { s.onActivity { a -> on = a.hasWindowFocus() && a.window.decorView.isShown } }
            if (on) break
            check(SystemClock.uptimeMillis() < end) { "window focus" }
            SystemClock.sleep(40)
        }
    }

    private fun waitText(text: String, substring: Boolean = true) =
        rule.waitUntil(10_000) { rule.onAllNodesWithText(text, substring = substring, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

    private fun shot(name: String) {
        if (!shots) return
        rule.waitForIdle()
        runCatching { inst.uiAutomation.waitForIdle(500, 5_000) }
        val b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** The gift is some days ahead, so its row is under Later, which opens with a tap. */
    private fun openLater() {
        waitText("Show all", substring = false)
        rule.onAllNodesWithText("Show all", useUnmergedTree = true).onFirst().performScrollTo().performClick()
        waitText("Show less", substring = false)
    }

    private fun openMenu() {
        openLater()
        waitText("A gift: Mia's birthday")
        rule.onAllNodesWithContentDescription("More for A gift: Mia's birthday", substring = true, useUnmergedTree = true).onFirst().performScrollTo().performClick()
        waitText("No gifts for Mia", substring = false)
    }

    @Test fun noGiftsForMiaFromTheRowMenuEndsTheRowForGood() {
        launch("gift_turn")
        openMenu()
        rule.onNodeWithText("No gifts for Mia", useUnmergedTree = true).performClick()
        waitText("No more gift reminders for Mia")
        rule.waitUntil(5_000) { rule.onAllNodesWithText("A gift: Mia's birthday", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
        val stops = runBlocking { GiftDesk.dao(ctx).allGiftsOnce().filter { it.state == ShopGift.STOP } }
        assertEquals(listOf("1:mia" to "Mia"), stops.map { it.eventKey to it.person })
    }

    @Test fun giftIdeasOpensAChatWithTheQuestion() {
        launch("gift_turn")
        openLater()
        waitText("A gift: Mia's birthday")
        rule.onAllNodesWithText("Gift ideas", useUnmergedTree = true).onFirst().performScrollTo().performClick()
        waitText("Gift ideas for ")
        assertTrue(rule.onAllNodesWithText("Gift ideas for ", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    private fun shotsAt(theme: String, scale: Float, size: String) {
        fontScale(scale)
        launch("gift_turn", theme)
        openMenu()
        shot("android-gift-menu-$theme-$size")
        launch("gift_stopped", theme)
        waitText("No reminders for", substring = false)
        rule.onAllNodesWithText("Remind me again", useUnmergedTree = true).onFirst().performScrollTo()
        shot("android-gift-stopped-$theme-$size")
    }

    @Test fun shotsLightNormal() { if (shots) shotsAt("light", 1f, "normal") }
    @Test fun shotsDarkLargest() { if (shots) shotsAt("dark", 2f, "largest") }
}
