package app.caboose.ui

import org.junit.Assert.*
import org.junit.Test

class AdaptiveTest {
    @Test fun aSmallPhoneWithLargeTextKeepsTheHeightForTheWords() {
        assertTrue(Adaptive.tight(569, 2f)); assertTrue(Adaptive.tight(640, 1.5f))
        assertFalse("ordinary text", Adaptive.tight(569, 1.3f)); assertFalse("a tall phone", Adaptive.tight(915, 2f))
    }
    @Test fun headingsStopGrowingBeforeTheTextDoes() {
        assertEquals(40f, Adaptive.headingSp(40, 1f), 0f); assertEquals(40f, Adaptive.headingSp(40, 1.3f), 0f)
        assertEquals("52 dp at 200%", 52f, Adaptive.headingSp(40, 2f) * 2f, 0.01f)
        for (size in listOf(14, 16, 18, 24, 30, 40)) for (scale in listOf(1.5f, 2f)) assertTrue("$size at $scale", Adaptive.headingSp(size, scale) >= minOf(size, 16))
    }
    @Test fun anIconGrowsWithTheWordsBesideIt() { assertEquals(24f, Adaptive.iconDp(24, 0.85f), 0f); assertEquals(36f, Adaptive.iconDp(24, 2f), 0f) }
    @Test fun theTurntableGivesWayToTheWords() {
        assertEquals("a phone without the camera", 280f, Adaptive.dialDp(500f, 1f), 0f); assertEquals("nor in the largest text", 280f, Adaptive.dialDp(520f, 2f), 0f)
        assertEquals("the camera is on", 180f, Adaptive.dialDp(316f, 1f), 0f)
        assertEquals("only the words have room", 0f, Adaptive.dialDp(150f, 2f), 0f)
        for (h in 0..900 step 10) for (f in listOf(0.85f, 1f, 1.3f, 2f)) Adaptive.dialDp(h.toFloat(), f).let { if (it > 0f) assertTrue("$h at $f", h - 36 - it >= 100 * f - 0.01f) }
    }
    @Test fun widthBreakpoints() {
        assertEquals(SizeClass.Compact, Adaptive.widthClass(599))
        assertEquals(SizeClass.Medium, Adaptive.widthClass(600))
        assertEquals(SizeClass.Medium, Adaptive.widthClass(839))
        assertEquals(SizeClass.Expanded, Adaptive.widthClass(840))
    }

    @Test fun landscapePhoneIsMediumNotExpanded() {
        assertEquals(SizeClass.Medium, Adaptive.effective(900, 412))
        assertEquals(SizeClass.Expanded, Adaptive.effective(900, 700))
        assertEquals(SizeClass.Compact, Adaptive.effective(400, 300))
    }

    @Test fun navFollowsClass() {
        assertEquals(NavKind.Bar, Adaptive.nav(SizeClass.Compact))
        assertEquals(NavKind.Rail, Adaptive.nav(SizeClass.Medium))
        assertEquals(NavKind.Sidebar, Adaptive.nav(SizeClass.Expanded))
    }

    @Test fun splitCountsTheSpaceBesideTheNavigation() {
        assertFalse(Adaptive.split(SizeClass.Compact, 500, 1f))
        // 600 dp less an 80 dp rail cannot hold a 240 dp list and a 320 dp detail.
        assertFalse(Adaptive.split(SizeClass.Medium, 600, 1f))
        assertTrue(Adaptive.split(SizeClass.Medium, 640, 1f))
        assertTrue(Adaptive.split(SizeClass.Expanded, 840, 1f))
    }

    @Test fun splitNeedsMoreRoomAtBigFont() {
        assertFalse(Adaptive.split(SizeClass.Medium, 700, 2f))
        assertFalse(Adaptive.split(SizeClass.Expanded, 1000, 2f))
        assertTrue(Adaptive.split(SizeClass.Expanded, 1280, 2f))
    }

    @Test fun detailNeverGetsLessThanAReadableColumn() {
        for (w in 640..1600) {
            val c = Adaptive.widthClass(w)
            val detail = w - Adaptive.navDp(c) - Adaptive.listPaneDp(c, w)
            assertTrue("$w dp leaves $detail", detail >= Adaptive.DETAIL_MIN_DP)
        }
        assertEquals(320, Adaptive.listPaneDp(SizeClass.Medium, 800))
        assertEquals(360, Adaptive.listPaneDp(SizeClass.Expanded, 1000))
    }

    @Test fun navLabelsStopGrowingAt130Percent() {
        assertEquals(1f, Adaptive.navFontScale(1f), 0f)
        assertEquals(1.3f, Adaptive.navFontScale(2f), 0f)
    }

    @Test fun winCombinesRules() {
        val w = Win(1000, 400, 1f)
        assertEquals(SizeClass.Medium, w.size)
        assertEquals(NavKind.Rail, w.nav)
        assertTrue(w.split)
        assertFalse(Win(400, 800, 2f).split)
    }

    @Test fun aLongTabNameUsesTheRoomOfAShortOne() {
        // Five tabs on a phone of 320 dp. The fourth name is wider than its tab, its neighbours are not.
        assertTrue(Adaptive.namesFit(listOf(38f, 57f, 34f, 81f, 44f), 70f))
        assertFalse(Adaptive.namesFit(listOf(38f, 57f, 34f, 81f, 44f), 60f))
        // Nothing lies beyond the edge of the window to be used.
        assertFalse(Adaptive.namesFit(listOf(70f, 20f, 20f), 70f)); assertFalse(Adaptive.namesFit(listOf(20f, 20f, 70f), 70f))
    }

    @Test fun theLargeChartTakesTheHeightOfTheWindow() {
        assertEquals("a phone", 360, largeChartDp(Win(411, 891, 1f))); assertEquals("a phone on its side", 360, largeChartDp(Win(891, 411, 1f)))
        assertEquals("a tablet on its side", 430, largeChartDp(Win(1280, 800, 1f))); assertEquals("a tablet upright is no tower", 533, largeChartDp(Win(800, 1280, 1f)))
    }
}
