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

    /** Frozen text: it sits in the tool block at the head of the prompt, so it never changes between turns. */
    const val DESCRIPTION = "Show one card in the chat. Use only when it beats plain text, and still answer in text. " +
        "type: departures (pick one), table, code, chart, card, receipt. Short fields only."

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
            p("text", "string"); p("lang", "string"); p("exit", "integer"); p("x", "array"); p("series", "array")
            p("kind", "string"); p("unit", "string"); p("facts", "array"); p("actions", "array"); p("detail", "string")
            p("status", "string"); p("tool", "string"); p("link", "object"); p("multi", "boolean")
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
    data class Chart(override val title: String, override val alt: String, val kind: String, val x: List<String>, val series: List<Series>, val unit: String, override val more: Int) : Card { override val type get() = "chart" }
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
        .replace(Regex(",\\s*([}\\]])"), "$1")

    private fun tryParse(s: String): JsonElement? = runCatching { Json.parseToJsonElement(s) }.getOrNull()

    /** Step 1: an object, or a string holding one, with a code fence, trailing commas and curly quotes forgiven. */
    fun parseArgs(raw: String): Args {
        if (raw.toByteArray().size > MAX_ARGS) return Args.Bad("", "too large")
        var s = raw
        repeat(2) {
            val el = tryParse(s.trim()) ?: tryParse(repair(s)) ?: return Args.Bad("", "bad JSON")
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
        "grid" to "table", "bar" to "chart", "line" to "chart", "graph" to "chart",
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
        val d = if (!p.isString) p.doubleOrNull else p.content.replace(",", "").replace("%", "").trim().toDoubleOrNull()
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

    /** Steps 2 to 8. [lamp] decides the receipt and code lamps, so a load from storage can reuse what the client decided. */
    internal fun build(o: JsonObject, lamp: (kind: String, status: String, exit: Int?, tool: String) -> Lamp): Checked {
        var type = str(o["type"], 40)?.lowercase().orEmpty()
        val kindHint = if (type == "bar" || type == "line") type else null
        type = typeAlias[type] ?: type
        val title = str(o["title"], 60).orEmpty()
        val alt = altOf(o)
        return when (type) {
            "departures" -> departures(o, title, alt)
            "table" -> table(o, title, alt)
            "code" -> code(o, title, alt, lamp)
            "chart" -> chart(o, title, alt, kindHint)
            "card" -> card(o, title, alt)
            "receipt" -> receipt(o, title, alt, lamp)
            else -> Checked.Unknown(fb(title, str(first(o, "text", "body", "content", "message"), 600, true).orEmpty()))
        }
    }

    private fun departures(o: JsonObject, title: String, alt: String): Checked {
        val raw = arr(first(o, "rows", "items", "options", "choices")) ?: return Checked.Invalid("rows", "need 2 or more", "")
        val kept = raw.take(12).mapNotNull { e ->
            when (e) {
                is JsonObject -> {
                    val label = str(e["label"], 60)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    Pick(label, str(e["time"], 12).orEmpty(), str(first(e, "meta", "subtitle", "sub"), 60).orEmpty(), str(e["value"], 80)?.takeIf { it.isNotBlank() } ?: label)
                }
                is JsonPrimitive -> str(e, 60)?.takeIf { it.isNotBlank() }?.let { Pick(it, "", "", it) }
                else -> null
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
        val kind = (str(o["kind"], 8)?.lowercase() ?: hint).let { if (it == "line") "line" else "bar" }
        val xRaw = arr(o["x"]).orEmpty()
        val x = xRaw.take(24).mapNotNull { e ->
            val p = e as? JsonPrimitive ?: return@mapNotNull null
            if (p is JsonNull) null else if (!p.isString) cut(clean(p.doubleOrNull?.let(::numText) ?: p.content), 24) else str(p, 24)
        }
        if (x.size < 2) return Checked.Invalid("x", "need 2 to 24", "")
        val seriesRaw = arr(o["series"])
        val series = if (seriesRaw != null) seriesRaw.take(3).mapNotNull { s ->
            val ys = if (s is JsonArray) s else (s as? JsonObject)?.get("y") as? JsonArray ?: return@mapNotNull null
            Series(str((s as? JsonObject)?.get("name"), 24).orEmpty(), List(x.size) { i -> num(ys.getOrNull(i)) })
        } else arr(first(o, "rows", "values", "data"))?.let { ys -> listOf(Series("", List(x.size) { i -> num(ys.getOrNull(i)) })) }.orEmpty()
        if (series.isEmpty()) return Checked.Invalid("series", "need 1 to 3", "")
        return Checked.Valid(Chart(title, alt, kind, x, series, str(o["unit"], 8).orEmpty(), (xRaw.size - 24).coerceAtLeast(0)))
    }

    private fun card(o: JsonObject, title: String, alt: String): Checked {
        if (title.isBlank()) return Checked.Invalid("title", "required", "")
        val text = str(first(o, "text", "body", "content", "message"), 600, true).orEmpty()
        val facts = arr(o["facts"])?.take(8)?.mapNotNull { f ->
            val k: String?; val v: String?
            if (f is JsonArray) { k = str(f.getOrNull(0), 24); v = str(f.getOrNull(1), 60) }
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
        return Checked.Valid(Receipt(title, alt, str(o["detail"], 120).orEmpty(), status, tool, lk, lamp("receipt", status, null, tool)), issue)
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
                put("kind", c.kind); put("x", JsonArray(c.x.map { JsonPrimitive(it) })); optional("unit", c.unit)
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
                (c.title.ifBlank { "Chart" }) + ". ${c.kind} chart, ${c.series.size} series, ${c.x.size * c.series.size} points." + if (hi != null && lo != null) " Highest ${hi.first} ${numText(hi.second)}, lowest ${lo.first} ${numText(lo.second)}." else ""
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

    /** Counts the calls of one assistant reply: three cards at most, one retry on a bad card, then text. */
    class Turn {
        private var calls = 0
        private var failures = 0
        private var warned = false

        private fun fail(path: String, reason: String, fallback: String): Out {
            failures++
            if (failures == 1) return Out("error: ${if (path.isBlank()) reason else "$path: $reason"}. Send ui.show again or answer in text.".take(160))
            return Out("error: not shown. Answer in text.", fallback = fallback.ifBlank { null })
        }

        fun handle(raw: String, steps: List<ToolStep>): Out {
            if (++calls > MAX_CARDS) return Out("error: limit $MAX_CARDS cards per reply.")
            val o = when (val a = parseArgs(raw)) { is Args.Ok -> a.o; is Args.Bad -> return fail(a.path, a.reason, "") }
            return when (val c = check(o, Trust.of(steps))) {
                is Checked.Invalid -> fail(c.path, c.reason, c.fallback)
                is Checked.Unknown -> Out("shown", fallback = c.fallback.ifBlank { null })
                is Checked.Valid -> {
                    val json = toJson(c.card).toString()
                    if (json.toByteArray().size > MAX_STORED) return fail("", "too large", fallback(c.card))
                    val note = if (c.issue != null && !warned) { warned = true; "error: ${c.issue}. Card shown without the link." } else "shown"
                    Out(note, stored = json)
                }
            }
        }
    }

    /** The tool definition. The turn loop answers the call itself; [run] is never reached. */
    val def = ToolDef(NAME, LABEL, DESCRIPTION, schema, "read", "auto", "Built in") { _, _ -> "shown" }
}
