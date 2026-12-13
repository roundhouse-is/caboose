package app.caboose.agent

import app.caboose.data.Message
import app.caboose.data.Settings
import app.caboose.data.one
import app.caboose.net.RhModel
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
        assertEquals("opus", AnswerTag.thought(AnswerTag.think("opus"))); assertNull(AnswerTag.thought(AnswerTag.by("opus")))
        assertEquals("opus", AnswerTag.model(AnswerTag.by("opus"))); assertNull(AnswerTag.model("/p/a.jpg")); assertNull(AnswerTag.model(null))
    }
    @Test fun theHintIsRelativeAndHedged() {
        assertEquals("opus is a bigger model than auto. It usually costs more and takes longer. Re-reads about 12k tokens.", Ladder.hint("auto", "opus", 12_000))
        assertTrue(Ladder.hint("auto", "opus", 300).contains("under 1k"))
    }

    @Test fun capsListOnlyTheRungsTheServerHas() {
        assertEquals(Ladder.RUNGS, Caps.of(emptyList(), Settings()).ladder)
        assertEquals(listOf("auto", "opus"), Caps.of(listOf(model("opus"), model("auto"), model("sonnet", modality = "speech")), Settings()).ladder)
    }
    @Test fun theStrongerModelIsUsedAsAsked() = assertEquals("opus", Router.pick(Action.Harder, one(chatModel = "auto"), "opus").model)

    @Test fun theNextTurnStillExtendsThePrefixTheChatHadBefore() {
        val before = listOf(m("user", "q"), m("assistant", "a"))
        val after = before + m("assistant", "better", ref = AnswerTag.think("opus")) + m("user", "next")
        val a = replayMessages(before, true) { null }; val b = replayMessages(after, true) { null }
        assertEquals(a, b.take(a.size)); assertEquals(setOf("role", "content"), b[2].keys)
    }

    @Test fun anAnswerNamesItsModel() {
        assertEquals("qwen, asked for auto", AnswerTag.line("by:auto", "qwen")); assertEquals("qwen", AnswerTag.line("by:qwen", "qwen")); assertEquals("qwen", AnswerTag.line(null, "qwen"))
    }
}
