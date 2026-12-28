package app.caboose.ui

import android.net.Uri
import app.caboose.docs.DocMessage
import app.caboose.docs.DocText
import java.io.File

const val MAX_ATTACH = 4
/** Pages of a PDF without words that go as pictures. */
internal const val PDF_PAGES = 3

sealed interface Attachment {
    val name: String
    /** [of] and [page] say which file and page it shows, when it is one of a PDF. [turned]: picked as the one to change, for Make a picture. */
    data class Image(val uri: Uri, override val name: String, val of: String = "", val page: Int = 0, val turned: Boolean = false) : Attachment
    /** [id] names its text on the phone once the message is sent. [pdf] is the draft's copy of the file, when pages of it can still be looked at. */
    class Doc(override val name: String, val text: DocText, val id: String = DocMessage.id(), val pdf: File? = null) : Attachment {
        fun named(name: String) = Doc(name, text, id, pdf)
    }
}

/** Those that the person attached by themselves. A mail and all that came with it do not count for [MAX_ATTACH]. */
fun List<Attachment>.own(): List<Attachment> { val mail = filterIsInstance<Attachment.Doc>().filter { it.text.mail.isNotEmpty() }.mapTo(HashSet()) { it.id }; return filter { a -> if (a is Attachment.Doc) a.text.mail.isEmpty() else (a as Attachment.Image).of !in mail } }
/** The mail [d] with its files and their pictures. */
fun List<Attachment>.together(d: Attachment.Doc): List<Attachment> {
    val docs = filterIsInstance<Attachment.Doc>(); val l = listOf(d) + docs.drop(docs.indexOf(d) + 1).takeWhile { it.text.mail == app.caboose.docs.ChatMail.WITH }; val ids = l.map { it.id }.toSet()
    return l + filterIsInstance<Attachment.Image>().filter { it.of in ids }
}
/** The mails that wait beside the text box, as cards. */
fun List<Attachment>.mailCards(ctx: Int): List<Pair<Attachment.Doc, app.caboose.docs.ChatMail.Card>> {
    val docs = filterIsInstance<Attachment.Doc>(); val whole = DocMessage.whole(docs.map { Triple(it.name, it.id, it.text) }, ctx)
    val pictures = filterIsInstance<Attachment.Image>().groupBy { it.of }
    return app.caboose.docs.ChatMail.cards(docs.map { Triple(it.name, it.text.status, it.id in whole) }).map { c -> docs[c.at].let { d -> d to app.caboose.docs.ChatMail.Card(c.at, c.subject, c.sender, c.files + pictures[d.id].orEmpty().map { it.name }.distinct(), c.long) } }
}

/** The files of a message. One with unread pages says which of them go along as pictures, after the user may have removed some. */
fun docsOf(attach: List<Attachment>): List<Attachment.Doc> = attach.filterIsInstance<Attachment.Doc>().map { d ->
    if (d.text.scan == null) d else Attachment.Doc(d.name, d.text.with(attach.filterIsInstance<Attachment.Image>().filter { it.of == d.id }.map { it.page }), d.id, d.pdf)
}

enum class FileKind { Text, Image, Pdf, Word, OpenText, Sheet, Rich, Html, Unsupported }

private val textExt = setOf("txt", "md", "csv", "tsv", "json", "xml", "yaml", "yml", "log", "kt", "java", "py", "js", "ts", "css", "sh", "toml", "ini", "sql", "c", "h", "cpp", "rs", "go")
private val textMime = setOf("application/json", "application/xml", "application/x-yaml", "application/javascript", "application/x-sh", "application/sql", "application/toml")
private val kinds = mapOf("pdf" to FileKind.Pdf, "docx" to FileKind.Word, "dotx" to FileKind.Word, "docm" to FileKind.Word, "odt" to FileKind.OpenText, "xlsx" to FileKind.Sheet, "xlsm" to FileKind.Sheet, "rtf" to FileKind.Rich, "html" to FileKind.Html, "htm" to FileKind.Html)
/** What the file picker and the share sheet name these files. */
val docMime = mapOf("application/pdf" to FileKind.Pdf, "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to FileKind.Word, "application/vnd.oasis.opendocument.text" to FileKind.OpenText,
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to FileKind.Sheet, "application/rtf" to FileKind.Rich, "text/rtf" to FileKind.Rich, "text/html" to FileKind.Html)

