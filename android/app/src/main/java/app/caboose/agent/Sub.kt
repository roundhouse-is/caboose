package app.caboose.agent

import app.caboose.net.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.*
import java.util.concurrent.atomic.AtomicInteger

/** Tokens spent by one piece of work, shared by every call it makes, so a limit holds across parallel calls. */
class Tally(val limit: Int) {
    private val n = AtomicInteger(0)
    val spent get() = n.get()
    val exceeded get() = n.get() >= limit
    fun add(tokens: Int) { n.addAndGet(tokens) }
}

/** One non-streaming-looking model call: collects the text and counts the tokens it cost. */
suspend fun Rh.ask(
    model: String, system: String?, user: String, session: String, intent: String, maxTokens: Int, tally: Tally,
): String {
    val msgs = JsonArray(listOfNotNull(
        system?.let { buildJsonObject { put("role", "system"); put("content", it) } },
        buildJsonObject { put("role", "user"); put("content", user) },
    ))
    return converse(model, msgs, null, session, intent, maxTokens, tally).first
}

/** Runs one request and returns its text and tool calls. Usage from the gateway wins over the estimate. */
suspend fun Rh.converse(
    model: String, msgs: JsonArray, tools: JsonArray?, session: String, intent: String, maxTokens: Int, tally: Tally,
): Pair<String, List<ToolCall>> {
    val sb = StringBuilder()
    var calls: List<ToolCall> = emptyList()
    var used: ChatEvent.Usage? = null
    chat(model, msgs, tools, session, intent, maxTokens) { ev ->
        when (ev) {
            is ChatEvent.Delta, ChatEvent.Unsaid -> sb.collect(ev)
            is ChatEvent.Calls -> calls = ev.calls
            is ChatEvent.Usage -> used = ev
            else -> {}
        }
    }
    tally.add(used?.let { it.prompt + it.completion } ?: (estTokens(msgs.toString()) + estTokens(sb.toString())))
    return sb.toString().trim() to calls
}

/**
 * Sub-agents. Fusion rule (Atomic Agent): workers get read-only tools and nothing that changes anything.
 * A worker reads and reasons; only the parent, with the user's consent gates, may act.
 */
object SubAgent {
    /** Named, not derived from risk alone: a new tool is closed to workers until someone opens it here. */
    val allowed = listOf("web_search", "web_fetch", "memory_search", "code_run")

    private const val SYSTEM = "You are a research helper working for another assistant. Use the tools to answer the task. " +
        "Be factual, name the page addresses you relied on, and finish with a plain answer of at most 150 words."

    private const val ALONE = "You are a helper working for another assistant. You have no tools and cannot look anything up. " +
        "Answer the task from what you know in at most 150 words, and say what you are not sure of."

    /** What a worker may call. Risk is checked as well as the name, and a tool switched off or needing consent is left out. */
    fun readOnly(all: List<ToolDef>, perm: (ToolDef) -> String = { it.defaultPerm }, on: (ToolDef) -> Boolean = { true }): List<ToolDef> =
        all.filter { it.name in allowed && it.group == "Built in" && (it.risk == "read" || it.risk == "local") && perm(it) == "auto" && on(it) }
            .sortedBy { allowed.indexOf(it.name) }

    private val callTag = Regex("</?\\s*(tool_call|tool_calls|function_call)\\s*>", RegexOption.IGNORE_CASE)

    /** A model sometimes answers with a bare tool-call tag. With the tags stripped, nothing left means no answer. */
    fun clean(text: String): String = callTag.replace(text, "").trim()

    fun clip(text: String, max: Int) = text.trim().let { if (it.length <= max) it else it.take(max - 1).trimEnd() + "…" }

