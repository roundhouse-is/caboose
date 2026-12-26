package app.caboose.agent

import app.caboose.data.ModelJob
import app.caboose.data.Settings
import app.caboose.net.Decide
import app.caboose.net.Scored
import kotlinx.serialization.json.*

/** A tool call that a model wrote in its text instead of through the tool interface. */
data class WrittenCall(val name: String, val args: JsonObject)

/**
 * Tool calls written as text. Some models, or the templates of some servers, put a call into the answer: as `name(key="value")`, as
 * JSON with a name and arguments, in `<tool_call>` or `<function=...>` tags, or in DeepSeek's DSML markup. Such a text is taken for
 * calls only when it holds nothing else, so that an answer that shows code is left as it is.
 */
object TextCalls {
    /** A chance of at least this from the decision model that a written name means a tool. */
    const val MEANS_AT = 0.6
    private const val NONE = "none"
    const val WAIT_MS = 3_000L

    private const val NAME = "[A-Za-z_][A-Za-z0-9_.\\-]*"
    private val fence = Regex("^```[A-Za-z]*\\s*\\n?(.*?)\\n?```$", RegexOption.DOT_MATCHES_ALL)
    private val bar = "[|\\uFF5C]"
    private val dsmlInvoke = Regex("<${bar}DSML${bar}invoke\\s+name=\"([^\"]+)\"\\s*>(.*?)</${bar}DSML${bar}invoke>", RegexOption.DOT_MATCHES_ALL)
    private val dsmlParam = Regex("<${bar}DSML${bar}parameter\\s+name=\"([^\"]+)\"(?:\\s+string=\"(true|false)\")?\\s*>(.*?)</${bar}DSML${bar}parameter>", RegexOption.DOT_MATCHES_ALL)
    private val dsmlWrap = Regex("</?${bar}DSML${bar}function_calls>")
    private val function = Regex("<function=($NAME)>(.*?)(?:</function>|$)", RegexOption.DOT_MATCHES_ALL)
    private val parameter = Regex("<parameter=([^>]+)>(.*?)</parameter>", RegexOption.DOT_MATCHES_ALL)
    private val tagged = Regex("<tool_call>(.*?)(?:</tool_call>|$)", RegexOption.DOT_MATCHES_ALL)
    private val bare = Regex("^\\s*($NAME)\\s*\\((.*)\\)\\s*;?\\s*$", RegexOption.DOT_MATCHES_ALL)

    /** The blocks of written calls, and what is left of one whose beginning did not come. [end]: where a block that is not closed ends. */
    private fun blocks(end: String) = Regex("<tool_call>.*?(?:</tool_call>$end)|<function=$NAME>.*?(?:</function>$end)|<${bar}DSML${bar}function_calls>.*?(?:</${bar}DSML${bar}function_calls>$end)|" +
        "(?:(?:$NAME)?>\\s*)?<parameter=[^>]*>.*?(?:</function>(?:\\s*</tool_call>)?|</tool_call>$end)|</parameter>|</function>|</tool_call>", RegexOption.DOT_MATCHES_ALL)
    private val block = blocks("|$"); private val closed = blocks("")
    private val openers = listOf("<tool_call>", "<function=", "<|DSML|function_calls>", "<｜DSML｜function_calls>", "<parameter=")
    private val tags = openers + listOf("</parameter>", "</function>", "</tool_call>")
    private const val GAP = '\u0000'

    /** The words of an answer without the calls written into them, and those calls. */
    data class Lifted(val text: String, val calls: List<WrittenCall>)

    /**
     * Takes the blocks of written calls out of an answer that has words besides them, as a model that speaks writes them into its
     * transcript. A block that is not closed yet, and the start of a tag at the end, go too, so that no markup shows while it streams.
     */
    fun lift(text: String): Lifted {
        if ('<' !in text) return Lifted(text, emptyList())
        val calls = mutableListOf<WrittenCall>()
        var t = block.replace(text) { m -> calls += parse(m.value); GAP.toString() }
        val lt = t.lastIndexOf('<')
        if (lt >= 0 && tags.any { it.startsWith(t.substring(lt)) }) t = t.substring(0, lt) + GAP
        if (GAP !in t) return Lifted(text, calls)
        return Lifted(t.replace(Regex("\\s*$GAP[\\s$GAP]*"), " ").trim(), calls)
    }

