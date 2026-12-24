package app.caboose.computer

import app.caboose.data.Opened
import app.caboose.mail.PlainBox
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** What is left of a connected computer after the app was closed, and what the next start does with it. The iPhone app has the same tests. */
class ComputerStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val dir get() = File(tmp.root, "computer")
    /** What the app would know after it was closed and opened again. */
    private fun opened() = ComputerStore(dir, PlainBox())
    private fun hello(standing: ComputerStanding = ComputerStanding.In, computer: String = "c-1") = ComputerHello(ComputerVersions(1, 3), "0.1.0", computer, "Study", "en", standing, emptyList())
    private fun ended(n: Long, work: String) = ComputerLive.News(ComputerNumbered(n, 100, ComputerNews.WorkEnded(ComputerNewsWorkEndedInner(work))))
    private fun paired() = opened().apply { meets("c-1", "key-1", typed = false); connected("c-1", hello(), 100) }
    private val key = Opened.Text("key-1")

    @Test fun nothingOfAComputerIsKeptBeforeBothSidesSaidYes() {
        val store = opened()
        store.meets("c-1", "key-1", typed = true)
        store.connected("c-1", hello(), 100)
        assertEquals(Opened.Gone, store.key("c-1")); assertFalse(dir.exists())
        store.connected("c-1", hello(computer = "c-2"), 100); store.unmet("c-1"); store.theyMatch("c-1", 100)
        assertEquals(Opened.Gone, store.key("c-1")); assertFalse(dir.exists())
        store.meets("c-1", "key-1", typed = true); store.connected("c-1", hello(), 100); store.theyMatch("c-1", 110)
        assertEquals(key, store.key("c-1")); assertEquals(key, opened().key("c-1"))
        assertEquals(KnownComputer("c-1", "Study", contact = 110), opened().book["c-1"])
        assertFalse(File(dir, "known.json").readText().contains("key-1"))
    }

    @Test fun whatWasShownAndTheOpenEndsAreKeptTogether() {
        val store = paired()
        store.change { it.hears("c-1", ended(5, "w-1"), 110).book }
        store.change { it.hears("c-1", ended(7, "w-2"), 110).book.shown("c-1", 8) }
        opened().book["c-1"]!!.let { assertEquals(8, it.shown); assertEquals(mapOf(5L to "w-1", 7L to "w-2"), it.ends); assertEquals(4, it.seen) }
        store.change { it.stored("c-1", "w-1") }
        assertEquals(6, opened().book["c-1"]!!.seen)
        store.change { it.hears("c-1", ComputerLive.Goodbye(ComputerLiveGoodbyeInner(removed = false)), 110).book }
        assertEquals(KnownComputer.Goodbye.Closed, opened().book["c-1"]!!.goodbye)
        store.change { it.hears("c-1", ComputerLive.Standing(ComputerStanding.Removed(ComputerStandingRemovedInner(900))), 110).book }
        assertEquals(ComputerStanding.Removed(ComputerStandingRemovedInner(900)), opened().book["c-1"]!!.access)
    }

    /** The phone must not say `seen` for something that the disk does not know. */
    @Test fun aChangeThatIsNotSavedDidNotHappen() {
        val store = paired()
        File(dir, "known.json.new").mkdirs()
        assertThrows(IOException::class.java) { store.change { it.shown("c-1", 8) } }
        assertEquals(0, store.book["c-1"]!!.shown)
        assertThrows(IOException::class.java) { store.disconnect("c-1") }
        assertNotNull(store.book["c-1"])
    }

    @Test fun theTimeAloneIsWrittenNowAndThen() {
        val store = paired()
        store.change { it.hears("c-1", hello(), 699) }
        assertEquals(699, store.book["c-1"]!!.contact); assertEquals(100, opened().book["c-1"]!!.contact)
        store.change { it.hears("c-1", hello(), 700) }
        assertEquals(700, opened().book["c-1"]!!.contact)
    }

    @Test fun disconnectedOrConnectedAgainLeavesNothingOfItsWorks() {
        val store = paired()
        fun card(computer: String) = store.keep.change(computer, "w-1", 100) { it.copy(cards = listOf(AnsweredCard("o-1", true))) }
        card("c-1"); card("c-2"); store.change { it.shown("c-1", 8) }
        store.meets("c-1", "key-2", typed = true); store.connected("c-1", hello(), 200)
        assertNotNull(opened().keep["c-1", "w-1"]); assertEquals(key, store.key("c-1"))
        store.theyMatch("c-1", 200)
        assertNull(opened().keep["c-1", "w-1"]); assertNotNull(opened().keep["c-2", "w-1"])
        assertEquals(Opened.Text("key-2"), opened().key("c-1")); assertEquals(0, opened().book["c-1"]!!.shown)
        card("c-1"); store.disconnect("c-1")
        assertNull(opened().keep["c-1", "w-1"]); assertNull(opened().book["c-1"]); assertEquals(Opened.Gone, opened().key("c-1"))
        assertFalse(File(dir, "known.json").readText().contains("c-1"))
    }

    @Test fun aFileThatCannotBeReadIsNotWrittenOver() {
        paired()
        val file = File(dir, "known.json")
        file.delete(); file.mkdirs()
        assertThrows(IOException::class.java) { opened().book }
        assertThrows(IOException::class.java) { opened().meets("c-2", "key-2", typed = false) }
        file.delete(); file.writeText("[{")
        assertEquals(ComputerBook(), opened().book)
    }

    // The next start

    private val asked = mutableListOf<String>()
    private inner class Line(private val hello: ComputerHello, private val works: List<ComputerWork>, private val list: ComputerCallResult) : ComputerLine {
        override suspend fun hello() = hello.also { asked += "hello" }
        override suspend fun state(contract: Int) =
            ComputerState(8, ComputerMachine("Study", ComputerSystem.Linux, null), ComputerYou("Priya", ComputerMay.OnlyAi, null, false), emptyList(), ai, emptyList(), emptyList(), emptyList(), null, works, emptyList()).also { asked += "state $contract" }
        override suspend fun call(contract: Int, call: ComputerCall): ComputerCallResult {
            asked += when (call) { is ComputerCall.ShowList -> "list ${call.content.work}"; is ComputerCall.Seen -> "seen ${call.content.news}"; else -> "?" }
            return if (call is ComputerCall.ShowList) list else ComputerCallResult.Done
        }
    }
    private val ai = ComputerDoer.Nobody.let { ComputerAi(ComputerAiState.Nobody, 0, it, it, it, it, it) }
    private val done = ComputerWorkState.Ended(ComputerOutcome(emptyList(), 1, emptyList()))
    private fun work(id: String) = ComputerWork(id, ComputerWorkKind.Job, "Holiday", 90, null, done, null)
    private val gone = ComputerCallResult.Fault(ComputerFault(ComputerWhy.NotFound))
    private fun starts(line: (String, String) -> ComputerLine?) = runBlocking { ComputerCatchUp.run(opened(), { 200 }, line) }
    private fun twoEnds() = paired().change { it.hears("c-1", ended(5, "w-1"), 110).book.hears("c-1", ended(7, "w-2"), 110).book.shown("c-1", 8) }

    @Test fun aPhoneWithoutAComputerOrWithoutAnOpenEndAsksNobody() {
        starts { _, _ -> error("asked") }
        assertFalse(dir.exists())
        paired(); starts { _, _ -> error("asked") }
        opened().change { it.hears("c-1", ended(5, "w-1"), 110).book.hears("c-1", ComputerLive.Standing(ComputerStanding.VisitOver), 110).book }
        starts { _, _ -> error("asked") }
    }

    @Test fun theNextStartFetchesEveryOpenEndAndSaysSeenOnce() {
        twoEnds()
        starts { id, key -> assertEquals("c-1 key-1", "$id $key"); Line(hello(), listOf(work("w-1"), work("w-2")), gone) }
        assertEquals(listOf("hello", "state 3", "state 3", "seen 8"), asked)
        assertEquals(done, opened().keep["c-1", "w-2"]!!.end!!.state); assertEquals(emptyMap<Long, String>(), opened().book["c-1"]!!.ends)
        asked.clear(); starts { _, _ -> error("asked") }
    }

    @Test fun anEndThatIsNotKnownHoldsBackSeen() {
        twoEnds()
        starts { _, _ -> Line(hello(), listOf(work("w-1")), gone) }
        assertEquals(listOf("hello", "state 3", "state 3", "list w-2", "seen 6"), asked)
        assertEquals(mapOf(7L to "w-2"), opened().book["c-1"]!!.ends)
    }

    @Test fun whoAnswersUnderAnotherIdOrDoesNotLetThePhoneInIsAskedNothingMore() {
        twoEnds()
        starts { _, _ -> Line(hello(computer = "c-2"), emptyList(), gone) }
        assertEquals(ComputerStanding.In, opened().book["c-1"]!!.access)
        starts { _, _ -> Line(hello(ComputerStanding.VisitOver), emptyList(), gone) }
        assertEquals(listOf("hello", "hello"), asked); assertEquals(ComputerStanding.VisitOver, opened().book["c-1"]!!.access)
    }

    @Test fun aComputerThatCannotBeReachedDoesNotKeepTheNextOneWaiting() {
        val store = paired()
        store.meets("c-2", "key-2", typed = false); store.connected("c-2", hello(computer = "c-2"), 100)
        for (c in listOf("c-1", "c-2")) store.change { it.hears(c, ended(5, "w-1"), 110).book.shown(c, 5) }
        starts { id, _ -> if (id == "c-1") object : ComputerLine {
            override suspend fun hello(): ComputerHello = throw IOException()
            override suspend fun state(contract: Int) = null
            override suspend fun call(contract: Int, call: ComputerCall) = null
        } else Line(hello(computer = "c-2"), listOf(work("w-1")), gone) }
        assertEquals(listOf("hello", "state 3", "seen 5"), asked)
    }
}
