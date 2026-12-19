package app.caboose.surfaces

import android.net.Uri
import app.caboose.ui.Paste
import kotlinx.coroutines.flow.MutableStateFlow

/** What a share, a text selection or a tile asks the chat to start with. The user reads it and sends it; nothing is sent here. */
data class Prefill(val text: String, val images: List<Uri> = emptyList(), val files: List<SharedFile> = emptyList(), /** A shared text that is too long for the text box. */ val pasted: String = "", val id: Long = System.nanoTime(), /** Came from the share sheet, so a single link offers a watch or a listing check. */ val shared: Boolean = false)

/** The private copy of a file that another app shared, with the name and type it had there. */
data class SharedFile(val uri: Uri, val name: String, val mime: String?) { val image get() = mime?.startsWith("image/") == true }

object Handoff {
    const val ASK = "ask"
    const val SUMMARISE = "summarise"
    const val SAVE = "save"

    val pending = MutableStateFlow<Prefill?>(null)

    fun offer(p: Prefill) { pending.value = p }
    fun consume(p: Prefill) { pending.compareAndSet(p, null) }

    /** What to say when [got] of the [shared] files could be opened and a message holds [max]. Null when nothing is missing. */
    fun missed(shared: Int, got: Int, max: Int): String? = when {
        got == minOf(shared, max) -> if (shared > max) "Up to $max files go into one message. The others were left out." else null
        shared == 1 -> "The shared file could not be opened."
        got == 0 -> "The shared files could not be opened."
        else -> "${minOf(shared, max) - got} of the shared files could not be opened."
    }

    /** A long text goes as a card, and the draft holds what to do with it. */
    fun start(mode: String, text: String, images: List<Uri> = emptyList(), files: List<SharedFile> = emptyList()): Prefill =
        if (!Paste.long(text)) Prefill(compose(mode, text), images, files, shared = true, id = System.nanoTime())
        else Prefill(when (mode) { SUMMARISE -> "Summarise this:"; SAVE -> "Remember this:"; else -> "" }, images, files, text, shared = true)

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

    /** A page comes as its address alone, and its title beside it. A file alone keeps its name and needs no title. */
    fun titled(title: String, text: String): String = title.trim().let { if (it.isEmpty() || text.isBlank() || it in text) text else "$it\n$text" }

    /** What was already being written stays, and what is shared comes after it. */
    fun after(draft: String, text: String): String = if (draft.isBlank()) text else if (text.isBlank()) draft else "${draft.trimEnd()}\n\n$text"
}
