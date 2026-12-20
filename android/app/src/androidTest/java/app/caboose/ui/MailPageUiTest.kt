package app.caboose.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.folders.*
import app.caboose.mail.MailLook
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * The card first, then the mail in its shape with the small print folded, for an invented car rental and an invented hotel. With `shots` as
 * an instrumentation argument each screen is also kept as a picture.
 */
class MailPageUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dao = FolderDesk.dao(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val at = LocalDate.of(2026, 12, 1).atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private val carHtml = """<html><body>
        <div style="font-size:11px"><a href="https://rentacar.example/view">View this mail in your browser</a></div>
        <h1>Your booking 4400112233 is confirmed</h1>
        <p>Hello Mara, thank you for booking with Rentacar Example. Your car is reserved.</p>
        <table><tr><td>Booking number:</td><td>4400112233</td></tr><tr><td>Pick-up:</td><td>Sun 27 Dec 2026, 11:00 at Example Airport Station</td></tr>
        <tr><td>Return:</td><td>Sun 3 Jan 2027, 09:00</td></tr><tr><td>Car:</td><td>Compact, manual</td></tr><tr><td>Total price:</td><td>312.40 EUR, paid</td></tr></table>
        <p>Free cancellation until 24 December 2026, 18:00.</p>
        <p>Please bring your driving licence and a credit card in the name of the driver.</p>
        <p><a href="https://rentacar.example/manage?id=88a1">Manage booking</a></p>
        <div><a href="https://rentacar.example/unsub">Unsubscribe</a> | <a href="https://rentacar.example/privacy">Privacy policy</a></div>
        <p style="font-size:11px">Rentacar Example GmbH, Musterstrasse 1, 12345 Exampletown</p>
        <p style="font-size:11px">(c) 2026 Rentacar Example GmbH. All rights reserved.</p></body></html>"""

    private val hotelHtml = """<html><body>
        <h1>Your stay at Hotel Example is booked</h1>
        <p>Dear Mara, we look forward to welcoming you.</p>
        <table><tr><td>Reservation:</td><td>HX-5521-88</td></tr><tr><td>Check-in:</td><td>Fri 8 Jan 2027, from 15:00</td></tr>
        <tr><td>Check-out:</td><td>Sun 10 Jan 2027, by 11:00</td></tr><tr><td>Room:</td><td>Double room, breakfast included</td></tr><tr><td>Total:</td><td>268.00 EUR</td></tr></table>
        <p>Free cancellation until 6 January 2027, 18:00. After that the first night is charged.</p>
        <p>Reception is open day and night. Hotel Example, Beispielweg 5, 54321 Sampletown, +49 30 5550142.</p>
        <div><a href="https://hotel.example/unsub">Unsubscribe</a> | <a href="https://hotel.example/privacy">Privacy policy</a></div>
        <p style="font-size:11px">(c) 2026 Hotel Example AG</p></body></html>"""

    private fun car(): Pair<FolderMail, List<FolderEntry>> = mail(carHtml, "Rentacar Example", "Your booking 4400112233 is confirmed", listOf(
        entry(Leg.KIND, "2026-12-27T10:00", "Pick-up: Sun 27 Dec 2026, 11:00", Leg(Leg.CAR, name = "Rentacar Example", booking = "4400112233", from = Spot("Example Airport Station", address = "Flughafenallee 1, 12345 Exampletown", phone = "+49 30 5550100"), end = "2027-01-03T09:00", data = true).text),
        entry("money", "312.40 EUR", "Total price: 312.40 EUR, paid", label = "Price"),
        entry("deadline", "2026-12-24T18:00", "Free cancellation until 24 December 2026, 18:00", label = "Free cancellation")))

    private fun hotel(): Pair<FolderMail, List<FolderEntry>> = mail(hotelHtml, "Hotel Example", "Your stay at Hotel Example is booked", listOf(
        entry(Leg.KIND, "2027-01-08T15:00", "Check-in: Fri 8 Jan 2027, from 15:00", Leg(Leg.STAY, name = "Hotel Example", booking = "HX-5521-88", from = Spot("Hotel Example", address = "Beispielweg 5, 54321 Sampletown", phone = "+49 30 5550142"), end = "2027-01-10T11:00", data = true).text),
        entry("money", "268.00 EUR", "Total: 268.00 EUR", label = "Price"),
        entry("deadline", "2027-01-06T18:00", "Free cancellation until 6 January 2027, 18:00", label = "Free cancellation")))

    private fun entry(kind: String, value: String, quote: String, plan: String = "", label: String = "") = FolderEntry(kind = kind, label = label, value = value, quote = quote, plan = plan, at = at)

    private fun mail(html: String, from: String, subject: String, entries: List<FolderEntry>): Pair<FolderMail, List<FolderEntry>> {
        val m = FolderMail(account = "1", box = "INBOX", uid = 1, sender = "service@" + from.substringBefore(' ').lowercase() + ".example", senderName = from, subject = subject, at = at,
            text = app.caboose.mail.MailText.htmlToText(html), place = FolderMail.IN, readAt = at, filesAt = at, look = MailLook.encode(MailLook.of(html)))
        return m to entries
    }

    private fun seed(m: FolderMail, es: List<FolderEntry>): Long = runBlocking {
        dao.clear(); FolderDesk.start.value = null
        val id = dao.insert(Folder(name = "Trip to Exampletown", state = Folder.KEPT, createdAt = at, checkedAt = at, seenAt = Long.MAX_VALUE / 2, said = Folder.NONE))
        val mid = dao.insertMail(m.copy(folderId = id))
        dao.insertEntries(es.map { it.copy(folderId = id, sourceId = mid) })
        FolderDesk.openPaper.value = mid
        id
    }

    @After fun clean(): Unit = runBlocking<Unit> { dao.clear(); FolderDesk.start.value = null; FolderDesk.openPaper.value = null }

    private fun show(theme: String, scale: Float, what: @androidx.compose.runtime.Composable () -> Unit) = page.setContent {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) { CabooseTheme(theme) { what() } }
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun view(m: FolderMail, es: List<FolderEntry>, quote: String = "") = page.setContent {
        CabooseTheme("light") { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { MailLookView(m, es, quote) { Text0(it) } } }
    }

    @androidx.compose.runtime.Composable private fun Text0(s: String) = androidx.compose.material3.Text("the whole text $s")

    @Test fun cardFirst() {
        val (m, es) = car(); view(m, es)
        val card = page.onNodeWithText("WHAT THIS MAIL ADDS").fetchSemanticsNode().boundsInRoot.top
        val mail = page.onNodeWithText("THE MAIL").fetchSemanticsNode().boundsInRoot.top
        assertTrue("the card stands above the mail", card < mail)
        for (l in listOf("Booking", "Pick-up", "Return", "Where", "Price")) page.onAllNodesWithText(l).onFirst().assertExists()
        page.onNodeWithText("Copy booking number").assertExists(); page.onNodeWithText("Map").assertExists()
        page.onNodeWithText("The text of the mail says 11:00", substring = true).assertExists()
        page.onNodeWithText("Show the whole mail").assertExists()
        page.onNodeWithText("Small print and links, ", substring = true).assertExists()
    }

    @Test fun foldOpensForAQuote() {
        val (m, es) = car(); view(m, es, quote = "All rights reserved")
        page.onNodeWithText("Hide small print").assertExists()
        page.onNodeWithText("All rights reserved", substring = true).assertExists()
    }

    @Test fun foldStaysClosedWithoutOne() {
        val (m, es) = car(); view(m, es)
        page.onNodeWithText("All rights reserved", substring = true).assertDoesNotExist()
        page.onNodeWithText("Small print and links, ", substring = true).performClick()
        page.onNodeWithText("All rights reserved", substring = true).assertExists()
    }

    @Test fun wholeMailIsOneTapAway() {
        val (m, es) = car(); view(m, es)
        page.onNodeWithText("Show the whole mail").performScrollTo().performClick()
        page.onNodeWithText("the whole text", substring = true).assertExists()
    }

    @Test fun rowsStackAtTheLargestText() {
        val (m, es) = car()
        page.setContent { CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) { CabooseTheme("light") { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { MailLookView(m, es, "") { Text0(it) } } } } }
        val label = page.onAllNodesWithText("Pick-up", useUnmergedTree = true).onFirst().apply { performScrollTo() }.fetchSemanticsNode().boundsInRoot
        val value = page.onNodeWithText("Sun 27 Dec 2026, 10:00", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals("label and value share a left edge", label.left, value.left, 1f)
        assertTrue("the label is above the value", label.bottom <= value.top + 1f)
    }

    private fun tour(kind: String, theme: String, scale: Float) {
        val (m, es) = if (kind == "car") car() else hotel()
        val id = seed(m, es)
        show(theme, scale) { FolderPage(id) {} }
        page.waitUntil(5_000) { page.onAllNodesWithText("WHAT THIS MAIL ADDS").fetchSemanticsNodes().isNotEmpty() }
        val tag = "$kind-$theme-${if (scale > 1.3f) "large" else "normal"}"
        shot("$tag-1-top")
        page.onNodeWithText("Small print and links, ", substring = true).performScrollTo()
        shot("$tag-2-closed")
        // The action, not a touch: a touch in a test leaves keyboard focus on the button, and its ring shows in the picture.
        page.onNodeWithText("Small print and links, ", substring = true).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        page.onNodeWithText("Hide small print").assertExists()
        page.onNodeWithText("Show the whole mail").performScrollTo()
        shot("$tag-3-open")
        page.onNodeWithText("Show the whole mail").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        page.onNodeWithText("Hide the whole mail").performScrollTo()
        shot("$tag-4-whole")
    }

    @Test fun carLight() = tour("car", "light", 1f)
    @Test fun carDark() = tour("car", "dark", 1f)
    @Test fun carLightLarge() = tour("car", "light", 2f)
    @Test fun carDarkLarge() = tour("car", "dark", 2f)
    @Test fun hotelLight() = tour("hotel", "light", 1f)
    @Test fun hotelDark() = tour("hotel", "dark", 1f)
    @Test fun hotelLightLarge() = tour("hotel", "light", 2f)
    @Test fun hotelDarkLarge() = tour("hotel", "dark", 2f)
}
