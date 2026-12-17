package app.caboose.turns

import org.junit.Assert.*
import org.junit.Test

/** The reason comes before the system question, and it is asked once. */
class NoticeAskTest {
    @Test fun theReasonIsSaidBeforeAndroidAsks() {
        assertEquals("Caboose shows a notice then.", NoticeAsk.REMINDER)
        assertEquals("Caboose shows a notice then. Android asks once whether it may.", NoticeAsk.REMINDER_SYSTEM)
        assertEquals("Caboose tells you when the report is ready.", NoticeAsk.RESEARCH)
    }

    @Test fun onlyOnceAndOnlyWhenNeeded() {
        assertTrue(NoticeAsk.systemQuestion(sdk = 33, granted = false, asked = false))
        assertFalse(NoticeAsk.systemQuestion(sdk = 32, granted = false, asked = false))
        assertFalse(NoticeAsk.systemQuestion(sdk = 33, granted = true, asked = false))
        assertFalse("a question already asked is not put again", NoticeAsk.systemQuestion(sdk = 33, granted = false, asked = true))
    }
}
