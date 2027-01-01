package app.caboose.scan

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import app.caboose.agent.Action
import app.caboose.agent.Budget
import app.caboose.agent.SavedList
import app.caboose.agent.Catalog
import app.caboose.agent.ContextWindow
import app.caboose.agent.Router
import app.caboose.agent.Tally
import app.caboose.agent.ToolEnv
import app.caboose.agent.ask
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.Settings
import app.caboose.bills.BillNote
import app.caboose.bills.Mark
import app.caboose.data.AppLock
import app.caboose.docs.DocMessage
import app.caboose.docs.DocText
import app.caboose.folders.Folder
import app.caboose.folders.FolderCheck
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.HealthChats
import app.caboose.letters.LetterNote
import app.caboose.letters.LetterRun
import app.caboose.mail.MailText
import app.caboose.net.Rh
import app.caboose.ui.GatewayLink
import app.caboose.vision.Photo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.coroutines.coroutineContext

/** A paper as it came, in files that stay until it is read. [card] says its pages come from a letter or bill card of this chat, not from the chat's own words. [confirmed] is the sum the person already confirmed on that card. [letterCard] says the pages come from a letter card, whose sum is not sure unless confirmed. [compare] says the sum of a bill card still has to be compared with the paper. */
class PaperSource(val files: List<File>, /** Words that came without a file, such as a mail that was pasted. */ val words: String = "", /** Codes that were read before, when the photo was still large. */ val codes: List<String> = emptyList(), val card: Boolean = false, val confirmed: String = "", val letterCard: Boolean = false, val compare: Boolean = false, /** It is the paper of a medical bill of Your bills, so the card made from it asks for the screen lock. Null for the paper of an old card that does not say it, see [BillNote.medical]. */ val medical: Boolean? = false)

/** One page, with the file it is from. */
class Sheet(val file: File?, val page: PaperPage) { /** The phone could not read this page well, so it has no words. */ val poor get() = page.poor && page.by == Reader.PHONE }

/** What every kind of paper needs: its pages, a file to keep, and a question to the server about its words. */
object PaperRead {
    /** The words of a paper, and who read them: a [Reader] or blank for a paper that had its words. The words of a poor read are not kept, so nothing is made from them. [kind] is a [PictureLook] kind for a picture, blank otherwise, and [shows] one sentence of what it shows. */
    class Words(val text: String, val by: String = "", val kind: String = "", val shows: String = "", /** The texts of the codes on its pages, or null when nobody looked for them. */ val codes: List<String>? = null)

    /** One paper out of its [pages]. A page that the phone read poorly gives no words, and a paper of only such pages is [Reader.POOR]. */
    fun words(pages: List<PaperPage>, clean: (String) -> String): Words {
        val seen = pages.filter { it.by.isNotEmpty() }
        val text = clean(pages.filterNot { it.by == Reader.PHONE && it.poor }.joinToString("\n\n") { it.text })
        val by = when {
            seen.isEmpty() -> ""
            seen.all { it.by == Reader.PHONE && it.poor } -> Reader.POOR
            seen.any { it.by == Reader.SERVER } -> Reader.SERVER
            else -> Reader.PHONE
        }
        return Words(text, by, codes = pages.flatMap { it.codes }.distinct())
    }

    /** The entries of [papers] that are not in their new [text]: the same ones marked [FolderEntry.COMPARE], as the check of a mail marks them. Nothing is dropped, and what the person set stays. */
    fun recheck(entries: List<FolderEntry>, papers: Set<Long>, text: String): List<FolderEntry> =
        entries.filter { it.sourceId in papers && it.source == FolderEntry.MAIL && it.fix.isEmpty() && it.doubt.isEmpty() && FolderCheck.find(text, it.quote) == null }.map { it.copy(doubt = FolderEntry.COMPARE) }
    fun recheck(entries: List<FolderEntry>, paper: Long, text: String): List<FolderEntry> = recheck(entries, setOf(paper), text)

    /** [doc] after a new read of its pages, or null when no page was put into words. Only a page that was read from a picture is replaced, and only by a read that is not poor and not empty. The rest stays as it was. */
    class Filled(val doc: DocText, val by: String)
    fun fill(doc: DocText, pages: List<PaperPage>): Filled? {
        var by = ""; val now = doc.pages.mapIndexed { i, old ->
            val p = pages.getOrNull(i)?.takeIf { it.by.isNotEmpty() && !(it.by == Reader.PHONE && it.poor) }
            val text = p?.let { DocText.clean(it.text).trim() }.orEmpty()
            if (p == null || text.isEmpty()) old else { if (by != Reader.SERVER) by = p.by; text }
        }
        return if (by.isEmpty()) null else Filled(DocText(doc.unit, now, doc.total, doc.scan, doc.pasted, by), by)
    }

    /** [pages] for what is made from their words: the words of a page that the phone read poorly are not trusted, so they are not given. Its codes, which are read apart, stay. */
    fun shown(pages: List<PaperPage>): List<PaperPage> = pages.map { p -> if (p.by == Reader.PHONE && p.poor) PaperPage(emptyList(), p.codes, true, p.quality, p.by, p.look) else p }

