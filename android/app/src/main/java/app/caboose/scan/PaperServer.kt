package app.caboose.scan

import app.caboose.agent.Catalog
import app.caboose.agent.Jobs
import app.caboose.agent.Router
import app.caboose.agent.SavedList
import app.caboose.agent.Tally
import app.caboose.agent.Tri
import app.caboose.agent.converse
import app.caboose.agent.userImageMessage
import app.caboose.data.ModelJob
import app.caboose.data.Settings
import app.caboose.docs.DocText
import app.caboose.net.Rh
import app.caboose.ui.GatewayLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Base64

/** Who read a paper: what the paper page says in one line. The phone failing to read it well is [POOR]. */
object Reader {
    const val SERVER = "server"
    const val PHONE = "phone"
    const val POOR = "poor"

    fun line(by: String): String? = when (by) { SERVER -> "Read by your server"; PHONE -> "Read on this phone"; else -> null }
}

/**
 * Reads a picture with the server's models, when it has one that can. The picture goes nowhere else, and never when no server is set up.
 * The phone reader is the fallback, so a failure here is not an error.
 */
object PaperServer {
    /** Fixed text, so that nothing of the turn or the person stands in it. */
    const val ASK = "Return the text in reading order, one line per printed line, table rows kept on one line, nothing added."
    private const val SESSION = "paper-read"
    private const val WAIT_MS = 90_000L

    /**
     * The model that reads a picture, from what the model list states: first one whose job is reading text from pictures, else the model
     * that chats, if it reads images. Null when there is none, or no server is set up.
     */
    fun model(s: Settings, lists: Map<String, SavedList> = Catalog.lists.value): String? {
        val chat = Jobs.use(s, ModelJob.Chat, lists) ?: return null
        if (!chat.server.ready || GatewayLink.down(s, ModelJob.Chat)) return null
        val list = lists[s.pick(ModelJob.Chat).server]
        list?.models?.firstOrNull { it.ocr && it.modality == ModelJob.Chat.kind }?.let { return it.id }
        return chat.model.takeIf { it.isNotBlank() && Router.vision(it, list) == Tri.Yes }
    }

    /** The words of [jpeg], or null when nothing could read it: no model, no answer in time, or an empty answer. */
    suspend fun read(s: Settings, jpeg: ByteArray, lists: Map<String, SavedList> = Catalog.lists.value): String? {
        val model = model(s, lists) ?: return null
        val msgs = JsonArray(listOf(buildJsonObject { put("role", "system"); put("content", ASK) }, userImageMessage("The picture.", Base64.getEncoder().encodeToString(jpeg))))
        return try {
            withTimeoutOrNull(WAIT_MS) { Rh(s).converse(model, msgs, null, SESSION, "background", 6_000, Tally(24_000)).first }?.let { DocText.clean(it) }?.takeIf { it.isNotBlank() }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
}
