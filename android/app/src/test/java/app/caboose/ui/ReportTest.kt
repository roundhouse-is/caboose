package app.caboose.ui

import app.caboose.data.Message
import org.junit.Assert.*
import org.junit.Test

class ReportTest {
    private fun m(role: String = "assistant", kind: String = "text", text: String = "bad words") = Message(conversationId = "c", role = role, content = text, createdAt = 0, kind = kind)

    @Test fun onlyWhatAModelMadeCanBeReported() {
        assertTrue(Report.offered(m())); assertTrue(Report.offered(m(kind = "image")))
        assertFalse(Report.offered(m(role = "user"))); assertFalse(Report.offered(m(kind = "error"))); assertFalse(Report.offered(m(text = " ")))
    }
    @Test fun theTextHoldsTheAnswerTheModelAndTheVersion() =
        assertEquals("Model: small-one\nApp: Caboose 1.2 (play)\n\nThe answer:\nbad words", Report.text("bad words", "small-one", 0, "1.2 (play)"))
    @Test fun anUnknownModelIsSaidAndALongAnswerIsCutInTheOpen() {
        val t = Report.text("x".repeat(Report.MAX + 5), null, 0, "1")
        assertTrue(t.startsWith("Model: not recorded\n")); assertTrue(t.endsWith("\n(The rest is left out.)")); assertTrue(t.length < Report.MAX + 200)
    }
}
