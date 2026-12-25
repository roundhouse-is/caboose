package app.caboose.agent

import app.caboose.data.ModelJob
import app.caboose.data.QueuedMessage

/** When a typed message waits, and which one goes next. Pure: the view model does the sending. */
object SendQueue {
    const val MAX = 5
    const val STALE_MS = 24 * 3_600_000L
    const val FULL = "5 messages are waiting. Send or cancel one first."
    const val NEEDS = "Needs the server."
    /** [server] is blank while there is only one. */
    fun needs(server: String) = if (server.isBlank()) NEEDS else "$server is not answering."

    /** These spend money or need you present, so they never queue. */
    val needsGateway = setOf("Image", "Audio", "Research")

    /** The job whose server a mode needs. */
    fun job(mode: String) = when (mode) { "Image" -> ModelJob.Images; "Audio" -> ModelJob.Tts; else -> ModelJob.Chat }

    fun stale(q: QueuedMessage, now: Long) = !q.agreed && now - q.typedAt > STALE_MS

    /** A new message waits when there is no gateway, or when this chat has messages ahead of it that will still go out. */
    fun waits(offline: Boolean, chat: List<QueuedMessage>, now: Long) = offline || chat.any { !stale(it, now) }

    /** The oldest message of the open chat that may go out by itself. One being edited holds its place and everything after it. */
    fun next(chat: List<QueuedMessage>, editing: Long?, now: Long): QueuedMessage? =
        chat.sortedBy { it.id }.firstOrNull { !stale(it, now) }?.takeIf { it.id != editing }

    data class Banner(val text: String, val open: String? = null)

    /**
     * The line above the composer, or null. [open] names another chat that holds waiting messages. [server] is set when one of several does not answer, [home] when it is
     * somebody's own computer, [by] names who answers in its place, and [says] is what a computer of the person says of itself. A message
     * that waits for it says so itself, and the line stays short: with large text on a small phone it would cover the chat.
     */
    fun banner(offline: Boolean, all: List<QueuedMessage>, chat: String?, server: String = "", home: Boolean = false, by: String = "", noInternet: Boolean = false, stillAway: Boolean = false, says: String = ""): Banner? {
        val other = all.firstOrNull { it.conversationId != chat }?.conversationId
        val away = all.count { it.conversationId != chat }
        val text = when {
            offline && noInternet -> "No internet." + if (all.isEmpty()) "" else " ${all.size} queued."
            offline && stillAway -> "Still not answering. Tried just now." + if (all.isEmpty()) "" else " ${all.size} queued."
            offline && says.isNotBlank() -> says + if (all.isEmpty()) "" else " ${all.size} queued."
            offline && home -> if (by.isBlank()) "Your computer is not answering." else "$by answers while your computer is away."
            offline -> (if (server.isBlank()) "OFFLINE" else "$server is not answering.") + if (all.isEmpty()) "" else (if (server.isBlank()) "." else "") + " ${all.size} queued."
            away > 0 -> "$away queued in another chat."
            else -> null
        }
        return text?.let { Banner(it, other) }
    }
}
