package app.caboose.agent

import app.caboose.computer.ComputerAsServer
import app.caboose.net.RhModel
import app.caboose.net.Service

/**
 * Which model was asked for an answer, kept in the otherwise unused `mediaPath` of a text answer. `instead:` marks one that went to
 * another model than the chat model, such as a photo. `also:server|model` marks one that Ask another model added. `think:` stands in older
 * chats, for an answer from the same server that was added there.
 */
object AnswerTag {
    /** [usual] is the chat model when the answer was asked for. */
    fun by(model: String, usual: String = model) = if (model == usual) "by:$model" else "instead:$model"
    fun also(model: String, server: String) = "also:$server|$model"
    private fun other(ref: String?) = ref?.takeIf { it.startsWith("also:") && '|' in it }?.removePrefix("also:")
    /** The model of an answer that came after a first one, null for an ordinary answer. */
    fun added(ref: String?): String? = (ref?.takeIf { it.startsWith("think:") }?.removePrefix("think:") ?: other(ref)?.substringAfter('|'))?.ifBlank { null }
    /** The id of the server it was asked on, when that was chosen with it. */
    fun server(ref: String?): String? = other(ref)?.substringBefore('|')?.ifBlank { null }
    fun model(ref: String?): String? = added(ref) ?: ref?.let { Regex("(?:by|instead):(.+)", RegexOption.DOT_MATCHES_ALL).matchEntire(it)?.groupValues?.get(1)?.ifBlank { null } }
    private fun same(asked: String, served: String) = asked == served || asked.endsWith("/$served")
    private fun chooses(asked: String) = ComputerAsServer.row(asked) || Service.all.any { it.auto == asked }
    /** Whether [served] is a name that a server chooses a model behind, or the row of a computer, not a model. */
    fun choice(served: String): Boolean = served == "auto" || chooses(served)
    /** Said on request: who wrote an answer, and how that came when the app had asked for another name. */
    fun about(ref: String?, served: String): String = "Written by $served." + model(ref).let {
        if (it == null || same(it, served) || chooses(it)) "" else " Caboose asked your server for $it, and the server chose this model."
    }
    /**
     * Whether the line under an answer names [served], because it is not who usually answers. [listed] is the list of the server that was
     * asked. Servers spell names in their own way, so another name is another model only when the list has both.
     */
    fun unusual(ref: String?, served: String, listed: List<RhModel>): Boolean {
        added(ref)?.let { return !ComputerAsServer.row(it) && !same(it, served) }
        val asked = model(ref) ?: return false
        if (ref?.startsWith("instead:") == true) return true
        return !same(asked, served) && !chooses(asked) && listed.any { it.id == served } && listed.any { it.id == asked && !it.pool && !it.alias }
    }
}
