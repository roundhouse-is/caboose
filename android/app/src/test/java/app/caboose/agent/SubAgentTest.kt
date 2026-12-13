package app.caboose.agent

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class SubAgentTest {
    private fun def(name: String, risk: String, group: String = "Built in", perm: String = "auto") =
        ToolDef(name, name, "d", buildJsonObject { put("type", "object") }, risk, perm, group) { _, _ -> "" }

    @Test fun workersGetOnlyTheReadOnlySet() {
        val names = SubAgent.readOnly(Builtins.all).map { it.name }
        assertEquals(listOf("web_search", "web_fetch", "memory_search", "code_run"), names)
    }

    @Test fun nothingThatChangesAnythingIsOffered() {
        val forbidden = listOf("memory_save", "image_generate", "calendar_add", "alarm_set", "timer_set", "message_draft", "open_url", "device_info", "delegate", "research")
        val names = SubAgent.readOnly(Builtins.all).map { it.name }
        forbidden.forEach { assertFalse(it, it in names) }
    }

    @Test fun anAllowedNameWithARiskyBodyIsRefused() {
        val defs = listOf(def("web_fetch", "phone"), def("web_search", "remote"), def("code_run", "local"))
        assertEquals(listOf("code_run"), SubAgent.readOnly(defs).map { it.name })
    }

    @Test fun mcpToolsAreNeverOffered() {
        assertTrue(SubAgent.readOnly(listOf(def("web_search", "read", group = "Some server"), def("srv__lookup", "read", group = "Some server"))).isEmpty())
    }

    @Test fun switchedOffOrConsentGatedToolsAreLeftOut() {
        val defs = listOf(def("web_search", "read"), def("web_fetch", "read"), def("code_run", "local"))
        assertEquals(listOf("web_search"), SubAgent.readOnly(defs, perm = { if (it.name == "web_fetch") "ask" else "auto" }, on = { it.name != "code_run" }).map { it.name })
    }

    @Test fun delegateIsLimitedToThreeTasks() {
        val a = buildJsonObject { put("tasks", JsonArray((1..5).map { JsonPrimitive("task $it") } + JsonPrimitive("  "))) }
        assertEquals(listOf("task 1", "task 2", "task 3"), Delegate.tasks(a))
        assertEquals(listOf("solo"), Delegate.tasks(buildJsonObject { put("tasks", "solo") }))
        assertTrue(Delegate.tasks(buildJsonObject {}).isEmpty())
    }

    @Test fun answersAreClippedAndFormattedFixed() {
        assertEquals(10, SubAgent.clip("x".repeat(50), 10).length)
        assertEquals("short", SubAgent.clip("  short ", 10))
        assertEquals("Helper 1 (a):\nA1\n\nHelper 2 (b):\nA2", Delegate.format(listOf("a", "b"), listOf("A1", "A2")))
    }

    @Test fun workerBudgetFollowsTheWindow() {
        val small = SubBudget.of(Budget.forCtx(8_192)); val big = SubBudget.of(Budget.forCtx(200_000))
        assertTrue(small.rounds <= 3); assertTrue(big.rounds <= 4)
        assertTrue(small.tokens < big.tokens); assertTrue(big.tokens <= 40_000)
        assertEquals(3, SubBudget.MAX_AGENTS)
    }

    @Test fun aBareToolCallTagIsNoAnswer() {
        assertEquals("", SubAgent.clean("<tool_call>"))
        assertEquals("", SubAgent.clean(" <tool_call>\n</tool_call> "))
        assertEquals("Paris", SubAgent.clean("<tool_call>Paris"))
    }
}
