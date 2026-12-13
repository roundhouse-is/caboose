package app.caboose.skills

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SkillSuggestTest {
    private val dao = FakeSkillDao()
    private val repo = SkillRepo(dao)
    private class Store(val perDay: Int = SuggestRule.DAILY) : SuggestStore {
        val at = HashMap<String, Long>(); var sent = 0
        override fun checkedAt(id: String) = at[id] ?: 0
        override fun setChecked(id: String, at: Long) { this.at[id] = at }
        override fun takeRequest(now: Long) = (sent < perDay).also { if (it) sent++ }
    }
    private val store = Store()
    private var clock = 1_000L
    private fun job(every: Int = 5, st: Store = store) = SkillSuggest(repo, st, every) { clock }
    private fun skill(name: String = "demo", source: String = "LOCAL") = runBlocking { repo.create(SkillContent(name, "Does it.", "Old steps."), source, "CREATE", "", 10) }
    private fun use(f: SkillFull, outcome: String = "OK", via: String = "CHAT", at: Long = clock, thumb: Int = 0, corrected: String = "NONE") = runBlocking {
        val id = repo.logUse(f.row.id, f.row.head, "c", via, "16k", 10, at)
        repo.updateUse(id) { it.copy(outcome = outcome, thumb = thumb, corrected = corrected) }
    }
    private val better = Proposal("Does it.", "New steps.", "A step failed.")

    @Test fun theThirtyPercentLineIsInclusiveAndWaitsForTheFullCount() {
        fun rows(bad: Int, ok: Int) = List(bad) { SkillUseRow(0, "s", 1, "c", 50, "CHAT", "16k", 1, outcome = "TOOL_ERROR") } + List(ok) { SkillUseRow(0, "s", 1, "c", 50, "CHAT", "16k", 1, outcome = "OK") }
        assertEquals(Verdict.Improve, SuggestRule.verdict(rows(3, 7), 0, 10))
        assertEquals(Verdict.Fine, SuggestRule.verdict(rows(2, 8), 0, 10))
        assertEquals(Verdict.Wait, SuggestRule.verdict(rows(9, 0), 0, 10))
        assertEquals(Verdict.Wait, SuggestRule.verdict(rows(10, 0), 50, 10))      // all before the last check
        assertEquals(Verdict.Wait, SuggestRule.verdict(rows(10, 0), 0, 0))        // off
    }

    @Test fun whatCountsAsGoingWrong() {
        val u = SkillUseRow(0, "s", 1, "c", 1, "CHAT", "16k", 1, outcome = "OK")
        assertFalse(SuggestRule.bad(u)); assertFalse(SuggestRule.bad(u.copy(outcome = "UNKNOWN"))); assertFalse(SuggestRule.bad(u.copy(corrected = "WEAK")))
        assertTrue(SuggestRule.bad(u.copy(outcome = "STOPPED"))); assertTrue(SuggestRule.bad(u.copy(corrected = "EXPLICIT"))); assertTrue(SuggestRule.bad(u.copy(thumb = -1)))
    }

    @Test fun aSkillGoingWellSendsNothingAndIsNotLookedAtAgainUntilAnotherFullCount() = runBlocking {
        val f = skill(); repeat(5) { use(f) }; clock = 2_000
        assertTrue(job().due().isEmpty()); assertEquals(0, store.sent); assertEquals(2_000L, store.at[f.row.id])
        clock = 3_000; repeat(4) { use(f, "TOOL_ERROR") }; assertTrue(job().due().isEmpty())
        use(f, "TOOL_ERROR"); assertEquals(1, job().due().size)
    }

    @Test fun aFailingSkillGetsOneProposalAndNoNewVersion() = runBlocking {
        val f = skill(); repeat(3) { use(f) }; repeat(2) { use(f, "TOOL_ERROR") }
        val j = job(); var asked = 0
        assertEquals(1, j.improve(j.due()) { _, uses -> asked++; assertEquals(5, uses.size); better })
        assertEquals(1, asked)
        assertEquals("New steps.", repo.suggestion(f.row.id)!!.second.body)
        assertEquals(1, repo.byId(f.row.id)!!.row.head); assertEquals("Old steps.", repo.byId(f.row.id)!!.content.body)   // never applied by code
        clock = 5_000; repeat(9) { use(f, "TOOL_ERROR") }
        assertTrue("one pending proposal per skill", job().due().isEmpty())
    }

    @Test fun testRunsOffAndUnreviewedSkillsNeverCount() = runBlocking {
        val f = skill(); repeat(9) { use(f, "TOOL_ERROR", via = "TEST") }; assertTrue(job().due().isEmpty())
        repeat(5) { use(f, "TOOL_ERROR") }; repo.setEnabled(f.row.id, false); assertTrue(job().due().isEmpty())
        val g = skill("imported", "IMPORT"); repeat(9) { use(g, "TOOL_ERROR") }; assertTrue(job().due().isEmpty())
    }

    @Test fun requestsStopAtTheDailyLimitAndTheRestStayDue() = runBlocking {
        (1..5).forEach { n -> val f = skill("s$n"); repeat(5) { use(f, "STOPPED") } }
        val j = job(); clock = 2_000
        assertEquals(3, j.improve(j.due()) { _, _ -> better }); assertEquals(3, store.sent)
        assertEquals(2, j.due().size)
    }

    @Test fun aFailedRequestCountsButLeavesTheSkillDue() = runBlocking {
        val f = skill(); repeat(5) { use(f, "TOOL_ERROR") }; clock = 2_000
        val j = job(); assertEquals(0, j.improve(j.due()) { _, _ -> throw java.io.IOException("down") })
        assertEquals(1, store.sent); assertEquals(1, j.due().size); assertNull(repo.suggestion(f.row.id))
    }

    @Test fun aProposalTheSaveCheckWouldRefuseIsNotShown() = runBlocking {
        val f = skill(); repeat(5) { use(f, "TOOL_ERROR") }; clock = 2_000
        val j = job(); assertEquals(0, j.improve(j.due()) { _, _ -> better.copy(body = "Bearer abcdef0123456789abcdef0123456789") })
        assertNull(repo.suggestion(f.row.id)); assertTrue(j.due().isEmpty())
    }

    @Test fun aProposalGivesWayToNewerWork() = runBlocking {
        val f = skill()
        repo.saveVersion(f.row.id, f.content.copy(body = "Edited."), "EDIT", "", 9_999_999)
        assertFalse(repo.proposeIfFree(f.row.id, 1, better, 1)); assertNull(repo.suggestion(f.row.id))
        assertTrue(repo.proposeIfFree(f.row.id, 2, better, 1)); assertFalse(repo.proposeIfFree(f.row.id, 2, better.copy(body = "Other."), 2))
        assertEquals("New steps.", repo.suggestion(f.row.id)!!.second.body)
    }

    @Test fun anApprovedProposalCannotWidenTheTools() = runBlocking {
        val f = repo.create(SkillContent("tools", "Does it.", "Old.", listOf("web_search")), "LOCAL", "CREATE", "", 1)
        repo.proposeIfFree(f.row.id, 1, better, 1)
        val p = repo.suggestion(f.row.id)!!.second
        assertEquals(listOf("web_search"), repo.approve(f.row.id, f.content.copy(description = p.description, body = p.body), 1, p.why, 2).content.allowedTools)
    }

    @Test fun emptyAndUnchangedAnswersAreNoProposal() {
        val c = SkillContent("demo", "d", "b")
        assertNull(SkillImprove.usable(c, null)); assertNull(SkillImprove.usable(c, Proposal("d", "b", "w"))); assertNull(SkillImprove.usable(c, Proposal("d2", " ", "w")))
        assertNotNull(SkillImprove.usable(c, Proposal("d", "b2", "w")))
    }
}
