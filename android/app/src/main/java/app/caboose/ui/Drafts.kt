package app.caboose.ui

import android.net.Uri
import app.caboose.agent.ContextEngine
import app.caboose.docs.DocScan
import app.caboose.docs.DocText
import app.caboose.net.Json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** A message that was not sent yet: the words, what they are for, and the photos and files with them. */
data class Draft(val text: String = "", val mode: String = "Text", val files: List<Attachment> = emptyList()) { val empty get() = text.isBlank() && files.isEmpty() }

/** What is a file of its own until the message has it: each photo, and the PDF whose pages are still to be looked at. */
val List<Attachment>.copies: List<Uri> get() = mapNotNull { when (it) { is Attachment.Image -> it.uri; is Attachment.Doc -> it.pdf?.let(Uri::fromFile) } }

/**
 * The unsent message of each saved chat, and of the one that has not begun. Each is a folder in [dir] with the words, a copy of every
 * photo and the text of every file or long paste, and it goes when the message is sent or emptied. [of] and [put] are for the main thread;
 * the disk is written behind them, one at a time and in their order.
 */
class Drafts(private val dir: File, private val read: (Uri) -> InputStream?) {
    @Serializable private data class KeptFile(val name: String, val file: String, val photo: Boolean, val of: String = "", val page: Int = 0, val pdf: String? = null, val turned: Boolean = false)
    @Serializable private data class Kept(val text: String, val mode: String, val files: List<KeptFile>)

    private val known = HashMap<String, Draft>()
    /** Copies for a message that is on its way. The message still has to copy them. */
    private val held = ConcurrentHashMap.newKeySet<String>()

    private fun folder(chat: String?) = File(dir, chat ?: NEW)

    /** The unsent message of [chat], null for the chat that has not begun. */
    fun of(chat: String?): Draft = known.getOrPut(chat ?: NEW) { runCatching { load(folder(chat)) }.getOrNull() ?: Draft() }

    fun put(chat: String?, d: Draft): Job? {
        if (of(chat).let { it == d || it.empty && d.empty }) return null
        known[chat ?: NEW] = d
        return ContextEngine.scope.launch(one) { runCatching { write(folder(chat), d) } }
    }

    /** [uris] are about to be sent. They stay until [done] or [back], also when their draft is gone. */
    fun hold(uris: List<Uri>) { uris.mapNotNullTo(held, ::mine) }
    fun back(uris: List<Uri>) { uris.mapNotNull(::mine).forEach(held::remove) }
    fun done(uri: Uri) { mine(uri)?.let { p -> ContextEngine.scope.launch(one) { File(p).run { delete(); parentFile?.delete() }; held.remove(p) } } }

    /** [files] for a temporary chat. Copies kept here move to [to], the folder that goes with it. */
    fun moved(files: List<Attachment>, to: File): List<Attachment> = files.map { a ->
        fun move(u: Uri): File? = mine(u)?.let(::File)?.let { from ->
            to.mkdirs()
            val dst = File(to, from.name)
            val ok = if (from.renameTo(dst)) true else runCatching {
                from.copyTo(dst, overwrite = true)
                from.delete()
                true
            }.getOrElse { dst.delete(); false }
            if (ok) { from.parentFile?.delete(); dst } else null
        }
        when (a) {
            is Attachment.Image -> move(a.uri)?.let { a.copy(uri = Uri.fromFile(it)) }
            is Attachment.Doc -> a.pdf?.let { move(Uri.fromFile(it)) }?.let { Attachment.Doc(a.name, a.text, a.id, it) }
        } ?: a
    }

    /** The path of a file that is one of the copies here. */
    private fun mine(uri: Uri): String? = uri.path?.takeIf { uri.scheme == "file" && File(it).parentFile?.parentFile == dir }

    private fun load(at: File): Draft? {
        val k = File(at, WORDS).takeIf { it.isFile }?.let { Json.decodeFromString<Kept>(it.readText()) } ?: return null
        return Draft(k.text, k.mode, k.files.mapNotNull { f ->
            val file = File(at, f.file).takeIf { it.isFile } ?: return@mapNotNull null
            if (f.photo) Attachment.Image(Uri.fromFile(file), f.name, f.of, f.page, f.turned)
            else DocText.decode(file.readText())?.let { Attachment.Doc(f.name, it, f.file, f.pdf?.let { p -> File(at, p) }) }
        })
    }

    private fun write(at: File, d: Draft) {
        if (d.empty) { File(at, WORDS).delete(); tidy(at, emptySet()); return }
        at.mkdirs()
        val files = d.files.mapNotNull { a ->
            when (a) {
                is Attachment.Doc -> KeptFile(a.name, a.id, false, pdf = a.pdf?.let { p -> DocScan.pdf(a.id).takeIf { make(File(at, it)) { o -> p.copyTo(o) } } }).takeIf { make(File(at, a.id)) { o -> o.writeText(a.text.encode()) } }
                // The permission for a picked photo ends with the process, and the copy a share made is cleared at the next start.
                is Attachment.Image -> File(at, mine(a.uri)?.let { File(it).name } ?: "photo-${UUID.nameUUIDFromBytes(a.uri.toString().toByteArray())}")
                    .let { f -> KeptFile(a.name, f.name, true, a.of, a.page, turned = a.turned).takeIf { make(f) { o -> read(a.uri)!!.use { i -> o.outputStream().use { i.copyTo(it) } } } } }
            }
        }
        val next = File(at, "$WORDS.new"); next.writeText(Json.encodeToString(Kept(d.text, d.mode, files))); next.renameTo(File(at, WORDS))
        tidy(at, files.flatMap { listOfNotNull(it.file, it.pdf) }.toSet())
    }

    /** Never a half file under the final name. False when it could not be made. */
    private fun make(f: File, fill: (File) -> Unit): Boolean = f.isFile || runCatching {
        val part = File(f.path + ".new")
        runCatching { fill(part) }.onFailure { part.delete() }.getOrThrow()
        part.renameTo(f)
    }.getOrDefault(false)

    private fun tidy(at: File, keep: Set<String>) {
        at.listFiles().orEmpty().filter { it.name != WORDS && it.name !in keep && it.path !in held }.forEach { it.delete() }
        // Only goes when nothing is left in it.
        at.delete()
    }

    companion object {
        private const val NEW = "new"
        private const val WORDS = "draft.json"
        private val one = Dispatchers.IO.limitedParallelism(1)

        fun dir(noBackup: File) = File(noBackup, "drafts")

        /** Run at app start: what has no chat or no words file is a leftover. */
        fun sweep(dir: File, there: suspend (String) -> Boolean): Job = ContextEngine.scope.launch(one) {
            dir.listFiles().orEmpty().forEach { if (!File(it, WORDS).isFile || it.name != NEW && !there(it.name)) it.deleteRecursively() }
        }
    }
}
