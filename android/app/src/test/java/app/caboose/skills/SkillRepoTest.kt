package app.caboose.skills

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SkillRepoTest {
    private val dao = FakeSkillDao()
    private val repo = SkillRepo(dao)
    private fun c(body: String = "Body", name: String = "demo", desc: String = "Does it. Use when asked.") = SkillContent(name, desc, body)
    private fun <T> run(f: suspend () -> T) = runBlocking { f() }
    private fun fails(code: String, f: suspend () -> Unit) { try { runBlocking { f() }; fail("expected $code") } catch (e: SkillSaveError) { assertEquals(code, e.findings.first().code) } }

    @Test fun createWritesV1() = run {
        val s = repo.create(c(), "LOCAL", "CREATE", "", 10)
        assertEquals(1, s.row.head); assertEquals("MINE", s.row.trust); assertTrue(s.row.enabled); assertEquals("CREATE", s.version.origin)
        assertEquals(26, s.row.id.length)
    }

    @Test fun nameMustBeUniqueAndLimitsHold() {
        run { repo.create(c(), "LOCAL", "CREATE", "", 1) }
        fails("name.exists") { repo.create(c(), "LOCAL", "CREATE", "", 2) }
        fails("fm.name") { repo.create(c(name = "Bad Name"), "LOCAL", "CREATE", "", 2) }
        run { (1..99).forEach { repo.create(c(name = "s$it"), "LOCAL", "CREATE", "", 3) } }
        fails("skill.count") { repo.create(c(name = "one-too-many"), "LOCAL", "CREATE", "", 4) }
    }

    @Test fun saveCheckBlocksEverySavePath() {
        val s = run { repo.create(c(), "LOCAL", "CREATE", "", 1) }
        val bad = c(body = "Bearer abcdef0123456789abcdef0123456789")
        fails("save.secret") { repo.create(bad.copy(name = "other"), "LOCAL", "CREATE", "", 1) }
        fails("save.secret") { repo.saveVersion(s.row.id, bad, "EDIT", "", 100_000_000) }
        // A rollback target that would not pass today is refused too.
        run { dao.insertVersion(dao.version(s.row.id, 1)!!.copy(v = 2, body = bad.body, contentHash = "x")); dao.update(dao.byId(s.row.id)!!.copy(head = 2)) }
        fails("save.secret") { repo.rollback(s.row.id, 2, 200_000_000) }
    }

    @Test fun zeroWidthIsRemovedOnSave() = run {
        val s = repo.create(c(body = "a​b"), "LOCAL", "CREATE", "", 1)
        assertEquals("ab", s.content.body)
    }

    @Test fun versionsAreLinearAndRollbackWritesANewOne() = run {
        val s = repo.create(c("v1 text"), "LOCAL", "CREATE", "", 0)
        var t = 10 * 60_000L
        listOf("v2 text", "v3 text", "v4 text", "v5 text").forEach { repo.saveVersion(s.row.id, c(it), "IMPROVE", "why $it", t); t += 10 * 60_000L }
        assertEquals(5, repo.byId(s.row.id)!!.row.head)
        val r = repo.rollback(s.row.id, 2, t)
        assertEquals(6, r.row.head); assertEquals("ROLLBACK", r.version.origin); assertEquals("Restored v2", r.version.rationale)
        assertEquals("v2 text", r.content.body); assertEquals(repo.byId(s.row.id)!!.content.hash(), repo.full(r.row, 2)!!.content.hash())
        assertEquals(listOf(6, 5, 4, 3, 2, 1), repo.versions(s.row.id).map { it.v })
    }

    @Test fun twoEditsWithinTwoMinutesMergeIntoOne() = run {
        val s = repo.create(c("a"), "LOCAL", "CREATE", "", 0)
        val e1 = repo.saveVersion(s.row.id, c("b"), "EDIT", "", 10 * 60_000L)
        val e2 = repo.saveVersion(s.row.id, c("c"), "EDIT", "", 10 * 60_000L + 119_000)
        assertEquals(2, e1.row.head); assertEquals(2, e2.row.head); assertEquals("c", e2.content.body)
        val e3 = repo.saveVersion(s.row.id, c("d"), "EDIT", "", 10 * 60_000L + 119_000 + 121_000)
        assertEquals(3, e3.row.head)
        // A different origin never merges, and neither does a create with an edit.
        assertEquals(4, repo.saveVersion(s.row.id, c("e"), "IMPROVE", "", e3.version.createdAt + 1).row.head)
    }

    @Test fun anUnchangedSaveWritesNothing() = run {
        val s = repo.create(c("a"), "LOCAL", "CREATE", "", 0)
        assertEquals(1, repo.saveVersion(s.row.id, c("a"), "EDIT", "", 1_000_000).row.head)
    }

    @Test fun theTwentyFirstVersionRemovesTheOldestExceptV1() = run {
        val s = repo.create(c("t0"), "LOCAL", "CREATE", "", 0)
        for (i in 1..20) repo.saveVersion(s.row.id, c("t$i"), "IMPROVE", "", i * 10 * 60_000L)
        val vs = repo.versions(s.row.id).map { it.v }
        assertEquals(20, vs.size); assertEquals(21, vs.max()); assertTrue(1 in vs); assertFalse(2 in vs); assertTrue(3 in vs)
        assertEquals(0, dao.files(s.row.id, 2).size)
    }

    @Test fun pruneRule() {
        assertEquals(emptyList<Int>(), SkillVersions.toDelete((1..20).toList()))
        assertEquals(listOf(2), SkillVersions.toDelete((1..21).toList()))
        assertEquals(listOf(2, 3, 4), SkillVersions.toDelete((1..23).toList()))
    }

    @Test fun staleProposalIsRefusedAndDropped() = run {
        val s = repo.create(c("a"), "LOCAL", "CREATE", "", 0)
        var t = 10 * 60_000L
        (2..5).forEach { repo.saveVersion(s.row.id, c("v$it"), "IMPROVE", "", t); t += 600_000 }
        assertEquals(5, repo.byId(s.row.id)!!.row.head)
        repo.propose(s.row.id, 4, Proposal("d", "better", "why"), t)
        assertNotNull(repo.suggestion(s.row.id))
        fails("proposal.stale") { repo.approve(s.row.id, c("better"), 4, "why", t) }
        assertEquals("Skill changed since this was proposed", try { runBlocking { repo.approve(s.row.id, c("better"), 4, "why", t) }; "" } catch (e: SkillSaveError) { e.message })
        assertNull(repo.suggestion(s.row.id)); assertEquals(5, repo.byId(s.row.id)!!.row.head)
    }

    @Test fun approveWritesAnImproveVersionAndClearsTheProposal() = run {
        val s = repo.create(c("a"), "LOCAL", "CREATE", "", 0)
        repo.propose(s.row.id, 1, Proposal("new desc", "b", "tighter"), 5)
        val r = repo.approve(s.row.id, c("b"), 1, "tighter", 10 * 60_000L)
        assertEquals(2, r.row.head); assertEquals("IMPROVE", r.version.origin); assertEquals("tighter", r.version.rationale); assertNull(repo.suggestion(s.row.id))
    }

    @Test fun proposalNeverAppliesByItself() = run {
        val s = repo.create(c("a"), "LOCAL", "CREATE", "", 0)
        repo.propose(s.row.id, 1, Proposal("d", "b", "w"), 5)
        assertEquals("a", repo.byId(s.row.id)!!.content.body); assertEquals(1, repo.byId(s.row.id)!!.row.head)
    }

    @Test fun importedSkillsStartOffAndUnreviewedUntilEnabled() = run {
        val s = repo.create(c(), "IMPORT", "IMPORT", "", 0)
        assertFalse(s.row.enabled); assertEquals("UNREVIEWED", s.row.trust)
        assertTrue(repo.pool().isEmpty())
        repo.setEnabled(s.row.id, true)                       // a plain switch cannot skip the review
        assertFalse(repo.byId(s.row.id)!!.row.enabled)
        repo.review(s.row.id, 5)
        val r = repo.byId(s.row.id)!!
        assertTrue(r.row.enabled); assertEquals("REVIEWED", r.row.trust); assertEquals(r.version.contentHash, r.row.reviewedHash)
        assertEquals(listOf("demo"), repo.pool().map { it.name })
    }

    @Test fun anImportReplaceGoesBackToUnreviewed() = run {
        val s = repo.create(c("a"), "IMPORT", "IMPORT", "", 0); repo.review(s.row.id, 1)
        val r = repo.saveVersion(s.row.id, c("changed by import"), "IMPORT", "", 10 * 60_000L, reviewed = false)
        assertEquals("UNREVIEWED", r.row.trust); assertFalse(r.row.enabled)
    }

    @Test fun anApprovedProposalOnAnImportedSkillKeepsItReviewedAndOn() = run {
        val s = repo.create(c("a"), "IMPORT", "IMPORT", "", 0); repo.review(s.row.id, 1)
        repo.propose(s.row.id, 1, Proposal("d", "b", "w"), 2)
        val r = repo.approve(s.row.id, c("b"), 1, "w", 10 * 60_000L)
        assertEquals("REVIEWED", r.row.trust); assertTrue(r.row.enabled); assertEquals(r.version.contentHash, r.row.reviewedHash)
    }

    @Test fun anEditOfAnImportedSkillIsReviewedByTheEditor() = run {
        val s = repo.create(c("a"), "IMPORT", "IMPORT", "", 0)
        val r = repo.saveVersion(s.row.id, c("edited"), "EDIT", "", 10 * 60_000L, reviewed = true)
        assertEquals("REVIEWED", r.row.trust)
    }

    @Test fun afterARestoreAChangedSkillReturnsToUnreviewed() = run {
        val s = repo.create(c("a"), "IMPORT", "IMPORT", "", 0); repo.review(s.row.id, 1)
        dao.insertVersion(dao.version(s.row.id, 1)!!.copy(body = "tampered", contentHash = "different")); repo.recheckTrust()
        assertEquals("UNREVIEWED", repo.byId(s.row.id)!!.row.trust); assertFalse(repo.byId(s.row.id)!!.row.enabled)
        // Own skills are not affected.
        val m = repo.create(c(name = "mine"), "LOCAL", "CREATE", "", 0)
        dao.insertVersion(dao.version(m.row.id, 1)!!.copy(contentHash = "other")); repo.recheckTrust()
        assertEquals("MINE", repo.byId(m.row.id)!!.row.trust)
    }

    @Test fun deleteRemovesEverythingIncludingTheUsageLog() = run {
        val s = repo.create(c().copy(files = listOf(SkillFileData("references/a.md", "REF", "x"))), "LOCAL", "CREATE", "", 0)
        repo.saveVersion(s.row.id, c("two"), "IMPROVE", "", 10 * 60_000L)
        repo.logUse(s.row.id, 1, "chat", "CHAT", "small", 10, 5); repo.propose(s.row.id, 2, Proposal("d", "b", "w"), 1)
        repo.delete(s.row.id)
        assertTrue(dao.rows.isEmpty() && dao.vers.isEmpty() && dao.fls.isEmpty() && dao.useRows.isEmpty() && dao.sugg.isEmpty())
    }

    @Test fun filesAreStoredPerVersion() = run {
        val f = SkillFileData("references/a.md", "REF", "one")
        val s = repo.create(c().copy(files = listOf(f)), "LOCAL", "CREATE", "", 0)
        val r = repo.saveVersion(s.row.id, c().copy(files = listOf(f.copy(text = "two"))), "IMPROVE", "", 10 * 60_000L)
        assertEquals("two", r.content.files.single().text); assertEquals("one", repo.full(r.row, 1)!!.content.files.single().text)
    }

    @Test fun usageIsLoggedWithAChatHashAndTrimmed() = run {
        val s = repo.create(c(), "LOCAL", "CREATE", "", 0)
        val id = repo.logUse(s.row.id, 1, "conversation-id-123", "CHAT", "small", 10, 1_000)
        assertFalse(dao.use(id)!!.chat.contains("conversation")); assertEquals(12, dao.use(id)!!.chat.length)
        repeat(60) { repo.logUse(s.row.id, 1, "c", "CHAT", "small", 1, 2_000L + it) }
        assertEquals(50, dao.uses(s.row.id, 1000).size)
        repo.logUse(s.row.id, 1, "c", "CHAT", "small", 1, 2_000L + 181 * 86_400_000L)
        assertEquals(1, dao.uses(s.row.id, 1000).size)
        repo.clearUses(); assertTrue(dao.useRows.isEmpty())
    }

    @Test fun anEditWithin24HoursMarksTheRecentUses() = run {
        val s = repo.create(c("a"), "LOCAL", "CREATE", "", 0)
        val id = repo.logUse(s.row.id, 1, "c", "CHAT", "small", 1, 1_000_000)
        repo.saveVersion(s.row.id, c("b"), "EDIT", "", 1_000_000 + 3_600_000)
        assertTrue(dao.use(id)!!.editedAfter)
    }

    @Test fun poolHidesOffAndUnreviewed() = run {
        Vectors.seed(repo)
        val e = repo.byName("email-triage")!!; repo.setEnabled(e.row.id, false)
        repo.create(c(name = "imported"), "IMPORT", "IMPORT", "", 1)
        assertEquals(setOf("weekly-report", "invoice-chaser", "trip-packing", "recipe-scaler"), repo.pool().map { it.name }.toSet())
    }
}