    /** The server's reader for pictures while [job] runs, or null when it has no model that can and the phone reads. It asks once for each page. */
    fun eye(s: Settings, job: Job, lists: Map<String, SavedList> = Catalog.lists.value, cover: ((ByteArray) -> Pair<ByteArray, Boolean>)? = null, onCovered: (() -> Unit)? = null): ((ByteArray) -> String?)? =
        if (PaperServer.model(s, lists) == null) null else { jpeg ->
            val sent = if (cover != null) {
                val (bytes, changed) = cover(jpeg)
                if (changed) onCovered?.invoke()
                bytes
            } else jpeg
            runBlocking(job) { PaperServer.read(s, sent, lists) }
        }

    /** What a paper says, read by the server's models when it has one that can, else on this phone. A poor read on the phone says nothing. */
    suspend fun read(ctx: Context, f: File, pdf: Boolean, s: Settings, cover: ((ByteArray) -> Pair<ByteArray, Boolean>)? = null, onCovered: (() -> Unit)? = null): Words {
        val job = coroutineContext
        return words(PaperPages.read(ctx, f, pdf, eye = eye(s, job[Job]!!, cover = cover, onCovered = onCovered)) { _, _ -> job.ensureActive() }) { MailText.clean(it).trim() }
    }

    /** The words of a picture read on this phone only, with no server. */
    suspend fun phone(ctx: Context, f: File, pdf: Boolean): Words =
        words(PaperPages.read(ctx, f, pdf, eye = null)) { MailText.clean(it).trim() }

    private const val KEEP_EDGE = 2400

    /** Reads every page with the best reader, as a paper of a folder: the server's models when it has one that can, else this phone, which gives no words for a page that it reads poorly. [step] hears the page and how many there are. */
    suspend fun pages(ctx: Context, from: PaperSource, s: Settings, step: (Int, Int) -> Unit = { _, _ -> }): List<Sheet> {
        val out = mutableListOf<Sheet>(); val many = from.files.size > 1; val job = coroutineContext[Job]!!; val eye = eye(s, job)
        from.files.forEachIndexed { i, f ->
            coroutineContext.ensureActive()
            shown(PaperPages.read(ctx, f, PaperPages.isPdf(f), eye = eye) { p, n -> if (many) step(i + 1, from.files.size) else step(p, n) }).forEach { out += Sheet(f, it) }
        }
        if (from.words.isNotBlank() || from.codes.isNotEmpty()) out += Sheet(null, PaperPage(from.words.lines().map { Piece(it, PaperPages.NOWHERE) }, from.codes, false) { null })
        return out
    }

    /** A photo or PDF loses what its file says about the place, device or author. [name] has no ending yet. */
    fun keep(ctx: Context, f: File, dir: File, name: String): File = if (PaperPages.isPdf(f)) dir.resolve("$name.pdf").also { to -> app.caboose.docs.DocReader.copyStrippedPdf(f, to) } else dir.resolve("$name.jpg").also { to ->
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

    /** [typed] says whether the words of a message are such a paper themselves. Letter and bill cards of this chat count as papers too, newest first, together with the user papers under one limit of twelve. A locked health folder gives none, and a letter kept in a locked health folder gives none from any chat. */
    suspend fun of(env: ToolEnv, typed: (String) -> Boolean): List<PaperSource> {
        data class Hit(val at: Long, val id: Long, val source: PaperSource)
        val all = env.db.dao().messagesOnce(env.chat)
        val hits = mutableListOf<Hit>()
        if (lockedHealth(env)) return emptyList()
        // Photos of one message are rows of their own with the same time.
        for ((at, group) in all.filter { it.role == "user" }.groupBy { it.createdAt }) source(env, group, typed)?.let { hits += Hit(at, group.maxOf { it.id }, it) }
        val shut = AppLock.applies(env.ctx) && AppLock.shut(env.ctx)
        for (m in all) {
            val from = when (m.kind) {
                LetterNote.KIND -> LetterNote.of(m)?.takeUnless { shut && it.kept && it.folder != 0L && FolderDesk.dao(env.ctx).one(it.folder)?.kind == Folder.HEALTH }?.let { LetterRun.source(m, it) }?.takeIf { it.files.isNotEmpty() || it.words.isNotBlank() }
                BillNote.KIND -> BillNote.of(m)?.let { n ->
                    m.mediaPath?.let(::File)?.takeIf(File::isFile)?.let { f ->
                        val b = n.bill
                        PaperSource(listOf(f), card = true, confirmed = b.amount?.let { a -> listOfNotNull(a, b.currency).joinToString(" ") }.orEmpty(), compare = !n.matched && b.marks.amount == Mark.compare, medical = n.medical)
                    }
                }
                else -> null
            }
            if (from != null) hits += Hit(m.createdAt, m.id, from)
        }
        return hits.sortedWith(compareByDescending<Hit> { it.at }.thenByDescending { it.id }).take(BACK).map { it.source }
    }

    /** A locked health folder must not hand its card pages to a tool. */
    private suspend fun lockedHealth(env: ToolEnv): Boolean = HealthChats.healthFolder(env.ctx, env.chat) != null && AppLock.applies(env.ctx) && AppLock.shut(env.ctx)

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
