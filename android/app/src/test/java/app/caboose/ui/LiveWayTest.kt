package app.caboose.ui

import app.caboose.agent.Caps
import app.caboose.agent.RtRoute
import app.caboose.agent.RtRoutes
import app.caboose.agent.SavedList
import app.caboose.data.*
import app.caboose.mail.PlainBox
import app.caboose.net.RhModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class LiveWayTest {
    private val home = one("http://home", "k")
    private val studio = ModelServer("studio", "http://studio")
    private val both = home.put(studio)
    private val talk = RhModel("lfm3-audio-2b", "text", "LFM3 Audio 2B", false, realtime = true)
    private val chat = RhModel("auto", "text", "auto", false)
    private fun lists(s: Settings, vararg l: RhModel) = mapOf(s.pick(ModelJob.Chat).server to SavedList(l.toList()))

    @After fun clear() = RtRoutes.forget()

    @Test fun theChoiceIsKeptForEachServer() {
        val disk = FakePrefs()
        val prefs = Prefs(disk, PlainBox()).also { p -> p.update { both } }
        assertEquals("the usual is talk anytime", LiveWay.Anytime, LiveWays.chosen(prefs.value))
        prefs.update { LiveWays.choose(it, LiveWay.Turns) }
        val onStudio = prefs.value.choose(ModelJob.Chat, "auto", server = studio.id)
        assertEquals(LiveWay.Turns, LiveWays.chosen(prefs.value))
        assertEquals("another server keeps its own", LiveWay.Anytime, LiveWays.chosen(onStudio))
        assertEquals("kept on disk", LiveWay.Turns, LiveWays.chosen(Prefs(disk, PlainBox()).value))
    }

    @Test fun thereIsAChoiceOnlyWhereBothWaysRun() {
        val loop = Caps(stt = true, tts = true)
        assertFalse("no realtime model", LiveWays.offered(home, lists(home, chat), loop))
        assertFalse("nobody hears for the loop", LiveWays.offered(home, lists(home, chat, talk), loop.copy(stt = false)))
        assertFalse("nobody speaks for the loop", LiveWays.offered(home, lists(home, chat, talk), loop.copy(tts = false)))
        assertFalse("the list has not loaded", LiveWays.offered(home, emptyMap(), loop))
        assertTrue(LiveWays.offered(home, lists(home, chat, talk), loop))
    }

    @Test fun theLoopIsNamedByAModelAPersonKnows() {
        val auto = RhModel("auto", "text", "auto", true)
        val gemma = RhModel("gemma-4-27b", "text", "Gemma 4 27B", false)
        assertEquals("an alias before any answer", LiveWays.CHOSEN, LiveWays.turnsModel("auto", listOf(auto, gemma), null))
        assertEquals("the model the alias took", "Gemma 4 27B", LiveWays.turnsModel("auto", listOf(auto, gemma), "gemma-4-27b"))
        assertEquals("a model not in the list keeps its id", "qwen3", LiveWays.turnsModel("auto", listOf(auto), "qwen3"))
        assertEquals("a chosen model is itself", "Gemma 4 27B", LiveWays.turnsModel("gemma-4-27b", listOf(auto, gemma), "qwen3"))
        assertEquals("nothing chosen is the usual", LiveWays.CHOSEN, LiveWays.turnsModel("", listOf(auto), null))
        assertEquals("the alias named as the answerer", LiveWays.CHOSEN, LiveWays.turnsModel("auto", listOf(auto), "auto"))
    }

    private val route = RtRoute(home.main, talk)

    /** Runners that write into one chat, as the two ways of [LiveVm] do through its chat id. */
    private class Session {
        val chat = mutableListOf<String>()
        val lines = mutableListOf<String>()
        val anytimeEnded = CompletableDeferred<Unit>()
        var turnsStarted = CompletableDeferred<Unit>()
    }

    private fun drive(prefs: Prefs, s: Session, anytime: suspend () -> RtSwitch = { awaitCancellation() }) = LiveDrive(prefs, route = { route }, turnsCan = { true },
        anytime = { s.chat += "spoken by the voice model"; try { anytime() } finally { s.anytimeEnded.complete(Unit) } },
        turns = { s.chat += "said in turns"; s.turnsStarted.complete(Unit); awaitCancellation() })

    @Test fun aPickMovesTheSameSessionAtOnce() = runBlocking {
        val prefs = Prefs(FakePrefs(), PlainBox()).also { p -> p.update { home } }
        val s = Session(); val d = drive(prefs, s)
        withTimeout(5_000) {
            val run = launch { d.run { s.lines += it } }
            d.now.first { it == LiveWay.Anytime }
            d.pick(LiveWay.Turns)
            s.turnsStarted.await(); s.anytimeEnded.await()
            assertTrue("the session went on", run.isActive)
            assertEquals(LiveWay.Turns, d.now.value)
            assertEquals(listOf("spoken by the voice model", "said in turns"), s.chat)
            assertEquals(listOf(LiveWay.Turns.now), s.lines)
            assertEquals("the pick is kept", LiveWay.Turns, LiveWays.chosen(prefs.value))
            s.turnsStarted = CompletableDeferred()
            d.pick(LiveWay.Anytime)
            d.now.first { it == LiveWay.Anytime }
            assertEquals(listOf(LiveWay.Turns.now, LiveWay.Anytime.now), s.lines)
            run.cancel()
        }
    }

    /** The socket or the microphone of the way that is let go of fails as it closes. Seen on the emulator. */
    @Test fun aWayThatFailsAsItIsLetGoStillMoves() = runBlocking {
        val prefs = Prefs(FakePrefs(), PlainBox()).also { p -> p.update { home } }
        val s = Session(); val d = drive(prefs, s) { try { awaitCancellation() } finally { throw java.io.IOException("Socket closed") } }
        withTimeout(5_000) {
            val run = launch { d.run { s.lines += it } }
            d.now.first { it == LiveWay.Anytime }
            d.pick(LiveWay.Turns)
            s.turnsStarted.await()
            assertTrue("the session went on", run.isActive)
            assertEquals(listOf(LiveWay.Turns.now), s.lines)
            run.cancel()
        }
    }

    @Test fun aDropMovesToTurnsAndKeepsTheChoice() = runBlocking {
        val prefs = Prefs(FakePrefs(), PlainBox()).also { p -> p.update { home } }
        val s = Session(); val d = drive(prefs, s) { RtSwitch.Dropped }
        withTimeout(5_000) {
            val run = launch { d.run { s.lines += it } }
            s.turnsStarted.await()
            assertEquals(listOf(RtSwitch.Dropped.line), s.lines)
            assertEquals(LiveWay.Turns, d.now.value)
            assertEquals("a fall-back is no pick", LiveWay.Anytime, LiveWays.chosen(prefs.value))
            assertTrue(prefs.value.liveWays.isEmpty())
            run.cancel()
        }
    }

    @Test fun aPickOfTheWayThatRunsChangesNothing() = runBlocking {
        val prefs = Prefs(FakePrefs(), PlainBox()).also { p -> p.update { home } }
        val s = Session(); val d = drive(prefs, s)
        withTimeout(5_000) {
            val run = launch { d.run { s.lines += it } }
            d.now.first { it == LiveWay.Anytime }
            d.pick(LiveWay.Anytime)
            yield()
            assertFalse(s.anytimeEnded.isCompleted)
            assertTrue(s.lines.isEmpty())
            run.cancel()
        }
    }

    @Test fun whereTheLoopCannotRunTheDropIsTheEnd() = runBlocking {
        val prefs = Prefs(FakePrefs(), PlainBox()).also { p -> p.update { home } }
        val d = LiveDrive(prefs, { route }, { false }, { RtSwitch.NotStarted }, { fail("the loop ran") })
        assertEquals(RtSwitch.NotStarted, withTimeout(5_000) { d.run { } })
    }
}
