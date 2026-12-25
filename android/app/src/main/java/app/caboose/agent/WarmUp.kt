package app.caboose.agent

import android.net.NetworkCapabilities.TRANSPORT_CELLULAR
import android.net.NetworkCapabilities.TRANSPORT_ETHERNET
import android.net.NetworkCapabilities.TRANSPORT_WIFI
import app.caboose.net.ChatEvent
import app.caboose.net.Rh
import app.caboose.net.RhException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

/**
 * While somebody types, the model on their own computer reads what is already certain about the next request, so that only the message is
 * left when it comes. [running] are the answers being written in any chat: they go first, always.
 */
class WarmUp(private val scope: CoroutineScope, private val running: StateFlow<List<Any>>, private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private var job: Job? = null
    private var done: Any? = null
    private var since = 0L

    /** [key] is the state of the chat. The same one is read once, and again after a break, when the model may be gone. */
    fun start(key: Any, read: suspend () -> Unit) {
        if (key == done && (job?.isActive == true || now() - since < KEEPS_MS) || running.value.isNotEmpty()) return
        job?.cancel(); done = key
        job = scope.launch {
            val mine = launch { try { read() } catch (e: CancellationException) { throw e } catch (_: Exception) { /* The message itself will find out, and say so. */ } }
            val others = launch { running.first { it.isNotEmpty() }; mine.cancel() }
            mine.join(); others.cancelAndJoin(); since = now()
            // What was cut short is worth another try, once there is something typed again.
            if (mine.isCancelled && done == key) done = null
        }
    }
    fun stop() { if (job?.isActive == true) done = null; job?.cancel() }

    companion object {
        /** Ollama puts a model away after five minutes without a question. */
        private const val KEEPS_MS = 4 * 60_000L

        /** Not on mobile data, also when a VPN runs over it. [has] asks for a `NetworkCapabilities.TRANSPORT`. */
        fun free(has: (Int) -> Boolean) = has(TRANSPORT_WIFI) || has(TRANSPORT_ETHERNET) || !has(TRANSPORT_CELLULAR)

        /**
         * Sends [front], which is the system prompt and the chat so far, for an answer of one token. A chat that has begun ends with a stand-in
         * message. A new one does not: Qwen3.5 can go back to a few points of what it read and no others, and the end of the tools is one only
         * if nothing follows them.
         */
        suspend fun read(rh: Rh, model: String, front: List<JsonObject>, tools: JsonArray?, session: String, heard: (ChatEvent) -> Unit = {}) {
            suspend fun ask(m: List<JsonObject>) = rh.chat(model, JsonArray(m), tools, session, intent = Rh.WARM, maxTokens = 1) { heard(it) }
            if (front.size == 1) try { return ask(front) } catch (e: RhException) { if (e.code in setOf(401, 403)) throw e }
            ask(front + buildJsonObject { put("role", "user"); put("content", ".") })
        }
    }
}
