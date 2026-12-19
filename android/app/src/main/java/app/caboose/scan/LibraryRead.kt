package app.caboose.scan

import android.content.Context
import app.caboose.data.ChatFiles
import app.caboose.data.Settings
import app.caboose.docs.DocScan
import app.caboose.docs.DocText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Reads an attached file of Library again, with the same reader and the same rules as a paper of a folder, see [PaperRead]. Only a file whose
 * PDF is still on the phone can be: it stays beside the words while a page has none. A picture that was attached goes to the chat model as
 * it is and keeps no words, and the file of any other kind is not kept, so nothing is offered for them.
 */
object LibraryRead {
    const val KEPT = "It could not be read again, so the words stay as they were."
    const val GONE = "The file is not on this phone, so it cannot be read again."
    /** Counts the files that were read again, so that an open file shows its new words. */
    val changed = MutableStateFlow(0)

    /** [path] is the words of the file, as [app.caboose.data.MediaItem.path] has it. */
    fun able(path: String): Boolean = File(DocScan.pdf(path)).isFile

    /** Gives what the person is told, or null when the new words are in. The old words stay when no page could be read better. */
    suspend fun again(ctx: Context, path: String, s: Settings): String? {
        val text = File(path); val pdf = File(DocScan.pdf(path)); if (!pdf.isFile) return GONE
        val job = coroutineContext[Job]!!
        val got = withContext(Dispatchers.IO) {
            try {
                val doc = DocText.decode(text.readText()) ?: return@withContext null
                PaperRead.fill(doc, PaperPages.read(ctx, pdf, true, eye = PaperRead.eye(s, job)) { _, _ -> job.ensureActive() })
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
        } ?: return KEPT
        withContext(Dispatchers.IO) { ChatFiles.lock.withLock { if (text.isFile) { text.writeText(got.doc.encode()); if (got.doc.unread.isEmpty()) pdf.delete() } } }
        changed.update { it + 1 }
        return null
    }
}
