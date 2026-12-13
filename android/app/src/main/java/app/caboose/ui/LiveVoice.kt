package app.caboose.ui

import app.caboose.agent.CardText
import app.caboose.audio.Speakable
import app.caboose.audio.SpeechMaker
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/**
 * Says an answer in Live while it comes in, sentence by sentence. The answer never waits for the voice: the voice is far slower, and
 * a tag that says the words so far were thinking has to be read while the first of them are spoken. See [app.caboose.net.Thinking].
 */
internal class LiveVoice<T>(
    private val scope: CoroutineScope, private val words: () -> Speakable.Stream, private val maker: SpeechMaker<T>,
    private val play: suspend (String, T) -> Unit, private val failed: (Exception) -> Unit,
) {
    private val pending = StringBuilder()
    private var line = Line()
    /** Speak only once the answer is whole. For a model that has already written its thinking as if it were an answer. */
    var patient = false

    private inner class Line {
        val todo = Channel<String>(Channel.UNLIMITED)
        @Volatile var silent = false
        private val clean = words()
        val job = scope.launch {
            val sounds = Channel<Pair<String, T>>(2)
            launch { for ((s, sound) in sounds) play(s, sound) }
            // One failure is told and ends the speech of this turn: the rest would most likely fail too, each after a wait.
            try {
                for (s in todo) clean.of(s).takeIf { it.isNotEmpty() }?.let { c -> maker.make(c).forEach { sounds.send(spoken(s) to it) } }
                maker.check()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { silent = true; failed(e) } finally { sounds.close() }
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

    /** Stops at once and forgets what was not said yet. */
    suspend fun unsay() { pending.setLength(0); line.job.cancelAndJoin(); line = Line() }

    /** The answer is whole, so its last words are a sentence too. */
    fun last() = flush(true)

    /** Returns when all is said. False when the voice failed. */
    suspend fun end(): Boolean { line.todo.close(); line.job.join(); return !line.silent }
}
