package app.caboose.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.TripBuild
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

/** A mail of another trip to the trip's town waits with Start a folder for it, which starts a new trip. All data is invented. */
class TripSearchUiTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val folders = FolderDesk.dao(ctx)

    // Before the trip, as the page of a trip that is over asks nothing.
    @Before fun clean(): Unit = runBlocking { folders.clear(); FolderDesk.start.value = null; TripBuild.todayOverride = LocalDate.of(2026, 12, 20) }
    @After fun tidy(): Unit = runBlocking { folders.clear(); FolderDesk.start.value = null; TripBuild.todayOverride = null }

    @Test fun startAFolderForItStartsTheTripWithItsPlaceAndDays() {
        val id = runBlocking {
            Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")), onboarded = true) }
            val now = System.currentTimeMillis()
            // Marked as closed once, so that the trip stays open whatever day the test runs on.
            val data = TripData(listOf(TripStated("Selvhaven", "2026-12-23", "2026-12-30", TripStated.MINE)), from = "2026-12-23", to = "2026-12-30", closed = true)
            val f = folders.insert(Folder(name = "Selvhaven trip", state = Folder.KEPT, kind = Folder.TRIP, trip = data.text, createdAt = now, checkedAt = now, said = Folder.NONE))
            folders.insertMail(FolderMail(folderId = f, account = "1", box = "all", uid = 2, sender = "stays@pension-lind.example", senderName = "Pension Lind", subject = "Your booking at Pension Lind", at = now,
                text = "Booking number: PL-7730\n", place = FolderMail.WAITS, why = FolderFit.OTHER + "Another trip to Selvhaven, 4 to 8 May 2027?"))
            f
        }
        rule.setContent { CabooseTheme("light") { FolderPage(id) {} } }
        rule.waitUntil(5_000) { rule.onAllNodesWithTextCount("Another trip to Selvhaven, 4 to 8 May 2027?") > 0 }
        rule.onNodeWithText("Start a folder for it").performScrollTo().performClick()
        assertEquals("Trip to Selvhaven, 4 to 8 May 2027", FolderDesk.start.value?.about)
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(t: String) = onAllNodesWithText(t).fetchSemanticsNodes().size
}
