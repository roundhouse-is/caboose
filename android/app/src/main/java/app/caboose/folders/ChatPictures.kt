package app.caboose.folders

import android.content.Context
import android.net.Uri
import app.caboose.data.AppDb
import app.caboose.data.ChatFiles
import app.caboose.data.Message
import app.caboose.scan.Originals
import kotlinx.coroutines.CancellationException
import java.io.File

/**
 * The pictures that the person sent into a chat, for the folder that the chat is about. A picture has no name there, so a model that wants to
 * put "boarding pass" into a folder means the one that was just sent. The iPhone app does the same.
 */
object ChatPictures {
    /** The name that a call and the tail use for them. */
    const val NAME = "picture"
    /** What the newest message gets beside the card of a folder when it came with a picture. */
    const val TAIL = "\n\n[A picture came with this message. When it belongs to the matter of a folder above, such as a ticket, a boarding pass or a letter, first put it in there: call ${FolderTool.NAME} with action add and paper \"$NAME\". Only then say that the folder has it.]"
    private const val BACK = 3
    private val generic = setOf("photo", "picture", "image", "receipt", "the photo", "the picture", "the image", "foto", "bild")
    private val file = Regex("\\.(?!jpe?g$|png$|webp$|heic$|gif$)[a-z][a-z0-9]{1,4}$", RegexOption.IGNORE_CASE)

    private fun pictured(m: Message) = m.role == "user" && m.kind == "image" && m.mediaPath != null && m.mediaPath != ChatFiles.DELETED
    /** Those of the newest message of the person in [msgs], oldest first. A message with several is one row for each, of one time. */
    fun newest(msgs: List<Message>): List<Message> { val at = msgs.lastOrNull { it.role == "user" }?.createdAt ?: return emptyList(); return msgs.filter { it.createdAt == at && pictured(it) } }
    /** Those that a call for a paper called [name] can mean: of one of the last messages of the person, and none when [name] is that of a document. */
    fun meant(name: String, msgs: List<Message>): List<Message> {
        if (file.containsMatchIn(name.trim())) return emptyList()
        val times = msgs.filter { it.role == "user" }.map { it.createdAt }.distinct().takeLast(BACK)
        val at = msgs.lastOrNull { pictured(it) && it.createdAt in times }?.createdAt ?: return emptyList()
        return msgs.filter { it.createdAt == at && pictured(it) }
    }
    fun files(ctx: Context, temp: File?, l: List<Message>): List<File> = l.mapNotNull { m -> m.mediaPath?.let { p -> Originals.of(ctx, temp, p.substringAfterLast('/')) ?: File(p).takeIf(File::isFile) } }
    /** The title of the paper, blank for the one that its folder gives it. */
    fun title(name: String) = name.trim().takeIf { it.lowercase() !in generic }.orEmpty()

    /** The pictures of the message that the card of [f] answered, for when the person keeps it. */
    suspend fun offered(ctx: Context, f: Folder): List<File> {
        val dao = AppDb.get(ctx).dao(); val card = dao.ofKind(FolderTool.KIND).lastOrNull { it.content == FolderTool.card(f) } ?: return emptyList()
        return files(ctx, null, newest(dao.messagesOnce(card.conversationId).filter { it.id < card.id }))
    }
    /** Puts [l] into the kept folder [id] as one paper. Gives why it could not be kept, or null. */
    suspend fun bring(ctx: Context, id: Long, l: List<File>): String? {
        if (l.isEmpty()) return null
        val there = l.filter(File::isFile)
        if (there.isEmpty()) return if (l.size == 1) "This picture is not on this phone any more." else "These pictures are not on this phone any more."
        return try {
            FolderFiles.add(ctx, id, FolderMail.SHARED, there.map(Uri::fromFile), rest = false)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: PaperFault) {
            e.message?.takeIf { it.isNotBlank() } ?: "The picture could not go into the folder."
        }
    }
}
