package app.caboose.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.TripBuild
import app.caboose.folders.*
import app.caboose.place.Located
import app.caboose.place.Spot as Point
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** A day of a trip that the person plans: adding a place, its row among the bookings, its page, its time and Undo. All data is invented. */
class TripStopShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext; private val dao = FolderDesk.dao(ctx)
    private val day = LocalDate.parse("2027-04-13"); private val lookup = LeaveDesk.lookup; private val service = LeaveDesk.service
    private var id = 0L; private var tag = ""
    private val spots = mapOf("4 Pier Road, Olsund" to Point(62.47, 6.15), "2 Quay Street, Kornmark" to Point(62.74, 7.16), "9 Cliff Road, Tarn" to Point(62.56, 6.0), "8 Mill Lane, Kornmark" to Point(62.742, 7.17), "Glass Museum, Kornmark" to Point(62.738, 7.15), "Kornmark" to Point(62.74, 7.16))

    @Before fun up() = runBlocking { clean(); LeaveDesk.service = { null }; LeaveDesk.lookup = { _, a -> spots[a]?.let { Located(it, "Europe/Oslo") } }; TripBuild.todayOverride = day }
    @After fun down() = runBlocking { clean(); LeaveDesk.service = service; LeaveDesk.lookup = lookup; TripBuild.todayOverride = null; TripBuild.timeOverride = null; shell("settings put system font_scale 1.0"); Unit }
    private suspend fun clean() { dao.clear(); FolderDesk.start.value = null; ctx.getSharedPreferences("leave", Context.MODE_PRIVATE).edit().clear().commit() }

    private fun entry(words: String, value: String, leg: Leg, at: Long) = FolderEntry(folderId = id, source = FolderEntry.ADDED, sourceId = 0, kind = Leg.KIND, words = words, value = value, quote = "", at = at, plan = leg.text)
    private fun seed(booked: Boolean = true) = runBlocking {
        val now = System.currentTimeMillis(); val data = TripData(listOf(TripStated("Kornmark", source = TripStated.LINE)), from = "2027-04-11", to = "2027-04-16", seen = listOf("Olsund", "Kornmark"), closed = true)
        id = dao.insert(Folder(name = "Coast trip", given = "Coast trip", state = Folder.KEPT, kind = Folder.TRIP, trip = data.text, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE))
        val z = "Europe/Oslo"
        if (booked) dao.insertEntries(listOf(
            entry("Fjord Rooms", "2027-04-11T15:00", Leg(type = Leg.STAY, name = "Fjord Rooms", from = Spot("Olsund", address = "4 Pier Road, Olsund", zone = z), end = "2027-04-13T10:30"), 1),
            entry("Rental car", "2027-04-11T12:00", Leg(type = Leg.CAR, name = "Nordic Wheels", from = Spot("Olsund", address = "4 Pier Road, Olsund", zone = z), to = Spot("Olsund", address = "4 Pier Road, Olsund", zone = z), end = "2027-04-16T12:00"), 2),
            entry("Hotel Brygga", "2027-04-13T15:00", Leg(type = Leg.STAY, name = "Hotel Brygga", from = Spot("Kornmark", address = "2 Quay Street, Kornmark", zone = z), end = "2027-04-16T11:00"), 3),
            entry("Table at Tangmoor", "2027-04-13T19:00", Leg(type = Leg.TABLE, name = "Tangmoor", from = Spot(address = "8 Mill Lane, Kornmark", zone = z)), 4),
        ))
    }

    private fun shot(name: String) {
        page.waitForIdle(); val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        // The window of a sheet and a scroll are on the screen a little after the page is at rest.
        ui.waitForIdle(500, 10_000); val b = ui.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("stops-android-$name-$tag.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun shell(c: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(c)).use { it.readBytes() }
    private fun wait(s: String) = try { page.waitUntil(10_000) { page.onAllNodes(hasText(s, substring = true) or hasContentDescription(s, substring = true)).fetchSemanticsNodes().isNotEmpty() } }
        catch (e: ComposeTimeoutException) { shot("missing"); throw AssertionError("missing: $s", e) }
    private fun to(s: String) = page.onAllNodes(hasText(s) or hasContentDescription(s))[0].performScrollTo()
    private fun press(s: String) { wait(s); page.onAllNodes((hasText(s) or hasContentDescription(s)) and hasClickAction())[0].performClick() }
    private fun step(s: String) { wait(s); page.onAllNodes(hasText(s, substring = true) and hasClickAction())[0].performScrollTo().performClick() }
    /** The bar with Undo covers the words at the foot of the page. */
    private fun free() = page.waitUntil("the bar with Undo goes", 20_000) { page.onAllNodes(hasText("Undo")).fetchSemanticsNodes().isEmpty() }
    private fun marks() = runBlocking { TripStops.of(dao.entriesOnce(id)).associate { it.name to it.mark } }
    private fun marked(what: String, ok: (Map<String, StopMark>) -> Boolean) = page.waitUntil("$what, but was ${marks()}", 10_000) { ok(marks()) }

    /** A sheet is a window of its own and takes the size of the phone, so that is set and not only the one of the page. */
    private fun open(theme: String, scale: Float) {
        tag = "$theme-${if (scale > 1) "largest" else "normal"}"; shell("settings put system font_scale $scale")
        page.waitUntil(10_000) { ctx.resources.configuration.fontScale == scale }
        page.setContent { CabooseTheme(theme) { FolderPage(id) {} } }
    }

    private fun walk(theme: String, scale: Float) {
        seed(); open(theme, scale); val add = "Add to Tuesday 13 April"
        wait(add); to(add); shot("1-before"); press(add)
        wait("A place to go"); shot("2-choice"); press("A place to go")
        wait("Planned for Tuesday 13 April"); shot("3-form")
        page.onNode(hasContentDescription("Name") and hasSetTextAction()).performTextInput(LONG)
        page.onNode(hasContentDescription("Address") and hasSetTextAction()).performTextInput("9 Cliff Road, Tarn")
        to("Save"); press("Save"); marked("the lighthouse is in") { it.size == 1 }
        assertEquals("2027-04-13", marks().getValue(LONG).on)
        runBlocking { dao.insertEntries(listOf(TripStops.entry(id, "Glass Museum", "", day, "16:30", 20), TripStops.entry(id, "Old mill", "", day, "", 30))) }
        // The person's word is on the row at once, and the ways once the places are looked up.
        wait("Open the day in Maps"); wait("by car"); to(add); shot("4-day"); to(LONG); shot("5-stops"); to("Open the day in Maps, Tuesday 13 April"); shot("6-end")
        val menu = "Edit Old mill"; free(); to(menu); press(menu); wait("Take it out"); shot("7-menu")
        step("Earlier: "); marked("moved up") { it.getValue("Old mill").turn != null }; wait("Undo"); shot("8-undo"); press("Undo"); marked("moved back") { it.getValue("Old mill").turn == null }
        val museum = "Edit Glass Museum"; free(); to(museum); press(museum); step("Later: "); marked("half an hour later") { it.getValue("Glass Museum").about == "17:00" }
        free(); to(museum); press(museum); wait("CHANGE THE PLACE"); shot("9-change"); to("Save"); shot("13-change-end")
        press("No time"); wait("Set a time"); to("Save"); press("Save"); marked("no time") { it.getValue("Glass Museum").about.isEmpty() }
        moveMuseum()
        free(); to(museum); press(museum); to("Take it out"); press("Take it out"); marked("taken out") { "Glass Museum" !in it }; wait("Taken out")
        val ahead = runBlocking { Ahead.of(FolderState(emptyList(), dao.entriesOnce(id)), java.time.ZoneId.systemDefault()) }
        assertTrue("nothing of it is a booking", ahead.isNotEmpty() && ahead.none { "Lighthouse" in it.card.title || "mill" in it.card.title })
    }

    /** Taps what has exactly the text [s] in the calendar of Android, which is no part of the page. */
    private fun dialog(s: String) = page.waitUntil("$s in the calendar", 10_000) {
        fun find(n: android.view.accessibility.AccessibilityNodeInfo): android.view.accessibility.AccessibilityNodeInfo? = if (n.text?.toString().equals(s, true)) n else (0 until n.childCount).firstNotNullOfOrNull { i -> n.getChild(i)?.let(::find) }
        InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow?.let(::find)?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) == true
    }
    /** Rain on Tuesday: the museum goes to another day, and back. */
    private fun moveMuseum() {
        val museum = "Edit Glass Museum"; val ways = ways()
        free(); to(museum); press(museum); wait("CHANGE THE PLACE")
        page.onNode(hasContentDescription("Address") and hasSetTextAction()).performTextInput("5 Fjord Road, Kornmark")
        to("Day, Tuesday 13 April"); press("Day, Tuesday 13 April")
        dialog("14"); dialog("OK")
        wait("Day, Wednesday 14 April"); to("Save"); press("Save"); marked("on Wednesday") { it.getValue("Glass Museum").on == "2027-04-14" }
        wait("Moved to Wednesday 14 April"); shot("14-moved"); press("Undo"); marked("back on Tuesday") { it.getValue("Glass Museum").on == "2027-04-13" }
        assertEquals("", runBlocking { TripStops.of(dao.entriesOnce(id)).first { it.name == "Glass Museum" }.address })
        // The row is made anew, and once more when its ways are known: a tap in between is lost.
        page.waitUntil("the day stands as before", 10_000) { ways() == ways && page.onAllNodes(hasContentDescription(museum)).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun ways() = page.onAllNodes(hasText("by car", substring = true)).fetchSemanticsNodes().size

    @Test fun lightNormal() = walk("light", 1f)
    @Test fun darkNormal() = walk("dark", 1f)
    @Test fun lightLargest() = walk("light", 2f)
    @Test fun darkLargest() = walk("dark", 2f)

    /** A trip that nothing is booked for yet, and a day that the trip does not have. */
    @Test fun nothingBookedYet() {
        TripBuild.todayOverride = day.minusDays(20); seed(booked = false)
        runBlocking { dao.insertEntries(listOf(TripStops.entry(id, "Tarn Lighthouse", "9 Cliff Road, Tarn", day.minusDays(2), "11:10", 10), TripStops.entry(id, "Old mill", "", day.plusDays(9), "", 20))) }
        open("light", 1f); wait("Outside the days of the trip"); to("Outside the days of the trip"); shot("10-loose"); to("Add to Sunday 11 April"); shot("11-unbooked")
    }

    /** What has passed is grey and asks for nothing. */
    @Test fun aStopThatHasPassed() {
        TripBuild.timeOverride = java.time.LocalTime.of(14, 0); seed()
        runBlocking { dao.insertEntries(listOf(TripStops.entry(id, "Tarn Lighthouse", "9 Cliff Road, Tarn", day, "11:10", 10), TripStops.entry(id, "Glass Museum", "", day, "16:30", 20))) }
        open("light", 1f); wait("about 11:10"); to("Edit Tarn Lighthouse"); shot("12-past")
        page.onAllNodes(hasContentDescription("Directions to Tarn Lighthouse")).assertCountEquals(0)
    }

    private companion object { const val LONG = "Tarn Lighthouse and the old keeper's house at the end of the cliff path" }
}