fun classify(mime: String?, name: String): FileKind {
    val m = mime.orEmpty().lowercase()
    val ext = name.substringAfterLast('.', "").lowercase()
    return when {
        m.startsWith("image/") -> FileKind.Image
        // The ending first: some apps call every file of Word the same.
        kinds[ext] != null -> kinds.getValue(ext)
        docMime[m] != null -> docMime.getValue(m)
        m.startsWith("text/") || m in textMime || ext == "csv" || ((m.isEmpty() || m == "application/octet-stream") && ext in textExt) -> FileKind.Text
        else -> FileKind.Unsupported
    }
}

/** The typed text with its files, for a chat model whose window is [ctx]. It rides in the stored message so every later turn replays the same bytes. */
fun withDocs(text: String, docs: List<Attachment.Doc>, ctx: Int): String = text + DocMessage.compose(docs.map { Triple(it.name, it.id, it.text) }, ctx)

/** Messages from before files were read in pages hold "[attached: name]" and a code block. */
private val older = Regex("""\[attached: ([^\]\n]*)]\n```""")

/** The typed text, and name and state of the attached files, for showing a bubble without the file bodies. */
fun splitDocs(content: String): Pair<String, List<Pair<String, String>>> {
    val i = content.indexOf(DocMessage.MARK)
    if (i < 0) return content to emptyList()
    val now = DocMessage.all(content).map { it.name to it.status }
    return content.substring(0, i) to now.ifEmpty { older.findAll(content, i).map { m -> m.groupValues[1].let { it.substringBefore(", cut") to if (it.endsWith(", cut")) "The start was read" else "" } }.toList() }
}

/** Said in Live when [model] let the person wait [ms] for its first words. Only what was measured is said, and nobody else is put in its place. [busy]: it used a tool first, or a photo went along, which another model may have read. */
fun liveWait(model: String, ms: Long, busy: Boolean): String =
    if (busy || ms < 8_000) "" else "$model took ${ms / 1_000} seconds to begin. You can pick another chat model in Settings, Models."

/** "Always for ...": saves every tool the card names, only for classes [GateRule] allows. The caller has already checked the user's choice. */
fun rememberApproval(prefs: app.caboose.data.Prefs, g: GateReq) {
    if (app.caboose.agent.GateRule.canAlways(g.step.risk)) {
        val save = g.saves.ifEmpty { listOf(g.tool) }.filter { it.isNotBlank() }
        if (save.isNotEmpty()) prefs.update { it.copy(toolPerm = it.toolPerm + save.map { n -> n to "auto" }) }
    }
}

/** The "Always" button: "Always for this tool" when it saves only its own step's tool, else the plain names of the tools it allows; null when this gate cannot be remembered. */
fun gateAlwaysText(g: GateReq): String? {
    if (!app.caboose.agent.GateRule.canAlways(g.step.risk)) return null
    val names = g.saves.ifEmpty { listOf(g.tool) }.filter { it.isNotBlank() }.distinct()
    if (names.isEmpty()) return null
    val own = g.own.ifBlank { app.caboose.agent.Builtins.all.firstOrNull { it.label == g.step.name }?.name ?: g.tool }
    if (names == listOf(own)) return "Always for this tool"
    val plain = names.map { app.caboose.agent.ToolNames.plain(it) }
    val named = if (plain.size == 1) plain[0] else plain.dropLast(1).joinToString(", ") + " and " + plain.last()
    return "Always for $named"
}

