package app.caboose.agent

import org.junit.Assert.*
import org.junit.Test

class PlanToolsTest {
    private val all = Builtins.all
    private val full = Budget.forCtx(131_072)
    private val minimal = Budget.forCtx(4_096)
    private fun plan(b: Budget, vararg texts: String) = ContextEngine.plan(all, texts.toList(), b).map { it.name }

    @Test fun newToolsAreRegisteredLastAndBuiltIn() {
        assertEquals(listOf("delegate", "research"), all.takeLast(2).map { it.name })
        assertTrue(all.takeLast(2).all { it.group == "Built in" })
        assertEquals("auto", all.first { it.name == "web_fetch" }.defaultPerm)
        assertEquals("read", all.first { it.name == "web_fetch" }.risk)
    }

    @Test fun plainChatDoesNotCarryThem() {
        val p = plan(full, "what is the capital of France")
        assertFalse("research" in p); assertFalse("delegate" in p)
    }

    @Test fun researchIntentAddsResearch() {
        assertTrue("research" in plan(full, "please research heat pumps"))
        assertTrue("research" in plan(full, "compare these two phones"))
        assertTrue("research" in plan(full, "give me sources and citations"))
    }

    @Test fun delegateIntentAddsDelegate() {
        assertTrue("delegate" in plan(full, "check these three things in parallel"))
        assertTrue("delegate" in plan(full, "please delegate this"))
        assertTrue("delegate" in plan(full, "use sub-agents"))
        assertTrue("delegate" in plan(full, "ask two helpers"))
    }

    @Test fun urlIntentAddsFetchEvenOnSmallTier() {
        assertTrue("web_fetch" in plan(full, "summarise https://example.com/post"))
        assertFalse("web_fetch" in plan(minimal, "hello"))
        assertTrue("web_fetch" in plan(Budget.forCtx(16_384).copy(maxTools = 8), "read https://example.com"))
    }

    @Test fun orderIsStableAndOnlyGrows() {
        val first = plan(full, "hi")
        val later = plan(full, "hi", "now research this", "and draw a logo")
        assertTrue(later.containsAll(first))
        assertEquals(later, later.sortedBy { n -> all.indexOfFirst { it.name == n } })
        assertEquals(later, plan(full, "hi", "now research this", "and draw a logo"))
        // Bytes of the existing tools do not move when the new ones join.
        assertEquals(first, later.filter { it in first })
    }

    @Test fun capStillHoldsAndCoreWins() {
        val p = plan(Budget.forCtx(8_192), "research in parallel https://x.org draw an alarm timer")
        assertEquals(3, p.size)
        assertEquals(listOf("web_search", "code_run", "memory_save"), p)
    }
}
