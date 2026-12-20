package app.caboose.ui

import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.net.Rh
import kotlinx.coroutines.withTimeoutOrNull

/** Debug builds set this for the running screenshot; release keeps it false. */
object ProbePreview { @Volatile var busy: Boolean = false }

data class ProbeModel(val id: String, val text: Boolean = false)

data class ProbeCard(val tone: String, val title: String, val line: String)

data class ProbeResult(val order: List<String>, val kept: String?, val card: ProbeCard)

data class ProbeRun(val order: List<String>, val kept: String?, val refused: Boolean)

object ModelProbe {
    const val WORD = "OK"
    const val BOUND_MS = 60_000L

    fun needed(model: String, sv: ModelServer?, list: SavedList?): Boolean =
        list != null && list.state == ListState.Names && list.models.isNotEmpty() && ServerLogic.asksChat(model, sv, list)

    fun candidates(models: List<ProbeModel>): List<String> {
        val seen = HashSet<String>()
        val out = ArrayList<String>()
        for (m in models.filter { it.text } + models.filter { !it.text }) if (seen.add(m.id)) out += m.id
        return out
    }

    /** Orders the candidates and says what the probe keeps and which card it shows. The same rule on both phones. */
    fun rule(models: List<ProbeModel>, chatModel: String, outcomes: Map<String, String>): ProbeResult {
        val count = models.size
        val label = if (count == 1) "1 model" else "$count models"
        if (chatModel.isNotBlank() && models.any { it.id == chatModel }) {
            return ProbeResult(emptyList(), chatModel, ProbeCard("green", "Connected, $label", "Chats now use $chatModel."))
        }
        val order = candidates(models)
        val tried = ArrayList<String>()
        for (id in order) {
            tried += id
            when (outcomes[id] ?: "ok") {
                "ok" -> return ProbeResult(tried, id, ProbeCard("green", "Connected, $label", "Chats now use $id."))
                "key_refused" -> return ProbeResult(tried, null, ProbeCard("red", "The server refused this key", ""))
            }
        }
        val line = if (count == 1) "The model ${models.first().id} did not answer. Check that the server runs it, then try again."
            else "None of the $count models answered. Check that the server runs a chat model, then try again."
        return ProbeResult(tried, null, ProbeCard("red", "No model answered", line))
    }

    fun rule(list: SavedList, chatModel: String, outcomes: Map<String, String> = emptyMap()): ProbeResult =
        rule(list.models.map { ProbeModel(it.id, it.modality == ModelJob.Chat.kind) }, chatModel, outcomes)

    fun candidates(list: SavedList): List<String> =
        list.models.filter { it.modality == ModelJob.Chat.kind }.map { it.id }.ifEmpty { list.models.map { it.id } }.distinct()

    /** Tries each model in order, with a one-word message, and keeps the first that answers. Stops at once when the key is refused. */
    suspend fun first(server: Rh, models: List<String>, onTry: (String, Int, Int) -> Unit = { _, _, _ -> }, boundMs: Long = BOUND_MS): ProbeRun {
        val tried = ArrayList<String>()
        val all = models.distinct()
        all.forEachIndexed { i, m ->
            tried += m
            onTry(m, i + 1, all.size)
            val outcome = withTimeoutOrNull(boundMs) { server.probe(m) } ?: Rh.Probe.Failed
            when (outcome) {
                Rh.Probe.Ok -> return ProbeRun(tried, m, false)
                Rh.Probe.Refused -> return ProbeRun(tried, null, true)
                Rh.Probe.Failed -> Unit
            }
        }
        return ProbeRun(tried, null, false)
    }

    suspend fun first(server: Rh, list: SavedList): String? = first(server, candidates(list)).kept
}
