package app.caboose.scan

import app.caboose.agent.Catalog
import app.caboose.agent.Jobs
import app.caboose.agent.Router
import app.caboose.agent.SavedList
import app.caboose.agent.Tally
import app.caboose.agent.Tri
import app.caboose.agent.Use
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
    const val ROLE_CHAT = "chat"
    const val ROLE_READER = "reader"
    /** Fixed text, so that nothing of the turn or the person stands in it. Main's text request, for what the person named and PDF pages. */
    const val ASK = "Return the text in reading order, one line per printed line, table rows kept on one line, nothing added."
    private const val SESSION = "paper-read"
    private const val WAIT_MS = 90_000L

    /** Whether the server can look at a picture: its seeing model, none when the list says so, or a server that is away or not yet known. */
    sealed interface Eyes {
        data class Model(val id: String, val role: String, val reader: Boolean = false) : Eyes
        data object None : Eyes
        data object Away : Eyes
    }

    private fun seen(s: Settings, lists: Map<String, SavedList>): Pair<Use, SavedList>? {
        val chat = Jobs.use(s, ModelJob.Chat, lists) ?: return null
        if (!chat.server.ready || GatewayLink.down(s, ModelJob.Chat)) return null
        val list = lists[s.pick(ModelJob.Chat).server] ?: return null
        return chat to list
    }
    private fun reader(list: SavedList): String? = list.models.firstOrNull { it.ocr && it.modality == ModelJob.Chat.kind }?.id
    private fun chatSees(chat: Use, list: SavedList): Boolean = chat.model.isNotBlank() && Router.vision(chat.model, list) == Tri.Yes

    /** The model that looks: the chat model when the list says it reads images, else the model that only reads text. */
    fun eyes(s: Settings, lists: Map<String, SavedList> = Catalog.lists.value): Eyes {
        val (chat, list) = seen(s, lists) ?: return Eyes.Away
        if (chatSees(chat, list)) return Eyes.Model(chat.model, ROLE_CHAT, list.models.any { it.id == chat.model && it.ocr })
        reader(list)?.let { return Eyes.Model(it, ROLE_READER, true) }
        return Eyes.None
    }

    /**
     * The model for main's text request: first one whose job is reading text from pictures, else the model that chats, if it reads images.
     * Null when there is none, the server is away or no server is set up.
     */
    fun model(s: Settings, lists: Map<String, SavedList> = Catalog.lists.value): String? {
        val (chat, list) = seen(s, lists) ?: return null
        reader(list)?.let { return it }
        return if (chatSees(chat, list)) chat.model else null
    }

    /** The words of [jpeg] by main's text request, or null when nothing could read it: no model, no answer in time, or an empty answer. */
    suspend fun read(s: Settings, jpeg: ByteArray, lists: Map<String, SavedList> = Catalog.lists.value): String? {
        val model = model(s, lists) ?: return null
        val msgs = JsonArray(listOf(buildJsonObject { put("role", "system"); put("content", ASK) }, userImageMessage("The picture.", Base64.getEncoder().encodeToString(jpeg))))
        return try {
            withTimeoutOrNull(WAIT_MS) { Rh(s).converse(model, msgs, null, SESSION, "background", 6_000, Tally(24_000)).first }?.let { DocText.clean(it) }?.takeIf { it.isNotBlank() }
        } catch (e: CancellationException) { return null } catch (_: Exception) { null }
    }

    /** The look of [jpeg]: a stated kind, plain text from a model that only reads, could not look, or the server refused the picture. */
    suspend fun look(s: Settings, jpeg: ByteArray, lists: Map<String, SavedList> = Catalog.lists.value): PictureLook.Outcome {
        val eyes = eyes(s, lists) as? Eyes.Model ?: return PictureLook.Outcome.CouldNotLook
        val model = eyes.id
        val msgs = PictureLook.message(PictureLook.ASK, model, Base64.getEncoder().encodeToString(jpeg))
        return try {
            val raw = withTimeoutOrNull(WAIT_MS) { Rh(s).converse(model, msgs, null, SESSION, "background", 6_000, Tally(24_000)).first } ?: return PictureLook.Outcome.CouldNotLook
            when (val outcome = PictureLook.parse(DocText.clean(raw))) {
                is PictureLook.Outcome.Plain -> outcome.copy(reader = eyes.reader)
                else -> outcome
            }
        } catch (e: CancellationException) { PictureLook.Outcome.CouldNotLook
        } catch (e: app.caboose.net.RhException) {
            if (e.code in REFUSED) PictureLook.Outcome.Refused(e.code) else PictureLook.Outcome.CouldNotLook
        } catch (_: Exception) { PictureLook.Outcome.CouldNotLook }
    }

    private val REFUSED = setOf(400, 413, 415, 422)
}
