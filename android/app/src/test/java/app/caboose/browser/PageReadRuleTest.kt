package app.caboose.browser

import app.caboose.browser.PageReadRule.End
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one rule for a hidden page read: only the full longer wait or a definite load end says nothing. */
class PageReadRuleTest {
    private fun page(): PageReadRule = PageReadRule(8).apply { started(); committed(); finished() }

    private fun PageReadRule.quietLook(): Boolean = look(answered = true, quiet = true, same = true)

    @Test fun aLoadedEmptyPageStandsAfterFullStillLooks() {
        val r = page()
        repeat(7) { assertFalse(r.quietLook()); assertEquals(End.DidNotRun, r.end) }
        assertTrue(r.quietLook())
        assertEquals("nothing is decided at the end of the wait, not by a look", End.DidNotRun, r.end)
    }

    @Test fun aPageThatStoodEmptyThenGainedContentIsNotNothing() {
        val r = page()
        repeat(8) { r.quietLook() }
        assertFalse(r.look(answered = true, quiet = false, same = false))
        assertEquals(End.DidNotRun, r.end)
    }

    @Test fun aPageThatLoadsLateHasTooFewStillLooksAndIsDidNotRun() {
        val r = page()
        repeat(7) { r.quietLook() }
        assertEquals("time over before the full longer wait", End.DidNotRun, r.end)
    }

    @Test fun aPageStillChangingIsDidNotRun() {
        val r = page()
        repeat(20) {
            assertFalse(r.look(answered = true, quiet = true, same = false))
            assertFalse(r.quietLook())
        }
        assertEquals(End.DidNotRun, r.end)
    }

    @Test fun aFailedLookDuringTheWaitIsDidNotRun() {
        val r = page()
        assertFalse(r.look(answered = false, quiet = true, same = true))
        repeat(20) { assertFalse(r.quietLook()) }
        assertEquals(End.DidNotRun, r.end)
    }

    @Test fun aPageThatNeverFinishedLoadingIsDidNotRun() {
        val r = PageReadRule(8).apply { started(); committed() }
        repeat(20) { assertFalse(r.quietLook()) }
        assertEquals(End.DidNotRun, r.end)
    }

    @Test fun aPageThatNeverShowedIsDidNotRun() {
        val r = PageReadRule(8).apply { started() }
        repeat(20) { assertFalse(r.quietLook()) }
        assertEquals(End.DidNotRun, r.end)
    }

    @Test fun definiteNoSuchHostOrConnectionRefusedBeforeThePageIsNothing() {
        for (end in listOf("no such host", "connection refused", "refusal status")) {
            val r = PageReadRule(8).apply { started(); definite() }
            assertEquals(end, End.Nothing, r.end)
        }
    }

    @Test fun aRefusalAfterTheErrorPageCommittedIsNothing() {
        val r = PageReadRule(8).apply { started(); committed(); definite() }
        assertEquals("the asked page was not there before the refusal", End.Nothing, r.end)
    }

    @Test fun anAbortedLoadWithoutANavigationOrAPageIsNothing() {
        val r = PageReadRule(8).apply { finished() }
        assertEquals("a download or 204 is a file that is no page", End.Nothing, r.end)
    }

    @Test fun aPageThatMovedOnIsDidNotRun() {
        val r = page()
        r.started()
        assertTrue(r.movedOn)
        repeat(20) { assertFalse(r.quietLook()) }
        assertEquals(End.DidNotRun, r.end)
    }

    @Test fun wordsSeenThenAFailedAddressIsDidNotRun() {
        val r = PageReadRule(8).apply { started(); committed(); sawContent() }
        r.started()
        r.definite()
        assertEquals(End.DidNotRun, r.end)
    }

    @Test fun aDefiniteErrorAfterThePageMovedOnIsDidNotRun() {
        val r = page()
        r.started()
        r.definite()
        assertEquals("a definite answer only counts before the asked page moved on", End.DidNotRun, r.end)
    }
}
