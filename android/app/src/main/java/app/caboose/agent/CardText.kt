package app.caboose.agent

import kotlinx.serialization.json.*

/**
 * Cards that a model wrote as text: JSON in its answer or in what a script printed, in place of a call of `ui_show`. They go through
 * the same checks as a call. Only an object that has nothing but the fields of a card counts, so JSON that somebody asked for stays.
 */
object CardText {
    /** [json] is the card, [at] where it stands with its fence or its call around it. */
    class Hit(val at: IntRange, val json: JsonObject)

    private val TYPES = UiShow.TYPES - "code"
    private val FIELDS = setOf("v", "type", "title", "alt", "rows", "cols", "text", "x", "y", "series", "kind", "unit", "facts", "actions", "detail", "status", "tool", "link", "multi", "more",
        "labels", "values", "data", "names", "categories", "low", "high", "items", "columns", "headers", "options", "chart_type")
    private val CHART = setOf("x", "labels", "series", "values", "rows", "y", "data", "names")
    private val BEFORE = Regex("(<tool_call>\\s*)?(ui[_.]show\\s*\\(?\\s*)?\\z")
    private val AFTER = Regex("^(\\s*\\);?)?(\\s*</tool_call>)?")
    private val FENCE_BEFORE = Regex("```[a-zA-Z_]*[ \\t]*\\n\\s*\\z")
    private val FENCE_AFTER = Regex("^\\s*\\n?[ \\t]*```")
    private val OPEN_FENCE = Regex("\\s*```[a-zA-Z_]*\\s*`{0,2}\\z")
    /** The start of a card that is still being written. */
    private val BEGUN = Regex("(```[a-zA-Z_]*[ \\t]*\\n\\s*)?(ui[_.]show\\s*\\(\\s*)?\\{\\s*[\"'](type|name)[\"']\\s*:\\s*[\"'](${(TYPES + "ui_show").joinToString("|")})[\"']")

    private fun ours(o: JsonObject): Boolean {
        val type = (o["type"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()
        val kind = (o["kind"] as? JsonPrimitive)?.contentOrNull
        if (!o.keys.all { it in FIELDS }) return false
        val chart = type == "chart" || ChartData.kindOf(type ?: kind) != null && type != "table"
        return if (chart) o.keys.any { it in CHART } && "options" !in o && o["data"] !is JsonObject else type in TYPES
    }
    /** `{"name": "ui_show", "arguments": {...}}`, the way a call looks when a server does not take it for one. */
    private fun call(o: JsonObject): JsonObject? = if ((o["name"] as? JsonPrimitive)?.contentOrNull?.replace('.', '_') != UiShow.NAME) null
        else (o["arguments"] ?: o["parameters"]).let { a -> a as? JsonObject ?: (a as? JsonPrimitive)?.contentOrNull?.let { read(it) } }

    private fun read(s: String): JsonObject? = runCatching { Json.parseToJsonElement(s) }.getOrNull() as? JsonObject ?: runCatching { Json.parseToJsonElement(pythonAsJson(s)) }.getOrNull() as? JsonObject

    /** A Python dict as it is printed: single quotes, None, True and False. */
    internal fun pythonAsJson(s: String): String {
        val out = StringBuilder(); var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\'' || c == '"') {
                val word = StringBuilder(); i++
                while (i < s.length && s[i] != c) { if (s[i] == '\\' && i + 1 < s.length) { i++; word.append(when (s[i]) { 'n' -> '\n'; 't' -> '\t'; else -> s[i] }) } else word.append(s[i]); i++ }
                out.append(JsonPrimitive(word.toString()).toString()); i++
            } else if (c.isLetter()) {
                val w = s.substring(i).takeWhile { it.isLetter() }
                out.append(when (w) { "None", "nan", "NaN" -> "null"; "True" -> "true"; "False" -> "false"; else -> w }); i += w.length
            } else { out.append(c); i++ }
        }
        return out.toString().replace(Regex(",\\s*([}\\]])"), "$1")
    }

