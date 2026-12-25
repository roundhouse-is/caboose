package app.caboose.agent

import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The `ui_show` tool: one component per call, validated here and drawn by the client. Pure Kotlin so every rule is
 * unit tested without a device. The wire contract is docs/architecture/generative-ui.md.
 *
 * The model sends data, never layout. Anything that does not check out becomes plain text; nothing here
 * ever executes, fetches or opens what the model wrote.
 */
object UiShow {
    const val NAME = "ui_show"
    const val LABEL = "ui.show"
    const val VERSION = 1
    const val MAX_ARGS = 6 * 1024
    const val MAX_CARDS = 3
    const val MAX_STORED = 12 * 1024
    val TYPES = listOf("departures", "table", "code", "chart", "card", "receipt")

    /**
     * Frozen text: it sits in the tool block at the head of the prompt, so it never changes between turns. A model with little room gets the
     * first 80 or 120 characters only, so those say when to call it. The schema shows what the fields of a chart look like.
     */
    const val DESCRIPTION = "Show a chart, table or card; the only way to visualize, plot or compare numbers. " +
        "Call it, do not write its JSON. Still answer in text. " +
        "chart: x has the names, y the numbers, kind range has two series, low and high. Other types: table (cols, rows), departures (rows to pick one from), card, code, receipt."

