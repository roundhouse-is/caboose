package app.caboose.agent

import android.content.Context
import app.caboose.data.AppDb
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.net.RhModel
import app.caboose.realtime.RtCall
import app.caboose.realtime.RtConfig
import app.caboose.realtime.RtWire
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** The realtime model Live would use, on the server that has it. */
data class RtRoute(val server: ModelServer, val model: RhModel)

/**
 * Which realtime model Live talks to, if any: the first one that the chat server's list states, that has not refused lately. No setting
 * and no ranking, see "Which route Live takes" in the realtime design. Refusals are kept while the app runs, so a server that cannot is
 * not asked again and again: 24 hours, or until the key changes for a 401 or 403.
 */
object RtRoutes {
    private class No(val until: Long, val key: Int)
    private val refused = java.util.concurrent.ConcurrentHashMap<String, No>()
    const val DAY_MS = 86_400_000L

    private fun id(sv: ModelServer, model: String) = sv.url.trimEnd('/') + "|" + model

    fun pick(s: Settings, lists: Map<String, SavedList> = Catalog.lists.value, now: Long = System.currentTimeMillis()): RtRoute? {
        val sv = s.of(ModelJob.Chat)
        if (sv.login.isNotEmpty()) return null
        return lists[sv.id]?.models.orEmpty().firstOrNull { m -> m.realtime && refused[id(sv, m.id)].let { n -> n == null || n.key != sv.key.hashCode() || n.until <= now } }?.let { RtRoute(sv, it) }
    }

    fun refuse(r: RtRoute, status: Int, now: Long = System.currentTimeMillis()) {
        refused[id(r.server, r.model.id)] = No(if (status == 401 || status == 403) Long.MAX_VALUE else now + DAY_MS, r.server.key.hashCode())
    }

    internal fun forget() = refused.clear()
}

/** A chat made ready for a realtime session: what it sends once, and what its calls may use. [ask]: its one tool is [RtWire.askTool]. */
class RtPlan(val config: RtConfig, val defs: List<ToolDef>, val all: List<ToolDef>, val budget: Budget, val system: String, val ask: Boolean = false)

/** Builds the session of a chat from the same parts as a turn: the frozen prompt, the chat's tools, its history and its tail. */
class RtSetup(private val ctx: Context, private val db: AppDb, private val agent: Agent, temporary: Boolean = false) {
    private val engine = ContextEngine(ctx, db, temporary)

    /**
     * The chat's own tools where the model takes tools and they fit, else the one tool `ask`, which hands a question to the chat model.
     * Null only when the frozen prompt alone leaves no room to talk in the model's window. Then Live takes the loop.
     */
    suspend fun plan(route: RtRoute, chat: String, s: Settings, transcribe: String?): RtPlan? {
        val window = ContextWindow.of(ctx, route.server.url, route.model.id, route.model)
        val budget = Budget.forCtx(window, toolsUnknown = route.model.tools == null)
        val conv = db.dao().conversation(chat)
        val system = engine.system(chat, budget)
        val history = db.dao().messagesOnce(chat).let { liveWindow(it, conv?.summaryUpTo) }.filter { replayable(it) && it.content.isNotBlank() }
        val caps = Caps.of(s)
        val registry = agent.registry()
        val all = registry.all(chat)
        val usable = if (route.model.tools == false) emptyList() else all.filter {
            caps.offers(it.name) && it.name !in LEFT_OUT && registry.enabled(it) && registry.perm(it) != "off" && (it.name !in Caps.cardTools || caps.tools) &&
                app.caboose.mail.MailTools.mayOffer(it.name, caps.email, true)
        }
        val extra = Modes.extra(history) + Sensor.PrefsMemo(ctx).extras(chat).orEmpty()
        val defs = planTools(usable, budget, extra)
        val tools = JsonArray(registry.spec(defs, budget.tier).mapNotNull { (it as? JsonObject)?.let(RtWire::tool) })
        val reserve = minOf(budget.maxOut ?: 2_048, 4_096)
        val limit = budget.ctx * 85 / 100
        val own = defs.isNotEmpty() && estTokens(system) + estTokens(tools.toString()) + reserve <= limit
        val sent = if (own) tools else JsonArray(listOf(RtWire.askTool))
        val fixed = estTokens(system) + estTokens(sent.toString()) + reserve
        if (fixed > limit) return null
        // The oldest words go first where the whole chat does not fit. It is still all in the chat, and a summary is in the prompt.
        var room = limit - fixed
        val kept = history.asReversed().takeWhile { m -> (estTokens(m.content) + 4).let { room -= it; room >= 0 } }.asReversed()
        return RtPlan(RtConfig(system, sent, kept.map { it.role to it.content }, RtWire.RATE, budget.maxRounds, transcribe), if (own) defs else emptyList(), all, budget, system, ask = !own)
    }

    suspend fun tail(chat: String, lastUser: String, system: String): String = engine.tail(chat, lastUser, system)

    /** Runs one call through the gate, as a call in a turn of the loop. Returns the step and the output for the model. */
    suspend fun call(plan: RtPlan, chat: String, c: RtCall, emit: suspend (AgentEvent) -> Unit): Pair<ToolStep, String> {
        val def = plan.defs.firstOrNull { it.name == c.name }
        val step = ToolStep(c.callId, def?.label ?: c.name, c.arguments, "running", risk = def?.risk ?: "read")
        if (def == null) return step.copy(status = "failed", result = "Tool is not available.") to "Error: that tool is not available."
        val (done, raw) = agent.once(def, step, chat, plan.all, auto = true, voice = true, emit)
        return done to WebText.wrap(def, capResult(raw, plan.budget.toolResultChars))
    }

    /**
     * The `ask` tool: one turn of the chat model, as the loop would run it, with the chat's whole tool set and its approvals. [question] is
     * its last user message; it is not written to the chat, where the spoken turn is. Returns the answer, for the realtime model to say.
     */
    suspend fun ask(plan: RtPlan, chat: String, question: String, inChat: Boolean, emit: suspend (AgentEvent) -> Unit): String {
        val history = db.dao().messagesOnce(chat) + app.caboose.data.Message(conversationId = chat, role = "user", content = question, createdAt = System.currentTimeMillis())
        val full = StringBuilder()
        agent.run(chat, history, null, useTools = true, action = Action.Live, inChat = inChat) { ev ->
            when (ev) {
                is AgentEvent.Text -> full.append(ev.delta)
                is AgentEvent.Unsay -> ev.from(full)
                is AgentEvent.Reworded -> { full.setLength(0); full.append(ev.text) }
                else -> {}
            }
            emit(ev)
        }
        val answer = full.toString().trim()
        return if (answer.isEmpty()) "The chat model gave no answer in words. What it made is in the chat." else capResult(answer, plan.budget.toolResultChars)
    }

    companion object {
        /** The question of an `ask` call, or null when its arguments have none. */
        fun question(arguments: String): String? = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(arguments) }.getOrNull()
            .let { (it as? JsonObject)?.get("question") as? kotlinx.serialization.json.JsonPrimitive }?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

        /** Tools that need the machinery of a turn of the loop: cards, documents, a skill's session, sound that would play over the talk, and the list of more tools, which a session cannot grow. */
        val LEFT_OUT = setOf(UiShow.NAME, app.caboose.documents.DocWrite.NAME, app.caboose.skills.SkillTool.NAME, ReadOut.NAME, MoreTools.NAME)
    }
}
