package app.caboose.ui

import app.caboose.agent.AgentEvent
import app.caboose.data.ModelServer
import app.caboose.net.Rh
import app.caboose.net.Silence
import app.caboose.realtime.RtProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * What Live waits for, in the small [line] under its words. It goes when the wait is over; a note of another kind that stands there by then stays.
 * One wait at a time: a word that comes [begun] is too late to be told.
 */
class LiveWait(private val line: MutableStateFlow<String>) {
    private var mine = ""
    private var begun = false

    @Synchronized fun starts() { over(); begun = false }
    @Synchronized fun says(words: String) { if (!begun && words.isNotBlank()) { mine = words; line.value = words } }
    @Synchronized fun over() { begun = true; clear() }
    private fun clear() { if (mine.isNotEmpty()) line.compareAndSet(mine, ""); mine = "" }

    /** An answer that is on its way: what the turn says of itself, until its first words. */
    @Synchronized fun hears(ev: AgentEvent) {
        when (ev) {
            is AgentEvent.Working -> if (ev.text == THINKING) clear() else says(ev.text)
            is AgentEvent.Quiet -> if (ev.silent) says(Silence.LINE) else clear()
            is AgentEvent.Steps, is AgentEvent.Gate -> clear()
            is AgentEvent.Text -> over()
            else -> {}
        }
    }

    /** Says [words] when the server states that it still loads [model]. The question is short and is asked beside the wait, never before it. */
    suspend fun loads(sv: ModelServer, model: String, words: String) {
        try { if (RtProbe.loads(Rh(sv).page(), model)) says(words) } catch (e: CancellationException) { throw e } catch (_: Exception) { /* The wait itself will find out what is wrong. */ }
    }

    companion object {
        const val VOICE = "Your server is loading the voice model. This can take a minute."
        const val CHAT = "Your server is loading the chat model. This can take a minute."
        private const val THINKING = "Thinking"
    }
}
