package app.caboose.ui

import app.caboose.agent.DoneCheck
import app.caboose.agent.ToolStep
import app.caboose.data.Message
import app.caboose.realtime.Meant
import app.caboose.realtime.RtWire
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select

/**
 * What the person says after a pause, while Live one at a time works on their words already. Until something was changed or the answer
 * sounds, the new words join the first ones: the turn starts again with all of them. After that they are the next order. Nothing that was
 * said is dropped, but a remark that [meant] says is no request. The realtime way has the same rule in [app.caboose.realtime.RtTalk].
 */
internal class LiveMore(private val meant: suspend (asked: String, said: String) -> Meant, /** The turn changed something, or does it now. */ private val acted: () -> Boolean) {
    /** Somebody speaks, or it is not known yet what their words are for. The answer waits with its sound. */
    val talking = MutableStateFlow(false)
    /** The answer sounds. The phone would hear itself, so the microphone is shut until the end of the turn. */
    val sounded = MutableStateFlow(false)
    /**
     * No more is listened to for this order, and what somebody still says ends here: they spoke for [RtWire.WAIT_MS] into an answer that was ready,
     * or began the turn anew [MOST] times. A television in the room would else keep the answer back for ever.
     */
    val closed = MutableStateFlow(false)
    private val next = ArrayDeque<String>()
    /** What is worked on, once it is written down. */
    private var asked = CompletableDeferred("")
    /** How many began to speak whose words are not judged yet. */
    private var open = 0
    private var more: CompletableDeferred<String>? = null

    /** The next order that was said while another one was worked on. */
    @Synchronized fun next(): String? = next.removeFirstOrNull()
    /** The turn is stopped for the words that came: it runs again with all of them. */
    val joins get() = more?.isCompleted == true && !sounded.value && !acted()
    @Synchronized private fun later(words: String, first: Boolean = false) { if (first) next.addFirst(words) else next.addLast(words) }

    /** A talk begins, or its way of talking. */
    @Synchronized fun clear() { next.clear(); open = 0; more = null; talking.value = false; sounded.value = false; closed.value = false; asked = CompletableDeferred("") }
    @Synchronized fun began() { open++; talking.value = true }
    @Synchronized private fun over() { open = maxOf(0, open - 1); talking.value = open > 0 }
    /** The app itself says something, or takes something back: words from now on are the next order. */
    suspend fun sounds() { quiet(); sounded.value = true }
    /** Returns when nobody speaks any more, or they did for too long. What they said until then is judged first. */
    private suspend fun quiet() {
        if (withTimeoutOrNull(RtWire.WAIT_MS) { talking.first { !it } } != null) return
        closed.value = true
        withTimeoutOrNull(JUDGE_MS) { talking.first { !it } }
    }
    /** The app says something while a card waits. It listens on for the card. */
    suspend fun pause() { withTimeoutOrNull(RtWire.WAIT_MS) { talking.first { !it } } }
    /** The words that [began] was told of, blank when it was nothing. */
    suspend fun heard(words: String) {
        try {
            if (words.isBlank()) return
            // These may be written down before the first ones are.
            val first = asked.await()
            val what = if (first.isBlank()) Meant.MORE else meant(first, words)
            if (what == Meant.NOTHING) return
            val m = more
            // Words that call a change off come too late for it, so they are answered.
            if (first.isBlank() || m == null || sounded.value || acted() || !m.complete(if (what == Meant.OFF) "" else words)) later(words)
        } finally { over() }
    }

    /** Runs [turn] for the words of [first], which are still written down when this begins, and again for all the words when more of them come in time. */
    suspend fun run(first: suspend () -> String, turn: suspend (words: String, again: Boolean) -> Unit) {
        val said = CompletableDeferred<String>(); asked = said; sounded.value = false; closed.value = false
        var all = ""
        try { all = first() } finally { said.complete(all) }
        // They may have begun just before the end.
        if (all.isBlank()) { talking.first { !it }; return }
        var again = 0
        while (true) {
            val m = CompletableDeferred<String>().also { more = it }
            val words = coroutineScope {
                val job = launch { turn(all, again > 0) }
                select<String?> { m.onAwait { it }; job.onJoin { null } }.also { if (it != null) job.cancelAndJoin() }
            }
            more = null
            if (words == null) {
                talking.first { !it }
                if (m.isCompleted) m.await().takeIf { it.isNotEmpty() }?.let { later(it, first = true) }
                return
            }
            if (words.isEmpty()) return
            if (acted()) return later(words, first = true)
            all = "$all $words"; if (++again >= MOST) closed.value = true; asked = CompletableDeferred(all); sounded.value = false
        }
    }

    companion object {
        /** How long it waits after that until the words are written down and judged. */
        const val JUDGE_MS = 8_000L
        /** How many times words begin the turn anew. Later ones are the next order. */
        const val MOST = 4
        /** What answered the words of message [row], when they are answered anew. A turn that begins again has changed nothing, so nothing else goes. */
        fun stale(all: List<Message>, row: Long): List<Message> = all.filter { it.id > row && (it.role == "assistant" || it.kind == "ui") }
        /** A step of [steps] changed something, or runs and will. One that only reads can be done again. */
        fun acts(steps: List<ToolStep>) = DoneCheck.earlier(steps).isNotEmpty() || steps.any { it.status == "running" && it.risk != "read" }
    }
}