    /** Where the object that starts at [from] ends, -1 when it does not. */
    private fun close(s: String, from: Int): Int {
        var depth = 0; var quote = ' '; var i = from
        while (i < s.length) {
            val c = s[i]
            if (quote != ' ') { if (c == '\\') i++ else if (c == quote) quote = ' ' }
            else when (c) { '"', '\'' -> quote = c; '{', '[' -> depth++; '}', ']' -> if (--depth == 0) return i }
            i++
        }
        return -1
    }

    fun find(text: String): List<Hit> {
        val out = mutableListOf<Hit>()
        var i = text.indexOf('{')
        while (i >= 0) {
            val end = close(text, i)
            if (end < 0) { i = text.indexOf('{', i + 1); continue }
            val src = text.substring(i, end + 1)
            val o = if (src.length <= UiShow.MAX_ARGS) read(src) else null
            val card = o?.let { call(it) ?: it }?.takeIf { ours(it) && UiShow.check(it, UiShow.Trust.None) is UiShow.Checked.Valid }
            if (card == null) { i = text.indexOf('{', i + 1); continue }
            var a = BEFORE.find(text.substring(0, i))?.range?.first ?: i
            var b = end + 1 + (AFTER.find(text.substring(end + 1))?.value?.length ?: 0)
            val open = FENCE_BEFORE.find(text.substring(0, a)); val shut = FENCE_AFTER.find(text.substring(b))
            if (open != null && shut != null) { a = open.range.first; b += shut.value.length }
            out += Hit(a until b, card)
            i = text.indexOf('{', b)
        }
        return out
    }

    /** [text] without [hits]. */
    fun without(text: String, hits: List<Hit>): String {
        if (hits.isEmpty()) return text
        val sb = StringBuilder(); var at = 0
        hits.forEach { sb.append(text, at, it.at.first); at = it.at.last + 1 }
        return sb.append(text.substring(at)).toString().replace(Regex("[ \\t]+\\n"), "\n").replace(Regex("\\n{3,}"), "\n\n").trim()
    }

    /** The words of an answer that is still being written: no card in them, and no half of one. */
    fun soFar(text: String): String {
        if ('{' !in text) return text
        val hits = find(text)
        // The fence around a card closes a little later than the card.
        val t = without(text, hits).let { if (hits.isEmpty()) it else it.replace(OPEN_FENCE, "") }
        return BEGUN.find(t)?.let { t.take(it.range.first).trimEnd() } ?: t
    }

    private val MAY_BEGIN = Regex("(<tool_call>\\s*|ui[_.]show\\s*\\(?\\s*)\\z")
    private val OBJECT = Regex("\\{\\s*([\"'].*)?\\z", RegexOption.DOT_MATCHES_ALL)

    /**
     * For a voice, which cannot take words back: [given] without its whole cards, and how much of that can be said now. It waits at an
     * object that is still open, as that may become a card. With [done] no more will come, and a card that was cut off is left out.
     */
    fun sayable(given: String, done: Boolean): Pair<String, Int> {
        // It comes a little later than the card that it closes.
        val text = given.replace("</tool_call>", "")
        if ('{' !in text && !MAY_BEGIN.containsMatchIn(text)) return text to text.length
        fun cut(s: String) = buildString { var at = 0; find(s).forEach { append(s, at, it.at.first).append('\n'); at = it.at.last + 1 }; append(s, at, s.length) }
        if (done) return cut(text).let { t -> BEGUN.find(t)?.let { t.substring(0, it.range.first) } ?: t }.let { it to it.length }
        // A card inside of one that is still open is not looked at before that one is whole.
        val open = text.indices.firstOrNull { text[it] == '{' && OBJECT.matchesAt(text, it) && close(text, it) < 0 } ?: text.length
        val head = cut(text.substring(0, open))
        return head + text.substring(open) to (MAY_BEGIN.find(head)?.range?.first ?: head.length)
    }
}
