package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

/** A rail table read from an invented paper: its times belong to their own rows. */
class TableRowsTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val at = java.time.OffsetDateTime.parse("2026-12-01T12:00:00+01:00").toInstant().toEpochMilli()
    private val table = "Harrowmere Hbf 17.12. ab 23:17 14 ICE 592\nBerlin Hbf 18.12. an 00:31 5"

    private fun paper(text: String = table) = FolderMail(id = 1, folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "", subject = "Rail reservation.pdf",
        at = at, text = text, place = FolderMail.IN, readAt = 1, paper = FolderMail.SHARED, byPerson = true, filesAt = 1)

    private fun parsed(m: FolderMail, start: String, end: String = "", from: String = "Harrowmere Hbf", to: String = "Berlin Hbf", quote: String = table): FolderEntry {
        val entry = buildJsonObject {
            put("mail", "1"); put("kind", "plan"); put("type", "train"); put("start", start); if (end.isNotEmpty()) put("until", end)
            put("from", from); put("to", to); put("number", "ICE 592"); put("quote", quote); put("words", "Train")
        }
        val raw = buildJsonObject { put("entries", JsonArray(listOf(entry))) }.toString()
        return FolderRead.parsed(raw, listOf(FolderRead.Piece(m, m.text)), zone)!!.single()
    }

    @Test fun aTableKeepsTheDepartureOfTheFirstStopAndTheArrivalOfTheLast() {
        val e = parsed(paper(), "2026-12-17T23:17", "2026-12-18T00:31", quote = "Harrowmere Hbf 17.12. ab 23:17 14 ICE 592")
        assertEquals("", e.doubt); assertEquals("2026-12-17T23:17", e.value); assertEquals("2026-12-18T00:31", Leg.of(e)!!.end)
        assertEquals("Harrowmere Hbf", Leg.of(e)!!.from.name); assertEquals("Berlin Hbf", Leg.of(e)!!.to.name)
    }

    @Test fun theArrivalTimeNeverBecomesTheDeparture() {
        val e = parsed(paper(), "2026-12-18T00:31", "2026-12-18T00:31", quote = table)
        assertEquals(FolderEntry.COMPARE, e.doubt)
        assertEquals("2026-12-18", e.value)
        assertNull(FolderCheck.time(e.value))
        val state = FolderState(listOf(paper()), listOf(e.copy(id = 1)), zone)
        val trip = FolderTrip.of(state, zone, 1)
        assertNotNull("shown as doubtful in the folder, never vanished", trip)
        assertTrue("doubtful", !trip!!.stops.single().entry.sure)
    }

    @Test fun aTimeIsNeverPairedWithAStationFromAnotherRow() {
        val e = parsed(paper(), "2026-12-17T23:17", "2026-12-17T23:17", quote = table)
        assertEquals(FolderEntry.COMPARE, e.doubt)
        assertNull("the departure time is no arrival", FolderCheck.time(Leg.of(e)!!.end))
    }

    @Test fun aRowWithTwoUnmarkedTimesLeavesTheTimeOutAndAsks() {
        val text = "Harrowmere Hbf 17.12. 23:17 00:31 ICE 592\nBerlin Hbf 18.12. 00:31 23:17 5"
        val e = parsed(paper(text), "2026-12-17T23:17", "2026-12-18T00:31", quote = text)
        assertEquals(FolderEntry.COMPARE, e.doubt); assertNull(FolderCheck.time(e.value)); assertNull(FolderCheck.time(Leg.of(e)!!.end))
    }
}