/** The last words of [text], at most [max] characters, for a caption that follows speech. It starts with a whole word. */
fun lastWords(text: String, max: Int): String {
    if (text.length <= max) return text
    val tail = text.takeLast(max)
    return "… " + (if (text[text.length - max - 1].isWhitespace()) tail else tail.substringAfter(' ', tail)).trimStart()
}

// "1." at the start of a line is a list item, not a sentence. A Chinese or Japanese stop has no space after it.
private val SentenceEnd = Regex("""(?<!^\s{0,8}\d{1,3})[.!?…]+["')\]*_]*\s|[\u3002\uFF01\uFF1F]["')\]*_\u300D\u300F]*|\n""")

/**
 * How much of [text] the voice can take now, or 0 to wait for more. While an answer is still coming in, a full stop at its end says
 * nothing yet: the next piece may make "1." into "1.6 million". [done] means that no more will come.
 */
internal fun breath(text: CharSequence, done: Boolean): Int =
    SentenceEnd.find(text)?.let { it.range.last + 1 } ?: when {
        text.length > 220 -> text.lastIndexOf(' ', 220).takeIf { it > 40 } ?: if (text[219].isHighSurrogate()) 219 else 220
        done && text.isNotBlank() -> text.length
        else -> 0
    }

/** The words of an answer without the marks that are only for the eye. */
internal fun spoken(text: String) = text.replace(Regex("[*`#>_]"), "").trim()

/** The words on the Live screen: the sentence the voice is at, before that the first one, and the end of the answer when there is no voice. */
internal fun liveCaption(said: String, saying: String, voice: Boolean): String {
    if (saying.isNotBlank()) return saying
    val text = spoken(said)
    return if (voice) breath(text, done = true).let { text.take(it).trim() } else lastWords(text, 180)
}

/** True when [head] holds every word of the tool's name already, as "Start a 20 minute timer" does for "Start a timer". */
fun saysTool(head: String, tool: String): Boolean { val has = head.lowercase().split(Regex("\\W+")); return tool.lowercase().split(Regex("\\W+")).all { it in has } }

/** The tool's plain words under an approval title, or null when the title says them or the name is still a tool identifier. One place for every approval card. */
fun gateToolLine(head: String, name: String): String? {
    val words = app.caboose.agent.ToolNames.plain(name)
    if (name in setOf("app.change", "app_change", "App change") || words in setOf("app.change", "app_change", "App change")) return null
    if (words == name && ('.' in words || '_' in words || '/' in words)) return null
    return words.takeIf { it.isNotBlank() && !saysTool(head, it) }
}

/** One line for a decided gate, e.g. "Text drafted". It says only what is known: the calendar and clock apps do not tell whether the event was saved or the alarm set. */
fun receiptText(label: String, decision: String, result: String = ""): String {
    app.caboose.surfaces.PhoneStart.waiting(result)?.let { return "Not done yet. Tap the notification to $it." }
    val what = when (label) {
        "app.change", "app_change", "App change" -> app.caboose.agent.SelfHelp.receipt(result)
        "calendar.add" -> app.caboose.calendar.CalendarAdd.added(result) ?: if (result.startsWith(app.caboose.calendar.CalendarAdd.THERE)) app.caboose.calendar.CalendarAdd.THERE else "Event opened in your calendar app to save"
        "calendar.change" -> app.caboose.calendar.CalendarAdd.added(result) ?: "Nothing to change in the calendar"
        "reminder.add" -> "Reminder set"
        app.caboose.notforme.NotForMeTool.LABEL -> app.caboose.notforme.NotForMeTool.receipt(result)
        "alarm.set" -> "Alarm handed to the clock app"
        "timer.set" -> "Timer handed to the clock app"
        "message.draft" -> "Text drafted"
        "maps.open" -> "Maps app opened"
        "phone.open" -> if (result.startsWith(app.caboose.browser.QuietRead.BUTTON)) "Link offered" else "Opened link"
        else -> app.caboose.agent.ToolNames.plain(label) + ": done"
    }
    return what + when (decision) { "always" -> ", always allowed"; "auto" -> ", auto mode"; else -> "" }
}
