package app.caboose.agent

import kotlinx.serialization.json.*

/**
 * The way a chat model gets a tool its chat does not carry. The names of all the others stand in the description, and asking for
 * one adds it from the next round on. Its text depends only on what the phone offers and the size of the window, not on what
 * was added already, so it is the same bytes for the whole chat.
 */
object MoreTools {
    const val NAME = "more_tools"
    const val LABEL = "tools.more"
    /** A group with more tools than this is added by name, not as a whole. */
    const val WHOLE_GROUP = 8

    private fun groups(rest: List<ToolDef>) = rest.groupBy { it.group }

    /** Null when the chat has everything from the start, or the window has no room to add a tool. See [ToolShape]. */
    fun spec(all: List<ToolDef>, b: Budget): JsonObject? = ToolShape.of(all, b).spec

    /** The tool for [rest]: with their names where they fit in its text, else with their groups and how many each has. */
    fun render(rest: List<ToolDef>, b: Budget, named: Boolean): JsonObject {
        val max = if (b.tier == Tier.Minimal) 900 else 2_000
        var used = 0
        // A long list is shortened to its group: asking for the group then tells the names.
        val list = groups(rest).map { (g, l) ->
            val names = "$g: " + l.joinToString(", ") { it.name }
            if (named && used + names.length <= max) names.also { used += it.length } else if (named) "$g: ${l.size} tools, ask for \"$g\"" else "$g (${l.size})"
        }
        val what = if (named) "These can be added: ${list.joinToString("; ")}." else "Ask for a group to see its tools: ${list.joinToString(", ")}."
        return buildJsonObject {
            put("type", "function")
            put("function", buildJsonObject {
                put("name", NAME)
                put("description", "Get tools you do not have yet. Call it before you tell the user that something cannot be done. $what")
                put("parameters", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject { put("names", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }); if (b.tier != Tier.Minimal) put("description", "Names from the list") }) })
                    put("required", JsonArray(listOf(JsonPrimitive("names"))))
                })
            })
        }
    }

    /** The line of a group's answer that names one tool. */
    fun line(t: ToolDef) = "${t.name}: ${ToolShort.of(t.name) ?: ToolShort.cut(t.description, 80)}"

    /**
     * The answer to a question for a group, in pages of at most [max] characters, so that the cap on a result never cuts the list in
     * the middle. Each page but the last says how to ask for the next one.
     */
    fun pages(group: String, lines: List<String>, max: Int): List<String> {
        val head = "$group has these, ask for the ones you need by name:"
        val room = max - head.length - "\nPage 999 of 999. For more, ask for \"$group page 999\".".length
        val out = mutableListOf<MutableList<String>>()
        var used = 0
        for (l in lines) {
            if (out.isEmpty() || out.last().isNotEmpty() && used + 1 + l.length > room) { out += mutableListOf<String>(); used = 0 }
            out.last() += l; used += 1 + l.length
        }
        return out.mapIndexed { i, p ->
            head + "\n" + p.joinToString("\n") + if (out.size == 1) "" else "\nPage ${i + 1} of ${out.size}." + if (i + 1 < out.size) " For more, ask for \"$group page ${i + 2}\"." else ""
        }
    }

    /** "Tracker page 2" as the group and the page; anything else is page 1 of what was asked. */
    fun page(asked: String): Pair<String, Int> = Regex("^(.+?) page (\\d+)$", RegexOption.IGNORE_CASE).find(asked.trim())?.let { it.groupValues[1] to it.groupValues[2].toInt() } ?: (asked.trim() to 1)

    /** The names in a call. Some models send one string or a comma list. */
    fun asked(args: String): List<String> {
        val o = runCatching { Json.parseToJsonElement(args.ifBlank { "{}" }).jsonObject }.getOrNull() ?: return emptyList()
        return o.values.flatMap { v -> if (v is JsonArray) v.toList() else listOf(v) }.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            .flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }
    }
}

/**
 * The tools of one turn. They can grow between two rounds, never shrink, and a tool can be called only once the model has seen
 * its parameters, so [find] answers from the block that was sent last.
 */
