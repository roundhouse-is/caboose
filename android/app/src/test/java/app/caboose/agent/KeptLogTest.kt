package app.caboose.agent

import app.caboose.data.Message
import app.caboose.data.TurnLog
import app.caboose.data.TurnLogDao
import app.caboose.net.ToolCall
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class KeptLogTest {
    private class Store(var gone: Boolean = false) : TurnLogDao {
        val rows = sortedMapOf<Long, TurnLog>()
        override suspend fun of(id: String) = rows.values.filter { it.conversationId == id }
        override suspend fun put(l: TurnLog) { if (gone) throw IllegalStateException("FOREIGN KEY constraint failed"); rows[l.messageId] = l }
        override suspend fun drop(ids: List<Long>) { ids.forEach(rows::remove) }
        override suspend fun dropUpTo(id: String, upTo: Long) { rows.keys.removeAll { it <= upTo } }
        override fun end(id: String, before: Long) = kotlinx.coroutines.flow.flowOf<String?>(null)
        override fun size(id: String, upTo: Long) = flowOf(0)
    }
    private val b = Budget.forCtx(8_192)
    @Test fun aCleanedCallIsTheSameInEveryLaterTurn() = kotlinx.coroutines.runBlocking {
        val s = Store(); val l = log(s, 1)
        l.round("", listOf(ToolCall("a", "bank__login", """{"user":"robin","password":"abc def"}""")), listOf("""{"token":"x","secret":"y z"}""")); l.save()
        val sent = (2L..4L).map { n -> log(s, n).also { it.load(0) }.byId.getValue(1).rounds }
        assertEquals(1, sent.distinct().size); assertFalse("abc def" in sent[0] || "y z" in sent[0])
        assertNull("the clean-up leaves it alone", KeptTurn.tidy(sent[0]))
    }
    private fun log(s: Store, asked: Long, keeps: Boolean = true) = KeptLog(s, "c", asked, b, keeps)
    private fun call(id: String) = ToolCall(id, "web_fetch", "{}")

    @Test fun aRoundIsKeptWithTheCallsThatNeverRan() = runTest {
        val s = Store(); val l = log(s, 1); l.load(0); l.tail("\n\n[Now]")
        val calls = listOf(call("a"), call("b"))
        l.round("Looking. ", calls, listOf("A"))
        val cut = KeptTurn.decode(l.round("Looking. ", calls, listOf("A"))!!.rounds)!!
        assertEquals("every call has a result, or the next request is refused", listOf("A", KeptLog.NOT_RUN), cut.rounds.last().calls.map { it.result })
        l.save(); l.save()
        assertEquals("\n\n[Now]", s.rows.values.single().tail)
        assertTrue("the turn that just ended counts", l.size > 0 && l.byId.keys == setOf(1L))
    }
    /** A call that began and never came back may have been done, and a round that is whole stays when a card comes after it. */
    @Test fun aCallThatBeganIsNotOneThatNeverRan() = runTest {
        val s = Store(); val l = log(s, 1); val two = listOf(call("a"), call("b"))
        l.open("", two, "", aside = false, again = null); l.round("", two, listOf("A")); l.begun(1); l.keep()
        fun said() = KeptTurn.decode(s.rows[1]!!.rounds)!!.rounds.map { r -> r.calls.map { it.result } }
        assertEquals(listOf(listOf("A", CutStep.TOLD)), said())
        l.round("", two, listOf("A", "B")); l.round("", listOf(call("card")), listOf("shown")); l.save()
        assertEquals(listOf(listOf("A", "B"), listOf("shown")), said())
    }
    @Test fun twoResultsAreOneRoundAndANewRoundIsAnother() = runTest {
        val s = Store(); val l = log(s, 1); val two = listOf(call("a"), call("b"))
        l.round("", two, listOf("A")); l.round("", two, listOf("A", "B")); l.round("", listOf(call("c")), listOf("C")); l.save()
        assertEquals(listOf(listOf("A", "B"), listOf("C")), KeptTurn.decode(s.rows[1]!!.rounds)!!.rounds.map { r -> r.calls.map { it.result } })
    }
    @Test fun anAnswerThatIsAskedForAgainStartsWithoutTheOldResults() = runTest {
        val s = Store(); log(s, 1).apply { round("", listOf(call("a")), listOf("old")); save() }
        val again = log(s, 1); again.load(0)
        assertTrue(again.byId.isEmpty()); assertTrue(again.calls.isEmpty())
        again.round("", listOf(call("b")), listOf("new")); again.save()
        assertEquals(listOf("new"), KeptTurn.decode(s.rows.values.single().rounds)!!.rounds.flatMap { it.calls }.map { it.result })
    }
    @Test fun anAddedAnswerLeavesTheChatAsItWas() = runTest {
        val s = Store(); log(s, 1).apply { round("", listOf(call("a")), listOf("first")); save() }
        val before = s.rows.toMap(); val l = log(s, 1, keeps = false); l.load(0)
        assertNull(l.round("", listOf(call("b")), listOf("second"))); l.save(); l.cut(all = true); l.clear()
        assertEquals(before, s.rows.toMap())
    }
    @Test fun aRunWhoseMessageIsNotInTheThreadKeepsNothing() = runTest {
        val s = Store(); log(s, 0).apply { tail("x"); round("", listOf(call("a")), listOf("A")); save() }
        assertTrue(s.rows.isEmpty())
        val gone = Store(gone = true); log(gone, 1).apply { tail("x"); save() }     // the chat was deleted meanwhile
        assertTrue(gone.rows.isEmpty())
    }
    @Test fun theSummaryAndARefusalTakeTheResults() = runTest {
        val s = Store(); for (i in 1L..3L) log(s, i).apply { round("", listOf(call("a$i")), listOf("R$i")); save() }
        val l = log(s, 9); l.load(2); assertEquals(setOf("a3"), l.calls)
        assertTrue(l.clear()); assertFalse(l.clear()); assertEquals(setOf(1L, 2L), s.rows.keys)
    }
    @Test fun aStoppedTurnReplaysWhatItHad() = runTest {
        val s = Store(); val l = log(s, 1); l.tail(" [t]"); l.round("", listOf(call("a"), call("b")), listOf("A")); l.save()
        val u = Message(id = 1, conversationId = "c", role = "user", content = "q", createdAt = 0)
        val next = log(s, 2).also { it.load(0) }
        val out = replayMessages(listOf(u, u.copy(id = 2, content = "go on")), true, next.byId, true) { null }.toString()
        assertTrue(out, "q [t]" in out && "\"content\":\"A\"" in out && KeptTurn.CUT in out)
    }
    @Test fun reasoningComesBackWithEveryAnswerAndRound() = runTest {
        // DeepSeek refuses a request with tools when an earlier answer or call of the chat lacks its reasoning_content.
        fun refused(msgs: List<kotlinx.serialization.json.JsonObject>) = msgs.any { it["role"]?.toString() == "\"assistant\"" && it["reasoning_content"] == null }
        val s = Store(); log(s, 1).apply { tail(" [t]"); round("", listOf(call("a")), listOf("A"), thought = "Look it up."); answered("It says A."); save() }
        log(s, 2).apply { tail(" [t]"); answered("Plain."); save() }
        val u = Message(id = 1, conversationId = "c", role = "user", content = "q", createdAt = 0)
        val thread = listOf(u, u.copy(id = 10, role = "assistant", content = "A it is."), u.copy(id = 2, content = "and?"), u.copy(id = 11, role = "assistant", content = "Nothing more."), u.copy(id = 3, content = "ok"))
        val l = log(s, 3).also { it.load(0) }
        val out = replayMessages(thread, true, l.byId, true) { null }
        assertFalse(out.toString(), refused(out))
        assertEquals(listOf("Look it up.", "It says A.", "Plain."), out.mapNotNull { it["reasoning_content"]?.let { r -> (r as kotlinx.serialization.json.JsonPrimitive).content } })
        // The same bytes on every later turn.
        assertEquals(out, replayMessages(thread, true, log(s, 4).also { it.load(0) }.byId, true) { null })
    }
    @Test fun onlyAServerThatRefusedGetsTheWordsOnly() {
        assertFalse(PlainHistory.of("http://a", "m")); PlainHistory.mark("http://a", "m", 400)
        assertTrue(PlainHistory.of("http://a", "m")); assertFalse(PlainHistory.of("http://b", "m")); assertFalse(PlainHistory.of("http://a", "n"))
        PlainHistory.mark("http://c", "m", 500); assertFalse("one 500 can be a bad moment", PlainHistory.of("http://c", "m"))
        PlainHistory.mark("http://c", "m", 500); assertTrue(PlainHistory.of("http://c", "m"))
        assertFalse("a busy server says nothing about the history", PlainHistory.told(429))
    }
}
