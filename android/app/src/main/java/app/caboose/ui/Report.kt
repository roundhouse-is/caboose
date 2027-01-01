package app.caboose.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import app.caboose.agent.KeepRules
import app.caboose.agent.PastChats
import app.caboose.agent.SavedList
import app.caboose.computer.ComputerAsServer
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.data.ModelJob
import app.caboose.net.Json
import app.caboose.share.ShareFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.File

/** A report of a problem or a wish. Nothing goes that the page did not show. The rules and their cases are those of the iPhone app, see `reports.json`. */
object Report {
    const val LABEL = "Report this answer"
    const val ROW = "Report a problem or a wish"
    const val TITLE = "Report"
    const val WRONG = "Something is wrong"
    const val MISS = "I miss something"
    /** Whom a build writes to unless whoever makes it says otherwise. */
    const val MAKERS = "hello@caboose.roundhouse.is"
    /** A share has to fit in one Android message between two apps. */
    const val MAX = 20_000
    const val WORDS = 10_000
    /** The field keeps more than the mail takes, so that a long paste is not lost without a word. The phone has to be able to save it. */
    const val FIELD = 50_000
    const val LONG = "Only the first 10,000 characters go into the mail."
    const val GONE = "[taken out]"

    fun offered(m: Message) = m.role == "assistant" && (m.kind == "text" || m.kind == "image") && splitDocs(m.content).first.isNotBlank()

    /** [attached] is how many pictures the mail can carry. */
    class Answer(val words: String, val picture: Boolean = false, val attached: Int = 0)
    /** One line of what goes along. [all] is what stands behind it, for the one that is too long for a line. */
    class Row(val label: String, val value: String, val all: String = "")
    class Clean(val text: String, val taken: List<String>)
    @Serializable data class SavedDraft(val wish: Boolean = false, val words: String = "", val onlyWords: Boolean = false, val back: List<String> = emptyList(), val placeId: String? = null) {
        val empty get() = words.isEmpty() && !wish && !onlyWords && back.isEmpty()
    }

    /** [back]: what looked like a key and was put back by the person. */
    data class Draft(
        val wish: Boolean = false, val words: String = "", val onlyWords: Boolean = false, val back: Set<String> = emptySet(),
        val app: String = "", val place: ReportPlace? = null, val server: String = "", val answer: Answer? = null, val most: Int = MAX, val mostWords: Int = WORDS,
    ) {
        private val said = clean(words.trim(), back)
        private val told = answer?.takeIf { !wish && !onlyWords }?.let { clean(it.words.trim(), back) }
        private fun cut(s: String, most: Int) = if (s.length > most) s.take(most).trimEnd() + "\n(The rest is left out.)" else s
        private val quote = told?.text?.let { cut(it, most) }
        val long get() = said.text.length > mostWords
        /** The words as they go. */
        val text = cut(said.text, mostWords)
        val taken get() = said.taken + told?.taken.orEmpty()
        val ready get() = said.text.isNotEmpty() || told != null
        val subject get() = if (wish) "A wish for Caboose" else "A problem in Caboose"
        val rows: List<Row> get() = if (onlyWords) emptyList() else buildList {
            add(Row("App, phone", app))
            if (wish) return@buildList
            place?.let { add(Row("Page", it.label)) }
            if (server.isNotEmpty()) add(Row("AI server", server))
            if (quote != null) add(Row(ANSWER, value(), quote))
        }
        private fun value(): String {
            val a = answer!!
            if (a.picture) return if (a.attached == 0) "The description of the picture" else if (a.attached == 1) "The picture you picked" else "The ${a.attached} pictures you picked"
            val n = a.words.split(Regex("\\s+")).count { it.isNotEmpty() }
            return "The one you picked, " + if (n == 1) "1 word" else "$n words"
        }
        private fun head() = answer!!.let { if (!it.picture) "The answer:" else when (it.attached) { 0 -> "The picture was made from this description:"; 1 -> "The picture is attached. It was made from this description:"; else -> "The ${it.attached} pictures are attached. They were made from this description:" } }
        val mail: String get() = listOfNotNull(
            text.ifEmpty { null },
            rows.filter { it.label != ANSWER }.joinToString("\n") { "${it.label}: ${it.value}" }.ifEmpty { null },
            quote?.let { "${head()}\n$it" },
        ).joinToString("\n\n")
    }
    const val ANSWER = "Answer"

    /** Forms that kept steps do not blank: more keys of servers, a name and password in an address, and bare random strings. */
    private val more = Regex("\\b(?:rh_|hf_|gsk_|glpat-|[sr]k_(?:live|test)_)[A-Za-z0-9_-]{16,}|(?<=\\b[Bb]earer )[A-Za-z0-9._~+/=-]{16,}|(?<=://)[^\\s/@:]*:[^\\s/@]+(?=@)")
    private val bare = Regex("(?<![A-Za-z0-9/_@])[A-Za-z0-9_+-]{16,}(?![A-Za-z0-9/_@])")

    /** [s] without the keys, passwords and codes that [KeepRules], [more] or [bare] knows by their form, apart from those in [back]. [Clean.taken] is in the order of the text. */
    fun clean(s: String, back: Set<String>): Clean {
        val masked = bare.replace(more.replace(KeepRules.blank(s), KeepRules.HIDDEN)) { if (KeepRules.isRandom(it.value)) KeepRules.HIDDEN else it.value }
        val parts = masked.split(KeepRules.HIDDEN)
        if (parts.size == 1) return Clean(s, emptyList())
        val out = StringBuilder(parts[0]); val taken = mutableListOf<String>()
        var at = parts[0].length
        parts.drop(1).forEachIndexed { i, next ->
            // The words between two of them stand in the text as they were, and the last ones at its end.
            val end = if (i == parts.size - 2) s.length - next.length else s.indexOf(next, at + 1).let { if (it < 0) at else it }
            val secret = s.substring(at, maxOf(at, end))
            if (secret in back) out.append(secret) else { out.append(GONE); taken += secret }
            out.append(next); at = maxOf(at, end) + next.length
        }
        return Clean(out.toString(), taken)
    }

