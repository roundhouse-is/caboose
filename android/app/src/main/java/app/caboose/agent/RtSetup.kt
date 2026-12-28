package app.caboose.agent

import android.content.Context
import app.caboose.data.AppDb
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.net.RhModel
import app.caboose.realtime.RtCall
import app.caboose.realtime.RtConfig
import app.caboose.realtime.RtNo
import app.caboose.realtime.RtPicker
import app.caboose.realtime.RtProbe
import app.caboose.realtime.RtResolved
import app.caboose.realtime.RtWire
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** The realtime model Live would use, on the server that has it. [listed] is when the list that names it was loaded. */
data class RtRoute(val server: ModelServer, val model: RhModel, val listed: Long = 0)

/**
 * Which realtime model Live talks to, if any: the model picked for Live voice when still listed as realtime, else the first stated
 * (then probed) realtime model that has not refused lately. Refusals that last are kept while the app runs, as long as [RtProbe.no] says.
 */
object RtRoutes {
    /** [listed] is set where the refusal ends with the next list. */
    private class No(val until: Long, val key: Int, val listed: Long? = null)
    private val refused = java.util.concurrent.ConcurrentHashMap<String, No>()
    const val DAY_MS = 86_400_000L

    private fun id(sv: ModelServer, model: String) = sv.url.trimEnd('/') + "|" + model

    fun route(s: Settings, lists: Map<String, SavedList> = Catalog.lists.value, now: Long = System.currentTimeMillis()): Pair<ModelServer, RtResolved>? =
        open(s, lists, now)?.let { (sv, models, blocked) -> sv to RtPicker.resolve(models, s.pick(ModelJob.Live).model, blocked) }

    /** That the model Live would talk to did not start lately, see [RtPicker.refusedLine]. */
    fun refusedLine(s: Settings, lists: Map<String, SavedList> = Catalog.lists.value, now: Long = System.currentTimeMillis(), turns: Boolean = false): String =
        open(s, lists, now)?.let { (_, models, blocked) -> RtPicker.refusedLine(models, s.pick(ModelJob.Live).model, blocked, turns) }.orEmpty()

    /** The server of Live, its open models, and those that refused. */
    private fun open(s: Settings, lists: Map<String, SavedList>, now: Long): Triple<ModelServer, List<RhModel>, Set<String>>? {
        val sv = s.of(ModelJob.Live)
        if (sv.login.isNotEmpty()) return null
        val models = lists[sv.id]?.let { l -> l.models.filter { !l.closed(it.id) } }.orEmpty()
        val listed = lists[sv.id]?.at ?: 0
        val blocked = models.filter { m -> refused[id(sv, m.id)].let { n -> n != null && n.key == sv.key.hashCode() && n.until > now && (n.listed == null || n.listed == listed) } }.map { it.id }.toSet()
        return Triple(sv, models, blocked)
    }

    fun pick(s: Settings, lists: Map<String, SavedList> = Catalog.lists.value, now: Long = System.currentTimeMillis()): RtRoute? =
        route(s, lists, now)?.let { (sv, res) -> res.model?.let { RtRoute(sv, it, lists[sv.id]?.at ?: 0) } }

    /** How often in a row a server took the socket and closed it, by model and key. One such may pass; from [MOST_CLOSES] on it rests for [HOUR_MS]. */
    private val closes = java.util.concurrent.ConcurrentHashMap<String, Int>()
    const val MOST_CLOSES = 3
    const val HOUR_MS = 3_600_000L
    private fun row(r: RtRoute) = id(r.server, r.model.id) + "|" + r.server.key.hashCode()

    /** A session opened: what closed before it was no lasting fault. */
    fun opened(r: RtRoute) { closes.remove(row(r)) }

    fun refuse(r: RtRoute, status: Int, code: String = "", now: Long = System.currentTimeMillis()) {
        val key = r.server.key.hashCode()
        refused[id(r.server, r.model.id)] = when (RtProbe.no(status, code)) {
            RtNo.PASSES -> if (status == 0 && code == RtProbe.CLOSED && closes.merge(row(r), 1, Int::plus)!! >= MOST_CLOSES) No(now + HOUR_MS, key) else return
            RtNo.LIST -> No(Long.MAX_VALUE, key, r.listed)
            RtNo.DAY -> No(now + DAY_MS, key)
            RtNo.KEY -> No(Long.MAX_VALUE, key)
        }
    }

    internal fun forget() { refused.clear(); closes.clear() }
}

/** A chat made ready for a realtime session: what it sends once. Its one tool is [RtWire.askTool]. */
class RtPlan(val config: RtConfig, val budget: Budget, val system: String)

/** Builds the session of a chat from the same parts as a turn: the frozen prompt, its history and its tail. */
class RtSetup(private val ctx: Context, private val db: AppDb, private val agent: Agent, temporary: Boolean = false) {
    private val engine = ContextEngine(ctx, db, temporary)

    /**
     * The voice model talks and the chat model acts: every session gets the one tool `ask`, which hands a question to the chat model with
     * the chat's tools and approvals, whatever the voice model could take. Null only when the frozen prompt leaves no room to talk in the
     * model's window. Then Live takes the loop.
     */
    suspend fun plan(route: RtRoute, chat: String, transcribe: String?): RtPlan? {
        val window = ContextWindow.of(ctx, route.server.url, route.model.id, route.model)
        val budget = Budget.forCtx(window, toolsUnknown = route.model.tools == null)
        val conv = db.dao().conversation(chat)
        val system = engine.system(chat, budget)
        val history = db.dao().messagesOnce(chat).let { liveWindow(it, conv?.summaryUpTo) }.filter { replayable(it) && it.content.isNotBlank() }
        return config(system + engine.beside(chat, system, budget.memories), replayed(history), budget, transcribe)?.let { RtPlan(it, budget, system) }
    }

