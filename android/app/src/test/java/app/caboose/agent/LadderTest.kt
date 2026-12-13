package app.caboose.agent

import app.caboose.data.Message
import app.caboose.data.Settings
import app.caboose.data.one
import app.caboose.net.RhModel
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class LadderTest {
    private var n = 0L
    private fun m(role: String, text: String = "x", kind: String = "text", ref: String? = null) =
        Message(id = ++n, conversationId = "c", role = role, content = text, createdAt = 0, kind = kind, mediaPath = ref)
    private fun model(id: String, vision: Boolean = false, pool: Boolean = true, modality: String = "text") = RhModel(id, modality, id, pool, vision = vision, pool = pool)
    @After fun reset() { Catalog.models = emptyList() }

    @Test fun oneStepAtATimeOverWhatTheServerLists() {
        assertEquals("sonnet", Ladder.next("auto", Ladder.RUNGS))
        assertEquals("opus", Ladder.next("auto", listOf("auto", "opus")))
        assertNull(Ladder.next("opus", Ladder.RUNGS))
        assertNull(Ladder.next("auto", listOf("fast", "auto")))
    }
    @Test fun aModelOffTheLadderHasNoStep() = assertNull(Ladder.next("some-model-9b", Ladder.RUNGS))
    @Test fun aRungThatCannotSeeIsSkippedForAPhoto() {
        Catalog.models = listOf(model("sonnet", pool = false), model("opus", vision = true, pool = false))
        assertEquals("sonnet", Ladder.next("auto", Ladder.RUNGS))
        assertEquals("opus", Ladder.next("auto", Ladder.RUNGS, photo = true))
    }

    @Test fun theOfferStartsAtTheRungThatAnswered() {
        val h = listOf(m("user"), m("assistant", ref = AnswerTag.by("fast")))
        assertEquals("auto", Ladder.offer(h, "opus", Ladder.RUNGS)?.to)
        // An answer from before tags existed goes by the chat's model.
        assertEquals("sonnet", Ladder.offer(listOf(m("user"), m("assistant")), "auto", Ladder.RUNGS)?.to)
    }
    @Test fun anAddedAnswerCanBeSteppedUpAgainUntilTheTop() {
        val h = listOf(m("user"), m("assistant", ref = AnswerTag.by("auto")), m("assistant", ref = AnswerTag.think("sonnet")))
        val o = Ladder.offer(h, "auto", Ladder.RUNGS)!!
        assertEquals("sonnet" to "opus", o.from to o.to); assertEquals(h.last().id, o.answer.id)
        assertNull(Ladder.offer(h + m("assistant", ref = AnswerTag.think("opus")), "auto", Ladder.RUNGS))
    }
    @Test fun nothingToStepUpFrom() {
        assertNull(Ladder.offer(emptyList(), "auto", Ladder.RUNGS))
        assertNull(Ladder.offer(listOf(m("user"), m("assistant", kind = "error")), "auto", Ladder.RUNGS))
        assertNull(Ladder.offer(listOf(m("user"), m("assistant", kind = "image")), "auto", Ladder.RUNGS))
        assertNull(Ladder.offer(listOf(m("user", kind = "audio"), m("assistant")), "auto", Ladder.RUNGS))
        assertNull(Ladder.offer(listOf(m("user"), m("system", kind = ResearchJob.KIND), m("assistant")), "auto", Ladder.RUNGS))
    }

    @Test fun tagsTellAnAddedAnswerFromAnOrdinaryOne() {
        assertEquals("opus", AnswerTag.added(AnswerTag.think("opus"))); assertNull(AnswerTag.added(AnswerTag.by("opus"))); assertNull(AnswerTag.server(AnswerTag.think("opus")))
        val ref = AnswerTag.also("a|b:c", "s1"); assertEquals("a|b:c" to "s1", AnswerTag.added(ref) to AnswerTag.server(ref)); assertEquals("a|b:c", AnswerTag.model(ref))
        assertEquals("opus", AnswerTag.model(AnswerTag.by("opus"))); assertNull(AnswerTag.model("/p/a.jpg")); assertNull(AnswerTag.model(null))
    }
    @Test fun theHintIsRelativeAndHedged() {
        assertEquals("opus is a bigger model than auto. It usually costs more and takes longer. It reads this chat again, about 24 pages.", Ladder.hint("auto", "opus", 12_000))
        assertEquals("a short chat is not worth a word", "opus is a bigger model than auto. It usually costs more and takes longer.", Ladder.hint("auto", "opus", 300))
    }

    @Test fun capsListOnlyTheRungsTheServerHas() {
        assertEquals(Ladder.RUNGS, Caps.of(emptyList(), Settings()).ladder)
        assertEquals(listOf("auto", "opus"), Caps.of(listOf(model("opus"), model("auto"), model("sonnet", modality = "speech")), Settings()).ladder)
    }
    @Test fun theStrongerModelIsUsedAsAsked() = assertEquals("opus", Router.pick(Action.Harder, one(chatModel = "auto"), "opus").model)

    @Test fun theNextTurnStillExtendsThePrefixTheChatHadBefore() {
        // What was sent for the first answer and for the second is the same, and the next turn extends it.
        val sent = listOf(m("user", "q0"), m("assistant", "a0"), m("user", "q"))
        val after = sent + m("assistant", "a") + m("assistant", "better", ref = AnswerTag.think("opus")) + m("user", "next")
        val a = replayMessages(sent, true) { null }; val b = replayMessages(after, true) { null }
        assertEquals(a, b.take(a.size)); assertEquals(setOf("role", "content"), b[3].keys)
        assertTrue(b[3]["content"]!!.jsonPrimitive.content.startsWith("a\n\n["))
        val later = replayMessages(after + m("assistant", "n") + m("user", "z"), true) { null }
        assertEquals(b, later.take(b.size))
    }
    @Test fun twoAnswersAreOneMessageBecauseSomeTemplatesRefuseTwoInARow() {
        fun roles(vararg l: Message) = replayMessages(l.toList(), true) { null }.map { it["role"]!!.jsonPrimitive.content }
        val also = AnswerTag.also("gemma", "s")
        assertEquals(listOf("user", "assistant", "user"), roles(m("user"), m("assistant"), m("assistant", ref = also), m("assistant", ref = AnswerTag.think("opus")), m("user")))
        // The first one failed, so the other is simply the answer.
        val only = replayMessages(listOf(m("user", "q"), m("assistant", "b", ref = also)), true) { null }
        assertEquals("b", only[1]["content"]!!.jsonPrimitive.content)
        // After a picture that the other model drew, the words follow the result of the draw call.
        assertEquals(listOf("user", "assistant", "assistant", "tool", "assistant"), roles(m("user"), m("assistant"), m("assistant", kind = "image"), m("assistant", ref = also)))
    }
    @Test fun anAnswerFromAnotherServerIsNoStepOfThisOne() {
        Catalog.chat.value = "here"
        try {
            assertNull(Ladder.offer(listOf(m("user"), m("assistant", ref = AnswerTag.also("auto", "home"))), "auto", Ladder.RUNGS))
            assertEquals("sonnet", Ladder.offer(listOf(m("user"), m("assistant", ref = AnswerTag.also("auto", "here"))), "fast", Ladder.RUNGS)?.to)
        } finally { Catalog.chat.value = app.caboose.data.ModelServer.FIRST }
    }

    @Test fun anAnswerNamesItsModel() {
        assertEquals("Written by qwen. Caboose asked your server for auto, and the server chose this model.", AnswerTag.about("by:auto", "qwen")); assertNull(AnswerTag.about("by:qwen", "qwen")); assertNull(AnswerTag.about("by:org/qwen", "qwen")); assertNull(AnswerTag.about(null, "qwen"))
    }
}
