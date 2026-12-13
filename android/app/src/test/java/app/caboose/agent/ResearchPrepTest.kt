package app.caboose.agent

import app.caboose.net.Scored
import app.caboose.net.scored
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ResearchPrepTest {
    @Test fun atMostThreeTightQuestionsSurvive() {
        val raw = """{"questions":["Which country is this for?","Which country is this for?","What budget do you have?","Over what period?","Anything else you need?","x"]}"""
        assertEquals(listOf("Which country is this for?", "What budget do you have?", "Over what period?"), ResearchPrep.parseQuestions(raw))
    }
    @Test fun junkOrAnEmptyListMeansNoQuestions() {
        assertTrue(ResearchPrep.parseQuestions("sure, I will help").isEmpty())
        assertTrue(ResearchPrep.parseQuestions("""{"questions":[]}""").isEmpty())
        assertTrue(ResearchPrep.parseQuestions("""{"questions":["${"q".repeat(300)}", 5]}""").isEmpty())
    }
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
    @Test fun theDraftReadsSubQuestionsSourcesAndOutput() {
        val d = ResearchPrep.parseDraft("""{"sub_questions":["heat pump cost uk","heat pump running cost","heat pump grants"],"sources":["gov.uk","consumer reports"],"expected":"A cost comparison."}""", "heat pumps")
        assertEquals(3, d.subs.size); assertEquals(listOf("gov.uk", "consumer reports"), d.sources); assertEquals("A cost comparison.", d.expected)
    }
    @Test fun aBrokenDraftFallsBackToTheQuestion() {
        val d = ResearchPrep.parseDraft("no json", "heat pumps")
        assertEquals(listOf("heat pumps"), d.subs); assertTrue(d.sources.isEmpty()); assertEquals(ResearchPrep.DEFAULT_EXPECTED, d.expected)
    }
    @Test fun thePlannerIsToldTheDate() =
        assertEquals("night trains\n\nToday is 13 December 2026.", ResearchPrep.dated("night trains", java.time.LocalDate.of(2026, 12, 13)))
    @Test fun answersJoinTheQuestionWithoutReplacingIt() {
        assertEquals("heat pumps", ResearchPrep.refine("heat pumps", "  "))
        assertEquals("heat pumps\nDetails from the user: UK, small house", ResearchPrep.refine("heat pumps", "UK,\n small house"))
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
