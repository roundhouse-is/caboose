package app.caboose.agent

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class PyOfferTest {
    private fun code(language: String? = null) = buildJsonObject { put("code", "1"); language?.let { put("language", it) } }
    private fun needed(chat: String = "c", tool: String = "code_run", language: String? = "python", attended: Boolean = true, installed: Boolean = false) =
        PyOffer.needed(tool, code(language), chat, attended) { installed }

    @Test fun onlyPythonThatIsMissingIsOffered() {
        assertTrue(needed()); assertTrue(needed(language = "py"))
        assertFalse(needed(installed = true)); assertFalse(needed(language = null)); assertFalse(needed(language = "js")); assertFalse(needed(language = "ruby")); assertFalse(needed(tool = "web_search"))
        assertFalse("nobody is there to ask", needed(attended = false))
    }

    @Test fun aNoHoldsForThatChatUntilThePersonAsksAgain() {
        assertTrue("js instead" in PyOffer.refused("a", Answer.No))
        assertFalse(needed("a")); assertTrue(needed("b"))
        PyOffer.again("a"); assertTrue(needed("a"))
    }

    @Test fun noAnswerIsNotANo() { assertEquals(Answer.Late.told, PyOffer.refused("d", Answer.Late)); assertTrue(needed("d")) }

    @Test fun theQuestionSaysWhatItCosts() = listOf("6.4 MB", "13.5 MB", "Settings").forEach { assertTrue(it, it in PyOffer.ASK) }
}