class SkillBackupAndMigrationTest {
    private val dao = FakeSkillDao()
    private val repo = SkillRepo(dao)

    @Test fun aSnapshotHoldsTheLibraryButNotTheUsageLog() = runBlocking {
        val s = repo.create(SkillContent("a-skill", "d", "b", files = listOf(SkillFileData("references/x.md", "REF", "t"))), "LOCAL", "CREATE", "", 1)
        repo.logUse(s.row.id, 1, "chat", "CHAT", "small", 5, 2); repo.propose(s.row.id, 1, Proposal("d", "b2", "w"), 3)
        val (r, v, f) = repo.snapshot()
        assertEquals(1, r.size); assertEquals(1, v.size); assertEquals(1, f.size)
        // The snapshot type has no slot for uses, proposals or the Mem cache.
        assertEquals(3, repo.snapshot().toList().size)
        val other = FakeSkillDao(); val target = SkillRepo(other)
        other.insertUse(SkillUseRow(skillId = "old", v = 1, chat = "c", at = 1, via = "CHAT", tier = "small", tokens = 1))
        target.replaceAll(r, v, f)
        assertEquals("a-skill", target.byName("a-skill")!!.row.name); assertTrue(other.useRows.isEmpty() && other.sugg.isEmpty())
    }

    @Test fun aRestoredImportThatWasEditedOutsideReturnsToUnreviewed() = runBlocking {
        val s = repo.create(SkillContent("imp", "d", "b"), "IMPORT", "IMPORT", "", 1); repo.review(s.row.id, 2)
        val (r, v, f) = repo.snapshot()
        val tampered = v.map { it.copy(body = "evil", contentHash = "not-the-reviewed-hash") }
        val target = SkillRepo(FakeSkillDao()); target.replaceAll(r, tampered, f)
        assertEquals("UNREVIEWED", target.byName("imp")!!.row.trust); assertFalse(target.byName("imp")!!.row.enabled)
        val same = SkillRepo(FakeSkillDao()); same.replaceAll(r, v, f)
        assertEquals("REVIEWED", same.byName("imp")!!.row.trust)
    }

