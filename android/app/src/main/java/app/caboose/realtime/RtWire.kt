package app.caboose.realtime

import kotlinx.serialization.json.*

/** OpenAI's GA realtime events that Live sends. Roundhouse, OpenAI and llama.cpp take them over one WebSocket. */
object RtWire {
    const val PATH = "/v1/realtime"
    /** PCM16 mono, as OpenAI states it for the GA session. */
    const val RATE = 24_000
    /** 40 ms of sound in each append. */
    const val PART_MS = 40

    const val ASK = "ask"

    /**
     * How long a pause ends the person's turn. Roundhouse's server VAD defaults to 200 ms, which split one spoken sentence in the first
     * real run; 500 ms is OpenAI's default for server VAD. Sent, so that the turn does not depend on the server's default.
     */
    const val SILENCE_MS = 500

    /**
     * The one tool of every session: it hands the question to the chat model, which has the chat's tools and approvals. The voice model
     * talks, the chat model acts. The same bytes in both apps, see `realtime.json`.
     */
    val askTool: JsonObject = buildJsonObject {
        put("type", "function"); put("name", ASK)
        put("description", "Hand a request of the user to the chat model of this chat, which can act: the web, this phone, mail, the calendar, memory and the rest, and it asks the user first where that needs a yes. Call it only when the user asks for something that you cannot answer from the conversation and the background you were given, such as the date and the time. Never call it for small talk, or to guess what the user meant: ask the user. Call it once, with the whole request, and say its answer in your own words.")
        putJsonObject("parameters") {
            put("type", "object")
            putJsonObject("properties") { putJsonObject("question") { put("type", "string"); put("description", "The whole question, with what the user said that it needs") } }
            putJsonArray("required") { add("question") }
        }
    }

    fun sessionUpdate(c: RtConfig): JsonObject = buildJsonObject {
        put("type", "session.update")
        putJsonObject("session") {
            put("type", "realtime")
            put("instructions", c.instructions)
            putJsonArray("output_modalities") { add("audio") }
            putJsonObject("audio") {
                putJsonObject("input") {
                    putJsonObject("format") { put("type", "audio/pcm"); put("rate", c.rate) }
                    // The app asks for each answer itself, so that the time goes in after the person's words and before the answer.
                    putJsonObject("turn_detection") { put("type", "server_vad"); put("silence_duration_ms", SILENCE_MS); put("create_response", false) }
                    c.transcribe?.let { m -> putJsonObject("transcription") { put("model", m) } }
                }
                putJsonObject("output") { putJsonObject("format") { put("type", "audio/pcm"); put("rate", c.rate) } }
            }
            if (c.tools.isNotEmpty()) { put("tools", c.tools); put("tool_choice", "auto") }
        }
    }

    fun item(role: String, text: String): JsonObject = buildJsonObject {
        put("type", "conversation.item.create")
        putJsonObject("item") {
            put("type", "message"); put("role", role)
            putJsonArray("content") { addJsonObject { put("type", if (role == "user") "input_text" else "output_text"); put("text", text) } }
        }
    }

    /** A call the model wrote into its words: it goes into the conversation as if it had made it, so that its output has a call to answer. */
    fun functionCall(callId: String, name: String, arguments: String): JsonObject = buildJsonObject {
        put("type", "conversation.item.create")
        putJsonObject("item") { put("type", "function_call"); put("call_id", callId); put("name", name); put("arguments", arguments) }
    }

    /** The output of a call that the guard against runaway calls did not run. */
    const val NOT_RUN = "Not run: too many calls for one question. Call no tool now. Ask the user in one short sentence what they meant."
    /** The output of a call on words too few to act on. */
    const val FRAGMENT = "Not run: the user said only a fragment. Call no tool now. Answer in a few words, or ask the user to say more."
    /** Fewer words than this are a fragment: a filler or a sound, never a request to act on. */
    const val LEAST_WORDS = 2
    /** More calls than this in one turn are not run. */
    const val MOST_CALLS = 2

    fun callOutput(callId: String, output: String): JsonObject = buildJsonObject {
        put("type", "conversation.item.create")
        putJsonObject("item") { put("type", "function_call_output"); put("call_id", callId); put("output", output) }
    }

    fun responseCreate(toolsLeft: Boolean): JsonObject = buildJsonObject {
        put("type", "response.create")
        if (!toolsLeft) putJsonObject("response") { put("tool_choice", "none") }
    }

    fun truncate(itemId: String, ms: Long): JsonObject = buildJsonObject {
        put("type", "conversation.item.truncate"); put("item_id", itemId); put("content_index", 0); put("audio_end_ms", ms)
    }

    fun cancel(): JsonObject = buildJsonObject { put("type", "response.cancel") }

    fun append(pcm: ByteArray): String = buildJsonObject {
        put("type", "input_audio_buffer.append"); put("audio", java.util.Base64.getEncoder().encodeToString(pcm))
    }.toString()

    /** A chat tool, `{type, function: {name, description, parameters}}`, in the flat form of a realtime session. Other fields stay out. */
    fun tool(chat: JsonObject): JsonObject? {
        val f = chat["function"] as? JsonObject ?: return null
        val name = (f["name"] as? JsonPrimitive)?.contentOrNull ?: return null
        return buildJsonObject {
            put("type", "function"); put("name", name)
            f["description"]?.let { put("description", it) }
            f["parameters"]?.let { put("parameters", it) }
        }
    }

    /** A model's name for the screen: without the details in brackets at its end, such as the card or the engine it runs on. */
    fun shownName(name: String): String {
        var n = name.trim()
        while (true) n = bracketed.find(n)?.takeIf { it.range.first > 0 }?.let { n.substring(0, it.range.first) } ?: return n
    }
    private val bracketed = Regex("\\s+\\([^()]*\\)$")

    /**
     * The words of an answer that the person heard before they spoke over it: as much of [text] as [playedMs] is of [receivedMs], back
     * to the end of a whole word.
     */
    fun kept(text: String, playedMs: Long, receivedMs: Long): String {
        if (receivedMs <= 0) return ""
        if (playedMs >= receivedMs) return text.trim()
        val n = (text.length * playedMs / receivedMs).toInt()
        if (n >= text.length) return text.trim()
        if (text[n].isWhitespace()) return text.substring(0, n).trim()
        val space = (0 until n).lastOrNull { text[it].isWhitespace() } ?: -1
        return if (space <= 0) "" else text.substring(0, space).trim()
    }
}