    /** Words that come in pieces, without the calls written into them. What may still become one waits for the next piece. */
    class Unmarked {
        private var held = ""
        fun add(piece: String): String {
            held += piece
            if ('<' !in held) return held.also { held = "" }
            val t = closed.replace(held, "")
            val at = openers.map { t.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: t.lastIndexOf('<').takeIf { lt -> lt >= 0 && tags.any { it.startsWith(t.substring(lt)) } } ?: t.length
            held = t.substring(at)
            return t.substring(0, at)
        }
        /** Nothing more comes: a sign that became no tag is a word, and a block that nobody closed is none. */
        fun end(): String = held.let { h -> held = ""; if (openers.any { h.startsWith(it) }) "" else h }
    }

    /** The calls when [text] holds nothing but calls, else none. */
    fun parse(text: String): List<WrittenCall> {
        val t = text.trim().let { s -> fence.matchEntire(s)?.groupValues?.get(1)?.trim() ?: s }.removeSurrounding("`").trim()
        if (t.isEmpty()) return emptyList()
        dsml(t)?.let { return it }
        xml(t)?.let { return it }
        json(t)?.let { return it }
        return lines(t)
    }

    private fun dsml(t: String): List<WrittenCall>? {
        val found = dsmlInvoke.findAll(t).toList().takeIf { it.isNotEmpty() } ?: return null
        if (dsmlWrap.replace(dsmlInvoke.replace(t, ""), "").isNotBlank()) return emptyList()
        return found.map { m ->
            WrittenCall(m.groupValues[1].trim(), buildJsonObject {
                dsmlParam.findAll(m.groupValues[2]).forEach { p -> put(p.groupValues[1], if (p.groupValues[2] == "false") value(p.groupValues[3].trim()) else JsonPrimitive(p.groupValues[3])) }
            })
        }
    }

    private fun xml(t: String): List<WrittenCall>? {
        val inner = tagged.findAll(t).toList()
        val body = if (inner.isEmpty()) t else {
            if (tagged.replace(t, "").isNotBlank()) return emptyList()
            inner.joinToString("\n") { it.groupValues[1].trim() }
        }
        val fns = function.findAll(body).toList()
        if (fns.isEmpty()) return if (inner.isEmpty()) null else inner.flatMap { one(it.groupValues[1].trim()) ?: return emptyList() }
        if (function.replace(body, "").isNotBlank()) return emptyList()
        return fns.map { m ->
            val b = m.groupValues[2].trim()
            val params = parameter.findAll(b).toList()
            WrittenCall(m.groupValues[1], if (params.isEmpty()) obj(b) ?: return emptyList() else buildJsonObject { params.forEach { put(it.groupValues[1].trim(), value(it.groupValues[2].trim())) } })
        }
    }

    private fun json(t: String): List<WrittenCall>? {
        if (!t.startsWith("{") && !t.startsWith("[")) return null
        val e = runCatching { Json.parseToJsonElement(t) }.getOrNull() ?: return null
        val items = if (e is JsonArray) e.toList() else listOf(e)
        return items.map { call(it) ?: return emptyList() }
    }

    private fun one(s: String): List<WrittenCall>? = runCatching { Json.parseToJsonElement(s) }.getOrNull()?.let { call(it) }?.let { listOf(it) }

    /** `{"name": ..., "arguments": ...}`, also inside `{"function": ...}`, with arguments as an object or as a string of one. */
    internal fun call(e: JsonElement): WrittenCall? {
        val o = (e as? JsonObject)?.let { it["function"] as? JsonObject ?: it } ?: return null
        val name = (o["name"] as? JsonPrimitive)?.contentOrNull?.takeIf { Regex(NAME).matches(it) } ?: return null
        val a = o["arguments"] ?: o["parameters"] ?: o["args"] ?: JsonObject(emptyMap())
        val args = when (a) { is JsonObject -> a; is JsonPrimitive -> obj(a.content) ?: return null; else -> return null }
        return WrittenCall(name, args)
    }

    /** One `name(...)` per line, with JSON or keyword arguments. */
    private fun lines(t: String): List<WrittenCall> = t.lines().filter { it.isNotBlank() }.map { l ->
        val m = bare.matchEntire(l) ?: return emptyList()
        val inside = m.groupValues[2].trim()
        WrittenCall(m.groupValues[1], if (inside.isEmpty()) JsonObject(emptyMap()) else obj(inside) ?: keywords(inside) ?: return emptyList())
    }

