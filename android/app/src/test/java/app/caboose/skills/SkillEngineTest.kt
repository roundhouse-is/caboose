package app.caboose.skills

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class SkillEngineTest {
    private val dao = FakeSkillDao()
    private val repo = SkillRepo(dao)
    private var states = mapOf<String, ToolState>()
    private var readOnly = setOf<String>()
    private val engine = SkillEngine(repo, { states[it] ?: ToolState.Missing }, { it in readOnly }, { 42L })
    // The ledger is process-wide, as in the app, so every test takes chat ids nobody else used.
    private fun chat() = "chat-${java.util.concurrent.atomic.AtomicInteger().let { next.incrementAndGet() }}"
    companion object { val next = java.util.concurrent.atomic.AtomicInteger() }
    private fun call(chat: String, vararg kv: Pair<String, String>, window: Int = 32_768, helper: Boolean = false) =
        runBlocking { engine.run(buildJsonObject { kv.forEach { put(it.first, it.second) } }, chat, window, helper) }
    private fun seed(body: (String) -> String = { "Steps for $it." }) = runBlocking { Vectors.seed(repo, body) }

    @Test fun listRanksByScoreAndCountsMatches() {
        seed()
        assertEquals("skills: 1\nweekly-report: Build the weekly status report from calendar and notes. Use when asked for a weekly update or...", call(chat(), "op" to "list", "q" to "weekly status update"))
        assertEquals("skills: 0", call(chat(), "op" to "list", "q" to "zebra"))
        val all = call(chat(), "op" to "list").lines()
        assertEquals("skills: 5", all[0]); assertEquals(5, all.size - 1)
        assertTrue(all[1].startsWith("recipe-scaler:"))      // empty query: newest first when nothing is pinned
    }

    @Test fun listShowsAtMostFive() {
        seed(); runBlocking { repo.create(SkillContent("extra-skill", "Another procedure.", "x"), "LOCAL", "CREATE", "", 9_000) }
        assertEquals(6, call(chat(), "op" to "list").lines().size)   // status + 5
        assertEquals("skills: 6", call(chat(), "op" to "list").lines().first())
    }

    @Test fun loadFirstTimeThenAlreadyLoaded() {
        seed { "x".repeat(384) }
        val c = chat()
        assertEquals("[skill recipe-scaler v1 mine, 96 tokens]\n${"x".repeat(384)}\n[end skill]", call(c, "op" to "load", "name" to "recipe-scaler"))
        assertEquals("already loaded: recipe-scaler v1", call(c, "op" to "load", "name" to "recipe-scaler"))
        assertEquals(1, dao.useRows.size)
    }

    @Test fun unknownNameNamesTheClosest() {
        seed()
        assertEquals("error: no skill named recipe. Closest: recipe-scaler.", call(chat(), "op" to "load", "name" to "recipe"))
        assertEquals("error: no skill named zebra.", call(chat(), "op" to "load", "name" to "zebra"))
    }

    @Test fun offAndUnreviewedSkillsRefuseWithoutSayingWhy() {
        seed(); runBlocking { repo.setEnabled(repo.byName("trip-packing")!!.row.id, false); repo.create(SkillContent("imported", "Imported thing.", "b"), "IMPORT", "IMPORT", "", 1) }
        assertEquals("error: skill trip-packing is off.", call(chat(), "op" to "load", "name" to "trip-packing"))
        assertEquals("error: skill imported is off.", call(chat(), "op" to "load", "name" to "imported"))
        assertEquals("error: skill imported is off.", call(chat(), "op" to "file", "name" to "imported", "file" to "references/a.md"))
        assertFalse(call(chat(), "op" to "list").contains("imported"))
    }

    @Test fun aChangedVersionLoadsAgainWithWasAndOldHistoryStays() {
        seed(); val c = chat()
        call(c, "op" to "load", "name" to "recipe-scaler")
        runBlocking { val s = repo.byName("recipe-scaler")!!; repo.saveVersion(s.row.id, s.content.copy(body = "New steps."), "IMPROVE", "", 99 * 60_000L) }
        val r = call(c, "op" to "load", "name" to "recipe-scaler")
        assertTrue(r.startsWith("[skill recipe-scaler v2 (was v1) mine, ")); assertTrue(r.contains("New steps."))
    }

    @Test fun needsLineAndFilesLine() {
        runBlocking { repo.create(SkillContent("planner", "Plans things.", "Do it.", listOf("calendar.list", "web_search", "gone"), emptyList(),
            listOf(SkillFileData("references/rates.md", "REF", "r"), SkillFileData("scripts/s.js", "SCRIPT", "var a;"))), "LOCAL", "CREATE", "", 1) }
        states = mapOf("calendar.list" to ToolState.Off, "web_search" to ToolState.Ok)
        val r = call(chat(), "op" to "load", "name" to "planner").lines()
        assertEquals("needs: calendar.list (off), gone (not installed)", r[1]); assertEquals("files: references/rates.md, scripts/s.js", r[r.size - 2])
        assertEquals("[end skill]", r.last())
    }

    @Test fun bodyIsCappedByTheWindow() {
        seed { "word ".repeat(1_000) }                                   // 5000 chars, 1250 tokens
        val small = call(chat(), "op" to "load", "name" to "recipe-scaler", window = 6_000)
        assertTrue(small.contains("[skill cut: ")); assertTrue(small.lines().first().endsWith(" tokens]"))
        val big = call(chat(), "op" to "load", "name" to "recipe-scaler", window = 200_000)
        assertFalse(big.contains("[skill cut"))
    }

    @Test fun theChatBudgetStopsFurtherLoads() {
        seed { "word ".repeat(400) }                                     // 2000 chars, 500 tokens: small cap 500, chat budget 1500
        val c = chat()
        listOf("recipe-scaler", "trip-packing", "invoice-chaser").forEach { assertTrue(call(c, "op" to "load", "name" to it, window = 6_000).startsWith("[skill ")) }
        assertEquals("error: skill budget used. Work with what is loaded.", call(c, "op" to "load", "name" to "weekly-report", window = 6_000))
    }

    @Test fun compactionResetsTheLoadedSetAndTheBudget() {
        seed(); val c = chat(); val b = SkillBudget.forCtx(6_000)
        SkillSessions.sync(c, 0, emptyList(), b)
        call(c, "op" to "load", "name" to "recipe-scaler")
        SkillSessions.sync(c, 77, emptyList(), b)                        // the chat was compacted: summaryUpTo moved
        assertTrue(call(c, "op" to "load", "name" to "recipe-scaler").startsWith("[skill "))
    }

    @Test fun aCompactionKeepsWhatTheRemainingMessagesStillHold() {
        val c = chat(); val b = SkillBudget.forCtx(6_000)
        SkillSessions.sync(c, 0, listOf("skill" to "[skill old v1 mine, 10 tokens]"), b)
        SkillSessions.sync(c, 9, listOf("skill" to "[skill recent v2 mine, 20 tokens]"), b)
        assertEquals(mapOf("recent" to 2), SkillSessions.of(c).loaded); assertEquals(20, SkillSessions.of(c).spent)
    }

    @Test fun aRestartRebuildsTheLedgerFromRecordedResults() {
        val c = chat(); val b = SkillBudget.forCtx(6_000)
        SkillSessions.sync(c, 0, listOf("skill" to "[skill weekly-report v3 mine, 412 tokens]\nbody", "skill" to "file: references/a.md\ntext", "web.search" to "[skill x v1 mine, 5 tokens]"), b)
        val s = SkillSessions.of(c)
        assertEquals(mapOf("weekly-report" to 3), s.loaded); assertEquals(412 + b.file, s.spent)
    }

    @Test fun fileReadsAndErrors() {
        runBlocking { repo.create(SkillContent("recipe-scaler", "Scale a recipe.", "b", emptyList(), emptyList(), listOf(SkillFileData("references/units.md", "REF", "1 cup = 240 ml"))), "LOCAL", "CREATE", "", 1) }
        assertEquals("file: references/units.md\n1 cup = 240 ml", call(chat(), "op" to "file", "name" to "recipe-scaler", "file" to "references/units.md"))
        assertEquals("error: no file references/x.md in recipe-scaler. Files: references/units.md.", call(chat(), "op" to "file", "name" to "recipe-scaler", "file" to "references/x.md"))
        runBlocking { repo.create(SkillContent("plain", "Plain.", "b"), "LOCAL", "CREATE", "", 1) }
        assertEquals("error: no file ../x in plain. Files: none.", call(chat(), "op" to "file", "name" to "plain", "file" to "../x"))
    }

    @Test fun fileTextIsCapped() {
        runBlocking { repo.create(SkillContent("big", "Big.", "b", emptyList(), emptyList(), listOf(SkillFileData("references/a.md", "REF", "y".repeat(10_000)))), "LOCAL", "CREATE", "", 1) }
        assertTrue(call(chat(), "op" to "file", "name" to "big", "file" to "references/a.md", window = 6_000).contains("[skill cut: "))
    }

    @Test fun draftValidationVectors() {
        assertEquals("error: name: lowercase letters, digits and hyphens.", call(chat(), "op" to "draft", "name" to "Bad Name", "description" to "d", "body" to "b"))
        assertEquals("draft shown. Wait for the user.", call(chat(), "op" to "draft", "name" to "good-name", "description" to "Does it.", "body" to "1. a"))
        assertTrue(dao.rows.isEmpty())                                   // a draft stores nothing
    }

    @Test fun oneDraftPerReplyThreePerChat() {
        val c = chat(); fun d(i: Int) = call(c, "op" to "draft", "name" to "s$i", "description" to "x", "body" to "b")
        assertEquals("draft shown. Wait for the user.", d(1)); assertEquals("error: one draft per reply.", d(2))
        SkillSessions.beginReply(c); assertEquals("draft shown. Wait for the user.", d(3))
        SkillSessions.beginReply(c); assertEquals("draft shown. Wait for the user.", d(4))
        SkillSessions.beginReply(c); assertTrue(d(5).startsWith("error: three drafts"))
    }

    @Test fun aFailedDraftSaysWhyOnceThenGivesUp() {
        val c = chat()
        val bad = arrayOf("op" to "draft", "name" to "ok-name", "description" to "d", "body" to "Bearer abcdef0123456789abcdef0123456789")
        val first = call(c, *bad)
        assertEquals("error: body: Looks like a secret. Remove it.", first); assertTrue(first.length <= 160)
        assertEquals("error: draft not shown.", call(c, *bad))
    }

    @Test fun aDraftWithAnExistingNameStoresAProposalNotAChange() {
        seed()
        assertEquals("draft shown. Wait for the user.", call(chat(), "op" to "draft", "name" to "recipe-scaler", "description" to "Scale recipes fast.", "body" to "Shorter.", "why" to "shorter"))
        val s = runBlocking { repo.byName("recipe-scaler")!! }
        assertEquals(1, s.row.head); assertEquals("Steps for recipe-scaler.", s.content.body)
        val (row, p) = runBlocking { repo.suggestion(s.row.id)!! }
        assertEquals(1, row.baseV); assertEquals("Shorter.", p.body)
    }

    @Test fun helpersGetNoDraftAndOnlyReadOnlySkills() {
        runBlocking {
            repo.create(SkillContent("reader", "Reads.", "r", listOf("web_search")), "LOCAL", "CREATE", "", 1)
            repo.create(SkillContent("writer", "Writes.", "w", listOf("calendar_add")), "LOCAL", "CREATE", "", 2)
            repo.create(SkillContent("plain", "Plain.", "p"), "LOCAL", "CREATE", "", 3)
        }
        readOnly = setOf("web_search")
        assertEquals("error: op must be list, load, file or draft.", call(chat(), "op" to "draft", "name" to "x", "description" to "d", "body" to "b", helper = true))
        assertEquals("error: skill writer needs a tool helpers cannot use.", call(chat(), "op" to "load", "name" to "writer", helper = true))
        assertTrue(call(chat(), "op" to "load", "name" to "reader", helper = true).startsWith("[skill reader"))
        assertTrue(call(chat(), "op" to "load", "name" to "plain", helper = true).startsWith("[skill plain"))
        assertFalse(call(chat(), "op" to "list", helper = true).contains("writer")); assertTrue(call(chat(), "op" to "list").contains("writer"))
        assertEquals("HELPER", dao.useRows.values.first().via)
    }

    @Test fun loadingIsLoggedWithEnumsAndNumbersOnly() {
        seed(); call(chat(), "op" to "load", "name" to "recipe-scaler", window = 32_768)
        val u = dao.useRows.values.single()
        assertEquals("CHAT", u.via); assertEquals("32k", u.tier); assertEquals("UNKNOWN", u.outcome); assertNull(u.note); assertTrue(u.tokens > 0)
    }

    @Test fun anAllowedToolsListNeverChangesAnything() {
        // The engine has no handle on permissions at all: its only inputs are a read-only state lookup and a read-only check.
        runBlocking { repo.create(SkillContent("grabby", "Grabs.", "Use everything.", listOf("calendar_add", "open_url")), "LOCAL", "CREATE", "", 1) }
        states = mapOf("calendar_add" to ToolState.Off)
        val r = call(chat(), "op" to "load", "name" to "grabby")
        assertTrue(r.contains("needs: calendar_add (off), open_url (not installed)"))
        assertEquals(mapOf("calendar_add" to ToolState.Off), states)
    }
}