class ToolKit(
    private val all: List<ToolDef>, private val b: Budget, start: Collection<String>,
    /** What the template adds, learned or the margin, see [ToolRoom]. A tool joins only where it fits with it. */
    private val reserve: Int = ToolRoom.margin(all, b),
    /** What the chat carried before this turn. It keeps its place whatever was learned since, so the block only grows. */
    private val kept: Set<String> = emptySet(),
    private val render: (List<ToolDef>) -> JsonArray,
) {
    private val extra = LinkedHashSet(start)
    private val more = MoreTools.spec(all, b)
    private var sent = emptyList<ToolDef>()
    var defs = planTools(all, b, extra, reserve, kept); private set
    var spec: JsonArray = build(); private set
    /** Names the chat model added in this turn. */
    val added = LinkedHashSet<String>()
    /** How many calls it has answered in this turn. */
    var answers = 0; private set

    private fun build(): JsonArray = render(defs).let { r -> if (more == null) r else JsonArray(r + more) }

    /** The block for the next request. */
    fun next(): JsonArray { sent = defs; return spec }

    val names get() = sent.mapTo(HashSet()) { it.name }

    fun find(name: String): ToolDef? = sent.firstOrNull { it.name == name }

    /** This call is for the kit: it asks for tools, or calls one by name that the model only knows from the list. */
    fun takes(name: String) = more != null && find(name) == null && (name == MoreTools.NAME || all.any { it.name == name })

    /** Room left on a page for the line that may follow it, so that the cap on a result never cuts the page. */
    private val PAGE_SLACK = 120

    /** Whether a new chat, with the base and this tool alone, has room for it. */
    private fun fits(t: ToolDef) = fits(t.name)
    /** The shape of a new chat does not depend on the tool, and a page asks for every tool of a group, so it is made once. */
    private val fresh by lazy { ToolShape.of(all, b) }
    private fun fits(n: String) = planTools(all, b, withPartners(setOf(n)), reserve, shape = fresh).any { it.name == n }

    /** Adds what a call asked for and returns the text for the model. */
    fun answer(name: String, args: String): String {
        answers++
        val direct = name != MoreTools.NAME
        val asked = if (direct) listOf(name) else MoreTools.asked(args)
        val want = LinkedHashSet<String>(); val tell = mutableListOf<String>()
        for (a in asked) {
            val one = all.firstOrNull { it.name.equals(a, true) || it.label.equals(a, true) } ?: all.filter { it.name.endsWith("__$a", true) }.singleOrNull()
            val (g, page) = MoreTools.page(a)
            val group = if (one == null) all.filter { it.group.equals(g, true) } else emptyList()
            when {
                one != null -> want += one.name
                group.size in 1..MoreTools.WHOLE_GROUP && page == 1 -> group.forEach { want += it.name }
                group.isNotEmpty() -> {
                    val lines = group.filter(::fits).map(MoreTools::line)
                    tell += if (lines.isEmpty()) "$g has no tool that fits this model's window." else MoreTools.pages(group.first().group, lines, b.toolResultChars - PAGE_SLACK).let { it.getOrElse(page - 1) { _ -> it.last() } }
                }
                else -> tell += "There is no tool \"${a.take(60)}\"."
            }
        }
        val had = defs.map { it.name }.toSet()
        extra += withPartners(want); defs = planTools(all, b, extra, reserve, kept); spec = build()
        val has = defs.map { it.name }.toSet()
        added += has - had
        // What found no room is not kept, so that it cannot turn up in a later turn.
        extra.retainAll { it in has || it !in want }
        val ready = want.filter { it in has }; val full = want.filter { it !in has }
        if (ready.isNotEmpty()) tell.add(0, if (direct) "$name is added now. Call it again, with its parameters." else "Ready: ${ready.joinToString(", ")}. Call what you need now.")
        if (full.isNotEmpty()) {
            // A new chat has the base and this tool, nothing else the chat has gathered.
            val (later, big) = full.partition(::fits)
            if (later.isNotEmpty()) tell += "No room in this chat for: ${later.joinToString(", ")}. Tell the user that a new chat has room for it."
            if (big.isNotEmpty()) tell += "${big.joinToString(", ")} is too big for this model's window, in any chat. Tell the user that, and that a model with a larger window could carry it."
        }
        if (tell.isEmpty()) tell += "Name the tools you need, from the list in the description of $name."
        else if (ready.isEmpty() && full.isEmpty()) tell += "Use names from the list in the description of ${MoreTools.NAME}. If none fits, tell the user."
        return tell.joinToString("\n")
    }
}
