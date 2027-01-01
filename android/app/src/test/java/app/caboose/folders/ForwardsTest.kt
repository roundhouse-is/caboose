package app.caboose.folders

import app.caboose.mail.Forwarded
import app.caboose.mail.ImapSearch
import app.caboose.mail.Mime
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

/** The shared forward vectors, read exactly as the iPhone app reads them. */
class ForwardsTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/forwards.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun cases(k: String) = doc.getValue(k).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
    private fun day(ms: Long) = if (ms == 0L) "" else Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString()
    private fun iso(ms: Long) = if (ms == 0L) "" else Instant.ofEpochMilli(ms).toString()

    @Test fun aForwardIsReadByItsOriginal() {
        for (c in cases("reads")) {
            val e = c.getValue("expect").jsonObject; val r = Forwarded.read(c.s("subject"), c.s("text"))
            assertEquals(c.s("name"), listOf(e["forwarded"]!!.jsonPrimitive.boolean, e.s("sender"), e.s("name"), e.s("subject"), e.s("day")), listOf(r.forwarded, r.sender, r.name, r.subject, day(r.at)))
        }
    }

    @Test fun aForwardBodyIsolatesTheOriginal() {
        for (c in cases("bodies")) {
            assertEquals(c.s("name"), c.s("expect"), Forwarded.body(c.s("subject"), c.s("text")))
        }
    }

    @Test fun forwardTimesParseAcrossLocalesAndZones() {
        for (c in cases("times")) {
            assertEquals(c.s("name"), c.s("expect"), iso(Forwarded.time(c.s("time"))))
        }
    }

    @Test fun aFolderJudgesTheOriginalAndReadsTheDataInsideAForwardedPart() {
        for (c in cases("mails")) {
            val e = c.getValue("expect").jsonObject; val name = c.s("name")
            val p = Mime.parse(c.s("raw").replace("\n", "\r\n").toByteArray())
            val h = p.headers
            val j = Forwarded.judge(Mime.address(h.getValue("from")).second, Mime.address(h.getValue("from")).first, h.getValue("subject"), Forwarded.time(h.getValue("date")), p.text)
            assertEquals("$name sender", e.s("sender"), j.sender); assertEquals("$name name", e.s("senderName"), j.name)
            assertEquals("$name original", e.s("original"), j.original); assertEquals("$name originalName", e.s("originalName"), j.originalName)
            assertEquals("$name subject", e.s("subject"), j.subject); assertEquals("$name day", e.s("day"), day(j.at))
            assertTrue("$name text ${p.text}", p.text.contains(e.s("textHas")))
            val got = Bookings.of(p.data, p.text).map { Triple(it.leg.booking, it.leg.name, it.start) }
            assertEquals("$name bookings", e.getValue("bookings").jsonArray.map { Triple(it.jsonObject.s("booking"), it.jsonObject.s("name"), it.jsonObject.s("start")) }, got)
            assertTrue("$name the forwarder is no provider", got.none { it.second.contains("Partner") })
        }
    }

    @Test fun aSenderIsSearchedAlsoByItsWordsSoAForwardIsFound() {
        for (c in cases("searches")) assertEquals(c.s("name"), c.getValue("expect").jsonArray.map { it.jsonPrimitive.content }, ImapSearch.forSender(c.s("sender"), c.s("since")))
    }
}
