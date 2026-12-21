package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.OffsetDateTime
import java.time.ZoneId

/** Bookings read from a paper or a mail, the papers, terminals and doubts of trips.json, which the iPhone app reads too. */
class TripPapersTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/trips.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.b(k: String) = this[k]!!.jsonPrimitive.boolean
    private fun JsonObject.l(k: String) = this[k]!!.jsonArray.map { it.jsonObject }
    private val zone = ZoneId.of("Europe/Berlin")

    private fun row(c: JsonObject): FolderMail {
        val at = OffsetDateTime.parse(c.s("at")).toInstant().toEpochMilli()
        val m = if (c.b("added")) FolderPapers.added(1, FolderMail.CAMERA, "Screenshot", at, c.s("text"))
        else FolderMail(folderId = 1, account = "1", box = "all", uid = 1, sender = "trips@nordvind.example", senderName = "Nordvind Air", subject = "Your booking", at = at, text = c.s("text"), place = FolderMail.IN, readAt = 1)
        return m.copy(id = 1)
    }
    @Test fun aPaperGoesInWithTheDayItWasAddedAndNoOtherDay() {
        for (c in doc.l("papers")) {
            val r = row(c); val text = FolderRead.input("Trip", listOf(FolderRead.Piece(r, r.text)), zone)
            val head = text.lines().takeWhile { it != "---" }
            assertTrue("${c.s("id")}: $head", c.s("header") in head)
            assertEquals(c.s("id"), !c.b("added"), head.any { it.startsWith("date: ") })
        }
        assertTrue(FolderRead.entries("English").contains("The day on which the person added a paper is never the day of a booking, a journey or a stay."))
    }

    @Test fun aTerminalIsReadWithoutItsWord() {
        for (pair in doc["terminals"]!!.jsonArray) {
            val (written, want) = pair.jsonArray.map { it.jsonPrimitive.content }
            val leg = Leg.of(FolderEntry(folderId = 1, kind = Leg.KIND, quote = "", plan = Leg(Leg.FLIGHT, from = Spot("Kornmark", terminal = written)).text))!!
            assertEquals(written, want, leg.from.terminal)
            if (want.isNotEmpty()) assertTrue(leg.line("2026-12-21T11:15"), leg.line("2026-12-21T11:15").contains("terminal $want"))
        }
    }
}
