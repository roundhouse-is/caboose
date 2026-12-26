package app.caboose.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.folders.*
import app.caboose.data.AppDb
import app.caboose.mail.MailHub
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.Locale

/** What the person says of a bill closes the page that asked, or makes one bill of two, and Undo still brings the bill back. */
class BillUndoUiTest {
    @get:Rule val page = createAndroidComposeRule<ComponentActivity>()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dao = FolderDesk.dao(ctx); private val seed = BillsPageSeed(ctx); private var folder = 0L

    @Before fun clean(): Unit = runBlocking { Locale.setDefault(Locale.US); dao.clear(); FolderReadStatus.clear() }
    @After fun tidy(): Unit = runBlocking { dao.clear(); AppDb.get(ctx).mailReads().clear(); FolderReadStatus.clear(); MailHub.accounts(ctx).all.toList().forEach { MailHub.accounts(ctx).remove(it.id) } }

    private fun open(mode: BillsPageSeed.Mode, bill: String, copy: Boolean = false) {
        val step = runBlocking { folder = seed.folder(mode); if (copy) seed.copy(bill); seed.step(bill) }
        page.setContent { CabooseTheme("light") { FolderPage(folder, FolderSpot.bill(step)) {} } }
    }
    private fun tap(text: String) {
        page.waitUntil("$text is there", 10_000) { page.onAllNodes(hasText(text) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        page.onAllNodes(hasText(text) and hasClickAction()).onLast().let { runCatching { it.performScrollTo() }; it.performClick() }
    }
    private fun bills(name: String) = runBlocking { dao.entriesOnce(folder).filter { !it.gone && FolderBill.of(it)?.payee == name } }
    private fun until(what: String, test: () -> Boolean) = page.waitUntil(what, 10_000) { test() }

    @Test fun undoAfterNothingToPayBringsTheBillBack() {
        open(BillsPageSeed.Mode.CHECKS, "Dune Books")
        val before = bills("Dune Books")
        tap("Nothing to pay"); until("the bill is out") { bills("Dune Books").isEmpty() }
        tap("Undo"); until("the bill is back") { bills("Dune Books").isNotEmpty() }
        assertEquals(before, bills("Dune Books"))
    }

    @Test fun undoAfterSameBillPartsTheCopyFromItsBillAgain() {
        open(BillsPageSeed.Mode.CHECKS, "Fennel Dental", copy = true)
        fun asks() = bills("Fennel Dental").mapNotNull { FolderBill.of(it) }.count { it.join == BillJoin.ASK }
        tap("Same bill"); until("they are one bill") { asks() == 0 }
        tap("Undo"); until("the page asks again") { asks() == 1 }
    }

    @Test fun undoAfterSameBillIsThereWhenTheBillHasAQuestionOfItsOwn() {
        open(BillsPageSeed.Mode.CHECKS, "Stone Builders", copy = true)
        fun asks() = bills("Stone Builders").mapNotNull { FolderBill.of(it) }.count { it.join == BillJoin.ASK }
        tap("Same bill"); until("they are one bill") { asks() == 0 }
        page.waitUntil("the question of the bill is there", 10_000) { page.onAllNodes(hasText("What is the total?")).fetchSemanticsNodes().isNotEmpty() }
        tap("Undo"); until("the page asks again") { asks() == 1 }
    }

    @Test fun sameBillOnTheBillJoinsItsReceiptAndUndoPartsThemAgain() {
        val step = runBlocking { folder = seed.folder(BillsPageSeed.Mode.CHECKS); seed.receipt("Fennel Dental") }
        page.setContent { CabooseTheme("light") { FolderPage(folder, FolderSpot.bill(step)) {} } }
        fun asks() = bills("Fennel Dental").mapNotNull { FolderBill.of(it) }.count { it.join == BillJoin.ASK }
        tap("Same bill"); until("the receipt is that of the bill") { asks() == 0 }
        tap("Undo"); until("the page asks again") { asks() == 1 }
    }

    @Test fun aPartThatIsPaidLeavesTheRestAndUndoTakesItBack() {
        open(BillsPageSeed.Mode.CHECKS, "Fennel Dental")
        fun there(text: String) = page.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
        tap("I paid a part"); page.waitUntil("the field is there", 10_000) { page.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        page.onNode(hasSetTextAction()).performTextInput("50"); page.waitUntil("more than the bill is refused", 10_000) { there("That is more than") }
        page.onNode(hasSetTextAction()).performTextReplacement("20"); tap("Save")
        page.waitUntil("the page says what is left", 10_000) { there("20.00 of 48.50 paid") }
        tap("Undo"); page.waitUntil("the whole bill is open again", 10_000) { !there("20.00 of 48.50 paid") && there("48.50") }
        // The whole sum is no part: the bill is paid.
        tap("I paid a part"); page.waitUntil("the field is there again", 10_000) { page.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        page.onNode(hasSetTextAction()).performTextInput("48,50"); tap("Save"); page.waitUntil("the bill is paid", 10_000) { there("you said") }
    }

    @Test fun theQuestionIsAnsweredInAClosedFolderToo() {
        val step = runBlocking { folder = seed.folder(BillsPageSeed.Mode.CHECKS); seed.copy("Fennel Dental", 1) { it.copy(account = "FR1420041010050500013M02606") }; dao.setState(folder, Folder.CLOSED); seed.step("Fennel Dental") }
        page.setContent { CabooseTheme("light") { FolderPage(folder, FolderSpot.bill(step)) {} } }
        fun asks() = bills("Fennel Dental").mapNotNull { FolderBill.of(it) }.count { it.join == BillJoin.ASK }
        tap("Same bill"); until("they are one bill") { asks() == 0 }
        tap("Undo"); until("the page asks again") { asks() == 1 }
        tap("Not the same"); until("they are two bills") { asks() == 0 }
        assertEquals("nothing can be paid in a closed folder", 0, page.onAllNodes(hasText("I paid it") or hasText("Open in my bank app")).fetchSemanticsNodes().size)
    }
}
