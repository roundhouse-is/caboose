package app.caboose.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.letters.Letter
import app.caboose.letters.LetterCheck
import app.caboose.letters.LetterItem
import app.caboose.letters.LetterNote
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** The payment reminder letter card with Pay it and its amount line, and the compare card for several amounts. With `shots` as an instrumentation argument, each is kept as a picture in light and dark, normal and largest text. */
class LetterPayUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application
    private val db get() = AppDb.get(ctx)
    private val chat = "letter-pay-ui"
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val now = 1_769_000_000_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs get() = Prefs.get(ctx)

    private fun today() = LocalDate.now()
    private fun printed(d: LocalDate) = String.format("%02d.%02d.%d", d.dayOfMonth, d.monthValue, d.year)

    private fun note(compare: Boolean): LetterNote {
        val last = today().plusDays(26); val line = "Gesamtbetrag 84,30 EUR"; val bank = "IBAN DE89 3704 0044 0532 0130 00"
        val pages = listOf("Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt", "Bitte zahlen Sie die Rechnung bis ${printed(last)}.", line, bank)
        val text = LetterCheck.text(pages)
        val quote = "Bitte zahlen Sie die Rechnung bis ${printed(last)}."
        val items = if (compare) """{"kind":"do","words":"Pay the invoice","label":"pay","quote":"Bitte zahlen Sie 25,00 EUR Gebühr und 78,50 EUR Gesamtbetrag."}"""
        else """{"kind":"do","words":"Pay the invoice","label":"pay","last_day":"${last}","quote":"$quote"}"""
        val full = if (compare) listOf("Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt", "Bitte zahlen Sie 25,00 EUR Gebühr und 78,50 EUR Gesamtbetrag.", bank).joinToString("\n") else text
        val said = """{"sender":"Amt Beispielstadt","about":"It asks for payment.","items":[$items]}"""
        val l = LetterCheck.of(said, full, today(), "DE")!!
        return LetterNote(l, pays = true)
    }

    @Before fun seed(): Unit = runBlocking {
        db.dao().clearMessages(); db.dao().clearConversations(); db.bills().clear()
        db.dao().upsert(Conversation(chat, "Letter", now, now))
    }

    @After fun clean() {
        scope.cancel()
        runBlocking { db.dao().clearMessages(); db.dao().clearConversations(); db.bills().clear() }
    }

    private fun confirmed(): LetterNote {
        val n = note(false)
        return n.right(n.letter.asked.single(), "84.30 EUR")
    }

    private fun sure(): LetterNote {
        val money = LetterItem(LetterItem.MONEY, value = "84.30 EUR", quote = "Gesamtbetrag 84,30 EUR", label = "asked")
        return LetterNote(Letter("Amt Beispielstadt", says = "It asks for payment.", items = listOf(money)), pays = true)
    }

    private fun desk() = BillDesk(ctx, scope, prefs, {}, { _, _ -> }) { BillDesk.Place(db, File(ctx.cacheDir, "letter-pay-ui").apply { mkdirs() }, false, null, { null }) { it } }
    private fun letters(): LetterDesk {
        val place = BillDesk.Place(db, File(ctx.cacheDir, "letter-pay-ui").apply { mkdirs() }, false, null, { null }) { it }
        return LetterDesk(ctx, scope, prefs, {}, { place }, { _, _, _ -> false }, { _, _ -> false })
    }
    private fun put(n: LetterNote): Message = runBlocking { val id = db.dao().insert(n.row(chat, now, null)); db.dao().message(id)!! }
    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun thePaymentLetterShowsPayItAndTheAmountLine() {
        val m = put(note(false))
        page.setContent { CabooseTheme("light") { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { LetterCardRow(m, letters(), desk(), false) } } }
        page.waitUntil(5_000) { page.onAllNodesWithText("Pay it").fetchSemanticsNodes().isNotEmpty() }
        page.waitUntil(5_000) { page.onAllNodesWithText("Gesamtbetrag 84,30 EUR", substring = true).fetchSemanticsNodes().isNotEmpty() }
        page.waitUntil(5_000) { page.onAllNodesWithText("Confirm this amount", substring = true).fetchSemanticsNodes().isNotEmpty() }
        page.waitUntil(5_000) { page.onAllNodesWithText("Confirm €84.30").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("It asks for").assertDoesNotExist()
    }

    @Test fun anUnreadAmountShowsItsLineAndTypeTheAmount() {
        val pages = listOf("Bitte zahlen Sie 84, 30 EUR.")
        val said = """{"about":"A payment is due.","items":[{"kind":"do","words":"Pay the bill","label":"pay","quote":"Bitte zahlen Sie 84, 30 EUR."}]}"""
        val l = LetterCheck.of(said, LetterCheck.text(pages), today(), "DE")!!
        val m = put(LetterNote(l, pays = true))
        page.setContent { CabooseTheme("light") { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { LetterCardRow(m, letters(), desk(), false) } } }
        page.waitUntil(5_000) { page.onAllNodesWithText("Type the amount").fetchSemanticsNodes().isNotEmpty() }
        page.waitUntil(5_000) { page.onAllNodesWithText("Bitte zahlen Sie 84, 30 EUR.", substring = true).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("It is right").assertDoesNotExist()
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        val states = mutableListOf(mutableStateOf(put(note(false))), mutableStateOf(put(note(true))), mutableStateOf(put(confirmed())), mutableStateOf(put(sure())))
        val d = desk(); val l = letters()
        page.setContent {
            val den = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(den.density, scale)) {
                CabooseTheme(theme) {
                    Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
                        LetterCardRow(states[0].value, l, d, false)
                    }
                }
            }
        }
        page.waitUntil(5_000) { page.onAllNodesWithText("Pay it").fetchSemanticsNodes().isNotEmpty() }
        page.waitUntil(5_000) { page.onAllNodesWithText("Confirm this amount", substring = true).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Confirm €84.30").assertExists()
        shot("letter-confirm-one-$tag")
        shot("letter-pay-before-$tag")
        page.runOnIdle { states[0].value = states[1].value }
        page.waitUntil(5_000) { page.onAllNodesWithText("Compare this with your letter", substring = true).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("€25.00").assertExists()
        page.onNodeWithText("€78.50").assertExists()
        shot("letter-compare-$tag")
        page.runOnIdle { states[0].value = states[2].value }
        page.waitUntil(5_000) { page.onAllNodesWithText("It asks for €84.30.").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("It asks for payment.").assertDoesNotExist()
        page.onNodeWithText("Change amount").assertExists()
        page.onNodeWithText("Pay it").assertExists()
        shot("letter-pay-after-$tag")
        page.runOnIdle { states[0].value = states[3].value }
        page.waitUntil(5_000) { page.onAllNodesWithText("It asks for €84.30.").fetchSemanticsNodes().isNotEmpty() }
        page.waitUntil(5_000) { page.onAllNodesWithText("It asks for payment.").fetchSemanticsNodes().isNotEmpty() }
        shot("letter-sure-sentence-$tag")
    }

    @Test fun lightNormal() = tour("light", 1f, "light-normal")
    @Test fun darkNormal() = tour("dark", 1f, "dark-normal")
    @Test fun lightLargest() = tour("light", 2f, "light-largest")
    @Test fun darkLargest() = tour("dark", 2f, "dark-largest")

    @Test fun anEmptyCompareAmountHasNoItIsRight() {
        val compare = put(note(true))
        page.setContent { CabooseTheme("light") { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { LetterCardRow(compare, letters(), desk(), false) } } }
        page.waitUntil(5_000) { page.onAllNodesWithText("Compare this with your letter", substring = true).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("It is right").assertDoesNotExist()
    }

    @Test fun aSureAskedSumKeepsTheSentenceAboutTheLetter() {
        val money = LetterItem(LetterItem.MONEY, value = "84.30 EUR", quote = "Gesamtbetrag 84,30 EUR", label = "asked")
        val l = Letter("Amt Beispielstadt", says = "It asks for payment.", items = listOf(money))
        val m = put(LetterNote(l, pays = true))
        page.setContent { CabooseTheme("light") { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { LetterCardRow(m, letters(), desk(), false) } } }
        page.waitUntil(5_000) { page.onAllNodesWithText("It asks for €84.30.").fetchSemanticsNodes().isNotEmpty() }
        page.waitUntil(5_000) { page.onAllNodesWithText("It asks for payment.").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun aMissingPaySentenceHasNoPayIt() {
        val missing = LetterItem(LetterItem.DO, "Pay the invoice", quote = "Not on the paper.", label = "pay", doubt = LetterItem.MISSING)
        val l = Letter("Amt Beispielstadt", items = listOf(missing))
        val m = put(LetterNote(l, pays = true))
        page.setContent { CabooseTheme("light") { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { LetterCardRow(m, letters(), desk(), false) } } }
        page.waitUntil(5_000) { page.onAllNodesWithText("I did not find this sentence", substring = true).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Pay it").assertDoesNotExist()
    }
}
