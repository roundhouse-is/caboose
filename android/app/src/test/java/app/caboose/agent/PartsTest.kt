package app.caboose.agent

import app.caboose.data.SavedSteps
import app.caboose.net.Json
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.decodeFromString
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class PartsTest {
    private fun step(vararg s: String, status: String = "running") = ToolStep("c", "delegate", status = status, parts = s.mapIndexed { i, x -> Part("P$i", x) })
    private val names = listOf("Trains", "Rooms", "Days")

    @Test fun oneStoppedPartLeavesTheOthers() = runBlocking {
        val seen = mutableListOf<List<Part>>()
        val ends = withTimeout(5_000) {
            Delegate.together(names, 3, { seen += it; if (it[1].state == Part.WORKING) Parts.stop(it[1].key) }) { i, lane ->
                if (i == 1) awaitCancellation()
                lane.doing("Reading a.example"); Told(Part.DONE, "answer $i", "Read 1 page")
            }
        }
        assertEquals(listOf(Part.DONE, Part.STOPPED, Part.DONE), ends.map { it.state }); assertEquals("answer 2", ends[2].text)
        assertEquals(listOf(Part.WAITING, Part.WAITING, Part.WAITING), seen.first().map { it.state })
        assertEquals(listOf(Part.DONE, Part.STOPPED, Part.DONE), seen.last().map { it.state }); assertEquals("answer 0", seen.last()[0].said); assertEquals("", seen.last()[1].said)
    }

    @Test fun atHomeOneComesAfterTheOtherAndAWaitingOneCanBeStopped() = runTest {
        val now = AtomicInteger(); val most = AtomicInteger(); val ran = mutableListOf<Int>()
        val ends = withTimeout(5_000) {
            Delegate.together(names, 1, { l -> if (l[0].state == Part.WORKING && l[2].state == Part.WAITING) Parts.stop(l[2].key) }) { i, _ ->
                most.updateAndGet { maxOf(it, now.incrementAndGet()) }; ran += i; kotlinx.coroutines.delay(20); now.decrementAndGet(); Told(Part.DONE, "")
            }
        }
        assertEquals(1, most.get()); assertEquals(listOf(0, 1), ran); assertEquals(Part.STOPPED, ends[2].state)
    }

    @Test fun stoppingTheAnswerStopsAllOfThem() = runBlocking {
        val began = CompletableDeferred<Unit>(); var ended: Throwable? = null
        val job = launch { try { Delegate.together(names, 3, { if (it.all { p -> p.state == Part.WORKING }) began.complete(Unit) }) { _, _ -> awaitCancellation() } } catch (e: CancellationException) { ended = e; throw e } }
        began.await(); job.cancel(); job.join()
        assertNotNull(ended)
    }

    @Test fun whileOnePartWaitsForThePersonAnotherHasTheTurn() = runTest {
        val answered = CompletableDeferred<Unit>(); val order = java.util.concurrent.CopyOnWriteArrayList<String>()
        withTimeout(5_000) {
            Delegate.together(names.take(2), 1, {}) { i, lane ->
                if (i == 0) { lane.rest(); answered.await(); lane.ask { order += "first" } } else { lane.ask { order += "second" }; answered.complete(Unit); kotlinx.coroutines.delay(30); order += "second is done" }
                Told(Part.DONE, "")
            }
        }
        assertEquals("the person's answer takes nobody's turn", listOf("second", "second is done", "first"), order)
    }

    @Test fun aServerThatTakesOneRequestAtATimeGetsThemInTurn() = runTest {
        val now = AtomicInteger(); val refused = AtomicInteger()
        suspend fun send(i: Int): Int { try { if (now.incrementAndGet() > 1) { refused.incrementAndGet(); throw app.caboose.net.RhException("busy", 429) }; kotlinx.coroutines.delay(20); return i } finally { now.decrementAndGet() } }
        val turns = PartTurns(3)
        val got = withTimeout(5_000) { (0..2).map { i -> async { List(3) { turns.ask { send(i) } } } }.awaitAll() }
        assertEquals(List(3) { i -> List(3) { i } }, got); assertTrue("${refused.get()}", refused.get() in 1..2)
    }

    @Test fun aRefusalThatIsNotAboutTheOthersIsPassedOn() = runBlocking {
        suspend fun code(c: Int, others: Boolean): Int { var n = 0; val t = PartTurns(3); val hold = CompletableDeferred<Unit>()
            val other = if (others) launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { t.ask { hold.await() } } else null
            val e = runCatching { t.ask { n++; if (n > 1) return@ask; hold.complete(Unit); throw app.caboose.net.RhException("no", c) } }; other?.join(); return if (e.isSuccess) 0 else n }
        assertEquals(1, code(429, others = false)); assertEquals("a key that is refused is no crowd", 1, code(401, others = true)); assertEquals(0, code(503, others = true))
    }

    @Test fun oneStopForAllLeavesNoPartOfTheJob() = runBlocking {
        val ends = withTimeout(5_000) { Delegate.together(names, 1, { l -> if (l[0].state == Part.WORKING) Parts.stopJob(l[0].key) }) { _, _ -> awaitCancellation() } }
        assertEquals(List(3) { Part.STOPPED }, ends.map { it.state })
    }

    @Test fun theListIsAboveTheMessagesWhileItsBrowserRuns() {
        val s = step("working", "done"); val on = s.copy(parts = listOf(s.parts[0].copy(site = "a.example"), s.parts[1]))
        assertFalse(PartWords.above(s)); assertTrue(PartWords.above(on)); assertFalse(PartWords.above(on.copy(status = "done")))
    }

    @Test fun theNameIsWhatStandsBeforeTheColon() {
        assertEquals("Find trains", PartTask.name("Find trains: from A to B on 15 January, two adults"))
        assertEquals("電車を探す", PartTask.name("電車を探す：1月15日"))
        assertEquals("Find the latest release", PartTask.name("Find the latest release"))
        val n = PartTask.name("Search the web for the opening hours of the museum at 10:30 on Friday")
        assertTrue(n, n.length <= PartTask.NAME + 1 && n.endsWith("…") && n.startsWith("Search the web"))
        assertTrue(PartTask.name("x".repeat(90)).length <= PartTask.NAME + 1)
    }

    @Test fun partsThatBeginAlikeStillHaveNamesOfTheirOwn() {
        val l = PartTask.names(listOf("Stadt: Erlmoor. Suche aktuelle Mieten im Web", "Stadt: Tannweh. Suche aktuelle Mieten im Web", "Wetter: morgen"))
        assertEquals(listOf("Stadt: Erlmoor. Suche aktuelle Mieten…", "Stadt: Tannweh. Suche aktuelle Mieten…", "Wetter"), l)
    }

    @Test fun theWordsOfTheList() {
        assertEquals("1 of 3 done, 1 stopped", PartWords.count(step("done", "stopped", "working")))
        assertEquals("2 done, 1 failed", PartWords.count(step("done", "done", "failed", status = "done")))
        assertEquals("3 parts done", PartWords.folded(step("done", "done", "done", status = "done")))
        assertEquals("3 parts, 1 failed, 1 stopped", PartWords.folded(step("done", "failed", "stopped", status = "done")))
        assertEquals("what was cut off has not been done", "3 parts, 2 stopped", PartWords.folded(step("done", "working", "waiting", status = "failed")))
        assertEquals("Stopped", PartWords.line(Part("a", Part.WORKING, "Reading a.example"), open = false))
        assertEquals("Reading a.example", PartWords.line(Part("a", Part.WORKING, "Reading a.example"), open = true))
        assertEquals("1 of 3 parts done", PartWords.quiet(listOf(step("done", "working", "waiting")))); assertNull(PartWords.quiet(listOf(step("done", "done", status = "done"))))
    }

    @Test fun aScreenReaderHearsTheStartAndEachEnd() {
        val a = listOf(Part("Trains"), Part("Rooms")); val b = listOf(a[0].copy(state = Part.WORKING, line = "Reading a.example"), a[1]); val c = listOf(b[0].copy(state = Part.DONE, line = "Read 2 pages"), a[1])
        assertEquals("Working on 2 parts", PartWords.heard(emptyList(), a)); assertEquals("", PartWords.heard(a, b)); assertEquals("Trains: Done. Read 2 pages", PartWords.heard(b, c)); assertEquals("", PartWords.heard(c, c))
    }

    @Test fun whatWasRead() {
        fun d(n: String, reads: Boolean? = null, group: String = "Built in") = ToolDef(n, n, "", kotlinx.serialization.json.buildJsonObject {}, "read", "auto", group, reads) { _, _ -> "" }
        fun line(vararg t: ToolDef) = PartReads().also { r -> t.forEach(r::did) }.line()
        assertEquals("a refused search is not called one", "The web search did not work", PartReads().also { it.did(d("web_search"), SearchRefused.SAYS + " Pages can still be read.") }.line())
        assertEquals("", line(d("code_run"))); assertEquals("Searched the web", line(d("web_search"))); assertEquals("Read 1 page", line(d("web_search"), d("web_fetch")))
        assertEquals("Read 2 mails, your calendar and Forge", line(d("email_search"), d("email_read"), d("email_read"), d("calendar_read"), d("forge__list", true, "Forge")))
    }

    @Test fun codesInAReportAreNotSaved() {
        val s = ToolStep("c", "delegate", """{"tasks":["a","b"]}""", "done", result = "x", parts = listOf(Part("Mail", Part.DONE, "Read 1 mail", "Your verification code is 482913. " + "word ".repeat(200), key = "k-0")))
        val json = SavedSteps.encode(listOf(s))!!
        assertFalse(json, "482913" in json); assertFalse("k-0" in json)
        val back = Json.decodeFromString<List<ToolStep>>(json).single()
        assertEquals("", back.result); assertTrue(back.parts[0].said.length <= 400); assertNull("saving it again changes nothing", SavedSteps.tidy(json))
        for (t in listOf("delegate", app.caboose.folders.FolderTool.NAME)) assertFalse(t, "482913" in KeepRules.result(t, "Your verification code is 482913."))
    }
}