    /** Runs one worker to a short final answer. [call] runs one of [tools]. Never throws except on cancellation. */
    suspend fun run(
        rh: Rh, model: String, intent: String, task: String, tools: List<ToolDef>, b: SubBudget, session: String, tally: Tally, call: suspend (ToolDef, JsonObject) -> String,
    ): String {
        val spec = if (tools.isEmpty()) null else ToolRegistry.render(tools, Tier.Compact)
        val msgs = mutableListOf<JsonElement>(
            buildJsonObject { put("role", "system"); put("content", if (tools.isEmpty()) ALONE else SYSTEM) },
            buildJsonObject { put("role", "user"); put("content", task) },
        )
        var answer = ""
        var retried = false
        try {
            for (round in 1..b.rounds) {
                // The last round, or an empty purse, asks for the answer without tools.
                val last = round == b.rounds || tally.exceeded
                val (text, calls) = rh.converse(model, JsonArray(msgs), if (last) null else spec, session, intent, b.maxOut, tally)
                if (calls.isEmpty() && clean(text).isEmpty() && !retried && !last) { retried = true; continue }
                if (calls.isEmpty() || last) { answer = clean(text); break }
                msgs += buildJsonObject {
                    put("role", "assistant"); if (text.isNotEmpty()) put("content", text) else put("content", JsonNull)
                    put("tool_calls", JsonArray(calls.map { c -> buildJsonObject {
                        put("id", c.id); put("type", "function")
                        put("function", buildJsonObject { put("name", c.name); put("arguments", c.args) })
                    } }))
                }
                for (c in calls) {
                    val def = tools.firstOrNull { it.name == c.name }
                    val out = if (def == null) "Error: that tool is not available." else WebText.wrap(def, clip(try {
                        call(def, Json.parseToJsonElement(c.args.ifBlank { "{}" }).jsonObject)
                    } catch (e: CancellationException) { throw e } catch (e: Exception) { "Error: ${e.message}" }, b.resultChars))
                    msgs += buildJsonObject { put("role", "tool"); put("tool_call_id", c.id); put("content", out) }
                }
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { return "Error: ${e.message ?: "the helper failed"}" }
        return clip(answer.ifBlank { "(no answer)" }, b.answerChars)
    }
}

/** delegate: 1 to 3 workers in parallel, each in a fresh context. Only their short answers come back. */
object Delegate {
    /** What a call asks for, and [left] what is more than one call takes. */
    fun tasks(a: JsonObject): List<String> = all(a).take(SubBudget.MAX_AGENTS)
    fun left(a: JsonObject): List<String> = all(a).drop(SubBudget.MAX_AGENTS)

    private fun all(a: JsonObject): List<String> {
        val v = a["tasks"]
        val list = when (v) {
            is JsonArray -> v.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            is JsonPrimitive -> listOfNotNull(v.contentOrNull)
            else -> emptyList()
        }
        return list.map { it.trim() }.filter { it.isNotEmpty() }
    }

    /**
     * Fixed layout, so the same answers always read the same. The answers share [room], the size of one tool result, evenly: cut as a
     * whole, the middle one would go.
     */
    fun format(tasks: List<String>, answers: List<String>, left: List<String> = emptyList(), room: Int = Int.MAX_VALUE): String =
        tasks.indices.map { "Helper ${it + 1} (${SubAgent.clip(tasks[it], 80)}):\n" }.let { heads ->
            val end = if (left.isEmpty()) "" else "\n\nNot done, because one call takes ${SubBudget.MAX_AGENTS} tasks at most (${left.size} left): " + SubAgent.clip(left.joinToString("; ") { SubAgent.clip(it, 80) }, 250)
            val each = (room - heads.sumOf { it.length + 2 } - end.length) / tasks.size
            heads.indices.joinToString("\n\n") { heads[it] + SubAgent.clip(answers[it], each) } + end
        }

    /**
     * What the helpers of a turn may call. [offered] is what the turn itself was offered: a scheduled run has only the tools its draft
     * showed, and its helpers get no other. They read skills and never draft one. The variant checks each skill's tools again, so one
     * that needs a mutating tool stays closed.
     */
    fun kit(offered: List<ToolDef>, perm: (ToolDef) -> String, on: (ToolDef) -> Boolean): List<ToolDef> =
        SubAgent.readOnly(offered, perm, on) +
            listOfNotNull(app.caboose.skills.SkillRuntime.helperDef.takeIf { offered.any { it.name == app.caboose.skills.SkillTool.NAME && perm(it) == "auto" && on(it) } })

    suspend fun run(a: JsonObject, env: ToolEnv): String {
        val tasks = tasks(a)
        if (tasks.isEmpty()) throw RhException("Give at least one task.")
        val s = env.prefs.value
        val pick = Router.pick(Action.Background, s, env.model)
        // A worker must be able to call tools; if the one for short jobs cannot, it uses the chat's model.
        val model = if (Catalog.find(pick.model)?.let { Router.mayTool(it) } == false) env.model.ifBlank { s.chatModel } else pick.model
        val b = SubBudget.of(Budget.forCtx(Catalog.find(model)?.ctx ?: 0))
        val skills = !env.temporary && app.caboose.skills.SkillPrefs.get(env.ctx).on.value && Caps.of(Catalog.models, s).skills
        val tools = kit(env.tools, { s.toolPerm[it.name] ?: it.defaultPerm }, { s.toolOn[it.name] ?: true }).filter { skills || it.name != app.caboose.skills.SkillTool.NAME }
        val rh = Rh(s)
        val run = java.lang.Long.toString(System.nanoTime(), 36)
        val done = AtomicInteger(0)
        val answers = coroutineScope {
            tasks.mapIndexed { i, t ->
                async {
                    SubAgent.run(rh, model, pick.intent, t, tools, b, "sub-$run-$i", Tally(b.tokens)) { d, x -> d.run(x, env.within(b.resultChars)) }.also {
                        env.progress("${done.incrementAndGet()} of ${tasks.size} helpers done")
                    }
                }
            }.awaitAll()
        }
        return format(tasks, answers, left(a), Budget.forCtx(env.window).toolResultChars)
    }
}
