package app.caboose.agent

import app.caboose.data.Message

/**
 * Search and Phone are picked from the menu of the text box. They are hints to the model. When Search gets no search out of it, the app makes
 * the call, see [SearchCheck]. The hint rides at the tail of the newest user message, so the prompt prefix before it is the same bytes as without a mode. The mode itself is kept on the user message
 * (`mediaPath` is `mode:<name>`), which lets the tool set stay a pure function of the stored chat.
 */
object Modes {
    const val SEARCH = "search"
    const val PHONE = "phone"
    /** The app saw by itself that the message needs the web, see [Wish]. The answer is held to it like a pick, but the prompt and the tools stay as they are. */
    const val FOUND = "mode:web"

    private val hints = mapOf(
        SEARCH to "[Mode: search. Look it up with the search tool before answering and name your sources.]",
        PHONE to "[Mode: phone. The user wants something done on this phone. Use a phone tool if one fits. Ask before acting.]",
    )

    /** What a pick for the phone brings in. Each still asks through its own gate; a hint never skips one. */
    val phoneTools = listOf("calendar_add", "calendar_change", "alarm_set", "timer_set", "message_draft", "open_url")

    fun ref(mode: String) = "mode:$mode"
    fun of(mediaPath: String?): String? = mediaPath?.takeIf { it.startsWith("mode:") }?.removePrefix("mode:")?.takeIf { it in hints }

    /** Whether the answer to a message marked [mediaPath] needs a search behind it. */
    fun searches(mediaPath: String?) = of(mediaPath) == SEARCH || mediaPath == FOUND

    /** The tail text for a message sent in [mode], or nothing. */
    fun hint(mode: String?): String = hints[mode]?.let { "\n\n$it" }.orEmpty()

    /** Tools the chat's earlier mode sends asked for, the draw tool once there is an image to change, and the one that reads an attached file. Only grows as messages are added, like every other intent. */
    fun extra(history: List<Message>): Set<String> {
        val used = history.filter { it.role == "user" }.mapNotNull { of(it.mediaPath) }.toSet()
        // What a flavor adds goes before open_url: where the cap leaves one slot, it can do that job too.
        return buildSet { if (PHONE in used) addAll(phoneTools - "open_url" + app.caboose.automation.ScreenLane.phoneTools + "open_url"); if (SEARCH in used) add("web_fetch")
            if (history.any { it.role == "assistant" && it.kind == "image" }) add("image_generate")
            if (app.caboose.docs.DocTool.refs(history).isNotEmpty()) add(app.caboose.docs.DocTool.NAME) }
    }

    /** Filters mode-suggested tool names against temporary chat privacy switches. */
    fun filterExtra(extra: Set<String>, switches: TempChatSwitches?): Set<String> =
        if (switches == null) extra else extra.filterTo(LinkedHashSet()) { TempChat.allowsTool(it, switches) }
}
