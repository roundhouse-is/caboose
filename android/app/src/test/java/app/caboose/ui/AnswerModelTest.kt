package app.caboose.ui

import app.caboose.agent.AnswerTag
import app.caboose.data.Message
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The name above a reply belongs to the answer that model wrote, never to a stopped answer, an added one or a fault. */
class AnswerModelTest {
    private fun message(model: String?, kind: String = "text", ref: String? = null) =
        Message(id = 1, conversationId = "c", role = "assistant", content = "x", createdAt = 0, kind = kind, mediaPath = ref, model = model)

    @Test fun onlyTheModelThatWroteAnAnswerIsNamedAboveIt() {
        assertNull("a stopped reply keeps no guessed name", answerModelName(message(null)))
        assertNull("blank name", answerModelName(message("  ")))
        assertEquals("qwen", answerModelName(message("qwen")))
        assertNull("an added answer is named by AnotherAnswer", answerModelName(message("qwen", ref = AnswerTag.also("gemma", "server"))))
        assertNull("a fault row has no model name", answerModelName(message("qwen", kind = "error")))
    }

    @Test fun aNameThatOnlyChoosesAModelIsNotShown() {
        assertNull(answerModelName(message("auto")))
        assertNull(answerModelName(message("openrouter/auto")))
        assertEquals("a model of that word is one", "autocoder", answerModelName(message("autocoder")))
    }
}
