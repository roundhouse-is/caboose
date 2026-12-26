package app.caboose.ui

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.folders.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.ZoneId

/**
 * An invented rail reservation with a two-row table: the trip leaves Harrowmere at 23:17 and arrives in Berlin at 00:31, and the paper
 * shows the rows the phone read. Light and dark, normal and largest text. With `shots` an instrumentation argument, each screen is kept
 * as a picture.
 */
class TripTimesUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dao = FolderDesk.dao(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val zone = ZoneId.of("Europe/Berlin")
    private var id = 0L

    private val rows = "Harrowmere Hbf 17.03.2027 ab 23:17 14 ICE 592\nBerlin Hbf 18.03.2027 an 00:31 5"

    /** The trip is from 17 to 20 March 2027 and is looked at before it. */
    @Before fun seed(): Unit = runBlocking<Unit> {
        dao.clear(); FolderDesk.start.value = null; app.caboose.agent.TripBuild.todayOverride = java.time.LocalDate.of(2027, 3, 10)
        val now = System.currentTimeMillis()
        id = dao.insert(Folder(name = "Berlin trip", state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = Long.MAX_VALUE / 2, said = Folder.NONE))
        val paper = dao.insertMail(FolderMail(folderId = id, account = "", box = FolderPapers.BOX, uid = 0, sender = "", senderName = "", subject = "Rail reservation.pdf",
            at = now, text = rows, place = FolderMail.IN, readAt = now, paper = FolderMail.SHARED, byPerson = true, filesAt = now))
        val hotel = dao.insertMail(FolderMail(folderId = id, account = "1", box = "INBOX", uid = 1, sender = "desk@hotel.example", senderName = "Hotel Adlon", subject = "Your stay",
            at = now, text = "Check in 18 March 2027 from 15:00. Check out 20 March 2027 by 11:00.", place = FolderMail.IN, readAt = now, filesAt = now))
        val train = FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = paper, kind = Leg.KIND, words = "Train ICE 592",
            value = "2027-03-17T23:17", quote = "Harrowmere Hbf 17.03.2027 ab 23:17 14 ICE 592", at = now,
            plan = Leg(type = Leg.TRAIN, number = "ICE 592", from = Spot("Harrowmere Hbf"), to = Spot("Berlin Hbf"), end = "2027-03-18T00:31").text)
        val stay = FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = hotel, kind = Leg.KIND, words = "Hotel Adlon",
            value = "2027-03-18T15:00", quote = "Check in 18 March 2027 from 15:00.", at = now,
            plan = Leg(type = Leg.STAY, name = "Hotel Adlon", from = Spot("Hotel Adlon"), end = "2027-03-20T11:00").text)
        dao.insertEntries(listOf(train, stay))
    }

    @After fun clean(): Unit = runBlocking<Unit> { dao.clear(); FolderDesk.start.value = null; app.caboose.agent.TripBuild.todayOverride = null }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) { CabooseTheme(theme) { FolderPage(id) {} } }
        }
        page.onAllNodesWithText("Harrowmere Hbf", substring = true).onFirst().assertExists()
        page.onAllNodesWithText("23:17", substring = true).onFirst().assertExists()
        page.onAllNodesWithText("Arrives", substring = true).onFirst().assertExists()
        page.onAllNodesWithText("00:31", substring = true).onFirst().assertExists()
        shot("trip-times-$tag-trip")
        page.onAllNodesWithText("Open the paper").onFirst().performScrollTo().performClick()
        page.onNodeWithText("Harrowmere Hbf 17.03.2027 ab 23:17 14 ICE 592", substring = true).assertExists()
        page.onNodeWithText("Berlin Hbf 18.03.2027 an 00:31 5", substring = true).assertExists()
        page.onAllNodesWithText("The sentence of this entry is not in the paper", substring = true).assertCountEquals(0)
        shot("trip-times-$tag-paper")
    }

    @Test fun lightNormal() = tour("light", 1f, "light")
    @Test fun darkNormal() = tour("dark", 1f, "dark")
    @Test fun lightLargest() = tour("light", 2f, "light-large")
    @Test fun darkLargest() = tour("dark", 2f, "dark-large")
}
