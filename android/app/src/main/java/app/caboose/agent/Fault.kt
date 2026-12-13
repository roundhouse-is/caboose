package app.caboose.agent

import app.caboose.data.Message

/** The row that says why a turn has no answer, or only part of one. It comes after what was kept, so Try again is at the end. */
object Fault {
    /** Kept in the otherwise unused `mediaPath` of an error row: part of an answer stands above it. */
    const val CUT = "cut"

    fun row(chat: String, e: Throwable, partial: Boolean) = row(chat, e.message ?: "Something went wrong.", partial)
    fun row(chat: String, why: String, partial: Boolean) =
        Message(conversationId = chat, role = "assistant", content = why, createdAt = System.currentTimeMillis(), kind = "error", mediaPath = if (partial) CUT else null)

    fun title(m: Message) = if (m.mediaPath == CUT) "Cut off" else "Did not run"

    /** Why an answer that has words is not whole, from the gateway's finish reason, or null when it is. */
    fun cut(finish: String?): String? = when (finish) {
        "length" -> "The answer reached the length limit of this model."
        "content_filter" -> "A filter on the server stopped the answer."
        else -> null
    }

    fun empty(finish: String?): String =
        if (finish == "length") "The model reached its length limit before it wrote an answer." else cut(finish) ?: "The model sent an empty answer."
}
