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

    /** Red while the next Live went one at a time without a word, and while Settings showed the model as if it would talk. */
    @Test fun aModelThatRefusedIsSaidInSettingsAndAtTheStartOfTheNextLive() = runBlocking {
        val lists = lists(home, chat, talk); val use = app.caboose.agent.Jobs.use(home, ModelJob.Live, lists)
        assertEquals("", ServerLogic.gone(home, ModelJob.Live, use, lists))
        RtRoutes.refuse(route, 0, app.caboose.realtime.RtTalk.TURNS_OFF)
        val line = "LFM3 Audio 2B did not start, so Live goes one at a time."
        assertEquals(line, ServerLogic.gone(home, ModelJob.Live, use, lists))
        assertEquals("another job says nothing of it", "", ServerLogic.gone(home, ModelJob.Tts, app.caboose.agent.Jobs.use(home, ModelJob.Tts, lists), lists))
        val prefs = Prefs(FakePrefs(), PlainBox()).also { p -> p.update { home } }; val s = Session()
        fun drive() = LiveDrive(prefs, { RtRoutes.pick(home, lists) }, { true }, { fail("it was asked again"); RtSwitch.NotStarted }, { s.turnsStarted.complete(Unit); awaitCancellation() }, { RtRoutes.refusedLine(home, lists) })
        withTimeout(5_000) {
            val run = launch { drive().run { s.lines += it } }
            s.turnsStarted.await(); run.cancelAndJoin()
            assertEquals(listOf(line), s.lines)
            // Somebody who wants one at a time is told nothing.
            prefs.update { LiveWays.choose(it, LiveWay.Turns) }; s.turnsStarted = CompletableDeferred()
            val second = launch { drive().run { s.lines += it } }
            s.turnsStarted.await(); second.cancelAndJoin()
            assertEquals(1, s.lines.size)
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

    @Test fun theLiveVoicePickIsStoredPerServerAndFollowsChatOnlyWhileUnset() {
        val disk = FakePrefs()
        val prefs = Prefs(disk, PlainBox()).also { p -> p.update { both } }
        val talk2 = RhModel("talk-2c", "text", "Talk 2C", false, realtime = true)
        val bothLists = mapOf(home.main.id to SavedList(listOf(chat, talk, talk2)), studio.id to SavedList(listOf(chat, talk2)))
        assertFalse("hidden when no list loaded", ServerLogic.shown(both, ModelJob.Live, emptyMap()))
        assertFalse("hidden when no realtime model exists", ServerLogic.shown(both, ModelJob.Live, mapOf(home.main.id to SavedList(listOf(chat)))))
        assertTrue(ServerLogic.shown(both, ModelJob.Live, bothLists))
        assertEquals(ModelJob.Live, ModelJob.entries[ModelJob.entries.indexOf(ModelJob.Tts) + 1])

        // While unset, Live voice follows Chat when Chat moves to studio.
        val chatOnStudio = prefs.value.choose(ModelJob.Chat, "auto", studio.id)
        assertEquals(studio.id, chatOnStudio.of(ModelJob.Live).id)

        // Explicit pick on home stays on home even when Chat moves to studio, and survives disk reload.
        prefs.update { it.choose(ModelJob.Live, "talk-2c", home.main.id) }
        val reloaded = Prefs(disk, PlainBox()).value
        assertEquals(home.main.id, reloaded.of(ModelJob.Live).id)
        assertEquals("talk-2c", reloaded.pick(ModelJob.Live).model)
        assertEquals(home.main.id, reloaded.choose(ModelJob.Chat, "auto", studio.id).of(ModelJob.Live).id)

        // Picking Chosen by Caboose on a second server keeps that server with automatic pick.
        prefs.update { it.choose(ModelJob.Live, "", studio.id) }
        assertEquals(studio.id, prefs.value.of(ModelJob.Live).id)
        assertEquals("", prefs.value.pick(ModelJob.Live).model)
        assertEquals(app.caboose.realtime.RtPicker.CHOSEN, ServerLogic.shows(ModelJob.Live, app.caboose.agent.Jobs.use(prefs.value, ModelJob.Live, bothLists), bothLists))

        // Picking Chosen by Caboose on the chat server removes the explicit entry.
        prefs.update { it.choose(ModelJob.Live, "", home.main.id) }
        assertNull(prefs.value.jobs[ModelJob.Live])

        // Chosen by Caboose is said only where there is one to choose. The model of another server is not taken without a word.
        val elsewhere = mapOf(home.main.id to SavedList(listOf(chat)), studio.id to SavedList(listOf(chat, talk2)))
        assertEquals("Not chosen", ServerLogic.shows(ModelJob.Live, app.caboose.agent.Jobs.use(prefs.value, ModelJob.Live, elsewhere), elsewhere))

        // Disappeared model falls back to the automatic pick with a quiet line.
        val pickedGone = home.choose(ModelJob.Live, "old-voice", home.main.id)
        val use = app.caboose.agent.Jobs.use(pickedGone, ModelJob.Live, mapOf(home.main.id to SavedList(listOf(chat, talk))))
        assertEquals("lfm3-audio-2b", use?.model)
        assertEquals("old-voice", use?.gone)
        assertEquals(app.caboose.realtime.RtPicker.CHOSEN, ServerLogic.shows(ModelJob.Live, use, mapOf(home.main.id to SavedList(listOf(chat, talk)))))
        assertEquals("old-voice is not listed. Using LFM3 Audio 2B for now.", ServerLogic.gone(pickedGone, ModelJob.Live, use, mapOf(home.main.id to SavedList(listOf(chat, talk)))))

        // Picker groups omit server headings with one server and show server name headings with multiple servers.
        val oneGroup = pickGroups(home, mapOf(home.main.id to SavedList(listOf(chat, talk.copy(probed = true)))), ModelJob.Live)
        assertEquals(listOf(""), oneGroup.map { it.heading })
        assertEquals(app.caboose.realtime.RtPicker.CHECKED, oneGroup.single().about["lfm3-audio-2b"])
        val twoGroups = pickGroups(both, bothLists, ModelJob.Live)
        assertEquals(listOf(home.main.name, studio.name), twoGroups.map { it.heading })
        assertEquals(app.caboose.realtime.RtPicker.LISTED, twoGroups.first().about["lfm3-audio-2b"])
    }

    @Test fun restartingLiveVoiceReopensTheActiveRealtimeSession() = runBlocking {
        val prefs = Prefs(FakePrefs(), PlainBox()).also { p -> p.update { home } }
        val talk2 = RhModel("talk-2c", "text", "Talk 2C", false, realtime = true)
        var current = RtRoute(home.main, talk)
        val started = mutableListOf<String>()
        val lines = mutableListOf<String>()
        val second = CompletableDeferred<Unit>()
        val d = LiveDrive(
            prefs,
            route = { current },
            turnsCan = { true },
            anytime = { r ->
                started += r.model.id
                if (started.size == 2) second.complete(Unit)
                awaitCancellation()
            },
            turns = { awaitCancellation() },
        )
        withTimeout(5_000) {
            val run = launch { d.run { lines += it } }
            d.now.first { it == LiveWay.Anytime }
            current = RtRoute(home.main, talk2)
            d.restart("Now using Talk 2C.")
            second.await()
            assertEquals(listOf("lfm3-audio-2b", "talk-2c"), started)
            assertEquals(listOf("Now using Talk 2C."), lines)
            assertEquals(LiveWay.Anytime, d.now.value)
            run.cancel()
        }
    }
}
