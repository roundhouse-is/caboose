package app.caboose.turns

import app.caboose.agent.AgentEvent
import app.caboose.agent.AnswerTag
import app.caboose.agent.Fault
import app.caboose.agent.ToolStep
import app.caboose.data.Message
import app.caboose.data.SavedSteps
import app.caboose.net.CostMeter
import app.caboose.ui.LiveTurn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class JournalTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `a killed process leaves its words to the next one, once`() = runTest {
        val old = Journal(tmp.root, "one"); val live = MutableStateFlow<LiveTurn?>(null)
        val j = backgroundScope.launch { old.follow("chat-1", live) }
        runCurrent(); live.value = LiveTurn("The first half"); advanceTimeBy(Journal.EVERY_MS + 1); runCurrent(); j.cancel()
        assertTrue(old.left().isEmpty())
        val next = Journal(tmp.root, "two")
        assertEquals(listOf(OpenAnswer("chat-1", "The first half")), next.left())
        assertTrue(next.left().isEmpty())
    }

    @Test fun `thinking that was taken back is not in an answer that is then cut off`() = runTest {
        val live = MutableStateFlow<LiveTurn?>(null); val words = Words(live); val old = Journal(tmp.root, "one")
        val j = backgroundScope.launch { old.follow("a", live, "think:opus") }
        fun kept() = tmp.root.resolve("a.one").readText()
        // One round that stands, and one that turns out to be thinking.
        words.add(AgentEvent.Text("Let me look. ")); words.add(AgentEvent.Text("The user wants Oslo.")); advanceTimeBy(Journal.EVERY_MS + 1); runCurrent()
        assertTrue("The user wants" in kept())
        // Gone from the file at once: the process may be killed before the next second.
        words.take(AgentEvent.Unsay("The user wants Oslo.".length)); runCurrent()
        assertFalse("The user wants" in kept())
        words.add(AgentEvent.Text("Oslo is ")); advanceTimeBy(Journal.EVERY_MS + 1); runCurrent(); j.cancel()
        val r = Journal.rows(Journal(tmp.root, "two").left().single(), 5, first = true)
        assertEquals("Let me look. Oslo is", r[0].content); assertEquals("Cut off", Fault.title(r[1]))
        assertEquals("Let me look. Oslo is ", words.toString())
    }

    @Test fun `what an answer cost is kept once, with its words and in its own chat`() = runTest {
        val old = Journal(tmp.root, "one"); val book = TurnBook(backgroundScope) {}
        fun price(v: Double) = kotlinx.serialization.json.buildJsonObject { put("cost", kotlinx.serialization.json.JsonPrimitive(v)) }
        // Two chats answer at once. The process is killed while both are at work.
        for ((chat, cost) in listOf("a" to 0.02, "b" to 0.5)) book.start(Turn(chat = chat)) {
            val meter = CostMeter(); val live = MutableStateFlow<LiveTurn?>(LiveTurn("Half"))
            launch { old.follow(chat, live, cost = { meter.total }) }
            withContext(meter) { repeat(2) { kotlin.coroutines.coroutineContext[CostMeter]!!.add(price(cost)); delay(Journal.EVERY_MS) } }
            awaitCancellation()
        }
        advanceTimeBy(3 * Journal.EVERY_MS); runCurrent(); book.running.value.forEach { it.job?.cancel() }
        val rows = Journal(tmp.root, "two").left().flatMap { Journal.rows(it, 5) }
        assertEquals(mapOf("a" to listOf(0.04), "b" to listOf(1.0)), rows.groupBy { it.conversationId }.mapValues { (_, l) -> l.mapNotNull { it.cost } })
        assertNull("no price came, so none is claimed", Journal.rows(OpenAnswer("a", "x"), 5)[0].cost)
    }

    @Test fun `an answer of which only thinking came did not begin`() {
        val live = MutableStateFlow<LiveTurn?>(LiveTurn()); val words = Words(live)
        words.add(AgentEvent.Text("Hm.")); words.take(AgentEvent.Unsay(3))
        assertTrue(words.isEmpty); assertEquals(Journal.WHY_EMPTY, Journal.rows(OpenAnswer("a", live.value!!.text), 5).single().content)
    }

    @Test fun `an answer that ended leaves nothing`() = runTest {
        val old = Journal(tmp.root, "one")
        val j = backgroundScope.launch { old.follow("a", MutableStateFlow(LiveTurn("x"))) }
        runCurrent(); j.cancel(); old.done("a")
        assertTrue(Journal(tmp.root, "two").left().isEmpty())
    }

    @Test fun `a file that was not finished is dropped`() {
        tmp.root.resolve("a.one").writeText("{\"chat\":\"a\",\"te"); tmp.root.resolve("b.one.new").writeText("{}")
        assertTrue(Journal(tmp.root, "two").left().isEmpty())
        assertEquals(0, tmp.root.list()!!.size)
    }

    @Test fun `what came is kept above a card that says it was cut`() {
        val r = Journal.rows(OpenAnswer("a", " Half ", listOf(ToolStep("1", "web.search", status = "running"), ToolStep("2", "alarm.set", status = "waiting"))), 5)
        assertEquals("Half", r[0].content)
        // Neither step may look as if it had been done.
        assertTrue(r[0].toolJson!!.contains("failed")); assertTrue(r[0].toolJson!!.contains("denied")); assertFalse(r[0].toolJson!!.contains("running"))
        assertEquals("Cut off", Fault.title(r[1]))
    }

    @Test fun `an answer that had not begun says only that`() {
        val r = Journal.rows(OpenAnswer("a"), 5)
        assertEquals(1, r.size); assertEquals("Did not run", Fault.title(r[0])); assertEquals(Journal.WHY_EMPTY, r[0].content)
    }

    @Test fun `a second answer that was cut keeps its mark, and its card knows whom to ask`() = runTest {
        val tag = AnswerTag.also("phi", "home"); val old = Journal(tmp.root, "one")
        val j = backgroundScope.launch { old.follow("a", MutableStateFlow(LiveTurn("Half")), tag) }
        runCurrent(); j.cancel()
        val r = Journal.rows(Journal(tmp.root, "two").left().single(), 5, first = true)
        assertEquals("phi" to "home", AnswerTag.added(r[0].mediaPath) to AnswerTag.server(r[0].mediaPath))
        assertEquals("Cut off", Fault.title(r[1])); assertEquals(tag, Fault.asked(r[1]))
        assertEquals("${Journal.WHY} Your first answer stands.", r[1].content)
        // The next message goes to the usual model, which did not write that half.
        assertFalse(Fault.canGoOn(listOf(Message(id = 1, conversationId = "a", role = "user", content = "q", createdAt = 1), r[0].copy(id = 2), r[1].copy(id = 3)), r[1].copy(id = 3)))
    }

    @Test fun `a second answer that had not begun is named`() {
        val r = Journal.rows(OpenAnswer("a", tag = "think:opus"), 5, first = true).single()
        assertEquals("Did not run", Fault.title(r)); assertEquals("opus did not answer. ${Journal.WHY_EMPTY} Your first answer stands.", r.content)
        assertEquals("opus", AnswerTag.added(Fault.asked(r))); assertNull(AnswerTag.server(Fault.asked(r)))
    }

    @Test fun `a file from before marks existed is still read`() {
        tmp.root.resolve("a.one").writeText("{\"chat\":\"a\",\"text\":\"Half\"}")
        assertNull(Journal.rows(Journal(tmp.root, "two").left().single(), 5)[0].mediaPath)
    }

    @Test fun `going on is offered for words that were cut, not for a fault or a filter`() {
        fun m(id: Long, role: String, text: String) = Message(id = id, conversationId = "a", role = role, content = text, createdAt = id)
        fun card(why: String, partial: Boolean) = Fault.row("a", why, partial).copy(id = 3)
        val half = listOf(m(1, "user", "q"), m(2, "assistant", "half"))
        fun offered(l: List<Message>, c: Message) = Fault.canGoOn(l + c, c)
        assertTrue(offered(half, card("The connection was lost.", true)))
        assertFalse(offered(half.take(1), card("No answer.", false)))
        assertFalse(offered(half, card(Fault.cut("content_filter")!!, true)))
        assertFalse(offered(listOf(half[0], m(2, "assistant", "")), card("The connection was lost.", true)))
        // Asked anew, a mail that may have gone out would go out again.
        val cut = m(2, "assistant", "").copy(toolJson = SavedSteps.encode(listOf(ToolStep("1", "email.send", status = "unsure"))))
        val c = card("The connection was lost.", true)
        assertTrue(offered(listOf(half[0], cut), c))
        assertTrue("only that", Fault.onlyGoOn(listOf(half[0], cut, c), c)); assertFalse(Fault.onlyGoOn(half + c, c))
    }
    @Test fun aKilledAnswerKeepsWhatItsToolsSaid() = runTest {
        val log = app.caboose.data.TurnLog(7, "a", " [t]", "{}"); val live = MutableStateFlow<LiveTurn?>(LiveTurn("Half", kept = log))
        val j = backgroundScope.launch { Journal(tmp.root, "one").follow("a", live) }; runCurrent(); j.cancel()
        assertEquals(log, Journal(tmp.root, "two").left().single().kept)
    }
}
