package app.caboose.surfaces

import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow

/** What a share, a text selection or a tile asks the chat to start with. The user reads it and sends it; nothing is sent here. */
data class Prefill(val text: String, val image: Uri?, val focus: Boolean, val id: Long = System.nanoTime(), val file: SharedFile? = null)

/** The private copy of a file that another app shared, with the name and type it had there. */
data class SharedFile(val uri: Uri, val name: String, val mime: String?)

object Handoff {
    const val ASK = "ask"
    const val SUMMARISE = "summarise"
    const val SAVE = "save"

    val pending = MutableStateFlow<Prefill?>(null)

    fun offer(p: Prefill) { pending.value = p }
    fun consume(p: Prefill) { pending.compareAndSet(p, null) }

    /** The draft a new chat starts with for each entry. Ask leaves a blank line for the question. */
    fun compose(mode: String, text: String): String {
        val t = text.trim()
        return when {
            t.isEmpty() -> ""
            mode == SUMMARISE -> "Summarise this:\n\n$t"
            mode == SAVE -> "Remember this:\n\n$t"
            else -> "$t\n\n"
        }
    }
}
