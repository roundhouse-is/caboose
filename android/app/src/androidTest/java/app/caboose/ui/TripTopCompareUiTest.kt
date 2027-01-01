package app.caboose.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.*
import app.caboose.folders.*
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** A sure line in Next, then a doubtful one: the doubtful line carries its Compare text. */
class TripTopCompareUiTest {
    @get:Rule val page = createComposeRule()

    @Test fun aDoubtfulSecondLineInNextShowsItsCompareText() {
        val zone = ZoneId.of("Europe/Berlin")
        val base = Instant.parse("2026-12-22T09:00:00Z").toEpochMilli()
        val mail = FolderMail(id = 1, folderId = 1, account = "", box = "all", uid = 1, sender = "rail@example", subject = "Ticket",
            at = base, text = "Ticket", place = FolderMail.IN, readAt = base)
        fun leg(id: Long, number: String, start: String, doubt: String) = FolderEntry(id = id, folderId = 1, kind = Leg.KIND, words = "Train",
            value = start, quote = "Train", sourceId = 1, at = base, doubt = doubt,
            plan = Leg(type = Leg.TRAIN, number = number, booking = "B-$id", from = Spot("Ammerfeld Hbf"), to = Spot("Tindvik"), end = "2027-02-09T18:00").text)
        val entries = listOf(leg(1, "ICE 9903", "2027-02-09T13:14", ""), leg(2, "RE98", "2027-02-09T14:00", FolderEntry.COMPARE))
        val state = FolderState(listOf(mail), entries, zone)
        val trip = FolderTrip.of(state, zone, least = 1)!!
        val now = java.time.ZonedDateTime.of(2027, 2, 9, 10, 0, 0, 0, zone).toInstant()
        assertTrue("the second line is the doubtful train", trip.next(now).getOrNull(1)?.stop?.doubtful == true)
        val acts = TripActs(open = true, show = {}, fix = {}, file = {}, close = {})
        page.setContent { CabooseTheme("light") { TripTop(trip, now, emptyList(), acts) } }
        page.waitForIdle()
        page.onNodeWithText("Compare the time, number and place: 14:00, RE98, Ammerfeld Hbf, Tindvik are not in its source.").assertExists()
    }
}
