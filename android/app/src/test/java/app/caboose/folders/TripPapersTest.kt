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

    @Test fun aTerminalIsReadWithoutItsWord() {
        for (pair in doc["terminals"]!!.jsonArray) {
            val (written, want) = pair.jsonArray.map { it.jsonPrimitive.content }
            val leg = Leg.of(FolderEntry(folderId = 1, kind = Leg.KIND, quote = "", plan = Leg(Leg.FLIGHT, from = Spot("Kornmark", terminal = written)).text))!!
            assertEquals(written, want, leg.from.terminal)
            if (want.isNotEmpty()) assertTrue(leg.line("2026-12-21T11:15"), leg.line("2026-12-21T11:15").contains("terminal $want"))
        }
    }
}
