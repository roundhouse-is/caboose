package app.caboose.documents

import app.caboose.net.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object DocKind {
    const val MARKDOWN = "markdown"
    const val CSV = "csv"
    const val TEXT = "text"
    const val WEB = "html"
    /** Null for a kind that does not exist. Nothing at all is Markdown. */
    fun of(s: String?): String? = when (s?.trim()?.lowercase()) {
        null, "", "md", MARKDOWN, "document", "report" -> MARKDOWN
        CSV, "table", "spreadsheet" -> CSV
        TEXT, "txt", "plain", "code" -> TEXT
        WEB, "htm", "web", "page", "webpage", "web page" -> WEB
        else -> null
    }
}

/** One change to a text. [Part] names a heading or the number of a part, [End] adds. */
sealed interface Change {
    val put: String
    data class Find(val find: String, override val put: String) : Change
    data class Part(val part: String, override val put: String) : Change
    data class End(override val put: String) : Change
}

/** What a call of [DocWrite] says. [closed] is false when it ends in the middle. */
data class DocCall(val name: String, val about: String, val kind: String?, val text: String?, val changes: List<Change>, val closed: Boolean) {
    /** Why it cannot be done, in words for the model. Null when it can be tried. */
    val fault: String? get() = when {
        kind == null -> "kind is markdown, csv, text or html"
        text == null && changes.isEmpty() -> "text is needed for a new document, text or change for one that exists"
        (text?.length ?: 0) > DocWrite.MAX_CHARS -> "text: at most ${DocWrite.MAX_CHARS} characters"
        else -> null
    }

    /** The call as JSON that any server takes back. One that was cut off is refused as a part of the history. */
    fun json(): String = buildJsonObject {
        put("name", name)
        if (about.isNotEmpty()) put("about", about)
        if (kind != DocKind.MARKDOWN && kind != null) put("kind", kind)
        if (text != null) put("text", text)
        if (changes.isNotEmpty()) put("change", JsonArray(changes.map { c -> buildJsonObject {
            when (c) { is Change.Find -> put("find", c.find); is Change.Part -> put("part", c.part); is Change.End -> {} }
            put("put", c.put)
        } }))
    }.toString()

    companion object {
        const val NAME_CHARS = 80
        const val ABOUT_CHARS = 160

        /** Reads [raw], whole or as far as it has come. Null when it holds no object. */
        fun read(raw: String): DocCall? {
            val (o, closed) = LooseJson.read(raw) ?: return null
            fun first(vararg k: String) = k.firstNotNullOfOrNull { o[it]?.takeIf { v -> v !is JsonNull } }
            val text = words(first("text", "content", "body", "markdown", "html"))?.let(::tidy)?.takeIf { it.isNotBlank() }
            val changes = when (val c = first("change", "changes", "edits")) { is JsonArray -> c.mapNotNull { (it as? JsonObject)?.let(::change) }; is JsonObject -> listOfNotNull(change(c)); else -> emptyList() }
            val title = line(words(first("name", "title")), NAME_CHARS).ifBlank { text?.let { if (DocWeb.looksLike(it)) line(DocWeb.title(it), NAME_CHARS) else heading(it) }.orEmpty() }
            return DocCall(title, line(words(first("about", "summary", "description")), ABOUT_CHARS), DocKind.of((first("kind", "type", "format") as? JsonPrimitive)?.content).let { if (it == DocKind.MARKDOWN && text != null && DocWeb.looksLike(text)) DocKind.WEB else it }, text, if (text != null) emptyList() else changes, closed)
        }

        private fun change(o: JsonObject): Change? {
            fun s(vararg k: String) = k.firstNotNullOfOrNull { words(o[it]) }
            val put = s("put", "new", "new_text", "replace", "text")?.let(::tidy) ?: return null
            val find = s("find", "old", "old_text"); val part = s("part", "section", "heading")
            return if (!find.isNullOrBlank()) Change.Find(tidy(find), put) else if (!part.isNullOrBlank()) Change.Part(part.trim(), put) else if (put.isBlank()) null else Change.End(put)
        }

        /** A list of lines is a text too. */
        private fun words(e: JsonElement?): String? = when (e) {
            null, JsonNull -> null
            is JsonPrimitive -> e.content
            is JsonArray -> e.joinToString("\n") { (it as? JsonPrimitive)?.content ?: it.toString() }
            else -> e.toString()
        }

        private fun heading(t: String) = t.lineSequence().firstOrNull { it.startsWith("#") }?.let { line(it.trimStart('#'), NAME_CHARS) }.orEmpty()
        /** One line for a card. Marks of Markdown are not shown there. */
        internal fun line(s: String?, max: Int): String = clean(s.orEmpty()).replace(Regex("[*`#]+"), "").replace(Regex("\\s+"), " ").trim().let { if (it.length <= max) it else it.take(max - 1).let { t -> t.substringBeforeLast(' ', t) }.trimEnd(' ', ',') + "…" }

        /** The first heading of an answer. */
        fun titleOf(text: String): String? = heading(text).ifBlank { null }
        /** The first words of an answer, for the card. */
        fun about(text: String): String = line(text.lineSequence().firstOrNull { l -> l.any(Char::isLetter) && !l.startsWith("#") && !l.startsWith("|") }, 90)

        private val fence = Regex("^```(?:markdown|md|csv|text|txt|html)?[ \\t]*\\n([\\s\\S]*?)\\n?```$")
        /** Takes off a fence around all of it, and puts back line breaks that were escaped twice. */
        private fun tidy(s: String): String {
            val t = clean(s)
            val lines = if ('\n' !in t && t.split("\\n").size > 2) t.replace("\\n", "\n").replace("\\t", "\t").replace("\\\"", "\"") else t
            return fence.matchEntire(lines.trim())?.groupValues?.get(1) ?: lines
        }
        /** Signs that hide text or turn its direction go. Those that join letters in some scripts and in emoji stay. */
        private fun clean(s: String) = s.filter { c -> c == '\n' || c == '\t' || !(Character.isISOControl(c) || c in '‪'..'‮' || c in '⁦'..'⁩' || c == '​' || c == '\uFEFF') }
    }
}

