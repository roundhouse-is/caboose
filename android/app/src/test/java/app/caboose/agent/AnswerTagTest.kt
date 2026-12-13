package app.caboose.agent

import app.caboose.data.Message
import app.caboose.data.Settings
import app.caboose.data.one
import app.caboose.net.RhModel
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class AnswerTagTest {
    private var n = 0L
    private fun m(role: String, text: String = "x", kind: String = "text", ref: String? = null) =
        Message(id = ++n, conversationId = "c", role = role, content = text, createdAt = 0, kind = kind, mediaPath = ref)
    private fun model(id: String, vision: Boolean = false, pool: Boolean = true, modality: String = "text") = RhModel(id, modality, id, pool, vision = vision, pool = pool)
    @After fun reset() { Catalog.models = emptyList() }

    /** Older versions added answers under the name Think harder. */
    @Test fun tagsTellAnAddedAnswerFromAnOrdinaryOne() {
        assertEquals("opus", AnswerTag.added("think:opus")); assertNull(AnswerTag.added(AnswerTag.by("opus"))); assertNull(AnswerTag.server("think:opus"))
        val ref = AnswerTag.also("a|b:c", "s1"); assertEquals("a|b:c" to "s1", AnswerTag.added(ref) to AnswerTag.server(ref)); assertEquals("a|b:c", AnswerTag.model(ref))
        assertEquals("opus", AnswerTag.model(AnswerTag.by("opus"))); assertNull(AnswerTag.model("/p/a.jpg")); assertNull(AnswerTag.model(null))
    }
    @Test fun theModelOfASecondOpinionIsUsedAsAsked() = assertEquals("opus", Router.pick(Action.Second, one(chatModel = "auto"), "opus").model)

    @Test fun theNextTurnStillExtendsThePrefixTheChatHadBefore() {
        // What was sent for the first answer and for the second is the same, and the next turn extends it.
        val sent = listOf(m("user", "q0"), m("assistant", "a0"), m("user", "q"))
        val after = sent + m("assistant", "a") + m("assistant", "better", ref = "think:opus") + m("user", "next")
        val a = replayMessages(sent, true) { null }; val b = replayMessages(after, true) { null }
        assertEquals(a, b.take(a.size)); assertEquals(setOf("role", "content"), b[3].keys)
        assertTrue(b[3]["content"]!!.jsonPrimitive.content.startsWith("a\n\n["))
        val later = replayMessages(after + m("assistant", "n") + m("user", "z"), true) { null }
        assertEquals(b, later.take(b.size))
    }
    @Test fun twoAnswersAreOneMessageBecauseSomeTemplatesRefuseTwoInARow() {
        fun roles(vararg l: Message) = replayMessages(l.toList(), true) { null }.map { it["role"]!!.jsonPrimitive.content }
        val also = AnswerTag.also("gemma", "s")
        assertEquals(listOf("user", "assistant", "user"), roles(m("user"), m("assistant"), m("assistant", ref = also), m("assistant", ref = "think:opus"), m("user")))
        // The first one failed, so the other is simply the answer.
        val only = replayMessages(listOf(m("user", "q"), m("assistant", "b", ref = also)), true) { null }
        assertEquals("b", only[1]["content"]!!.jsonPrimitive.content)
        // After a picture that the other model drew, the words follow the result of the draw call.
        assertEquals(listOf("user", "assistant", "assistant", "tool", "assistant"), roles(m("user"), m("assistant"), m("assistant", kind = "image"), m("assistant", ref = also)))
    }
    @Test fun anAnswerNamesItsModel() {
        assertEquals("Written by qwen. Caboose asked your server for auto, and the server chose this model.", AnswerTag.about("by:auto", "qwen")); listOf("by:qwen", "by:org/qwen", "by:openrouter/auto", null).forEach { assertEquals("Written by qwen.", AnswerTag.about(it, "qwen")) }
    }

    @Test fun onlyAnotherModelIsNamedUnderAnAnswer() {
        fun l(vararg ids: String) = ids.map { model(it, pool = false) }
        val list = l("qwen", "gemma") + model("auto") + RhModel("small", "text", "small", true)
        fun shown(ref: String?, served: String) = AnswerTag.unusual(ref, served, list)
        assertFalse(shown(AnswerTag.by("qwen", "qwen"), "qwen")); assertFalse("a tier always has another name", shown("by:auto", "gemma")); assertFalse(shown("by:small", "gemma"))
        assertFalse("a path to a file is no other model", shown("by:qwen", "/models/qwen-q4.gguf")); assertFalse(shown(null, "gemma")); assertFalse("no list yet", AnswerTag.unusual("by:qwen", "gemma", emptyList()))
        assertTrue("the server stepped in with another", shown("by:qwen", "gemma"))
        assertTrue("a photo went to the model for photos", shown(AnswerTag.by("vision", "qwen"), "vision")); assertEquals("vision", AnswerTag.model(AnswerTag.by("vision", "qwen"))); assertNull(AnswerTag.added(AnswerTag.by("vision", "qwen")))
        // The heading above an added answer names it already.
        assertFalse(shown("think:opus", "opus")); assertTrue(shown("think:opus", "gemma")); assertFalse(shown(AnswerTag.also("org/gemma", "b"), "gemma"))
    }
}
