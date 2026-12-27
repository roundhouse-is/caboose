package app.caboose.ui

import android.app.UiAutomation
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.TripBuild
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderFiles
import app.caboose.net.RhModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalTime

/** The ticket of the next booking, from the stored folder to the open full screen, and its screenshots. All data and all codes are invented. */
class TicketDayUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val folders = FolderDesk.dao(ctx)
    private var id = 0L

    @Before fun clean() = reset()
    @After fun tidy() = reset()
    private fun reset(): Unit = runBlocking {
        folders.clear(); FolderDesk.start.value = null; TripBuild.todayOverride = null; TripBuild.timeOverride = null
        File(ctx.cacheDir, "boarding-codes").deleteRecursively()
    }

    private fun open(day: String, time: String, theme: String = "light", scale: Float = 1f, mode: String = TripBuild.TICKET_DAY, before: () -> Unit = {}) {
        runBlocking {
            Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")), onboarded = true, theme = theme) }
            app.caboose.agent.Catalog.put(ModelServer.FIRST, app.caboose.agent.SavedList(listOf(RhModel("auto", "text", "auto", alias = true, tools = true)), state = app.caboose.agent.ListState.Full), keep = false)
            TripBuild.todayOverride = LocalDate.parse(day); TripBuild.timeOverride = LocalTime.parse(time)
            id = TripBuild.apply(ctx, mode, theme)
        }
        before()
        page.setContent {
            val d = LocalDensity.current; val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { FolderPage(id) {} } }
        }
    }

    private fun has(s: String) = page.onAllNodesWithText(s, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun hasDesc(s: String, part: Boolean = false) = page.onAllNodesWithContentDescription(s, substring = part).fetchSemanticsNodes().isNotEmpty()
    private fun wait(what: () -> Boolean) = page.waitUntil(20_000) { what() }

    private val wayOut = "Show the ticket for the 13:14 train to Nordhafen Hbf"
    private val wayBack = "Show the ticket for the 11:03 train to Ammerfeld Hbf"
    /** As the page writes a date, with a no-break space. */
    private val other = nbsp("Way back, Sun 14 Feb")
    private val code = "The code to scan, opens full screen"
    private val step = "I have one: Get a ticket for the 18:09 train to Tindvik"

    @Test fun showTicketOpensTheFullScreenAtTheCodeOfTheTrain() {
        open("2027-02-09", "10:00")
        wait { hasDesc(wayOut) && has(other) }
        assertFalse("the ticket of the next train stands only on its card", has("Way out, today"))
        page.onNodeWithContentDescription(wayOut).performScrollTo().performClick()
        wait { hasDesc("The code to scan") }
        assertTrue(has("Way out, today") && has("Train ICE 9903 to Nordhafen Hbf") && has("Mara Beispiel, 2 people, coach 23, seats 51 and 53"))
        assertTrue(has("Also have ready") && has("Photo ID") && has("Order number 700100200300"))
        assertTrue(hasDesc("Pass 1 of 2"))
        page.onNodeWithContentDescription("Next pass").performClick()
        wait { hasDesc("Pass 2 of 2") && has("Train ICE 9598 to Ammerfeld Hbf") }
    }

    /** Nobody has to scroll at the inspector: the code with its white margin lies between the bars, also on the side. */
    @Test fun onItsSideTheFullScreenOpensWithTheWholeCode() = onItsSide(1f, "normal")
    @Test fun onItsSideAtTheLargestTextTheFullScreenOpensWithTheWholeCode() = onItsSide(2f, "largest")

    private fun onItsSide(scale: Float, tag: String) {
        val phone = InstrumentationRegistry.getInstrumentation().uiAutomation
        try {
            phone.setRotation(UiAutomation.ROTATION_FREEZE_90); page.waitForIdle()
            open("2027-02-09", "10:00", scale = scale)
            wait { hasDesc(wayOut) }
            page.onNodeWithContentDescription(wayOut).performScrollTo().performClick()
            wait { hasDesc("The code to scan") }
            shot("full-side-$tag")
            val code = page.onNodeWithContentDescription("The code to scan").getUnclippedBoundsInRoot()
            val top = page.onNodeWithContentDescription("Close").getUnclippedBoundsInRoot().bottom; val foot = page.onNodeWithText("Open paper").getUnclippedBoundsInRoot().top
            assertTrue("$code is no whole code", code.bottom - code.top >= 120.dp)
            assertTrue("$code is not between $top and $foot", code.top - 12.dp >= top && code.bottom + 12.dp <= foot)
        } finally {
            phone.setRotation(UiAutomation.ROTATION_FREEZE_0); phone.setRotation(UiAutomation.ROTATION_UNFREEZE)
        }
    }

    /** As the page does when **Show ticket** of the notice was tapped, twice, with the page open at the second time. */
    @Test fun showTicketOfTheNoticeOpensTheFullScreenEachTime() {
        fun tap() = runBlocking {
            val paper = folders.mailsOnce(id).first { it.title == "Ticket, way back" }.id
            FolderDesk.openTicket.value = id to "$paper:0:0"
        }
        open("2027-02-09", "10:00") { tap() }
        wait { hasDesc("Pass 2 of 2") && has("Way back, Sun 14 Feb".let(::nbsp)) }
        page.onNodeWithContentDescription("Close").performClick()
        wait { !hasDesc("The code to scan") && hasDesc(wayOut) }
        page.onNodeWithContentDescription(wayOut).performScrollTo().performClick()
        wait { hasDesc("Pass 1 of 2") }
        tap()
        wait { hasDesc("Pass 2 of 2") }
        assertEquals(null, FolderDesk.openTicket.value)
    }

    @Test fun onTheWayBackTheFullScreenOpensAtTheWayBack() {
        open("2027-02-14", "11:30")
        wait { hasDesc(wayBack) }
        page.onNodeWithContentDescription(wayBack).performScrollTo().performClick()
        wait { hasDesc("Pass 2 of 2") && has("Way back, today") }
    }

    @Test fun aTrainThatIsNotCoveredHasNoTicketAndIHaveOneIsUndone() {
        open("2027-02-09", "18:00")
        wait { hasDesc(step) && has("Way out, today") }
        assertFalse(hasDesc("Show the ticket", part = true))
        val line = "This ticket does not cover the 18:09 train to Tindvik."
        assertTrue(has(line))
        page.onNodeWithContentDescription(step).performScrollTo().performClick()
        wait { !hasDesc(step) && !has(line) }
        page.onAllNodesWithText("Undo").onFirst().performClick()
        wait { hasDesc(step) && has(line) }
    }

    @Test fun withoutItsFileTheCardKeepsTheButtonOfThePaper() {
        open("2027-02-09", "10:00") {
            // The codes are read and kept, and then the file goes.
            runBlocking {
                val files = folders.allFiles().filter { it.folderId == id }; val papers = folders.mailsOnce(id)
                assertEquals(2, app.caboose.folders.TravelCodeStore.forPapers(ctx, papers, files).values.sumOf { it.size })
                val out = papers.first { it.title == "Ticket, way out" }
                assertTrue(FolderFiles.file(ctx, files.first { it.id == out.file }).delete())
            }
        }
        // The code that was kept is still on the ticket card.
        wait { has("ICE 9903") && has("Way out, today") }
        assertFalse(hasDesc("Show the ticket", part = true))
        assertTrue(has("Open the paper"))
    }

    private fun shot(name: String) {
        page.waitForIdle()
        // What was drawn last is on the screen a few frames later. Window animations are off on the emulator that takes the pictures.
        val inst = InstrumentationRegistry.getInstrumentation(); val shown = java.util.concurrent.CountDownLatch(4)
        inst.runOnMainSync {
            val frames = android.view.Choreographer.getInstance()
            frames.postFrameCallback(object : android.view.Choreographer.FrameCallback {
                override fun doFrame(at: Long) { shown.countDown(); if (shown.count > 0) frames.postFrameCallback(this) }
            })
        }
        assertTrue(shown.await(5, java.util.concurrent.TimeUnit.SECONDS))
        val b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("ticket-day-android-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun before(theme: String, scale: Float, tag: String) {
        open("2027-02-09", "10:00", theme, scale)
        wait { hasDesc(wayOut) && hasDesc(code) }
        shot("before-$tag")
        page.onAllNodesWithText(other, substring = true).onFirst().performScrollTo()
        shot("other-ticket-$tag")
        page.onNodeWithContentDescription(step).performScrollTo()
        shot("have-one-$tag")
        page.onNodeWithContentDescription(wayOut).performScrollTo().performClick()
        wait { hasDesc("The code to scan") }
        shot("full-two-$tag")
        page.onAllNodesWithText("Also have ready").onFirst().performScrollTo()
        shot("full-ready-$tag")
    }

    private fun onTheWay(theme: String, scale: Float, tag: String) {
        open("2027-02-09", "15:00", theme, scale)
        wait { hasDesc(wayOut) && has("17:52") && hasDesc(code) }
        shot("on-the-way-$tag")
    }

    private fun notCovered(theme: String, scale: Float, tag: String) {
        open("2027-02-09", "18:00", theme, scale)
        val names = arrayOf("Open PDF", "On board", "Map")
        wait { has("Way out, today") && has("This ticket does not cover the 18:09") && names.all { has(it) } }
        evenButtons(*names)
        shot("not-covered-$tag")
    }

    /** Each word of the buttons of the card stands whole on one line, and the buttons beside each other are of one height. */
    private fun evenButtons(vararg names: String) {
        val all = names.map { page.onAllNodesWithText(it).onFirst().fetchSemanticsNode() }
        names.zip(all).forEach { (name, n) ->
            val told = mutableListOf<TextLayoutResult>()
            page.runOnUiThread { n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(told) }
            assertEquals("lines of $name", 1, told.first().lineCount)
        }
        all.groupBy { it.positionInRoot.y }.values.forEach { row -> assertEquals("heights of one row", 1, row.map { it.size.height }.distinct().size) }
    }

    private fun onePerson(theme: String, scale: Float, tag: String) {
        open("2026-12-22", "10:00", theme, scale, TripBuild.BOARDING_ONE)
        val pass = "Show the boarding pass for the 08:15 flight to Selvhaven"
        wait { hasDesc(pass) && hasDesc(code) }
        shot("pass-$tag")
        page.onNodeWithContentDescription(pass).performScrollTo().performClick()
        wait { hasDesc("The code to scan") }
        shot("full-one-$tag")
    }

    /** Only a boarding pass with the time of boarding: the card of the day, and the pass. */
    private fun flight(theme: String, scale: Float, tag: String) {
        open("2027-02-09", "07:00", theme, scale, TripBuild.FLIGHT_DAY)
        val pass = "Show the boarding pass for the flight to Lisbon, boarding 11:00"
        wait { has("Boarding 11:00") && hasDesc(pass) && hasDesc(code) }
        shot("flight-$tag")
        assertFalse("one paper has one button", has("Open the paper"))
        page.onAllNodesWithText("Open PDF").onFirst().performScrollTo()
        shot("flight-below-$tag")
        page.onNodeWithContentDescription(pass).performScrollTo().performClick()
        wait { hasDesc("The code to scan") }
        shot("full-flight-$tag")
    }
    /** The person wrote the departure: both times are on the card, and one before boarding asks to check. */
    private fun added(theme: String, scale: Float, tag: String) {
        open("2027-02-09", "07:00", theme, scale, TripBuild.FLIGHT_BOTH)
        wait { has("Leaves 11:30") && hasDesc(code) }
        assertFalse(has("Check the times"))
        shot("flight-both-$tag")
    }
    private fun clash(theme: String, scale: Float, tag: String) {
        open("2027-02-09", "07:00", theme, scale, TripBuild.FLIGHT_CLASH)
        wait { has("Boarding is at 11:00 and the flight leaves at 10:30. Check the times.") && hasDesc(code) }
        shot("flight-clash-$tag")
    }
    @Test fun addedLight() = added("light", 1f, "light-normal")
    @Test fun addedDarkLargest() = added("dark", 2f, "dark-largest")
    @Test fun clashLight() = clash("light", 1f, "light-normal")
    @Test fun clashDarkLargest() = clash("dark", 2f, "dark-largest")
    @Test fun flightLight() = flight("light", 1f, "light-normal")
    @Test fun flightDarkLargest() = flight("dark", 2f, "dark-largest")

    private fun webLink(theme: String, scale: Float, tag: String) {
        open("2027-02-09", "10:00", theme, scale, TripBuild.TICKET_DAY_LINK)
        wait { hasDesc(wayOut) && hasDesc(code) }
        page.onNodeWithContentDescription(wayOut).performScrollTo().performClick()
        wait { hasDesc("The code to scan") }
        page.onAllNodesWithText("This paper also has a web link code.").onFirst().performScrollTo()
        shot("full-link-$tag")
    }

    @Test fun webLinkLight() = webLink("light", 1f, "light-normal")
    @Test fun webLinkDark() = webLink("dark", 1f, "dark-normal")
    @Test fun webLinkLightLargest() = webLink("light", 2f, "light-largest")
    @Test fun webLinkDarkLargest() = webLink("dark", 2f, "dark-largest")
    @Test fun beforeLight() = before("light", 1f, "light-normal")
    @Test fun beforeDark() = before("dark", 1f, "dark-normal")
    @Test fun beforeLightLargest() = before("light", 2f, "light-largest")
    @Test fun beforeDarkLargest() = before("dark", 2f, "dark-largest")
    @Test fun onTheWayLight() = onTheWay("light", 1f, "light-normal")
    @Test fun onTheWayDark() = onTheWay("dark", 1f, "dark-normal")
    @Test fun onTheWayLightLargest() = onTheWay("light", 2f, "light-largest")
    @Test fun onTheWayDarkLargest() = onTheWay("dark", 2f, "dark-largest")
    @Test fun notCoveredLight() = notCovered("light", 1f, "light-normal")
    @Test fun notCoveredDark() = notCovered("dark", 1f, "dark-normal")
    @Test fun notCoveredLightLargest() = notCovered("light", 2f, "light-largest")
    @Test fun notCoveredDarkLargest() = notCovered("dark", 2f, "dark-largest")
    @Test fun onePersonLight() = onePerson("light", 1f, "light-normal")
    @Test fun onePersonDark() = onePerson("dark", 1f, "dark-normal")
    @Test fun onePersonLightLargest() = onePerson("light", 2f, "light-largest")
    @Test fun onePersonDarkLargest() = onePerson("dark", 2f, "dark-largest")
}
