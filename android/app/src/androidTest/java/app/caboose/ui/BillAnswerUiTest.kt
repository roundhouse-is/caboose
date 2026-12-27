package app.caboose.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.bills.*
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.FolderBill
import app.caboose.folders.FolderCare
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderMail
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

/**
 * The card of a bill after the bank app: one question, and It did not work under it. With `shots` as an instrumentation argument, the
 * question, the steps for the saved picture and the other ways are kept as pictures in light and dark, normal and largest text.
 */
class BillAnswerUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val db get() = AppDb.get(ctx)
    private val prefs get() = Prefs.get(ctx)
    private val chat = "bill-answer-ui"
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val now = 1_769_000_000_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var before: BankPick
    private val asks = "Did you pay it?"; private val not = "It did not work"
    private val line = "Caboose will try another way first next time."

    /** An app that opens and takes no files, so that the saved picture is the only way it has. */
    private val bank = BankPick("com.android.settings", "Nordbank")
    private val de = "DE71110220330123456789"
    private val raw = BillCode.make("Musterstrom", de, "84.30", "EUR", "RF18539007547034")
    private val bill = Bill(payee = "Musterstrom", account = de, amount = "84.30", currency = "EUR", reference = "RF18539007547034", due = "2026-12-28",
        marks = Marks(Mark.code, Mark.code, Mark.code, Mark.code, Mark.printed), raw = raw)

    @Before fun seed(): Unit = runBlocking {
        before = prefs.value.bank; prefs.update { it.copy(bank = bank) }
        db.dao().clearMessages(); db.dao().clearConversations(); db.bills().clear()
        db.dao().upsert(Conversation(chat, "Bill", now, now))
    }

    @After fun clean() {
        scope.cancel(); prefs.update { it.copy(bank = before) }
        runBlocking { db.dao().clearMessages(); db.dao().clearConversations(); db.bills().clear(); db.folders().clear() }
    }

    private fun desk() = BillDesk(ctx, scope, prefs, {}, { _, _ -> }) { BillDesk.Place(db, File(ctx.cacheDir, chat).apply { mkdirs() }, false, null, { null }) { it } }
    private fun put(n: BillNote): Long = runBlocking { db.dao().insert(n.copy(keepAsked = true, keepDone = true).row(chat, now, null)) }
    private fun note(id: Long) = runBlocking { BillNote.of(db.dao().message(id)!!)!! }
    private fun back(w: Way) = BillNote(bill, way = w, app = "Nordbank")

    /** The card of the message [id] as it is stored, so a tap shows what the person sees next. */
    private fun show(id: androidx.compose.runtime.LongState, theme: () -> String = { "light" }, scale: Float = 1f) {
        val desk = desk()
        page.setContent {
            val den = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(den.density, scale)) {
                CabooseTheme(theme()) {
                    val all by remember { db.dao().messages(chat) }.collectAsState(emptyList())
                    Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
                        all.firstOrNull { it.id == id.longValue }?.let { BillCardRow(it, desk, prefs, false) }
                    }
                }
            }
        }
    }
    private fun seen(text: String) = page.waitUntil(10_000) { page.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    private fun top(text: String) = page.onNodeWithText(text).fetchSemanticsNode().boundsInRoot

    @Test fun backFromTheBankAppTheCardAsksOnlyWhetherItIsPaid() {
        val ids = Way.entries.associateWith { put(back(it)) }
        val at = mutableLongStateOf(ids.getValue(Way.link)); show(at)
        for ((way, id) in ids) {
            page.runOnIdle { at.longValue = id }; page.waitForIdle()
            seen(asks)
            listOf("Yes", "No", "Did your bank app open with the details?", "Did Nordbank read the code from the saved picture?").forEach { page.onNodeWithText(it).assertDoesNotExist() }
            assertTrue("$way: Not yet is left of Paid", top("Not yet").left < top("Paid").left)
            assertTrue("$way: the small action is under the answers", top(not).top >= top("Paid").bottom)
            page.onNodeWithText(line).assertDoesNotExist()
            if (way == Way.saved) assertTrue("the steps stand above the question", top(BillSay.OPENS_EMPTY).bottom <= top(asks).top)
            else page.onNodeWithText(BillSay.OPENS_EMPTY).assertDoesNotExist()
        }
    }

    @Test fun itDidNotWorkOpensTheOtherWaysAndSaysWhatComesFirst() {
        val id = put(back(Way.picture)); show(mutableLongStateOf(id)); seen(not)
        page.onNodeWithText(not).performScrollTo().performClick()
        seen("Use one of these instead."); seen(line); seen("Save the code and open Nordbank"); seen("Not yet paid")
        assertEquals(setOf("${bank.id} picture"), prefs.value.bank.failed)
        page.onNodeWithText("Paid").performScrollTo().performClick()
        page.waitUntil(10_000) { note(id).paidOn != null }
        assertEquals("a way that did not work is not the one that worked", emptySet<String>(), prefs.value.bank.worked)
    }

    @Test fun aWayThatFailedWithAnotherBankAppIsOfferedForThisOne() {
        show(mutableLongStateOf(put(BillNote(bill, way = Way.saved, app = "Südbank", took = false))))
        seen("Save the code and open Nordbank")
        page.onNodeWithText("Try the saved picture again").assertDoesNotExist()
    }

    @Test fun thePromiseIsForTheBankAppThatTheCardWentTo() {
        val at = mutableLongStateOf(put(BillNote(bill, way = Way.picture, app = "Südbank", took = false, other = true))); show(at)
        seen("Use one of these instead."); page.onNodeWithText(line).assertDoesNotExist()
        val asked = put(BillNote(bill, way = Way.saved, app = "Südbank", other = true))
        page.runOnIdle { at.longValue = asked }; seen(asks); page.onNodeWithText(line).assertDoesNotExist()
        val same = put(back(Way.saved).copy(other = true))
        page.runOnIdle { at.longValue = same }; seen(line)
    }

    @Test fun withoutAnotherWayNothingIsPromised() {
        val id = put(back(Way.saved)); show(mutableLongStateOf(id)); seen(not)
        page.onNodeWithText(not).performScrollTo().performClick()
        seen("Then copy the details, or scan the code with a second device.")
        page.onNodeWithText(line).assertDoesNotExist()
    }

    @Test fun aLinkOnTheBillWithoutABankAppCanFailToo() {
        prefs.update { it.copy(bank = BankPick()) }
        val link = "https://payme.sk/2/p/PME?IBAN=SK6807200002891987426353&AM=84.30&CC=EUR&DT=20280430&MSG=Invoice&CN=Alice Payee"
        val id = put(BillNote(bill.copy(account = "SK6807200002891987426353", raw = link, link = link), way = Way.link, took = true)); show(mutableLongStateOf(id)); seen(not)
        page.onNodeWithText(not).performScrollTo().performClick()
        seen("Use one of these instead."); page.onNodeWithText(line).assertDoesNotExist()
        page.onNodeWithText("Open in my bank app").performScrollTo().performClick()
        seen("Which app is your bank?")
        assertEquals("no bank app was used, so nothing is noted", BankPick(), prefs.value.bank)
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** The bill of the card in Your bills. Gives the folder and the entry that says that it is paid. */
    private fun inYourBills(): Pair<Long, Long> = runBlocking {
        val folders = FolderDesk.dao(ctx); val at = System.currentTimeMillis() - 86_400_000; val i = FolderBill.Info(bill.payee!!, bill.amount!!, "EUR", bill.due!!, reference = bill.reference!!, section = "one_off", how = "model")
        val f = folders.insert(Folder(name = "Your bills", state = Folder.KEPT, kind = Folder.BILLS, createdAt = at, checkedAt = at, seenAt = at))
        val paper = folders.insertMail(FolderMail(folderId = f, account = "", box = "", uid = 0, sender = "", subject = bill.payee, at = at, text = "Bill", place = FolderMail.IN, readAt = at, paper = FolderMail.CAMERA))
        val step = folders.insertEntries(listOf(FolderEntry(folderId = f, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "Bill", sourceId = paper, at = at, plan = FolderBill.write(i)))).single()
        f to FolderCare(FolderDesk.work(ctx)).done(f, step)!!
    }
    private fun entries(f: Long) = runBlocking { FolderDesk.dao(ctx).entriesOnce(f) }

    private fun paidThere(scale: Float, size: String) {
        val (f, done) = inYourBills(); val theme = mutableStateOf("light"); val id = put(BillNote(bill)); show(mutableLongStateOf(id), { theme.value }, scale)
        page.waitUntil(10_000) { page.onAllNodesWithText("Noted in Your bills.", substring = true).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Copy details").assertDoesNotExist(); page.onNodeWithText("Pay ${bill.payee}").assertDoesNotExist(); page.onNodeWithText(bill.payee!!).assertExists()
        for (look in listOf("light", "dark")) { page.runOnIdle { theme.value = look }; page.waitForIdle(); page.onNodeWithText("Not paid after all").performScrollTo(); shot("android-bill-paid-there-$look-$size") }
        page.onNodeWithText("Not paid after all").performClick(); seen("Copy details")
        assertTrue("open in Your bills too", entries(f).none { it.id == done && !it.gone })
        page.onNodeWithText("Copy details").performScrollTo(); shot("android-bill-open-again-$size")
    }
    @Test fun paidInYourBillsClosesTheCard() = paidThere(1f, "normal")
    @Test fun paidInYourBillsClosesTheCardLargest() = paidThere(2f, "largest")

    private fun tour(scale: Float, size: String) {
        val question = put(back(Way.picture)); val steps = put(back(Way.saved))
        val theme = mutableStateOf("light"); val at = mutableLongStateOf(question)
        show(at, { theme.value }, scale)
        fun both(name: String, end: String) { for (look in listOf("light", "dark")) {
            page.runOnIdle { theme.value = look }; page.waitForIdle(); page.onNodeWithText(end).performScrollTo()
            shot("android-bill-$name-$look-$size")
        } }
        seen(asks); both("question", "Copy details")
        if (scale > 1f) both("question-top", asks)
        page.onNodeWithText(not).performScrollTo().performClick(); seen(line)
        both("not-worked", "Not yet paid")
        if (scale > 1f) both("not-worked-top", line)
        page.runOnIdle { at.longValue = steps }; seen(BillSay.OPENS_EMPTY)
        both("steps", "Copy details")
        if (scale > 1f) both("steps-top", asks)
    }
    @Test fun shotsNormal() = tour(1f, "normal")
    @Test fun shotsLargest() = tour(2f, "largest")
}
