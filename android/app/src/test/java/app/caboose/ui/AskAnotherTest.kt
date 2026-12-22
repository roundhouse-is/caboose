package app.caboose.ui

import app.caboose.agent.AnswerTag
import app.caboose.agent.Fault
import app.caboose.agent.ImageChange
import app.caboose.agent.ListState
import app.caboose.agent.ResearchJob
import app.caboose.agent.SavedList
import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.net.RhModel
import app.caboose.net.RhException
import app.caboose.net.SameSign
import app.caboose.net.ServiceFault
import kotlinx.coroutines.runBlocking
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
        val mixed = listOf(AskAnother.Choice("a", "cold", idle = true)) + all + AskAnother.Choice("a", "auto", pool = true)
        assertEquals(listOf("a1", "b1", "a2", "b2", "a3"), AskAnother.short(mixed, JobPick()).map { it.model })
        assertEquals(6, AskAnother.short(all.take(6), JobPick()).size); assertEquals("a3", AskAnother.short(all.take(6), JobPick("a", "a3")).first().model)
        assertEquals(listOf("b2"), AskAnother.find(all, " B 2 ").map { it.model }); assertEquals(all, AskAnother.find(all, ""))
    }
    @Test fun theLineUnderANameSaysOnlyWhatIsKnown() {
        assertEquals("", AskAnother.about(AskAnother.Choice("a", "x"), JobPick()))
        assertEquals("Reads photos, not loaded yet", AskAnother.about(AskAnother.Choice("a", "x", can = listOf("reads photos"), idle = true), JobPick()))
        assertEquals("home, uses tools, asked last time", AskAnother.about(AskAnother.Choice("a", "x", "home", listOf("uses tools")), JobPick("a", "x")))
    }

    // ---- a model for second opinions ----
    private val two = settings("a", "b")
    private val set = two.choose(ModelJob.Second, "phi", "b")
    private val answered = listOf(m("user"), m("assistant", ref = AnswerTag.by("auto")).copy(model = "qwen"))
    private val o = AskAnother.offer(answered, chat)!!
    private fun names(vararg l: RhModel) = SavedList(l.toList())

    @Test fun withoutAChoiceTheListOpens() { assertEquals(AskAnother.Tap(), AskAnother.tap(two, emptyMap(), o)); assertNull(two.second) }
    @Test fun theChosenModelIsAskedAtOnceOnItsOwnServer() {
        val t = AskAnother.tap(set, mapOf("b" to names(model("phi"))), o)
        assertEquals(JobPick("b", "phi"), t.ask!!.pick); assertEquals("phi on b", AskAnother.who(set, t.ask)); assertEquals("chats go there anyway", "phi", AskAnother.who(set.choose(ModelJob.Chat, "auto", "b"), t.ask)); assertEquals("", t.why)
        assertEquals("nothing is hidden before the list is there", "phi", AskAnother.tap(set, emptyMap(), o).ask?.model)
        assertEquals("phi", AskAnother.who(settings("a"), AskAnother.tap(settings("a").choose(ModelJob.Second, "phi"), emptyMap(), o).ask!!))
    }
    @Test fun theListSaysWhyTheChosenModelIsNotAsked() {
        fun why(s: Settings, offer: AskAnother.Offer = o, lists: Map<String, SavedList> = emptyMap(), away: Set<String> = emptySet()) = AskAnother.tap(s, lists, offer, away).let { assertNull(it.ask); it.why }
        assertEquals("auto was asked this already.", why(two.choose(ModelJob.Second, "auto", "a")))
        assertEquals("the pool gave it to this one", "qwen was asked this already.", why(two.choose(ModelJob.Second, "qwen", "a")))
        assertEquals("phi was asked this already.", why(set, AskAnother.offer(answered + m("assistant", ref = AnswerTag.also("phi", "b")), chat)!!))
        assertEquals("phi was asked this already.", why(set, AskAnother.offer(answered + AskAnother.card("c", AnswerTag.also("phi", "b"), null, false, true), chat)!!))
        assertEquals("b does not list phi any more.", why(set, lists = mapOf("b" to names(model("gemma")))))
        assertEquals("phi cannot read photos.", why(set, o.copy(photo = true), mapOf("b" to names(model("phi", vision = false)))))
        assertEquals("b is not answering.", why(set, away = setOf("b")))
        assertEquals("b needs its key.", why(set.put(set.server("b")!!.copy(needsKey = true))))
    }
    @Test fun aNameThatStandsForClaudeIsNotShownAsAModel() {
        val claude = listOf("haiku", "sonnet", "opus").map { RhModel(it, "text", it, alias = true, pool = true) }
        val l = mapOf("a" to names(*(claude + RhModel("fast", "text", "fast", alias = true, pool = true) + model("go/claude-opus-5-5")).toTypedArray()))
        assertEquals(listOf("fast", "go/claude-opus-5-5"), AskAnother.choices(settings("a"), l, o).map { it.model })
        assertEquals("one that really has that name", listOf("opus"), AskAnother.choices(settings("a"), mapOf("a" to names(model("opus"))), o).map { it.model })
        assertTrue("sonnet" in ServerLogic.options(settings("a").main, l["a"], ModelJob.Chat))
    }
    @Test fun theSecondOpinionOfferComesFromTheLedger() {
        val a = m("assistant", ref = AnswerTag.also("phi", "b")); val later = m("assistant", ref = AnswerTag.also("gemma", "a"))
        assertEquals(JobPick("b", "phi"), AskAnother.habit(two, a)); assertEquals(JobPick("a", "gemma"), AskAnother.habit(two, later))
        assertNull(AskAnother.habit(set, a)); assertNull(AskAnother.habit(two, answered[1])); assertNull(AskAnother.habit(two, m("assistant", ref = "think:opus")))
    }
    @Test fun howMuchIsReadAgainIsSaidForALongChat() { assertEquals("It reads this chat again, about 24 pages.", AskAnother.reread(12_000)); assertEquals("", AskAnother.reread(300)) }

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

    @Test fun a_reason_of_a_service_is_said_whole() {
        val why = "Your OpenRouter account has no credit for this. You can add credit on the OpenRouter website."
        assertEquals("Asked phi. $why Your first answer stands.", AskAnother.refused("phi", "$why Your message is kept.", true))
        assertEquals("Asked phi. $why Your message is kept.", AskAnother.refused("phi", "$why Your message is kept.", false))
    }

    @Test fun aCutAnswerIsAskedForAgainInItsPlace() {
        val tag = AnswerTag.also("phi", "b"); val h = listOf(m("user"), m("assistant", ref = AnswerTag.by("auto")))
        fun card(partial: Boolean) = AskAnother.card("c", tag, "The connection was lost", partial, first = true).copy(id = ++n)
        val half = m("assistant", ref = tag); val note = m("system", kind = "ui"); val cut = card(true); val none = card(false)
        assertEquals("The connection was lost. Your first answer stands.", cut.content); assertEquals("phi did not answer. The connection was lost. Your first answer stands.", none.content)
        assertEquals(listOf(half, note, cut), AskAnother.stale(h + half + note + cut, cut, tag))
        assertEquals(listOf(none), AskAnother.stale(h + none, none, tag))
        // Another model takes the place of an answer that never came, and stands beside one that came in part.
        val other = AnswerTag.also("gemma", "b")
        assertEquals(listOf(none), AskAnother.stale(h + none, none, other)); assertTrue(AskAnother.stale(h + half + cut, cut, other).isEmpty())
        // An ordinary answer and its card are never taken away.
        assertTrue(AskAnother.stale(h, h[1], tag).isEmpty()); val plain = Fault.row("c", "Lost.", true).copy(id = ++n); assertTrue(AskAnother.stale(h + plain, plain, tag).isEmpty())
    }
    @Test fun onlyAWholeFirstAnswerIsSaidToStand() {
        val u = m("user"); val a = m("assistant"); val second = AskAnother.card("c", "think:opus", null, false, true)
        assertTrue(AskAnother.answered(listOf(u, a))); assertTrue(AskAnother.answered(listOf(u, a, second)))
        assertFalse(AskAnother.answered(listOf(a, u))); assertFalse(AskAnother.answered(listOf(u, a, Fault.row("c", "Lost.", true))))
    }
    @Test fun aFailedSecondAnswerCanBeFollowedByAnotherModel() {
        val h = listOf(m("user"), m("assistant", ref = AnswerTag.by("auto")), AskAnother.card("c", AnswerTag.also("phi", "b"), null, false, true).copy(id = ++n))
        val o = AskAnother.offer(h, chat)!!
        assertTrue(o.failed); assertEquals(setOf(chat), o.by); assertEquals("", AskAnother.next(h, "auto"))
    }

    private val limit = ServiceFault(ServiceFault.Why.Limit, "or1", "OpenRouter stops Caboose at $5.${ServiceFault.KEPT}", 402, "")
    private fun end(fault: Throwable?, some: Boolean, away: Boolean, cut: String? = null) = runBlocking { AskAnother.end("c", AnswerTag.also("phi", "or1"), fault, cut, some, failed = !some, first = true) { away } }

    @Test fun aRefusedSecondAnswerLeavesOneCardWithTheWordsAndTheServerThatWasAsked() {
        for (away in listOf(false, true)) {
            val c = end(limit, some = false, away = away)!!
            assertEquals("c", c.conversationId); assertEquals("Caboose reached its limit", Fault.title(c))
            assertEquals("Asked phi. OpenRouter stops Caboose at $5. Your first answer stands.", c.content)
            assertEquals(ServiceFault.Why.Limit to "or1", Fault.service(c))
            // Try again goes to the same model on the same server.
            assertEquals("phi" to "or1", AnswerTag.added(Fault.asked(c)) to AnswerTag.server(Fault.asked(c))); assertFalse(Fault.isCut(c))
        }
        val half = m("assistant", ref = AnswerTag.also("phi", "or1")); val c = end(limit, some = true, away = false)!!.copy(id = ++n)
        assertEquals("Caboose reached its limit", Fault.title(c)); assertEquals(ServiceFault.Why.Limit, Fault.service(c)?.first)
        val all = listOf(m("user"), m("assistant"), half, c)
        assertFalse(Fault.canGoOn(all, c)); assertEquals(listOf(half, c), AskAnother.stale(all, c, AnswerTag.also("phi", "or1")))
    }
    @Test fun aSameSignFaultOfAnAddedAnswerIsDidNotRunAndTryAgainStillTakesItsPart() {
        val tag = AnswerTag.also("phi", "b")
        val card = runBlocking { AskAnother.end("c", tag, SameSign(), null, some = true, failed = false, first = true) { false } }!!
        assertEquals("Did not run", Fault.title(card))
        assertFalse(Fault.isCut(card))
        assertEquals("The model on the server sent only the same sign, again and again. Try again, or pick another model. Your first answer stands.", card.content)
        val half = m("assistant", ref = tag).copy(id = ++n); val c = card.copy(id = ++n)
        val all = listOf(m("user"), m("assistant", ref = AnswerTag.by("auto")), half, c)
        assertEquals(listOf(half, c), AskAnother.stale(all, c, tag))
    }

    @Test fun anyOtherFailureIsACardOnlyForSomebodyWhoIsElsewhereOrForAPart() {
        val lost = RhException("The connection was lost.")
        assertNull(end(lost, some = false, away = false))
        val none = end(lost, some = false, away = true)!!; assertEquals("Did not run", Fault.title(none)); assertNull(Fault.service(none))
        val part = end(lost, some = true, away = false)!!; assertEquals("Cut off", Fault.title(part)); assertNull(Fault.service(part))
        assertEquals("Cut off", Fault.title(end(null, some = true, away = false, cut = Fault.cut("length"))!!)); assertNull(end(null, some = true, away = true))
        assertNull("an ordinary refusal is not about another answer", Fault.asked(Fault.row("c", limit, false)))
    }
}
