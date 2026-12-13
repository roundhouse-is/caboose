package app.caboose.ui

import app.caboose.agent.AnswerTag
import app.caboose.agent.ImageChange
import app.caboose.agent.ListState
import app.caboose.agent.ResearchJob
import app.caboose.agent.SavedList
import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.net.RhModel
import org.junit.Assert.*
import org.junit.Test

class AskAnotherTest {
    private var n = 0L
    private fun m(role: String, text: String = "x", kind: String = "text", ref: String? = null) = Message(id = ++n, conversationId = "c", role = role, content = text, createdAt = 0, kind = kind, mediaPath = ref)
    private fun model(id: String, vision: Boolean? = null, tools: Boolean? = null, loaded: Boolean? = null, kind: String = "text") = RhModel(id, kind, id, false, tools = tools, vision = vision, loaded = loaded)
    private val chat = JobPick("a", "auto")
    private fun settings(vararg ids: String) = Settings(servers = ids.map { ModelServer(it, "http://$it", it, key = "k") })

    @Test fun onlyTheEndOfTheChatCanBeAskedAgain() {
        val h = listOf(m("user"), m("assistant", ref = AnswerTag.by("auto")))
        assertEquals(h[1].id, AskAnother.offer(h, chat)?.answer?.id); assertEquals(setOf(chat), AskAnother.offer(h, chat)?.by)
        assertNull(AskAnother.offer(emptyList(), chat)); assertNull(AskAnother.offer(listOf(m("assistant")), chat))
        assertNull(AskAnother.offer(listOf(m("user"), m("assistant", kind = "image")), chat))
        assertNull(AskAnother.offer(listOf(m("user", kind = "audio"), m("assistant")), chat))
        assertNull(AskAnother.offer(listOf(m("user"), m("system", kind = ResearchJob.KIND), m("assistant")), chat))
        assertNull(AskAnother.offer(listOf(m("user", ref = ImageChange.ref(1, null, false)), m("assistant", kind = "error")), chat))
    }
    @Test fun whoAnsweredIsNotAskedTwice() {
        val h = listOf(m("user"), m("assistant", ref = AnswerTag.by("auto")), m("assistant", ref = AnswerTag.also("gemma", "b")))
        val o = AskAnother.offer(h, chat)!!
        val lists = mapOf("a" to SavedList(listOf(model("auto"), model("gemma"), model("paint", kind = "image_generation"))), "b" to SavedList(listOf(model("gemma"), model("phi"))))
        assertEquals(listOf("a" to "gemma", "b" to "phi"), AskAnother.choices(settings("a", "b"), lists, o).map { it.server to it.model })
    }
    @Test fun aFaultCanBeAskedElsewhereToo() {
        val o = AskAnother.offer(listOf(m("user"), m("assistant", kind = "error")), chat)!!
        assertTrue(o.failed); assertEquals(setOf(chat), o.by)
    }
    @Test fun aPhotoGoesToModelsThatSeeOrMaySee() {
        val o = AskAnother.offer(listOf(m("user", kind = "image", ref = "/p.jpg"), m("assistant")), chat)!!
        val lists = mapOf("a" to SavedList(listOf(model("blind", vision = false, tools = false), model("sees", vision = true, tools = true), model("unsure"))))
        assertEquals(listOf("sees" to listOf("reads photos", "uses tools"), "unsure" to emptyList()), AskAnother.choices(settings("a"), lists, o).map { it.model to it.can })
        AskAnother.choices(settings("a"), lists, o.copy(photo = false)).let { assertEquals(3, it.size); assertEquals(listOf("no tools"), it[0].can) }
    }
    @Test fun theLineIsHiddenOnlyWhenThereIsNobodyElse() {
        val o = AskAnother.offer(listOf(m("user"), m("assistant", ref = AnswerTag.by("auto"))), chat)!!
        assertTrue(AskAnother.offered(settings("a"), emptyMap(), o))
        assertFalse(AskAnother.offered(settings("a"), mapOf("a" to SavedList(listOf(model("auto")))), o))
        assertTrue(AskAnother.offered(settings("a", "b"), mapOf("a" to SavedList(listOf(model("auto"))), "b" to SavedList(listOf(model("phi")), ListState.Names)), o))
        // A server that lost its key cannot be asked.
        val s = Settings(servers = listOf(ModelServer("a", "http://a", "a", key = "k"), ModelServer("b", "http://b", "b", needsKey = true)))
        assertFalse(AskAnother.offered(s, mapOf("a" to SavedList(listOf(model("auto")))), o))
    }
    @Test fun theShortListStartsWithTheLastPickAndHasEveryServer() {
        val all = (1..9).map { AskAnother.Choice("a", "a$it") } + AskAnother.Choice("b", "b1") + AskAnother.Choice("b", "b2")
        assertEquals(listOf("a7", "a1", "b1", "a2", "b2"), AskAnother.short(all, JobPick("a", "a7")).map { it.model })
        assertEquals(listOf("a1", "b1", "a2", "b2", "a3"), AskAnother.short(all, JobPick("gone", "x")).map { it.model })
        val mixed = listOf(AskAnother.Choice("a", "cold", idle = true)) + all + AskAnother.Choice("a", "opus", step = true)
        assertEquals(listOf("opus", "b1", "a1", "b2", "a2"), AskAnother.short(mixed, JobPick()).map { it.model })
        assertEquals(6, AskAnother.short(all.take(6), JobPick()).size); assertEquals("a3", AskAnother.short(all.take(6), JobPick("a", "a3")).first().model)
        assertEquals(listOf("b2"), AskAnother.find(all, " B 2 ").map { it.model }); assertEquals(all, AskAnother.find(all, ""))
    }
    @Test fun theLineUnderANameSaysOnlyWhatIsKnown() {
        assertEquals("", AskAnother.about(AskAnother.Choice("a", "x"), JobPick()))
        assertEquals("Reads photos, not loaded yet", AskAnother.about(AskAnother.Choice("a", "x", can = listOf("reads photos"), idle = true), JobPick()))
        assertEquals("home, uses tools, asked last time", AskAnother.about(AskAnother.Choice("a", "x", "home", listOf("uses tools")), JobPick("a", "x")))
    }
    @Test fun itSaysWhoAnswersNext() {
        val two = listOf(m("user"), m("assistant"), m("assistant", ref = AnswerTag.also("phi", "b")))
        assertEquals("Your next message goes to auto, as always. It reads both answers.", AskAnother.next(two, "auto"))
        assertEquals("Your next message goes to auto, as always.", AskAnother.next(listOf(m("user"), m("assistant", kind = "error"), two[2]), "auto"))
        assertEquals("", AskAnother.next(two.take(2), "auto")); assertEquals("", AskAnother.next(emptyList(), "auto"))
    }
    @Test fun aFailureSaysWhyAndWhatIsLeft() {
        assertEquals("phi did not answer. Cannot reach home. Your first answer stands.", AskAnother.failed("phi", "Cannot reach home.", true))
        assertEquals("phi did not answer. no room.", AskAnother.failed("phi", "no room", false)); assertEquals("phi did not answer.", AskAnother.failed("phi", " ", false))
    }
}
