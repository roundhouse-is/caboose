package app.caboose.folders

import app.caboose.mail.MailData
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

/** A sentence that is not in its paper waits as a check and sets no trip time or step day. */
class PaperTruthTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val at = java.time.OffsetDateTime.parse("2026-12-01T12:00:00+01:00").toInstant().toEpochMilli()
    private val table = "Harrowmere Hbf 17.12. ab 23:17 14 ICE 592\nBerlin Hbf 18.12. an 00:31 5"

    private fun paper(text: String = table, data: String = "") = FolderMail(id = 1, folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "", subject = "Rail reservation.pdf",
        at = at, text = text, place = FolderMail.IN, readAt = 1, paper = FolderMail.SHARED, byPerson = true, filesAt = 1, data = data)

    private fun parsed(m: FolderMail, start: String, quote: String): FolderEntry {
        val entry = buildJsonObject {
            put("mail", "1"); put("kind", "plan"); put("type", "train"); put("start", start)
            put("from", "Harrowmere Hbf"); put("to", "Berlin Hbf"); put("number", "ICE 592"); put("quote", quote); put("words", "Train")
        }
        val raw = buildJsonObject { put("entries", JsonArray(listOf(entry))) }.toString()
        return FolderRead.parsed(raw, listOf(FolderRead.Piece(m, m.text)), zone)!!.single()
    }

    @Test fun aQuoteThatIsNotInItsPaperNeverBecomesAFact() {
        val m = paper(data = MailData.of("""<script type="application/ld+json">{"@context":"http://schema.org","@type":"TrainReservation","reservationStatus":"Confirmed","reservationFor":{"@type":"TrainTrip","trainNumber":"ICE 592","departureStation":{"name":"Harrowmere Hbf"},"arrivalStation":{"name":"Berlin Hbf"},"departureTime":"2026-12-17T23:17:00+01:00","arrivalTime":"2026-12-18T00:31:00+01:00"}}</script>"""))
        assertTrue(m.data.isNotEmpty())
        val wrong = parsed(m, "2026-12-18T00:31", "Harrowmere Hbf an 00:31")
        assertEquals(FolderEntry.COMPARE, wrong.doubt)
        val doubtful = FolderTrip.of(FolderState(listOf(m), listOf(wrong.copy(id = 1)), zone), zone, 1)
        assertTrue("shown as doubtful in the folder, never vanished", doubtful != null && !doubtful.stops.single().entry.sure)
        val joined = Bookings.join(m, listOf(wrong)).single()
        assertTrue(joined.sure)
        if (joined.quote.isNotEmpty()) assertNotNull("a sure entry with a quote must have that quote in its paper", FolderCheck.find(m.text, joined.quote))
        val state = FolderState(listOf(m), listOf(joined.copy(id = 1)), zone)
        assertTrue("the wrong time is not on the trip", state.plans.none { it.value == "2026-12-18T00:31" })
    }

    @Test fun aStepWhoseDayDoesNotAgreeWithItsSentenceSetsNoDate() {
        val m = paper("Please send the receipt by 20 December.")
        val raw = """{"entries":[{"mail":"1","kind":"todo","who":"owner","words":"Send the receipt","last_day":"2026-12-19","quote":"Please send the receipt by 20 December."}]}"""
        val step = FolderRead.parsed(raw, listOf(FolderRead.Piece(m, m.text)), zone)!!.single()
        assertEquals(FolderEntry.COMPARE, step.doubt)
        val state = FolderState(listOf(m), listOf(step.copy(id = 1)), zone)
        assertTrue("not the next step until checked", state.openSteps.isEmpty()); assertNull(state.next)
        val checked = step.copy(id = 1, due = "2026-12-20", confirmed = true)
        assertEquals("confirmed by the person", 1, FolderState(listOf(m), listOf(checked), zone).openSteps.size)
    }
}
