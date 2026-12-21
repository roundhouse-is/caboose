package app.caboose.agent

import app.caboose.data.Message
import app.caboose.net.Json
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A message that was picked or found to need the web has to be looked up. When it does not, the app searches, see [Agent]. An answer without one is then only left when searching failed or was not allowed. */
object SearchCheck {
    const val TOOL = "web_search"
    const val NOTE = "No web search was run for this answer."
    private val looksUp = setOf("web.search", "web.fetch", "browser.open", "browser.read", "research", "delegate")

    /** What to search for when the model did not say. A first message says it all; a later one may lean on those before it, so a model writes it out. */
    suspend fun query(rh: app.caboose.net.Rh, s: app.caboose.data.Settings, texts: List<String>, session: String, write: String = WRITE): String {
        val last = texts.lastOrNull().orEmpty().trim()
        if (texts.size < 2) return last.take(MAX_QUERY)
        val said = try { kotlinx.coroutines.withTimeoutOrNull(WAIT_MS) { rh.ask(Router.pick(Action.Background, s).model, write, texts.takeLast(4).joinToString("\n") { "- " + it.take(400) }, "$session.query", "interactive", 60, Tally(2_000)) } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        return tidy(said.orEmpty()).ifEmpty { last.take(MAX_QUERY) }
    }
    /** The place a weather question names, as said, or empty for where the user is. Asked even of one message, since the place is in it. */
    suspend fun place(rh: app.caboose.net.Rh, s: app.caboose.data.Settings, texts: List<String>, session: String): String {
        val said = try { kotlinx.coroutines.withTimeoutOrNull(WAIT_MS) { rh.ask(Router.pick(Action.Background, s).model, PLACE, texts.takeLast(4).joinToString("\n") { "- " + it.take(400) }, "$session.place", "interactive", 30, Tally(2_000)) } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        return placeOf(said.orEmpty())
    }
    internal fun placeOf(said: String): String = tidy(said).trimEnd('.').takeUnless { it.equals(HERE, ignoreCase = true) }.orEmpty().take(80)
    private const val HERE = "here"
    private const val PLACE = "These are a user's messages, oldest first. The last one asks about the weather. If it names the town, area or country it is about, reply with that place only, as written, with its country when the messages give it. If it is about where the user is, or names no place, reply with: here"

    internal fun tidy(s: String): String = s.lineSequence().map { it.trim().removePrefix("-").trim().trim('"', '`') }.firstOrNull { it.length >= 3 }.orEmpty().take(MAX_QUERY)
    private const val WRITE = "These are a user's messages, oldest first. Write one web search query that finds what the last one asks. Reply with the query only."
    /** The same for a report, which is given a question. */
    const val ASK = "These are a user's messages, oldest first. Write the one question that the last one wants researched. Reply with the question only, in the language of the last message."
    private const val MAX_QUERY = 300
    private const val WAIT_MS = 6_000L

    /** A server's own search tool counts too. Its label is `server/tool`. */
    private fun isSearch(s: ToolStep) = s.status == "done" && (s.name in looksUp || ('/' in s.name && "search" in s.name.substringAfter('/').lowercase()))

    /** The text answers to a Search message that no finished search stands behind. */
    fun missed(messages: List<Message>): Set<Long> {
        var search = false
        return buildSet {
            for (m in messages) {
                if (m.role == "user") search = Modes.searches(m.mediaPath)
                else if (search && m.role == "assistant" && m.kind == "text" && m.content.isNotBlank()) {
                    val steps = m.toolJson?.let { runCatching { Json.decodeFromString<List<ToolStep>>(it) }.getOrNull() }.orEmpty()
                    if (steps.none(::isSearch)) add(m.id)
                }
            }
        }
    }
}
