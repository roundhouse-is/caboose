package app.caboose.agent

import app.caboose.data.Message
import app.caboose.net.Service

/**
 * Which model was asked for an answer, kept in the otherwise unused `mediaPath` of a text answer. `think:` marks one that Think harder
 * added, and `also:server|model` one that Ask another model added.
 */
object AnswerTag {
    fun by(model: String) = "by:$model"
    fun think(model: String) = "think:$model"
    fun also(model: String, server: String) = "also:$server|$model"
    private fun other(ref: String?) = ref?.takeIf { it.startsWith("also:") && '|' in it }?.removePrefix("also:")
    /** The model of an answer that came after a first one, null for an ordinary answer. */
    fun added(ref: String?): String? = (ref?.takeIf { it.startsWith("think:") }?.removePrefix("think:") ?: other(ref)?.substringAfter('|'))?.ifBlank { null }
    /** The id of the server it was asked on, when that was chosen with it. */
    fun server(ref: String?): String? = other(ref)?.substringBefore('|')?.ifBlank { null }
    fun model(ref: String?): String? = added(ref) ?: ref?.takeIf { it.startsWith("by:") }?.removePrefix("by:")?.ifBlank { null }
    /** Said on request: who wrote an answer, and how that came when the app had asked for another name. Null when the line under it says it all. */
    fun about(ref: String?, served: String): String? = model(ref).let {
        if (it == null || it == served || it.endsWith("/$served") || Service.all.any { s -> s.auto == it }) null
        else "Written by $served. Caboose asked your server for $it, and the server chose this model."
    }
}

/**
 * Think harder: one step up from the model that gave the last answer. Only a server that lists these names says which model is above
 * which. No list has a field for it, and size, price and context do not tell, so elsewhere there is no step and the person picks with
 * Ask another model.
 */
object Ladder {
    val RUNGS = listOf("fast", "auto", "sonnet", "opus")

    /** The next rung in [listed] above [from], or null at the top and for a model that is not on the ladder. */
    fun next(from: String, listed: List<String>, photo: Boolean = false): String? {
        val at = RUNGS.indexOf(from)
        if (at < 0) return null
        return RUNGS.drop(at + 1).firstOrNull { it in listed && !(photo && Router.vision(it) == Tri.No) }
    }

    /** [from] gave [answer]; [to] can answer the same turn again. */
    data class Offer(val answer: Message, val from: String, val to: String)

    /** Only for the last answer of the chat, and only when it is a text answer to something you wrote. [chatModel] stands in for answers from before tags existed. */
    fun offer(messages: List<Message>, chatModel: String, listed: List<String>): Offer? {
        val at = messages.indexOfLast { it.role == "assistant" }
        val m = messages.getOrNull(at)?.takeIf { it.kind == "text" && it.content.isNotBlank() } ?: return null
        val u = messages.subList(0, at).indexOfLast { it.role == "user" }
        if (u < 0 || !replayable(messages[u])) return null
        // A research report is the work of many calls; one stronger answer is not the next step up from it.
        if (messages.subList(u, at).any { it.kind == ResearchJob.KIND }) return null
        // The steps are those of the server chats run on.
        if (AnswerTag.server(m.mediaPath).let { it != null && it != Catalog.chat.value }) return null
        val from = AnswerTag.model(m.mediaPath) ?: chatModel
        val to = next(from, listed, photo = messages[u].kind == "image") ?: return null
        return Offer(m, from, to)
    }

    /** Says only what is known: the gateway gives no price or speed, so there are no figures for them. */
    fun hint(from: String, to: String, tokens: Int): String =
        "$to is a bigger model than $from. It usually costs more and takes longer." + reread(tokens).let { if (it.isEmpty()) "" else " $it" }

    /** What a second answer reads again, in pages of about 500 tokens. Nothing for a short chat, where it does not matter. */
    fun reread(tokens: Int): String = if (tokens < 2_000) "" else "It reads this chat again, about ${tokens / 500} pages."
}
