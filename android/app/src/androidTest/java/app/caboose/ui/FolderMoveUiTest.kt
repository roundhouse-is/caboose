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
    private var takeShots = true

    private fun ms(iso: String) = java.time.Instant.parse(iso).toEpochMilli()

    private fun seedCore() = runBlocking<Unit> {
        dao.clear(); FolderDesk.start.value = null
        val now = System.currentTimeMillis()
        trip = dao.insert(Folder(name = "Car papers", state = Folder.KEPT, createdAt = 1000, checkedAt = now, seenAt = Long.MAX_VALUE / 2, said = Folder.NONE))
        car = dao.insert(Folder(name = "Car service", state = Folder.KEPT, createdAt = 1001, checkedAt = now, seenAt = Long.MAX_VALUE / 2, said = Folder.NONE))
        dao.insert(Folder(name = "Old taxi papers", state = Folder.CLOSED, createdAt = 999, checkedAt = now, said = Folder.NONE))
        val garage = dao.insertMail(FolderMail(folderId = trip, account = "1", box = "all", uid = 1, messageId = "<garage@nordlicht.example>",
            sender = "service@garage-nordlicht.example", senderName = "Garage Nordlicht", subject = "Service due for CA-8841",
            at = ms("2026-12-10T09:00:00Z"), text = "Your car CA-8841 is due for service at the garage in Lyon.", number = "CA-8841",
            fits = "yes", place = FolderMail.IN, readAt = ms("2026-12-10T09:01:00Z"), filesAt = ms("2026-12-10T09:01:00Z"), byPerson = true))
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
            readAt = ms("2026-12-01T09:01:00Z"), filesAt = ms("2026-12-01T09:01:00Z"), byPerson = true))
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
        page.onNodeWithText("Service due for CA-8841", useUnmergedTree = true).performScrollTo().assertExists()
        page.onNodeWithContentDescription("More for the conversation Service due for CA-8841").performScrollTo().performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Move to another folder").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Select").assertExists()
        shot("move-${tag}-1-menu")
        if (tag.endsWith("largest")) {
            page.onNodeWithText("Select").performScrollTo().assertExists()
            shot("move-${tag}-1-menu-end")
        }
        page.onNodeWithText("Move to another folder").performScrollTo().performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Move to").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Move to").assertExists()
        page.waitUntil(5_000) { page.onAllNodesWithText("Car service").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Car service").assertExists()
        shot("move-${tag}-2-sheet")
        page.onNodeWithText("Closed folders").performScrollTo().performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Old taxi papers").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Old taxi papers").performScrollTo().assertExists()
        shot("move-${tag}-2-sheet-end")
    }
    private var tag = "light-normal"

    private fun tour(theme: String, scale: Float, name: String) {
        tag = name
        show(theme, scale)
        openMenuAndMove()
        page.onNodeWithText("Car service").performScrollTo().performClick()
        page.waitUntil(10_000) { page.onAllNodesWithText("Moved to Car service").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Service due for CA-8841").assertDoesNotExist()
        page.onNodeWithText("No mail yet.").assertDoesNotExist()
        shot("move-$name-3-moved")
        if (name.endsWith("largest")) {
            page.onNodeWithText("Reminders").performScrollTo().assertExists()
            shot("move-$name-3-moved-end")
        }
        page.onNodeWithText("Undo").performClick()
        page.waitUntil(10_000) { runBlocking { dao.mailsOnce(trip).any { it.place == FolderMail.IN && it.subject == "Service due for CA-8841" } } }
        page.waitUntil(10_000) { page.onAllNodesWithText("Service due for CA-8841").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Service due for CA-8841").assertExists()
        shot("move-$name-4-undone")
    }

    @Test fun lightNormal() = tour("light", 1f, "light-normal")

    /** Only the action that was picked runs, once, when the sheet is gone and the page has the focus again. */
    @Test fun anActionRunsWhenItsSheetIsGone() {
        val ran = mutableListOf<String>(); var focused = false
        page.setContent { CabooseTheme("light") {
            val window = androidx.compose.ui.platform.LocalWindowInfo.current
            SheetMoreMenu(listOf(MsgAction("Rename") { focused = window.isWindowFocused; ran += "Rename" }, MsgAction("Delete") { ran += "Delete" }), C.text, "More for Car papers", "Car papers")
        } }
        page.onNodeWithContentDescription("More for Car papers").performClick()
        page.onNodeWithText("Rename").performClick()
        page.waitUntil(5_000) { ran.isNotEmpty() }
        page.onNodeWithText("Rename").assertDoesNotExist()
        page.runOnIdle { org.junit.Assert.assertEquals(listOf("Rename"), ran); org.junit.Assert.assertTrue("the page has the focus", focused) }
        // Closed without a pick: nothing runs.
        page.onNodeWithContentDescription("More for Car papers").performClick()
        page.onNodeWithContentDescription("Close").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Rename").fetchSemanticsNodes().isEmpty() }
        page.runOnIdle { org.junit.Assert.assertEquals(listOf("Rename"), ran) }
    }

    /** The menu in a window whose focus the test gives and takes. */
    private class Focus : androidx.compose.ui.platform.WindowInfo {
        private val focus = androidx.compose.runtime.mutableStateOf(false)
        override var isWindowFocused: Boolean get() = focus.value; set(v) { focus.value = v }
    }
    private fun menu(window: Focus, ran: MutableList<String>) = page.setContent { CabooseTheme("light") {
        CompositionLocalProvider(androidx.compose.ui.platform.LocalWindowInfo provides window) {
            SheetMoreMenu(listOf(MsgAction("Rename") { ran += "Rename" }), C.text, "More for Car papers", "Car papers")
        }
    } }

    @Test fun anActionWaitsUntilThePageHasTheFocusAgain() {
        val window = Focus(); val ran = mutableListOf<String>()
        menu(window, ran)
        page.onNodeWithContentDescription("More for Car papers").performClick()
        page.onNodeWithText("Rename").performClick()
        page.mainClock.advanceTimeBy(1_000)
        page.onNodeWithText("Rename").assertDoesNotExist()
        page.runOnIdle { org.junit.Assert.assertEquals("the page has no focus yet", emptyList<String>(), ran); window.isWindowFocused = true }
        page.waitUntil(5_000) { ran.isNotEmpty() }
        page.runOnIdle { org.junit.Assert.assertEquals(listOf("Rename"), ran) }
    }

    @Test fun anActionIsDroppedWhenTheMenuIsOpenedAgain() {
        val window = Focus(); val ran = mutableListOf<String>()
        menu(window, ran)
        page.onNodeWithContentDescription("More for Car papers").performClick()
        page.onNodeWithText("Rename").performClick()
        page.onNodeWithContentDescription("More for Car papers").performClick()
        page.onNodeWithContentDescription("Close").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Rename").fetchSemanticsNodes().isEmpty() }
        page.runOnIdle { window.isWindowFocused = true }
        page.mainClock.advanceTimeBy(3_000)
        page.runOnIdle { org.junit.Assert.assertEquals("the menu was closed without a pick", emptyList<String>(), ran) }
    }
    private fun seedJoin() = runBlocking<Unit> {
        dao.clear()
        val now = System.currentTimeMillis()
        trip = dao.insert(Folder(name = "Washing machine", state = Folder.KEPT, createdAt = 1000, checkedAt = now, seenAt = Long.MAX_VALUE / 2, said = Folder.NONE))
        car = dao.insert(Folder(name = "New washing machine", state = Folder.KEPT, createdAt = 2000, checkedAt = now, seenAt = Long.MAX_VALUE / 2, said = Folder.NONE))
        dao.insert(Folder(name = "Dryer claim", state = Folder.KEPT, createdAt = 3000, checkedAt = now, seenAt = Long.MAX_VALUE / 2, said = Folder.NONE))
        val a = dao.insertMail(FolderMail(folderId = trip, account = "1", box = "all", uid = 1, messageId = "<wash1@shop.example>",
            sender = "help@shop.example", senderName = "Shop", subject = "Claim KL-4471", at = ms("2026-12-01T09:00:00Z"),
            text = "Your claim KL-4471 is open.", number = "KL-4471", fits = "yes", place = FolderMail.IN, readAt = ms("2026-12-01T09:01:00Z"), filesAt = ms("2026-12-01T09:01:00Z"), byPerson = true))
        val b = dao.insertMail(FolderMail(folderId = car, account = "1", box = "all", uid = 2, messageId = "<wash2@shop.example>",
            sender = "help@shop.example", senderName = "Shop", subject = "Repair visit for KL-4471", at = ms("2026-12-02T09:00:00Z"),
            text = "A repair visit is booked for claim KL-4471.", number = "KL-4471", fits = "yes", place = FolderMail.IN, readAt = ms("2026-12-02T09:01:00Z"), filesAt = ms("2026-12-02T09:01:00Z"), byPerson = true))
        dao.insertEntries(listOf(
            FolderEntry(folderId = trip, source = FolderEntry.MAIL, sourceId = a, kind = "number", label = "case", words = "Case number",
                value = "KL-4471", quote = "Your claim KL-4471 is open.", at = ms("2026-12-01T09:00:00Z")),
            FolderEntry(folderId = car, source = FolderEntry.MAIL, sourceId = b, kind = "event", words = "Repair visit booked",
                quote = "A repair visit is booked for claim KL-4471.", at = ms("2026-12-02T09:00:00Z")),
        ))
    }
    private fun joinTour(theme: String, scale: Float, name: String) {
        seedJoin()
        show(theme, scale)
        page.onNodeWithContentDescription("More for this folder").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Put together with another folder").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Combine both into one folder").assertExists()
        shot("put-$name-0-entry")
        if (name.endsWith("largest")) {
            page.onNodeWithText("Delete folder").performScrollTo().assertExists()
            shot("put-$name-0-entry-end")
        }
        page.onNodeWithText("Put together with another folder").performScrollTo().performClick()
        page.waitUntil(15_000) { page.onAllNodesWithText("Put together with").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Joining Washing machine").assertExists()
        page.waitUntil(15_000) { page.onAllNodesWithText("New washing machine").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Dryer claim").assertExists()
        page.onNodeWithText("No mail yet").assertExists()
        shot("put-$name-1-pick")
        if (name.endsWith("largest")) {
            page.onNodeWithText("Dryer claim").performScrollTo().assertExists()
            shot("put-$name-1-pick-end")
            page.onNodeWithText("New washing machine").performScrollTo()
        }
        page.onNodeWithText("New washing machine").performClick()
        page.onNodeWithText("become one folder", substring = true).assertExists()
        page.onNodeWithContentDescription("Name").assertExists()
        page.onNodeWithText("Pick another folder").assertExists()
        shot("put-$name-2-confirm")
        if (name.endsWith("largest")) {
            page.onNodeWithText("Steps, dates", substring = true).performScrollTo().assertExists()
            shot("put-$name-2-confirm-end")
        }
        page.onNode(hasText("Put together") and hasClickAction()).performScrollTo().performClick()
        page.waitUntil(10_000) { page.onAllNodesWithText("Put together as Washing machine").fetchSemanticsNodes().isNotEmpty() }
        shot("put-$name-3-made")
        if (name.endsWith("largest")) {
            page.onNodeWithText("Repair visit booked").performScrollTo().assertExists()
            shot("put-$name-3-made-end")
        }
        page.onNodeWithText("Undo").performClick()
        page.waitUntil(5_000) { runBlocking { dao.one(car)!!.state == Folder.KEPT && dao.mailsOnce(trip).count { it.place == FolderMail.IN && !it.isPaper } == 1 } }
        shot("put-$name-4-undone")
    }
    @Test fun putLightNormal() = joinTour("light", 1f, "light-normal")
    @Test fun putDarkNormal() = joinTour("dark", 1f, "dark-normal")
    @Test fun putLightLargest() = joinTour("light", 2f, "light-largest")
    @Test fun putDarkLargest() = joinTour("dark", 2f, "dark-largest")

    private fun putError(theme: String, scale: Float, name: String) {
        seedJoin()
        show(theme, scale)
        page.onNodeWithContentDescription("More for this folder").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Put together with another folder").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Put together with another folder").performClick()
        page.waitUntil(15_000) { page.onAllNodesWithText("New washing machine").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("New washing machine").performClick()
        page.onNodeWithContentDescription("Name").performTextReplacement("Dryer claim")
        page.onNodeWithContentDescription("Name").performImeAction()
        page.waitUntil(5_000) { page.onAllNodes(isRoot()).fetchSemanticsNodes().all { it.boundsInWindow.height >= 1900f } }
        page.waitUntil(15_000) { page.onAllNodesWithText("Another folder is called this. Pick a different name.").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Another folder is called this. Pick a different name.").assertExists()
        page.onNodeWithText("Pick another folder").assertExists()
        shot("put-$name-2-confirm-error")
        if (name.endsWith("largest")) {
            page.onNodeWithText("Steps, dates", substring = true).performScrollTo().assertExists()
            shot("put-$name-2-confirm-error-end")
        }
    }
    @Test fun putErrorLightNormal() = putError("light", 1f, "light-normal")
    @Test fun putErrorDarkNormal() = putError("dark", 1f, "dark-normal")
    @Test fun putErrorLightLargest() = putError("light", 2f, "light-largest")
    @Test fun putErrorDarkLargest() = putError("dark", 2f, "dark-largest")

    private fun seedPick() = runBlocking<Unit> {
        dao.clear(); FolderDesk.start.value = null
        val now = System.currentTimeMillis()
        trip = dao.insert(Folder(name = "Washing machine", state = Folder.KEPT, createdAt = 1000, checkedAt = now, seenAt = Long.MAX_VALUE / 2, said = Folder.NONE))
        car = dao.insert(Folder(name = "Car service", state = Folder.KEPT, createdAt = 2000, checkedAt = now, seenAt = Long.MAX_VALUE / 2, said = Folder.NONE))
        val a = dao.insertMail(FolderMail(folderId = trip, account = "1", box = "all", uid = 1, messageId = "<a1@appliance.example>",
            sender = "orders@appliance.example", senderName = "Appliance Shop", subject = "Order 30-118, washer",
            at = ms("2026-12-01T09:00:00Z"), text = "Order 30-118: washer.", number = "30-118", fits = "yes", place = FolderMail.IN, readAt = ms("2026-12-01T09:01:00Z"), filesAt = ms("2026-12-01T09:01:00Z"), byPerson = true))
        val b = dao.insertMail(FolderMail(folderId = trip, account = "1", box = "all", uid = 2, messageId = "<a2@appliance.example>",
            sender = "orders@appliance.example", senderName = "Appliance Shop", subject = "Delivery slot for 30-118",
            at = ms("2026-12-02T09:00:00Z"), text = "Delivery of order 30-118 on Friday.", number = "30-118", fits = "yes", place = FolderMail.IN, readAt = ms("2026-12-02T09:01:00Z"), filesAt = ms("2026-12-02T09:01:00Z"), byPerson = true))
        val c = dao.insertMail(FolderMail(folderId = trip, account = "1", box = "all", uid = 3, messageId = "<b1@appliance.example>",
            sender = "orders@appliance.example", senderName = "Appliance Shop", subject = "Order 30-207, dryer",
            at = ms("2026-12-10T09:00:00Z"), text = "Order 30-207: dryer.", number = "30-207", fits = "yes", place = FolderMail.IN, readAt = ms("2026-12-10T09:01:00Z"), filesAt = ms("2026-12-10T09:01:00Z"), byPerson = true))
        dao.insertMail(FolderMail(folderId = trip, account = "1", box = "all", uid = 4, messageId = "<b2@appliance.example>",
            sender = "orders@appliance.example", senderName = "Appliance Shop", subject = "Delivery slot for 30-207",
            at = ms("2026-12-11T09:00:00Z"), text = "Delivery of order 30-207 on Monday.", number = "30-207", fits = "yes", place = FolderMail.IN, readAt = ms("2026-12-11T09:01:00Z"), filesAt = ms("2026-12-11T09:01:00Z"), byPerson = true))
        dao.insertMail(FolderMail(folderId = car, account = "1", box = "all", uid = 5, messageId = "<car@nordlicht.example>",
            sender = "service@garage-nordlicht.example", senderName = "Garage Nordlicht", subject = "Booking CA-8841",
            at = ms("2026-12-01T09:00:00Z"), text = "We booked your car CA-8841 for service.", number = "CA-8841", fits = "yes", place = FolderMail.IN, readAt = ms("2026-12-01T09:01:00Z"), filesAt = ms("2026-12-01T09:01:00Z"), byPerson = true))
        dao.insertEntries(listOf(
            FolderEntry(folderId = trip, source = FolderEntry.MAIL, sourceId = a, kind = "number", label = "order", words = "Order number",
                value = "30-118", quote = "Order 30-118: washer.", at = ms("2026-12-01T09:00:00Z")),
            FolderEntry(folderId = trip, source = FolderEntry.MAIL, sourceId = c, kind = "number", label = "order", words = "Order number",
                value = "30-207", quote = "Order 30-207: dryer.", at = ms("2026-12-10T09:00:00Z")),
        ))
    }

    private fun pickTour(theme: String, scale: Float, name: String, mutate: Boolean) {
        seedPick()
        show(theme, scale)
        page.onNodeWithContentDescription("More for this folder").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Move some to another folder").fetchSemanticsNodes().isNotEmpty() }
        shot("pick-$name-0-entry")
        if (name.endsWith("largest")) {
            page.onNodeWithText("Delete folder").performScrollTo().assertExists()
            shot("pick-$name-0-entry-end")
        }
        page.onNodeWithText("Move some to another folder").performScrollTo().performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("0 picked").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("0 picked").assertExists()
        page.onNodeWithText("Tap rows to pick.").assertExists()
        page.onNodeWithText("Cancel").assertExists()
        if (!name.endsWith("largest")) {
            val cancel = page.onNodeWithText("Cancel").fetchSemanticsNode().boundsInRoot
            val move = page.onNodeWithText("Move").fetchSemanticsNode().boundsInRoot
            org.junit.Assert.assertTrue("Move (${move.left}) sits right of Cancel (${cancel.right})", move.left >= cancel.right)
        }
        shot("pick-$name-0-pick")
        page.onNodeWithText("Order 30-118, washer").performScrollTo().performClick()
        page.onNodeWithText("1 picked").assertExists()
        shot("pick-$name-0-one")
        page.onNodeWithText("Delivery slot for 30-118").performScrollTo().performClick()
        page.onNodeWithText("2 picked").assertExists()
        shot("pick-$name-0-two")
        page.onNodeWithText("Order 30-207, dryer").performScrollTo().performClick()
        page.onNodeWithText("3 picked").assertExists()
        if (!name.endsWith("largest")) {
            val notThese = page.onNodeWithText("Not these").fetchSemanticsNode().boundsInRoot
            val move = page.onNodeWithText("Move").fetchSemanticsNode().boundsInRoot
            org.junit.Assert.assertTrue("Move (${move.left}) sits right of Not these (${notThese.right})", move.left >= notThese.right)
        }
        shot("pick-$name-1-picked")
        page.onNodeWithText("Move").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Move to").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Move to").assertExists()
        page.waitUntil(5_000) { page.onAllNodesWithText("A new folder").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("A new folder").performClick()
        page.onNodeWithText("New folder").assertExists()
        page.onNodeWithText("Moving 3 mails").assertExists()
        page.onNodeWithContentDescription("Folder name").assertExists()
        page.onNodeWithContentDescription("Folder name").performImeAction()
        page.waitUntil(5_000) { page.onAllNodes(isRoot()).fetchSemanticsNodes().all { it.boundsInWindow.height >= 1900f } }
        shot("pick-$name-2-name")
        if (mutate) page.onNodeWithContentDescription("Folder name").performTextReplacement("Dryer claim")
        if (name.endsWith("largest")) {
            page.onNodeWithText("Pick another folder").performScrollTo().assertExists()
            shot("pick-$name-2-name-end")
        }
        val want = if (mutate) "Dryer claim" else "Order 30-207, dryer"
        page.onNodeWithText("Create folder").performScrollTo().performClick()
        page.waitUntil(10_000) { page.onAllNodesWithText("Moved 3 mails to $want").fetchSemanticsNodes().isNotEmpty() }
        shot("pick-$name-3-moved")
        if (!mutate) {
            page.onNodeWithText("Undo").performClick()
            page.waitUntil(5_000) { runBlocking { dao.allOnce().none { it.name == want } && dao.mailsOnce(trip).count { m -> m.place == FolderMail.IN && !m.isPaper } == 4 } }
            shot("pick-$name-4-undone")
        }
    }

    @Test fun pickThreeIntoANewFolderLargest() {
        pickTour("light", 2f, "light-largest", mutate = false)
    }
    @Test fun pickLightNormal() = pickTour("light", 1f, "light-normal", mutate = false)
    @Test fun pickDarkNormal() = pickTour("dark", 1f, "dark-normal", mutate = false)
    @Test fun pickDarkLargest() = pickTour("dark", 2f, "dark-largest", mutate = false)

    @Test fun darkNormal() = tour("dark", 1f, "dark-normal")
    @Test fun lightLargest() = tour("light", 2f, "light-largest")
    @Test fun darkLargest() = tour("dark", 2f, "dark-largest")
}
