package app.caboose.agent

import app.caboose.data.Message
import app.caboose.net.Json
import kotlinx.serialization.decodeFromString

/** Search mode asks the model to search. When it does not, the app searches, see [Agent]. An answer without one is then only left when searching failed or was not allowed. */
object SearchCheck {
    const val TOOL = "web_search"
    const val NOTE = "No web search was run for this answer."
    private val looksUp = setOf("web.search", "web.fetch", "browser.open", "browser.read", "research", "delegate")

    /** What to search for when the model did not say. A first message says it all; a later one may lean on those before it, so a small model writes it out. */
    suspend fun query(rh: app.caboose.net.Rh, s: app.caboose.data.Settings, texts: List<String>, session: String): String {
        val last = texts.lastOrNull().orEmpty().trim()
        if (texts.size < 2) return last.take(MAX_QUERY)
        val said = try { kotlinx.coroutines.withTimeoutOrNull(WAIT_MS) { rh.ask(Router.pick(Action.Background, s).model, WRITE, texts.takeLast(4).joinToString("\n") { "- " + it.take(400) }, "$session.query", "interactive", 60, Tally(2_000)) } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        return tidy(said.orEmpty()).ifEmpty { last.take(MAX_QUERY) }
    }
    internal fun tidy(s: String): String = s.lineSequence().map { it.trim().removePrefix("-").trim().trim('"', '`') }.firstOrNull { it.length >= 3 }.orEmpty().take(MAX_QUERY)
    private const val WRITE = "These are a user's messages, oldest first. Write one web search query that finds what the last one asks. Reply with the query only."
    private const val MAX_QUERY = 300
    private const val WAIT_MS = 6_000L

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
