package app.caboose.calendar

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** The cases in time.json, which the iPhone app reads too. */
class TimeMomentsTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/time.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.b(k: String) = this[k]?.jsonPrimitive?.booleanOrNull ?: true
    private fun JsonObject.l(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonObject }
    private fun JsonObject.all(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }

    private fun row(e: JsonObject) = Moments.Row(
        from = e.s("from"), name = e.s("name"), kind = e.s("kind").ifBlank { "event" }, what = e.s("what"),
        role = e.s("role"), start = e.s("start"), end = e.s("end"), zone = e.s("zone"),
        zoneFrom = e.s("zone_from").ifBlank { "guessed" }, precision = e.s("precision"),
        booking = e.s("booking"), leg = e.s("leg"), place = e.s("place"),
        state = e.s("state").ifBlank { "sure" }, doubt = e.s("doubt"), grounded = e.b("grounded"),
        saidAt = e.s("said_at").toLongOrNull() ?: 0L, secret = e["secret"]?.jsonPrimitive?.booleanOrNull ?: false,
    )

    private fun input(c: JsonObject): Moments.Input {
        val rows = c.l("rows").map(::row)
        val unread = c["unread"]?.jsonObject.orEmpty().mapValues { it.value.jsonPrimitive.content }
        val map = Moments.SOURCES.associateWith { s ->
            if (unread.containsKey(s)) Moments.Read.Unread(unread.getValue(s))
            else Moments.Read.Rows(rows.filter { it.from == s })
        }
        return Moments.Input(map)
    }

    private fun atDate(s: String, zone: ZoneId): Instant = java.time.LocalDate.parse(s.take(10)).atStartOfDay(zone).toInstant()

    @Test fun zonesAndClocks() {
        val cases = doc.l("f")
        assertEquals(14, cases.size)
        for (c in cases) {
            val zone = ZoneId.of(c.s("zone"))
            val got = Moments.between(atDate(c.s("from"), zone), atDate(c.s("to"), zone), zone, input(c))
            assertEquals(c.s("id") + " lines", c.all("lines").joinToString("\n"), Moments.text(got))
        }
    }

    @Test fun questionsByDate() {
        val cases = doc.l("g")
        assertEquals(44, cases.size)
        for (c in cases) {
            val zone = ZoneId.of(c.s("zone"))
            val got = Moments.between(atDate(c.s("from"), zone), atDate(c.s("to"), zone), zone, input(c))
            assertEquals(c.s("id"), c.all("lines").joinToString("\n"), Moments.text(got))
        }
    }

    @Test fun plainNothingOnlyWhenEverySourceWasRead() {
        val zone = ZoneId.of("UTC")
        val from = Instant.parse("2026-12-15T00:00:00Z")
        val to = Instant.parse("2026-12-16T00:00:00Z")
        assertEquals("nothing", Moments.text(Moments.between(from, to, zone, Moments.Input())))
        val unread = Moments.Input(mapOf("calendar" to Moments.Read.Unread("No calendar.")))
        assertTrue(Moments.text(Moments.between(from, to, zone, unread)).contains("Not read: calendar: No calendar."))
    }
}
