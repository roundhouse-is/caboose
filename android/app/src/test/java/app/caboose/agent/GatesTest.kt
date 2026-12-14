package app.caboose.agent

import app.caboose.browser.Browser
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** A Stop outside the chat ends the approval the stopped reply waits for, and no other. */
@OptIn(ExperimentalCoroutinesApi::class)
class GatesTest {
    private fun gate() = AgentEvent.Gate(ToolStep("1", "alarm.set", "{}", "waiting"), "Set an alarm", CompletableDeferred())

    @Test fun theBrowsersStopAnswersTheWaitingApproval() = runTest {
        val gate = gate(); val shown = CompletableDeferred<Unit>()
        val reply = async { Browser.begin(currentCoroutineContext().job); Gates.ask(gate) { shown.complete(Unit) } }
        shown.await(); Browser.of(reply)!!.stop()
        assertEquals(false, withTimeoutOrNull(1_000) { reply.await() }); assertEquals(Answer.Stopped, gate.answer)
        reply.cancel()
    }

    @Test fun anotherReplyKeepsItsQuestion() = runTest {
        val gate = gate(); val shown = CompletableDeferred<Unit>()
        val reply = async { Gates.ask(gate) { shown.complete(Unit) } }
        shown.await(); Gates.stop(Job()); Gates.stop(null)
        assertFalse(gate.decide.isCompleted)
        gate.decide.complete(true); assertTrue(reply.await())
    }

    /** A scheduled run asks in a notification, which has to go when Stop answered first. */
    @Test fun aQuestionAskedElsewhereIsTakenBack() = runTest {
        val gate = gate(); val asked = CompletableDeferred<Unit>(); var gone = false
        val reply = async { Gates.ask(gate) { Gates.outside(gate) { asked.complete(Unit); try { awaitCancellation() } finally { gone = true } } } }
        asked.await(); Gates.stop(reply)
        assertFalse(reply.await()); assertTrue(gone); assertEquals(Answer.Stopped, gate.answer)
    }

    @Test fun anAnswerFromElsewhereIsPassedOn() = runTest {
        val late = gate(); assertFalse(Gates.ask(late) { Gates.outside(late) { Answer.Late } }); assertEquals(Answer.Late, late.answer)
        val yes = gate(); assertTrue(Gates.ask(yes) { Gates.outside(yes) { Answer.Yes } })
    }
}
