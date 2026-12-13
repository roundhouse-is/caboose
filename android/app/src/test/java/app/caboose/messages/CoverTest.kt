package app.caboose.messages

import org.junit.Assert.*
import org.junit.Test

class CoverTest {
    /** When measured, the models left the reply empty for every message without an instruction until the prompt said this. */
    @Test fun aDraftIsAskedForWithoutAnInstruction() = assertTrue(Prompt.SYSTEM.contains("also when there is no instruction"))

    @Test fun onlyAClearAnswerCoversAMessage() {
        assertTrue(Cover.clear(0.77, 0.11)); assertFalse("another subject too", Cover.clear(0.74, 0.6)); assertFalse("off the subject", Cover.clear(0.3, 0.1))
        assertFalse(Cover.clear(null, 0.1)); assertFalse(Cover.clear(0.9, null))
    }
}
