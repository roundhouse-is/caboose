package app.caboose.ui

import android.content.Intent
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.DoorBuild
import app.caboose.MainActivity
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import org.junit.After
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Pictures of the Did not run row after two same-sign trips: light and dark, normal and largest text. */
class SlashGuardShotsTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private var scenario: ActivityScenario<MainActivity>? = null

    @After fun tidy() {
        scenario?.close()
        shell("settings put system font_scale 1.0")
    }

    private fun shell(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes() }

    private fun fontScale(value: Float) {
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
        GatewayLink.forget(ModelServer.FIRST)
        Prefs.get(ctx).update { it.copy(theme = theme, onboarded = true) }
        val i = Intent().setClassName(ctx, DoorBuild.DOOR).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("seed_slash", "row").putExtra("seed_slash_theme", theme)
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

    private fun shot(name: String) {
        if (!shots) return
        rule.waitForIdle()
        runCatching { inst.uiAutomation.waitForIdle(1_000, 5_000) }
        rule.waitForIdle()
        val b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun capture(theme: String, scale: Float, tag: String) {
        launch(theme)
        if (scale != 1f) fontScale(scale)
        waitText("DID NOT RUN")
        waitText("Try again")
        waitText("Ask another model")
        rule.waitUntil(15_000) { GatewayLink.of(ModelServer.FIRST) == Link.Down || GatewayLink.of(ModelServer.FIRST) == Link.Ok }
        GatewayLink.set(ModelServer.FIRST, Link.Ok, "2 models")
        rule.waitForIdle()
        shot("android-did-not-run-$tag")
    }

    @Test fun lightNormal() = capture("light", 1f, "light-normal")
    @Test fun darkNormal() = capture("dark", 1f, "dark-normal")
    @Test fun lightLargest() = capture("light", 2f, "light-largest")
    @Test fun darkLargest() = capture("dark", 2f, "dark-largest")
}
