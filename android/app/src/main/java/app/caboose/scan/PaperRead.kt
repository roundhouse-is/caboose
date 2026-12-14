package app.caboose.scan

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import app.caboose.agent.Action
import app.caboose.agent.Budget
import app.caboose.agent.Catalog
import app.caboose.agent.ContextWindow
import app.caboose.agent.Router
import app.caboose.agent.Tally
import app.caboose.agent.ToolEnv
import app.caboose.agent.ask
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.Settings
import app.caboose.docs.DocMessage
import app.caboose.docs.DocText
import app.caboose.net.Rh
import app.caboose.ui.GatewayLink
import app.caboose.vision.Photo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.coroutines.coroutineContext

/** A paper as it came, in files that stay until it is read. */
class PaperSource(val files: List<File>, /** Words that came without a file, such as a mail that was pasted. */ val words: String = "", /** Codes that were read before, when the photo was still large. */ val codes: List<String> = emptyList())

/** One page, with the file it is from. */
class Sheet(val file: File?, val page: PaperPage)

/** What every kind of paper needs: its pages, a file to keep, and a question to the server about its words. */
object PaperRead {
    private const val KEEP_EDGE = 2400

    /** Reads every page on the phone. [step] hears the page and how many there are. */
    suspend fun pages(ctx: Context, from: PaperSource, step: (Int, Int) -> Unit = { _, _ -> }): List<Sheet> {
        val out = mutableListOf<Sheet>(); val many = from.files.size > 1
        from.files.forEachIndexed { i, f ->
            coroutineContext.ensureActive()
            PaperPages.read(ctx, f, PaperPages.isPdf(f)) { p, n -> if (many) step(i + 1, from.files.size) else step(p, n) }.forEach { out += Sheet(f, it) }
        }
        if (from.words.isNotBlank() || from.codes.isNotEmpty()) out += Sheet(null, PaperPage(from.words.lines().map { Piece(it, PaperPages.NOWHERE) }, from.codes, false) { null })
        return out
    }

    /** A photo loses what its file says about the place and the device. [name] has no ending yet. */
    fun keep(ctx: Context, f: File, dir: File, name: String): File = if (PaperPages.isPdf(f)) f.copyTo(dir.resolve("$name.pdf")) else dir.resolve("$name.jpg").also { to ->
        val b = Photo.decode(ctx, Uri.fromFile(f), KEEP_EDGE); to.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }; b.recycle()
    }

    /** How many characters of a paper the chat model can take in one request. */
    fun room(ctx: Context, s: Settings): Int = Router.pick(Action.Main, s, "").model.let { m -> Budget.forCtx(ContextWindow.of(ctx, s.url, m, Catalog.find(m))).part * 36 / 10 }

    /** Asks the chat model about the words of a paper, with no tools and nothing of a chat. Null when nobody could be asked. */
    suspend fun ask(s: Settings, system: String, words: String, session: String, most: Int): String? {
        if (GatewayLink.down(s, ModelJob.Chat)) return null
        val model = Router.pick(Action.Main, s, "").model.ifBlank { return null }
        return try { Rh(s).ask(model, system, words, session, "interactive", most, Tally(most * 6)) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
}

/** Finds the papers of a chat, the newest message first. */
object PaperFind {
    private const val BACK = 12

    /** [typed] says whether the words of a message are such a paper themselves. */
    suspend fun of(env: ToolEnv, typed: (String) -> Boolean): List<PaperSource> =
        // Photos of one message are rows of their own with the same time.
        env.db.dao().messagesOnce(env.chat).filter { it.role == "user" }.takeLast(BACK).groupBy { it.createdAt }.values.reversed().mapNotNull { source(env, it, typed) }

    private fun source(env: ToolEnv, group: List<Message>, typed: (String) -> Boolean): PaperSource? {
        val refs = group.flatMap { DocMessage.refs(it.content) }
        fun original(name: String) = Originals.of(env.ctx, env.tempDir, name)
        val files = (group.filter { it.kind == "image" }.mapNotNull { m -> m.mediaPath?.let { p -> original(p.substringAfterLast('/')) ?: File(p).takeIf(File::isFile) } } + refs.mapNotNull { original(it.id) })
            // The pages of one PDF all point to the same file.
            .distinctBy { it.length() }
        val words = refs.filter { original(it.id) == null }.mapNotNull { r -> File(env.mediaDir(), r.id).takeIf(File::isFile)?.let { DocText.decode(it.readText())?.pages?.joinToString("\n") } } +
            group.map { it.content.substringBefore(DocMessage.MARK) }.filter(typed)
        return if (files.isEmpty() && words.isEmpty()) null else PaperSource(files, words.joinToString("\n"))
    }
}
