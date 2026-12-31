package app.caboose.ui

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.bills.Bill
import app.caboose.bills.BillNote
import app.caboose.bills.Mark
import app.caboose.bills.Marks
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.mail.MailHub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs

/** Pictures of every screen of the page of Your bills, in the order of its design. One launch for each text size, light and dark inside it. */
class BillsPageShotsUiTest {
    @get:Rule val page = createAndroidComposeRule<ComponentActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation(); private val ctx = inst.targetContext
    private val dao = FolderDesk.dao(ctx); private val seed = BillsPageSeed(ctx)
    private var at by mutableStateOf(0L to ""); private var theme by mutableStateOf("light"); private var turn by mutableIntStateOf(0); private var tag = ""; private var sheet = false

    @Before fun clean(): Unit = runBlocking { Locale.setDefault(Locale.US); dao.clear(); FolderReadStatus.clear() }
    @After fun tidy(): Unit = runBlocking { scale(1f); dao.clear(); AppDb.get(ctx).mailReads().clear(); FolderReadStatus.clear(); MailHub.accounts(ctx).all.toList().forEach { MailHub.accounts(ctx).remove(it.id) } }

    private fun scale(v: Float) {
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("settings put system font_scale $v")).use { it.readBytes() }
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) { if (abs(ctx.resources.configuration.fontScale - v) < 0.05f) return; SystemClock.sleep(40) }
        error("font_scale $v did not come")
    }
    private fun shot(name: String, vararg looks: String = arrayOf("light", "dark")) = looks.forEach { t ->
        page.runOnIdle { theme = t }; page.waitForIdle(); runCatching { inst.uiAutomation.waitForIdle(400, 5_000) }; page.waitForIdle()
        // The screen shows a new look some frames after the page is idle. The bar on top is behind no sheet but the darkened ones.
        var b = inst.uiAutomation.takeScreenshot(); val end = SystemClock.uptimeMillis() + 5_000
        fun looks() = b.getPixel(b.width / 90, b.height * (if (sheet) 85 else 9) / 100).let { android.graphics.Color.luminance(it) > 0.5f } == (t == "light")
        while (!looks() && SystemClock.uptimeMillis() < end) { SystemClock.sleep(40); b = inst.uiAutomation.takeScreenshot() }
        check(looks()) { "$name is not $t" }
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-$name-$tag-$t.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun there(text: String) = page.onAllNodes(hasText(text, substring = true, ignoreCase = true) or hasContentDescription(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun waits(text: String) = page.waitUntil("$text is there", 10_000) { there(text) }
    private fun tap(text: String) { waits(text); page.onAllNodes(hasClickAction() and (hasText(text, substring = true) or hasContentDescription(text, substring = true) or hasAnyDescendant(hasText(text) or hasContentDescription(text)))).onLast().let { runCatching { it.performScrollTo() }; it.performClick() }; page.waitForIdle() }
    private fun down(text: String) { page.onAllNodes(hasText(text, substring = true, ignoreCase = true)).onLast().performScrollTo(); page.waitForIdle() }
    private fun back() { page.onAllNodesWithContentDescription("Back to Your bills").onLast().performClick(); page.waitForIdle() }
    private fun open(mode: BillsPageSeed.Mode, bill: String? = null): Unit = runBlocking { val id = seed.folder(mode); page.runOnIdle { at = id to (bill?.let { "bill:${runBlocking { seed.step(it) }}" }.orEmpty()); turn++ }; page.waitForIdle() }

    private fun all(size: Float, name: String) {
        tag = name; scale(size)
        page.runOnUiThread { page.activity.enableEdgeToEdge() }
        page.setContent { CabooseTheme(theme) { val (id, spot) = at; if (id > 0) key(id, turn) { Box(id, spot) } } }
        open(BillsPageSeed.Mode.PAGE); waits("Mail checked today"); shot("01-page")
        for ((n, s) in listOf("not counted", "All bills", "Mail checked").withIndex()) { down(s); shot("01-page-${n + 2}") }
        tap("All bills"); waits("Taxes & fines"); shot("02-all"); down("Taxes & fines"); shot("02-all-2"); back()
        tap("3 senders"); waits("Are these bills?"); shot("06-ask"); tap("It is a bill: Willow Vet"); tap("Not a bill: Harbour Choir"); waits("Willow Vet is a bill")
        runBlocking { seed.read(dao.mailsOnce(at.first).first { it.senderName == "Willow Vet" }.id) }; waits("Add the day"); shot("07-asked"); tap("Add the day"); waits("Until when"); shot("09-day"); back(); back()
        open(BillsPageSeed.Mode.PAGE, "Fern Street Garage"); waits("What is the total?"); shot("08-amount"); back()
        for ((n, b) in listOf("10-upi" to "Bluebird Mobile", "11-link" to "Lakeside Storage", "12-reminder" to "Alder Dental", "13-taken" to "Tidewater Internet")) { open(BillsPageSeed.Mode.PAGE, b); waits("Papers"); shot(n); down("Papers"); shot("$n-2"); back() }
        open(BillsPageSeed.Mode.PAGE); tap("Mail checked"); waits("Where to look"); sheet = true; shot("16-where"); down("until you close Your bills"); shot("16-where-2"); sheet = false; tap("Read, but no bill"); page.waitForIdle(); shot("18-no-bill"); back()
        page.onNodeWithText("Add").performClick(); waits("Add to Your bills"); sheet = true; shot("17-add"); sheet = false; inst.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); page.waitForIdle()
        open(BillsPageSeed.Mode.STARTED); waits("No bill yet"); shot("03-started")
        open(BillsPageSeed.Mode.HALFWAY); waits("so far"); shot("04-halfway"); down("StreamBox"); shot("04-halfway-2")
        open(BillsPageSeed.Mode.DONE); waits("All read"); shot("05-done"); down("Have a look"); shot("05-done-2"); tap("Look at them"); waits("Older bills"); shot("05-old"); tap("Birch Joinery"); waits("Not paid yet"); shot("05-old-bill"); back()
        open(BillsPageSeed.Mode.NOTHING); waits("No bills in your mail"); shot("14-nothing")
        open(BillsPageSeed.Mode.NO_MAIL); waits("Find your bills"); above(); shot("15-no-mail"); down("Add a bill"); shot("15-no-mail-2")
    }
    /** What the server sees is read before a mailbox can be turned on. */
    private fun above() = assertTrue("the words stand under the mailboxes", page.onNodeWithText(BILLS_MAIL).getUnclippedBoundsInRoot().bottom <= page.onAllNodes(isToggleable()).onFirst().getUnclippedBoundsInRoot().top)
    @Composable private fun Box(id: Long, spot: String) = FolderPage(id, spot) {}

    /** The page that looks for a mail, with two mails in place of a mail server. */
    /** The bills of a mail that the person said is paid: the page asks which, and the page of each one has no way to pay before the answer. */
    private fun asked(size: Float, name: String) {
        tag = name; scale(size)
        page.runOnUiThread { page.activity.enableEdgeToEdge() }
        page.setContent { CabooseTheme(theme) { val (id, spot) = at; if (id > 0) key(id, turn) { Box(id, spot) } } }
        open(BillsPageSeed.Mode.ASKED); waits("Have a look"); down("66.00"); shot("19-asked"); down("not counted"); shot("19-asked-2")
        tap("84.00"); waits("Not paid yet"); assertTrue(!there("bank app") && !there("Other ways")); shot("20-asked-bill")
        tap("I paid it"); waits("Paid 12 Dec"); shot("20-asked-paid")
        // The notice of the other one opens its page, with the question.
        runBlocking { dao.entriesOnce(at.first).first { FolderBill.of(it)?.amount == "66.00" }.id }.let { step -> page.runOnIdle { at = at.first to FolderSpot.bill(step); turn++ } }; waits("Gas, November"); waits("Not paid yet")
    }
    /** A plain bill is to pay next, and each reason to look at a sum has its own sentence. */
    private fun checks(size: Float, name: String) {
        tag = name; scale(size)
        page.runOnUiThread { page.activity.enableEdgeToEdge() }
        page.setContent { CabooseTheme(theme) { val (id, spot) = at; if (id > 0) key(id, turn) { Box(id, spot) } } }
        open(BillsPageSeed.Mode.CHECKS); waits("Have a look"); shot("21-page"); down("not counted"); shot("21-page-2")
        for ((n, bill, says) in listOf(Triple("21-plain", "Fennel Dental", "Papers"), Triple("22-readings", "Marsh Energy", "two different totals"), Triple("23-currency", "Cliff Telecom", "two different currencies"), Triple("24-totals", "Stone Builders", "more than one total"), Triple("29-sums", "Oak Kennels", "more than one sum"), Triple("25-several", "Vale Water", "more than one payment"), Triple("26-account", "Reed Insurance", "two different accounts"), Triple("27-credit", "Dune Books", "credit note"), Triple("28-collected", "Moor Gym", "taken from your account"))) { open(BillsPageSeed.Mode.CHECKS, bill); waits(says); shot(n) }
        open(BillsPageSeed.Mode.CHECKS); runBlocking { seed.copy("Fennel Dental"); seed.step("Fennel Dental") }.let { step -> page.runOnIdle { at = at.first to FolderSpot.bill(step); turn++ } }
        waits("the same day to pay by"); shot("30-copy"); down("Same bill"); shot("30-copy-2"); tap("Same bill"); waits("joined to the bill"); shot("30-joined")
        fun ask(says: String, shot: String, seed: suspend () -> Long) { open(BillsPageSeed.Mode.CHECKS); runBlocking { seed() }.let { step -> page.runOnIdle { at = at.first to FolderSpot.bill(step); turn++ } }; waits(says); shot(shot); down("Same bill"); shot("$shot-2") }
        // The receipt of a bill.
        ask("for the same amount.", "31-receipt") { seed.receipt("Fennel Dental") }
    }
    /** A paper with the number of a bill and another sum, day or account: the page says what differs, and with another account nothing can be paid before the answer. */
    private fun differs(size: Float, name: String) {
        tag = name; scale(size); val prefs = Prefs.get(ctx); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val desk = BillDesk(ctx, scope, prefs, {}, { _, _ -> }) { BillDesk.Place(AppDb.get(ctx), File(ctx.cacheDir, "chat"), false, null, { null }) { it } }
        page.runOnUiThread { page.activity.enableEdgeToEdge() }; var card by mutableStateOf<Message?>(null)
        page.setContent { CabooseTheme(theme) { val c = card; val (id, spot) = at
            if (c != null) Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp)) { BillCardRow(c, desk, prefs, false) }
            else if (id > 0) key(id, turn) { Box(id, spot) } } }
        fun ways() = listOf("Open in my bank app", "Show the code", "Copy details").filter(::there)
        fun step() = runBlocking { seed.step("Fennel Dental") }
        fun go(spot: String) { page.runOnIdle { at = at.first to spot; turn++ }; page.waitForIdle() }
        fun ask(change: (FolderBill.Info) -> FolderBill.Info): Long { open(BillsPageSeed.Mode.CHECKS); val old = step(); runBlocking { seed.copy("Fennel Dental", 1, change) }; go(FolderSpot.bill(step())); waits("Is this the same bill?"); return old }
        ask { it.copy(amount = "52.00") }; waits("but another amount."); shot("33-sum"); down("Same bill"); shot("33-sum-2")
        ask { it.copy(due = "2027-01-12") }; waits("but another day to pay by."); shot("33-day"); down("Same bill"); shot("33-day-2")
        val old = ask { it.copy(account = "FR1420041010050500013M02606") }; waits("Check it before you pay."); shot("33-account"); down("I paid it"); shot("33-account-2"); assertEquals(emptyList<String>(), ways())
        go(FolderSpot.bill(old)); waits("Is this the same bill?"); shot("33-account-other"); down("I paid it"); assertEquals(emptyList<String>(), ways())
        go(""); waits("Look at it"); down("Look at it"); shot("33-account-row"); assertTrue(!there("Pay Fennel Dental"))
        // The card of the older bill in a chat waits for the same answer.
        val paper = runBlocking { dao.entriesOnce(at.first).first { it.id == old }.sourceId }
        val bill = Bill(payee = "Fennel Dental", account = "DE89370400440532013000", amount = "48.50", currency = "EUR", due = "2026-12-30", marks = Marks(Mark.sum, Mark.sum, Mark.sum, Mark.sum, Mark.printed))
        page.runOnIdle { card = BillNote(bill, keepAsked = true, keepDone = true, keptIn = at.first, keptPaper = paper).row("chat", 0, null).copy(id = 1) }
        waits("Another paper may be about this bill"); shot("33-card"); assertEquals(emptyList<String>(), ways())
        page.runOnIdle { card = null }; go(FolderSpot.bill(step())); tap("Same bill"); waits("joined to the bill"); waits("New account. Last time it ended in 000."); waits("Open in my bank app"); shot("33-account-same")
        // Where the account is copied or shown as a code, the same warning stands beside it.
        fun warned() = page.waitUntil("the warning stands beside the account", 10_000) { page.onAllNodesWithText("New account. Last time it ended in 000. Call them on a number you already have.").fetchSemanticsNodes().size == 2 }
        fun shut() { inst.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); page.waitForIdle() }
        page.noMessage()
        down("Copy details"); tap("Copy details"); waits("Copy one field at a time"); warned(); sheet = true; shot("35-copy"); sheet = false; shut()
        // The code is on white in both looks, for the camera.
        down("Show the code"); tap("Show the code"); waits("For a second device."); warned(); shot("35-code", "light"); shut()
        page.runOnIdle { card = BillNote(bill, keepAsked = true, keepDone = true, keptIn = at.first, keptPaper = paper).row("chat", 0, null).copy(id = 1) }; waits("Open in my bank app")
        // The older bill is paid. Its receipt names no account, and still nothing is paid into the new one before the answer.
        fun joined(i: FolderBill.Info) = i.copy(join = BillJoin.SAME, into = i.ask, ask = 0)
        fun follow(vararg later: (FolderBill.Info) -> FolderBill.Info) { page.runOnIdle { card = null }; open(BillsPageSeed.Mode.CHECKS); runBlocking { seed.follow("Fennel Dental", *later) }; go(FolderSpot.bill(step())) }
        val other = "FR1420041010050500013M02606"
        follow({ joined(it).copy(paper = BillPaper.RECEIPT, kind = BillPaper.RECEIPT, due = "", account = "", paid = "2026-12-12") }, { it.copy(account = other) })
        waits("Check it before you pay."); shot("34-paid"); down("I paid it"); shot("34-paid-2"); assertEquals(emptyList<String>(), ways())
        go(""); waits("Have a look"); while (!there("May be the same bill")) tap(" more"); down("May be the same bill"); shot("34-paid-row"); assertTrue(!there("Pay Fennel Dental"))
        val last = runBlocking { val s = seed.step("Fennel Dental"); dao.entriesOnce(at.first).first { it.id == s }.sourceId }
        page.runOnIdle { card = BillNote(bill.copy(account = other), keepAsked = true, keepDone = true, keptIn = at.first, keptPaper = last).row("chat", 0, null).copy(id = 1) }
        waits("Another paper may be about this bill"); shot("34-paid-card"); assertEquals(emptyList<String>(), ways())
        // The question is about the sum, and a third paper names another account.
        follow({ it.copy(amount = "52.00") }, { it.copy(account = other) }); go(FolderSpot.bill(runBlocking { dao.entriesOnce(at.first).first { FolderBill.of(it)?.amount == "52.00" }.id }))
        waits("Is this the same bill?"); down("You can pay after your answer."); shot("34-waits"); assertEquals(emptyList<String>(), ways())
        // The first account is back after another one: it is not called new.
        follow({ joined(it).copy(account = other) }, { joined(it).copy(kind = BillJoin.REMINDER, due = "2027-01-12") })
        waits("Another paper of this bill names another account."); shot("34-back"); assertTrue(!there("New account."))
        scope.cancel()
    }
    /** A part of a bill is paid: by a receipt, and by the word of the person. */
    private fun parts(size: Float, name: String) {
        tag = name; scale(size); val prefs = Prefs.get(ctx); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val desk = BillDesk(ctx, scope, prefs, {}, { _, _ -> }) { BillDesk.Place(AppDb.get(ctx), File(ctx.cacheDir, "chat"), false, null, { null }) { it } }
        page.runOnUiThread { page.activity.enableEdgeToEdge() }; var card by mutableStateOf<Message?>(null)
        page.setContent { CabooseTheme(theme) { val c = card; val (id, spot) = at
            if (c != null) Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp)) { BillCardRow(c, desk, prefs, false) }
            else if (id > 0) key(id, turn) { Box(id, spot) } } }
        open(BillsPageSeed.Mode.CHECKS); val bill = runBlocking { seed.step("Fennel Dental").also { seed.follow("Fennel Dental", { it.copy(amount = "20.00", paper = BillPaper.RECEIPT, kind = BillPaper.RECEIPT, due = "", account = "", paid = "2026-12-12") }) } }
        page.runOnIdle { at = at.first to FolderSpot.bill(bill); turn++ }; waits("Is this the same bill?"); shot("60-receipt"); down("Same bill"); shot("60-receipt-2")
        tap("Same bill"); waits("20.00 of 48.50 paid"); shot("60-receipt-joined")
        open(BillsPageSeed.Mode.CHECKS); val other = runBlocking { seed.step("Fennel Dental").also { seed.follow("Fennel Dental", { it.copy(amount = "20.00", currency = "USD", paper = BillPaper.RECEIPT, kind = BillPaper.RECEIPT, due = "", account = "", paid = "2026-12-12") }) } }
        page.runOnIdle { at = at.first to FolderSpot.bill(other); turn++ }; waits("Is this the same bill?"); down("Same bill"); tap("Same bill"); waits("nothing is taken off"); shot("63-dollars")
        open(BillsPageSeed.Mode.CHECKS, "Fennel Dental"); down("I paid a part"); shot("61-ways"); tap("I paid a part"); waits("How much did you pay?"); page.onNode(hasSetTextAction()).performTextInput("90"); waits("That is more than"); shot("61-more")
        page.onNode(hasSetTextAction()).performTextReplacement("20"); inst.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); tap("Save"); waits("20.00 of 48.50 paid"); shot("61-part"); down("Papers"); shot("61-part-2")
        tap("More for this bill"); waits("Take back the part you paid"); sheet = true; shot("61-menu"); sheet = false; inst.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        page.runOnIdle { at = at.first to ""; turn++ }; waits("Have a look"); shot("61-page"); down("20.00 of 48.50 paid"); shot("61-row")
        val step = runBlocking { seed.step("Fennel Dental") }; val paper = runBlocking { dao.entriesOnce(at.first).first { it.id == step }.sourceId }
        page.runOnIdle { card = BillNote(Bill(payee = "Fennel Dental", account = "DE89370400440532013000", amount = "48.50", currency = "EUR", due = "2026-12-30", marks = Marks(Mark.sum, Mark.sum, Mark.sum, Mark.sum, Mark.printed)), keepAsked = true, keepDone = true, keptIn = at.first, keptPaper = paper).row("chat", 0, null).copy(id = 1) }
        waits("Pay what is left"); assertTrue("the whole sum can still be paid", listOf("Open in my bank app", "Show the code", "Copy details").none(::there)); shot("61-card")
        val note = BillNote.of(card!!)!!; page.runOnIdle { card = note.copy(bill = note.bill.copy(amount = "28.50"), rest = true).row("chat", 0, null).copy(id = 1) }; waits("Open in my bank app"); shot("61-card-left")
        runBlocking { FolderDesk.work(ctx).partBack(at.first, step) }; waits("was taken back"); waits("Pay the whole sum"); shot("61-card-back")
        tap("More"); waits("Remind me"); assertTrue("a part closes the card of the whole bill", !there("I paid it")); assertTrue("the old sum can still be paid", !there("Open in my bank app"))
        scope.cancel()
    }
    /** What is no bill in Your bills offers no payment on its card in the chat, and Undo brings the payment back. */
    private fun none(size: Float, name: String) {
        tag = name; scale(size); val prefs = Prefs.get(ctx); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val desk = BillDesk(ctx, scope, prefs, {}, { _, _ -> }) { BillDesk.Place(AppDb.get(ctx), File(ctx.cacheDir, "chat"), false, null, { null }) { it } }
        page.runOnUiThread { page.activity.enableEdgeToEdge() }; var card by mutableStateOf<Message?>(null)
        page.setContent { CabooseTheme(theme) { card?.let { c -> Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp)) { BillCardRow(c, desk, prefs, false) } } } }
        open(BillsPageSeed.Mode.CHECKS)
        val paper = runBlocking { val s = seed.step("Fennel Dental"); dao.entriesOnce(at.first).first { it.id == s }.sourceId }
        val note = BillNote(Bill(payee = "Fennel Dental", account = "DE89370400440532013000", amount = "48.50", currency = "EUR", due = "2026-12-30", marks = Marks(Mark.sum, Mark.sum, Mark.sum, Mark.sum, Mark.printed)), keepAsked = true, keepDone = true, keptIn = at.first, keptPaper = paper)
        fun put(n: BillNote) = page.runOnIdle { card = n.row("chat", 0, null).copy(id = 1) }
        put(note); waits("Open in my bank app")
        val said = runBlocking { BillPaid.none(ctx, note) }; put(said); waits("Not a bill, as you said."); waits("Undo"); shot("70-none")
        assertEquals(emptyList<String>(), listOf("Open in my bank app", "Show the code", "Copy details", "I paid it").filter(::there))
        put(runBlocking { BillPaid.back(ctx, said) }); waits("Open in my bank app"); assertTrue(!there("Not a bill, as you said."))
        scope.cancel()
    }
    /** A card in a chat waits for this answer, so a closed folder takes it too. */
    private fun closed(size: Float, name: String) {
        tag = name; scale(size)
        page.runOnUiThread { page.activity.enableEdgeToEdge() }
        page.setContent { CabooseTheme(theme) { val (id, spot) = at; if (id > 0) key(id, turn) { Box(id, spot) } } }
        open(BillsPageSeed.Mode.CHECKS); val step = runBlocking { seed.copy("Fennel Dental", 1) { it.copy(account = "FR1420041010050500013M02606") }; dao.setState(at.first, Folder.CLOSED); seed.step("Fennel Dental") }
        page.runOnIdle { at = at.first to FolderSpot.bill(step); turn++ }; waits("Is this the same bill?"); shot("62-closed"); down("Same bill"); shot("62-closed-2"); tap("Same bill"); waits("joined to the bill"); shot("62-closed-joined")
    }
    /** Is it the same bill as a medical one? While the lock is shut neither page names the treatment or opens a paper. */
    private fun medical(size: Float, name: String) {
        tag = name; scale(size); val prefs = Prefs.get(ctx); val before = prefs.value.lockOn
        fun shell(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes() }
        shell("locksettings set-pin 1379")
        try {
            check(AppLock.hasScreenLock(ctx)) { "this phone took no screen lock" }
            prefs.update { it.copy(lockOn = true) }; AppLock.forgetOpen()
            page.runOnUiThread { page.activity.enableEdgeToEdge() }
            page.setContent { CabooseTheme(theme) { val (id, spot) = at; if (id > 0) key(id, turn) { Box(id, spot) } } }
            open(BillsPageSeed.Mode.CHECKS); val (bill, letter) = runBlocking { seed.medical() }
            fun go(step: Long) { page.runOnIdle { at = at.first to FolderSpot.bill(step); turn++ }; waits("Is this the same bill?") }
            fun shut(what: String) { waits("Unlock to open the papers"); assertTrue("$what names the treatment", !there("treatment")); assertTrue("$what opens a paper", !there("Bill of ")) }
            go(letter); shut("the letter"); waits("The account is another one. Check it before you pay."); shot("35-medical-letter"); down("Same bill"); shot("35-medical-letter-2"); down("Unlock to open the papers"); shot("35-medical-letter-3")
            go(bill); shut("the bill"); shot("35-medical-bill")
            page.runOnIdle { at = at.first to ""; turn++ }; waits("Invoices you sent"); down("Invoices you sent"); tap("Invoices you sent"); waits("Others pay these to you"); waits("187.40"); shot("35-medical-sent"); assertTrue("the invoice that was sent names somebody", !there("Ann Muster") && !there("From Alder"))
            page.runOnIdle { AppLock.unlock(ctx) }; go(letter); waits("Is this about the same treatment?"); down("Papers"); assertTrue(!there("Unlock to open the papers")); page.runOnIdle { AppLock.forgetOpen() }
            // The person answers, and the letter is a bill of its own section.
            go(letter); tap("Not the same"); page.waitUntil("its papers are open", 10_000) { !there("Unlock to open the papers") }
        } finally { shell("locksettings clear --old 1379"); prefs.update { it.copy(lockOn = before) }; AppLock.forgetOpen() }
    }
    /** An invoice that the person may have sent: the question, both answers and the way back, and a bill that names nobody. */
    private fun sent(size: Float, name: String) {
        tag = name; scale(size)
        page.runOnUiThread { page.activity.enableEdgeToEdge() }
        page.setContent { CabooseTheme(theme) { val (id, spot) = at; if (id > 0) key(id, turn) { Box(id, spot) } } }
        open(BillsPageSeed.Mode.SENT); waits("Have a look"); waits("12,450.00"); shot("36-page"); down("not counted"); shot("36-page-2"); down("Invoices you sent"); waits("1 invoice, nothing to pay"); shot("36-page-3")
        open(BillsPageSeed.Mode.SENT, "Beispiel Studio OU"); waits("Did you send this invoice?"); assertTrue(!there("bank app") && !there("Other ways")); shot("37-question"); down("Yes, I sent it"); shot("37-question-2")
        tap("No, I have to pay it"); waits("Pay by ${FolderBill.day(BillsPageSeed.SENT_DUE, LocalDate.now())}"); shot("37-no"); tap("Undo"); waits("Did you send this invoice?")
        tap("Did you send this invoice?"); tap("Yes, I sent it"); waits("2 invoices, nothing to pay"); assertTrue(!there("Did you send this invoice?")); page.noMessage(); down("Invoices you sent"); tap("Invoices you sent"); waits("From Beispiel Studio OU"); shot("38-sent")
        page.onAllNodesWithContentDescription("The invoice to Muster GmbH is a bill I have to pay").onFirst().performScrollTo().performClick(); waits("it is a bill to pay"); shot("38-sent-back"); back(); waits("Beispiel Studio OU")
        open(BillsPageSeed.Mode.SENT, ""); waits("Caboose could not read who it is from"); shot("39-nameless"); down("Other ways"); shot("39-nameless-2")
        open(BillsPageSeed.Mode.SENT, "Harbour Print"); waits("Do you have to pay this?"); waits("This may be paid already."); assertTrue(!there("bank app")); shot("41-paid-already"); down("I have to pay it"); shot("41-paid-already-2")
        tap("I have to pay it"); waits("it is a bill to pay"); open(BillsPageSeed.Mode.SENT, "Harbour Print"); tap("It is paid"); waits("marked paid")
        open(BillsPageSeed.Mode.SENT, "Gable Roofing"); waits("12,450.00"); shot("40-large"); tap("More for this bill"); waits("I sent this invoice"); sheet = true; shot("40-menu"); sheet = false; tap("I sent this invoice"); waits("2 invoices, nothing to pay")
    }
    /** An answer about one bill counts for the others of the company: the receipt, the bill that follows, its menu and the way back. */
    private fun answers(size: Float, name: String) {
        tag = name; scale(size)
        page.runOnUiThread { page.activity.enableEdgeToEdge() }
        page.setContent { CabooseTheme(theme) { val (id, spot) = at; if (id > 0) key(id, turn) { Box(id, spot) } } }
        open(BillsPageSeed.Mode.ANSWERS, "Riverside Energy"); tap("There is no day"); waits("Also for 2 other bills of Riverside Energy"); shot("50-receipt")
        tap("91.20"); waits("as you said for another bill of Riverside Energy"); shot("51-follows"); tap("More for this bill"); waits("Take back your answer"); sheet = true; shot("51-menu"); sheet = false
        tap("Take back your answer"); waits("your answer is taken back"); shot("51-back"); tap("Undo"); waits("as you said for another bill of Riverside Energy")
        open(BillsPageSeed.Mode.ANSWERS, "Moor Gym"); tap("It is taken by itself"); waits("Also for 1 other bill of Moor Gym"); shot("52-taken")
        open(BillsPageSeed.Mode.ANSWERS, "Dune Books"); tap("Nothing to pay"); waits("Also for 1 other bill of Dune Books"); shot("53-nothing")
        page.runOnIdle { at = at.first to ""; turn++ }; tap("Mail checked"); waits("Where to look"); tap("Read, but no bill"); waits("Nothing to pay, as you said"); shot("53-no-bill")
        page.onAllNodesWithContentDescription("More for Your bill").onLast().performScrollTo().performClick(); waits("Take back your answer"); sheet = true; shot("53-menu"); sheet = false; tap("Take back your answer"); waits("your answer is taken back"); shot("53-back"); tap("Undo"); page.waitUntil("both are none again", 10_000) { page.onAllNodesWithContentDescription("More for Your bill").fetchSemanticsNodes().size == 2 }
    }
    /** The older bill is named on its card, and a sum without a currency stands by itself and opens the bill where it is typed. */
    private fun names(size: Float, name: String) {
        tag = name; scale(size)
        page.runOnUiThread { page.activity.enableEdgeToEdge() }
        page.setContent { CabooseTheme(theme) { val (id, spot) = at; if (id > 0) key(id, turn) { Box(id, spot) } } }
        open(BillsPageSeed.Mode.NAMES); waits("Is this paid?"); waits("Nordlicht Strom"); down("Is this paid?"); shot("60-older"); down("It is paid"); shot("60-older-2"); down("currency not read"); shot("61-coinless")
        tap("currency not read"); waits("Add the currency"); shot("62-coinless-bill"); tap("Add the currency"); waits("Which currency is it?"); page.onNodeWithContentDescription("The currency, three letters").performTextInput("eur"); shot("62-currency")
        page.onNodeWithText("Save").performScrollTo().performClick(); waits("currency EUR saved"); waits("The currency: you typed it."); waits("Paid 11 Dec"); shot("62-saved")
    }
    /** A bill that names nobody gets a name, is called no bill and stands where it can come back, and two ways of writing one company are asked about. */
    private fun noBill(size: Float, name: String) {
        tag = name; scale(size)
        page.runOnUiThread { page.activity.enableEdgeToEdge() }
        page.setContent { CabooseTheme(theme) { val (id, spot) = at; if (id > 0) key(id, turn) { Box(id, spot) } } }
        open(BillsPageSeed.Mode.NAMES, ""); waits("Nobody could read whom this bill is from."); shot("63-nameless"); tap("Add the name"); waits("Whom is this bill from?")
        page.onNodeWithContentDescription("The name of the bill").performTextInput("Harbour Works"); shot("64-name"); page.onNodeWithText("Save").performScrollTo().performClick(); waits("named Harbour Works"); waits("You typed the name."); shot("64-named")
        tap("More for this bill"); waits("It leaves your bills and the sums"); sheet = true; shot("65-menu"); sheet = false; tap("Not a bill"); waits("It is under Read, but no bill"); shot("65-gone"); assertTrue(!there("currency not read"))
        page.noMessage(); tap("Mail checked"); waits("Where to look"); tap("Read, but no bill"); waits("Not a bill, as you said."); shot("66-no-bill")
        open(BillsPageSeed.Mode.NAMES); waits("Have a look"); down("Harbour Print"); assertTrue(!there("Harbour Print Limited")); shot("67-twice-row")
        open(BillsPageSeed.Mode.NAMES, "Harbour Print Limited"); waits("Is this the same bill?"); assertTrue(there("Harbour Print Limited")); shot("67-twice"); down("Not the same"); shot("67-twice-2"); tap("Same bill"); waits("joined to the bill"); shot("67-joined")
    }
    @Test fun noBillNormal() = noBill(1f, "normal")
    @Test fun noBillLargest() = noBill(2f, "large")
    @Test fun namesNormal() = names(1f, "normal")
    @Test fun namesLargest() = names(2f, "large")
    @Test fun answersNormal() = answers(1f, "normal")
    @Test fun answersLargest() = answers(2f, "large")
    @Test fun sentNormal() = sent(1f, "normal")
    @Test fun sentLargest() = sent(2f, "large")
    @Test fun medicalNormal() = medical(1f, "normal")
    @Test fun medicalLargest() = medical(2f, "large")
    @Test fun cardNoneNormal() = none(1f, "normal")
    @Test fun cardNoneLargest() = none(2f, "large")
    @Test fun partsNormal() = parts(1f, "normal")
    @Test fun partsLargest() = parts(2f, "large")
    @Test fun closedNormal() = closed(1f, "normal")
    @Test fun closedLargest() = closed(2f, "large")
    @Test fun differsNormal() = differs(1f, "normal")
    @Test fun differsLargest() = differs(2f, "large")
    @Test fun checksNormal() = checks(1f, "normal")
    @Test fun checksLargest() = checks(2f, "large")
    @Test fun askedNormal() = asked(1f, "normal")
    @Test fun askedLargest() = asked(2f, "large")
    @Test fun normal() = all(1f, "normal")
    @Test fun largest() = all(2f, "large")
}
