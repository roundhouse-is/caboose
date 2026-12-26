package app.caboose.docs

import android.content.Context
import android.net.Uri
import app.caboose.mail.Linked
import app.caboose.mail.MailFile
import app.caboose.mail.MailFiles
import app.caboose.net.told
import app.caboose.ui.Attachment
import app.caboose.ui.FileKind
import app.caboose.ui.classify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/** Gets one file of a mail for a message and reads it as an attached file is read. */
object MailFileIn {
    const val NO_ROOM = "No more pictures fit into this message."
    const val NO_EYES = "This model cannot look at pictures."

    /** [mail] is the id of the mail in the message, which a picture hangs on. [pictures] is how many more may go along. */
    suspend fun load(ctx: Context, box: Linked?, of: app.caboose.mail.Header, f: MailFile, mail: String, pictures: Int, vision: Boolean, later: Boolean, page: (String) -> File, keep: (String, File) -> Unit, step: (Reading) -> Unit): Loaded = withContext(Dispatchers.IO) {
        val name = DocMessage.name(f.name); val image = classify(f.mime, name) == FileKind.Image
        MailFiles.refusal(f)?.let { return@withContext Loaded.No(it) }
        if (image && !vision) return@withContext Loaded.No("$name: $NO_EYES")
        if (image && pictures <= 0) return@withContext Loaded.No("$name: $NO_ROOM")
        val open = box?.takeIf { it.trouble == null } ?: return@withContext Loaded.No("$name could not be loaded.")
        val sent = File.createTempFile("mail", ".part", ctx.cacheDir); val plain = page(name.substringAfterLast('.', "bin").lowercase().filter(Char::isLetterOrDigit).take(5).ifEmpty { "bin" })
        var kept = false
        try {
            open.open().file(if (of.sent) "sent" else "all", of.uid, sent, { coroutineContext.ensureActive() }) { l -> l.firstOrNull { it.section == f.section } ?: throw app.caboose.mail.MailToolException("$name is not in the mail any more.") }
            MailFiles.decode(sent, plain, f.encoding)
            if (image) { kept = true; return@withContext Loaded.Ok(listOf(Attachment.Image(Uri.fromFile(plain), name, mail))) }
            when (val r = DocReader.load(ctx, Uri.fromFile(plain), name, f.mime, pictures.coerceAtLeast(0) + 1, vision, later, page, keep, step)) {
                is Loaded.No -> r
                is Loaded.Ok -> { val words = r.items.any { it is Attachment.Doc }
                    // A scan that goes along as pictures alone hangs on the mail itself.
                    Loaded.Ok(r.items.map { a -> when (a) { is Attachment.Doc -> Attachment.Doc(a.name, a.text.withMail(), a.id, a.pdf); is Attachment.Image -> if (words) a else a.copy(name = name, of = mail) } }) }
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { Loaded.No("$name: ${e.told("It could not be loaded.")}") } finally { sent.delete(); if (!kept) plain.delete() }
    }
}
