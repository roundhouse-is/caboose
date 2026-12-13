package app.caboose.agent

import org.junit.Assert.*
import org.junit.Test

class BudgetTest {
    @Test fun practicalCapSteps() {
        assertEquals(6_000, Budget.practicalCap(8_192)); assertEquals(12_000, Budget.practicalCap(16_384))
        assertEquals(24_000, Budget.practicalCap(32_768)); assertEquals(64_000, Budget.practicalCap(131_072))
        assertEquals(96_000, Budget.practicalCap(1_000_000))
    }
    @Test fun capNeverExceedsTheWindow() = assertEquals(4_000, Budget.practicalCap(4_000))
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
        assertEquals(listOf(1_024, 4_096, 16_000), listOf(8_192, 32_768, 1_000_000).map { Budget.forCtx(it).toolTokens })
    }
    @Test fun compactPointIsSeventyPercentOfPracticalCap() {
        assertEquals(44_800, Budget.forCtx(131_072).compactAt); assertEquals(4_200, Budget.forCtx(8_192).compactAt)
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
