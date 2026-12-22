package app.caboose.agent

import org.junit.Assert.*
import org.junit.Test

class BudgetTest {
    @Test fun theChatMayFillSeventyPercentOfTheRoom() =
        assertEquals(listOf(2_800, 5_734, 11_468, 22_937, 44_800, 91_750), listOf(4_000, 8_192, 16_384, 32_768, 64_000, 131_072).map { Budget.forCtx(it).compactAt })
    @Test fun aLargerWindowNeverHoldsLess() {
        val at = (4_096..1_100_000 step 1_024).map { Budget.forCtx(it).compactAt }
        assertEquals(at.sorted(), at); assertEquals(92_000, at.last())
    }
    @Test fun aModelThatReadsSlowlyIsTidiedWhereItAlwaysWas() {
        val slow = List(2) { ReadSpeed.Seen(4_000, 80_000, true) }
        assertEquals(listOf(4_200, 16_800, 45_000, 66_000), listOf(8_192, 32_768, 131_072, 1_000_000).map { Budget.forCtx(it, seen = slow).compactAt })
        val fast = List(2) { ReadSpeed.Seen(40_000, 1_000, true) }
        assertEquals(listOf(5_734, 91_750, 700_000), listOf(8_192, 131_072, 1_000_000).map { Budget.forCtx(it, seen = fast).compactAt })
        assertEquals("only the point moves, so the prompt stays the same", Budget.forCtx(1_000_000), Budget.forCtx(1_000_000, seen = fast).copy(compactAt = 92_000))
    }
    @Test fun filesAndResultsDoNotGrowWithTheChat() {
        assertEquals(listOf(933, 1_400, 2_800, 5_600, 15_000, 22_000, 22_000), listOf(4_000, 8_192, 16_384, 32_768, 131_072, 200_000, 1_000_000).map { Budget.forCtx(it).part })
        listOf(4_096, 8_192, 8_193, 16_385, 32_769, 131_073).forEach { w -> val b = Budget.forCtx(w); assertTrue("$w", b.part * 3 <= b.compactAt) }
    }
    @Test fun maxToolsByWindow() {
        assertEquals(listOf(10, 12, 16, 40, 40), listOf(8_192, 16_384, 32_768, 131_072, 500_000).map { Budget.forCtx(it).maxTools })
    }
    @Test fun tierByWindow() {
        assertEquals(Tier.Minimal, Budget.forCtx(16_384).tier); assertEquals(Tier.Compact, Budget.forCtx(32_768).tier)
        assertEquals(Tier.Full, Budget.forCtx(131_072).tier)
    }
    @Test fun unknownWindowIsTreatedAsSmall() = assertEquals(Budget.forCtx(8_192), Budget.forCtx(0).copy(ctx = 8_192))
    @Test fun unknownToolSupportStartsSmall() {
        assertEquals(12, Budget.forCtx(131_072, toolsUnknown = true).maxTools); assertFalse(Budget.forCtx(131_072, toolsUnknown = true).allBuiltIn)
        assertEquals(10, Budget.forCtx(8_192, toolsUnknown = true).maxTools)
    }
    @Test fun onlyLargeWindowsStartWithEveryBuiltInTool() =
        assertEquals(listOf(false, false, false, true, true), listOf(8_192, 16_384, 32_768, 61_440, 500_000).map { Budget.forCtx(it).allBuiltIn })
    @Test fun theToolBlockMayTakeAnEighthOfTheWindowUpToALimit() {
        assertEquals(listOf(1_024, 4_096, 16_384, 24_000), listOf(8_192, 32_768, 131_072, 1_000_000).map { Budget.forCtx(it).toolTokens })
    }
    @Test fun compactionTriggersStrictlyAboveTheCompactPoint() {
        val b = Budget.forCtx(131_072)
        assertFalse(b.overCompactPoint(b.compactAt)); assertTrue(b.overCompactPoint(b.compactAt + 1))
    }
    @Test fun hardLimitIsEightyFivePercentOfTheWindow() {
        val b = Budget.forCtx(100_000)
        assertFalse(b.overHardLimit(85_000)); assertTrue(b.overHardLimit(85_001))
    }
    @Test fun tokenEstimateErrsHigh() {
        assertEquals(1, estTokens("")); assertTrue(estTokens("a".repeat(360)) >= 100)
    }
    @Test fun keepLastAndResultLimitsGrowWithWindow() {
        assertEquals(listOf(4, 6, 8, 10, 12), listOf(8_192, 16_384, 32_768, 131_072, 500_000).map { Budget.forCtx(it).keepLast })
        assertEquals(listOf(1_500, 3_000, 6_000, 12_000, 16_000), listOf(8_192, 16_384, 32_768, 131_072, 500_000).map { Budget.forCtx(it).toolResultChars })
    }
}
