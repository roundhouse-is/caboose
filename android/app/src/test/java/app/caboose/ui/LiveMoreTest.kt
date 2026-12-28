package app.caboose.ui

import app.caboose.agent.ToolStep
import app.caboose.data.Message
import app.caboose.realtime.Meant
import app.caboose.realtime.RtWire
import kotlinx.coroutines.*
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test

/** Words after a pause while Live one at a time works on the first ones. Before, the microphone was shut then and they were lost. */
class LiveMoreTest {
    private var acted = false
    private var means = Meant.MORE
    private val ran = mutableListOf<Pair<String, Boolean>>()
    private val more = LiveMore({ _, _ -> means }) { acted }

    /** Runs [first]. The first turn ends when [until] does, each later one at once. */
    private fun talk(first: String = "Add lunch on Thursday.", until: CompletableDeferred<Unit> = CompletableDeferred(), meanwhile: suspend () -> Unit) = runBlocking {
        withTimeout(5_000) {
            val job = launch { more.run({ first }) { w, again -> ran += w to again; if (ran.size == 1) until.await() } }
            while (ran.isEmpty()) yield()
            more.began(); meanwhile()
            job.join()
        }
    }

    @Test fun `new words join those that are worked on, and the turn starts again once`() {
        talk { more.heard("No, Friday.") }
        assertEquals(listOf("Add lunch on Thursday." to false, "Add lunch on Thursday. No, Friday." to true), ran)
        assertNull(more.next()); assertFalse(more.talking.value)
    }

    @Test fun `words that come before the first ones are written down join them too`() = runBlocking {
        val written = CompletableDeferred<String>()
        val job = launch { more.run({ written.await() }) { w, again -> ran += w to again; if (ran.size == 1) awaitCancellation() } }
        yield(); more.began(); launch { more.heard("No, Friday.") }; repeat(20) { yield() }
        written.complete("Add lunch on Thursday."); withTimeout(5_000) { job.join() }
        assertEquals("Add lunch on Thursday. No, Friday.", ran.last().first)
    }

    @Test fun `words after a noise are an order of their own, whatever they mean`() = runBlocking {
        means = Meant.NOTHING; acted = true
        val written = CompletableDeferred<String>()
        val job = launch { more.run({ written.await() }) { _, _ -> fail("Nothing was asked.") } }
        yield(); more.began(); launch { more.heard("Add a run on Friday.") }; repeat(20) { yield() }
        written.complete(""); withTimeout(5_000) { job.join() }
        assertEquals("Add a run on Friday.", more.next())
    }

    @Test fun `words after the change was made are the next order`() {
        val end = CompletableDeferred<Unit>()
        talk(until = end) { acted = true; more.heard("And make it ten."); assertFalse(more.joins); end.complete(Unit) }
        assertEquals(1, ran.size); assertEquals("And make it ten.", more.next())
    }

    @Test fun `words begun before the answer sounded are the next order`() {
        val end = CompletableDeferred<Unit>()
        talk(until = end) { more.sounded.value = true; more.heard("And a run on Friday."); end.complete(Unit) }
        assertEquals(1, ran.size); assertEquals("And a run on Friday.", more.next())
    }

    @Test fun `words that are still said when the turn ends are waited for`() {
        val end = CompletableDeferred<Unit>()
        talk(until = end) { end.complete(Unit); repeat(20) { yield() }; more.heard("And a run on Friday.") }
        assertEquals("And a run on Friday.", more.next())
    }

    @Test fun `a remark and a noise change nothing`() {
        val end = CompletableDeferred<Unit>()
        talk(until = end) { more.heard(""); more.began(); assertTrue(more.talking.value); means = Meant.NOTHING; more.heard("Mm, nice."); end.complete(Unit) }
        assertEquals(1, ran.size); assertNull(more.next())
    }

    @Test fun `an order that is called off ends, and after the change that is answered`() {
        means = Meant.OFF
        talk { more.heard("Never mind.") }
        assertEquals(1, ran.size); assertNull(more.next())
        ran.clear(); acted = true; val end = CompletableDeferred<Unit>()
        talk(until = end) { more.heard("Never mind."); end.complete(Unit) }
        assertEquals("Never mind.", more.next())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun `an answer waits for one more sentence, and not for a television that never ends`() = runTest {
        launch { more.run({ "Add lunch on Thursday." }) { w, again -> ran += w to again; more.began(); more.sounds() } }
        // The recording ends there, and its words are judged before the answer sounds.
        launch { more.closed.first { it }; assertFalse(more.sounded.value); more.heard("The ferry leaves at ten.") }
        means = Meant.NOTHING
        more.sounded.first { it }
        assertEquals(RtWire.WAIT_MS, currentTime); assertEquals(1, ran.size)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun `an answer does not wait for ever for words that are never written down`() = runTest {
        launch { more.run({ "Add lunch on Thursday." }) { _, _ -> more.began(); more.sounds() } }
        more.sounded.first { it }
        assertEquals(RtWire.WAIT_MS + LiveMore.JUDGE_MS, currentTime)
        more.heard("And a run on Friday."); assertEquals("And a run on Friday.", more.next())
    }

    @Test fun `words begin the turn anew only so often, and later ones are kept`() = runBlocking {
        val job = launch { more.run({ "One." }) { w, again -> ran += w to again; if (!more.closed.value) awaitCancellation() } }
        withTimeout(5_000) {
            repeat(LiveMore.MOST) { n -> while (ran.size <= n) yield(); assertFalse(more.closed.value); more.began(); more.heard("More.") }
            job.join()
        }
        assertEquals(LiveMore.MOST + 1, ran.size); assertTrue(more.closed.value)
    }

    @Test fun `a change that runs counts as made, and reading does not`() {
        fun step(status: String, risk: String) = listOf(ToolStep(id = "1", name = "calendar.add", status = status, risk = risk, result = "Added 1 event to Test."))
        assertTrue(LiveMore.acts(step("running", "write"))); assertTrue(LiveMore.acts(step("done", "write")))
        assertFalse(LiveMore.acts(step("waiting", "write"))); assertFalse(LiveMore.acts(step("failed", "write")))
        assertFalse(LiveMore.acts(step("running", "read"))); assertFalse(LiveMore.acts(step("done", "read")))
    }

    /** Seen on the emulator: the answer to the first words was whole and in the chat when the next ones came, and stood there twice. */
    @Test fun `an answer that nobody heard goes when all the words are answered`() {
        fun row(id: Long, role: String, kind: String = "text") = Message(id, "c", role, "$id", 0, kind)
        val all = listOf(row(1, "user"), row(2, "assistant"), row(3, "user"), row(4, "assistant"), row(5, "system", "ui"), row(6, "system", "folder"))
        assertEquals(listOf(4L, 5L), LiveMore.stale(all, 3).map { it.id })
    }
}
