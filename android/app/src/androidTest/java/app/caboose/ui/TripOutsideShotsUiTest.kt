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
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.net.RhModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** A Dresden trip with days the person set and an older Hamburg to Munich train ticket under Not sure about. All data is invented. */
class TripOutsideShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val folders = FolderDesk.dao(ctx)
    private var id = 0L

    /** The trip is from 9 to 11 January 2027 and is looked at before it. */
    @Before fun clean(): Unit = runBlocking { folders.clear(); FolderDesk.start.value = null; app.caboose.agent.TripBuild.todayOverride = java.time.LocalDate.of(2026, 12, 28) }
    @After fun tidy(): Unit = runBlocking { folders.clear(); FolderDesk.start.value = null; app.caboose.agent.TripBuild.todayOverride = null }

    private fun seed(theme: String) = runBlocking {
        Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")), onboarded = true) }
        app.caboose.agent.Catalog.put(ModelServer.FIRST, app.caboose.agent.SavedList(listOf(RhModel("auto", "text", "auto", alias = true, tools = true)), state = app.caboose.agent.ListState.Full), keep = false)
        id = app.caboose.agent.TripBuild.apply(ctx, app.caboose.agent.TripBuild.OUTSIDE, theme)
    }

    private fun shot(name: String) {
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun has(s: String) = page.onAllNodesWithText(s, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun capture(theme: String, scale: Float, tag: String) {
        seed(theme)
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { FolderPage(id) {} } }
        }
        page.waitUntil(8_000) { has("Start a folder for it") }
        shot("trip-outside-android-$tag-page")
        val more = page.onAllNodesWithText("Show the days")
        if (more.fetchSemanticsNodes().isNotEmpty()) {
            more[0].performScrollTo().performClick()
            page.waitUntil(5_000) { has("Saturday 9 January") }
        }
        if (has("Saturday 9 January")) {
            page.onAllNodesWithText("Saturday 9 January")[0].performScrollTo()
            shot("trip-outside-android-$tag-days")
        }
        page.onNodeWithText("Start a folder for it").performScrollTo()
        shot("trip-outside-android-$tag-not-sure")
    }

    @Test fun lightNormal() = capture("light", 1f, "light-normal")
    @Test fun darkNormal() = capture("dark", 1f, "dark-normal")
    @Test fun lightLargest() = capture("light", 2f, "light-largest")
    @Test fun darkLargest() = capture("dark", 2f, "dark-largest")
}
