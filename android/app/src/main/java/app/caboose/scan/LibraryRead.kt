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
 * Reads a file or a picture of Library, or again, with the same reader and the same rules as a paper of a folder, see [PaperRead]. The PDF of an
 * attached file whose pages were pictures stays beside its words, and the words of a picture stand in a file of their own beside it, [words].
 * Both are in the app's own files, go with their chat, and follow the backup rules of the file they belong to. A file of any other kind keeps
 * no original, so nothing is offered for it.
 */
object LibraryRead {
    const val KEPT = "It could not be read again, so the words stay as they were."
    const val GONE = "The file is not on this phone, so it cannot be read again."
    /** Counts the files that were read again, so that an open file shows its new words. */
    val changed = MutableStateFlow(0)

    /** The words that were read of the picture at [path]. */
    fun words(path: String) = "$path.read"

    /** The text file [text] has pages that were pictures: the head of its first line says so. */
    fun scanned(text: File): Boolean = text.isFile && text.bufferedReader().use { it.readLine() }.orEmpty().contains(" scan:")

    /** [path] is the words of the file, as [app.caboose.data.MediaItem.path] has it. Offered when its PDF is on the phone and had picture pages. */
    fun able(path: String): Boolean = File(DocScan.pdf(path)).isFile && scanned(File(path))

    /** What was read of the picture at [path], or null before it was read. */
    fun of(path: String): DocText? = File(words(path)).takeIf { it.isFile }?.let { runCatching { DocText.decode(it.readText()) }.getOrNull() }

    /** Reads the picture at [path], or again. Gives what the person is told, or null when the words are in. The old words stay when this read is poor or empty. */
    suspend fun picture(ctx: Context, path: String, s: Settings): String? {
        val file = File(path); if (!file.isFile) return GONE
        val job = coroutineContext[Job]!!
        val got = withContext(Dispatchers.IO) {
            try { PaperRead.fill(of(path) ?: DocText(DocText.PAGE, listOf(""), 1), PaperPages.read(ctx, file, false, eye = PaperRead.eye(s, job)) { _, _ -> job.ensureActive() }) }
            catch (e: CancellationException) { throw e } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
        } ?: return KEPT
        withContext(Dispatchers.IO) { File(words(path)).writeText(got.doc.encode()) }
        changed.update { it + 1 }
        return null
    }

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
        withContext(Dispatchers.IO) { ChatFiles.lock.withLock { if (text.isFile) { app.caboose.folders.PrivatePapers.run { val was = text.readText(); if (DocText.decode(was)?.pages?.any { it.isNotBlank() } == true) reread(ctx, pdf, was, got.doc.encode()); copied(ctx, key(pdf), key(got.doc.encode())) }; text.writeText(got.doc.encode()); if (got.doc.unread.isEmpty()) pdf.delete() } } }
        changed.update { it + 1 }
        return null
    }
}
