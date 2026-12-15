package app.caboose.agent

import app.caboose.net.Silence
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Says on the screen when a request of a turn has gone silent, see [Silence]. */
object Quiet {
    suspend fun <T> watched(emit: suspend (AgentEvent) -> Unit, block: suspend () -> T): T = coroutineScope {
        val said = Channel<Boolean>(Channel.CONFLATED)
        val shows = launch { for (q in said) emit(AgentEvent.Quiet(q)) }
        try { withContext(Silence { said.trySend(it) }) { block() } } finally { said.close(); shows.join() }
    }
}
