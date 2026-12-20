package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.folders.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Moving a mail to another folder from its row menu, with the folder sheet and Undo, in both looks and sizes. */
class FolderMoveUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dao = FolderDesk.dao(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private var trip = 0L
    private var car = 0L

    private fun ms(iso: String) = java.time.Instant.parse(iso).toEpochMilli()

    private fun seedCore() = runBlocking<Unit> {
        dao.clear(); FolderDesk.start.value = null
        trip = dao.insert(Folder(name = "Car papers", state = Folder.KEPT, createdAt = 1000, checkedAt = 2000, seenAt = Long.MAX_VALUE / 2, said = Folder.NONE))
        car = dao.insert(Folder(name = "Car service", state = Folder.KEPT, createdAt = 1001, checkedAt = 2000, seenAt = Long.MAX_VALUE / 2, said = Folder.NONE))
        dao.insert(Folder(name = "Old taxi papers", state = Folder.CLOSED, createdAt = 999, checkedAt = 2000, said = Folder.NONE))
        val garage = dao.insertMail(FolderMail(folderId = trip, account = "1", box = "all", uid = 1, messageId = "<garage@nordlicht.example>",
            sender = "service@garage-nordlicht.example", senderName = "Garage Nordlicht", subject = "Service due for CA-8841",
            at = ms("2026-12-10T09:00:00Z"), text = "Your car CA-8841 is due for service at the garage in Lyon.", number = "CA-8841",
            fits = "yes", place = FolderMail.IN, readAt = ms("2026-12-10T09:01:00Z"), byPerson = true))
        dao.insertEntries(listOf(
            FolderEntry(folderId = trip, source = FolderEntry.MAIL, sourceId = garage, kind = "number", label = "booking", words = "Booking number",
                value = "CA-8841", quote = "Your car CA-8841 is due for service at the garage in Lyon.", at = ms("2026-12-10T09:00:00Z")),
            FolderEntry(folderId = trip, source = FolderEntry.MAIL, sourceId = garage, kind = "money", label = "paid", words = "Garage Nordlicht",
                value = "120.00 EUR", quote = "Total paid: 120.00 EUR.", at = ms("2026-12-10T09:00:00Z"),
                plan = FolderExpenses.encodeInfo(ExpenseInfo(day = "2026-12-14", merchant = "Garage Nordlicht"))),
        ))
        val carMail = dao.insertMail(FolderMail(folderId = car, account = "1", box = "all", uid = 2, messageId = "<car@nordlicht.example>",
            sender = "service@garage-nordlicht.example", senderName = "Garage Nordlicht", subject = "Booking CA-8841",
            at = ms("2026-12-01T09:00:00Z"), text = "We booked your car CA-8841 for service.", fits = "yes", place = FolderMail.IN,
            readAt = ms("2026-12-01T09:01:00Z"), byPerson = true))
        dao.insertEntries(listOf(
            FolderEntry(folderId = car, source = FolderEntry.MAIL, sourceId = carMail, kind = "number", label = "booking", words = "Booking number",
                value = "CA-8841", quote = "We booked your car CA-8841 for service.", at = ms("2026-12-01T09:00:00Z")),
            FolderEntry(folderId = car, source = FolderEntry.MAIL, sourceId = carMail, kind = "step", who = "them", words = "Garage Nordlicht services the car",
                quote = "We booked your car CA-8841 for service.", at = ms("2026-12-01T09:00:00Z"), due = "2026-12-21"),
        ))
    }

    @Before fun seed(): Unit = runBlocking<Unit> { takeShots = true; seedCore() }

    @After fun clean(): Unit = runBlocking<Unit> { dao.clear(); FolderDesk.start.value = null }

    private fun show(theme: String, scale: Float) = page.setContent {
        val d = LocalDensity.current
        val c = LocalConfiguration.current
        val config = Configuration(c).apply { fontScale = scale }
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides config) {
            CabooseTheme(theme) { Box(Modifier.fillMaxSize().background(C.bg)) { FolderPage(trip) {} } }
        }
    }
    private fun shot(name: String) {
        if (!shots || !takeShots) return
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun openMenuAndMove() {
        page.onNodeWithText("Service due for CA-8841").assertExists()
        page.onNodeWithContentDescription("More for the conversation Service due for CA-8841").performScrollTo().performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Move to another folder").fetchSemanticsNodes().isNotEmpty() }
        shot("move-${tag}-1-menu")
        page.onNodeWithText("Move to another folder").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Move to").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Move to").assertExists()
        page.waitUntil(5_000) { page.onAllNodesWithText("Car service").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Car service").assertExists()
        shot("move-${tag}-2-sheet")
        if (tag.endsWith("largest")) {
            page.onNodeWithText("Closed folders").performScrollTo().assertExists()
            page.onNodeWithText("1 closed").assertExists()
            shot("move-${tag}-2-sheet-end")
        }
    }
    private var tag = "light-normal"

    private fun tour(theme: String, scale: Float, name: String) {
        tag = name
        show(theme, scale)
        openMenuAndMove()
        page.onNodeWithText("Car service").performClick()
        page.waitUntil(10_000) { page.onAllNodesWithText("Moved to Car service").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Service due for CA-8841").assertDoesNotExist()
        page.onNodeWithText("No mail yet.").assertDoesNotExist()
        shot("move-$name-3-moved")
    }

    @Test fun moveAMailAndUndo() {
        tag = "light-normal"
        show("light", 1f)
        openMenuAndMove()
        page.onNodeWithText("Car service").performClick()
        page.waitUntil(10_000) { page.onAllNodesWithText("Moved to Car service").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Undo").performClick()
        page.waitUntil(10_000) { runBlocking { dao.mailsOnce(trip).any { it.place == FolderMail.IN && it.subject == "Service due for CA-8841" } } }
        page.waitUntil(10_000) { page.onAllNodesWithText("Service due for CA-8841").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Service due for CA-8841").assertExists()
    }

    @Test fun lightNormal() = tour("light", 1f, "light-normal")
    @Test fun darkNormal() = tour("dark", 1f, "dark-normal")
    @Test fun lightLargest() = tour("light", 2f, "light-largest")
    @Test fun darkLargest() = tour("dark", 2f, "dark-largest")
}
