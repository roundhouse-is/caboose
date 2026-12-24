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
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.TripBuild
import app.caboose.folders.FolderDesk
import app.caboose.mail.MailHub
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate

/**
 * A trip with a rental whose mail named only the town: the Next card and the day say where to pick the car up, with the branch the company's
 * site gave, where that came from, its hours, and Directions beside Open the mail. The terms card is named for a rental. All data is invented.
 */
class TripRentalShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val folders = FolderDesk.dao(ctx)

    @Before fun clean(): Unit = runBlocking {
        folders.clear(); FolderDesk.start.value = null; FolderDesk.busy.value = emptyMap()
        MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
        TripBuild.todayOverride = LocalDate.parse("2026-12-26")
    }

    @After fun tidy(): Unit = runBlocking { folders.clear(); FolderDesk.start.value = null; FolderDesk.busy.value = emptyMap(); TripBuild.todayOverride = null }

    private fun shot(name: String) {
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun count(s: String) = page.onAllNodesWithText(s, substring = true).fetchSemanticsNodes().size

    private fun open(theme: String, scale: Float) {
        val id = runBlocking { TripBuild.apply(ctx, TripBuild.RENTAL, theme) }
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { FolderPage(id) {} } }
        }
        page.waitUntil(10_000) { count("Pick up the car at Kestrel Cars, 4\u00a0Harbour Road") > 0 }
    }

    private fun shots(tag: String) {
        page.onAllNodesWithText("What to bring and the rules", substring = true, ignoreCase = true).onFirst().performScrollTo()
        shot("android-rental-$tag-terms")
        page.onAllNodesWithText("Directions").onFirst().performScrollTo()
        shot("android-rental-$tag-next")
        page.onAllNodesWithText("Directions").onLast().performScrollTo()
        shot("android-rental-$tag-days")
    }

    @Test fun rentalLightNormal() {
        open("light", 1f)
        // The card says it in lines of their own, the day in one.
        for (line in listOf("Pick up the car", "Kestrel Cars", "4 Harbour Road, 7410 Brightwater")) assertTrue("Next says $line", page.onAllNodesWithText(line).fetchSemanticsNodes().isNotEmpty())
        assertTrue("the day says where", count("Pick up the car at Kestrel Cars, 4\u00a0Harbour Road") > 0)
        assertTrue(count("Opening hours: Mon-Sat 08:00-18:00") > 0)
        assertTrue(count("Address found on kestrelcars.example on 21 December, not in the mail. Check before you go.") > 0)
        assertTrue(count("From Kestrel Cars' mail of 21 December.") > 0)
        assertEquals(0, count("Pick up:")); assertEquals(0, count("Infos's")); assertEquals(0, count("What your ticket allows"))
        assertTrue("Directions on the Next card and on the row", count("Directions") >= 2)
        assertTrue(count("Open the mail") > 0)
        assertEquals("a rental offers no Map or Call beside Directions", 0, count("Map") + count("Call"))
        shots("light-normal")
    }

    @Test fun rentalDarkLargest() { open("dark", 2f); shots("dark-largest") }
}
