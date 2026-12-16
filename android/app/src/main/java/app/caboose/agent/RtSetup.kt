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

/** A chat made ready for a realtime session: what it sends once, and what its calls may use. */
class RtPlan(val config: RtConfig, val defs: List<ToolDef>, val all: List<ToolDef>, val budget: Budget, val system: String)

/** Builds the session of a chat from the same parts as a turn: the frozen prompt, the chat's tools, its history and its tail. */
class RtSetup(private val ctx: Context, private val db: AppDb, private val agent: Agent, temporary: Boolean = false) {
    private val engine = ContextEngine(ctx, db, temporary)

    /** Null when the frozen prompt and the tools leave no room to talk in the model's window. Then Live takes the loop. */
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
        val fixed = estTokens(system) + estTokens(tools.toString()) + reserve
        if (fixed > budget.ctx * 85 / 100) return null
        // The oldest words go first where the whole chat does not fit. It is still all in the chat, and a summary is in the prompt.
        var room = budget.ctx * 85 / 100 - fixed
        val kept = history.asReversed().takeWhile { m -> (estTokens(m.content) + 4).let { room -= it; room >= 0 } }.asReversed()
        return RtPlan(RtConfig(system, tools, kept.map { it.role to it.content }, RtWire.RATE, budget.maxRounds, transcribe), defs, all, budget, system)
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

    companion object {
        /** Tools that need the machinery of a turn of the loop: cards, documents, a skill's session, sound that would play over the talk, and the list of more tools, which a session cannot grow. */
        val LEFT_OUT = setOf(UiShow.NAME, app.caboose.documents.DocWrite.NAME, app.caboose.skills.SkillTool.NAME, ReadOut.NAME, MoreTools.NAME)
    }
}
