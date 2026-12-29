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
            if (named && used + names.length <= max) names.also { used += names.length } else if (named) "$g: ${l.size} tools, ask for \"$g\"" else "$g (${l.size})"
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
     * the middle. Each page but the last says how to ask for the next one. [mark] is the length of a prefix added to every line afterwards.
     */
    fun pages(group: String, lines: List<String>, max: Int, mark: Int = 0): List<String> {
        val head = "$group has these, ask for the ones you need by name:"
        val room = max - head.length - mark - "\nPage 999 of 999. For more, ask for \"$group page 999\".".length - mark
        val out = mutableListOf<MutableList<String>>()
        var used = 0
        for (l in lines) {
            if (out.isEmpty() || out.last().isNotEmpty() && used + 1 + mark + l.length > room) { out += mutableListOf<String>(); used = 0 }
            out.last() += l; used += 1 + mark + l.length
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
 * The tools that gave way to others in a chat with a window below 128k. They are kept in the saved order of the chat, each as its name
 * behind a minus, so that every later turn starts with the same block. One that was asked for again stands there by its name as well.
 */
object GaveWay {
    fun mark(name: String) = "-$name"
    /** The chat with the saved [order] carries [name], or did before it gave way. */
    fun had(name: String, order: Collection<String>?) = order != null && (name in order || mark(name) in order)
    fun of(order: Collection<String>): Set<String> = order.filter { it.startsWith("-") }.mapTo(HashSet()) { it.drop(1) }
    /** Those of [given] that did not give way in the chat with the saved [order]. */
    fun stay(given: Collection<String>, order: Collection<String>): List<String> = of(order).let { away -> given.filter { it !in away } }
}

/**
 * The tools of one turn. A tool can be called only once the model has seen its parameters, so [find] answers from the block that was sent
 * last. They grow between two rounds. From 128k on they never shrink in a turn. Below, a tool that was asked for and finds no room takes
 * that of tools nobody used: the block changes then in any case, so the prefix is read anew no more often.
 */
class ToolKit(
    private val all: List<ToolDef>, private val b: Budget, start: Collection<String>,
    /** What the template adds, learned or the margin, see [ToolRoom]. A tool joins only where it fits with it. */
    reserve: Int = ToolRoom.margin(all, b),
    /** What the chat carried before this turn. It keeps its place whatever was learned since, so the block only grows. */
    kept: Set<String> = emptySet(),
    /** Tools the decision model picked for this message; making room never drops them. */
    picks: Collection<String> = emptyList(),
    /** Tools asked for or called in any turn; making room never drops them. */
    marked: Set<String> = emptySet(),
    /** Tools refused in the last turn of a large window, tried once at the start of this turn. */
    pending: Collection<String> = emptyList(),
    /** What the app gives every chat like this one. Below 128k it gets its room at the start, before tools that may never be used. */
    given: Collection<String> = emptyList(),
    /** Tools that the last answer used: a card of it may still be open. They never give way. */
    private val needed: Set<String> = emptySet(),
    /** Whether tools may give way at all: not where the prompt describes them in words, which stay. */
    gives: Boolean = true,
    private val render: (List<ToolDef>) -> JsonArray,
) {
    private val shape = ToolShape.of(all, b)
    /** From 128k on the reserve is limited to the margin on the block; below 128k it is used in full, as main did. */
    private val reserve = if (b.ctx >= 128_000) ToolRoom.limit(reserve, shape.base + shape.more, b.allBuiltIn) else reserve
    /** The saved order of what the chat carries, oldest first, asked first only in the block of one turn. */
    private val saved = LinkedHashSet(start)
    private val picked = picks.toList().distinct()
    private val pickedSet = picked.toSet()
    private val marks = LinkedHashSet(marked)
    private val keptTools = LinkedHashSet(kept)
    /** The order of the block of this turn; unlike [saved] a new asked tool goes after what was there. */
    private val turnOrder = LinkedHashSet<String>()
    private val incoming = pending.toList().distinct()
    private val initialSaved = saved.toList()
    private val initialMarked = marks.toSet()
    private val retired = HashSet<String>()
    /** It names what gave way too, from the saved order, so it is the same bytes in the next turn. */
    private var more = shape.spec
    private val yields = gives && b.ctx < 128_000 && shape.spec != null
    private val givenSet = given.toSet()
    /** Called or asked for in this turn. */
    private val inUse = HashSet<String>()
    /** What gave way in this turn, for the words of an answer. */
    private val gaveWay = LinkedHashSet<String>()
    private val baseNames = shape.tools.map { it.name }.toSet()
    private val ownNames = all.filter { !connectedService(it) }.map { it.name }.toSet()
    /** The shape of a new chat does not depend on the tool, and a page asks for every tool of a group, so it is made once. */
    private val fresh by lazy { ToolShape.of(all, b) }
    private var sent = emptyList<ToolDef>()
    var defs: List<ToolDef>
    var spec: JsonArray
    /** Names the chat model added in this turn. */
    val added = LinkedHashSet<String>()
    /** How many calls it has answered in this turn. */
    var answers = 0; private set
    /** Guesses evicted at the start of this turn to make room for pending tools, oldest first. */
    val evicted = LinkedHashSet<String>()
    private val pendingOut = LinkedHashSet<String>()
    /** The saved order of what the chat carries, oldest first, with evicted guesses removed. */
    val order: List<String> get() = saved.toList()
    /** Tools asked for or called in any turn, which making room never drops. */
    val markedNames: Set<String> get() = marks.toSet()
    /** Tools refused in this turn of a large window, for the next turn. */
    val pendingNames: List<String> get() = pendingOut.toList()
    /** Whether the start of this turn evicted guesses or consumed a pending record. */
    val changedAtStart: Boolean
    /** Whether this turn changed what the chat carries, its marks or its pending tools. */
    val changed: Boolean get() = added.isNotEmpty() || saved.toList() != initialSaved || marks.toSet() != initialMarked || pendingOut.toList() != incoming || evicted.isNotEmpty()

    init {
        val protectedStart = marks + pickedSet + baseNames + ownNames
        fun orderOf(front: List<String>, drop: Set<String> = emptySet()): List<String> {
            val out = LinkedHashSet<String>()
            out += front.filter { it !in drop }
            if (b.ctx >= 128_000) out += picked.filter { it !in drop && it in saved }
            for (n in saved) if (n !in out && n !in drop) out += n
            return out.toList()
        }
        fun plan(front: List<String>, drop: List<String> = emptyList()) =
            planTools(all, b, orderOf(front, drop.toSet()), reserve, keptTools - drop.toSet(), shape)
        fun fitsAll(names: List<String>, list: List<ToolDef>) = names.all { n -> list.any { it.name == n } }
        val baseOrder = orderOf(emptyList(), emptySet())
        val baseDefs = planTools(all, b, baseOrder, reserve, keptTools, shape)
        var startOrder = baseOrder
        var startDefs = baseDefs
        if (b.ctx >= 128_000 && incoming.isNotEmpty()) {
            val possible = incoming.filter { fits(it) }
            retired += incoming.filter { it !in possible.toSet() }
            val need = possible.filter { it !in baseNames }
            // What fits this turn without the pending tools must stay, except guesses evicted oldest first.
            val keepNow = baseDefs.map { it.name }.toSet()
            fun fitsAll(names: List<String>, drop: List<String>, list: List<ToolDef>) =
                names.all { n -> n in drop || list.any { it.name == n } } && need.all { n -> list.any { it.name == n } }
            startOrder = orderOf(need)
            startDefs = planTools(all, b, startOrder, reserve, keptTools, shape)
            if (!fitsAll(keepNow.toList(), emptyList(), startDefs)) {
                val guesses = saved.filter { it !in protectedStart }
                val drop = mutableListOf<String>()
                var found = false
                for (g in guesses) {
                    drop += g
                    val trial = plan(need, drop)
                    if (fitsAll(keepNow.toList(), drop, trial)) {
                        found = true; startOrder = orderOf(need, drop.toSet()); startDefs = trial
                        break
                    }
                }
                if (!found) {
                    // One try only: keep no pending record and evict nothing; the tools that did not fit are refused with main's words.
                    retired += incoming
                    startOrder = baseOrder; startDefs = baseDefs
                } else {
                    evicted += drop
                    saved.removeAll(drop.toSet()); keptTools.removeAll(drop.toSet())
                }
            }
            val got = need.filter { n -> startDefs.any { it.name == n } }
            // A pending tool that still does not fit is not kept; it was tried once.
            retired += need.filter { it !in got }
            if (got.isNotEmpty()) {
                for (n in got) if (n !in saved) saved += n
                marks += got
            }
        } else {
            retired += incoming
            startOrder = baseOrder; startDefs = baseDefs
        }
        turnOrder += startOrder
        defs = startDefs
        if (b.ctx < 128_000) more = shape.without(GaveWay.of(saved), all, b).spec
        if (yields && b.allBuiltIn) for (n in GaveWay.stay(given, saved)) if (defs.none { it.name == n } && all.any { it.name == n }) makeRoom(n, givenSet)
        spec = build()
        changedAtStart = saved.toList() != initialSaved || marks.toSet() != initialMarked || pendingOut.toList() != incoming || evicted.isNotEmpty()
    }

    /**
     * Puts [n] in the block in the place of tools that nobody used, as few as it takes. First go tools that were only guessed, then those of
     * the base, the longest first and those of the phone last, then what the app gave, what earlier turns used, and what was picked for this
     * message. The few of [inCore], those in use now and [hold] stay. False, and nothing is changed, when that is not enough.
     */
    private fun makeRoom(n: String, hold: Set<String> = emptySet()): Boolean {
        val stay = hold + inUse + needed + n
        fun unit(t: ToolDef) = if (t.name in app.caboose.browser.BrowserTools.names) app.caboose.browser.BrowserTools.names.toSet() else setOf(t.name)
        val rank = saved.withIndex().associate { it.value to it.index }
        fun order(t: ToolDef) = when {
            t.name in pickedSet -> 5
            t.name in marks -> 4
            t.name in givenSet -> 3
            t.name in baseNames -> if (t.group == "Phone") 2 else 1
            else -> 0
        }
        val units = defs.filter { !inCore(it, b.tier) }.groupBy(::unit).filterKeys { u -> u.none { it in stay } }.values
            .sortedWith(compareBy<List<ToolDef>> { u -> u.maxOf(::order) }.thenBy { u -> if (u.any { it.name in baseNames }) -toolCost(u, b.tier) else rank[u.first().name] ?: 0 })
        val had = defs.map { it.name }
        fun without(drop: Collection<List<ToolDef>>): List<ToolDef>? {
            val away = drop.flatten().map { it.name }.toSet()
            val list = planTools(all, b, turnOrder.filter { it !in away } + away.map(GaveWay::mark) + n, reserve, keptTools - away, shape)
            return list.takeIf { l -> l.any { it.name == n } && had.all { h -> h in away || l.any { it.name == h } } }
        }
        val drop = mutableListOf<List<ToolDef>>()
        for (u in units) { if (without(drop) != null) break; drop += u }
        if (without(drop) == null) return false
        for (u in drop.toList()) if (without(drop - setOf(u)) != null) drop -= u
        val away = drop.flatten().map { it.name }
        defs = without(drop)!!
        for (o in listOf(saved, turnOrder)) { o -= away.toSet(); o += away.map(GaveWay::mark); o += n }
        keptTools -= away.toSet()
        gaveWay += away; gaveWay -= n
        more = shape.without(GaveWay.of(saved), all, b).spec
        return true
    }

    private fun build(): JsonArray = render(defs).let { r -> more?.let { JsonArray(r + it) } ?: r }

    /** The block for the next request. */
    fun next(): JsonArray { sent = defs; return spec }

    val names get() = sent.mapTo(HashSet()) { it.name }

    fun find(name: String): ToolDef? = sent.firstOrNull { it.name == name }

    /** A tool the model called in this turn is marked asked or called, so making room never drops it. True when newly marked. */
    fun called(name: String): Boolean {
        if (all.none { it.name == name }) return false
        inUse += name
        return marks.add(name)
    }

    /** This call is for the kit: it asks for tools, or calls one by name that the model only knows from the list. */
    fun takes(name: String) = more != null && find(name) == null && (name == MoreTools.NAME || all.any { it.name == name })

    /** Room left on a page for the line that may follow it, so that the cap on a result never cuts the page. */
    private val PAGE_SLACK = 120

    /** Whether a new chat, with the base and this tool alone, has room for it. */
    private fun fits(t: ToolDef) = fits(t.name)
    private fun fits(n: String) = planTools(all, b, withPartners(setOf(n)), reserve, shape = fresh).any { it.name == n }

    /** Adds what a call asked for and returns the text for the model. */
    fun answer(name: String, args: String): String {
        answers++
        val direct = name != MoreTools.NAME
        val askedNames = if (direct) listOf(name) else MoreTools.asked(args)
        val want = LinkedHashSet<String>(); val tell = mutableListOf<String>()
        for (a in askedNames) {
            val one = all.firstOrNull { it.name.equals(a, true) || it.label.equals(a, true) } ?: all.filter { it.name.endsWith("__$a", true) }.singleOrNull()
            val (g, page) = MoreTools.page(a)
            val group = if (one == null) all.filter { it.group.equals(g, true) } else emptyList()
            when {
                one != null -> want += one.name
                group.size in 1..MoreTools.WHOLE_GROUP && page == 1 -> group.forEach { want += it.name }
                group.isNotEmpty() -> {
                    val lines = group.filter(::fits).map(MoreTools::line)
                    tell += if (lines.isEmpty()) "$g has no tool that fits this model's window." else MoreTools.pages(group.first().group, lines, b.toolResultChars - PAGE_SLACK, StepText.FOR_MODEL.length).let { it.getOrElse(page - 1) { _ -> it.last() } }
                }
                else -> tell += "There is no tool \"${a.take(60)}\"."
            }
        }
        val had = defs.map { it.name }.toSet()
        val requested = withPartners(want)
        inUse += want; gaveWay.clear()
        // Within a turn the block never loses a tool: a new asked tool only joins where it fits, as on main.
        for (n in requested) if (n !in saved) saved += n
        for (n in requested) if (n !in turnOrder) turnOrder += n
        defs = planTools(all, b, turnOrder.toList(), reserve, keptTools, shape)
        if (yields) for (n in requested) if (defs.none { it.name == n }) { saved -= n; turnOrder -= n; makeRoom(n, requested) }
        spec = build()
        val has = defs.map { it.name }.toSet()
        added += has - had
        marks += want.filter { it in has }
        // What found no room is not kept, so that it cannot turn up in a later turn (partners included).
        val missed = requested.filter { it !in has }.toSet()
        if (missed.isNotEmpty()) { saved.removeAll(missed); turnOrder.removeAll(missed) }
        val ready = want.filter { it in has }; val full = want.filter { it !in has }
        if (ready.isNotEmpty()) tell.add(0, if (direct) "$name is added now. Call it again, with its parameters." else "Ready: ${ready.joinToString(", ")}. Call what you need now.")
        if (gaveWay.isNotEmpty()) tell += "These made room for it: ${gaveWay.joinToString(", ")}. Ask for one again when you need it."
        if (full.isNotEmpty()) {
            // A new chat has the base and this tool, nothing else the chat has gathered.
            val (later, big) = full.partition(::fits)
            if (later.isNotEmpty()) {
                val promised = if (b.ctx >= 128_000) later.filter { it !in retired } else emptyList()
                val plain = later.filter { it !in promised }
                if (promised.isNotEmpty()) {
                    pendingOut += promised
                    marks += promised
                    tell += "No room in this chat for: ${promised.joinToString(", ")}. Caboose will make room for it from the next message on."
                }
                if (plain.isNotEmpty()) tell += "No room in this chat for: ${plain.joinToString(", ")}. Tell the user that a new chat has room for it."
            }
            if (big.isNotEmpty()) tell += "${big.joinToString(", ")} is too big for this model's window, in any chat. Tell the user that, and that a model with a larger window could carry it."
        }
        if (tell.isEmpty()) tell += "Name the tools you need, from the list in the description of $name."
        else if (ready.isEmpty() && full.isEmpty()) tell += "Use names from the list in the description of ${MoreTools.NAME}. If none fits, tell the user."
        // All of it is for the model: a step on the screen shows none of it, see [StepText.FOR_MODEL].
        return StepText.forModelAll(tell.joinToString("\n"))
    }
}
