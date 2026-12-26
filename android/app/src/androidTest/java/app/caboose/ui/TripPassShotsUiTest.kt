package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.FolderDesk
import app.caboose.mail.MailHub
import app.caboose.net.RhModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * Screenshots of a trip folder made from two screenshots of boarding passes: the terminal without its word twice, and a flight whose day
 * the paper does not name, which says so and offers no This is right. All data is invented.
 */
class TripPassShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val folders = FolderDesk.dao(ctx)
    private var id = 0L

    @Before fun clean(): Unit = runBlocking {
        folders.clear(); FolderDesk.start.value = null; FolderDesk.busy.value = emptyMap()
        MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
        // The trip is from 21 to 27 December 2026 and is looked at before it.
        app.caboose.agent.TripBuild.todayOverride = java.time.LocalDate.of(2026, 12, 19)
    }

    @After fun tidy(): Unit = runBlocking { folders.clear(); FolderDesk.start.value = null; FolderDesk.busy.value = emptyMap(); app.caboose.agent.TripBuild.todayOverride = null }

    private fun shot(name: String) {
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun count(s: String) = page.onAllNodesWithText(s, substring = true).fetchSemanticsNodes().size

    private fun capture(theme: String, scale: Float, tag: String) {
        runBlocking {
            Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")), onboarded = true) }
            app.caboose.agent.Catalog.put(ModelServer.FIRST, app.caboose.agent.SavedList(listOf(RhModel("auto", "text", "auto", alias = true, tools = true)), state = app.caboose.agent.ListState.Full), keep = false)
        }
        id = app.caboose.agent.TripBuild.apply(ctx, app.caboose.agent.TripBuild.PASS, theme)
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { FolderPage(id) {} } }
        }
        page.waitUntil(8_000) { count("Tindvik trip") > 0 }
        shot("android-pass-$tag-top")
        page.waitUntil(8_000) { count("terminal 1") > 0 }
        assertEquals(0, count("terminal Terminal"))
        page.onAllNodesWithText("terminal 1", substring = true).onFirst().performScrollTo()
        shot("android-pass-$tag-terminal")
        page.waitUntil(8_000) { count("The paper does not name this day.") > 0 }
        assertEquals(0, count("in the mail"))
        assertEquals(0, count("Paper of"))
        assertTrue(count("Paper added") > 0)
        assertEquals(0, page.onAllNodesWithText("This is right").fetchSemanticsNodes().size)
        page.onAllNodesWithText("The paper does not name this day.").onFirst().performScrollTo()
        shot("android-pass-$tag-doubt")
    }

    @Test fun passLightNormal() = capture("light", 1f, "light-normal")
    @Test fun passDarkNormal() = capture("dark", 1f, "dark-normal")
    @Test fun passLightLargest() = capture("light", 2f, "light-largest")
    @Test fun passDarkLargest() = capture("dark", 2f, "dark-largest")
}
