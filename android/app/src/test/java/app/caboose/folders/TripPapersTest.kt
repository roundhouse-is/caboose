package app.caboose.folders

import app.caboose.ui.FolderWords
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
    private fun plans(c: JsonObject): List<FolderEntry> {
        val r = row(c); val raw = buildJsonObject { put("entries", JsonArray(c.l("entries").map { JsonObject(it + ("mail" to JsonPrimitive("1"))) })) }.toString()
        return FolderRead.parsed(raw, listOf(FolderRead.Piece(r, r.text)), zone)!!.filter { it.kind == Leg.KIND }
    }

    @Test fun eachBookingOfAPaperIsKeptOnce() {
        val cases = doc.l("papers")
        assertTrue(cases.size >= 3)
        for (c in cases) {
            val got = plans(c); val want = c.l("expect"); val id = c.s("id")
            assertEquals("$id: ${got.map { it.value to it.doubt }}", want.map { it.s("start") to it.s("check") }, got.map { it.value to it.doubt })
            for ((w, e) in want.zip(got)) {
                assertEquals("$id ${e.value} terminal", w.s("terminal"), Leg.of(e)!!.from.terminal)
                assertEquals("$id ${e.value} day", w.b("day_named"), PlanCheck.dayIn(e.value, c.s("text")))
            }
        }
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

    @Test fun aDoubtNamesItsSource() {
        for (c in doc.l("doubts")) assertEquals(c.toString(), c.s("expect"), FolderWords.compare(c.s("source"), c.b("dayless")))
    }

    @Test fun theFolderNamesTheSourceOfAnEntryAndWhetherItsDayStandsThere() {
        val c = doc.l("papers").first { it.s("id") == "a-pass-without-a-day" }
        val p = row(c); val e = plans(c).single().copy(id = 7)
        val mail = FolderMail(id = 2, folderId = 1, account = "1", box = "all", uid = 1, sender = "trips@nordvind.example", subject = "Your booking", at = p.at, text = "Your flight NV418 leaves on Mon 21 Dec 2026 at 11:15.", place = FolderMail.IN, readAt = 1)
        val state = FolderState(listOf(p, mail), listOf(e))
        assertEquals("paper", state.from(e)); assertTrue(state.dayless(e))
        val fromMail = e.copy(id = 8, sourceId = 2, value = "2026-12-21T11:15")
        val other = FolderState(listOf(p, mail), listOf(fromMail))
        assertEquals("mail", other.from(fromMail)); assertFalse(other.dayless(fromMail))
        assertEquals("letter", other.from(fromMail.copy(source = FolderEntry.LETTER)))
    }
}
