package app.caboose.agent

import app.caboose.net.Decide
import app.caboose.net.Scored
import app.caboose.net.Word
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Quiet check before showing an approval card for a change-making tool, dropping calls the user's message did not ask for.
 * Shared vectors live in `ask-check.json`. Fails open on any missing, silent or unsure answer so Invariant 4 stays intact.
 */
object AskCheck {
    const val NAME = "asked"
    const val DROP_BELOW = 0.1
    const val WAIT_MS = 3_000L
    const val WORD_WAIT_MS = 5_000L
    const val QUESTION = "Did the user ask for or agree to this action? Answer yes if they asked for it, agreed to an offer of it, or gave details to do it. Answer no if their message is a greeting, plain chat, or did not ask for this action."
    const val SKIP_RESULT = "Skipped: the user's message did not ask for this action. Reply to the user in words without calling tools."

    fun questions(): JsonObject = buildJsonObject { put(NAME, Decide.noul(QUESTION)) }

    fun state(message: String, previous: String = "", tool: String, summary: String): JsonObject = buildJsonObject {
        put("message", message.take(1_500))
        val prev = previous.trim()
        if (prev.isNotEmpty()) put("previous", prev.take(800))
        put("tool", tool)
        put("summary", summary.take(600))
    }

    fun drop(scored: Scored): Boolean {
        val p = (scored as? Scored.Of)?.p(NAME) ?: return false
        return p < DROP_BELOW
    }

    fun drop(word: Word?): Boolean = word == Word.No

    suspend fun allow(
        message: String,
        previous: String = "",
        tool: String,
        summary: String,
        unrestrained: Boolean,
        decide: suspend (JsonObject, JsonObject, Long) -> Scored,
        word: suspend (String, String, Long) -> Word?,
    ): Boolean {
        if (message.isBlank()) return true
        val st = state(message = message, previous = previous, tool = tool, summary = summary)
        return when (val said = decide(questions(), st, WAIT_MS)) {
            is Scored.Of -> !drop(said)
            Scored.Silent -> true
            Scored.Missing, Scored.Unread -> if (!unrestrained) true else !drop(word(QUESTION, st.toString(), WORD_WAIT_MS))
        }
    }
}