    private fun obj(s: String): JsonObject? = runCatching { Json.parseToJsonElement(s) as? JsonObject }.getOrNull()

    /** `query="a, b", since="2026-09-15", limit=10`. Null when it is not that. */
    private fun keywords(s: String): JsonObject? {
        val out = LinkedHashMap<String, JsonElement>()
        var i = 0
        fun skip() { while (i < s.length && (s[i].isWhitespace() || s[i] == ',')) i++ }
        skip()
        while (i < s.length) {
            val k = Regex("[A-Za-z_][A-Za-z0-9_]*").matchAt(s, i) ?: return null
            i = k.range.last + 1
            while (i < s.length && s[i].isWhitespace()) i++
            if (i >= s.length || (s[i] != '=' && s[i] != ':')) return null
            i++
            while (i < s.length && s[i].isWhitespace()) i++
            if (i >= s.length) return null
            val v: JsonElement
            if (s[i] == '"' || s[i] == '\'') {
                val q = s[i++]; val b = StringBuilder()
                while (i < s.length && s[i] != q) { if (s[i] == '\\' && i + 1 < s.length) i++; b.append(s[i++]) }
                if (i >= s.length) return null
                i++; v = JsonPrimitive(b.toString())
            } else {
                val start = i
                while (i < s.length && s[i] != ',') i++
                v = value(s.substring(start, i).trim())
            }
            out[k.value] = v
            skip()
        }
        return JsonObject(out)
    }

    private fun value(s: String): JsonElement = when {
        s.equals("true", true) -> JsonPrimitive(true)
        s.equals("false", true) -> JsonPrimitive(false)
        s.equals("none", true) || s == "null" -> JsonNull
        s.toLongOrNull() != null -> JsonPrimitive(s.toLong())
        s.toDoubleOrNull() != null -> JsonPrimitive(s.toDouble())
        else -> runCatching { Json.parseToJsonElement(s).takeIf { it is JsonObject || it is JsonArray } }.getOrNull() ?: JsonPrimitive(s)
    }

    /** The tool a written name is, when it is one by its name or label, apart from case and the signs between words. */
    fun exact(name: String, tools: List<ToolDef>): ToolDef? {
        fun key(s: String) = s.lowercase().replace(Regex("[^a-z0-9]"), "")
        return tools.firstOrNull { key(it.name) == key(name) || key(it.label) == key(name) }
    }

    fun question(tools: List<ToolDef>): JsonObject = Decide.choice(
        "The text is a call to a tool that a model wrote out. Which of these tools did it mean? Pick none when it meant none of them.",
        tools.associate { it.name to it.description.take(120) } + (NONE to "None of these tools"),
    )

    fun state(c: WrittenCall): JsonObject = buildJsonObject { put("call", "${c.name}(${c.args.toString().take(300)})") }

    /** The tool [c] means: by its name, else as the decision model reads it. Null when neither says. */
    suspend fun resolve(c: WrittenCall, tools: List<ToolDef>, ask: suspend (JsonObject, JsonObject) -> Scored?): ToolDef? {
        if (tools.isEmpty()) return null
        exact(c.name, tools)?.let { return it }
        val odds = (ask(buildJsonObject { put(Decide.ONE, question(tools)) }, state(c)) as? Scored.Of)?.odds() ?: return null
        val (best, p) = odds.maxByOrNull { it.value } ?: return null
        return if (best != NONE && p >= MEANS_AT) tools.firstOrNull { it.name == best } else null
    }

    /** The decision model of [s] asked about the calls of one answer. */
    suspend fun ask(s: Settings, model: String?, questions: JsonObject, state: JsonObject): Scored? =
        model?.let { Decide(s.of(ModelJob.Decisions), it).scores(questions, state, WAIT_MS, "interactive") }

    /** Told to a model that wrote calls as text, once in a turn. */
    fun nudge(tools: Boolean) = if (tools) "Your last answer was a tool call written as text, and nothing ran. Call the tool through the tool interface, with the name of a tool you have, or answer in words."
        else "Your last answer was a tool call written as text, and nothing ran: you have no tools in this chat. Answer in words, and say plainly what you could not do."

    /** Shown in place of an answer that was only a written call, a second time. */
    const val SHOWN = "The model wrote a tool call instead of an answer, and nothing ran. Try again, or pick another model in Settings."
}
