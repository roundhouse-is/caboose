package app.caboose.ui

import org.junit.Assert.*
import org.junit.Test

class AdaptiveTest {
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
}
