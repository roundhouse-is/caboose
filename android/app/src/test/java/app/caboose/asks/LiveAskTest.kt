package app.caboose.asks

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The driver around [SpokenAsk]: what counts as the app's own sound, and what reaches a card. */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveAskTest {
    private class Card(override val id: String, var now: AskedCard?) : AskingCard {
        val did = mutableListOf<String>()
        override fun asked() = now
        override suspend fun change(words: String): AskedCard? = now!!.copy(version = now!!.version + 1, say = "Four o'clock. Shall I add it?").also { now = it }
        override fun allow(version: Int): Boolean { if (version != now?.version) return false; did += "yes $version"; now = null; return true }
        override fun deny() { did += "no"; now = null }
    }
    private fun card(id: String = "a") = Card(id, AskedCard(id, 0, "Dentist, three o'clock. Shall I add it?", "Shall I add it?", "the dentist"))

    private inner class Rig(scope: TestScope, val replies: ArrayDeque<Reply>) {
        var time = 0L; val said = mutableListOf<String>(); var plays = false
        var mouth: CompletableDeferred<Boolean>? = null; var answer: CompletableDeferred<Unit>? = null
        val asks = LiveAsk(scope.backgroundScope, { said += it; mouth?.await() ?: true }, { _, _, _ -> replies.removeFirst() }, { said += "aside: $it"; answer?.await() }, { plays }, { time })
        fun hears(words: String) { time += 1000; asks.began(); asks.heard(words, time) }
    }
    private fun rig(vararg r: Reply, test: Rig.() -> Unit) = runTest(UnconfinedTestDispatcher()) { Rig(this, ArrayDeque(r.toList())).test() }

    @Test fun `a yes after the question allows the card once`() = rig(Reply.YES) { val c = card(); asks.ask(c); hears("Yes."); assertEquals(listOf("yes 0"), c.did); assertEquals(false, asks.open.value) }

    @Test fun `a yes while the question is spoken allows nothing`() = rig(Reply.YES) {
        mouth = CompletableDeferred(); val c = card(); asks.ask(c); hears("Yes."); assertEquals(emptyList<String>(), c.did); assertEquals("Shall I add it?", said.last())
    }

    @Test fun `what the app reads aloud beside a card is no yes to it`() = rig(Reply.OTHER, Reply.NAMED) {
        val c = card(); asks.ask(c); answer = CompletableDeferred(); hears("Read me the newest mail."); hears("Yes, add it to the calendar.")
        assertEquals(emptyList<String>(), c.did)
    }

    @Test fun `any other sound of the app is no yes either`() = rig(Reply.NAMED) { val c = card(); asks.ask(c); plays = true; hears("Yes, add it."); assertEquals(emptyList<String>(), c.did) }

    @Test fun `words from before the sound ended are no yes`() = rig(Reply.NAMED) {
        val c = card(); asks.ask(c); time = 5000; asks.sounded(); asks.began(); asks.heard("Yes, add it.", 4000); assertEquals(emptyList<String>(), c.did)
    }

    @Test fun `a second voice holds the yes back until it is known what it said`() = rig(Reply.YES, Reply.NO) {
        val c = card(); asks.ask(c); time = 1000; asks.began(); asks.began(); asks.heard("Yes.", 1000); assertEquals(emptyList<String>(), c.did)
        asks.heard("No, wait.", 1500); assertEquals(listOf("no"), c.did)
    }

    @Test fun `after a change the yes is for the new card`() = rig(Reply.CHANGE, Reply.YES) {
        val c = card(); asks.ask(c); hears("Make it four."); assertEquals("Four o'clock. Shall I add it?", said.last()); hears("Yes."); assertEquals(listOf("yes 1"), c.did)
    }

    @Test fun `a card that changed under the yes is asked again and not allowed`() = rig(Reply.YES) {
        val c = card(); asks.ask(c); c.now = c.now!!.copy(version = 1, say = "Five o'clock. Shall I add it?"); hears("Yes.")
        assertEquals(emptyList<String>(), c.did); assertEquals("Five o'clock. Shall I add it?", said.last())
    }

    @Test fun `a yes across a lost connection allows nothing`() = rig(Reply.YES) {
        val c = card(); asks.ask(c); asks.lost(); hears("Yes."); assertEquals(emptyList<String>(), c.did); assertEquals(true, asks.open.value)
        asks.back(); assertEquals(2, said.size); hears("Yes."); assertEquals(listOf("yes 0"), c.did)
    }

    /** Whoever spoke as the session went away is never written down any more: that voice held every later yes back. */
    @Test fun `words that never come after a lost connection hold no yes back`() = rig(Reply.YES) {
        val c = card(); asks.ask(c); time = 1000; asks.began(); time = 2000; asks.lost(); asks.back(); hears("Yes."); assertEquals(listOf("yes 0"), c.did)
    }

    @Test fun `words from before a lost connection come too late for any card`() = rig(Reply.NO) {
        val c = card(); asks.ask(c); time = 2000; asks.lost(); asks.back(); time = 3000; asks.heard("No.", 1000); assertEquals(emptyList<String>(), c.did); assertEquals(true, asks.open.value)
    }

    @Test fun `a noise that was no speech gives the yes free`() = rig(Reply.YES) {
        val c = card(); asks.ask(c); time = 1000; asks.began(); asks.began(); asks.heard("Yes.", 1000); assertEquals(emptyList<String>(), c.did); asks.nothing(); assertEquals(listOf("yes 0"), c.did)
    }

    @Test fun `a judge that fails is no yes`() = runTest(UnconfinedTestDispatcher()) {
        val c = card(); val asks = LiveAsk(backgroundScope, { true }, { _, _, _ -> error("down") }, {}); asks.ask(c); asks.began(); asks.heard("Yes.", asks.now()); assertEquals(emptyList<String>(), c.did)
    }
}
