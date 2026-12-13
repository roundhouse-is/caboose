package app.caboose.agent

import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.selects.select
import java.util.concurrent.ConcurrentHashMap

/** Approvals that a reply is waiting for, by the job of that reply, so that a Stop outside the chat can end them too. */
object Gates {
    private val open = ConcurrentHashMap<Job, AgentEvent.Gate>()

    /** Runs [show], which puts [gate] in front of the user, and waits for the answer. */
    suspend fun ask(gate: AgentEvent.Gate, show: suspend () -> Unit): Boolean {
        val job = currentCoroutineContext().job
        open[job] = gate
        try { show(); return gate.decide.await() } finally { open.remove(job, gate) }
    }

    /** The user stopped what the reply [job] was doing. An approval it waits for is over with that. */
    fun stop(job: Job?) {
        val g = open[job ?: return] ?: return
        if (g.decide.isCompleted) return
        g.answer = Answer.Stopped; g.decide.complete(false)
    }

    /** For a reply without a screen: [ask] puts the question elsewhere. It is taken back when [gate] is answered another way. */
    suspend fun outside(gate: AgentEvent.Gate, ask: suspend () -> Answer) = coroutineScope {
        val a = async { ask() }
        select {
            a.onAwait { if (!gate.decide.isCompleted) { gate.answer = it; gate.decide.complete(it == Answer.Yes) } }
            gate.decide.onAwait { a.cancel() }
        }
    }
}
