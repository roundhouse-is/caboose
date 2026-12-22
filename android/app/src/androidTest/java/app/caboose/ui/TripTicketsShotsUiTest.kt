package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.FolderDesk
import app.caboose.net.RhModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** The Ammerfeld to Tindvik trip with both invented tickets: Next, the two ticket cards and Not booked yet. */
class TripTicketsShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val folders = FolderDesk.dao(ctx)
    private var id = 0L

    @Before fun clean(): Unit = runBlocking { folders.clear(); FolderDesk.start.value = null }
    @After fun tidy(): Unit = runBlocking { folders.clear(); FolderDesk.start.value = null; app.caboose.agent.TripBuild.todayOverride = null }

    private fun shot(name: String, dialog: Boolean = false) {
        page.waitForIdle()
        val b = (if (dialog) page.onNode(isDialog()) else page.onRoot()).captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun has(s: String) = page.onAllNodesWithText(s, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()

    private fun capture(theme: String, scale: Float, tag: String) {
        runBlocking {
            Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")), onboarded = true) }
            app.caboose.agent.Catalog.put(ModelServer.FIRST, app.caboose.agent.SavedList(listOf(RhModel("auto", "text", "auto", alias = true, tools = true)), state = app.caboose.agent.ListState.Full), keep = false)
            id = app.caboose.agent.TripBuild.apply(ctx, app.caboose.agent.TripBuild.TICKETS, theme)
        }
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { FolderPage(id) {} } }
        }
        page.waitUntil(10_000) { has("Next:") && has("Train ICE 9903") }
        shot("trip-tickets-android-$tag-top")
        val nextCard = page.onAllNodesWithText("After that", substring = true)
        assertTrue("Next is on the page", nextCard.fetchSemanticsNodes().isNotEmpty())
        nextCard[0].performScrollTo()
        page.onRoot().performTouchInput { swipeUp(startY = bottom * 0.75f, endY = bottom * 0.55f, durationMillis = 200) }
        page.waitForIdle()
        shot("trip-tickets-android-$tag-next")
        val notBooked = page.onAllNodesWithText("Your ticket names 11:03", substring = true)
        if (notBooked.fetchSemanticsNodes().isNotEmpty()) {
            notBooked[0].performScrollTo()
            page.waitForIdle()
            shot("trip-tickets-android-$tag-not-booked")
        }
        val addIt = page.onAllNodesWithText("Add it")
        assertTrue("Add it is on the page", addIt.fetchSemanticsNodes().isNotEmpty())
        addIt[0].performScrollTo()
        page.waitForIdle()
        addIt[0].performClick()
        page.waitUntil(10_000) { page.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty() && has("Add the booking") }
        assertTrue("the booking form is filled with day, time and kind: day=${has("Sunday 14 February 2027")} time=${has("11:03")} kind=${has("Train")}",
            has("Sunday 14 February 2027") && has("11:03") && has("Train"))
        shot("trip-tickets-android-$tag-add", dialog = true)
        val cancel = page.onAllNodesWithText("Cancel")
        if (cancel.fetchSemanticsNodes().isNotEmpty()) { cancel[0].performClick(); page.waitUntil(10_000) { !has("Add the booking") } }
        val wayBack = page.onAllNodesWithText("WAY BACK", substring = true, ignoreCase = true)
        if (wayBack.fetchSemanticsNodes().isNotEmpty()) {
            wayBack[0].performScrollTo()
            page.waitForIdle()
            shot("trip-tickets-android-$tag-cards")
        }
        val uncovered = page.onAllNodesWithText("This ticket does not cover the 18:09", substring = true)
        assertTrue("the uncovered line is on the page", uncovered.fetchSemanticsNodes().isNotEmpty())
        uncovered[0].performScrollTo()
        page.waitForIdle()
        shot("trip-tickets-android-$tag-uncovered")
        val moreDays = page.onAllNodesWithText("Show the other", substring = true)
        if (moreDays.fetchSemanticsNodes().isNotEmpty()) {
            moreDays[0].performScrollTo()
            moreDays[0].performClick()
            page.waitForIdle()
        }
        val doubtful = page.onAllNodesWithText("Train RE97 to Kornmark Hbf", substring = true)
        assertTrue("the doubtful train is on the page", doubtful.fetchSemanticsNodes().isNotEmpty())
        doubtful[0].performScrollTo()
        page.waitForIdle()
        shot("trip-tickets-android-$tag-doubtful")
    }

    @Test fun lightNormal() = capture("light", 1f, "light-normal")
    @Test fun darkNormal() = capture("dark", 1f, "dark-normal")
    @Test fun lightLargest() = capture("light", 2f, "light-largest")
    @Test fun darkLargest() = capture("dark", 2f, "dark-largest")
}
