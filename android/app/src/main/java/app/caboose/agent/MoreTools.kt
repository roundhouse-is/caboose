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

    /** Null when the chat has everything from the start. */
    fun spec(all: List<ToolDef>, b: Budget): JsonObject? {
        val base = baseTools(all, b).map { it.name }.toSet()
        val rest = all.filter { it.name !in base }
        if (rest.isEmpty()) return null
        val max = if (b.tier == Tier.Minimal) 900 else 2_000
        var used = 0
        // A long list is shortened to its group: asking for the group then tells the names.
        val list = groups(rest).map { (g, l) ->
            val names = "$g: " + l.joinToString(", ") { it.name }
            if (used + names.length <= max) names.also { used += it.length } else "$g: ${l.size} tools, ask for \"$g\""
        }
        return buildJsonObject {
            put("type", "function")
            put("function", buildJsonObject {
                put("name", NAME)
                put("description", "Get tools you do not have yet. Call it before you tell the user that something cannot be done. These can be added: ${list.joinToString("; ")}.")
                put("parameters", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject { put("names", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }); put("description", "Names from the list") }) })
                    put("required", JsonArray(listOf(JsonPrimitive("names"))))
                })
            })
        }
    }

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
class ToolKit(private val all: List<ToolDef>, private val b: Budget, start: Collection<String>, private val render: (List<ToolDef>) -> JsonArray) {
    private val extra = LinkedHashSet(start)
    private val more = MoreTools.spec(all, b)
    private var sent = emptyList<ToolDef>()
    var defs = planTools(all, b, extra); private set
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

    /** Adds what a call asked for and returns the text for the model. */
    fun answer(name: String, args: String): String {
        answers++
        val direct = name != MoreTools.NAME
        val asked = if (direct) listOf(name) else MoreTools.asked(args)
        val want = LinkedHashSet<String>(); val tell = mutableListOf<String>()
        for (a in asked) {
            val one = all.firstOrNull { it.name.equals(a, true) || it.label.equals(a, true) } ?: all.filter { it.name.endsWith("__$a", true) }.singleOrNull()
            val group = if (one == null) all.filter { it.group.equals(a, true) } else emptyList()
            when {
                one != null -> want += one.name
                group.size in 1..MoreTools.WHOLE_GROUP -> group.forEach { want += it.name }
                group.isNotEmpty() -> tell += "$a has these, ask for the ones you need by name:\n" + group.joinToString("\n") { "${it.name}: ${it.description.take(80)}" }
                else -> tell += "There is no tool \"${a.take(60)}\"."
            }
        }
        val had = defs.map { it.name }.toSet()
        extra += withPartners(want); defs = planTools(all, b, extra); spec = build()
        val has = defs.map { it.name }.toSet()
        added += has - had
        // What found no room is not kept, so that it cannot turn up in a later turn.
        extra.retainAll { it in has || it !in want }
        val ready = want.filter { it in has }; val full = want.filter { it !in has }
        if (ready.isNotEmpty()) tell.add(0, if (direct) "$name is added now. Call it again, with its parameters." else "Ready: ${ready.joinToString(", ")}. Call what you need now.")
        if (full.isNotEmpty()) {
            // A new chat has the base and this tool, nothing else the chat has gathered.
            val (later, big) = full.partition { n -> planTools(all, b, withPartners(setOf(n))).any { it.name == n } }
            if (later.isNotEmpty()) tell += "No room in this chat for: ${later.joinToString(", ")}. Tell the user that a new chat has room for it."
            if (big.isNotEmpty()) tell += "${big.joinToString(", ")} is too big for this model's window, in any chat. Tell the user that, and that a model with a larger window could carry it."
        }
        if (tell.isEmpty()) tell += "Name the tools you need, from the list in the description of $name."
        else if (ready.isEmpty() && full.isEmpty()) tell += "Use names from the list in the description of ${MoreTools.NAME}. If none fits, tell the user."
        return tell.joinToString("\n")
    }
}
