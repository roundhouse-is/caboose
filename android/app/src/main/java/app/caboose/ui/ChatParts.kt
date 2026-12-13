package app.caboose.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

const val MAX_ATTACH = 4
/** Characters of a text file that go to the model. */
const val TEXT_CAP = 24_000
internal const val PDF_PAGES = 3

sealed interface Attachment {
    val name: String
    data class Image(val uri: Uri, override val name: String) : Attachment
    data class Doc(override val name: String, val text: String, val truncated: Boolean) : Attachment
}

enum class FileKind { Text, Image, Pdf, Unsupported }

private val textExt = setOf("txt", "md", "csv", "tsv", "json", "xml", "yaml", "yml", "log", "kt", "java", "py", "js", "ts", "html", "css", "sh", "toml", "ini", "sql", "c", "h", "cpp", "rs", "go")
private val textMime = setOf("application/json", "application/xml", "application/x-yaml", "application/javascript", "application/x-sh", "application/sql", "application/toml")

fun classify(mime: String?, name: String): FileKind {
    val m = mime.orEmpty().lowercase()
    val ext = name.substringAfterLast('.', "").lowercase()
    return when {
        m.startsWith("image/") -> FileKind.Image
        m == "application/pdf" || ext == "pdf" -> FileKind.Pdf
        m.startsWith("text/") || m in textMime || ((m.isEmpty() || m == "application/octet-stream") && ext in textExt) -> FileKind.Text
        else -> FileKind.Unsupported
    }
}

private const val MARK = "\n\n[attached: "

/** A file's text rides in the stored message so every later turn replays the same bytes. */
fun withDocs(text: String, docs: List<Attachment.Doc>): String =
    text + docs.joinToString("") { d -> MARK + d.name + (if (d.truncated) ", cut" else "") + "]\n```\n" + d.text + "\n```" }

/** The typed text and the names of attached files, for showing a bubble without the file bodies. */
fun splitDocs(content: String): Pair<String, List<String>> {
    val i = content.indexOf(MARK)
    if (i < 0) return content to emptyList()
    val names = Regex("""\[attached: ([^\]\n]*)]\n```""").findAll(content, i).map { it.groupValues[1].substringBefore(", cut") }.toList()
    return content.substring(0, i) to names
}

/** The chip in Live names the route when the model is an alias, the concrete id otherwise. */
fun routeLabel(alias: Boolean?, id: String): String = if (alias == true) "auto" else id

sealed interface Loaded {
    data class Ok(val items: List<Attachment>, val note: String = "") : Loaded
    data class No(val why: String) : Loaded
}

private fun displayName(ctx: Context, uri: Uri): String =
    runCatching { ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()
        ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"

/** Reads a picked file. [room] is how many more attachments fit, [vision] whether the chat model can see. [page] names the file for each PDF page. */
suspend fun loadFile(ctx: Context, uri: Uri, room: Int, vision: Boolean, page: () -> File): Loaded = withContext(Dispatchers.IO) {
    val name = displayName(ctx, uri)
    when (classify(ctx.contentResolver.getType(uri), name)) {
        FileKind.Image -> if (vision) Loaded.Ok(listOf(Attachment.Image(uri, name))) else Loaded.No("This model cannot read images.")
        FileKind.Text -> runCatching {
            val buf = CharArray(TEXT_CAP + 1)
            val n = ctx.contentResolver.openInputStream(uri)!!.reader().use { it.read(buf, 0, buf.size) }
            if (n <= 0) Loaded.No("$name is empty.") else Loaded.Ok(listOf(Attachment.Doc(name, String(buf, 0, minOf(n, TEXT_CAP)), n > TEXT_CAP)))
        }.getOrElse { Loaded.No("Could not read $name.") }
        FileKind.Pdf -> if (!vision) Loaded.No("PDFs are read as page images, and this model cannot read images.") else runCatching {
            val out = mutableListOf<Attachment>()
            ctx.contentResolver.openFileDescriptor(uri, "r")!!.use { pfd: ParcelFileDescriptor ->
                PdfRenderer(pfd).use { r ->
                    for (p in 0 until minOf(r.pageCount, PDF_PAGES, room)) r.openPage(p).use { sheet ->
                        val s = 1400f / maxOf(sheet.width, sheet.height)
                        val bmp = Bitmap.createBitmap((sheet.width * s).toInt().coerceAtLeast(1), (sheet.height * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(android.graphics.Color.WHITE)
                        sheet.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val f = page()
                        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                        out += Attachment.Image(Uri.fromFile(f), "$name p${p + 1}")
                    }
                }
            }
            Loaded.Ok(out, if (out.isNotEmpty()) "Attached the first ${out.size} page${if (out.size > 1) "s" else ""} of $name." else "")
        }.getOrElse { Loaded.No("Could not open $name.") }
        FileKind.Unsupported -> Loaded.No("Caboose can attach text, PDF and image files. $name is none of those.")
    }
}


/** "Always for this tool": only for classes [GateRule] allows. The caller has already checked the user's choice. */
fun rememberApproval(prefs: app.caboose.data.Prefs, g: GateReq) {
    if (g.tool.isNotBlank() && app.caboose.agent.GateRule.canAlways(g.step.risk)) prefs.update { it.copy(toolPerm = it.toolPerm + (g.tool to "auto")) }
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

/** One line for a decided gate, e.g. "Text drafted, once". It says only what is known: the calendar and clock apps do not tell whether the event was saved or the alarm set. */
fun receiptText(label: String, decision: String, result: String = ""): String {
    app.caboose.surfaces.PhoneStart.waiting(result)?.let { return "Not done yet. Tap the notification to $it." }
    val what = when (label) {
        "calendar.add" -> "Event opened in your calendar app to save"
        "alarm.set" -> "Alarm handed to the clock app"
        "timer.set" -> "Timer handed to the clock app"
        "message.draft" -> "Text drafted"
        "maps.open" -> "Maps app opened"
        "phone.open" -> "Opened link"
        else -> app.caboose.agent.ToolNames.plain(label) + ": done"
    }
    return what + when (decision) { "always" -> ", always allowed"; "auto" -> ", auto mode"; else -> ", once" }
}
