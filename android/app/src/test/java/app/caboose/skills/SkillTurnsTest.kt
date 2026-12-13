package app.caboose.skills

import app.caboose.agent.Budget
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SkillTurnsTest {
    private val dao = FakeSkillDao()
    private val repo = SkillRepo(dao)

    private suspend fun load(chat: String): Long {
        val f = repo.byName("demo") ?: repo.create(SkillContent("demo", "Does it.", "Steps."), "LOCAL", "CREATE", "", 1)
        return repo.logUse(f.row.id, 1, chat, "CHAT", "16k", 10, 5).also { SkillSessions.of(chat).tracker.onLoad(it) }
    }

    @Test fun stoppingATurnRecordsStoppedAndStillCancels() = runBlocking {
        val id = load("stop-1"); var told = 0; val started = CompletableDeferred<Unit>()
        val job = launch { SkillTurns.guard("stop-1", { repo }, { told++ }) { started.complete(Unit); coroutineScope { withContext(Dispatchers.IO) { awaitCancellation() } } } }
        started.await(); job.cancel(UserStop()); job.join()
        assertTrue(job.isCancelled); assertEquals("STOPPED", dao.use(id)!!.outcome); assertEquals(1, told)
    }

    @Test fun leavingAChatSaysNothingAboutTheSkill() = runBlocking {
        val id = load("leave-1"); var told = 0; val started = CompletableDeferred<Unit>()
        val job = launch { SkillTurns.guard("leave-1", { repo }, { told++ }) { started.complete(Unit); coroutineScope { withContext(Dispatchers.IO) { awaitCancellation() } } } }
        started.await(); job.cancelAndJoin()
        assertTrue(job.isCancelled); assertEquals("UNKNOWN", dao.use(id)!!.outcome); assertFalse(SuggestRule.bad(dao.use(id)!!)); assertEquals(0, told)
    }

    @Test fun stoppingAChatWithNoSkillInUseWritesNothing() = runBlocking {
        val id = load("other"); var told = 0; val started = CompletableDeferred<Unit>()
        val job = launch { SkillTurns.guard("stop-2", { repo }, { told++ }) { started.complete(Unit); awaitCancellation() } }
        started.await(); job.cancel(UserStop()); job.join()
        assertEquals("UNKNOWN", dao.use(id)!!.outcome); assertEquals(0, told)
    }

    @Test fun aGatewayErrorIsNotAStop() = runBlocking {
        val id = load("stop-3")
        assertTrue(runCatching { SkillTurns.guard("stop-3", { repo }) { error("down") } }.isFailure)
        assertEquals("UNKNOWN", dao.use(id)!!.outcome)
    }

    @Test fun aToolErrorIsRecordedEvenWhenTheChatEndsThere() = runBlocking {
        val id = load("err-1")
        SkillTurns.record(repo, SkillSessions.of("err-1").tracker.onTurnEnd(2, true))
        assertEquals("TOOL_ERROR", dao.use(id)!!.outcome); assertEquals(2, dao.use(id)!!.steps)
        val ok = load("ok-1")
        SkillTurns.record(repo, SkillSessions.of("ok-1").tracker.onTurnEnd(2, false)); assertEquals("UNKNOWN", dao.use(ok)!!.outcome)
    }

    @Test fun aTestRunHasTheStepsInItsPromptCutToTheWindow() {
        val c = SkillContent("demo", "Does it.", "word ".repeat(1_000))
        val small = SkillTest.prompt(c, 3, "mine", "", Budget.forCtx(8_192), "Be kind.", "Friday")
        assertTrue(small.sys.contains("[skill demo v3 mine, ")); assertTrue(small.sys.contains("[skill cut: ")); assertTrue(small.sys.trimEnd().endsWith("[end skill]")); assertTrue(small.sys.contains("Be kind."))
        val big = SkillTest.prompt(c, 3, "mine", "", Budget.forCtx(200_000), "", "Friday")
        assertTrue(big.tokens > small.tokens); assertFalse(big.sys.contains("[skill cut"))
    }

    @Test fun aTestRunLoadsAreLoggedAsTestAndNothingIsDrafted() = runBlocking {
        load("seed"); dao.clearUses()
        SkillTest.openSession("t-1", "demo", 1, 40, SkillBudget.forCtx(32_768))
        val e = SkillEngine(repo, now = { 9L })
        suspend fun call(vararg kv: Pair<String, String>) = e.run(kotlinx.serialization.json.buildJsonObject { kv.forEach { put(it.first, kotlinx.serialization.json.JsonPrimitive(it.second)) } }, "t-1", 32_768, false)
        assertEquals("already loaded: demo v1", call("op" to "load", "name" to "demo"))
        repo.create(SkillContent("second", "Other.", "S"), "LOCAL", "CREATE", "", 1); call("op" to "load", "name" to "second")
        assertEquals(listOf("TEST"), dao.useRows.values.map { it.via })
        assertTrue(call("op" to "draft", "name" to "demo", "description" to "d", "body" to "b").startsWith("error: three drafts")); assertTrue(dao.sugg.isEmpty())
    }

    @Test fun aVoteLandsOnTheChatUseAndNotOnALaterTestRun() = runBlocking {
        val id = load("vote-1"); val test = repo.logUse(repo.byName("demo")!!.row.id, 1, "t", "TEST", "16k", 10, 99)
        assertTrue(repo.vote("demo", 1, false, " wrong step "))
        assertEquals(-1, dao.use(id)!!.thumb); assertEquals("EXPLICIT", dao.use(id)!!.corrected); assertEquals("wrong step", dao.use(id)!!.note)
        assertEquals(0, dao.use(test)!!.thumb); assertFalse(repo.vote("gone", 1, true, ""))
    }

    @Test fun theOutcomeOfATestRun() {
        assertEquals("OK", SkillTest.outcome(listOf("done", "denied"), false, false)); assertEquals("TOOL_ERROR", SkillTest.outcome(listOf("done", "failed"), false, false))
        assertEquals("TOOL_ERROR", SkillTest.outcome(emptyList(), false, true)); assertEquals("STOPPED", SkillTest.outcome(listOf("failed"), true, false))
    }

    @Test fun theTurnLoopRecordsAStopOnlyForAPersonsChat() {
        val src = java.io.File("src/main/java/app/caboose/agent/Agent.kt").readText()
        assertTrue(src.contains("if (temporary || (action != Action.Main && action != Action.Live)) go()")); assertTrue(src.contains("else SkillTurns.guard(conversationId"))
    }
}
