package app.caboose.agent

import app.caboose.agent.Fixtures.tool
import app.caboose.data.Settings
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class SensorTest {
    private val all = Fixtures.builtins
    private val full = Budget.forCtx(131_072)
    private fun answers(vararg p: Pair<String, Double>) = buildJsonObject {
        p.forEach { (k, v) -> put(k, buildJsonObject { put("type", "noul"); put("noul", v) }) }
    }
    private class MemMemo : Sensor.Memo {
        val x = mutableMapOf<String, Set<String>>(); val s = mutableSetOf<String>()
        override fun extras(conv: String) = x[conv].orEmpty()
        override fun seen(conv: String, hash: String) = "$conv:$hash" in s
        override fun save(conv: String, hash: String, extras: Set<String>) { x[conv] = extras; s += "$conv:$hash" }
    }

    @Test fun theModelIsThePreferredDecisionAlias() = assertEquals("decision", Sensor.model(Fixtures.models()))
    @Test fun withoutADecisionAliasTheFirstDecisionModelByIdIsUsed() =
        assertEquals("small-judge", Sensor.model(Fixtures.models().filter { it.id != "decision" }))
    @Test fun noDecisionModelMeansNoSensor() = assertNull(Sensor.model(Fixtures.models().filter { !it.decision }))

    @Test fun ambiguousMeansKeywordsFoundNothingInARealMessage() {
        assertTrue(Sensor.ambiguous(all, "how cold will it be this weekend near the coast"))
        assertFalse(Sensor.ambiguous(all, "set a timer for 5 minutes"))
        assertFalse(Sensor.ambiguous(all, "hi"))
    }
    @Test fun oneQuestionPerCandidateAndEachIsNoul() {
        val q = Sensor.questions(listOf(tool("a_x"), tool("b_y")))
        assertEquals(setOf("needs_tools", "tool:a_x", "tool:b_y"), q.keys)
        assertTrue(q.values.all { it.jsonObject["type"]!!.jsonPrimitive.content == "noul" })
    }
    @Test fun candidatesSkipPlannedToolsAndAreCapped() {
        val many = (1..30).map { tool("t$it") }
        assertEquals(Sensor.MAX_CANDIDATES, Sensor.candidates(many, emptyList()).size)
        assertEquals(listOf("t3"), Sensor.candidates(many.take(3), many.take(2)).map { it.name })
    }
    @Test fun aToolIsAddedAtTheThreshold() {
        val c = listOf(tool("a"), tool("b"))
        assertEquals(listOf("a"), Sensor.verdict(answers("needs_tools" to 0.9, "tool:a" to 0.75, "tool:b" to 0.74), c).add)
    }
    @Test fun aMessageThatNeedsNoToolsAddsNothing() {
        val c = listOf(tool("a"))
        assertEquals(emptyList<String>(), Sensor.verdict(answers("needs_tools" to 0.1, "tool:a" to 0.99), c).add)
    }
    @Test fun missingAnswersCountAsNo() = assertEquals(emptyList<String>(), Sensor.verdict(buildJsonObject {}, listOf(tool("a"))).add)

    private suspend fun run(memo: Sensor.Memo, texts: List<String>, models: List<app.caboose.net.RhModel> = Fixtures.models(), ask: suspend (String, String, List<ToolDef>) -> Verdict?) =
        Sensor.plan(memo, Settings(), models, "c", all, texts, full, ask)

    @Test fun planAsksOncePerMessageAndRemembersTheAnswer() = runTest {
        val memo = MemMemo(); var calls = 0
        val text = listOf("how cold will it be this weekend near the coast")
        val first = run(memo, text) { _, _, _ -> calls++; Verdict(0.9, listOf("device_info")) }
        val again = run(memo, text) { _, _, _ -> calls++; Verdict(0.9, listOf("open_url")) }
        assertEquals(setOf("device_info"), first.extra); assertEquals(first, again); assertEquals(1, calls)
    }
    @Test fun planNeverAsksWhenKeywordsAlreadyMatch() = runTest {
        var calls = 0
        run(MemMemo(), listOf("set a timer for 5 minutes")) { _, _, _ -> calls++; null }
        assertEquals(0, calls)
    }
    @Test fun planNeverAsksWithoutADecisionModel() = runTest {
        var calls = 0
        run(MemMemo(), listOf("how cold will it be this weekend near the coast"), Fixtures.models().filter { !it.decision }) { _, _, _ -> calls++; null }
        assertEquals(0, calls)
    }
    @Test fun aFailedCallLeavesThePlanUnchanged() = runTest {
        val memo = MemMemo()
        assertEquals(emptySet<String>(), run(memo, listOf("how cold will it be this weekend near the coast")) { _, _, _ -> null }.extra)
    }
    @Test fun extrasKeepGrowingAcrossMessages() = runTest {
        val memo = MemMemo()
        run(memo, listOf("how cold will it be this weekend near the coast")) { _, _, _ -> Verdict(0.9, listOf("device_info")) }
        val p = run(memo, listOf("how cold will it be this weekend near the coast", "the history of this region is long")) { _, _, _ -> Verdict(0.9, listOf("open_url")) }
        assertEquals(setOf("device_info", "open_url"), p.extra)
    }
    @Test fun extrasOnlyFillFreeSlotsSoNothingIsDisplaced() = runTest {
        val small = Budget.forCtx(8_192)
        var calls = 0
        val plan = Sensor.plan(MemMemo(), Settings(), Fixtures.models(), "c", all, listOf("how cold will it be this weekend near the coast"), small) { _, _, _ -> calls++; Verdict(0.9, listOf("device_info")) }
        assertTrue(plan.extra.isEmpty()); assertEquals(0, calls)
    }
    @Test fun theSensorCannotChangeThePlanWhenOff() {
        assertEquals(planTools(all, listOf("hello"), full).map { it.name }, planTools(all, listOf("hello"), full, SensorPlan.None.extra).map { it.name })
    }
}
