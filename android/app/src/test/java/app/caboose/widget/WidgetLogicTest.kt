package app.caboose.widget

import app.caboose.data.Automation
import app.caboose.surfaces.Repeat
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class WidgetLogicTest {
    // 2026-12-11 is a Friday.
    private val now = ZonedDateTime.of(2026, 12, 11, 17, 0, 0, 0, ZoneId.of("UTC"))
    private fun auto(name: String, h: Int, m: Int, kind: String = Repeat.DAILY, enabled: Boolean = true, status: String = "", lastRun: Long = 0, onceAt: Long = 0) =
        Automation(name = name, prompt = "secret prompt", kind = kind, hour = h, minute = m, enabled = enabled, lastStatus = status, lastRun = lastRun, onceAt = onceAt)
    private fun build(list: List<Automation>, signedIn: Boolean = true, live: Boolean = true, locked: Boolean = false) =
        WidgetLogic.build(signedIn, live, locked, list, now)

    @Test fun signedOutShowsSetupAndOneButton() {
        val m = build(listOf(auto("Brief", 7, 30)), signedIn = false)
        assertEquals(WidgetKind.SIGNED_OUT, m.kind)
        assertEquals("Set up Caboose", m.title)
        assertFalse(m.showEntry); assertFalse(m.showVoice); assertTrue(m.showOpen)
    }

    @Test fun nextRunIsTheSoonestEnabled() {
        val m = build(listOf(auto("Later", 20, 0), auto("Soon", 18, 30), auto("Off", 17, 30, enabled = false)))
        assertEquals(WidgetKind.NEXT, m.kind)
        assertEquals("Soon", m.title)
        assertEquals("FRI 18:30", m.time)
        assertEquals("in 1 h", m.sub)
        assertEquals("NEXT RUN", m.label)
    }

    @Test fun rollsToTomorrowWhenTodaysTimeHasPassed() {
        val m = build(listOf(auto("Morning briefing", 7, 30)))
        assertEquals("SAT 07:30", m.time)
        assertEquals("in 14 h", m.sub)
    }

    @Test fun faultWinsOverNextAndNamesTheRun() {
        val m = build(listOf(auto("Ok", 18, 0), auto("Broken", 9, 0, status = "fault", lastRun = 5)))
        assertEquals(WidgetKind.FAULT, m.kind)
        assertEquals("Broken", m.title); assertEquals("FAILED", m.label); assertEquals("Open to retry", m.sub)
        assertEquals(WidgetLamp.RED, m.lamp)
    }

    @Test fun pausedFaultIsIgnored() {
        val m = build(listOf(auto("Broken", 9, 0, enabled = false, status = "fault")))
        assertEquals(WidgetKind.PAUSED, m.kind)
    }

    @Test fun emptyAndPaused() {
        assertEquals("No runs scheduled", build(emptyList()).title)
        assertEquals("Add one", build(emptyList()).sub)
        assertEquals("The timetable is paused", build(listOf(auto("A", 8, 0, enabled = false))).title)
    }

    @Test fun aFinishedOneOffIsNotPausedAutomations() {
        val done = auto("Once", 8, 0, kind = Repeat.ONCE, enabled = false, lastRun = 9)
        assertEquals(WidgetKind.EMPTY, build(listOf(done)).kind)
    }

    @Test fun lockScreenHidesTitlesButKeepsTheTime() {
        val n = build(listOf(auto("Call the bank", 18, 0)), locked = true)
        assertEquals("Scheduled run", n.title); assertEquals("FRI 18:00", n.time)
        val f = build(listOf(auto("Call the bank", 9, 0, status = "fault", lastRun = 1)), locked = true)
        assertEquals("Scheduled run", f.title)
    }

    @Test fun blankNameFallsBack() = assertEquals("Scheduled run", build(listOf(auto("  ", 18, 0))).title)

    @Test fun voiceFollowsLiveCapability() {
        assertTrue(build(listOf(auto("A", 18, 0)), live = true).showVoice)
        val m = build(listOf(auto("A", 18, 0)), live = false)
        assertFalse(m.showVoice); assertTrue(m.showEntry)
    }

    @Test fun neverCarriesThePrompt() {
        val m = build(listOf(auto("A", 18, 0)))
        assertFalse(m.toString().contains("secret"))
    }

    @Test fun relativeBuckets() {
        assertEquals("in under 1 min", WidgetLogic.relative(0))
        assertEquals("in 25 min", WidgetLogic.relative(25))
        assertEquals("in 2 h", WidgetLogic.relative(135))
        assertEquals("in 47 h", WidgetLogic.relative(47 * 60 + 59))
        assertEquals("in 3 days", WidgetLogic.relative(3 * 24 * 60 + 5))
    }

    @Test fun fitDropsTopThenSub() {
        assertFalse(WidgetLogic.fit(60, 1f).showTop)
        assertTrue("at the largest text the count and one line fit", WidgetLogic.fit(180, 2f).oneLine); assertFalse(WidgetLogic.fit(180, 1f).oneLine)
        assertTrue(WidgetLogic.fit(120, 1f).showTop)
        assertFalse(WidgetLogic.fit(120, 2f).showSub)
        assertTrue(WidgetLogic.fit(160, 1.3f).showSub)
    }

    @Test fun theSmallestSizeStillHoldsTheWholeRowOfButtons() {
        // android:minResizeHeight is 50dp and the buttons are 48dp.
        assertTrue(WidgetLogic.fit(120, 1f).showTop); assertFalse("the third line would be cut", WidgetLogic.fit(120, 1f).showSub); assertFalse("a one-cell widget", WidgetLogic.fit(104, 1f).showTop)
        for (h in 50..200) { val f = WidgetLogic.fit(h, 1f); assertTrue("$h", 2 * f.padding + 48 + (if (f.showTop) 8 else 0) <= h) }
        assertEquals(12, WidgetLogic.fit(120, 1f).padding)
    }

    @Test fun yourTurnShowsCountOnly() {
        val none = WidgetLogic.build(signedIn = true, live = true, locked = false, automations = emptyList(), now = now, turnCount = 0, turnOverdue = 0)
        assertEquals("", none.turnLine)
        assertFalse(none.turnOverdue)

        val some = WidgetLogic.build(signedIn = true, live = true, locked = false, automations = emptyList(), now = now, turnCount = 3, turnOverdue = 0)
        assertEquals("Your turn: 3 for today", some.turnLine)
        assertFalse(some.turnOverdue)

        val late = WidgetLogic.build(signedIn = true, live = true, locked = true, automations = emptyList(), now = now, turnCount = 4, turnOverdue = 1)
        assertEquals("Your turn: 4 for today, 1 overdue", late.turnLine)
        assertTrue(late.turnOverdue)
        assertFalse(late.toString().contains("dentist"))
    }

    @Test fun `the next booking of today stands before the next run and says kind and time only`() {
        val now = java.time.ZonedDateTime.of(2027, 3, 17, 10, 47, 0, 0, java.time.ZoneId.of("Europe/Berlin"))
        val run = app.caboose.data.Automation(id = 1, name = "Morning mail", prompt = "", kind = app.caboose.surfaces.Repeat.ONCE, hour = 18, minute = 0, onceAt = now.plusHours(7).toInstant().toEpochMilli(), enabled = true)
        val b = app.caboose.actions.DayList.Next("Pick-up", "11:30", false, now.minusHours(1).toInstant(), now.plusHours(3).toInstant())
        val m = WidgetLogic.build(signedIn = true, live = true, locked = true, automations = listOf(run), now = now, booked = b)
        // It is drawn only now and then, so no line counts the minutes.
        assertEquals(listOf("TODAY", "11:30", "Pick-up", "", "11:30 Pick-up"), listOf(m.label, m.time, m.title, m.sub, m.oneLine)); assertTrue(m.showEntry && m.showVoice)
        val eve = WidgetLogic.build(signedIn = true, live = true, locked = true, automations = listOf(run), now = now, booked = b.copy(kind = "Flight", time = "06:00", tomorrow = true))
        assertEquals(listOf("TOMORROW", "06:00", "Flight", "Tomorrow 06:00 Flight"), listOf(eve.label, eve.time, eve.title, eve.oneLine))
        assertEquals("NEXT RUN", WidgetLogic.build(signedIn = true, live = true, locked = false, automations = listOf(run), now = now).label)
        assertEquals("a run that failed can still be helped", "FAILED", WidgetLogic.build(signedIn = true, live = true, locked = false, automations = listOf(run.copy(lastStatus = "fault")), now = now, booked = b).label)
    }
}
