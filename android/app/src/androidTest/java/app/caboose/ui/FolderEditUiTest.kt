package app.caboose.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.folders.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.ZoneId

/**
 * UI & screenshot test covering the five folder-edit screens on Android in light/dark x normal/largest text:
 * receipt in chat, trip day view, unified Add sheet, entry edit form, and expenses list.
 */
class FolderEditUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dao = FolderDesk.dao(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val zone = ZoneId.of("Europe/Lisbon")
    private var folderId = 0L

    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    @Before fun seed(): Unit = runBlocking<Unit> {
        dao.clear()
        FolderDesk.start.value = null
        val summitMail = FolderMail(
            id = 1L, folderId = 0L, account = "1", box = "all", uid = 1L,
            messageId = "<summit1@events.example>", sender = "tickets@events.example",
            senderName = "Harbour Summit", subject = "Your ticket: Harbour Summit",
            at = ms("2026-12-02T10:00:00Z"),
            text = "Harbour Summit starts Thursday 18 March 2027 at 09:00 and runs until 17:30.\nVenue: Pavilion of the River, Rua das Gaivotas 12, Lisbon.",
            place = FolderMail.IN, fits = "yes", readAt = ms("2026-12-02T10:05:00Z"),
        )
        val hotelMail = FolderMail(
            id = 2L, folderId = 0L, account = "1", box = "all", uid = 2L,
            messageId = "<hotel1@stays.example>", sender = "desk@stays.example",
            senderName = "Hotel Miradouro", subject = "Your stay: Hotel Miradouro",
            at = ms("2027-03-10T10:00:00Z"),
            text = "Hotel Miradouro check-in 18 March 2027 15:00, check-out 21 March 2027 11:00.\nTotal paid: 450.30 EUR.",
            place = FolderMail.IN, fits = "yes", readAt = ms("2027-03-10T10:05:00Z"),
        )
        val rideMail = FolderMail(
            id = 3L, folderId = 0L, account = "1", box = "all", uid = 3L,
            messageId = "<ride1@rides.example>", sender = "receipts@rides.example",
            senderName = "Rides", subject = "Your Thursday evening trip",
            at = ms("2027-03-18T21:15:00Z"),
            text = "Thank you for riding with Taxis Tejo on 18 March 2027.\nTotal paid: 23.40 EUR.",
            place = FolderMail.IN, fits = "yes", readAt = ms("2027-03-18T21:16:00Z"),
        )
        val taxiPhoto = FolderMail(
            id = 4L, folderId = 0L, account = "", box = "", uid = 4L,
            sender = "", subject = "taxi_receipt.jpg",
            at = ms("2027-03-18T21:20:00Z"),
            text = "TAXIS TEJO\n18 Mar 2027 08:32\nTotal: 23.40 EUR\nCard ending 4417",
            paper = FolderMail.CAMERA, place = FolderMail.IN, fits = "yes",
            readAt = ms("2027-03-18T21:21:00Z"), filesAt = ms("2027-03-18T21:21:00Z"), file = 10L,
        )
        val dinnerPhoto = FolderMail(
            id = 5L, folderId = 0L, account = "", box = "", uid = 5L,
            sender = "", subject = "casa_lumi.jpg",
            at = ms("2027-03-19T22:00:00Z"),
            text = "CASA LUMI\n19 Mar 2027\nTotal 38.00 EUR",
            paper = FolderMail.CAMERA, place = FolderMail.IN, fits = "yes",
            readAt = ms("2027-03-19T22:01:00Z"), filesAt = ms("2027-03-19T22:01:00Z"), file = 11L,
        )
        val told = FolderTold.write(FolderTold(receipts = listOf(
            ReceiptOffer("1", "all", 91L, "<r91@bolt.example>", "Your ride receipt", "receipts@rides.example", "Rides", ms("2027-03-19T18:10:00Z"), "14.20 EUR"),
            ReceiptOffer("1", "all", 92L, "<r92@cafe.example>", "Coffee receipt", "desk@nata.example", "Nata Cafe", ms("2027-03-19T10:20:00Z"), "4.80 EUR"),
        )))
        folderId = dao.insert(Folder(
            name = "Lisbon trip", state = Folder.KEPT, createdAt = ms("2026-12-01T09:00:00Z"),
            checkedAt = ms("2027-03-18T08:00:00Z"), seenAt = ms("2027-03-18T08:00:00Z"),
            said = Folder.NONE, told = told,
        ))
        dao.insertMails(listOf(summitMail, hotelMail, rideMail, taxiPhoto, dinnerPhoto).map { it.copy(folderId = folderId) })
        val summitEntry = FolderEntry(
            id = 1L, folderId = folderId, source = FolderEntry.MAIL, sourceId = 1L,
            kind = Leg.KIND, words = "Harbour Summit", value = "2027-03-18T09:00",
            quote = "Harbour Summit starts Thursday 18 March 2027 at 09:00 and runs until 17:30.",
            at = ms("2026-12-02T10:00:00Z"),
            plan = Leg(
                type = Leg.OTHER, name = "Harbour Summit", end = "2027-03-18T17:30",
                from = Spot(name = "Harbour Summit", address = "Pavilion of the River, Rua das Gaivotas 12, Lisbon"),
            ).text,
        )
        val hotelPlan = FolderEntry(
            id = 2L, folderId = folderId, source = FolderEntry.MAIL, sourceId = 2L,
            kind = Leg.KIND, words = "Hotel Miradouro", value = "2027-03-18T15:00",
            quote = "Hotel Miradouro check-in 18 March 2027 15:00, check-out 21 March 2027 11:00.",
            at = ms("2027-03-10T10:00:00Z"),
            plan = Leg(
                type = Leg.STAY, name = "Hotel Miradouro", end = "2027-03-21T11:00",
                from = Spot(name = "Hotel Miradouro"),
            ).text,
        )
        val dinnerEntry = FolderEntry(
            id = 3L, folderId = folderId, source = FolderEntry.SAID, sourceId = 42L,
            kind = Leg.KIND, words = "Dinner at Casa Lumi", value = "2027-03-18T21:00",
            quote = "Dinner with Ana moved to 21:00",
            fix = FolderEntry.MINE, fixedAt = ms("2027-03-18T12:00:00Z"), was = "2027-03-18T20:00",
            at = ms("2027-03-18T12:00:00Z"),
            plan = Leg(
                type = Leg.OTHER, name = "Dinner at Casa Lumi",
                from = Spot(name = "Casa Lumi", address = "Rua do Norte 40, Lisbon"),
            ).text,
        )
        val hotelExp = FolderEntry(
            id = 4L, folderId = folderId, source = FolderEntry.MAIL, sourceId = 2L,
            kind = "money", label = "paid", words = "Hotel Miradouro", value = "450.30 EUR",
            quote = "Total paid: 450.30 EUR.", at = ms("2027-03-10T10:00:00Z"),
            plan = FolderExpenses.encodeInfo(ExpenseInfo(day = "2027-03-18", merchant = "Hotel Miradouro")),
        )
        val trainExp = FolderEntry(
            id = 5L, folderId = folderId, source = FolderEntry.ADDED, sourceId = 0L,
            kind = "money", label = "paid", words = "Gatwick Express", value = "18.50 GBP",
            quote = "Gatwick Express 18.50 GBP", at = ms("2027-03-18T06:00:00Z"),
            plan = FolderExpenses.encodeInfo(ExpenseInfo(day = "2027-03-18", merchant = "Gatwick Express")),
        )
        val taxiMailExp = FolderEntry(
            id = 6L, folderId = folderId, source = FolderEntry.MAIL, sourceId = 3L,
            kind = "money", label = "paid", words = "Taxis Tejo", value = "23.40 EUR",
            quote = "Total paid: 23.40 EUR.", at = ms("2027-03-18T21:15:00Z"),
            plan = FolderExpenses.encodeInfo(ExpenseInfo(day = "2027-03-18", merchant = "Taxis Tejo")),
        )
        val taxiPhotoExp = FolderEntry(
            id = 7L, folderId = folderId, source = FolderEntry.MAIL, sourceId = 4L,
            kind = "money", label = "paid", words = "TAXIS TEJO", value = "23.40 EUR",
            quote = "Total: 23.40 EUR", at = ms("2027-03-18T21:20:00Z"),
            plan = FolderExpenses.encodeInfo(ExpenseInfo(day = "2027-03-18", merchant = "TAXIS TEJO", paidWith = "card ending 4417", readings = 2)),
        )
        val compareExp = FolderEntry(
            id = 8L, folderId = folderId, source = FolderEntry.MAIL, sourceId = 5L,
            kind = "money", label = "paid", words = "Casa Lumi", value = "36.00 EUR",
            quote = "Total 38.00 EUR", doubt = FolderEntry.COMPARE, at = ms("2027-03-19T22:00:00Z"),
            plan = FolderExpenses.encodeInfo(ExpenseInfo(day = "2027-03-19", merchant = "Casa Lumi", otherAmount = "38.00 EUR", readings = 1)),
        )
        dao.insertEntries(listOf(summitEntry, hotelPlan, dinnerEntry, hotelExp, trainExp, taxiMailExp, taxiPhotoExp, compareExp))
    }

    @After fun clean(): Unit = runBlocking<Unit> { dao.clear(); FolderDesk.start.value = null }

    private fun shot(name: String, isDialog: Boolean = false) {
        if (!shots) return
        page.waitForIdle()
        if (isDialog) InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        val bmp: Bitmap = if (isDialog) {
            page.onNode(isDialog()).captureToImage().asAndroidBitmap()
        } else {
            page.onRoot().captureToImage().asAndroidBitmap()
        }
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }
            .resolve("$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Waits until a Compose ModalBottomSheet dialog and its expected items are laid out on screen. */
    private fun waitForDialog(vararg labels: String) {
        val height = ctx.getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.bounds.height().toFloat()
        page.waitUntil(10_000) {
            page.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty() && labels.all { label ->
                page.onAllNodesWithText(label, ignoreCase = true).fetchSemanticsNodes().any { n ->
                    val b = n.boundsInWindow
                    b.width > 0f && b.height > 0f && b.top >= 0f && b.bottom <= height
                }
            }
        }
        page.waitForIdle()
        labels.forEach { page.onAllNodesWithText(it, ignoreCase = true).onFirst().assertIsDisplayed() }
    }

    private fun state(): Pair<Folder, FolderState> = runBlocking {
        val f = dao.one(folderId)!!
        f to FolderState(dao.mailsOnce(folderId), dao.entriesOnce(folderId), zone)
    }

    private fun tourTheme(theme: String, scale: Float, tag: String) {
        val (f, st) = state()
        val entries = st.timeline
        val receipt = FolderReceipt(
            folder = f.id, createdAt = f.createdAt, action = "add",
            entries = listOf(1L), mails = listOf(1L),
            mailTitle = "Your ticket: Harbour Summit", mailMeta = "Harbour Summit, 2 December",
        )
        val trip = st.trip!!
        val acts = TripActs(open = true, show = {}, fix = {}, file = {}, addOnDay = {}, openChat = {}, close = {})
        val dinner = st.timeline.first { it.id == 3L }
        val screenState = mutableStateOf("receipt")

        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    Box(Modifier.fillMaxSize().background(C.bg)) {
                        when (screenState.value) {
                            "receipt" -> Box(Modifier.fillMaxSize().padding(16.dp)) {
                                ReceiptPanel(f, receipt, entries) {}
                            }
                            "trip-day" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                TripDays(trip, Instant.ofEpochMilli(ms("2027-03-18T08:00:00Z")), emptyList(), acts)
                            }
                            "add-sheet" -> FolderAddSheet(
                                folderId = f.id, folderName = f.shown, initialChoice = AddChoice.Menu,
                                rows = FolderAddRows(FolderAdd.rows("trip", null, Folder.KEPT, locked = false, mail = true)), onClose = {}, onAdded = { _, _ -> }, onLateFault = {},
                            )
                            "edit-form" -> FixSheet(e = dinner, mail = null, onClose = {}, onOut = {}, onSave = {})
                            "expenses" -> Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                                ExpensesPart(f = f, state = st, files = emptyList(), closed = false, busy = false, onAddExpense = {}, onFix = {}, onSnack = {})
                            }
                        }
                    }
                }
            }
        }

        page.onNodeWithText("Added to Lisbon trip").assertExists()
        page.onNodeWithText("Add to calendar").assertExists()
        shot("android-$tag-receipt")

        page.runOnUiThread { screenState.value = "trip-day" }
        page.waitForIdle()
        page.onNodeWithText("Harbour Summit").assertExists()
        page.onNodeWithText("Pavilion of the River, Rua das Gaivotas 12, Lisbon").assertExists()
        page.onAllNodesWithText("local time").onFirst().assertExists()
        shot("android-$tag-trip-day")

        page.runOnUiThread { screenState.value = "add-sheet" }
        waitForDialog(
            "Add to Lisbon trip",
            "Mail",
            "Camera",
            // In the largest text the rest of the list is a scroll away.
            *(if (scale > 1f) emptyArray() else arrayOf("Event", "Place", "Expense", "Note")),
        )
        shot("android-$tag-add-sheet", isDialog = true)

        page.runOnUiThread { screenState.value = "edit-form" }
        waitForDialog("What is right?", "Rua do Norte 40, Lisbon", "Save")
        shot("android-$tag-edit-form", isDialog = true)

        page.runOnUiThread { screenState.value = "expenses" }
        page.waitForIdle()
        page.onAllNodesWithText("473.70 EUR").onFirst().assertExists()
        page.onAllNodesWithText("18.50 GBP").onFirst().assertExists()
        page.onNodeWithText("Share for an expense claim").assertExists()
        shot("android-$tag-expenses")
    }

    @Test fun lightNormal() = tourTheme("light", 1f, "light-normal")
    @Test fun lightLargest() = tourTheme("light", 2f, "light-largest")
    @Test fun darkNormal() = tourTheme("dark", 1f, "dark-normal")
    @Test fun darkLargest() = tourTheme("dark", 2f, "dark-largest")
}