    /**
     * The `ask` tool: one turn of the chat model, as the loop would run it, with the chat's whole tool set and its approvals. [question] is
     * its last user message; it is not written to the chat, where the spoken turn is. [person]: see [RtCall.person]. Returns the answer, for
     * the realtime model to say.
     */
    suspend fun ask(plan: RtPlan, chat: String, question: String, inChat: Boolean, person: String? = null, heard: String = "", emit: suspend (AgentEvent) -> Unit): String =
        ask(plan, chat, question, inChat, { db.dao().messagesOnce(chat) }, { id, history, useTools, action, ic, spoken, on ->
            kotlinx.coroutines.withContext((person?.let(::Unasked) ?: kotlin.coroutines.EmptyCoroutineContext) + OwnWords(heard)) {
                agent.run(id, history, null, useTools = useTools, action = action, inChat = ic, spoken = spoken, emit = on)
            }
        }, emit)

    companion object {
        internal suspend fun ask(
            plan: RtPlan,
            chat: String,
            question: String,
            inChat: Boolean,
            load: suspend () -> List<app.caboose.data.Message>,
            run: suspend (chat: String, history: List<app.caboose.data.Message>, useTools: Boolean, action: Action, inChat: Boolean, spoken: Boolean, emit: suspend (AgentEvent) -> Unit) -> Unit,
            emit: suspend (AgentEvent) -> Unit,
        ): String {
            val history = load() + app.caboose.data.Message(conversationId = chat, role = "user", content = question, createdAt = System.currentTimeMillis())
            val full = StringBuilder(); var steps = emptyList<ToolStep>()
            run(chat, history, true, Action.Live, inChat, true) { ev ->
                when (ev) {
                    is AgentEvent.Text -> full.append(ev.delta)
                    is AgentEvent.Unsay -> ev.from(full)
                    is AgentEvent.Steps -> steps = ev.steps
                    is AgentEvent.Reworded -> { full.setLength(0); full.append(ev.text) }
                    else -> {}
                }
                emit(ev)
            }
            val answer = full.toString().trim()
            return if (answer.isEmpty()) "The chat model gave no answer in words. What it made is in the chat." else withDone(capResult(answer, plan.budget.toolResultChars), steps)
        }
        /** The [answer] and what the tools really set, sent or changed. After "I set a reminder" alone a voice model told of six days that only its own question had. */
        internal fun withDone(answer: String, steps: List<ToolStep>): String = DoneCheck.earlier(steps.filter { app.caboose.surfaces.PhoneStart.waiting(it.result) == null }).let { if (it.isEmpty() || it.lines().all(answer.lines()::contains)) answer else "$answer\n$it" }
        /** The answer as the app says it itself, without a session: what the tools did is on the card, and only the voice model needs it in words. */
        internal fun aloud(answer: String, steps: List<ToolStep>): String { val done = DoneCheck.earlier(steps).lines().filter { it.isNotBlank() }; val said = answer.removePrefix("Error: ")
            return said.lines().filter { it !in done }.joinToString("\n").ifBlank { said } }
        /** The words of the chat as a session gets them. The date stands before the person's only, so that the model does not learn to say one. */
        internal fun replayed(history: List<app.caboose.data.Message>, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): List<Pair<String, String>> =
            history.map { it.role to (if (it.role == "user") saidOn(it.createdAt, zone) else "") + LiveText.shown(it.content) }

        /**
         * What a session is opened with: the prompt, `ask` alone and as much of the history, newest first, as the window has room for
         * after them and one answer. Null when the prompt and `ask` leave no room.
         */
        fun config(system: String, history: List<Pair<String, String>>, budget: Budget, transcribe: String?): RtConfig? {
            val sent = JsonArray(listOf(RtWire.askTool))
            val instructions = LiveText.instructions(system)
            val reserve = minOf(budget.maxOut ?: 2_048, 4_096)
            val limit = budget.ctx * 85 / 100
            val fixed = estTokens(instructions) + estTokens(sent.toString()) + reserve
            if (fixed > limit) return null
            // The oldest words go first where the whole chat does not fit. It is still all in the chat, and a summary is in the prompt.
            var room = limit - fixed
            val kept = history.asReversed().takeWhile { (_, text) -> (estTokens(text) + 4).let { room -= it; room >= 0 } }.asReversed()
            return RtConfig(instructions, sent, kept, RtWire.RATE, budget.maxRounds, transcribe)
        }

        /**
         * The tail of a realtime session: an item of its own before each answer, after the person's words. Only the time, the days
         * ahead and the town the phone is in ([here]), the same bytes apart from them: the words are not written down yet when it goes, so no memories can be matched to them.
         */
        fun tail(now: java.time.ZonedDateTime = java.time.ZonedDateTime.now(), here: String = ""): String = buildTail("", "", emptyList(), now, shift = false, here = here).trimStart()

        /** The output of a call of any tool but `ask`, which is the only one a session has. */
        const val ONLY_ASK = "Error: that tool is not here. Call ask with the whole question, and the chat model does it."

        /** The call is `ask`, also where the model wrote it into its words with another case or signs. */
        fun asks(c: RtCall) = c.name == RtWire.ASK || c.written && c.name.lowercase().filter { it.isLetterOrDigit() } == RtWire.ASK

        /** The question of an `ask` call, or null when its arguments have none. */
        fun question(arguments: String): String? = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(arguments) }.getOrNull()
            .let { (it as? JsonObject)?.get("question") as? kotlinx.serialization.json.JsonPrimitive }?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

    }
}
