package app.caboose.agent

import app.caboose.data.Message
import app.caboose.data.TurnLogDao
import kotlinx.serialization.json.*

/**
 * The messages of a request, for the turn that sends it and for the [WarmUp] before it. Both must take them from here: a server finds
 * again what it has read only while every byte is the same. [live] is the chat since its summary, with [calls] as [replayMessages] wants it.
 */
class Front(private val system: String, private val live: List<Message>, private val photos: Boolean, private val log: KeptLog, private val calls: Boolean, private val photo: (String) -> String? = ::photo64) {
    /** The system prompt and the chat so far. For a warm-up that is all, because the next message is not written yet. */
    fun messages(): List<JsonObject> = listOf(buildJsonObject { put("role", "system"); put("content", system) }) +
        // Reasoning comes back from the row of its turn and a photo keeps its image part, so replays match what was sent.
        replayMessages(live, photos, log.byId, calls, photo)

    /** The same with the newest message as it goes out: [lastUser] has its photo, and [tail] what changes from turn to turn. That rides there only, so nothing before it ever changes. */
    suspend fun request(lastUser: JsonElement?, tail: suspend () -> String): List<JsonElement> {
        val out = messages().toMutableList<JsonElement>()
        if (lastUser != null) out[out.lastIndex] = lastUser
        if (out.size > 1) out[out.lastIndex] = withTail(out.last().jsonObject, tail())
        return out
    }

    companion object {
        /** What tools said before. In a warm-up the newest message in [history] has its answer already, so nothing is left out for it, and nothing is written. */
        fun log(dao: TurnLogDao, chat: String, history: List<Message>, b: Budget, keeps: Boolean, warm: Boolean) =
            KeptLog(dao, chat, if (warm) 0 else history.lastOrNull { it.role == "user" }?.id ?: 0, b, keeps = keeps && !warm)
    }
}
