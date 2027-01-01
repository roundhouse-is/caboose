package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** Every train of a paper with a way out and a way back stays in the folder, from trip-ways.json, which the iPhone reads too. */
class TripWaysTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/trip-ways.json")!!.readText()).jsonObject
    private val zone = ZoneId.of(doc.s("zone"))
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()
    private fun JsonObject.l(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonObject }

    @Test fun noTrainIsLost() {
        val cases = doc.l("cases"); assertEquals(10, cases.size); val wrong = ArrayList<String>()
        for (c in cases) for (turn in if (c.s("orders") == "true") listOf(false, true) else listOf(false)) {
            val days = c.l("mails").map { Instant.parse(it.s("at")).toEpochMilli() }.let { if (turn) it.reversed() else it }
            val mails = c.l("mails").mapIndexed { i, m -> FolderMail(id = m.s("id").toLong(), folderId = 1, account = "1", box = "all", uid = i + 1L, sender = "post@rail.example", senderName = "Beispielbahn", subject = "Ticket", at = days[i], text = m.s("text"), place = FolderMail.IN, paper = if (m.s("paper") == "true") FolderMail.ATTACHED else "") }
            val read = c.l("mails").zip(mails).flatMap { (o, m) -> FolderRead.parsed(buildJsonObject { put("entries", o["entries"]!!) }.toString(), listOf(FolderRead.Piece(m, m.text)), zone)!! }.mapIndexed { i, e -> e.copy(id = i + 1L) }
            val state = FolderState(mails, FolderState.settle(Leg.once(read), mails, zone), zone); val x = c["expect"]!!.jsonObject; val trip = FolderTrip.of(state, zone, least = 1)!!
            val got = trip.stops.sortedBy { it.start }.map { "${it.start} ${it.leg.from.name} ${it.leg.to.name}" + if (it.doubtful) " ?" else "" }; val name = c.s("id") + if (turn) ", turned" else ""
            if (got != x["trains"]!!.jsonArray.map { it.jsonPrimitive.content }) wrong += "$name: want ${x["trains"]}, got $got"
            val next = trip.next(LocalDateTime.parse(c.s("now")).atZone(zone).toInstant()).firstOrNull()?.words
            if (next != x.s("next")) wrong += "$name, next: want ${x.s("next")}, got $next"
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }
}
