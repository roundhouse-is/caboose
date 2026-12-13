package app.caboose.agent

import app.caboose.data.ModelServer
import app.caboose.net.HomeProgram
import app.caboose.net.Rh
import kotlinx.serialization.json.JsonArray

/**
 * A program on one's own computer loads a model when it is needed, and only then decides how long a chat may be. Ollama drops the start of
 * a longer one without a word. So the model a message is about to use is loaded first, and the turn is planned with the window it got.
 */
object HomeStart {
    const val STARTING = "Your computer is starting the model. This can take a minute."

    /** Before a turn. [say] hears what is being waited for. A server of any other kind is not asked anything. */
    suspend fun before(sv: ModelServer, rh: Rh, model: String, say: suspend (String) -> Unit) {
        val p = Catalog.lists.value[sv.id]?.takeIf { it.url == sv.url }?.program ?: return
        // It did not say. The message itself will find out what is wrong.
        var now = rh.running(p) ?: return
        if (model !in now) {
            say(STARTING)
            rh.start(p, model)
            now = rh.running(p) ?: return
            say("Thinking")
        }
        Catalog.running(sv.id, now)
    }

    /**
     * Before each request. Ollama cuts the start off a chat that a text-only model has no room for, and answers as if it had read all of it.
     * Asked in its own way it refuses, with the words of any other server. How long a text is in tokens is a guess here, so the guess only
     * decides whether to ask. The same messages follow at once, and by then Ollama has read them.
     */
    suspend fun fits(sv: ModelServer, rh: Rh, model: String, messages: JsonArray, tools: JsonArray?) {
        val list = Catalog.lists.value[sv.id]?.takeIf { it.url == sv.url && it.program == HomeProgram.Ollama } ?: return
        val m = list.models.firstOrNull { it.id == model }?.takeIf { it.ctx > 0 && it.vision != true } ?: return
        if ((messages.toString().toByteArray().size + tools?.toString().orEmpty().length) / LEAST_BYTES > m.ctx) rh.fits(model, messages, tools)
    }
    /** Even digits and signs take about this many bytes for a token. */
    private const val LEAST_BYTES = 2
}
