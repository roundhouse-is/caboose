package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.TripBuild
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.FolderDesk
import app.caboose.net.RhModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** Captures trip boarding pass screenshots (one pass, two passes, full-screen) in light/dark and normal/largest text. */
class BoardingPassShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val folders = FolderDesk.dao(ctx)
    private var id = 0L

    @Before fun clean(): Unit = runBlocking {
        folders.clear()
        FolderDesk.start.value = null
        TripBuild.todayOverride = LocalDate.of(2026, 12, 22)
        File(ctx.cacheDir, "boarding-codes").deleteRecursively()
    }

    @After fun tidy(): Unit = runBlocking {
        folders.clear()
        FolderDesk.start.value = null
        TripBuild.todayOverride = null
        File(ctx.cacheDir, "boarding-codes").deleteRecursively()
    }

    private fun seed(mode: String, theme: String) = runBlocking {
        Prefs.get(ctx).update {
            it.copy(
                servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")),
                onboarded = true,
                theme = theme,
            )
        }
        app.caboose.agent.Catalog.put(
            ModelServer.FIRST,
            app.caboose.agent.SavedList(listOf(RhModel("auto", "text", "auto", alias = true, tools = true)), state = app.caboose.agent.ListState.Full),
            keep = false,
        )
        TripBuild.todayOverride = LocalDate.of(2026, 12, 22)
        id = TripBuild.apply(ctx, mode, theme)
    }

    private fun shotsDir(): File = File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }

    private fun shotRoot(name: String) {
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        shotsDir().resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun shotWindow(name: String) {
        page.waitForIdle()
        val inst = InstrumentationRegistry.getInstrumentation()
        inst.waitForIdleSync()
        val latch = java.util.concurrent.CountDownLatch(1)
        inst.runOnMainSync {
            android.view.Choreographer.getInstance().postFrameCallback {
                android.view.Choreographer.getInstance().postFrameCallback { latch.countDown() }
            }
        }
        latch.await(2, java.util.concurrent.TimeUnit.SECONDS)
        val b = inst.uiAutomation.takeScreenshot()
            ?: page.onRoot().captureToImage().asAndroidBitmap()
        shotsDir().resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun hasText(s: String) = page.onAllNodesWithText(s, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun hasDesc(s: String, substring: Boolean = true) = page.onAllNodesWithContentDescription(s, substring = substring).fetchSemanticsNodes().isNotEmpty()

    private fun captureOneAndFull(theme: String, scale: Float, tag: String) {
        seed(TripBuild.BOARDING_ONE, theme)
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) {
                CabooseTheme(theme) { FolderPage(id) {} }
            }
        }
        page.waitUntil(15_000) { hasText("Flight NV 210") && hasDesc("The code to scan, opens full screen", substring = false) }
        shotRoot("boarding-android-one-$tag")

        page.onNodeWithText("Show boarding pass").performScrollTo().performClick()
        page.waitUntil(10_000) { hasText("Open paper") && hasDesc("The code to scan", substring = false) }
        shotWindow("boarding-android-full-$tag")
    }

    private fun captureTwo(theme: String, scale: Float, tag: String) {
        seed(TripBuild.BOARDING_TWO, theme)
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) {
                CabooseTheme(theme) { FolderPage(id) {} }
            }
        }
        // The pass of the next flight is on its card, and the ticket of the train on the ticket card.
        page.waitUntil(15_000) { hasText("Flight NV 210") && hasText("Ola Berg, seat 12A") && hasText("Train R 41") && hasText("Mia Berg, seat 42") && hasDesc("The code to scan, opens full screen", substring = false) }
        shotRoot("boarding-android-two-$tag")

        page.onNodeWithText("Show boarding pass").performScrollTo().performClick()
        page.waitUntil(10_000) { hasDesc("Pass 1 of 2") && hasDesc("The code to scan", substring = false) }
        page.onNodeWithContentDescription("Next pass").performClick()
        page.waitUntil(10_000) { hasDesc("Pass 2 of 2") && hasText("Train R 41") && hasText("Mia Berg, seat 42") && hasDesc("The code to scan", substring = false) }
        shotWindow("boarding-android-two-p2-$tag")
    }

    private fun captureCutout(theme: String, scale: Float, tag: String) {
        seed(TripBuild.BOARDING_CUTOUT, theme)
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) {
                CabooseTheme(theme) { FolderPage(id) {} }
            }
        }
        page.waitUntil(15_000) { hasText("Flight NV 210") && hasText("Open paper") && hasDesc("The code to scan, opens full screen", substring = false) }
        shotRoot("boarding-android-cutout-$tag")
    }

    @Test fun oneAndFullLightNormal() = captureOneAndFull("light", 1f, "light-normal")
    @Test fun oneAndFullDarkNormal() = captureOneAndFull("dark", 1f, "dark-normal")
    @Test fun oneAndFullLightLargest() = captureOneAndFull("light", 2f, "light-largest")
    @Test fun oneAndFullDarkLargest() = captureOneAndFull("dark", 2f, "dark-largest")
    @Test fun cutoutLightNormal() = captureCutout("light", 1f, "light-normal")
    @Test fun cutoutDarkNormal() = captureCutout("dark", 1f, "dark-normal")
    @Test fun cutoutLightLargest() = captureCutout("light", 2f, "light-largest")
    @Test fun cutoutDarkLargest() = captureCutout("dark", 2f, "dark-largest")
    @Test fun twoLightNormal() = captureTwo("light", 1f, "light-normal")
    @Test fun twoDarkNormal() = captureTwo("dark", 1f, "dark-normal")
    @Test fun twoLightLargest() = captureTwo("light", 2f, "light-largest")
    @Test fun twoDarkLargest() = captureTwo("dark", 2f, "dark-largest")
}
