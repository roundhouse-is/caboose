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
     * The one tool of a session whose model takes no tools, or whose window has no room for the chat's: it hands the question to the chat
     * model, which has them all. The same bytes in both apps, see `realtime.json`.
     */
    val askTool: JsonObject = buildJsonObject {
        put("type", "function"); put("name", ASK)
        put("description", "Ask the chat model of this chat, which can use all of its tools: the web, this phone, mail, the calendar, memory and the rest. Use it for anything you cannot answer from the conversation alone. It asks the user first where a tool needs that. Say its answer to the user in your own words.")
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
                    putJsonObject("turn_detection") { put("type", "server_vad") }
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
