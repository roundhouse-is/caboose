package app.caboose.ui

import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.net.Rh

/** When a list gives names but not what each model does, one short message finds which one chats. */
/** Debug builds set this for the running screenshot; release keeps it false. */
object ProbePreview { @Volatile var busy: Boolean = false }

object ModelProbe {
    const val WORD = "OK"

    fun needed(model: String, sv: ModelServer?, list: SavedList?): Boolean =
        list != null && list.state == ListState.Names && list.models.isNotEmpty() && ServerLogic.asksChat(model, sv, list)

    fun candidates(list: SavedList): List<String> =
        list.models.filter { it.modality == ModelJob.Chat.kind }.map { it.id }.ifEmpty { list.models.map { it.id } }.distinct()

    /** Tries each model in order, with a one-word message, and keeps the first that answers. Null when none does. */
    suspend fun first(server: Rh, models: List<String>): String? {
        for (m in models.distinct()) if (server.test(m) == null) return m
        return null
    }

    suspend fun first(server: Rh, list: SavedList): String? = first(server, candidates(list))

}
