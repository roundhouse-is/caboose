package app.caboose.ui

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.Catalog
import app.caboose.agent.PictureBuild
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.folders.FolderDesk
import app.caboose.vision.Photo
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** Pictures of the look at a picture: a thing, an unsure picture with its menu, a picture that is a paper, and the add sheet line with and without a seeing model. */
class PictureShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null

    private val was = Prefs.get(ctx).value

    /** The model and the server of these pages are not for the classes that come after. */
    @After fun tidy() = runBlocking {
        setFontScale(1f)
        val id = Prefs.get(ctx).value.of(ModelJob.Chat).id
        Prefs.get(ctx).update { it.copy(servers = was.servers, jobs = was.jobs, theme = was.theme, onboarded = was.onboarded) }
        Catalog.forget(id); GatewayLink.forget(id)
        FolderDesk.openPaper.value = null
        FolderDesk.addPaper.value = null
    }

    private fun shell(cmd: String): String = ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes().toString(Charsets.UTF_8) }

    private fun setFontScale(value: Float) {
        shell("settings put system font_scale $value")
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) {
            if (abs(ctx.resources.configuration.fontScale - value) < 0.05f) return
            SystemClock.sleep(40)
        }
        error("Timed out waiting for font_scale $value")
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        runCatching { inst.uiAutomation.waitForIdle(500, 5_000) }
        page.waitForIdle()
        val b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        setFontScale(scale)
        inst.runOnMainSync { Photo.turned.size }
        val folder = mutableLongStateOf(0L)
        val tick = mutableIntStateOf(0)
        page.setContent {
            CabooseTheme(theme) {
                key(tick.intValue) {
                    if (folder.longValue > 0L) FolderPage(folder.longValue) {}
                }
            }
        }
        fun show(mode: String, wait: String, menu: String? = null) {
            val (id, paper) = PictureBuild.apply(ctx, mode, theme)
            FolderDesk.openPaper.value = paper.takeIf { it > 0L && (mode == "thing" || mode == "paper") }
            FolderDesk.addPaper.value = null
            page.runOnIdle { folder.longValue = id; tick.intValue++ }
            page.waitUntil(10_000) { page.onAllNodesWithText(wait, substring = true).fetchSemanticsNodes().isNotEmpty() }
            if (menu != null) {
                page.onAllNodesWithContentDescription(menu, substring = true, useUnmergedTree = true).onFirst().performClick()
                page.waitUntil(5_000) { page.onAllNodesWithText("Read it as a paper").fetchSemanticsNodes().isNotEmpty() }
            }
            shot("android-pictures-$mode-$tag")
        }
        show("thing", "A chair with a broken leg on a wooden table.")
        show("paper", "Dear customer,")
        show("unsure", "A blurry photo of a receipt or a label.", menu = "More for the paper")
    }

    private fun addShot(theme: String, scale: Float, tag: String, mode: String) {
        setFontScale(scale)
        val (id, _) = PictureBuild.apply(ctx, mode, theme)
        FolderDesk.openPaper.value = null
        FolderDesk.addPaper.value = id
        val folder = mutableLongStateOf(id)
        page.setContent {
            CabooseTheme(theme) { key(folder.longValue) { FolderPage(folder.longValue) {} } }
        }
        val line = PaperWords.addLineFor(mode == "add_see")
        page.waitUntil(10_000) { page.onAllNodesWithText("Add a photo or file").fetchSemanticsNodes().isNotEmpty() }
        page.waitUntil(10_000) { page.onAllNodesWithText(line).fetchSemanticsNodes().isNotEmpty() }
        shot("android-pictures-$mode-$tag")
    }

    private fun relook(theme: String, scale: Float, tag: String) {
        setFontScale(scale)
        val (id, _) = PictureBuild.apply(ctx, "relooked", theme)
        FolderDesk.openPaper.value = null
        FolderDesk.addPaper.value = null
        val folder = mutableLongStateOf(id)
        page.setContent {
            CabooseTheme(theme) { key(folder.longValue) { FolderPage(folder.longValue) {} } }
        }
        val line = "Some words on an older picture no longer count here."
        page.waitUntil(10_000) { page.onAllNodesWithText(line).fetchSemanticsNodes().isNotEmpty() }
        page.waitUntil(10_000) { page.onAllNodesWithText("Undo").fetchSemanticsNodes().isNotEmpty() }
        shot("android-pictures-relooked-$tag")
    }

    @Test fun lightNormal() = tour("light", 1f, "light-normal")
    @Test fun darkNormal() = tour("dark", 1f, "dark-normal")
    @Test fun lightLargest() = tour("light", 2f, "light-largest")
    @Test fun darkLargest() = tour("dark", 2f, "dark-largest")
    @Test fun relookLightNormal() = relook("light", 1f, "light-normal")
    @Test fun relookDarkNormal() = relook("dark", 1f, "dark-normal")
    @Test fun relookLightLargest() = relook("light", 2f, "light-largest")
    @Test fun relookDarkLargest() = relook("dark", 2f, "dark-largest")
    @Test fun addLightNormal() = addShot("light", 1f, "light-normal", "add")
    @Test fun addDarkNormal() = addShot("dark", 1f, "dark-normal", "add")
    @Test fun addLightLargest() = addShot("light", 2f, "light-largest", "add")
    @Test fun addDarkLargest() = addShot("dark", 2f, "dark-largest", "add")
    @Test fun addSeeLightNormal() = addShot("light", 1f, "light-normal", "add_see")
    @Test fun addSeeDarkNormal() = addShot("dark", 1f, "dark-normal", "add_see")
    @Test fun addSeeLightLargest() = addShot("light", 2f, "light-largest", "add_see")
    @Test fun addSeeDarkLargest() = addShot("dark", 2f, "dark-largest", "add_see")
}
