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

/** A trip folder with a mail about another trip to the same town under Not sure about, with Start a folder for it. All data is invented. */
class TripSearchShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val folders = FolderDesk.dao(ctx)
    private var id = 0L

    /** The trip is from 23 to 30 December 2026 and is looked at before it. */
    @Before fun clean(): Unit = runBlocking { folders.clear(); FolderDesk.start.value = null; app.caboose.agent.TripBuild.todayOverride = java.time.LocalDate.of(2026, 12, 20) }
    @After fun tidy(): Unit = runBlocking { folders.clear(); FolderDesk.start.value = null; app.caboose.agent.TripBuild.todayOverride = null }

    private fun seed() = runBlocking {
        Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")), onboarded = true) }
        app.caboose.agent.Catalog.put(ModelServer.FIRST, app.caboose.agent.SavedList(listOf(RhModel("auto", "text", "auto", alias = true, tools = true)), state = app.caboose.agent.ListState.Full), keep = false)
        val now = System.currentTimeMillis()
        // Marked as closed once, so that the trip stays open whatever day the test runs on.
        val data = TripData(listOf(TripStated("Selvhaven", "2026-12-23", "2026-12-30", TripStated.MINE)), from = "2026-12-23", to = "2026-12-30", closed = true)
        id = folders.insert(Folder(name = "Selvhaven trip December 2026", state = Folder.KEPT, kind = Folder.TRIP, trip = data.text, createdAt = now - 86_400_000L, checkedAt = now, said = Folder.NONE))
        folders.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = 1, sender = "stays@pension-lind.example", senderName = "Pension Lind", subject = "Your booking at Pension Lind, 23 to 30 Dec", at = now - 3 * 86_400_000L,
            text = "Booking number: PL-5521\nArrival: 23 December\nDeparture: 30 December\n", place = FolderMail.IN, readAt = now))
        folders.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = 2, sender = "stays@pension-lind.example", senderName = "Pension Lind", subject = "Your booking at Pension Lind, 4 to 8 May", at = now - 86_400_000L,
            text = "Booking number: PL-7730\nArrival: 4 May\nDeparture: 8 May\n", place = FolderMail.WAITS, why = FolderFit.OTHER + "Another trip to Selvhaven, 4 to 8 May 2027?"))
    }

    private fun shot(name: String) {
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun capture(theme: String, scale: Float, tag: String) {
        seed()
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { FolderPage(id) {} } }
        }
        page.waitUntil(5_000) { page.onAllNodesWithText("Start a folder for it", substring = true).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Start a folder for it").performScrollTo()
        shot("other-trip-$tag")
    }

    @Test fun lightNormal() = capture("light", 1f, "light-normal")
    @Test fun darkNormal() = capture("dark", 1f, "dark-normal")
    @Test fun lightLargest() = capture("light", 2f, "light-largest")
    @Test fun darkLargest() = capture("dark", 2f, "dark-largest")
}
