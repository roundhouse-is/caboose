package app.caboose.computer

import app.caboose.data.Opened
import app.caboose.data.SecretBox
import app.caboose.mail.PlainBox
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds

/** What is left of a connected computer after the app was closed, and what the next start does with it. The iPhone app has the same tests. */
class ComputerStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val dir get() = File(tmp.root, "computer")
    /** What the app would know after it was closed and opened again. */
    private fun opened() = ComputerStore(dir, PlainBox())
    private fun hello(standing: ComputerStanding = ComputerStanding.In, computer: String = "c-1") = ComputerHello(ComputerVersions(1, 3), "0.1.0", computer, "Study", "en", standing, emptyList())
    private fun ended(n: Long, work: String) = ComputerLive.News(ComputerNumbered(n, 100, ComputerNews.WorkEnded(ComputerNewsWorkEndedInner(work))))
    private fun ComputerStore.pairs(id: String = "c-1", key: String = "key-1", now: Long = 100) = apply { connected(id, meets(id, key, typed = false), hello(computer = id), now) }
    private fun paired() = opened().pairs()
    /** What comes over the line of the pairing of now. */
    private fun ComputerStore.hear(id: String = "c-1", f: (ComputerBook) -> ComputerBook) = change(id, book[id]!!.pairing, f)
    private fun ComputerStore.kept(id: String = "c-1", work: String = "w-1") = works(id, book[id]!!.pairing)[work]
    private fun ComputerStore.card(id: String = "c-1") = works(id, book[id]!!.pairing).change("w-1", 100) { it.copy(cards = listOf(AnsweredCard("o-1", true))) }
    private val key = Opened.Text("key-1")
    private val file get() = File(dir, "known.json")
    private val works get() = File(dir, "works.json").readText()

    @Test fun nothingOfAComputerIsKeptBeforeBothSidesSaidYes() {
        val store = opened()
        var p = store.meets("c-1", "key-1", typed = true)
        store.connected("c-1", p, hello(), 100)
        assertEquals(Opened.Gone, store.key("c-1")); assertFalse(dir.exists())
        store.connected("c-1", p, hello(computer = "c-2"), 100); store.unmet("c-1"); store.theyMatch("c-1", p, 100)
        assertEquals(Opened.Gone, store.key("c-1")); assertFalse(dir.exists())
        p = store.meets("c-1", "key-1", typed = true); store.connected("c-1", p, hello(), 100); store.theyMatch("c-1", p, 110)
        assertEquals(key, store.key("c-1")); assertEquals(key, opened().key("c-1"))
        assertEquals(KnownComputer("c-1", p, "Study", contact = 110), opened().book["c-1"])
        assertFalse(file.readText().contains("key-1"))
    }

    /** The keys that pick a file, by the computers that keep theirs. */
    @Test fun theKeyThatPicksFilesGoesWithItsComputer() {
        val kept = mutableListOf<Set<ComputerId>>(); fun store() = ComputerStore(dir, PlainBox(), kept::add)
        val store = store().pairs("c-1").pairs("c-2", "key-2"); kept.clear()
        store.disconnect("c-1"); assertEquals(listOf(setOf("c-2")), kept)
        store.disconnect("c-2"); assertEquals(emptySet<ComputerId>(), kept.last())
        kept.clear(); store().book; assertEquals("one that a broken disconnect left", listOf(emptySet<ComputerId>()), kept)
    }

    @Test fun whatWasShownAndTheOpenEndsAreKeptTogether() {
        val store = paired()
        store.hear { it.hears("c-1", ended(5, "w-1"), 110).book }
        store.hear { it.hears("c-1", ended(7, "w-2"), 110).book.shown("c-1", 8).missing("c-1", "w-1", 120) }
        opened().book["c-1"]!!.let { assertEquals(8, it.shown); assertEquals(mapOf(5L to OpenEnd("w-1", Since(120)), 7L to OpenEnd("w-2")), it.ends); assertEquals(4, it.seen) }
        store.hear { it.stored("c-1", "w-1") }
        assertEquals(6, opened().book["c-1"]!!.seen)
        store.hear { it.hears("c-1", ComputerLive.Goodbye(ComputerLiveGoodbyeInner(removed = false)), 110).book }
        assertEquals(KnownComputer.Goodbye.Closed, opened().book["c-1"]!!.goodbye)
        store.hear { it.hears("c-1", ComputerLive.Standing(ComputerStanding.Removed(ComputerStandingRemovedInner(900))), 110).book }
        assertEquals(ComputerStanding.Removed(ComputerStandingRemovedInner(900)), opened().book["c-1"]!!.access)
    }

    @Test fun whereItIsAndWhoWasShownStayOverARestart() {
        val store = paired()
        val state = ContractReading.read<ComputerState>("""{"news":1,"computer":{"system":"linux"},"you":{"may":{"type":"onlyAi"},"paused":false},"others":[],"ai":{"state":{"type":"ready"},"room":0,"answers":{"type":"nobody"},"photos":{"type":"nobody"},"voice":{"type":"nobody"},"aloud":{"type":"nobody"},"pictures":{"type":"nobody"}},"can":[],"services":[],"folders":[],"works":[],"asks":[],"ways":["direct:192.0.2.7:5186"]}""")!!
        store.hear { it.hears("c-1", ComputerLive.State(state), 110).book.sees("c-1", "4") }
        opened().book["c-1"]!!.let { assertEquals(listOf("direct:192.0.2.7:5186"), it.ways); assertEquals(setOf("4"), it.services) }
        // As an earlier version of the app wrote it.
        val old = Json.parseToJsonElement(file.readText()).jsonObject
        file.writeText(JsonObject(old + ("computers" to JsonArray(old.getValue("computers").jsonArray.map { JsonObject(it.jsonObject - "ways" - "services") }))).toString())
        opened().book["c-1"]!!.let { assertNull(it.ways); assertEquals(emptySet<String>(), it.services) }
    }

    /** What it shares counts while it is off, see [PhoneLacks.shared]. */
    @Test fun whatItSharedLastStaysOverARestart() {
        val store = paired(); assertNull(store.book["c-1"]!!.shares)
        val none = ContractReading.read<ComputerState>("""{"news":1,"computer":{"system":"linux"},"you":{"may":{"type":"onlyAi"},"paused":false},"others":[],"ai":{"state":{"type":"ready"},"room":0,"answers":{"type":"nobody"},"photos":{"type":"nobody"},"voice":{"type":"nobody"},"aloud":{"type":"nobody"},"pictures":{"type":"nobody"}},"can":[],"services":[],"folders":[],"works":[],"asks":[]}""")!!
        val by = ComputerDoer.Service(ComputerDoerServiceInner("4"))
        val shares = none.copy(services = listOf(ComputerService("4", "Example AI", ComputerWhose.Yours, signedIn = false, used = true)), ai = none.ai.copy(answers = by, voice = by))
        store.hear { it.hears("c-1", ComputerLive.State(shares), 110).book }
        assertEquals(setOf("chat", "hearing"), opened().book["c-1"]!!.shares)
        // As an earlier version of the app wrote it.
        val old = Json.parseToJsonElement(file.readText()).jsonObject
        file.writeText(JsonObject(old + ("computers" to JsonArray(old.getValue("computers").jsonArray.map { JsonObject(it.jsonObject - "shares") }))).toString())
        opened().let { s -> assertNull(s.book["c-1"]!!.shares); assertEquals(false, s.lostOne) }
        store.hear { it.hears("c-1", ComputerLive.State(none), 120).book }
        assertEquals("the service was taken away", emptySet<String>(), opened().book["c-1"]!!.shares)
    }

    /** The phone must not say `seen` for something that the disk does not know. */
    @Test fun aChangeThatIsNotSavedDidNotHappen() {
        val store = paired()
        File(dir, "known.json.new").mkdirs()
        assertThrows(IOException::class.java) { store.hear { it.shown("c-1", 8) } }
        assertEquals(0, store.book["c-1"]!!.shown)
        assertThrows(IOException::class.java) { store.disconnect("c-1") }
        assertNotNull(store.book["c-1"])
    }

    @Test fun theTimeAloneIsWrittenNowAndThen() {
        val store = paired()
        store.hear { it.hears("c-1", hello(), 699) }
        assertEquals(699, store.book["c-1"]!!.contact); assertEquals(100, opened().book["c-1"]!!.contact)
        store.hear { it.hears("c-1", hello(), 700) }
        assertEquals(700, opened().book["c-1"]!!.contact)
    }

    /** Its id has letters that no random id has, so that one found in a file is its own. */
    @Test fun disconnectedOrConnectedAgainLeavesNothingOfItsWorks() {
        val id = "study-1"; val store = opened().pairs(id).pairs("c-2")
        store.card(id); store.card("c-2"); store.hear(id) { it.shown(id, 8) }
        val p = store.meets(id, "key-2", typed = true); store.connected(id, p, hello(computer = id), 200)
        assertNotNull(opened().kept(id)); assertEquals(key, store.key(id))
        store.theyMatch(id, p, 200)
        assertNull(opened().kept(id)); assertNotNull(opened().kept("c-2"))
        assertEquals(Opened.Text("key-2"), opened().key(id)); assertEquals(0, opened().book[id]!!.shown)
        store.card(id); assertTrue(file.readText().contains(id)); assertTrue(works.contains(id)); store.disconnect(id)
        // Before the next start, which would take away what was left.
        assertFalse(file.readText().contains(id)); assertFalse(works.contains(id))
        assertNull(opened().book[id]); assertEquals(Opened.Gone, opened().key(id))
    }

    @Test fun anAnswerOfAPairingThatIsOverChangesNothing() {
        val store = paired()
        val old = store.book["c-1"]!!.pairing; val works = store.works("c-1", old)
        fun late() {
            val before = store.book; val disk = file.readText() + this.works
            assertThrows(PairingIsOver::class.java) { store.change("c-1", old) { it.hears("c-1", hello(ComputerStanding.VisitOver), 900) } }
            assertThrows(PairingIsOver::class.java) { works.change("w-1", 900) { it.copy(whole = true) } }
            assertThrows(PairingIsOver::class.java) { works["w-1"] }
            assertEquals(before, store.book); assertEquals(disk, file.readText() + this.works)
        }
        store.card()
        store.disconnect("c-1"); late()
        store.pairs(key = "key-2"); late()
        assertEquals(ComputerStanding.In, opened().book["c-1"]!!.access)
    }

    @Test fun aComputerWithAKnownIdAndAnotherKeyIsSaidToReplaceIt() {
        val store = paired()
        fun replaces(key: String) = store.run { meets("c-1", key, typed = true); book.met.single().replaces }
        assertTrue(replaces("key-2")); assertFalse(replaces("key-1"))
        store.disconnect("c-1"); assertFalse(replaces("key-2"))
    }

    @Test fun aKeyThatIsGoneIsNotOneThatIsShut() {
        paired()
        var says: Opened = Opened.Gone
        val store = ComputerStore(dir, object : SecretBox { override fun seal(plain: String) = plain; override fun open(sealed: String) = ""; override fun read(sealed: String) = says })
        assertEquals(KeyIs.Gone, store.keyIs("c-1")); says = Opened.NotNow; assertEquals(KeyIs.NotNow, store.keyIs("c-1"))
        assertEquals(KeyIs.There, opened().keyIs("c-1"))
    }

    @Test fun oneDamagedEntryCostsOnlyItself() {
        paired().pairs("c-2").apply { card("c-1"); card("c-2") }
        val whole = file.readText()
        file.writeText(whole.replaceFirst("\"shown\":0", "\"shown\":\"x\"")); assertNotEquals(whole, file.readText())
        assertEquals(listOf("c-2"), opened().book.computers.map { it.id }); assertEquals(key, opened().key("c-2"))
        assertFalse(works.contains("c-1")); assertTrue(works.contains("c-2"))
        // The page says so once, also after another start.
        assertTrue(opened().lostOne); opened().hear("c-2") { it.shown("c-2", 1) }; assertTrue(opened().lostOne)
        opened().toldLost(); assertFalse(opened().lostOne); assertEquals(1, opened().book.computers.size)
        file.writeText("[{"); assertTrue(opened().lostOne); assertEquals(ComputerBook(), opened().book)
    }

    @Test fun damagedWorksAreSaidOnce() {
        paired().card()
        assertFalse(opened().lostWorks)
        File(dir, "works.json").writeText("[{")
        assertTrue(opened().lostWorks); assertTrue(opened().lostWorks)
        opened().run { assertFalse(lostOne); assertNull(kept()); toldLostWorks(); assertFalse(lostWorks) }
        assertFalse(opened().lostWorks); assertEquals(KeyIs.There, opened().keyIs("c-1"))
    }

    @Test fun theStartTakesAwayWorksThatAreOver() {
        paired().run { works("c-1", book["c-1"]!!.pairing).change("w-1", 100) { it.copy(whole = true) } }
        for (day in 7..9L) { assertNotNull(opened().kept()); starts(100 + day * 86_400) { _, _ -> error("asked") } }
        assertNull(opened().kept())
    }

    @Test fun aDisconnectThatBrokeOffIsFinishedAtTheNextStart() {
        val store = paired().pairs("c-2").apply { card("c-1"); card("c-2") }
        val next = File(dir, "works.json.new").apply { mkdirs() }
        assertThrows(IOException::class.java) { store.disconnect("c-1") }
        assertTrue(works.contains("c-1")); next.delete()
        assertNotNull(opened().kept("c-2")); assertFalse(works.contains("c-1")); assertFalse(opened().lostOne)
    }

    @Test fun aFileThatCannotBeReadIsNotWrittenOver() {
        paired().card()
        file.delete(); file.mkdirs()
        assertThrows(IOException::class.java) { opened().book }
        assertThrows(IOException::class.java) { opened().meets("c-2", "key-2", typed = false) }
        assertTrue(works.contains("c-1"))
    }

    // The next start

    private val asked = mutableListOf<String>()
    private inner class Line(private val hello: ComputerHello, private val works: List<ComputerWork>, private val list: ComputerCallResult, private val seen: ComputerCallResult? = ComputerCallResult.Done, private val before: () -> Unit = {}) : ComputerLine {
        override suspend fun hello() = hello.also { asked += "hello"; before() }
        override suspend fun state(contract: Int) =
            ComputerState(8, ComputerMachine("Study", ComputerSystem.Linux, null), ComputerYou("Priya", ComputerMay.OnlyAi, null, false), emptyList(), ai, emptyList(), emptyList(), emptyList(), null, works, emptyList()).also { asked += "state $contract" }
        override suspend fun call(contract: Int, call: ComputerCall, id: String): ComputerCallResult? {
            asked += when (call) { is ComputerCall.ShowList -> "list ${call.content.work}"; is ComputerCall.Seen -> "seen ${call.content.news}"; else -> "?" }
            return if (call is ComputerCall.ShowList) list else seen
        }
    }
    private val ai = ComputerDoer.Nobody.let { ComputerAi(ComputerAiState.Nobody, 0, it, it, it, it, it) }
    private val done = ComputerWorkState.Ended(ComputerOutcome(emptyList(), 1, emptyList()))
    private fun work(id: String) = ComputerWork(id, ComputerWorkKind.Job, "Holiday", 90, null, done, null)
    private val gone = ComputerCallResult.Fault(ComputerFault(ComputerWhy.NotFound))
    private fun starts(now: Long = 200, line: (String, String) -> ComputerLine?) = runBlocking { ComputerCatchUp.run(opened(), { now }, line) }
    private fun twoEnds() = paired().hear { it.hears("c-1", ended(5, "w-1"), 110).book.hears("c-1", ended(7, "w-2"), 110).book.shown("c-1", 8) }

    @Test fun aPhoneWithoutAComputerOrWithoutAnOpenEndAsksNobody() {
        starts { _, _ -> error("asked") }
        assertFalse(dir.exists())
        paired(); starts { _, _ -> error("asked") }
        opened().hear { it.hears("c-1", ended(5, "w-1"), 110).book.hears("c-1", ComputerLive.Standing(ComputerStanding.VisitOver), 110).book }
        starts { _, _ -> error("asked") }
    }

    @Test fun theNextStartFetchesEveryOpenEndAndSaysSeenOnce() {
        twoEnds()
        starts { id, key -> assertEquals("c-1 key-1", "$id $key"); Line(hello(), listOf(work("w-1"), work("w-2")), gone) }
        assertEquals(listOf("hello", "state 3", "seen 8"), asked)
        assertEquals(done, opened().kept(work = "w-2")!!.end!!.state); assertEquals(emptyMap<Long, OpenEnd>(), opened().book["c-1"]!!.ends)
        asked.clear(); starts { _, _ -> error("asked") }
    }

    @Test fun anEndThatIsNotKnownHoldsBackSeen() {
        twoEnds()
        starts { _, _ -> Line(hello(), listOf(work("w-1")), gone) }
        assertEquals(listOf("hello", "state 3", "list w-2", "seen 6"), asked)
        assertEquals(mapOf(7L to OpenEnd("w-2", Since(200))), opened().book["c-1"]!!.ends)
    }

    /** The computer keeps an end for 7 days. A page says once that this one is not known. */
    @Test fun anEndThatIsNotKnownForEightDaysIsGivenUp() {
        twoEnds()
        val day = 86_400L
        fun looks(now: Long) = starts(now) { _, _ -> Line(hello(), listOf(work("w-1")), gone) }
        // A computer that cannot be reached says nothing about its works.
        starts(30 * day) { _, _ -> null }
        looks(40 * day); assertEquals(OpenEnd("w-2", Since(40 * day)), opened().book["c-1"]!!.ends[7])
        looks(48 * day); assertEquals(emptyMap<Long, GivenUp>(), opened().book["c-1"]!!.gaveUp)
        looks(49 * day); assertEquals(emptyMap<Long, GivenUp>(), opened().book["c-1"]!!.gaveUp)
        asked.clear(); looks(50 * day)
        assertEquals(listOf("hello", "state 3", "list w-2", "seen 8"), asked)
        opened().book["c-1"]!!.let { assertEquals(emptyMap<Long, OpenEnd>(), it.ends); assertEquals(mapOf(7L to GivenUp("w-2")), it.gaveUp) }
        starts(51 * day) { _, _ -> error("asked") }
        opened().hear { it.told("c-1", "w-2") }; assertEquals(emptyMap<Long, GivenUp>(), opened().book["c-1"]!!.gaveUp)
    }

    /** 20 works have ended, and the computer takes another one only after `seen`. */
    @Test fun aStartThatIsRefusedForItsEndsFetchesThemAndGoesOutOnceMore() {
        val sort = ComputerStart("w-9", ComputerWhat.Sort(ComputerWhatSortInner("f-1", by = ComputerSortBy.Day)))
        val full = ComputerCallResult.Fault(ComputerFault(ComputerWhy.EndsNotSeen)); val taken = ComputerCallResult.Work(work("w-9"))
        fun start(works: List<ComputerWork>, frees: Boolean = true): ComputerCallResult? = runBlocking {
            val store = opened(); val ids = mutableSetOf<String>(); var seen = false; asked.clear()
            val inner = Line(hello(), works, gone)
            WorkStarts(store, "c-1", store.book["c-1"]!!.pairing, 3, object : ComputerLine by inner {
                override suspend fun call(contract: Int, call: ComputerCall, id: String): ComputerCallResult? {
                    if (call is ComputerCall.Start) { asked += "start"; ids += id; assertEquals(sort, call.content); return if (seen && frees) taken else full }
                    return inner.call(contract, call, id).also { if (call is ComputerCall.Seen) seen = true }
                }
            }) { 200 }.start(sort).also { assertEquals(1, ids.size) }
        }
        twoEnds()
        // Nothing may be said to be seen before the first end is here.
        assertEquals(full, start(listOf(work("w-2")), frees = false)); assertEquals(listOf("start", "state 3", "list w-1", "seen 4", "start"), asked)
        assertEquals(taken, start(listOf(work("w-1"), work("w-2"))))
        assertEquals(listOf("start", "state 3", "seen 8", "start"), asked); assertEquals(done, opened().kept(work = "w-1")!!.end!!.state)
        // Once, and not at all when there is nothing new to say.
        assertEquals(full, start(emptyList())); assertEquals(listOf("start"), asked)
        opened().hear { it.shown("c-1", 9) }
        assertEquals(full, start(emptyList(), frees = false)); assertEquals(listOf("start", "seen 9", "start"), asked)
    }

    @Test fun seenIsSentUntilItIsConfirmed() {
        paired().hear { it.shown("c-1", 8) }
        for (answer in listOf(null, ComputerCallResult.Fault(ComputerFault(ComputerWhy.Failed)))) starts { _, _ -> Line(hello(), emptyList(), gone, seen = answer) }
        starts { _, _ -> Line(hello(), emptyList(), gone) }
        assertEquals(listOf("hello", "seen 8", "hello", "seen 8", "hello", "seen 8"), asked); assertEquals(8, opened().book["c-1"]!!.confirmed)
        starts { _, _ -> error("asked") }
    }

    /** The person disconnects while the start still waits for the old line. */
    @Test fun aStartThatIsOvertakenWritesNothing() {
        twoEnds()
        val store = opened()
        fun run(before: () -> Unit) = runBlocking { ComputerCatchUp.run(store, { 200 }, { _, _ -> Line(hello(ComputerStanding.VisitOver), listOf(work("w-1")), gone, before = before) }) }
        run { store.disconnect("c-1"); store.pairs(key = "key-2", now = 300) }
        assertEquals(listOf("hello"), asked)
        opened().book["c-1"]!!.let { assertEquals(ComputerStanding.In, it.access); assertEquals(300, it.contact) }
    }

    @Test fun whoAnswersUnderAnotherIdOrDoesNotLetThePhoneInIsAskedNothingMore() {
        twoEnds()
        starts { _, _ -> Line(hello(computer = "c-2"), emptyList(), gone) }
        assertEquals(ComputerStanding.In, opened().book["c-1"]!!.access)
        starts { _, _ -> Line(hello(ComputerStanding.VisitOver), emptyList(), gone) }
        assertEquals(listOf("hello", "hello"), asked); assertEquals(ComputerStanding.VisitOver, opened().book["c-1"]!!.access)
    }

    @Test fun aComputerThatCannotBeReachedDoesNotKeepTheNextOneWaiting() {
        val store = paired().pairs("c-2")
        for (c in listOf("c-1", "c-2")) store.hear(c) { it.hears(c, ended(5, "w-1"), 110).book.shown(c, 5) }
        starts { id, _ -> if (id == "c-1") object : ComputerLine {
            override suspend fun hello(): ComputerHello = throw IOException()
            override suspend fun state(contract: Int) = null
            override suspend fun call(contract: Int, call: ComputerCall, id: String) = null
        } else Line(hello(computer = "c-2"), listOf(work("w-1")), gone) }
        assertEquals(listOf("hello", "state 3", "seen 5"), asked)
    }

    /** One falls silent at the greeting, one at its state and one at a call. Each time the next one has its turn. */
    @Test fun aComputerThatNeverAnswersDoesNotKeepTheNextOneWaiting() {
        val all = listOf("c-1", "c-2", "c-3", "c-4"); val store = opened(); for (c in all) store.pairs(c)
        for (c in all) store.hear(c) { it.hears(c, ended(5, "w-1"), 110).book.shown(c, 5) }
        suspend fun never(): Nothing = awaitCancellation()
        runBlocking {
            withTimeout(10_000) {
                ComputerCatchUp.run(opened(), { 200 }, 50.milliseconds) { id, _ ->
                    val line = Line(hello(computer = id), if (id == "c-3") emptyList() else listOf(work("w-1")), gone)
                    object : ComputerLine by line {
                        override suspend fun hello() = if (id == "c-1") never() else line.hello()
                        override suspend fun state(contract: Int) = if (id == "c-2") never() else line.state(contract)
                        override suspend fun call(contract: Int, call: ComputerCall, id: String) = if (call is ComputerCall.ShowList) never() else line.call(contract, call, id)
                    }
                }
            }
        }
        assertEquals(listOf("hello", "hello", "state 3", "hello", "state 3", "seen 5"), asked)
    }
}
