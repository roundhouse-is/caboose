package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.folders.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.ZoneId

/** The trip receipts picker with some rows ticked and some not, and the receipt details page. All data is invented. */
class ReceiptPickerShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val zone = ZoneId.of("Europe/Lisbon")
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    private fun state(): Pair<Folder, FolderState> {
        fun offer(uid: Long, subject: String, sender: String, name: String, at: String, amount: String, ticked: Boolean = true) =
            ReceiptOffer("1", "all", uid, "<seed-$uid@receipts.example>", subject, sender, name, ms(at), amount, ticked)
        val offers = listOf(
            offer(91, "Your ride receipt", "receipts@taxis.example", "Taxis Lisboa", "2027-03-18T21:15:00Z", "14.20 EUR"),
            offer(92, "Purchase receipt", "orders@kornhaus.example", "Kornhaus", "2027-03-18T12:05:00Z", "28.30 EUR"),
            offer(93, "Purchase receipt", "till@nordlys.example", "Nordlys Kafe", "2027-03-19T08:40:00Z", "49.64 EUR"),
            offer(94, "Your bakery receipt", "orders@pastelariasol.example", "Pastelaria Sol", "2027-03-18T19:50:00Z", "28.30 EUR"),
            offer(95, "Your newsletter receipt", "someone@newsletter.example [via Relay]", "", "2027-03-19T09:10:00Z", "8.40 EUR", ticked = false),
            offer(96, "Your booking receipt for the harbour ferry crossing over the river", "billing@ferry.example", "Harbour Ferry", "2027-03-18T18:00:00Z", "6.20 EUR"),
        )
        val whenText = java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy 'at' HH:mm", java.util.Locale.ENGLISH)
        fun mail(o: ReceiptOffer, place: String, purchase: String? = null) = FolderMail(
            folderId = 1L, account = o.account, box = o.box, uid = o.uid, messageId = o.messageId,
            sender = o.sender, senderName = o.senderName, subject = o.subject, at = o.at,
            text = listOfNotNull(
                o.senderName.ifBlank { o.subject },
                place.takeIf { it.isNotBlank() }?.let { "Place: $it" },
                purchase ?: Instant.ofEpochMilli(o.at).atZone(zone).format(whenText),
                "Total paid: ${o.amount}",
                "Thank you.",
            ).joinToString("\n"),
            fits = "no", place = FolderMail.OUT, readAt = o.at,
        )
        val mails = offers.mapIndexed { i, o ->
            if (i == 3) mail(o, "Lisbon", "18 March 2027 at 19:42") else mail(o, if (i >= 4) "" else "Lisbon")
        }
        val entries = listOf(
            FolderEntry(id = 1L, folderId = 1L, source = FolderEntry.ADDED, kind = Leg.KIND, words = "Train to Lisbon", value = "2027-03-18T09:00",
                quote = "Train to Lisbon", at = ms("2027-03-01T09:00:00Z"),
                plan = Leg(type = Leg.TRAIN, number = "IC 12", from = Spot("London", "LON", zone = "Europe/London"), to = Spot("Lisbon", "LIS", zone = "Europe/Lisbon"), end = "2027-03-18T17:00").text),
            FolderEntry(id = 2L, folderId = 1L, source = FolderEntry.ADDED, kind = Leg.KIND, words = "Hotel Miradouro", value = "2027-03-18T15:00",
                quote = "Hotel Miradouro, Lisbon", at = ms("2027-03-01T09:00:00Z"),
                plan = Leg(type = Leg.STAY, name = "Hotel Miradouro", from = Spot(name = "Hotel Miradouro", address = "Rua das Flores 14, Lisbon", zone = "Europe/Lisbon"), end = "2027-03-21T11:00").text),
        )
        val f = Folder(id = 1L, name = "Lisbon trip", state = Folder.KEPT, createdAt = ms("2027-03-01T09:00:00Z"), checkedAt = ms("2027-03-19T08:00:00Z"),
            seenAt = ms("2027-03-19T08:00:00Z"), said = Folder.NONE, told = FolderTold.write(FolderTold(receipts = offers)))
        return f to FolderState(mails, entries, zone)
    }

    private fun shot(name: String) {
        page.waitForIdle()
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        val bmp = page.onNode(isDialog()).captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun shell(cmd: String) {
        val p = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(cmd)
        android.os.ParcelFileDescriptor.AutoCloseInputStream(p).use { it.readBytes() }
    }

    private fun waitScale(scale: Float) {
        val end = System.currentTimeMillis() + 10_000
        while (kotlin.math.abs(ctx.resources.configuration.fontScale - scale) > 0.05f && System.currentTimeMillis() < end) Thread.sleep(40)
        check(kotlin.math.abs(ctx.resources.configuration.fontScale - scale) <= 0.05f) { "font scale did not become $scale" }
    }

    private fun run(theme: String, scale: Float, tag: String) {
        val (f, st) = state()
        shell("settings put system font_scale $scale")
        waitScale(scale)
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) {
                CabooseTheme(theme) {
                    Box(Modifier.fillMaxSize().background(C.bg).padding(16.dp)) {
                        ExpensesPart(f, st, emptyList(), closed = false, busy = false, onAddExpense = {}, onFix = {}, onSnack = {})
                    }
                }
            }
        }
        page.waitUntil(5_000) { page.onAllNodesWithText("Pick").fetchSemanticsNodes().isNotEmpty() }
        page.onAllNodesWithText("Pick")[0].performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText(ReceiptPicker.INSTRUCTION).fetchSemanticsNodes().isNotEmpty() }
        val rowHead = "Taxis Lisboa, Ride, 14.20 EUR, Thursday 18 March, 21:15"
        val newsletterHead = "Your newsletter receipt, Newsletter, 8.40 EUR, Friday 19 March, 09:10"
        page.onNodeWithContentDescription(rowHead).assertExists()
        page.onNodeWithText("Your ride receipt").assertDoesNotExist()
        page.onNodeWithContentDescription("Unknown sender", substring = true).assertDoesNotExist()
        page.onNodeWithContentDescription(newsletterHead).assertExists()
        if (scale == 1f) {
            val expectedOrder = listOf(
                "Kornhaus, 28.30 EUR, Thursday 18 March, 12:05",
                "Harbour Ferry, Booking, 6.20 EUR, Thursday 18 March, 18:00",
                "Pastelaria Sol, Bakery, 28.30 EUR, Thursday 18 March, 19:42",
                rowHead,
                "Nordlys Kafe, 49.64 EUR, Friday 19 March, 08:40",
                newsletterHead,
            )
            val tops = expectedOrder.map { page.onNodeWithContentDescription(it).fetchSemanticsNode().boundsInRoot.top }
            for (i in 0 until tops.size - 1) {
                check(tops[i] < tops[i + 1]) { "${expectedOrder[i]} (${tops[i]}) must come before ${expectedOrder[i + 1]} (${tops[i + 1]})" }
            }
        }
        // The newsletter row is unticked by default; the five travel receipts stay ticked.
        page.onAllNodes(hasContentDescription(ReceiptPicker.checkbox(true))).assertCountEquals(5)
        page.onAllNodes(hasContentDescription(ReceiptPicker.checkbox(false))).assertCountEquals(1)
        shot("android-picker-sheet-$tag")
        page.onAllNodesWithText("Add selected").onFirst().performScrollTo()
        page.onAllNodesWithText("5 receipts, 126.64 EUR").onFirst().assertExists()
        shot("android-picker-sheet-$tag-end")
        page.onNodeWithContentDescription(rowHead).performScrollTo()
        // Tapping the row itself opens the receipt details.
        page.onNodeWithContentDescription(rowHead).performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Date and time").fetchSemanticsNodes().isNotEmpty() }
        page.onAllNodesWithText("Lisbon").onFirst().assertExists()
        page.onAllNodesWithText("Your ride receipt").onFirst().assertExists()
        page.onAllNodesWithText("Taxis Lisboa Place:", substring = true).assertCountEquals(0)
        page.onAllNodesWithText("Open the mail").onFirst().assertExists()
        page.onAllNodesWithText("Counts for this trip", substring = true).onFirst().assertExists()
        shot("android-picker-details-$tag")
        page.onAllNodesWithText("Counts for this trip", substring = true).onFirst().performScrollTo()
        shot("android-picker-details-$tag-end")
        page.onAllNodesWithText("Open the mail").onFirst().performScrollTo()
        page.onAllNodesWithText("Open the mail").onFirst().performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Back to the receipt").fetchSemanticsNodes().isNotEmpty() }
        page.onAllNodesWithText("Thank you.", substring = true).onFirst().assertExists()
        shot("android-picker-mail-$tag")
        shell("settings put system font_scale 1.0")
        waitScale(1f)
    }

    @Test fun lightNormal() = run("light", 1f, "light-normal")
    @Test fun darkNormal() = run("dark", 1f, "dark-normal")
    @Test fun lightLargest() = run("light", 2f, "light-largest")
    @Test fun darkLargest() = run("dark", 2f, "dark-largest")
}
