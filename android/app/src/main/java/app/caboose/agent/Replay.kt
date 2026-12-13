package app.caboose.agent

import app.caboose.data.Message
import kotlinx.serialization.json.*

const val IMAGE_PLACEHOLDER = "[an image was shown]"
/** What a message with several takes of one prompt looks like to the model. It depends on the prompt only, so a take that arrives or is retried later never changes the bytes. */
fun tilesPlaceholder(prompt: String) = "[an image was shown, prompt: \"${prompt.take(160)}\"]"
/** Flat estimate for a replayed photo, so compaction is not late once images ride in the history. */
const val IMAGE_TOKENS = 1_000
const val IMAGE_PROMPT = "What is in this image?"

/**
 * The one place a user message with a photo is built, for the turn that sends it and for every replay
 * after it, so both produce the same bytes.
 */
fun userImageMessage(text: String, jpegBase64: String): JsonObject = buildJsonObject {
    put("role", "user")
    put("content", JsonArray(listOf(
        buildJsonObject { put("type", "text"); put("text", text.ifBlank { IMAGE_PROMPT }) },
        buildJsonObject { put("type", "image_url"); put("image_url", buildJsonObject { put("url", "data:image/jpeg;base64,$jpegBase64") }) },
    )))
}

/**
 * Stored messages as the wire sees them on every later turn.
 *
 * Reasoning text is never stored and never replayed: an assistant turn is `role` and `content` only, from
 * the first turn onward, so the prefix cannot change because a model happened to think.
 *
 * A photo is replayed with its image part, rebuilt from the saved file, whenever the chat's model can read
 * images ([keepImages]). A model that cannot gets [IMAGE_PLACEHOLDER] or the caption on every turn alike.
 * A file that is gone falls back to the same text, which is the only case where the bytes change.
 */
fun replayMessages(live: List<Message>, keepImages: Boolean, imageBase64: (String) -> String?): List<JsonObject> =
    live.map { m ->
        val b64 = if (keepImages && m.role == "user" && m.kind == "image" && m.mediaPath != null) imageBase64(m.mediaPath) else null
        b64?.let { userImageMessage(m.content, it) } ?: buildJsonObject {
            put("role", m.role)
            put("content", if (m.tiles != null) tilesPlaceholder(m.content) else m.content.ifBlank { if (m.kind == "image") IMAGE_PLACEHOLDER else "" })
        }
    }

/**
 * Which stored messages reach the model. Cards, memory chips and research jobs are role `system` and so never do:
 * the reply text carries the meaning, and a card must not change the prompt. Audio-mode clips are not chat turns.
 */
fun replayable(m: Message) = (m.role == "user" || m.role == "assistant") && m.kind != "error" && m.kind != "audio"
