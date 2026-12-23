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

    private fun rule(rule: String, from: String, start: String = "20260105T090000Z") =
        Ical.occurrences(never(rule).replace("20260101T090000Z", start).replace("DTEND:20260101T093000Z\n", ""), Instant.parse(from), Instant.parse(from).plusSeconds(86_400), "Work", utc).map { it.repeatUnread }

    /** An unread repeat is shown as a warning on each day. One whose count has run out is over. */
    @Test fun anUnreadRepeatWhoseCountHasRunOutIsGone() {
        val twice = "FREQ=DAILY;BYHOUR=9,15;COUNT=4"
        assertEquals(listOf(true), rule(twice, "2026-01-06T00:00:00Z"))
        assertEquals(emptyList<Boolean>(), rule(twice, "2026-03-01T00:00:00Z"))
        // Not each month has a 31st, so eight times last longer than four months.
        val last = "FREQ=MONTHLY;BYMONTHDAY=31;BYHOUR=9,15;COUNT=8"
        assertEquals(listOf(true), rule(last, "2026-07-31T00:00:00Z", "20260131T090000Z"))
        // The first day has no eight o'clock left, so the second one is in 2027.
        assertEquals(listOf(true), rule("FREQ=YEARLY;BYHOUR=8;COUNT=2", "2027-06-01T00:00:00Z", "20250601T090000Z"))
        // Hours that no count ends stay unread.
        assertEquals(listOf(true), rule("FREQ=DAILY;BYHOUR=9,15", "2026-03-01T00:00:00Z"))
    }

    @Test fun aPlaceInAListOfOneIsReadAsThePlainRepeat() {
        for (r in listOf("FREQ=DAILY;BYHOUR=9;BYSETPOS=1", "FREQ=WEEKLY;BYMINUTE=0;BYSETPOS=-1", "FREQ=MONTHLY;BYMONTH=1,2,3,4,5,6,7,8,9,10,11,12;BYSETPOS=1"))
            assertEquals(r, listOf(false), rule(r, if ("MONTHLY" in r) "2026-02-05T00:00:00Z" else "2026-01-12T00:00:00Z"))
        for (r in listOf("FREQ=DAILY;BYSETPOS=1", "FREQ=DAILY;BYHOUR=9;BYSETPOS=2", "FREQ=DAILY;BYHOUR=9,15;BYSETPOS=1"))
            assertEquals(r, listOf(true), rule(r, "2026-01-12T00:00:00Z"))
    }
}
