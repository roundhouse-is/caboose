package app.caboose.calendar

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** Round 2 reader cases: repeat loops stop after the asked days and never walk the safety bound. */
class IcalRound2Test {
    private val utc = ZoneId.of("UTC")
    private val from = Instant.parse("2026-01-01T00:00:00Z")
    private val to = Instant.parse("2027-01-01T00:00:00Z")

    private fun never(rule: String) = """
        BEGIN:VCALENDAR
        VERSION:2.0
        BEGIN:VEVENT
        UID:never@example.test
        DTSTAMP:20260101T080000Z
        DTSTART:20260101T090000Z
        DTEND:20260101T093000Z
        RRULE:$rule
        SUMMARY:Never
        END:VEVENT
        END:VCALENDAR
    """.trimIndent()

    @Test fun aRuleThatNeverMatchesStopsAtTheAskedDaysForEveryFrequency() {
        val expected = mapOf(
            "FREQ=DAILY;BYDAY=MO;BYSETPOS=100" to 368,
            "FREQ=WEEKLY;BYDAY=MO;BYSETPOS=100" to 53,
            "FREQ=MONTHLY;BYDAY=MO;BYSETPOS=100" to 13,
            "FREQ=YEARLY;BYMONTH=1;BYDAY=MO;BYSETPOS=100" to 2,
        )
        for ((rule, periods) in expected) {
            val (got, walked) = Ical.occurrencesCounted(never(rule), from, to, "Work", utc)
            assertEquals(rule, emptyList<Occurrence>(), got)
            assertEquals(rule, periods, walked)
        }
    }
}
