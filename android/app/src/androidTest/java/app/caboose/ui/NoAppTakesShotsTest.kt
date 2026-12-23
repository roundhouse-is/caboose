package app.caboose.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.share.ShareFiles
import org.junit.After
import org.junit.Rule
import org.junit.Test
import java.io.File

/** The held chip of a phone on which no app takes a call: the line stands under the rows, light and dark, normal and largest text. */
class NoAppTakesShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null

    private class Bare(base: Context) : ContextWrapper(base) {
        override fun startActivity(intent: Intent) { throw ActivityNotFoundException("no app") }
    }

    @After fun tidy() = fontScale(1f)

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

    private fun tour(theme: String, scale: Float, tag: String) {
        fontScale(scale)
        val call = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", "0301234567", null))
        page.setContent {
            CabooseTheme(theme) {
                CompositionLocalProvider(LocalContext provides Bare(LocalContext.current)) {
                    ChipSheet(ChipState.Held("030 1234567", null), rememberChips(), look = { _, _ -> ChipKinds.Found(Chips.Kind.Phone, call) }, onClose = {})
                }
            }
        }
        page.waitUntil(5_000) { page.onAllNodesWithText("Call").fetchSemanticsNodes().isNotEmpty() }
        shot("android-noapp-before-$tag")
        page.onNodeWithText("Call").performClick()
        page.onNodeWithText(ShareFiles.NO_APP).assertExists()
        shot("android-noapp-$tag")
    }

    @Test fun normalLight() = tour("light", 1f, "light-normal")
    @Test fun largestLight() = tour("light", 2f, "light-largest")
    @Test fun largestDark() = tour("dark", 2f, "dark-largest")
}