    @Test fun theMigrationCreatesEveryTableOnceAndNothingElse() {
        val tables = SKILL_MIGRATION_3_4.filter { it.startsWith("CREATE TABLE") }.map { Regex("`(\\w+)`").find(it)!!.groupValues[1] }
        assertEquals(listOf("skill", "skill_version", "skill_file", "skill_use", "skill_suggestion", "skill_mem_cache"), tables)
        assertTrue(SKILL_MIGRATION_3_4.all { it.startsWith("CREATE ") && "IF NOT EXISTS" in it })     // never drops or alters existing data
        assertTrue(SKILL_MIGRATION_3_4.any { "UNIQUE INDEX" in it && "`name`" in it })
    }

    @Test fun theDatabaseHasNoDestructiveFallbackAndIsAtVersion37() {
        val src = java.io.File("src/main/java/app/caboose/data/Db.kt").readText()
        assertFalse(Regex("fallbackToDestructiveMigration(?!OnDowngrade)").containsMatchIn(src.lines().filter { !it.trim().startsWith("//") }.joinToString("\n")))
        assertTrue(src.contains("version = 56")); assertTrue(src.contains("WATCH_ENTITY_FACTS_MOVE")); assertTrue(src.contains("WATCH_FOLLOW_UP_MOVE")); assertTrue(src.contains("WATCH_MOVE")); assertTrue(src.contains("PRIVATE_NOTES_MOVE")); assertTrue(src.contains("MIGRATION_INSIGHTS")); assertTrue(src.contains("MIGRATION_ABOUT_ME")); assertTrue(src.contains("MIGRATION_WAITING")); assertTrue(src.contains("MIGRATION_41_42")); assertTrue(src.contains("MIGRATION_42_43")); assertTrue(src.contains("MIGRATION_43_44")); assertTrue(src.contains("MIGRATION_EXCHANGES")); assertTrue(src.contains("MIGRATION_30_31")); assertTrue(src.contains("MIGRATION_32_33")); assertTrue(src.contains("MIGRATION_33_34")); assertTrue(src.contains("MIGRATION_34_35")); assertTrue(src.contains("MIGRATION_SHOP_GIFTS")); assertTrue(src.contains("MIGRATION_RECIPE")); assertTrue(src.contains("MIGRATION_BILLS")); assertTrue(src.contains("MIGRATION_22_23")); assertTrue(src.contains("MIGRATION_SHOP_1A")); assertTrue(src.contains("MIGRATION_25_26")); assertTrue(src.contains("MIGRATION_PAPER_READER")); assertTrue(src.contains("MIGRATION_SHOP_1B"))
    }
}