    val schema: JsonObject = buildJsonObject {
        put("type", "object")
        put("required", JsonArray(listOf(JsonPrimitive("type"))))
        put("properties", buildJsonObject {
            fun p(k: String, t: String, items: String? = null, enum: List<String>? = null) = put(k, buildJsonObject {
                put("type", t)
                if (items != null) put("items", buildJsonObject { put("type", items) })
                if (enum != null) put("enum", JsonArray(enum.map { JsonPrimitive(it) }))
            })
            p("type", "string", enum = TYPES)
            p("title", "string"); p("alt", "string"); p("rows", "array"); p("cols", "array", items = "string")
            p("text", "string"); p("lang", "string"); p("exit", "integer"); p("x", "array", items = "string")
            put("series", buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject { put("name", buildJsonObject { put("type", "string") }); put("y", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "number") }) }) })
                })
            })
            p("kind", "string", enum = ChartData.KINDS); p("unit", "string"); p("facts", "array"); p("actions", "array"); p("detail", "string")
            p("status", "string"); p("tool", "string"); p("link", "object"); p("multi", "boolean")
        })
    }

    /** For a small window: the fields of a chart, a table and a card, the kinds its short text names. A call with more is still read. */
    val lean: JsonObject = buildJsonObject {
        put("type", "object")
        put("required", JsonArray(listOf(JsonPrimitive("type"))))
        put("properties", buildJsonObject {
            put("type", buildJsonObject { put("type", "string") })
            put("title", buildJsonObject { put("type", "string") })
            put("x", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
            put("series", schema["properties"]!!.jsonObject["series"]!!)
            put("cols", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
            put("rows", buildJsonObject { put("type", "array") })
            put("text", buildJsonObject { put("type", "string") })
        })
    }

    // ---- model ---------------------------------------------------------------------------------

    /** Lamp beside a receipt or code card. [None] is hollow and reads REPORTED: the model said so, nothing confirmed it. */
    enum class Lamp { Green, Red, Amber, None }

    data class Link(val label: String, val url: String, val shown: String, val warn: Boolean)
    data class Pick(val label: String, val time: String, val meta: String, val value: String)
    data class Cell(val text: String, val num: Boolean)
    data class Series(val name: String, val y: List<Double?>)
    data class Action(val label: String, val value: String)

    sealed interface Card {
        val type: String
        val title: String
        val alt: String
        /** Rows or points that did not fit, shown as `+N more`. */
        val more: Int
    }
    data class Departures(override val title: String, override val alt: String, val rows: List<Pick>, val multi: Boolean, override val more: Int) : Card { override val type get() = "departures" }
    data class Table(override val title: String, override val alt: String, val cols: List<String>, val rows: List<List<Cell>>, val caption: String, override val more: Int) : Card { override val type get() = "table" }
    data class Code(override val title: String, override val alt: String, val text: String, val lang: String, val exit: Int?, val lamp: Lamp, val tool: String) : Card { override val type get() = "code"; override val more get() = 0 }
    data class Chart(override val title: String, override val alt: String, val kind: String, val x: List<String>, val series: List<Series>, val unit: String, override val more: Int, val ref: Double? = null) : Card { override val type get() = "chart" }
    data class Note(override val title: String, override val alt: String, val text: String, val facts: List<Pair<String, String>>, val actions: List<Action>, val link: Link?) : Card { override val type get() = "card"; override val more get() = 0 }
    data class Receipt(override val title: String, override val alt: String, val detail: String, val status: String, val tool: String, val link: Link?, val lamp: Lamp) : Card { override val type get() = "receipt"; override val more get() = 0 }

    sealed interface Checked {
        /** [issue] is a repair the model should hear about once, like a dropped link. The card still shows. */
        data class Valid(val card: Card, val issue: String? = null) : Checked
        data class Invalid(val path: String, val reason: String, val fallback: String) : Checked
        data class Unknown(val fallback: String) : Checked
    }

    /** Which tool calls of this turn finished, so a receipt can be believed. The ui_show call itself never counts. */
    class Trust(private val ok: Set<String>, private val failed: Set<String>) {
        fun ok(tool: String) = tool.isNotBlank() && norm(tool) in ok
        fun failed(tool: String) = tool.isNotBlank() && norm(tool) in failed
        companion object {
            val None = Trust(emptySet(), emptySet())
            fun of(steps: List<ToolStep>): Trust {
                val real = steps.filter { norm(it.name) != NAME }
                return Trust(real.filter { it.status == "done" }.map { norm(it.name) }.toSet(), real.filter { it.status == "failed" }.map { norm(it.name) }.toSet())
            }
            private fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
        }
    }

    // ---- reading the arguments -----------------------------------------------------------------

    sealed interface Args {
        data class Ok(val o: JsonObject) : Args
        data class Bad(val path: String, val reason: String) : Args
    }

    private fun repair(s: String): String = s.trim()
        .replace(Regex("^```[a-zA-Z]*\\s*"), "").replace(Regex("\\s*```$"), "")
        .replace('\u201C', '"').replace('\u201D', '"')
        .replace(Regex(",\\s*(?=,)"), "").replace(Regex(",\\s*([}\\]])"), "$1")

    /** The first object in [s], with the brackets that are missing at its end. Null when a word or a number is cut off, since then data is missing. */
    private fun whole(s: String): String? {
        val from = s.indexOf('{').takeIf { it >= 0 } ?: return null
        val open = ArrayDeque<Char>(); var quote = ' '; var i = from
        while (i < s.length) {
            val c = s[i]
            if (quote != ' ') { if (c == '\\') i++ else if (c == quote) quote = ' ' }
            else when (c) { '"' -> quote = c; '{' -> open += '}'; '[' -> open += ']'; '}', ']' -> { if (open.removeLastOrNull() != c) return null; if (open.isEmpty()) return s.substring(from, i + 1) } }
            i++
        }
        return s.substring(from).trimEnd().takeIf { quote == ' ' && it.last() in "]}" }?.let { it + open.reversed().joinToString("") }
    }

    private fun tryParse(s: String): JsonElement? = runCatching { Json.parseToJsonElement(s) }.getOrNull()

    /** Step 1: an object, or a string holding one, with a code fence, trailing commas and curly quotes forgiven. */
    fun parseArgs(raw: String): Args {
        if (raw.toByteArray().size > MAX_ARGS) return Args.Bad("", "too large")
        var s = raw
        repeat(2) {
            val el = tryParse(s.trim()) ?: repair(s).let { r -> tryParse(r) ?: whole(r)?.let(::tryParse) ?: tryParse(CardText.pythonAsJson(r)) as? JsonObject } ?: return Args.Bad("", "bad JSON")
            when {
                el is JsonObject -> return Args.Ok(el)
                el is JsonPrimitive && el.isString -> s = el.content
                else -> return Args.Bad("", "bad JSON")
            }
        }
        return Args.Bad("", "bad JSON")
    }

    // ---- normalising ---------------------------------------------------------------------------

    private val typeAlias = mapOf(
        "list" to "departures", "options" to "departures", "choices" to "departures", "picker" to "departures",
        "grid" to "table", "graph" to "chart", "plot" to "chart",
        "output" to "code", "result" to "code", "summary" to "card", "done" to "receipt",
    )

    private fun clean(s: String, multiline: Boolean = false): String {
        val sb = StringBuilder(s.length)
        for (ch in s) when {
            ch in '\u202A'..'\u202E' || ch in '\u2066'..'\u2069' || ch in '\u200B'..'\u200F' || ch == '\u2060' || ch == '\uFEFF' -> {}
            ch == '\r' -> {}
            ch == '\n' || ch == '\t' -> sb.append(if (multiline) ch else ' ')
            Character.isISOControl(ch) -> {}
            else -> sb.append(ch)
        }
        return if (multiline) sb.toString().trim() else sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    /** A string over its limit is cut and ends with `...`. */
    fun cut(s: String, max: Int): String {
        if (s.length <= max) return s
        var t = s.take(max - 3)
        if (t.isNotEmpty() && Character.isHighSurrogate(t.last())) t = t.dropLast(1)
        return "$t..."
    }

    private fun first(o: JsonObject, vararg keys: String): JsonElement? = keys.firstNotNullOfOrNull { k -> o[k]?.takeIf { it !is JsonNull } }

    private fun str(e: JsonElement?, max: Int, multiline: Boolean = false): String? {
        val p = e as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        return cut(clean(p.content, multiline), max)
    }

    private fun numText(d: Double) = if (d == Math.floor(d) && Math.abs(d) < 1e15) d.toLong().toString() else d.toString()

    private fun num(e: JsonElement?): Double? {
        val p = e as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        val d = if (!p.isString) p.doubleOrNull else ChartNumbers.one(p.content)
        return d?.takeIf { it.isFinite() }
    }

    private fun bool(e: JsonElement?): Boolean? = (e as? JsonPrimitive)?.let { p -> p.booleanOrNull ?: when (p.content.trim().lowercase()) { "true" -> true; "false" -> false; else -> null } }

    private fun arr(e: JsonElement?): JsonArray? = e as? JsonArray

    private fun link(e: JsonElement?): Pair<Link?, String?> {
        val o = e as? JsonObject ?: return null to null
        val url = (o["url"] as? JsonPrimitive)?.content?.let { clean(it) }.orEmpty()
        val u = url.takeIf { it.length <= 300 }?.toHttpUrlOrNull() ?: return null to "link.url: scheme"
        val label = str(o["label"], 40).orEmpty().ifBlank { u.host }
        val shown = cut(u.host + u.encodedPath.trimEnd('/'), 80)
        return Link(label, u.toString(), shown, warn = u.username.isNotEmpty() || u.password.isNotEmpty() || u.host.split('.').any { it.startsWith("xn--") }) to null
    }

    private fun altOf(o: JsonObject): String = str(o["alt"], 400).orEmpty().takeIf { it.length <= 200 && it.none { c -> c in "[]*`<>" } }.orEmpty()

    private fun fb(title: String, vararg parts: String) = (listOf(title) + parts).filter { it.isNotBlank() }.joinToString("\n")

    /** `{"chart": {...}}` or `{"name": "ui_show", "arguments": {...}}`: the card with one more frame around it. */
    private fun unframed(o: JsonObject): JsonObject {
        if (FRAMED.any { it in o }) return o
        val (k, inner) = FRAMES.firstNotNullOfOrNull { k -> (o[k] as? JsonObject)?.let { k to it } } ?: return o
        return JsonObject((if (k in CHARTS) mapOf("type" to JsonPrimitive("chart")) else emptyMap()) + (o - k) + inner)
    }
    private val CHARTS = listOf("chart", "graph", "plot")
    private val FRAMES = listOf("arguments", "parameters", "args", "input", "props", "spec", "card") + CHARTS
    private val FRAMED = listOf("x", "y", "series", "labels", "rows", "cols", "values", "data", "text", "facts")
    private val CHART_WORD = Regex("[\\s_-]*(chart|graph|plot|diagram)$")

    /** Steps 2 to 8. [lamp] decides the receipt and code lamps, so a load from storage can reuse what the client decided. */
    internal fun build(raw: JsonObject, lamp: (kind: String, status: String, exit: Int?, tool: String) -> Lamp): Checked {
        val o = unframed(raw)
        var type = str(o["type"], 40)?.lowercase().orEmpty().ifEmpty { typeOf(o) }
        val kindHint = ChartData.kindOf(type) ?: ChartData.kindOf(type.replace(CHART_WORD, ""))
        type = if (kindHint != null) "chart" else typeAlias[type] ?: type
        if (type !in TYPES) typeOf(o).takeIf { it == "chart" }?.let { type = it }
        val title = str(o["title"], 60).orEmpty()
        val alt = altOf(o)
        return when (type) {
            "departures" -> departures(o, title, alt)
            "table" -> table(o, title, alt)
            "code" -> code(o, title, alt, lamp)
            "chart" -> chart(o, title, alt, kindHint)
            "card" -> card(o, title, alt)
            "receipt" -> receipt(o, title, alt, lamp)
            "" -> Checked.Invalid("type", "required", fb(title, str(first(o, "text", "body", "content", "message"), 600, true).orEmpty()))
            else -> Checked.Unknown(fb(title, str(first(o, "text", "body", "content", "message"), 600, true).orEmpty()))
        }
    }

    /** Models leave the type out where the other fields say it all. */
    private fun typeOf(o: JsonObject): String = when {
        ChartData.kindOf(str(o["kind"], 16)) != null || ((o["x"] is JsonArray || o["labels"] is JsonArray) && listOf("y", "series", "values", "data", "datasets").any { it in o }) -> "chart"
        first(o, "cols", "columns", "headers") is JsonArray && first(o, "rows", "items", "data") is JsonArray -> "table"
        str(o["kind"], 16)?.lowercase() in TYPES -> str(o["kind"], 16)!!.lowercase()
        else -> ""
    }

    /** All that a row says, in the order it came, whatever its fields are called. */
    private fun said(e: JsonElement): List<String> = when (e) {
        is JsonObject -> e.values.flatMap(::said)
        is JsonArray -> e.flatMap(::said)
        is JsonPrimitive -> listOfNotNull(str(e, 60)?.takeIf { it.isNotBlank() })
    }.distinct()

    private fun departures(o: JsonObject, title: String, alt: String): Checked {
        val raw = arr(first(o, "rows", "items", "options", "choices")) ?: return Checked.Invalid("rows", "need 2 or more", "")
        val kept = raw.take(12).mapNotNull { e ->
            val label = str((e as? JsonObject)?.get("label"), 60)?.takeIf { it.isNotBlank() }
            when {
                e is JsonObject && label != null -> {
                    val meta = str(first(e, "meta", "subtitle", "sub"), 60) ?: cut(said(JsonObject(e - listOf("label", "time", "value"))).joinToString(", "), 60)
                    Pick(label, str(e["time"], 12).orEmpty(), meta, str(e["value"], 80)?.takeIf { it.isNotBlank() } ?: label)
                }
                // Two rows may begin alike, so what is picked is all of it.
                else -> said(e).takeIf { it.isNotEmpty() }?.let { Pick(it[0], "", cut(it.drop(1).joinToString(", "), 60), cut(it.joinToString(", "), 80)) }
            }
        }
        val more = (raw.size - 12).coerceAtLeast(0)
        val fallback = if (kept.isEmpty()) "" else "Options:\n" + kept.joinToString("\n") { listOf(it.time, it.label).filter { s -> s.isNotBlank() }.joinToString(" ") + if (it.meta.isNotBlank()) " (${it.meta})" else "" }
        if (kept.size < 2) return Checked.Invalid("rows", "need 2 or more", fallback)
        return Checked.Valid(Departures(title, alt, kept, bool(o["multi"]) ?: false, more))
    }

    private fun table(o: JsonObject, title: String, alt: String): Checked {
        val cols = arr(first(o, "cols", "columns", "headers"))?.take(6)?.mapNotNull { str(it, 24)?.takeIf { s -> s.isNotBlank() } }.orEmpty()
        val raw = arr(first(o, "rows", "items", "values", "data")).orEmpty()
        if (cols.isEmpty()) return Checked.Invalid("cols", "need 1 to 6", "")
        val perTable = (120 / cols.size).coerceAtMost(30)
        val rows = raw.take(perTable).mapNotNull { r ->
            val cells = arr(r) ?: return@mapNotNull null
            List(cols.size) { i ->
                val c = cells.getOrNull(i) as? JsonPrimitive
                when {
                    c == null || c is JsonNull -> Cell("", false)
                    c.isString -> Cell(str(c, 60).orEmpty(), false)
                    c.booleanOrNull != null -> Cell(c.content, false)
                    else -> c.doubleOrNull?.takeIf { it.isFinite() }?.let { Cell(numText(it), true) } ?: Cell("", false)
                }
            }
        }
        val caption = str(first(o, "text", "body", "content", "message"), 120).orEmpty()
        val fallback = if (rows.isEmpty()) "" else "```\n" + cols.joinToString(" | ") + "\n" + rows.joinToString("\n") { r -> r.joinToString(" | ") { it.text } } + "\n```"
        if (rows.isEmpty()) return Checked.Invalid("rows", "need 1 or more", fallback)
        return Checked.Valid(Table(title, alt, cols, rows, caption, (raw.size - rows.size).coerceAtLeast(0)))
    }

    private fun code(o: JsonObject, title: String, alt: String, lamp: (String, String, Int?, String) -> Lamp): Checked {
        val text = str(first(o, "text", "body", "content", "message"), 8000, true).orEmpty()
        if (text.isBlank()) return Checked.Invalid("text", "required", "")
        val exit = (o["exit"] as? JsonPrimitive)?.let { p -> num(p)?.takeIf { it == Math.floor(it) }?.toInt() }
        val tool = str(o["tool"], 48).orEmpty()
        return Checked.Valid(Code(title, alt, text, str(o["lang"], 16).orEmpty(), exit, lamp("code", "", exit, tool), tool))
    }

    private fun chart(o: JsonObject, title: String, alt: String, hint: String?): Checked {
        val asked = ChartData.kindOf(str(first(o, "kind", "chart_type", "chartType"), 16)) ?: hint
        val raw = ChartData.read(o, asked) { t, max -> cut(clean(t), max) } ?: return Checked.Invalid("x and series", "need 2 or more names in x and a number for each in y", "")
        val kind = ChartData.kind(asked, raw.x, raw.series, raw.numericX, raw.range)
        return Checked.Valid(Chart(title, alt, kind, raw.x, raw.series, str(o["unit"], ChartData.MAX_UNIT).orEmpty().ifEmpty { clean(raw.unit).takeIf { it.length <= ChartData.MAX_UNIT }.orEmpty() }, raw.more))
    }

    private fun card(o: JsonObject, title: String, alt: String): Checked {
        if (title.isBlank()) return Checked.Invalid("title", "required", "")
        // A fact in one string has its name before the colon. One without is a line of the text.
        val lines = arr(o["facts"])?.filter { it is JsonPrimitive && ": " !in it.content }.orEmpty().mapNotNull { str(it, 120) }
        val text = cut((listOfNotNull(str(first(o, "text", "body", "content", "message"), 600, true)) + lines).filter { it.isNotBlank() }.joinToString("\n"), 600)
        val facts = arr(o["facts"])?.take(8)?.mapNotNull { f ->
            val k: String?; val v: String?
            if (f is JsonArray) { k = str(f.getOrNull(0), 24); v = str(f.getOrNull(1), 60) }
            else if (f is JsonPrimitive) { k = cut(clean(f.content.substringBefore(": ", "")), 24); v = cut(clean(f.content.substringAfter(": ")), 60) }
            else { val fo = f as? JsonObject; k = str(fo?.let { first(it, "key", "label") }, 24); v = str(fo?.get("value"), 60) }
            if (k.isNullOrBlank() || v == null) null else k to v
        }.orEmpty()
        val actions = arr(o["actions"])?.take(3)?.mapNotNull { a ->
            when (a) {
                is JsonObject -> str(a["label"], 24)?.takeIf { it.isNotBlank() }?.let { l -> Action(l, str(a["value"], 80)?.takeIf { it.isNotBlank() } ?: l) }
                is JsonPrimitive -> str(a, 24)?.takeIf { it.isNotBlank() }?.let { Action(it, it) }
                else -> null
            }
        }.orEmpty()
        val (lk, issue) = link(o["link"])
        return Checked.Valid(Note(title, alt, text, facts, actions, lk), issue)
    }

    private fun receipt(o: JsonObject, title: String, alt: String, lamp: (String, String, Int?, String) -> Lamp): Checked {
        if (title.isBlank()) return Checked.Invalid("title", "required", "")
        val status = when (str(o["status"], 12)?.lowercase()) { "fail", "failed", "error" -> "fail"; "pending", "running" -> "pending"; else -> "ok" }
        val tool = str(o["tool"], 48).orEmpty()
        val (lk, issue) = link(o["link"])
        val detail = str(o["detail"], 120) ?: cut(arr(o["rows"]).orEmpty().joinToString(", ") { said(it).joinToString(" ") }, 120)
        return Checked.Valid(Receipt(title, alt, detail, status, tool, lk, lamp("receipt", status, null, tool)), issue)
    }

    /** Runs the whole reader on arguments from the model. Lamps come from [trust], never from the model's words. */
    fun check(o: JsonObject, trust: Trust): Checked = build(o) { kind, status, exit, tool ->
        when (kind) {
            "receipt" -> when {
                status == "pending" -> Lamp.Amber
                status == "ok" && trust.ok(tool) -> Lamp.Green
                status == "fail" && trust.failed(tool) -> Lamp.Red
                else -> Lamp.None
            }
            else -> if (exit != null && norm(tool) == "code_run" && trust.ok(tool)) (if (exit == 0) Lamp.Green else Lamp.Red) else Lamp.None
        }
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')

    // ---- storage -------------------------------------------------------------------------------

    private fun JsonObjectBuilder.optional(k: String, v: String) { if (v.isNotEmpty()) put(k, v) }

    private fun linkJson(l: Link?) = l?.let { buildJsonObject { put("label", it.label); put("url", it.url) } }

    /** The normalised card as stored: `{"v":1, ...}`. Reading it back goes through [load], the same code. */
    fun toJson(c: Card): JsonObject = buildJsonObject {
        put("v", VERSION); put("type", c.type); optional("title", c.title); optional("alt", c.alt)
        when (c) {
            is Departures -> { put("rows", JsonArray(c.rows.map { r -> buildJsonObject { put("label", r.label); optional("time", r.time); optional("meta", r.meta); put("value", r.value) } })); if (c.multi) put("multi", true); if (c.more > 0) put("more", c.more) }
            is Table -> {
                put("cols", JsonArray(c.cols.map { JsonPrimitive(it) }))
                put("rows", JsonArray(c.rows.map { r -> JsonArray(r.map { if (it.num) JsonPrimitive(it.text.toDouble()) else JsonPrimitive(it.text) }) }))
                optional("text", c.caption); if (c.more > 0) put("more", c.more)
            }
            is Code -> { put("text", c.text); optional("lang", c.lang); c.exit?.let { put("exit", it) }; optional("tool", c.tool); put("lamp", c.lamp.name) }
            is Chart -> {
                put("kind", c.kind); if (c.more > 0) put("more", c.more); put("x", JsonArray(c.x.map { JsonPrimitive(it) })); optional("unit", c.unit)
                put("series", JsonArray(c.series.map { s -> buildJsonObject { optional("name", s.name); put("y", JsonArray(s.y.map { d -> if (d == null) JsonNull else JsonPrimitive(d) })) } }))
            }
            is Note -> {
                optional("text", c.text)
                if (c.facts.isNotEmpty()) put("facts", JsonArray(c.facts.map { JsonArray(listOf(JsonPrimitive(it.first), JsonPrimitive(it.second))) }))
                if (c.actions.isNotEmpty()) put("actions", JsonArray(c.actions.map { a -> buildJsonObject { put("label", a.label); put("value", a.value) } }))
                linkJson(c.link)?.let { put("link", it) }
            }
            is Receipt -> { optional("detail", c.detail); put("status", c.status); optional("tool", c.tool); linkJson(c.link)?.let { put("link", it) }; put("lamp", c.lamp.name) }
        }
    }

    sealed interface Loaded {
        data class Shown(val card: Card) : Loaded
        /** Rendered as ordinary text with the muted line "Shown as text." */
        data class AsText(val text: String) : Loaded
    }

    /** Validates stored content again. A bad, future or unknown card is text, never a blank or a crash. */
    fun load(content: String): Loaded {
        val o = (tryParse(content) as? JsonObject) ?: return Loaded.AsText("")
        if (o["type"]?.jsonPrimitive?.contentOrNull == "text") return Loaded.AsText(o["text"]?.jsonPrimitive?.contentOrNull.orEmpty())
        if ((o["v"] as? JsonPrimitive)?.intOrNull != VERSION) return Loaded.AsText(fb(str(o["title"], 60).orEmpty(), str(first(o, "text", "body"), 600, true).orEmpty()))
        val stored = runCatching { Lamp.valueOf(o["lamp"]?.jsonPrimitive?.content.orEmpty()) }.getOrDefault(Lamp.None)
        val c = build(o) { _, _, _, _ -> stored }
        return when (c) {
            is Checked.Valid -> Loaded.Shown(c.card.withMore((o["more"] as? JsonPrimitive)?.intOrNull ?: 0))
            is Checked.Invalid -> Loaded.AsText(c.fallback)
            is Checked.Unknown -> Loaded.AsText(c.fallback)
        }
    }

    private fun Card.withMore(n: Int): Card = when {
        n <= 0 -> this
        this is Departures -> copy(more = n)
        this is Table -> copy(more = n)
        this is Chart -> copy(more = n)
        else -> this
    }

    fun textCard(text: String): String = buildJsonObject { put("v", VERSION); put("type", "text"); put("text", text) }.toString()

    // ---- text forms ----------------------------------------------------------------------------

    /** Built by the client from the validated card, never from the model's raw string. */
    fun fallback(c: Card): String = when (c) {
        is Departures -> "Options:\n" + c.rows.joinToString("\n") { listOf(it.time, it.label).filter { s -> s.isNotBlank() }.joinToString(" ") + if (it.meta.isNotBlank()) " (${it.meta})" else "" }
        is Table -> "```\n" + c.cols.joinToString(" | ") + "\n" + c.rows.joinToString("\n") { r -> r.joinToString(" | ") { it.text } } + "\n```"
        is Code -> "```\n${c.text}\n```"
        is Chart -> c.title.ifBlank { "Chart" } + ": " + c.series[0].name.ifBlank { "values" } + ", " + c.x.indices.take(12).joinToString(", ") { i -> c.x[i] + " " + (c.series[0].y[i]?.let(::numText) ?: "-") }
        is Note -> fb(c.title, c.text, *c.facts.map { "${it.first}: ${it.second}" }.toTypedArray())
        is Receipt -> (if (c.status == "fail") "Failed: " else "Done: ") + c.title + "." + if (c.detail.isNotBlank()) " ${c.detail}" else ""
    }

    private val CHART_SAID = mapOf("line" to "line chart", "pie" to "chart of shares", "point" to "point chart", "range" to "chart of ranges")

    /** One spoken summary per card, used as the content description. A plain model-written `alt` replaces it. */
    fun summary(c: Card, picked: List<Int> = emptyList()): String {
        if (c.alt.isNotBlank()) return c.alt
        return when (c) {
            is Departures -> (c.title.ifBlank { "Options" }) + ". ${c.rows.size} options." + if (picked.isNotEmpty()) " ${c.rows.getOrNull(picked[0])?.label.orEmpty()} picked." else " ${c.rows[0].label}${if (c.rows[0].time.isNotBlank()) ", " + c.rows[0].time else ""}."
            is Table -> (c.title.ifBlank { "Table" }) + ". Table, ${c.rows.size} rows, ${c.cols.size} columns: ${c.cols.joinToString(", ")}."
            is Code -> (c.title.ifBlank { "Code" }) + ". ${c.text.lines().size} lines." + (c.exit?.let { " Exit $it." } ?: "")
            is Chart -> {
                val pts = c.series.flatMap { s -> s.y.mapIndexedNotNull { i, v -> v?.let { c.x[i] to it } } }
                val hi = pts.maxByOrNull { it.second }; val lo = pts.minByOrNull { it.second }
                (c.title.ifBlank { "Chart" }) + ". ${CHART_SAID[c.kind] ?: "bar chart"}, ${c.series.size} series, ${c.x.size * c.series.size} points." + if (hi != null && lo != null) " Highest ${hi.first} ${numText(hi.second)}, lowest ${lo.first} ${numText(lo.second)}." else ""
            }
            is Note -> buildString {
                append(c.title).append('.')
                if (c.text.isNotBlank()) append(' ').append(c.text)
                if (c.facts.isNotEmpty()) append(' ').append(c.facts.joinToString(". ") { "${it.first} ${it.second}" }).append('.')
                if (c.actions.isNotEmpty()) append(" ${c.actions.size} actions.")
            }
            is Receipt -> (when (c.lamp) { Lamp.Green -> "Done"; Lamp.Red -> "Failed"; Lamp.Amber -> "Pending"; Lamp.None -> "Reported" }) + ": ${c.title}." + if (c.detail.isNotBlank()) " ${c.detail}" else ""
        }
    }

    // ---- return path ---------------------------------------------------------------------------

    /** The user message a pick sends: built here, at most 300 characters. Null when nothing valid was picked. */
    fun pickText(c: Card, picks: List<Int>): String? {
        val text = when (c) {
            is Departures -> picks.distinct().sorted().mapNotNull { c.rows.getOrNull(it)?.value }.takeIf { it.isNotEmpty() && (c.multi || it.size == 1) }?.let { "Picked: " + it.joinToString("; ") }
            is Note -> picks.singleOrNull()?.let { c.actions.getOrNull(it) }?.let { "Chose: ${it.value}" }
            else -> null
        } ?: return null
        return cut(text, 300)
    }

    /** `ui:<card message id>:<picked indexes>` rides on the user message so the lock survives a restart. */
    fun refOf(cardId: Long, picks: List<Int>) = "ui:$cardId:${picks.joinToString(",")}"
    fun picksOf(ref: String?): Pair<Long, List<Int>>? {
        if (ref == null || !ref.startsWith("ui:")) return null
        val p = ref.split(':')
        val id = p.getOrNull(1)?.toLongOrNull() ?: return null
        return id to p.getOrNull(2).orEmpty().split(',').mapNotNull { it.toIntOrNull() }
    }

    // ---- one assistant reply -------------------------------------------------------------------

    /** What came out of one `ui_show` call: the tool result, a card to store, or text to show instead. */
    data class Out(val result: String, val stored: String? = null, val fallback: String? = null)

    /** The model must not say that there is a card. */
    const val AS_TEXT = "not shown as a card, only its title and text."

    /** The shortest chart there is, for a model whose own one could not be read. */
    const val EXAMPLE = """{"type":"chart","x":["Jan","Feb"],"series":[{"name":"Weight","y":[82.4,81.9]}],"unit":"kg"}"""
    private val CHART_LIKE = Regex("\\b(chart|series|labels|datasets)\\b")

    /** Counts the calls of one assistant reply: three cards at most, one retry on a bad card, then text. */
    class Turn {
        private var calls = 0
        var failures = 0; private set
        private var warned = false
        /** The addresses that real sources gave in this chat. A card shows no button for another one. */
        var found = FoundLinks.Known(emptyList())
        private val drawn = HashSet<Pair<List<String>, List<Series>>>()
        /** Whether a chart was drawn in this reply, and whether one was sent that could not be. */
        val charts get() = drawn.isNotEmpty()
        var failedChart = false; private set
        /** The last table that was shown, whose numbers a chart could have. */
        var table: Table? = null; private set

        private fun fail(path: String, reason: String, fallback: String): Out {
            failures++
            if (failures == 1 && failedChart) return Out("error: ${if (path.isBlank()) reason else "$path: $reason"}. Send ui_show again, like $EXAMPLE")
            if (failures == 1) return Out("error: ${if (path.isBlank()) reason else "$path: $reason"}. Send ui_show again or answer in text.".take(160))
            return Out("error: not shown. Answer in text.", fallback = fallback.ifBlank { null })
        }

        private fun sourced(c: Checked): Checked {
            val card = (c as? Checked.Valid)?.card
            val link = when (card) { is Note -> card.link; is Receipt -> card.link; else -> null }
            if (link == null || found.pick(link.url) != null) return c
            return Checked.Valid(if (card is Note) card.copy(link = null) else (card as Receipt).copy(link = null), NO_SOURCE)
        }

        fun handle(raw: String, steps: List<ToolStep>): Out {
            val read = parseArgs(raw)
            val c = (read as? Args.Ok)?.let { check(it.o, Trust.of(steps)) }?.let(::sourced)
            val chart = (c as? Checked.Valid)?.card as? Chart
            // The app may have drawn it already, from what a script printed.
            if (chart != null && chart.x to chart.series in drawn) return Out("shown")
            if (++calls > MAX_CARDS) return Out("error: limit $MAX_CARDS cards per reply.")
            return when (c) {
                null -> (read as Args.Bad).let { if (CHART_LIKE.containsMatchIn(raw)) failedChart = true; fail(it.path, it.reason, "") }
                is Checked.Invalid -> { if (c.path == "x and series") failedChart = true; fail(c.path, c.reason, c.fallback) }
                is Checked.Unknown -> Out(AS_TEXT, fallback = c.fallback.ifBlank { null })
                is Checked.Valid -> {
                    val json = toJson(c.card).toString()
                    if (json.toByteArray().size > MAX_STORED) return fail("", "too large", fallback(c.card))
                    (c.card as? Table)?.let { table = it }
                    if (chart != null) drawn += chart.x to chart.series
                    val note = if (c.issue != null && !warned) { warned = true; "error: ${c.issue}. Card shown without the link." } else "shown"
                    Out(note, stored = json)
                }
            }
        }
    }

    private const val NO_SOURCE = "link.url: no search, page or message of this chat gave this address"

    /** The tool definition. The turn loop answers the call itself; [run] is never reached. */
    val def = ToolDef(NAME, LABEL, DESCRIPTION, schema, "read", "auto", "Built in", lean = lean) { _, _ -> "shown" }
}
