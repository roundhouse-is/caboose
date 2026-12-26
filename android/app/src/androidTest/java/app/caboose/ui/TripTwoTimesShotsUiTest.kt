package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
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
import java.time.LocalDate

/** A booking whose mail and paper tell two times: the next card has both with their mails, and a tap keeps one. All data is invented. */
class TripTwoTimesShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dao = FolderDesk.dao(ctx)

    @Before fun clean(): Unit = runBlocking { dao.clear(); FolderDesk.start.value = null; FolderDesk.busy.value = emptyMap() }
    @After fun tidy(): Unit = runBlocking { dao.clear() }

    private fun open(theme: String, scale: Float) {
        val id = runBlocking {
            val ms = System.currentTimeMillis() - 864_000_000L; val day = LocalDate.now().plusDays(1)
            val f = dao.insert(Folder(name = "Selvhaven in March", state = Folder.KEPT, kind = Folder.TRIP, createdAt = ms, checkedAt = ms, seenAt = ms, said = Folder.NONE))
            suspend fun booked(uid: Long, time: String, subject: String, paper: String) {
                val m = dao.insertMail(FolderMail(folderId = f, account = "", box = "all", uid = uid, messageId = "<t$uid@trip.example>", sender = "post@trip.example", senderName = "Kestrel Cars", subject = subject, at = ms, text = "Pick-up at $time.", place = FolderMail.IN, readAt = ms, termsAt = ms, paper = paper))
                dao.insertEntries(listOf(FolderEntry(folderId = f, kind = Leg.KIND, words = "Rental car", value = "${day}T$time", quote = "Pick-up at $time.", sourceId = m, at = ms,
                    plan = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-7719", from = Spot("Kestrel Cars", address = "4 Harbour Road, 7410 Selvhaven", phone = "+49 30 5550 7788"), end = "${day.plusDays(4)}T17:00").text)))
            }
            booked(1, "10:00", "Your booking KC-7719", ""); booked(2, "17:00", "Voucher KC-7719.pdf", FolderMail.ATTACHED); f
        }
        page.setContent {
            val d = LocalDensity.current; val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { FolderPage(id) {} } }
        }
        wait("Compare the time")
    }
    private fun wait(s: String, there: Boolean = true) = page.waitUntil(10_000) { page.onAllNodesWithText(s, substring = true).fetchSemanticsNodes().isNotEmpty() == there }
    private fun shot(name: String) {
        page.waitForIdle(); val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-card-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun shots(tag: String) { shot("compare-$tag"); page.onAllNodesWithText("17:00").onFirst().performScrollTo(); shot("choices-$tag") }

    @Test fun aTapKeepsOneTimeLightNormal() {
        open("light", 1f); wait("Mail from Kestrel Cars"); shots("light-normal")
        page.onAllNodesWithText("17:00").onFirst().performClick(); wait("Compare the time", false); shot("after-light-normal")
        page.onAllNodesWithText("Undo").onFirst().performClick(); wait("Compare the time")
    }
    @Test fun bothTimesDarkNormal() { open("dark", 1f); shots("dark-normal") }
    @Test fun bothTimesLightLargest() { open("light", 2f); shots("light-largest") }
    @Test fun bothTimesDarkLargest() { open("dark", 2f); shots("dark-largest") }
}
