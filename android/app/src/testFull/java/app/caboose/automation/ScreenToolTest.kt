package app.caboose.automation

import app.caboose.agent.*
import app.caboose.data.Message
import org.junit.Assert.*
import org.junit.Test

class ScreenToolTest {
    private val full = Budget.forCtx(128_000)
    /** A window where the base set is small, so that what a message adds can be seen. */
    private val mid = Budget.forCtx(32_768)
    private val all = Builtins.all + ScreenTool.def
    private fun names(vararg t: String, tools: List<ToolDef> = all, extra: Set<String> = emptySet()) = Fixtures.byWords(tools, t.toList(), mid, extra).map { it.name }

    @Test fun wordsAboutAnAppBringTheOneToolAndOnlyWhenOffered() {
        listOf("open Spotify and play some jazz", "find my train tab in Chrome", "tap the first result", "use my phone to order").forEach { assertTrue(it, ScreenTool.NAME in names(it)) }
        assertFalse(ScreenTool.NAME in names("what is a roundhouse"))
        assertFalse(ScreenTool.NAME in names("open Spotify", tools = Builtins.all))
    }

    @Test fun aLargeWindowHasItWheneverItIsOffered() {
        assertTrue(planTools(all, full).any { it.name == ScreenTool.NAME }); assertFalse(planTools(Builtins.all, full).any { it.name == ScreenTool.NAME })
    }

    @Test fun phoneModeBringsIt() {
        val m = Message(conversationId = "c", role = "user", content = "water the plants", createdAt = 0, mediaPath = Modes.ref(Modes.PHONE))
        assertTrue(ScreenTool.NAME in names("water the plants", extra = Modes.extra(listOf(m))))
    }

    @Test fun itIsLastInTheBlockSoEarlierToolsKeepTheirPlace() = assertEquals(ScreenTool.NAME, names("open Chrome and look").last())

    @Test fun theShortFormsStillSayWhatItIs() {
        val t = ToolRegistry.render(listOf(ScreenTool.def), Tier.Minimal).toString()
        assertTrue(t.contains("See and use another app on this phone, one action at a time")); assertTrue(t.contains("\"enum\""))
    }

    @Test fun helpersNeverGetIt() = assertFalse(PartTools.of(all, { it.defaultPerm }, { true }).any { it.name == ScreenTool.NAME })

    @Test fun aLongTaskFitsTheWindow() {
        for (ctx in listOf(8_192, 16_384, 32_768, 131_072, 1_000_000)) {
            val b = Budget.forCtx(ctx); val r = ScreenTool.rounds(ctx, b.toolResultChars)
            assertTrue("$ctx $r", r in 4..30 && r * estTokens("x".repeat(minOf(b.toolResultChars, Screens.MAX_CHARS + 900))) <= ctx * 0.6)
        }
        assertEquals(30, ScreenTool.rounds(131_072, 12_000))
    }

    @Test fun stepTitleShowsWhetherDirectRouteOrScreenRan() {
        val direct = ToolStep("1", ScreenTool.NAME, "{}", "done", "Opened Maps at 12 Harbour Road (direct route).")
        val fallback = ToolStep("2", ScreenTool.NAME, "{}", "done", "No direct route resolved. Used the screen: opened Maps.")
        val screen = ToolStep("3", ScreenTool.NAME, "{}", "done", "Opened Chrome.\nScreen content follows.")
        assertEquals("Opened Maps at 12 Harbour Road", ScreenLane.stepTitle(direct))
        assertEquals("Used the screen", ScreenLane.stepTitle(fallback))
        assertEquals("Used the screen: Opened Chrome", ScreenLane.stepTitle(screen))
    }
}
