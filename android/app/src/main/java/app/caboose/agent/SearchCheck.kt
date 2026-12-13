package app.caboose.agent

import app.caboose.data.Message
import app.caboose.net.Json
import kotlinx.serialization.decodeFromString

/** Search mode is a hint to the model, not a forced call, so an answer may come without a search. */
object SearchCheck {
    const val NOTE = "No web search was run for this answer."
    private val looksUp = setOf("web.search", "web.fetch", "browser.open", "browser.read", "research", "delegate")

    /** A server's own search tool counts too. Its label is `server/tool`. */
    private fun isSearch(s: ToolStep) = s.status == "done" && (s.name in looksUp || ('/' in s.name && "search" in s.name.substringAfter('/').lowercase()))

    /** The text answers to a Search message that no finished search stands behind. */
    fun missed(messages: List<Message>): Set<Long> {
        var search = false
        return buildSet {
            for (m in messages) {
                if (m.role == "user") search = Modes.of(m.mediaPath) == Modes.SEARCH
                else if (search && m.role == "assistant" && m.kind == "text" && m.content.isNotBlank()) {
                    val steps = m.toolJson?.let { runCatching { Json.decodeFromString<List<ToolStep>>(it) }.getOrNull() }.orEmpty()
                    if (steps.none(::isSearch)) add(m.id)
                }
            }
        }
    }
}