    /** A model on somebody's own computer can be called by its file, whose folders can hold a name. */
    fun model(id: String) = if (id.startsWith("/") || '\\' in id) id.substringAfterLast('/').substringAfterLast('\\') else id
    fun server(kind: String, model: String) = listOf(kind, model).filter { it.isNotEmpty() }.joinToString(", ")
    /** What runs the server, by the names that Caboose has for it. Never the name or address that the person gave it. */
    private fun kind(sv: ModelServer, l: SavedList?) = sv.service?.name ?: l?.program?.label ?: if (l?.roundhouse == true && l.models.isNotEmpty()) "Roundhouse" else ""
    /** Said for a computer of the person, whose name is theirs. */
    const val OWN = "Own computer"
    /** The server of the chats. For an answer of another model only that model is known. [asked] is the name that was asked for, when it is known. */
    fun server(s: Settings, lists: Map<String, SavedList>, wrote: String?, asked: String? = null): String {
        val sv = s.of(ModelJob.Chat); val l = lists[sv.id]?.takeIf { it.url == sv.url }; val id = wrote?.ifBlank { null } ?: s.chatModel
        if (ComputerAsServer.row(asked ?: id)) return OWN
        return server(if (id == s.chatModel || l?.models.orEmpty().any { it.id == id }) kind(sv, l) else "", model(l?.title(id) ?: id))
    }

    /** [to] is empty in a build without an address: then the person picks who gets it. */
    fun who(to: String) = when (to) { "" -> "You pick the app it goes with, and who gets it."; MAKERS -> "Goes to the makers of Caboose. It is not public."; else -> "Goes to $to, the people who made this build. It is not public." }
    fun button(to: String) = if (to.isEmpty()) "Share" else "Send by mail"

    /** What the person reads once another app has it. Empty when none took it, which a note on the screen says. */
    fun after(w: Went, to: String) = when {
        w == Went.MAIL -> "It is in your mail app. It goes out when you send it there."
        w == Went.SHARE && to.isNotEmpty() -> "There is no mail app on this phone. Send it to $to with the app you pick."
        else -> ""
    }

    /** With [mail] only mail apps answer, with a draft to that address. Otherwise it is a plain share. */
    fun intent(d: Draft, pictures: List<Uri>, to: String, mail: Boolean): Intent {
        val i = if (mail && pictures.isEmpty()) Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
            else Intent(if (pictures.size > 1) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND).setType(if (pictures.isEmpty()) "text/plain" else "image/*")
        if (pictures.size == 1) i.putExtra(Intent.EXTRA_STREAM, pictures[0]) else if (pictures.size > 1) i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(pictures))
        if (pictures.isNotEmpty()) i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (to.isNotEmpty()) i.putExtra(Intent.EXTRA_EMAIL, arrayOf(to))
        if (mail && pictures.isNotEmpty()) i.selector = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
        return i.putExtra(Intent.EXTRA_SUBJECT, d.subject).putExtra(Intent.EXTRA_TEXT, d.mail)
    }

    enum class Went { MAIL, SHARE, NOWHERE }
    /** Opens the finished [mail], and the share sheet where no app takes it or the build has no address. */
    fun open(ctx: Context, mail: Intent?, share: Intent): Went {
        if (mail != null && runCatching { ctx.startActivity(mail) }.isSuccess) return Went.MAIL
        return if (ShareFiles.startOrSay(ctx, share, true)) Went.SHARE else Went.NOWHERE
    }

    fun words(m: Message) = PastChats.plain(splitDocs(m.content).first)
}

/** Unsent report drafts kept per target in [file], outside device backup, until sent or discarded. */
class ReportDrafts(private val file: File) {
    private var map: MutableMap<String, Report.SavedDraft> = loadAll()

    @Synchronized private fun loadAll(): MutableMap<String, Report.SavedDraft> {
        if (!file.isFile) return mutableMapOf()
        return runCatching { Json.decodeFromString<Map<String, Report.SavedDraft>>(file.readText()).toMutableMap() }.getOrDefault(mutableMapOf())
    }

    @Synchronized private fun write() {
        if (map.isEmpty()) {
            File(file.path + ".new").delete()
            file.delete()
            return
        }
        runCatching {
            file.parentFile?.mkdirs()
            val part = File(file.path + ".new")
            part.writeText(Json.encodeToString(map.toMap()))
            if (!part.renameTo(file)) { file.writeText(part.readText()); part.delete() }
        }
    }

    @Synchronized fun load(key: String): Report.SavedDraft? = map[key]?.takeUnless { it.empty }

    @Synchronized fun save(key: String, draft: Report.SavedDraft) {
        if (draft.empty) {
            if (map.remove(key) != null) write()
        } else if (map[key] != draft) {
            map[key] = draft
            write()
        }
    }

    @Synchronized fun clear(key: String) {
        if (map.remove(key) != null) write()
    }

    @Synchronized fun clearAll() {
        map.clear()
        write()
    }

    companion object {
        const val GENERAL = "general"
        fun key(answer: Message?): String = answer?.let { "answer:${it.conversationId}:${it.id}" } ?: GENERAL

        @Volatile private var shared: ReportDrafts? = null
        fun of(ctx: Context): ReportDrafts = shared ?: synchronized(this) {
            shared ?: ReportDrafts(File(ctx.applicationContext.noBackupFilesDir, "report-drafts.json")).also { shared = it }
        }
    }
}
