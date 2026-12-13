package app.caboose.agent

import org.junit.Assert.*
import org.junit.Test

class ResearchJobTest {
    private val base = ResearchRun(question = "How do heat pumps work?")

    @Test fun aJobSurvivesStorage() {
        val j = base.copy(status = ResearchRun.DONE, found = 5, gaps = true, startedAt = 10, endedAt = 20)
        assertEquals(j, ResearchJob.decode(ResearchJob.encode(j)))
        assertNull(ResearchJob.decode("garbage"))
    }
    @Test fun statesMapToLabels() {
        assertEquals("READY", ResearchJob.label(base))
        assertEquals("WORKING", ResearchJob.label(base.copy(status = ResearchRun.WORKING)))
        assertEquals("WRITING", ResearchJob.label(base.copy(status = ResearchRun.WRITING)))
        assertEquals("DONE", ResearchJob.label(base.copy(status = ResearchRun.DONE)))
        assertEquals("DONE, GAPS", ResearchJob.label(base.copy(status = ResearchRun.DONE, gaps = true)))
        assertEquals("STOPPED", ResearchJob.label(base.copy(status = ResearchRun.STOPPED)))
        assertEquals("FAULT", ResearchJob.label(base.copy(status = ResearchRun.FAILED)))
    }
    @Test fun onlyQueuedAndRunningAreActive() {
        for (s in listOf(ResearchRun.QUEUED, ResearchRun.WORKING, ResearchRun.WRITING)) assertTrue(s, base.copy(status = s).active)
        for (s in listOf(ResearchRun.PLAN, ResearchRun.DONE, ResearchRun.STOPPED, ResearchRun.FAILED)) assertFalse(s, base.copy(status = s).active)
    }
    @Test fun aJobCutOffWithItsProcessShowsAsFailed() {
        val running = base.copy(status = ResearchRun.WORKING, startedAt = 1_000)
        assertEquals(ResearchRun.WORKING, ResearchJob.effective(running, 1_000 + ResearchRun.STALE_MS).status)
        val e = ResearchJob.effective(running, 1_001 + ResearchRun.STALE_MS)
        assertEquals(ResearchRun.FAILED, e.status); assertTrue(e.reason.startsWith("Interrupted"))
        assertEquals(ResearchRun.DONE, ResearchJob.effective(base.copy(status = ResearchRun.DONE, startedAt = 1), 10 * ResearchRun.STALE_MS).status)
    }
    @Test fun progressLinesMapToStatus() {
        assertEquals(ResearchRun.WRITING, ResearchJob.statusOf("Writing the report"))
        assertEquals(ResearchRun.WORKING, ResearchJob.statusOf("3 of 8 sources read"))
    }
    @Test fun theEstimateIsTheEnginesOwnCeiling() {
        assertEquals("Up to 5 min and 120k tokens, from up to 8 sources.", ResearchJob.estimate())
    }
    @Test fun notificationTextCarriesNoReportContent() {
        val j = base.copy(status = ResearchRun.DONE, found = 1, startedAt = 0, endedAt = 7 * 60_000L)
        assertEquals("Report ready", ResearchJob.doneTitle(j)); assertEquals("Report ready, with gaps", ResearchJob.doneTitle(j.copy(gaps = true)))
        assertEquals("How do heat pumps work?. 1 source, 7 min.", ResearchJob.doneText(j))
    }
    @Test fun elapsedIsMinutesAndSeconds() {
        assertEquals("1:05", ResearchJob.elapsed(base.copy(startedAt = 0), 65_000))
        assertEquals("0:10", ResearchJob.elapsed(base.copy(startedAt = 0, endedAt = 10_000), 999_999))
    }
}
