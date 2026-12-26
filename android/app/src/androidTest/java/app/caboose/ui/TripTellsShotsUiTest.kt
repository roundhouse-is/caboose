package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.TripBuild
import app.caboose.folders.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate

/** A trip whose mails do not agree: the train says both times, the page asks about the return of the car, and one place twice is one. All data is invented. */
class TripTellsShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dao = FolderDesk.dao(ctx)

    @Before fun clean(): Unit = runBlocking { dao.clear(); FolderDesk.start.value = null; FolderDesk.busy.value = emptyMap(); TripBuild.todayOverride = LocalDate.parse("2027-02-08") }
    @After fun tidy(): Unit = runBlocking { dao.clear(); TripBuild.todayOverride = null }

    private fun ms(s: String) = Instant.parse(s).toEpochMilli()

    private fun open(theme: String, scale: Float) {
        val id = runBlocking {
            val at = ms("2027-01-20T09:00:00Z")
            // Marked as closed once, so that the trip stays open whatever day the test runs on.
            val stated = TripData(stops = listOf(TripStated("Kornmark", "2027-02-04", "2027-02-06"), TripStated("Kornmark", "2027-02-07", "2027-02-09"), TripStated("Olsund", "2027-02-09", "2027-02-11")), from = "2027-02-04", to = "2027-02-11", closed = true)
            val f = dao.insert(Folder(name = "Winter trip", given = "Winter trip", state = Folder.KEPT, kind = Folder.TRIP, createdAt = at, checkedAt = at, said = Folder.NONE, trip = Json.encodeToString(stated)))
            fun mail(uid: Long, on: String, from: String, text: String) = FolderMail(folderId = f, account = "", box = "all", uid = uid, sender = "post@mail.example", senderName = from, subject = text.lines()[0], at = ms(on), text = text, place = FolderMail.IN, readAt = ms(on), filesAt = ms(on))
            dao.insertMails(listOf(
                mail(1, "2027-01-20T09:00:00Z", "Kestrel Cars", "Your rental car\nBooking KC-70418\nPick-up: Thursday 4 February 2027, 10:00, Kornmark\nReturn: Tuesday 9 February 2027, Kornmark\nKestrel Cars"),
                mail(2, "2027-02-08T07:00:00Z", "Kestrel Cars", "Your car\nPlease think of your car from Kestrel Cars on Tuesday 9 February 2027, 23:00, Kornmark."),
                mail(3, "2027-02-04T07:00:00Z", "Nordbahn", "Your ticket\nTrain R 41 from Kornmark to Olsund on Tuesday 9 February 2027 at 08:20")))
            val m = dao.mailsOnce(f).associateBy { it.uid }
            fun plan(uid: Long, value: String, quote: String, leg: Leg, doubt: String = "") = FolderEntry(folderId = f, kind = Leg.KIND, words = "", value = value, quote = quote, sourceId = m.getValue(uid).id, at = m.getValue(uid).at, plan = leg.text, doubt = doubt)
            dao.insertEntries(listOf(
                plan(1, "2027-02-04T10:00", "Pick-up: Thursday 4 February 2027, 10:00, Kornmark", Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-70418", from = Spot("Kornmark"), to = Spot("Kornmark"), end = "2027-02-09")),
                plan(2, "2027-02-09T23:00", "Please think of your car from Kestrel Cars on Tuesday 9 February 2027, 23:00, Kornmark.", Leg(type = Leg.CAR, name = "Kestrel Cars", from = Spot("Kornmark"), to = Spot("Kornmark"))),
                plan(3, "2027-02-09T08:05", "Train R 41 from Kornmark to Olsund on Tuesday 9 February 2027 at 08:20", Leg(type = Leg.TRAIN, number = "R 41", from = Spot("Kornmark"), to = Spot("Olsund")), FolderEntry.COMPARE)))
            f
        }
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { FolderPage(id) {} } }
        }
        wait("Compare the time")
    }

    private fun count(s: String) = page.onAllNodesWithText(s, substring = true).fetchSemanticsNodes().size
    private fun wait(s: String, there: Boolean = true) = page.waitUntil(10_000) { (count(s) > 0) == there }
    private fun shot(name: String) {
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-tells-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun shots(tag: String) {
        shot("$tag-top")
        page.onAllNodesWithText("Use 08:20").onFirst().performScrollTo(); shot("$tag-compare")
        page.onAllNodesWithText(RentalEnd.OTHER_CAR).onFirst().performScrollTo(); shot("$tag-asks")
    }

    @Test fun bothValuesAndTheQuestionLightNormal() {
        open("light", 1f)
        for (l in listOf("Caboose read: 08:05", "Mail from Nordbahn, 4 Feb: 08:20", RentalEnd.WHICH, "Kornmark, Tue 9 Feb, 23:00")) wait(l)
        assertTrue("one place twice in a row is one", page.onAllNodesWithContentDescription("Trip to Kornmark, Olsund", substring = true).fetchSemanticsNodes().isNotEmpty()); assertEquals("nothing says Pick up at 23:00", 0, count("Pick up the car at Kestrel Cars, Kornmark, 23:00"))
        shots("light-normal")
        page.onAllNodesWithText("Use 08:20").onFirst().performScrollTo().performClick(); wait("Compare the time", false)
        shot("light-normal-after-use")
        page.onAllNodesWithText("Undo").onFirst().performClick(); wait("Compare the time")
        page.onAllNodesWithText(RentalEnd.IS_RETURN).onFirst().performScrollTo().performClick(); wait(RentalEnd.WHICH, false)
        shot("light-normal-after-return")
        page.onAllNodesWithText("Undo").onFirst().performClick(); wait(RentalEnd.WHICH)
    }

    @Test fun bothValuesAndTheQuestionDarkLargest() { open("dark", 2f); shots("dark-largest") }
    @Test fun bothValuesAndTheQuestionLightLargest() { open("light", 2f); shots("light-largest") }
    @Test fun bothValuesAndTheQuestionDarkNormal() { open("dark", 1f); shots("dark-normal") }
}
