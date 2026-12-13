package app.caboose.surfaces

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduleTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private fun at(s: String, zone: ZoneId = berlin) = ZonedDateTime.parse(s).withZoneSameInstant(zone)
    private fun next(kind: String, h: Int, m: Int, now: ZonedDateTime, once: Long = 0, enabled: Boolean = true) = Plan.nextRun(kind, h, m, once, enabled, now)

    @Test fun dailyLaterToday() {
        assertEquals(at("2026-12-11T07:30:00+01:00[Europe/Berlin]"), next("daily", 7, 30, at("2026-12-11T06:00:00+01:00[Europe/Berlin]")))
    }

    @Test fun dailyRollsToTomorrowWhenPassedOrExactlyNow() {
        val t = at("2026-12-11T07:30:00+01:00[Europe/Berlin]")
        assertEquals(t.plusDays(1), next("daily", 7, 30, t))
        assertEquals(t.plusDays(1), next("daily", 7, 30, t.plusMinutes(1)))
    }

    @Test fun weekdaysSkipTheWeekend() {
        // Fri 11 Dec 2026, after the time: next is Monday 14 Dec.
        val n = next("weekdays", 7, 30, at("2026-12-11T09:00:00+01:00[Europe/Berlin]"))!!
        assertEquals(DayOfWeek.MONDAY, n.dayOfWeek)
        assertEquals(14, n.dayOfMonth)
        // Saturday morning also lands on Monday.
        assertEquals(14, next("weekdays", 7, 30, at("2026-12-12T01:00:00+01:00[Europe/Berlin]"))!!.dayOfMonth)
        // Thursday evening lands on Friday.
        assertEquals(DayOfWeek.FRIDAY, next("weekdays", 7, 30, at("2026-12-10T20:00:00+01:00[Europe/Berlin]"))!!.dayOfWeek)
    }

    @Test fun weeklyPicksTheChosenDay() {
        val sun = Repeat.weekly(DayOfWeek.SUNDAY)
        val n = next(sun, 9, 0, at("2026-12-11T09:00:00+01:00[Europe/Berlin]"))!!
        assertEquals(DayOfWeek.SUNDAY, n.dayOfWeek)
        assertEquals(13, n.dayOfMonth)
    }

    @Test fun weeklyOnTheSameDayBeforeAndAfterTheTime() {
        val fri = Repeat.weekly(DayOfWeek.FRIDAY)
        assertEquals(11, next(fri, 10, 0, at("2026-12-11T09:00:00+01:00[Europe/Berlin]"))!!.dayOfMonth)
        // After the time it waits a full week, which is the 8-day window's far edge.
        assertEquals(18, next(fri, 10, 0, at("2026-12-11T10:00:00+01:00[Europe/Berlin]"))!!.dayOfMonth)
    }

    @Test fun malformedWeeklyNeverFires() {
        assertNull(next("weekly:9", 7, 0, at("2026-12-11T06:00:00+01:00[Europe/Berlin]")))
        assertNull(next("weekly:x", 7, 0, at("2026-12-11T06:00:00+01:00[Europe/Berlin]")))
    }

    @Test fun onceOnlyInTheFuture() {
        val now = at("2026-12-11T06:00:00+01:00[Europe/Berlin]")
        val later = now.plusHours(2).toInstant().toEpochMilli()
        assertEquals(now.plusHours(2).toInstant(), next("once", 8, 0, now, once = later)!!.toInstant())
        assertNull(next("once", 8, 0, now, once = now.minusHours(1).toInstant().toEpochMilli()))
    }

    @Test fun disabledNeverFires() {
        assertNull(next("daily", 7, 30, at("2026-12-11T06:00:00+01:00[Europe/Berlin]"), enabled = false))
    }

    @Test fun springForwardKeepsTheWallClock() {
        // Berlin clocks jump 02:00 to 03:00 on Sun 29 Mar 2026. 07:30 stays 07:30 local, which is 05:30Z.
        val n = next("daily", 7, 30, at("2026-03-28T08:00:00+01:00[Europe/Berlin]"))!!
        assertEquals(java.time.Instant.parse("2026-03-29T05:30:00Z"), n.toInstant())
        assertEquals(7, n.hour)
    }

    @Test fun aTimeInTheSpringGapMovesForward() {
        val n = next("daily", 2, 30, at("2026-03-28T03:00:00+01:00[Europe/Berlin]"))!!
        assertEquals(java.time.Instant.parse("2026-03-29T01:30:00Z"), n.toInstant())
        assertEquals(3, n.hour)
    }

    @Test fun fallBackKeepsTheWallClock() {
        // Clocks go back on Sun 25 Oct 2026, so 07:30 local is 06:30Z, not 05:30Z.
        val n = next("daily", 7, 30, at("2026-10-24T08:00:00+02:00[Europe/Berlin]"))!!
        assertEquals(java.time.Instant.parse("2026-10-25T06:30:00Z"), n.toInstant())
    }

    @Test fun weeklyAcrossDstStaysOnItsDay() {
        val sat = Repeat.weekly(DayOfWeek.SATURDAY)
        val n = next(sat, 7, 30, at("2026-03-22T12:00:00+01:00[Europe/Berlin]"))!!
        assertEquals(28, n.dayOfMonth)
        val m = next(Repeat.weekly(DayOfWeek.SUNDAY), 7, 30, at("2026-03-22T12:00:00+01:00[Europe/Berlin]"))!!
        assertEquals(java.time.Instant.parse("2026-03-29T05:30:00Z"), m.toInstant())
    }

    @Test fun exactAlarmWhenAllowedWorkerOtherwise() {
        assertEquals(Plan.Route.ALARM, Plan.route(hasNext = true, canExact = true))
        assertEquals(Plan.Route.WORKER, Plan.route(hasNext = true, canExact = false))
        assertEquals(Plan.Route.NONE, Plan.route(hasNext = false, canExact = true))
        assertEquals(Plan.Route.NONE, Plan.route(hasNext = false, canExact = false))
    }

    @Test fun snoozeIsOneHourFromNow() {
        assertEquals(1_000L + 3_600_000L, Plan.snoozeAt(1_000L))
        assertEquals(3_600_000L, Plan.snoozeDelayMs(1_000L, Plan.snoozeAt(1_000L)))
        assertEquals(0L, Plan.snoozeDelayMs(5_000L, 1_000L))
    }

    @Test fun accessNamesWhatARunMayTouch() {
        assertEquals("Read only. No sending.", Plan.access(emptyList()))
        assertEquals("Read only. No sending.", Plan.access(listOf("read", "read")))
        assertTrue(Plan.access(listOf("read", "phone")).contains("asks first"))
        assertTrue(Plan.access(listOf("remote")).contains("asks first"))
        assertTrue(Plan.access(listOf("read", "local")).contains("saves"))
    }

    @Test fun statusMarksOnlyTheNextRunQueued() {
        assertEquals("QUEUED", Plan.status(enabled = true, fault = false, done = false, isNext = true))
        assertEquals("READY", Plan.status(true, false, false, false))
        assertEquals("FAULT", Plan.status(true, true, false, true))
        assertEquals("PAUSED", Plan.status(false, false, false, false))
        assertEquals("DONE", Plan.status(false, false, true, false))
    }

    @Test fun nextIndexIsTheEarliestEnabled() {
        val now = at("2026-12-11T06:00:00+01:00[Europe/Berlin]")
        assertEquals(1, Plan.nextIndex(listOf(now.plusHours(5), now.plusHours(1), null, now.plusHours(3))))
        assertEquals(-1, Plan.nextIndex(listOf(null, null)))
        assertEquals(-1, Plan.nextIndex(emptyList()))
    }

    @Test fun repeatKinds() {
        assertEquals(DayOfWeek.WEDNESDAY, Repeat.dayOf(Repeat.weekly(DayOfWeek.WEDNESDAY)))
        assertNull(Repeat.dayOf("weekly:0"))
        assertNull(Repeat.dayOf("daily"))
        assertEquals("daily", Repeat.normalize("fortnightly"))
        assertEquals("weekly:3", Repeat.normalize("weekly:3"))
        assertEquals("Weekly, Wednesday", Repeat.label("weekly:3"))
        assertEquals("Wed", Repeat.dayShort("weekly:3"))
        assertFalse(Repeat.isWeekly("weekdays"))
    }

    @Test fun shareDraftsLeaveTheSendToTheUser() {
        assertEquals("Summarise this:\n\nhello", Handoff.compose(Handoff.SUMMARISE, "  hello "))
        assertEquals("Remember this:\n\nhello", Handoff.compose(Handoff.SAVE, "hello"))
        assertEquals("hello\n\n", Handoff.compose(Handoff.ASK, "hello"))
        assertEquals("", Handoff.compose(Handoff.ASK, "  "))
    }

    @Test fun aFinishedOnceRunHasNothingToResume() {
        assertTrue(Repeat.finished(Repeat.ONCE, 1_000, 2_000, 5_000))
        assertTrue(Repeat.finished(Repeat.ONCE, 1_000, 0, 5_000))
        assertFalse(Repeat.finished(Repeat.ONCE, 9_000, 0, 5_000))
        assertFalse(Repeat.finished(Repeat.DAILY, 0, 2_000, 5_000))
    }
}
