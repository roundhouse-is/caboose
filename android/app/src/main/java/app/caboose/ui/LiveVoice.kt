package app.caboose.ui

import app.caboose.agent.CardText
import app.caboose.audio.Speakable
import app.caboose.audio.SpeechMaker
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Says an answer in Live while it comes in, sentence by sentence. The answer never waits for the voice: the voice is far slower, and
 * a tag that says the words so far were thinking has to be read while the first of them are spoken. See [app.caboose.net.Thinking].
 */
internal class LiveVoice<T>(
    private val scope: CoroutineScope, private val words: () -> Speakable.Stream, private val maker: SpeechMaker<T>,
    private val play: suspend (String, T) -> Unit, private val failed: (Exception) -> Unit,
    private val close: (T) -> Unit = {},
) {
    private val pending = StringBuilder()
    private var line = Line()
    /** Speak only once the answer is whole. For a model that has already written its thinking as if it were an answer. */
    var patient = false

    private inner class Line {
        val todo = Channel<String>(Channel.UNLIMITED)
        @Volatile var silent = false
        private val told = AtomicBoolean(false)
        private val clean = words()
        val job = scope.launch {
            val sounds = Channel<Pair<String, T>>(1, onUndeliveredElement = { close(it.second) })
            val producer = coroutineContext[Job]
            val player = launch {
                try {
                    for ((s, sound) in sounds) {
                        try {
                            play(s, sound)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            silent = true
                            if (told.compareAndSet(false, true)) failed(e)
                            sounds.cancel()
                            producer?.cancel()
                            return@launch
                        } finally {
                            close(sound)
                        }
                    }
                } finally {
                    sounds.cancel()
                }
            }
            // One failure is told and ends the speech of this turn: the rest would most likely fail too, each after a wait.
            try {
                for (s in todo) clean.of(s).takeIf { it.isNotEmpty() }?.let { c ->
                    val made = maker.make(c)
                    for ((i, item) in made.withIndex()) {
                        try {
                            sounds.send(spoken(s) to item)
                        } catch (e: Throwable) {
                            for (j in i until made.size) close(made[j])
                            throw e
                        }
                    }
                }
                maker.check()
                sounds.close()
                player.join()
            } catch (e: CancellationException) {
                sounds.cancel()
                throw e
            } catch (e: Exception) {
                silent = true
                if (told.compareAndSet(false, true)) failed(e)
                sounds.cancel()
            }
        }
    }

    fun add(text: String) { pending.append(text); if (!patient) flush(false) }

    private fun flush(done: Boolean) {
        val (text, free) = CardText.sayable(pending.toString(), done)
        if (text.length != pending.length) { pending.setLength(0); pending.append(text) }
        var left = free
        while (left > 0) {
            val cut = minOf(left, breath(pending.substring(0, left), done))
            if (cut <= 0) break
            left -= cut
            line.todo.trySend(pending.substring(0, cut).trim()); pending.delete(0, cut)
        }
    }

    /** Returns when the sentences so far are said. What is held back stays held back. */
    suspend fun drain() { if (!patient) flush(true); val was = line; line = Line(); was.todo.close(); was.job.join() }

    /** Stops at once and forgets what was not said yet. */
    suspend fun unsay() { pending.setLength(0); line.job.cancelAndJoin(); line = Line() }

    /** The answer is whole, so its last words are a sentence too. */
    fun last() = flush(true)

    /** Returns when all is said. False when the voice failed. */
    suspend fun end(): Boolean { line.todo.close(); line.job.join(); return !line.silent }
}
