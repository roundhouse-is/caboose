package app.caboose.ui

import android.content.Intent
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.DoorBuild
import app.caboose.MainActivity
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Food and rides in Your shopping: the quiet part opens the month list, and a meal's page. Invented data from `seed_shop`. */
class FoodRidesUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private var scenario: ActivityScenario<MainActivity>? = null
    private var scale = 1f

    @After fun tidy() {
        scenario?.close()
        fontScale(1f)
    }

    private fun shell(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes() }

    private fun fontScale(value: Float) {
        scale = value
        shell("settings put system font_scale $value")
        val end = SystemClock.uptimeMillis() + 10_000
        while (kotlin.math.abs(ctx.resources.configuration.fontScale - value) > 0.05f) { check(SystemClock.uptimeMillis() < end) { "font_scale $value" }; SystemClock.sleep(40) }
    }

    private fun launch(seed: String, theme: String = "light") {
        scenario?.close()
        app.caboose.data.Prefs.get(ctx).update { it.copy(theme = theme, onboarded = true) }
        val i = Intent().setClassName(ctx, DoorBuild.DOOR).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("seed_shop", seed).putExtra("seed_shop_theme", theme)
        val s = ActivityScenario.launch<MainActivity>(i)
        scenario = s
        val end = SystemClock.uptimeMillis() + 10_000
        while (true) {
            var on = false
            runCatching { s.onActivity { a -> on = a.hasWindowFocus() && a.window.decorView.isShown && kotlin.math.abs(a.resources.configuration.fontScale - scale) < 0.05f } }
            if (on) break
            check(SystemClock.uptimeMillis() < end) { "window focus" }
            SystemClock.sleep(40)
        }
    }

    private var awaited: Pair<String, Boolean>? = null

    private fun waitText(text: String, substring: Boolean = true) {
        awaited = text to substring
        rule.waitUntil(10_000) { rule.onAllNodesWithText(text, substring = substring, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tap(text: String) = rule.onAllNodesWithText(text, substring = true, useUnmergedTree = true).onFirst().performScrollTo().performClick()

    /** Scrolls the page that holds [text] to its end, so the shot shows the end even when the text already peeks in. */
    private fun scrollEnd(text: String) {
        awaited = text to true
        val pages = rule.onAllNodes(hasScrollAction() and hasAnyDescendant(hasText(text, substring = true)), useUnmergedTree = true)
        repeat(pages.fetchSemanticsNodes().size) { i -> pages[i].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) } }
        rule.onAllNodesWithText(text, substring = true, useUnmergedTree = true).onFirst().performScrollTo()
    }

    /** Scrolls the page so the row with [text] sits near its top. The trip page settles its own scroll when its plan loads, so this scrolls until the row stays in view. */
    private fun scrollUp(text: String) {
        awaited = text to true
        val pages = rule.onAllNodes(hasScrollAction() and hasAnyDescendant(hasText(text, substring = true)), useUnmergedTree = true)
        // Bounds in root are cut to what shows; the position is not, so a row below the fold still says how far down it is.
        val row = { rule.onAllNodesWithText(text, substring = true, useUnmergedTree = true).onFirst().fetchSemanticsNode().positionInRoot.let { androidx.compose.ui.geometry.Rect(it.x, it.y, it.x, it.y) } }
        val end = SystemClock.uptimeMillis() + 10_000
        while (true) {
            val last = pages.fetchSemanticsNodes().size - 1
            val page = pages[last].fetchSemanticsNode().boundsInRoot
            if (row().top in page.top..(page.top + page.height / 2)) {
                rule.waitForIdle()
                if (row().top in page.top..(page.top + page.height / 2)) return
            }
            check(SystemClock.uptimeMillis() < end) { "scroll to $text" }
            pages[last].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, row().top - page.top - 200f) }
            rule.waitForIdle()
        }
    }

    private fun shows(t: String, sub: Boolean) =
        rule.onAllNodesWithText(t, substring = sub, useUnmergedTree = true).fetchSemanticsNodes().any { it.boundsInRoot.height > 0f }

    private fun shot(name: String) {
        if (!shots) return
        // A late font or theme change can recreate the activity, which shows the chats until the seed opens its page again;
        // so the shot is kept only when the awaited text shows both before and after it is taken.
        val end = SystemClock.uptimeMillis() + 20_000
        while (true) {
            awaited?.let { (t, sub) -> waitText(t, sub) }
            rule.waitForIdle()
            runCatching { inst.uiAutomation.waitForIdle(500, 5_000) }
            val (t, sub) = awaited ?: ("" to true)
            val before = t.isEmpty() || shows(t, sub)
            val b = inst.uiAutomation.takeScreenshot()
            if (before && (t.isEmpty() || shows(t, sub))) {
                File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                return
            }
            check(SystemClock.uptimeMillis() < end) { "shot $name" }
        }
    }

    @Test fun theQuietPartOpensTheMonthAndAMeal() {
        launch("food")
        waitText("Order from Boltbox", substring = false)
        waitText("food deliveries")
        tap("food deliveries")
        waitText("Only amounts the mails state are counted.")
        tap("Pad Thai Box")
        waitText("Share for an expense claim", substring = false)
        assertTrue(rule.onAllNodesWithText("Track the parcel", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText("I have it", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    private fun shotsAt(theme: String, scale: Float, size: String) {
        fontScale(scale)
        launch("food", theme)
        waitText("Order from Boltbox", substring = false)
        shot("android-food-folder-$theme-$size")
        scrollEnd("food deliveries")
        shot("android-food-folder-end-$theme-$size")
        launch("food_list", theme)
        waitText("Only amounts the mails state are counted.")
        shot("android-food-list-$theme-$size")
        scrollEnd("November")
        shot("android-food-list-end-$theme-$size")
        launch("food_page", theme)
        waitText("Share for an expense claim", substring = false)
        shot("android-food-meal-$theme-$size")
        rule.onAllNodesWithContentDescription("More for this folder", useUnmergedTree = true).onFirst().performClick()
        waitText("This is a parcel", substring = false)
        shot("android-food-menu-$theme-$size")
        launch("ride_page", theme)
        waitText("Westpark Station")
        shot("android-food-ride-$theme-$size")
        launch("order_fixed", theme)
        waitText("You tapped I have it")
        shot("android-food-order-$theme-$size")
        launch("food_moved", theme)
        waitText("moved to Food and rides")
        shot("android-food-moved-$theme-$size")
        launch("food_trip", theme)
        waitText("Food and rides on this trip")
        scrollUp("Food and rides on this trip")
        shot("android-food-trip-$theme-$size")
    }

    @Test fun shotsLightNormal() { if (shots) shotsAt("light", 1f, "normal") }
    @Test fun shotsDarkLargest() { if (shots) shotsAt("dark", 2f, "largest") }
}
