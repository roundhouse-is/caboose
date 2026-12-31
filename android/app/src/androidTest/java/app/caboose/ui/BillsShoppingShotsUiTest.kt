package app.caboose.ui

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.AppDb
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.shop.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs

/**
 * Shots and smoke checks for the approved bills and shopping screens.
 * One launch per text size (normal 1f, largest 2f), switching light and dark inside each launch.
 * Uses strictly invented fixtures only.
 */
class BillsShoppingShotsUiTest {
    @get:Rule val page = createAndroidComposeRule<ComponentActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val dao = FolderDesk.dao(ctx)
    private val shopDao = ShopDesk.dao(ctx)
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.of(2026, 12, 30)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null

    private var theme by mutableStateOf("light")
    private var screen by mutableStateOf<Pair<String, Long>>("bills" to 0L)
    private var turn by mutableIntStateOf(0)
    private var tag = ""

    @Before fun clean(): Unit = runBlocking {
        Locale.setDefault(Locale.US)
        Prefs.get(ctx).update {
            it.copy(
                servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")),
                onboarded = true,
                resolveMerchantsAuto = false,
            )
        }
        dao.clear()
        shopDao.clearPages()
        ShopLook.movedToBills.value = emptyList()
    }

    @After fun tidy(): Unit = runBlocking {
        scale(1f)
        ShopLook.movedToBills.value = emptyList()
        dao.clear()
        shopDao.clearPages()
    }

    private fun ms(d: LocalDate, hour: Int = 9, min: Int = 0) =
        d.atTime(hour, min).atZone(zone).toInstant().toEpochMilli()

