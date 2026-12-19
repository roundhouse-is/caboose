package app.caboose.folders

import app.caboose.mail.Mime
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId

/** A car rental that a relay brought reads as a leg of the trip: from its booking data, and from its words through the model. */
class RelayTripTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val doc = Json.parseToJsonElement(javaClass.getResource("/relay-mails.json")!!.readText()).jsonObject
    private val mails = doc.getValue("mails").jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()

    private fun mail(file: String): FolderMail {
        val p = Mime.parse(javaClass.getResource("/$file")!!.readBytes())
        return FolderMail(id = 1, folderId = 1, account = "1", box = "all", uid = 1, sender = "reply@rentacar.example", subject = p.header("subject"),
            at = Mime.dateMs(p.header("date")), text = p.text, data = p.data, place = FolderMail.IN)
    }

    private fun legOf(start: String, l: Leg) = mapOf("type" to l.type, "booking" to l.booking, "name" to l.name, "start" to start, "end" to l.end, "from" to l.from.name, "to" to l.to.name)
    private fun want(o: JsonObject) = mapOf("type" to o.s("type"), "booking" to o.s("booking"), "name" to o.s("name"), "start" to o.s("start"), "end" to o.s("end"), "from" to o.s("from"), "to" to o.s("to"))

    @Test fun theBookingDataGivesTheLeg() {
        for (c in mails) {
            val m = mail(c.s("file"))
            assertEquals(c.s("file"), c.getValue("bookings").jsonArray.map { want(it.jsonObject) }, Bookings.of(m.data, m.text).map { legOf(it.start, it.leg) })
        }
    }

    @Test fun theWordsGiveTheLegThroughTheModel() {
        for (c in mails.filter { "model" in it }) {
            val m = mail(c.s("file"))
            val raw = buildJsonObject { put("entries", JsonArray(listOf(JsonObject(c.getValue("model").jsonObject + ("mail" to JsonPrimitive("1")))))) }.toString()
            val e = FolderRead.parsed(raw, listOf(FolderRead.Piece(m, m.text)), zone)!!.single()
            assertEquals(c.s("file"), "", e.doubt)
            assertEquals(c.s("file"), want(c.getValue("leg").jsonObject), legOf(e.value, Leg.of(e)!!))
        }
    }
}
