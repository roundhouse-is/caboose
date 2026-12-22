package app.caboose.ui

import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** Tapping Open paper on the card opens the paper at once. */
class BoardingPassCardUiTest {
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

    private fun hasText(s: String) = page.onAllNodesWithText(s, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun openPaperOnCutOutCardOpensThePaper() {
        runBlocking {
            Prefs.get(ctx).update {
                it.copy(
                    servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")),
                    onboarded = true,
                    theme = "light",
                )
            }
            app.caboose.agent.Catalog.put(
                ModelServer.FIRST,
                app.caboose.agent.SavedList(listOf(RhModel("auto", "text", "auto", alias = true, tools = true)), state = app.caboose.agent.ListState.Full),
                keep = false,
            )
            TripBuild.todayOverride = LocalDate.of(2026, 12, 22)
            id = TripBuild.apply(ctx, TripBuild.BOARDING_CUTOUT, "light")
        }
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = 1f }
            CompositionLocalProvider(LocalDensity provides Density(d.density, 1f), LocalConfiguration provides c) {
                CabooseTheme("light") { FolderPage(id) {} }
            }
        }
        page.waitUntil(15_000) { hasText("Flight NV 210") && hasText("Open paper") }
        page.onNodeWithText("Open paper").performClick()
        page.waitUntil(10_000) { hasText("NV210-Ola.png") }
        assertTrue(hasText("Paper"))
    }
}
