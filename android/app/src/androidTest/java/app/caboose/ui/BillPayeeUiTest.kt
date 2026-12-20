package app.caboose.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.bills.*
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * A bill from a payee not yet kept asks once on its card. Keep stores the payee and account, Not now stores nothing, and a changed account
 * warns only against a kept payee. The Kept payees list in Library lets the person remove one. With `shots` as an instrumentation argument,
 * the card with the question and the list are kept as pictures in light and dark, normal and largest text.
 */
class BillPayeeUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application
    private val db get() = AppDb.get(ctx)
    private val dao get() = db.bills()
    private val chat = "bill-payee-ui"
    private val de = "DE71110220330123456789"; private val other = "DE89370400440532013000"
    private val payee = "Musterstrom"
    private val question = "Keep Musterstrom and this account for next time?"
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val now = 1_769_000_000_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs get() = Prefs.get(ctx)

    private fun bill(account: String = de, name: String = payee) = Bill(
        payee = name, account = account, amount = "84.30", currency = "EUR", reference = "RF18539007547034", due = "2026-12-28",
        marks = Marks(Mark.code, Mark.code, Mark.code, Mark.code, Mark.printed), raw = BillCode.make(name, account, "84.30", "EUR", "RF18539007547034"),
    )

    private fun row(name: String, account: String, at: Long) = BillRow(payee = name, account = account, amount = "84.30", currency = "EUR", reference = "RF18539007547034", due = "2026-12-28", at = at, chat = chat)

    @Before fun seed(): Unit = runBlocking {
        db.dao().clearMessages(); db.dao().clearConversations(); dao.clear()
        db.dao().upsert(Conversation(chat, "Bill", now, now))
    }

    @After fun clean() {
        scope.cancel()
        runBlocking { db.dao().clearMessages(); db.dao().clearConversations(); dao.clear() }
    }

    private fun desk() = BillDesk(ctx, scope, prefs, {}, { _, _ -> }) {
        BillDesk.Place(db, File(ctx.cacheDir, "bill-payee-ui").apply { mkdirs() }, false, null, { null }) { it }
    }

    private fun put(note: BillNote): Message = runBlocking { val id = db.dao().insert(note.row(chat, now, null)); db.dao().message(id)!! }

    private fun show(m: Message): Host {
        val desk = desk()
        val state = mutableStateOf(m)
        page.setContent { CabooseTheme("light") { BillCardRow(state.value, desk, prefs, false) } }
        return Host(state, desk)
    }

    private class Host(val state: androidx.compose.runtime.MutableState<Message>, val desk: BillDesk)

    private fun waitFor(text: String) = page.waitUntil(5_000) { page.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test fun aNewPayeeIsAskedAndKeepStoresIt() {
        val m = put(BillNote(bill()))
        val host = show(m)
        waitFor(question)
        page.onNodeWithText("Not now").assertExists()
        page.onNodeWithText("Keep").performClick()
        page.waitUntil(5_000) { runBlocking { dao.allOnce().isNotEmpty() } }
        val rows = runBlocking { dao.allOnce() }
        assertEquals(listOf(Payee(payee, de, 1, rows.single().at)), BillMemory.payees(rows))
        val updated = runBlocking { db.dao().message(m.id)!! }
        assertTrue(BillNote.of(updated)!!.keepAsked)
        page.runOnIdle { host.state.value = updated }
        page.waitUntil(5_000) { page.onAllNodesWithText(question).fetchSemanticsNodes().isEmpty() }
    }

    @Test fun notNowKeepsNothingAndDoesNotAskAgainOnTheSameCard() {
        val m = put(BillNote(bill()))
        val host = show(m)
        waitFor(question)
        page.onNodeWithText("Not now").performClick()
        page.waitUntil(5_000) { runBlocking { BillNote.of(db.dao().message(m.id)!!)!!.keepAsked } }
        assertTrue("Not now keeps no payee", runBlocking { dao.allOnce().isEmpty() })
        val updated = runBlocking { db.dao().message(m.id)!! }
        page.runOnIdle { host.state.value = updated }
        page.waitUntil(5_000) { page.onAllNodesWithText(question).fetchSemanticsNodes().isEmpty() }
        // Paying it later still keeps nothing and does not store the payee.
        val desk = host.desk
        desk.paid(m)
        page.waitUntil(5_000) { runBlocking { BillNote.of(db.dao().message(m.id)!!)!!.paidOn != null } }
        assertTrue("paying after Not now keeps no payee", runBlocking { dao.allOnce().isEmpty() })
    }

    @Test fun aChangedAccountWarnsOnlyAgainstAKeptPayee() {
        val first = put(BillNote(bill()))
        val host = show(first)
        waitFor(question)
        page.onAllNodesWithText("New account.", substring = true).assertCountEquals(0)
        page.onNodeWithText("Keep").performClick()
        page.waitUntil(5_000) { runBlocking { dao.allOnce().isNotEmpty() } }
        val seen = runBlocking { dao.allOnce() }
        val changed = BillNote(bill(other), before = BillMemory.changed(seen, payee, other))
        assertEquals(de, changed.before)
        val m2 = put(changed)
        page.runOnIdle { host.state.value = m2 }
        page.waitUntil(5_000) { page.onAllNodesWithText("New account.", substring = true).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText(BillSay.changed(de)).assertExists()
    }

    @Test fun aKeptPayeeCanBeRemovedInLibrary() {
        runBlocking { dao.insert(row(payee, de, now)); dao.insert(row("Stadtwerke", other, now - 1_000)) }
        val vm = ChatVm(app, SavedStateHandle())
        page.setContent { CabooseTheme("light") { MemoryPage(onBack = {}, onBackup = {}) } }
        page.waitUntil(5_000) { page.onAllNodesWithText("KEPT PAYEES · 2").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithContentDescription("Forget payee: Musterstrom").performScrollTo().performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Musterstrom").fetchSemanticsNodes().isEmpty() }
        val rows = runBlocking { dao.allOnce() }
        assertEquals(listOf("Stadtwerke"), rows.map { it.payee })
        page.onAllNodesWithText("KEPT PAYEES · 1").assertCountEquals(1)
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        val m = put(BillNote(bill()))
        val screen = mutableStateOf(0)
        val vm = ChatVm(app, SavedStateHandle())
        val desk = desk()
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    when (screen.value) {
                        0 -> Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
                            BillCardRow(m, desk, prefs, false)
                            Text("", style = T.small)
                        }
                        else -> MemoryPage(onBack = {}, onBackup = {})
                    }
                }
            }
        }
        waitFor(question)
        if (scale > 1f) page.onAllNodesWithText(question)[0].performScrollTo()
        shot("bill-card-question-$tag")
        runBlocking { dao.insert(row(payee, de, now)); dao.insert(row("Stadtwerke", other, now - 1_000)) }
        page.runOnIdle { screen.value = 1 }
        page.waitUntil(5_000) { page.onAllNodesWithText("KEPT PAYEES · 2").fetchSemanticsNodes().isNotEmpty() }
        if (scale > 1f) page.onAllNodesWithText("Musterstrom")[0].performScrollTo()
        shot("bill-kept-payees-$tag")
    }

    @Test fun lightNormal() = tour("light", 1f, "light-normal")
    @Test fun darkNormal() = tour("dark", 1f, "dark-normal")
    @Test fun lightLargest() = tour("light", 2f, "light-largest")
    @Test fun darkLargest() = tour("dark", 2f, "dark-largest")
}
