package app.caboose.agent

import org.junit.Assert.*
import org.junit.Test

class FaultTest {
    @Test fun aRowAfterPartOfAnAnswerSaysCutOff() {
        assertEquals("Cut off", Fault.title(Fault.row("c", java.io.IOException("lost"), partial = true)))
        assertEquals("Did not run", Fault.title(Fault.row("c", java.io.IOException("lost"), partial = false)))
    }
    @Test fun theRowIsNeverSentToTheModel() = assertFalse(replayable(Fault.row("c", "lost", partial = true)))
    @Test fun onlyAnEarlyFinishIsACut() {
        assertNull(Fault.cut("stop")); assertNull(Fault.cut(null)); assertNull(Fault.cut("tool_calls"))
        assertTrue(Fault.cut("length")!!.contains("length limit"))
    }
    @Test fun anEmptyAnswerSaysWhy() {
        assertEquals("The model sent an empty answer.", Fault.empty("stop")); assertTrue(Fault.empty("length").contains("before it wrote"))
    }
}
