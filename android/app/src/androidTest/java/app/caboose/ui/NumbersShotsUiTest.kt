package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.TripBuild
import app.caboose.data.Prefs
import app.caboose.folders.FolderDesk
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Numbers and people of an invented car hire trip: no case number from the terms, and one line for a paper read across its columns in place of Compare on its row. */
class NumbersShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext

    @Before fun clean() = runBlocking { FolderDesk.dao(ctx).clear() }

    @After fun tidy() = runBlocking {
        FolderDesk.dao(ctx).clear()
        Prefs.get(ctx).update { it.copy(servers = emptyList(), theme = "") }
    }

    private fun shot(name: String) {
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun has(s: String) = page.onAllNodes(hasText(s, substring = true, ignoreCase = true).or(hasContentDescription(s, substring = true, ignoreCase = true))).fetchSemanticsNodes().isNotEmpty()

    private fun numbers(theme: String, scale: Float, tag: String) {
        val id = runBlocking { TripBuild.apply(ctx, TripBuild.NUMBERS, theme) }
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { FolderPage(id) {} } }
        }
        page.waitUntil(10_000) { has("Numbers and people") }
        page.onAllNodes(hasText("Open the paper"))[0].performScrollTo()
        shot("numbers-android-$tag")
        page.onAllNodes(hasText("RA-77120"))[0].performScrollTo()
        shot("numbers-android-$tag-end")
        assertFalse(has("Case number"))
        assertFalse(has("This is right"))
        assertFalse(has("Compare"))
    }

    @Test fun lightNormal() = numbers("light", 1f, "light-normal")
    @Test fun darkLargest() = numbers("dark", 2f, "dark-largest")
}
