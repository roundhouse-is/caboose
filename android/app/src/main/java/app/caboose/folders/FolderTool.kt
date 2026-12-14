package app.caboose.folders

import app.caboose.agent.AgentEvent
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolEnv
import app.caboose.agent.obj
import app.caboose.mail.*
import app.caboose.net.RhException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Starts a folder from a chat. It only searches and shows a card, and the button on the card is the consent to keep and read the mails.
 * The text is fixed, and no mail text goes back to the chat.
 */
object FolderTool {
    const val NAME = "folder"
    /** The kind of the message that holds the card. */
    const val KIND = "folder"

    val def = ToolDef(NAME, NAME, "Keep track of a matter in the user's mail, like a repair or a claim. It finds the mails and shows a card on which the user decides. Use it when they ask to keep track of something or to keep a folder for it.",
        obj("name" to "Short name of the matter in the user's words, like Laptop repair", "search" to "Words to find its mails by, up to 4, with commas between them: sender, product or number, in the language of the mails"),
        "read", "auto", MailTools.GROUP) { a, env -> run(a, env) }

    /** What the message of a card holds. With the time, since a chat can come back from a backup to a phone where the number is another folder. */
    fun card(f: Folder) = "${f.id} ${f.createdAt}"

    private suspend fun run(a: JsonObject, env: ToolEnv): String {
        fun s(k: String) = a[k]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        val name = MailText.header(s("name")).take(60).ifBlank { throw RhException("Give the folder a name.") }
        val id = try { withContext(Dispatchers.IO) { FolderDesk.work(env.ctx).find(name, s("search").split(',', ';'), env.progress) } }
            catch (e: MailToolException) { throw RhException(e.message.orEmpty()) } catch (e: MailException) { throw RhException(e.message.orEmpty()) }
        id ?: return "No mail about this was found, and no folder was made. Ask the user for the sender or a number, or try other words."
        val dao = FolderDesk.dao(env.ctx)
        dao.one(id)?.let { env.show(AgentEvent.Offer(card(it))) }
        val n = dao.mailsOnce(id).count { it.place == FolderMail.IN }
        return "A card with ${if (n == 1) "1 mail" else "$n mails"} is on the screen. Nothing is kept yet: the user looks at it and taps Keep this folder. Say no more than that in one short sentence."
    }
}