/**
 * Reads the arguments of a call that may not be whole or not quite right: cut off at the end, or with quotes inside a text that
 * should have been escaped. What is right is read by the usual reader.
 */
internal class LooseJson private constructor(private val s: String) {
    private var i = 0
    private var cut = false

    private fun skip() { while (i < s.length && s[i].isWhitespace()) i++ }
    private fun value(): JsonElement? {
        skip()
        if (i >= s.length) { cut = true; return null }
        return when (s[i]) { '{' -> obj(); '[' -> arr(); '"' -> JsonPrimitive(str(false)); else -> bare() }
    }
    private fun obj(): JsonObject {
        val m = LinkedHashMap<String, JsonElement>(); i++
        while (!cut) {
            skip()
            if (i >= s.length) { cut = true; break }
            if (s[i] == '}') { i++; break }
            if (s[i] != '"') { i++; continue }
            val k = str(true); skip()
            if (cut || i >= s.length) { cut = true; break }
            if (s[i] != ':') continue
            i++
            value()?.let { m[k] = it }
        }
        return JsonObject(m)
    }
    private fun arr(): JsonArray {
        val l = mutableListOf<JsonElement>(); i++
        while (!cut) {
            skip()
            if (i >= s.length) { cut = true; break }
            if (s[i] == ']') { i++; break }
            if (s[i] == ',' || s[i] == '}' || s[i] == ':') { i++; continue }
            value()?.let { l += it }
        }
        return JsonArray(l)
    }
    private fun bare(): JsonElement? {
        val from = i
        while (i < s.length && s[i] !in ",}] \n\t\r") i++
        if (i == from) i++
        if (i >= s.length) cut = true
        return runCatching { Json.parseToJsonElement(s.substring(from, i)) }.getOrNull() as? JsonPrimitive
    }
    private fun str(key: Boolean): String {
        val b = StringBuilder(); i++
        while (i < s.length) {
            val c = s[i]
            if (c == '"' && ends(i + 1, key)) { i++; return b.toString() }
            if (c != '\\') { b.append(c); i++; continue }
            val n = s.getOrNull(i + 1) ?: break
            if (n == 'u') {
                if (i + 6 > s.length) break
                val h = s.substring(i + 2, i + 6).toIntOrNull(16)
                if (h == null) { b.append("\\u"); i += 2 } else { b.append(h.toChar()); i += 6 }
                continue
            }
            b.append(when (n) { 'n' -> '\n'; 't' -> '\t'; 'r' -> '\r'; 'b' -> '\b'; 'f' -> '\u000c'; else -> n }); i += 2
        }
        i = s.length; cut = true
        // Half of a sign that takes two.
        if (b.isNotEmpty() && b.last().isHighSurrogate()) b.setLength(b.length - 1)
        return b.toString()
    }
    /** Whether a quote before [at] ends its string: what follows has to go on as JSON does. */
    private fun ends(at: Int, key: Boolean): Boolean {
        val rest = after.matchAt(s, at)?.value ?: return false
        return if (key) rest.trimStart().let { it.isEmpty() || it[0] == ':' } else !rest.trimStart().startsWith(":")
    }

    companion object {
        private val after = Regex("\\s*(?:$|:|,\\s*(?:$|[{\\[]|\"(?:\\w*$|\\w+\"\\s*(?:$|:)))|[}\\]]\\s*(?:$|[,}\\]]))")
        private val fence = Regex("^```[a-zA-Z]*\\s*|\\s*```$")

        /** The object in [raw], and whether it was whole. */
        fun read(raw: String): Pair<JsonObject, Boolean>? {
            var s = raw.trim()
            repeat(2) {
                when (val e = runCatching { Json.parseToJsonElement(s) }.getOrNull()) {
                    is JsonObject -> return e to true
                    is JsonPrimitive -> if (e.isString) s = e.content.trim() else return null
                    else -> {}
                }
            }
            s = s.replace(fence, "")
            if (!s.startsWith("{")) return null
            val r = LooseJson(s)
            return (r.value() as? JsonObject)?.let { it to !r.cut }
        }
    }
}
