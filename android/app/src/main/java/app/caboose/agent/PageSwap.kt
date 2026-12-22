package app.caboose.agent

import app.caboose.data.Settings
import app.caboose.net.ToolCall
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The model's fetch of the same page the person asked to hear; the wish replaces it. */
internal object PageSwap {
    fun same(calls: List<ToolCall>, source: String): ToolCall? =
        if (source.isEmpty()) null else calls.firstOrNull { c ->
            c.name == WebPages.NAME && runCatching {
                val url = Json.parseToJsonElement(c.args).jsonObject["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                PageReading.samePage(url, source)
            }.getOrDefault(false)
        }

    /** At the end of a round: the wish that was decided, or the text held back while the model wrote. */
    suspend fun afterRound(
        first: FirstTool,
        calls: List<ToolCall>,
        text: StringBuilder,
        userTexts: List<String>,
        settings: Settings,
        session: String,
        tooled: Boolean,
        say: suspend (String) -> Unit,
    ): Pair<StringBuilder, List<ToolCall>> {
        val w = first.release() ?: return text to calls
        val source = if (w == Wish.Read) PageReading.address(userTexts.last()) else ""
        val same = same(calls, source)
        if (same != null) {
            // The wish wins over the model's fetch of the same page: one judged read and the player.
            return StringBuilder() to listOf(FirstTool.call(w, settings, userTexts, session, guardTool = same.name))
        }
        if (calls.isNotEmpty() || !tooled) {
            say(text.toString())
            return text to calls
        }
        // Some servers ignore a tool choice in the request, so the app makes the call the model left out.
        return StringBuilder() to listOf(FirstTool.call(w, settings, userTexts, session))
    }
}
