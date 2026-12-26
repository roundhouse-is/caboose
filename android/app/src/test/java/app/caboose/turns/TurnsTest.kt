package app.caboose.turns

import app.caboose.agent.ToolStep
import app.caboose.documents.DocLive
import app.caboose.ui.LiveTurn
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TurnsTest {
    private val told = mutableListOf<Pair<String?, End?>>()
    private fun TestScope.book() = TurnBook(backgroundScope) { told += it.chat to it.end }

    @Test fun `two chats answer at once and each is found by its chat`() = runTest {
        val b = book(); val one = Turn(chat = "a"); val two = Turn(chat = "b")
        val go = CompletableDeferred<Unit>()
        b.start(one) { go.await() }; b.start(two) { awaitCancellation() }
        runCurrent()
        assertSame(one, b.of("a")); assertSame(two, b.of("b")); assertTrue(one.busy)
        go.complete(Unit); runCurrent()
        assertNull(b.of("a")); assertFalse(one.busy); assertSame(two, b.of("b"))
    }

    @Test fun `a temporary chat is never found by its id`() = runTest {
        val b = book(); b.start(Turn(temporary = true, chat = "t")) { awaitCancellation() }
        runCurrent()
        assertNull(b.of("t")); assertEquals(1, b.running.value.size)
    }

    @Test fun `a second answer in the same chat is listed once and the first one's end does not drop it`() = runTest {
        val b = book(); val t = Turn(chat = "a")
        b.start(t) { }; b.start(t) { awaitCancellation() }
        runCurrent()
        assertEquals(listOf(t), b.running.value)
    }

    @Test fun `only an end is told, and also when Android ends the work`() = runTest {
        val b = book()
        b.start(Turn(chat = "plain")) { }
        val t = Turn(chat = "a"); b.start(t) { t.end = End.Ready }
        val u = Turn(chat = "b"); b.start(u) { try { awaitCancellation() } finally { u.end = End.Cut } }
        runCurrent(); b.stopAway(::SystemStop); runCurrent()
        assertEquals(listOf("a" to End.Ready, "b" to End.Cut), told)
    }

    @Test fun `the end of an earlier answer is not told again`() = runTest {
        val b = book(); val t = Turn(chat = "a")
        b.start(t) { t.end = End.Ready }; runCurrent(); b.start(t) { }; runCurrent()
        assertEquals(1, told.size)
    }

    @Test fun `stop leaves the answer on screen alone`() = runTest {
        val b = book(); val here = Turn(chat = "a"); val there = Turn(chat = "b")
        b.start(here) { awaitCancellation() }; b.start(there) { awaitCancellation() }; b.show(here)
        runCurrent(); b.stopAway(::SystemStop); runCurrent()
        assertTrue(here.busy); assertFalse(there.busy)
    }

    @Test fun `turning the phone does not count as leaving`() = runTest {
        val b = book(); val t = Turn(chat = "a"); b.show(t)
        val seen = mutableListOf<Boolean>()
        backgroundScope.launch { b.away(t).collect { seen += it } }
        runCurrent(); b.hide(t); advanceTimeBy(400); b.show(t); advanceUntilIdle(); advanceTimeBy(5_000)
        assertEquals(listOf(false), seen)
        b.hide(t); advanceTimeBy(TurnBook.GRACE_MS + 1)
        assertEquals(listOf(false, true), seen)
    }

    @Test fun `an answer that ends in sight is known at once`() = runTest {
        val b = book(); val t = Turn(chat = "a"); b.show(t)
        assertFalse(b.away(t).first()); assertEquals(0, currentTime)
        b.show(Turn(chat = "b"))
        assertTrue(b.away(t).first())
    }

    @Test fun `a screen that goes does not hide the chat that took its place`() = runTest {
        val b = book(); val old = Turn(); val new = Turn()
        b.show(old); b.show(new); b.hide(old)
        assertSame(new, b.seen.value)
    }

    @Test fun thePhoneMaySleepOnlyWhenNoPartGoesOn() {
        val you = app.caboose.browser.Mode.Waiting; val runs = app.caboose.browser.Mode.Running; val line = app.caboose.browser.Mode.Queued
        assertTrue(Notes.still(listOf(you), 0)); assertTrue(Notes.still(listOf(you, line), 2)); assertFalse(Notes.still(listOf(you, runs), 2))
        assertFalse("a part without a page thinks or reads", Notes.still(listOf(you, line), 3)); assertFalse(Notes.still(emptyList(), 0))
    }
    @Test fun `a locked screen gets no chat name`() {
        assertEquals(Note("Answer ready", "Trip to Oslo", "Answer ready"), Notes.ended(End.Ready, "Trip to Oslo"))
        assertEquals("", Notes.ended(End.Ready, null).text)
        assertEquals("Waiting for your OK", Notes.working(2, waits = true))
    }

    @Test fun `what is shown of an answer starts empty`() { assertNull(Turn().live.value); assertTrue(LiveTurn().onlyWorking) }

    @Test fun `after each step the line says again what is waited for`() {
        fun step(status: String) = listOf(ToolStep("1", "chats", "{}", status))
        val start = LiveTurn(working = LiveTurn.THINKING).said("Thinking about the document"); assertEquals("Thinking about the document", start.line)
        assertEquals("a step that is there from the start changes nothing", start.line, start.stepped(step("done")).line)
        val runs = start.copy(text = "Let me look.", working = "").stepped(step("running")); assertEquals("", runs.line)
        val noted = runs.said("Drawing"); assertEquals("the step says it itself", "", noted.line)
        val after = noted.stepped(step("done")); assertEquals("Thinking about the document", after.line); assertFalse(after.onlyWorking)
        assertEquals("it is written now", LiveTurn.THINKING, after.wrote(DocLive("1.0", "Owls", text = "x")).stepped(step("running")).stepped(step("done")).line)
        assertEquals("", start.stepped(step("waiting")).line); assertEquals(LiveTurn.THINKING, LiveTurn().stepped(step("waiting")).stepped(step("denied")).line)
    }

    @Test fun `a text has ended when a step came after it, and goes on when it grows`() {
        val row = LiveTurn(text = "| Oak | 7 €"); assertFalse(row.ended)
        val at = row.stepped(listOf(ToolStep("1", "chats", "{}", "running"))); assertTrue(at.ended); assertTrue(at.stepped(listOf(ToolStep("1", "chats", "{}", "done"))).ended)
        assertFalse(at.copy(text = row.text + "\n| Elm").ended)
    }

    @Test fun `only an answer that began is told, and only a whole one is ready`() {
        assertEquals(End.Ready, End.of(some = true, whole = true, cut = false))
        assertEquals(End.Cut, End.of(some = true, whole = true, cut = true)); assertEquals(End.Cut, End.of(some = true, whole = false, cut = true))
        // Stopped by the user, and one that failed before its first word.
        assertNull(End.of(some = true, whole = false, cut = false)); assertNull(End.of(some = false, whole = false, cut = true))
    }

    @Test fun `a drawing has no words and is told all the same`() {
        val t = Turn(chat = "a"); t.end = End.Ready; t.told(some = false, whole = false, cut = false)
        assertEquals(End.Ready, t.end)
    }
}
