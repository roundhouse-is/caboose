package app.caboose.agent

import app.caboose.data.Message

/**
 * What a turn made besides its words, as rows of the chat it ran in. Live and a scheduled run have no thread on screen,
 * so without a row a picture could not be found again: the thread and Library both list messages.
 */
object MadeRows {
    /** Null for an event that leaves nothing behind. Role system keeps a "Remembered" note out of every replay. */
    fun row(ev: AgentEvent, conv: String, now: Long): Message? = when (ev) {
        is AgentEvent.Image -> Message(conversationId = conv, role = "assistant", content = ev.prompt, createdAt = now, kind = "image", mediaPath = ev.path, model = ev.model, made = ev.made)
        is AgentEvent.Remembered -> Message(conversationId = conv, role = "system", content = ev.text, createdAt = now, kind = "memory")
        else -> null
    }
}
