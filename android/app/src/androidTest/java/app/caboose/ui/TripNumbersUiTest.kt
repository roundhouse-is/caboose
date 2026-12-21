package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.net.RhModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset

/** Numbers of a trip, grouped by booking: before the trip, with More opened, and on the travel day. Every name and number is invented. */
class TripNumbersUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val folders = FolderDesk.dao(ctx)
    private var id = 0L
    private val today = LocalDate.now()

    @Before fun clean(): Unit = runBlocking { folders.clear(); FolderDesk.start.value = null }
    @After fun tidy(): Unit = runBlocking { folders.clear(); FolderDesk.start.value = null; ctx.getSharedPreferences("folder_watch", android.content.Context.MODE_PRIVATE).edit().putBoolean("asked", false).commit() }

    /** The train out, a rental car, a stay and the train back, all from [first]; the mails came three weeks before. */
    private fun seed(first: LocalDate) = runBlocking {
        ctx.getSharedPreferences("folder_watch", android.content.Context.MODE_PRIVATE).edit().putBoolean("asked", true).commit()
        Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")), onboarded = true) }
        app.caboose.agent.Catalog.put(ModelServer.FIRST, app.caboose.agent.SavedList(listOf(RhModel("auto", "text", "auto", alias = true, tools = true)), state = app.caboose.agent.ListState.Full), keep = false)
        val now = System.currentTimeMillis(); val sent = first.minusDays(21).atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val back = first.plusDays(3)
        val stated = TripData(listOf(TripStated("Kornmark", source = TripStated.LINE)), seen = listOf("Kornmark"))
        id = folders.insert(Folder(name = "Kornmark trip", given = "Winter trip to Kornmark", state = Folder.KEPT, kind = Folder.TRIP, trip = stated.text, createdAt = now - 86_400_000L, checkedAt = now, seenAt = now, said = Folder.NONE))
        suspend fun mail(uid: Long, sender: String, name: String, text: String) = folders.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = uid, messageId = "<seed-$uid@kornmark.example>", sender = sender,
            senderName = name, subject = "Your booking", at = sent, text = text, fits = "yes", place = FolderMail.IN, readAt = sent))
        val rail = mail(1, "tickets@railco.example", "Railco", "Train IC 2417 Velmora Central to Kornmark, booking 2308 4471 90. Train RE 3310 back, booking 2308 5512 07.")
        val car = mail(2, "bookings@kestrel-cars.example", "", "Kestrel Cars booking 1210 5583. Driver ID 1404 2271. Branch 0555 3190 77.")
        val stay = mail(3, "stay@pension-lind.example", "Pension Lind", "Pension Lind booking 8063 1142. Phone 0555 7781 20.")
        fun plan(src: Long, start: String, leg: Leg) = FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = src, kind = Leg.KIND, words = "", value = start, quote = start, at = sent, plan = leg.text)
        fun number(src: Long, label: String, words: String, value: String, f: NumberFor = NumberFor(), doubt: String = "") =
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = src, kind = "number", label = label, words = words, value = value, quote = value, at = sent, doubt = doubt, plan = f.text)
        folders.insertEntries(listOf(
            plan(rail, "${first}T07:12", Leg(Leg.TRAIN, "IC 2417", booking = "2308 4471 90", from = Spot("Velmora Central", gate = "4"), to = Spot("Kornmark"), end = "${first}T10:40", people = listOf(Rider("Ada Brenn", "27/64"), Rider("Tomas Brenn", "27/65")))),
            plan(car, "${first}T12:30", Leg(Leg.CAR, name = "Kestrel Cars", booking = "1210 5583", from = Spot("Kornmark Harbour", address = "4 Harbour Road, Kornmark", phone = "0555 3190 77"), end = "${back}T10:00")),
            plan(stay, "${first}T15:00", Leg(Leg.STAY, name = "Pension Lind", from = Spot("Pension Lind", address = "7 Linden Lane, Kornmark", phone = "0555 7781 20"), end = "${back}T10:00")),
            plan(rail, "${back}T16:05", Leg(Leg.TRAIN, "RE 3310", booking = "2308 5512 07", from = Spot("Kornmark"), to = Spot("Velmora"), end = "${back}T18:20", people = listOf(Rider("Ada Brenn", "12/41"), Rider("Tomas Brenn", "12/42")))),
            number(rail, "booking", "Booking number", "2308 4471 90"),
            number(rail, "other", "Ticket number", "7Q4X 2281", NumberFor("IC 2417", false)),
            number(rail, "phone", "If delayed", "0555 1100 40", NumberFor("2308 4471 90")),
            number(rail, "other", "Ticket number", "9F2K 7TQ", doubt = FolderEntry.COMPARE),
            number(car, "booking", "Booking number", "1210 5583"),
            number(car, "other", "Driver ID 1404 2271", "1404 2271", NumberFor(day = false)),
            number(car, "phone", "Phone", "0555 3190 77"),
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = car, kind = "person", words = "Car rental company Kestrel Cars", value = "Kestrel Cars", quote = "Kestrel Cars", at = sent),
            number(stay, "booking", "Booking number", "8063 1142"),
            number(stay, "phone", "Phone of the house", "0555 7781 20"),
        ))
    }

    private fun shot(name: String) {
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun has(s: String) = page.onAllNodes(hasText(s, substring = true).or(hasContentDescription(s, substring = true))).fetchSemanticsNodes().isNotEmpty()
    private fun show(theme: String, scale: Float) = page.setContent {
        val d = LocalDensity.current
        val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { FolderPage(id) {} } }
    }
    /** The last of them: a booking's title stands in the days above Numbers too. */
    private fun scrollTo(s: String) = page.onAllNodes(hasText(s, substring = true)).let { it[it.fetchSemanticsNodes().size - 1] }.performScrollTo()
    /** [s] near the top of the page: brought in at the bottom, then dragged up slowly, so the page does not fling. */
    private fun top(s: String) {
        scrollTo(s)
        val y = page.onAllNodes(hasText(s, substring = true)).let { it[it.fetchSemanticsNodes().size - 1] }.fetchSemanticsNode().boundsInRoot.top
        page.onRoot().performTouchInput { val want = height * 0.15f; if (y > want) swipe(Offset(centerX, y), Offset(centerX, want), 900) }
        page.waitForIdle()
    }

    private fun before(theme: String, scale: Float, tag: String) {
        seed(today.plusDays(18))
        show(theme, scale)
        page.waitUntil(10_000) { has("Rental car, Kestrel Cars") }
        top("Train IC 2417 to Kornmark")
        shot("numbers-before-$tag")
        // The car's booking number shows; the driver ID and the branch wait behind More, which names them.
        check(has("1210 5583")) { "booking of the car" }
        // The mail's own text names it too, so the row is looked for by what it says.
        check(!has("Driver ID, Rental car")) { "driver ID folded" }
        check(!has("Tap to copy")) { "no Tap to copy line" }
        page.onAllNodesWithText("driver ID, branch phone", substring = true)[0].performScrollTo().performClick()
        page.waitUntil(5_000) { has("Driver ID, Rental car") }
        check(has("Fewer")) { "Fewer folds it again" }
        top("Rental car, Kestrel Cars")
        shot("numbers-more-$tag")
        check(has(TripNumbers.LOOSE)) { "the doubtful ticket of a mail with two bookings" }
    }

    private fun day(theme: String, scale: Float, tag: String) {
        seed(today)
        show(theme, scale)
        page.waitUntil(10_000) { has("Train IC 2417 to Kornmark") }
        top("Train IC 2417 to Kornmark")
        shot("numbers-day-$tag")
        // On its day the train shows its seats and the line to call first; the car its branch.
        check(has("Coach 27, seats 64 and 65")) { "seats on the day" }
        check(has("0555 1100 40")) { "the line if delayed" }
        check(has("0555 3190 77")) { "the branch on the pick up day" }
    }

    @Test fun beforeLightNormal() = before("light", 1f, "light-normal")
    @Test fun beforeDarkLargest() = before("dark", 2f, "dark-largest")
    @Test fun dayLightNormal() = day("light", 1f, "light-normal")
    @Test fun dayDarkLargest() = day("dark", 2f, "dark-largest")
}
