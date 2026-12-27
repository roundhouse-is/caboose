package app.caboose.calendar

import app.caboose.cards.FactRow
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Free or taken by what, for the time that was asked for. Shared with the iPhone app. */
class AskedTimeTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test fun theAskedTimeIsFreeOrTakenByWhat() {
        for (c in Json.parseToJsonElement(javaClass.getResource("/asked-time.json")!!.readText()).jsonObject["cases"]!!.jsonArray.map { it.jsonObject }) {
            fun s(k: String) = c[k]?.jsonPrimitive?.content.orEmpty()
            val rows = c["rows"]!!.jsonArray.map { json.decodeFromJsonElement<FactRow>(it) }
            val got = AskedTime.words(rows, s("gap"), LocalDateTime.parse(s("from")), LocalDateTime.parse(s("to")))
            assertEquals(s("name"), s("want"), got)
            assertEquals(s("name"), s("beside"), AskedTime.unseen(got, c["unseen"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }))
        }
    }

    @Test fun onlyATimeOfTheDayIsAsked() {
        val now = ZonedDateTime.of(2026, 12, 14, 10, 0, 0, 0, ZoneId.of("Europe/Berlin"))
        fun asked(from: String, to: String) = AskedTime.asked(from, to, CalendarRead.window(from, to, false, now))
        assertTrue(asked("2026-12-15T15:00", "2026-12-15T16:00")); assertTrue(asked("2026-12-15T15:00:00", "2026-12-15T16:00:00")); assertTrue(asked("2026-12-15T22:00", "2026-12-16T01:00"))
        assertFalse(asked("2026-12-15", "2026-12-15")); assertFalse(asked("tomorrow", "")); assertFalse(asked("2026-12-15T15:00", ""))
        assertFalse(asked("2026-12-15T00:00", "2026-12-15T23:59")); assertFalse(asked("2026-12-15T08:00", "2026-12-18T18:00"))
        val days = AskedTime.days(CalendarRead.window("2026-12-15T22:00", "2026-12-16T00:00", false, now))
        assertEquals("2026-12-15T00:00" to "2026-12-16T00:00", "${days.from.toLocalDateTime()}" to "${days.to.toLocalDateTime()}")
    }
}
