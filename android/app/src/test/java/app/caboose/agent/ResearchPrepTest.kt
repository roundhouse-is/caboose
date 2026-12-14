package app.caboose.agent

import app.caboose.net.Scored
import app.caboose.net.scored
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ResearchPrepTest {
    @Test fun aClearQuestionAsksNothingMore() = runTest {
        var asked = 0
        val qs = ResearchPrep.clarify("q", score = { scored(0.1) }) { asked++; """{"questions":["Which one do you mean?"]}""" }
        assertTrue(qs.isEmpty()); assertEquals(0, asked)
    }
    @Test fun anAmbiguousScoreAsksTheSmallModelWhatIsMissing() = runTest {
        val qs = ResearchPrep.clarify("q", score = { scored(0.9) }) { """{"questions":["Which one do you mean?"]}""" }
        assertEquals(listOf("Which one do you mean?"), qs)
    }
    @Test fun noDecisionModelMeansTheSmallModelDecidesAlone() = runTest {
        val qs = ResearchPrep.clarify("q", score = { Scored.Missing }) { """{"questions":["Which one do you mean?"]}""" }
        assertEquals(1, qs.size)
        assertTrue(ResearchPrep.clarify("q", { Scored.Missing }) { """{"questions":[]}""" }.isEmpty())
    }
    @Test fun aLateScoreGoesStraightToThePlan() = runTest {
        assertTrue(ResearchPrep.clarify("q", score = { Scored.Silent }) { error("asked") }.isEmpty())
    }
    @Test fun nothingIsSearchedBeforeAnApprovedPlan() {
        // The only status that reaches the worker is queued, and only Start moves a job there.
        for (s in listOf(ResearchRun.PREP, ResearchRun.CLARIFY, ResearchRun.PLAN)) assertFalse(s, ResearchRun(question = "q", status = s).active)
        assertTrue(ResearchRun(question = "q", status = ResearchRun.QUEUED).active)
    }
    @Test fun aStuckPlanningJobShowsAsFailed() {
        val j = ResearchRun(question = "q", status = ResearchRun.PREP, startedAt = 1_000)
        assertEquals(ResearchRun.PREP, ResearchJob.effective(j, 1_000 + ResearchRun.PREP_STALE_MS).status)
        assertEquals(ResearchRun.FAILED, ResearchJob.effective(j, 1_001 + ResearchRun.PREP_STALE_MS).status)
        assertEquals("PLANNING", ResearchJob.label(j)); assertEquals("NEEDS YOU", ResearchJob.label(j.copy(status = ResearchRun.CLARIFY)))
    }
}