    private fun scale(v: Float) {
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("settings put system font_scale $v")).use { it.readBytes() }
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) {
            if (abs(ctx.resources.configuration.fontScale - v) < 0.05f) return
            SystemClock.sleep(40)
        }
        error("font_scale $v did not apply")
    }

    private fun shot(name: String) {
        if (!shots) return
        listOf("light", "dark").forEach { t ->
            page.runOnIdle { theme = t }
            page.waitForIdle()
            runCatching { inst.uiAutomation.waitForIdle(400, 5_000) }
            page.waitForIdle()
            var b = inst.uiAutomation.takeScreenshot()
            val end = SystemClock.uptimeMillis() + 5_000
            fun matches() = b.getPixel(b.width / 90, b.height * 9 / 100).let { android.graphics.Color.luminance(it) > 0.5f } == (t == "light")
            while (!matches() && SystemClock.uptimeMillis() < end) {
                SystemClock.sleep(40)
                b = inst.uiAutomation.takeScreenshot()
            }
            File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }
                .resolve("android-bs-$name-$tag-$t.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun waits(text: String) = page.waitUntil("$text is visible", 10_000) {
        page.onAllNodes(hasText(text, substring = true, ignoreCase = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun tap(text: String) {
        waits(text)
        page.onAllNodes(hasClickAction() and (hasText(text, substring = true) or hasAnyDescendant(hasText(text, substring = true))), useUnmergedTree = true)
            .onFirst().let { runCatching { it.performScrollTo() }; it.performClick() }
        page.waitForIdle()
    }

    private fun back() {
        page.onAllNodesWithContentDescription("Back", substring = true).onLast().performClick()
        page.waitForIdle()
    }

    private suspend fun seedBillsAndShop(): Triple<Long, Long, Long> {
        val billsId = dao.insert(Folder(name = FolderBill.YOURS, state = Folder.KEPT, createdAt = ms(today.minusMonths(3)), checkedAt = ms(today), kind = Folder.BILLS, recipe = Recipes.text(Recipes.builtin(Folder.BILLS)!!)))
        var uid = 0L
        suspend fun addBill(name: String, day: LocalDate, info: FolderBill.Info): Long {
            val m = dao.insertMail(FolderMail(folderId = billsId, account = "g1", box = "all", uid = ++uid, sender = "billing@example.com", senderName = name, subject = "Bill", at = ms(day), text = "$name ${info.amount} ${info.currency}", place = FolderMail.IN, readAt = ms(day)))
            val i = info.copy(payee = name, how = BillSections.MODEL, join = BillJoin.NEW)
            return dao.insertEntries(listOf(FolderEntry(folderId = billsId, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "", source = FolderEntry.MAIL, sourceId = m, at = ms(day), plan = FolderBill.write(i)))).single()
        }
        // Nordtel GmbH: multi-charge December, slight drift.
        addBill("Nordtel GmbH", LocalDate.of(2026, 10, 27), FolderBill.Info(amount = "69.90", currency = "EUR", paper = BillPaper.DEBIT, paid = "2026-10-27", section = BillSections.SUBSCRIPTIONS, sub = BillSubs.Data(kind = "phone", billing = BillSubs.MONTH)))
        addBill("Nordtel GmbH", LocalDate.of(2026, 11, 27), FolderBill.Info(amount = "69.90", currency = "EUR", paper = BillPaper.DEBIT, paid = "2026-11-27", section = BillSections.SUBSCRIPTIONS, sub = BillSubs.Data(kind = "phone", billing = BillSubs.MONTH)))
        addBill("Nordtel GmbH", LocalDate.of(2026, 12, 27), FolderBill.Info(amount = "69.95", currency = "EUR", paper = BillPaper.DEBIT, paid = "2026-12-27", number = "N-481", section = BillSections.SUBSCRIPTIONS, sub = BillSubs.Data(kind = "phone", billing = BillSubs.MONTH)))
        addBill("Nordtel GmbH", LocalDate.of(2026, 12, 28), FolderBill.Info(amount = "69.90", currency = "EUR", paper = BillPaper.DEBIT, paid = "2026-12-28", number = "N-119", section = BillSections.SUBSCRIPTIONS, sub = BillSubs.Data(kind = "phone", billing = BillSubs.MONTH, what = "Mobilfunk, DSL")))
        // Looma AI: ambiguous same-day duplicate pair.
        addBill("Looma AI Limited", LocalDate.of(2026, 12, 28), FolderBill.Info(amount = "170.00", currency = "EUR", paper = BillPaper.RECEIPT, paid = "2026-12-28", pdfHash = "hash-a", section = BillSections.SUBSCRIPTIONS, sub = BillSubs.Data(kind = "software")))
        addBill("Looma AI Ltd.", LocalDate.of(2026, 12, 28), FolderBill.Info(amount = "170.00", currency = "EUR", paper = BillPaper.RECEIPT, paid = "2026-12-28", pdfHash = "hash-b", section = BillSections.SUBSCRIPTIONS, sub = BillSubs.Data(kind = "software")))
        // Stadtwerk Auenfeld (variable utility) + Korsak Systems (uncategorised) + Praxis Dr. Muster (medical) + Town Hall (tax).
        addBill("Stadtwerk Auenfeld", LocalDate.of(2026, 12, 5), FolderBill.Info(amount = "74.00", currency = "EUR", paper = BillPaper.DEBIT, paid = "2026-12-05", section = BillSections.SUBSCRIPTIONS, sub = BillSubs.Data(kind = "power")))
        addBill("Korsak Systems", LocalDate.of(2026, 12, 15), FolderBill.Info(amount = "29.00", currency = "EUR", due = "2027-01-05", paper = BillPaper.PAY, section = BillSections.SUBSCRIPTIONS))
        addBill("Praxis Dr. Muster", LocalDate.of(2026, 12, 12), FolderBill.Info(amount = "84.00", currency = "EUR", due = "2027-01-10", paper = BillPaper.PAY, section = BillSections.MEDICAL))
        addBill("Town of Auenfeld", LocalDate.of(2026, 12, 10), FolderBill.Info(amount = "118.00", currency = "EUR", due = "2027-01-15", paper = BillPaper.PAY, section = "taxes"))

        // Your shopping: empty Watching + Gift lists hidden, Toolforge moved banner, unpaid shipped PC, HopRide multi-invoice ride.
        val shopId = ShopDesk.start(ctx)
        shopDao.setFindAsked(shopId, ShopPage.ASK_NO)
        ShopLook.movedToBills.value = listOf(ShopLook.MovedToBills(shopId, billsId, 999L, "Toolforge"))
        val pcId = dao.insert(Folder(name = "Voltwerk: BoxMini N100 PC", state = Folder.KEPT, createdAt = ms(today.minusDays(2)), checkedAt = ms(today), said = Folder.NONE))
        shopDao.putPage(ShopPage(folderId = pcId, role = ShopPage.ORDER, parentId = shopId, number = "VW-900", shop = "voltwerk.example", kind = ShopPage.ORDER))
        dao.insertEntries(listOf(
            FolderEntry(folderId = pcId, kind = "item", label = "1", words = "BoxMini N100 PC", quote = "BoxMini N100 PC"),
            FolderEntry(folderId = pcId, kind = "invoice", label = "link", value = "https://voltwerk.example/inv", quote = "Invoice"),
        ))

        val rideId = dao.insert(Folder(name = "HopRide: Uferweg 7", state = Folder.KEPT, createdAt = ms(today, 10, 15), checkedAt = ms(today, 10, 40), said = Folder.NONE))
        shopDao.putPage(ShopPage(folderId = rideId, role = ShopPage.ORDER, parentId = shopId, number = "", shop = "hopride.example", kind = ShopPage.RIDE))
        val rideMail = dao.insertMail(FolderMail(folderId = rideId, account = "g1", box = "all", uid = 50, sender = "receipts@hopride.example", senderName = "HopRide", subject = "Your HopRide receipt", at = ms(today, 10, 15), text = "HopRide\nTour ID: T4M9R-2\nTotal 29.50 EUR\nPaid via Google Pay", place = FolderMail.IN, readAt = ms(today, 10, 16)))
        val invA = RidePdf.TaxInvoice("2026-88412-A", "Linden Taxi GmbH", RidePdf.Role.CARRIER, "7%", "T4M9R-2", 2800L, "EUR", "Google Pay", "Birkenallee 18, 10249 Auenfeld", "Uferweg 7, 10557 Auenfeld", 1, 1)
        val invF = RidePdf.TaxInvoice("2026-88412-F", "UrbanLift GmbH", RidePdf.Role.INTERMEDIARY, "19%", "T4M9R-2", 150L, "EUR", "Google Pay", "", "", 2, 2)
        dao.insertEntries(listOf(
            FolderEntry(folderId = rideId, kind = Spend.KIND, value = ShopPage.RIDE, quote = "ride", sourceId = rideMail, at = ms(today, 10, 15)),
            FolderEntry(folderId = rideId, kind = "route", label = "from", value = "Birkenallee 18, 10249 Auenfeld", quote = "Birkenallee 18", sourceId = rideMail, at = ms(today, 10, 15)),
            FolderEntry(folderId = rideId, kind = "route", label = "to", value = "Uferweg 7, 10557 Auenfeld", quote = "Uferweg 7", sourceId = rideMail, at = ms(today, 10, 15)),
            FolderEntry(folderId = rideId, kind = "money", label = "paid", words = "Google Pay", value = "29.50 EUR", quote = "Total 29.50 EUR", sourceId = rideMail, at = ms(today, 10, 15)),
            FolderEntry(folderId = rideId, kind = "money", label = "service_fee", value = "1.50 EUR", quote = "Service fee 1.50 EUR", sourceId = rideMail, at = ms(today, 10, 15)),
            FolderEntry(folderId = rideId, kind = "number", label = "tour", value = "T4M9R-2", quote = "Tour ID: T4M9R-2", sourceId = rideMail, at = ms(today, 10, 15)),
            FolderEntry(folderId = rideId, kind = "invoice", label = "tax", value = "2026-88412-A", words = "7%", quote = "2026-88412-A", sourceId = rideMail, at = ms(today, 10, 15), plan = RidePdf.encode(invA)),
            FolderEntry(folderId = rideId, kind = "invoice", label = "tax", value = "2026-88412-F", words = "19%", quote = "2026-88412-F", sourceId = rideMail, at = ms(today, 10, 15), plan = RidePdf.encode(invF)),
        ))
        return Triple(billsId, shopId, rideId)
    }

    private fun runAt(size: Float, name: String) {
        tag = name
        scale(size)
        val (billsId, shopId, rideId) = runBlocking { seedBillsAndShop() }
        page.runOnUiThread { page.activity.enableEdgeToEdge() }
        page.setContent {
            CabooseTheme(theme) {
                key(screen, turn) {
                    when (screen.first) {
                        "bills" -> FolderPage(billsId) {}
                        "shop" -> FolderPage(shopId) {}
                        "ride" -> FolderPage(rideId) {}
                    }
                }
            }
        }
        // Calm Your bills home
        page.runOnIdle { screen = "bills" to billsId; turn++ }
        waits("Have a look")
        waits("Recurring")
        waits("Looma AI")
        page.onAllNodes(hasText("Looma AI Limited", substring = true, ignoreCase = true), useUnmergedTree = true).assertCountEquals(0)
        shot("01-bills-home")

        // Nordtel series detail
        tap("Nordtel GmbH")
        waits("Usually 69.90 to 69.95 EUR")
        waits("Category from bill lines (\"Mobilfunk, DSL\")")
        shot("02-nordtel-series")
        back()

        // Looma AI duplicate compare sheet
        tap("Looma AI")
        waits("Same payment?")
        shot("03-looma-compare")
        back()

        // All bills clean shelves + unpaid order link + Uncategorised Look up
        tap("All bills")
        waits("Uncategorised")
        waits("Look up")
        waits("BoxMini N100 PC")
        page.onAllNodes(hasText("1 series", substring = false, ignoreCase = true) and hasAnyAncestor(isDialog()), useUnmergedTree = true).assertCountEquals(1)
        page.onAllNodes(hasText("2 receipts? Check", substring = false) and hasAnyAncestor(isDialog()), useUnmergedTree = true).assertCountEquals(1)
        page.onAllNodes(hasText("1 bill", substring = false) and hasAnyAncestor(isDialog()), useUnmergedTree = true).assertCountEquals(1)
        page.onAllNodes(hasText("Looma AI", substring = true) and hasAnyAncestor(isDialog()), useUnmergedTree = true).assertCountEquals(1)
        page.onAllNodes(hasText("Looma AI Limited", substring = true, ignoreCase = true) and hasAnyAncestor(isDialog()), useUnmergedTree = true).assertCountEquals(0)
        page.onAllNodes(hasText("Nordtel GmbH", substring = true) and hasAnyAncestor(isDialog()), useUnmergedTree = true).assertCountEquals(1)
        shot("04-all-bills")
        back()

        // Calm Your shopping home (empty Watching/Gift lists hidden + Toolforge banner)
        page.runOnIdle { screen = "shop" to shopId; turn++ }
        waits("Toolforge moved to Your bills")
        shot("05-shopping-home")

        // Food and rides list + HopRide detail
        tap("Food and rides")
        waits("Paid")
        shot("06-food-rides-list")
        page.runOnIdle { screen = "ride" to rideId; turn++ }
        waits("Google Pay (mail + PDF)")
        waits("T4M9R-2")
        waits("2026-88412-A")
        shot("07-hopride-detail")
    }

    @Test fun shotsNormal() = runAt(1f, "normal")
    @Test fun shotsLargest() = runAt(2f, "largest")
}
