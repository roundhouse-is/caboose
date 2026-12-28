package app.caboose.agent

import app.caboose.data.Prefs
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.selects.select
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class OpenGate(
    val id: String,
    val chatId: String?,
    val chatTitle: String,
    val isRun: Boolean,
    val temporary: Boolean,
    val at: Long,
    val gate: AgentEvent.Gate,
)

/** Approvals that a reply is waiting for, by the job of that reply, so that a Stop outside the chat can end them too, and by id for Your turn. */
object Gates {
    private val open = ConcurrentHashMap<Job, AgentEvent.Gate>()
    private val openById = ConcurrentHashMap<String, OpenGate>()
    private val _openFlow = MutableStateFlow<List<OpenGate>>(emptyList())
    val openFlow: StateFlow<List<OpenGate>> = _openFlow

    private fun publish() {
        _openFlow.value = openById.values.sortedWith(compareBy({ it.at }, { it.id }))
    }

    /** Runs [show], which puts [gate] in front of the user, and waits for the answer. */
    suspend fun ask(
        gate: AgentEvent.Gate,
        chatId: String? = null,
        chatTitle: String = "",
        isRun: Boolean = false,
        temporary: Boolean = false,
        show: suspend () -> Unit,
    ): Boolean {
        val job = currentCoroutineContext().job
        val id = UUID.randomUUID().toString()
        val entry = OpenGate(id, chatId, chatTitle, isRun, temporary, System.currentTimeMillis(), gate)
        open[job] = gate
        openById[id] = entry
        publish()
        try {
            show()
            return gate.decide.await()
        } finally {
            open.remove(job, gate)
            if (openById.remove(id, entry)) publish()
        }
    }

    /** Resolves an open gate from Your turn. False when it was already answered or ended. */
    fun resolve(id: String, allow: Boolean, always: Boolean = false, prefs: Prefs? = null): Boolean {
        val entry = openById[id] ?: return false
        val g = entry.gate
        if (g.decide.isCompleted) {
            if (openById.remove(id, entry)) publish()
            return false
        }
        if (allow && (g.open || g.card != null && g.card.add() == null)) return false
        if (!allow) g.card?.close()
        if (allow && always && prefs != null && GateRule.canAlways(g.step.risk)) {
            val save = g.saves.ifEmpty { listOf(g.tool) }.filter { it.isNotBlank() }
            if (save.isNotEmpty()) prefs.update { it.copy(toolPerm = it.toolPerm + save.map { n -> n to "auto" }) }
        }
        g.answer = if (allow) Answer.Yes else Answer.No
        val ok = g.decide.complete(allow)
        if (openById.remove(id, entry)) publish()
        return ok
    }

    /** Debug seeding or unit tests: puts or removes an open gate directly. */
    fun put(entry: OpenGate) { openById[entry.id] = entry; publish() }
    fun drop(id: String) { if (openById.remove(id) != null) publish() }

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
