package app.caboose.ui

import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.Os
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.HealthBuild
import app.caboose.agent.TripBuild
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.mail.MailAccount
import app.caboose.mail.MailHub
import app.caboose.scan.*
import app.caboose.shop.ShopBuild
import app.caboose.shop.ShopDesk
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.Locale
import kotlin.math.abs

/** **Add** at the top of each kind of folder: its rows, where they go, and Undo. Each test keeps pictures in light and dark. All names are invented. */
class FolderAddUiTest {
    @get:Rule val page = createAndroidComposeRule<ComponentActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation(); private val ctx = inst.targetContext
    private val dao = FolderDesk.dao(ctx); private val bills = BillsPageSeed(ctx)
    private var at by mutableStateOf(0L); private var theme by mutableStateOf("light"); private var turn by mutableIntStateOf(0); private var size = "normal"
    private val store = ViewModelStore()
    private lateinit var appVm: AppVm
    private lateinit var chat: ChatVm

    @Before fun begin() {
        Locale.setDefault(Locale.US); wipe()
        Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")), onboarded = true) }
        val app = ctx.applicationContext as android.app.Application
        page.runOnUiThread {
            appVm = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[AppVm::class.java]
            chat = ViewModelProvider(store, object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(c: Class<T>): T = ChatVm(app, SavedStateHandle()) as T
            })[ChatVm::class.java]
        }
    }
    /** A new text size starts the activity again, so what it shows comes after. */
    private fun begins(v: Float = 1f) {
        scale(v); page.runOnUiThread { page.activity.enableEdgeToEdge() }
        page.setContent { CabooseTheme(theme) { if (at > 0) key(at, turn) { FolderPage(at, "", chat, appVm) {} }; app.caboose.shop.ShopWatchHost() } }
    }
    @After fun end() { ShopDesk.watchSheet.value = null; scale(1f); inst.runOnMainSync { store.clear() }; wipe(); Prefs.get(ctx).update { it.copy(servers = emptyList()) } }
    private fun wipe() = runBlocking<Unit> { dao.clear(); MailHub.accounts(ctx).all.toList().forEach { MailHub.accounts(ctx).remove(it.id) } }
    private fun mailbox() { MailHub.accounts(ctx).save(MailAccount(address = "mara@post.example", imapHost = "imap.post.example", smtpHost = "smtp.post.example", secret = "invented"), "", System.currentTimeMillis()) }

    private fun scale(v: Float) {
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("settings put system font_scale $v")).use { it.readBytes() }
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) { if (abs(ctx.resources.configuration.fontScale - v) < 0.05f) return; SystemClock.sleep(40) }
        error("font_scale $v did not come")
    }
    private fun shot(name: String) {
        for (t in listOf("dark", "light")) {
            page.runOnIdle { theme = t }; page.waitForIdle(); runCatching { inst.uiAutomation.waitForIdle(400, 5_000) }; page.waitForIdle()
            // The screen shows a new look some frames after the page is idle. The left edge near the foot is bare on the page and on a sheet.
            var b = inst.uiAutomation.takeScreenshot(); val end = SystemClock.uptimeMillis() + 5_000
            fun looks() = (android.graphics.Color.luminance(b.getPixel(b.width / 90, b.height * 85 / 100)) > 0.5f) == (t == "light")
            while (!looks() && SystemClock.uptimeMillis() < end) { SystemClock.sleep(40); b = inst.uiAutomation.takeScreenshot() }
            check(looks()) { "$name is not $t" }
            File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-$name-$t-$size.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    private fun there(s: String) = page.onAllNodes(hasText(s, substring = true, ignoreCase = true)).fetchSemanticsNodes().isNotEmpty()
    private fun waits(s: String) = page.waitUntil("$s is there", 10_000) { there(s) }
    private fun show(id: Long, sees: String) { page.runOnIdle { at = id; turn++ }; waits(sees) }
    private fun folder(name: String, kind: String = "", state: String = Folder.KEPT) = runBlocking { dao.insert(Folder(name = name, kind = kind, state = state, createdAt = 1, checkedAt = 1, seenAt = 1, said = Folder.NONE)) }
    private fun add() { page.onAllNodes(hasText("Add") and hasClickAction()).onFirst().assertIsDisplayed().performClick(); waits("Add to ") }
    private fun shut() { inst.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); page.waitUntil("the sheet is shut", 5_000) { page.onAllNodes(isRoot()).fetchSemanticsNodes().size == 1 } }
    private fun sees(vararg rows: String) = rows.forEach { page.onAllNodes(hasText(it) and hasClickAction()).onLast().performScrollTo().assertIsDisplayed() }

    /** Opens the page, takes its picture and that of the sheet from its top to its end, and closes the sheet. */
    private fun look(id: Long, name: String, sees: String, last: String) {
        show(id, sees); shot("$name-page"); add(); shot("$name-add"); sees(last); shot("$name-add-end"); shut()
    }
    private val long = "Kitchen repair with the landlord and the insurance of the building"
    private fun ordinary(name: String): Long {
        val id = folder(name)
        runBlocking {
            val m = dao.insertMail(FolderPapers.added(id, FolderMail.DOC, "Quote for the kitchen", 1_796_000_000_000, "Quote 2207. New worktop, 640.00 EUR."))
            dao.insertEntries(listOf(
                FolderEntry(folderId = id, kind = "number", label = "case", value = "HX-20417", quote = "Quote 2207", sourceId = m, at = 1_796_000_000_000),
                FolderEntry(folderId = id, source = FolderEntry.SAID, kind = "step", who = "person", words = "Send the quote to Harbour Insurance", quote = "", at = 1_796_000_000_000, fix = FolderEntry.MINE)))
        }
        return id
    }

    private fun walk(s: Float, name: String) {
        size = name; begins(s); mailbox()
        look(folder("Bike"), "ordinary-empty", "Bike", "Note")
        look(ordinary(long), "ordinary-long", "HX-20417", "Note")
        look(folder("Winter trip to Kornmark", Folder.TRIP), "trip-empty", "Kornmark", "Note")
        look(TripBuild.apply(ctx, "", null), "trip-full", "Lisbon trip", "Note")
        look(folder(HealthWords.TITLE, Folder.HEALTH), "health-empty", HealthWords.TITLE, "Note")
        look(HealthBuild.apply(ctx, "page", null, "DE").folderId!!, "health-full", "Ramipril", "Note")
        look(runBlocking { ShopDesk.start(ctx) }, "shopping-empty", "Your shopping", "Gift idea")
        look(runBlocking { ShopBuild.apply(ctx, "folder", null, chat) }.removePrefix("folder:").toLong(), "shopping-full", "Orders", "Gift idea")
        for ((mode, n) in listOf(BillsPageSeed.Mode.PAGE to "bills-full", BillsPageSeed.Mode.NOTHING to "bills-empty")) look(runBlocking { bills.folder(mode) }, n, "Your bills", "Note")
    }
    @Test fun picturesNormal() = walk(1f, "normal")
    @Test fun picturesLargest() = walk(2f, "largest")

    @Test fun anOrdinaryFolderAndATripOfferPapersAndTypedThings() {
        begins()
        mailbox()
        for ((id, name) in listOf(folder("Bike") to "Bike", folder("Winter trip to Kornmark", Folder.TRIP) to "Kornmark")) {
            show(id, name); add(); sees("Mail", "Camera", "Photos", "File", "Event", "Place", "Expense", "Note")
            sees("Mail"); page.onAllNodes(hasText("Mail") and hasClickAction()).onLast().performClick(); waits("Search"); page.onNodeWithText("Back").performClick(); waits("Add to "); shut()
        }
    }

    @Test fun withNoMailboxThereIsNoMailRow() {
        begins()
        show(folder("Bike"), "Bike"); add(); sees("Camera"); assertTrue(page.onAllNodes(hasText("Mail") and hasClickAction()).fetchSemanticsNodes().isEmpty())
    }

    /** One Add on the page: none at the foot, none at the papers. */
    @Test fun thePageHasOneAdd() {
        begins()
        show(folder("Bike"), "Bike")
        assertEquals(1, page.onAllNodes(hasText("Add", substring = true) and hasClickAction()).fetchSemanticsNodes().size)
        assertEquals(0, page.onAllNodes(hasContentDescription("Add")).fetchSemanticsNodes().size)
    }

    @Test fun aNoteGoesInAndUndoTakesItOut() {
        begins()
        val id = folder("Bike"); show(id, "Bike"); add(); sees("Note"); page.onAllNodes(hasText("Note") and hasClickAction()).onLast().performClick()
        page.waitUntil(5_000) { page.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        page.onAllNodes(hasSetTextAction()).onFirst().performTextInput("The chain was changed")
        page.onNode(hasText("Save") and hasClickAction()).performScrollTo().performClick()
        page.waitUntil("Undo is there", 5_000) { page.onAllNodesWithText("Undo").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, runBlocking { dao.entriesOnce(id).size })
        page.onNodeWithText("Undo").performClick()
        page.waitUntil("the note is out", 5_000) { runBlocking { dao.entriesOnce(id).none { !it.gone } } }
    }

    /** The two taps come before the first one is saved. */
    @Test fun twoTapsOnSaveMakeOneOfEach() {
        begins()
        for ((row, said) in listOf("Event" to listOf("Dinner at the mill"), "Place" to listOf("Mill", "4 Harbour Road, Kornmark"), "Expense" to listOf("Taxi", "18.50"), "Note" to listOf("The chain was changed"))) {
            val id = folder("Bike"); show(id, "Bike"); add(); sees(row); page.onAllNodes(hasText(row) and hasClickAction()).onLast().performClick()
            page.waitUntil(5_000) { page.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size >= said.size }
            said.forEachIndexed { i, s -> page.onAllNodes(hasSetTextAction())[i].performScrollTo().performTextInput(s) }
            val save = page.onNode(hasText("Save") and hasClickAction()).performScrollTo().assertIsEnabled().fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
            page.runOnUiThread { save(); save() }
            page.waitUntil("$row: Undo is there", 5_000) { page.onAllNodesWithText("Undo").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(row, 1, runBlocking { dao.entriesOnce(id).size })
            page.onNodeWithText("Undo").performClick()
            page.waitUntil("$row is out", 5_000) { runBlocking { dao.entriesOnce(id).none { !it.gone } } }
        }
    }

    /** Reads a paper that comes only when [end] is called, shuts the sheet meanwhile and opens it again. */
    private fun lateSheet(end: (File) -> Unit) {
        val pipe = File(ctx.cacheDir, "late-paper").apply { delete() }; Os.mkfifo(pipe.path, 384)
        ScannerHub.current = FakeScanner(direct = ScanOutcome.Delivered to ScanResult(listOf(Uri.fromFile(pipe)), null))
        try {
            begins(); show(folder("Bike"), "Bike"); add(); sees("Camera")
            page.onAllNodes(hasText("Camera") and hasClickAction()).onLast().performClick(); waits("Putting the paper in"); shut()
            add(); sees("Note"); end(pipe)
        } finally { ScannerHub.current = MlKitDocumentScanner; pipe.delete() }
    }
    @Test fun aLateFaultIsToldOnThePageAndLeavesTheNextSheetOpen() {
        lateSheet { it.writeText("no picture") }
        waits("Only PDF files, pictures and passes can be kept here."); assertTrue(there("Add to "))
    }
    @Test fun aLatePaperLeavesTheNextSheetOpen() {
        lateSheet { f -> val b = Bitmap.createBitmap(120, 160, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.WHITE) }; f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) } }
        waits("Added paper"); assertTrue(there("Add to "))
    }

    /** Some of the words are on the page too, so the window of the sheet counts as well. */
    private fun goes(row: String, to: String) { add(); sees(row); page.onAllNodes(hasText(row) and hasClickAction()).onLast().performClick(); page.waitUntil("$row opens $to", 10_000) { there(to) && !there("Add to ") && page.onAllNodes(isRoot()).fetchSemanticsNodes().size == 2 } }
    @Test fun theRowsOfHealthOpenTheirSheets() {
        begins()
        val id = folder(HealthWords.TITLE, Folder.HEALTH)
        for ((row, to) in listOf("Medicine" to HealthWords.ADD_MEDICINE, "Doctor" to HealthWords.WEB_PAGE, "Person" to HealthWords.ADD_PERSON)) { show(id, HealthWords.TITLE); goes(row, to); shut() }
    }
    @Test fun theRowsOfShoppingOpenTheirSheets() {
        begins()
        mailbox(); val id = runBlocking { ShopDesk.start(ctx) }
        show(id, "Your shopping"); add(); sees("Mail"); page.onAllNodes(hasText("Mail") and hasClickAction()).onLast().performClick(); waits("Add a mail"); shut()
        for ((row, to) in listOf("Receipt or invoice" to "Your server gets", "Watch" to "Add a watch", "Gift idea" to "Add an idea")) { show(id, "Your shopping"); goes(row, to); shut() }
    }
    @Test fun aMailOfYourBillsIsFoundOnItsPage() {
        begins()
        val id = runBlocking { bills.folder(BillsPageSeed.Mode.PAGE) }
        show(id, "Mail checked today"); add(); sees("Bank statement"); sees("Mail"); page.onAllNodes(hasText("Mail") and hasClickAction()).onLast().performClick(); waits("Which mail is it?")
    }
    @Test fun aClosedFolderHasNoAdd() {
        begins()
        show(folder("Bike", state = Folder.CLOSED), "Open again"); assertTrue(page.onAllNodes(hasText("Add") and hasClickAction()).fetchSemanticsNodes().isEmpty())
        shot("closed-page")
    }
}
