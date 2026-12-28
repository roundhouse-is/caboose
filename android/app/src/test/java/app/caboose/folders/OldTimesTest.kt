package app.caboose.folders

import app.caboose.ui.FolderWords
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId

/** What a new day or time took the place of, from old-times.json, which the iPhone app reads too. */
class OldTimesTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/old-times.json")!!.readText()).jsonObject
    private val zone = ZoneId.of("Europe/Berlin")
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()
    private fun cases(k: String) = doc.getValue(k).jsonArray.map { it.jsonObject }

    @Test fun aBookingShowsOnlyWhatMoved() {
        for (c in cases("stops")) {
            val entries = VectorEntries.ofRows(c.getValue("entries").jsonArray).map { if ("was" in c) it.copy(source = FolderEntry.SAID, fix = FolderEntry.MINE, was = c.s("was")) else it }
            val stop = FolderTrip.of(FolderState(emptyList(), entries, zone), zone, least = 1)!!.stops.single()
            assertEquals(c.s("id"), c.s("before") to c.s("endBefore"), stop.before to stop.endBefore)
        }
    }

    /** The card under an answer has the day and time of the chat. */
    @Test fun aCardSaysMovedOnlyWhenItMoved() {
        for (c in cases("stops").filter { "was" !in it }) {
            val entries = VectorEntries.ofRows(c.getValue("entries").jsonArray); val state = FolderState(emptyList(), entries, zone)
            val now = app.caboose.ui.BookingNow.of(entries.first().id, entries.first().value, state, AgreementTerms.of(entries, emptyList(), zone), java.time.Instant.parse("2027-01-01T10:00:00Z"))
            assertEquals(c.s("id"), c.s("before").isNotEmpty(), now?.moved)
        }
    }

    @Test fun aRowStrikesOutOnlyWhatMoved() {
        for (c in cases("rows")) {
            val old = VectorEntries.of(c.getValue("old").jsonObject); val new = VectorEntries.of(c.getValue("new").jsonObject)
            assertEquals("${c.s("id")} struck", c.s("struck"), FolderWords.struck(old, new).orEmpty())
            if ("now" in c) assertEquals("${c.s("id")} now", c.s("now"), FolderWords.now(new, old).orEmpty())
            assertEquals("${c.s("id")} over", c.getValue("over").jsonPrimitive.boolean, FolderWords.over(new, old))
        }
    }

    /** This phone says in the row of a booking that it was cancelled. */
    @Test fun aCancelledBookingThatGoesAgainIsStruckOut() {
        val new = FolderEntry(kind = Leg.KIND, words = "Flight", value = "2027-01-14T10:00", quote = "", plan = Leg(type = Leg.FLIGHT, number = "NV 412").text)
        val old = new.copy(value = "2027-01-14", plan = Leg(type = Leg.FLIGHT, number = "NV 412", cancelled = true).text)
        assertEquals("Thursday 14 January 2027, cancelled", FolderWords.struck(old, new))
    }
}
