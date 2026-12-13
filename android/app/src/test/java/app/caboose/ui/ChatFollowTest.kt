package app.caboose.ui

import org.junit.Assert.*
import org.junit.Test

class ChatFollowTest {
    private val f = Follow()
    private fun at(end: Int, count: Int = 5, last: Any = "live", height: Int = 1_000) = ThreadShape(count, last, end, height)

    @Test fun itFollowsAnAnswerAsItGrows() {
        assertTrue(f.moves(at(1_000), live = true, now = 0)); assertTrue(f.moves(at(1_400), live = true, now = 9_000))
    }
    @Test fun aReaderWhoScrolledBackIsLeftAlone() {
        f.moves(at(1_000), true, 0); f.back()
        assertFalse(f.moves(at(1_400), true, 100)); assertFalse(f.moves(at(1_000, count = 6, last = 9L), false, 200))
        f.rested(atEnd = true); assertTrue(f.moves(at(1_500), true, 300))
    }
    /** The message is in the list only after a layout, which is when this is asked. */
    @Test fun aNewMessageAndTheKeyboardBothMoveIt() {
        f.moves(at(900), false, 0)
        assertTrue("sent", f.moves(at(900, count = 6), false, 10_000))
        assertTrue("keyboard", f.moves(at(900, count = 6, height = 500), false, 20_000))
    }
    @Test fun stepsOpenedByTheReaderMoveNothing() {
        f.moves(at(900, last = 4L), false, 0)
        assertFalse(f.moves(at(1_700, last = 4L), false, 10_000))
    }
    @Test fun aPictureThatLoadsLateIsStillFollowed() {
        f.moves(at(900, last = 4L), false, 0); f.moves(at(1_000, last = 5L), false, 10_000)
        assertTrue(f.moves(at(1_500, last = 5L), false, 10_400))
    }
    @Test fun sendingGoesBackDown() { f.back(); f.toEnd(); assertTrue(f.moves(at(1), true, 0)) }
}
