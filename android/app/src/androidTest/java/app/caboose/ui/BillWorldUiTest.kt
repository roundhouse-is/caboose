package app.caboose.ui

import android.app.Application
import android.content.ClipboardManager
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
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * Cards of a New Zealand bill, an Australian BPAY bill and a UPI bill. With `shots` as an instrumentation argument, each is kept as a
 * picture in light and dark, normal and largest text.
 */
class BillWorldUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application
    private val db get() = AppDb.get(ctx)
    private val chat = "bill-world-ui"
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val now = 1_769_000_000_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs get() = Prefs.get(ctx)
    private val upi = "upi://pay?pa=merchant%40pspbank&pn=MyNameHere&tr=15330175804633937&tn=Test%20deposit%2015330175804633937%20DH0490&am=5000&cu=INR&mc=621"

    private fun bills(): Map<String, Bill> = mapOf(
        "nz" to Bill(
            payee = "Example Power Limited", account = "01-0902-0068389-00", amount = "184.50", currency = "NZD", reference = "2026-0417", due = "2026-12-28",
            scheme = Bill.NZ, particulars = "POWER 417", codeField = "0402",
            marks = Marks(Mark.compare, Mark.sum, Mark.compare, Mark.compare, Mark.printed, Mark.missing, Mark.compare, Mark.compare),
        ),
        "au" to Bill(
            payee = "Example Energy Australia", amount = "245.00", currency = "AUD", reference = "123456789012", due = "2026-12-28",
            scheme = Bill.AU, biller = "75556",
            marks = Marks(Mark.compare, Mark.missing, Mark.compare, Mark.compare, Mark.printed, Mark.compare, Mark.missing, Mark.missing),
        ),
        "upi" to Bill(
            payee = "MyNameHere", account = "merchant@pspbank", amount = "5000.00", currency = "INR", reference = "Test deposit 15330175804633937 DH0490", due = "2026-12-28",
            scheme = Bill.UPI, raw = upi, link = upi,
            marks = Marks(Mark.compare, Mark.code, Mark.compare, Mark.code, Mark.printed, Mark.missing, Mark.missing, Mark.missing),
        ),
    )

    @Before fun seed(): Unit = runBlocking {
        db.dao().clearMessages(); db.dao().clearConversations(); db.bills().clear()
        db.dao().upsert(Conversation(chat, "Bill", now, now))
    }

    @After fun clean() {
        scope.cancel()
        runBlocking { db.dao().clearMessages(); db.dao().clearConversations(); db.bills().clear() }
    }

    private fun desk() = BillDesk(ctx, scope, prefs, {}, { _, _ -> }) {
        BillDesk.Place(db, File(ctx.cacheDir, "bill-world-ui").apply { mkdirs() }, false, null, { null }) { it }
    }

    private fun put(note: BillNote): Message = runBlocking { val id = db.dao().insert(note.row(chat, now, null)); db.dao().message(id)!! }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun waitFor(text: String) = page.waitUntil(5_000) { page.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test fun copyingParticularsPutsExactlyThatValueOnClipboard() {
        val m = put(BillNote(bills().getValue("nz"), matched = true, keepAsked = true))
        val desk = desk()
        page.setContent { CabooseTheme("light") { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { BillCardRow(m, desk, prefs, false) } } }
        page.waitUntil(5_000) { page.onAllNodesWithContentDescription("Copy particulars").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithContentDescription("Copy particulars").performClick()
        page.waitForIdle()
        val clip = ctx.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()
        assertEquals("POWER 417", clip)
        waitFor("Copied")
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        val notes = bills().mapValues { (_, b) -> put(BillNote(b, matched = true, keepAsked = true)) }
        val current = mutableStateOf(notes.getValue("nz"))
        val desk = desk()
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
                        BillCardRow(current.value, desk, prefs, false)
                    }
                }
            }
        }
        for (name in listOf("nz", "au", "upi")) {
            page.runOnIdle { current.value = notes.getValue(name) }
            waitFor(if (name == "upi") "Open in my bank app" else "Copy details")
            if (scale > 1f) {
                val lastCopy = when (name) { "nz" -> "Copy reference"; "au" -> "Copy CRN"; else -> null }
                if (lastCopy != null) page.onNodeWithContentDescription(lastCopy).performScrollTo()
                else page.onAllNodesWithText("Copy details").fetchSemanticsNodes().firstOrNull()?.let { page.onAllNodesWithText("Copy details")[0].performScrollTo() }
            }
            shot("bill-$name-$tag")
        }
    }

    @Test fun lightNormal() = tour("light", 1f, "light-normal")
    @Test fun darkNormal() = tour("dark", 1f, "dark-normal")
    @Test fun lightLargest() = tour("light", 2f, "light-largest")
    @Test fun darkLargest() = tour("dark", 2f, "dark-largest")
}
