package app.caboose.agent

import app.caboose.data.Message
import app.caboose.data.TurnLog
import kotlinx.serialization.json.*

const val IMAGE_PLACEHOLDER = "[an image was shown]"
/** Flat estimate for a replayed photo, so compaction is not late once images ride in the history. */
const val IMAGE_TOKENS = 1_000
private const val DRAWN_CHARS = 600
const val IMAGE_PROMPT = "What is in this image?"
/** With a photo whose words stand with a later one. A question here would be answered too. */
private const val MORE_PHOTOS = "This picture belongs to the next message."

/**
 * The one place a user message with a photo is built, for the turn that sends it and for every replay
 * after it, so both produce the same bytes.
 */
fun userImageMessage(text: String, base64: String): JsonObject = buildJsonObject {
    put("role", "user")
    put("content", JsonArray(listOf(
        buildJsonObject { put("type", "text"); put("text", text.ifBlank { IMAGE_PROMPT }) },
        buildJsonObject { put("type", "image_url"); put("image_url", buildJsonObject { put("url", "data:image/${if (base64.startsWith("iVBOR")) "png" else "jpeg"};base64,$base64") }) },
    )))
}

/**
 * Stored messages as the wire sees them on every later turn.
 *
 * An assistant turn is `role` and `content`, and the reasoning_content that the model streamed when its turn kept it, see
 * [callMessage]. It is there from the first turn onward, so the prefix cannot change because a model happened to think.
 *
 * A photo is replayed with its image part, rebuilt from the saved file, whenever the chat's model can read
 * images ([keepImages]). A model that cannot gets [IMAGE_PLACEHOLDER] or the caption on every turn alike.
 * A file that is gone falls back to the same text, which is the only case where the bytes change.
 *
 * Two answers to one message are both replayed, in their order, as one assistant message that names the model of the second. Nobody has
 * to say which one the chat goes on from, and the next message can be about either. An answer is only ever added at the end of the
 * chat, before its first replay, so no bytes that were sent change.
 *
 * A picture the assistant drew is replayed as the tool call that draws one. As text of the assistant it taught the chat
 * model to answer "make the hat red" with that text in place of a call. It depends on the prompt and the order of the
 * messages only, so a take that arrives or is tried again later never changes the bytes.
 */
fun replayMessages(live: List<Message>, keepImages: Boolean, imageBase64: (String) -> String?): List<JsonObject> = replayMessages(live, keepImages, emptyMap(), true, imageBase64)

/**
 * [log] holds what else was sent in a turn, by the id of its user message: the tail of that message and the tool rounds before the
 * answer. They are replayed as they were sent. A turn without a row, from before they were kept or since cut, replays its words only.
 * Without [calls], for a model that takes no tools, the rounds are left out and the answer carries all the words it has in the thread.
 */
fun replayMessages(live: List<Message>, keepImages: Boolean, log: Map<Long, TurnLog>, calls: Boolean, imageBase64: (String) -> String?): List<JsonObject> {
    val out = mutableListOf<JsonObject>()
    var turn: KeptTurn? = null
    var open = false
    fun close() { if (open) out += buildJsonObject { put("role", "assistant"); put("content", KeptTurn.CUT) }; open = false }
    live.forEachIndexed { i, m ->
        if (m.role == "user") {
            close()
            val row = log[m.id]?.takeIf { m.id > 0 }
            out += wire(live, i, m, keepImages, imageBase64).map { withTail(it, row?.tail.orEmpty()) }
            turn = if (calls) row?.let { KeptTurn.decode(it.rounds) } else null
            turn?.let { t -> t.rounds.forEach { out += it.wire(keepImages, imageBase64) }; open = true }
            return@forEachIndexed
        }
        // The call that drew it is among the rounds.
        if (m.kind == "image" && turn?.drew == true) return@forEachIndexed
        if (open && m.kind == "text") { open = false; out += buildJsonObject { put("role", "assistant"); put("content", turn!!.rest(m.content).ifBlank { KeptTurn.CUT }); if (turn!!.thought.isNotEmpty()) put("reasoning_content", turn!!.thought) }; return@forEachIndexed }
        val by = if (m.kind == "text") AnswerTag.added(m.mediaPath) else null
        // An added answer joins the one before it: some chat templates refuse two assistant messages in a row.
        val first = out.lastOrNull()?.takeIf { by != null && m.content.isNotBlank() && it["role"] == JsonPrimitive("assistant") && "tool_calls" !in it }
        if (first == null) { out += wire(live, i, m, keepImages, imageBase64); return@forEachIndexed }
        val had = first["content"]?.jsonPrimitive?.content.orEmpty()
        out[out.lastIndex] = buildJsonObject { put("role", "assistant"); put("content", if (had.isBlank()) m.content else "$had\n\n[The same message was also answered by another model, $by:]\n\n${m.content}") }
    }
    close()
    return out
}

/** A saved photo for [replayMessages], or null when it is gone. */
fun photo64(path: String): String? = runCatching { java.util.Base64.getEncoder().encodeToString(app.caboose.vision.ImageMeta.strip(java.io.File(path).readBytes())) }.getOrNull()

private fun wire(live: List<Message>, i: Int, m: Message, keepImages: Boolean, imageBase64: (String) -> String?): List<JsonObject> {
    if (m.role == "assistant" && m.kind == "image") return if (ServicePicture.isService(m.made)) emptyList() else drawnMessages(i, m.content, live.getOrNull(i + 1)?.role != "assistant")
    val b64 = if (keepImages && m.role == "user" && m.kind == "image" && m.mediaPath != null) imageBase64(m.mediaPath) else null
    // Photos sent together have one time.
    val more = m.content.isBlank() && live.getOrNull(i + 1)?.let { it.role == "user" && it.createdAt == m.createdAt } == true
    val content = if (m.role == "user") LiveText.shown(m.content) else m.content
    return listOf(b64?.let { userImageMessage(if (more) MORE_PHOTOS else m.content, it) } ?: buildJsonObject {
        put("role", m.role)
        put("content", content.ifBlank { if (m.kind == "image") IMAGE_PLACEHOLDER else "" })
    })
}

/** [last] adds the short answer that some chat templates need between a tool result and the next user message. */
private fun drawnMessages(i: Int, prompt: String, last: Boolean): List<JsonObject> = listOfNotNull(
    buildJsonObject {
        put("role", "assistant"); put("content", "")
        put("tool_calls", JsonArray(listOf(buildJsonObject {
            put("id", "drawn_$i"); put("type", "function")
            put("function", buildJsonObject { put("name", "image_generate"); put("arguments", buildJsonObject { put("prompt", prompt.take(DRAWN_CHARS)) }.toString()) })
        })))
    },
    buildJsonObject { put("role", "tool"); put("tool_call_id", "drawn_$i"); put("content", "The image was created and shown to the user.") },
    if (last) buildJsonObject { put("role", "assistant"); put("content", "Here is the image.") } else null,
)

/**
 * Which stored messages reach the model. Cards, memory chips and research jobs are role `system` and so never do:
 * the reply text carries the meaning, and a card must not change the prompt. Audio-mode clips are not chat turns.
 */
fun replayable(m: Message) = (m.role == "user" || m.role == "assistant") && m.kind != "error" && m.kind != "audio"
