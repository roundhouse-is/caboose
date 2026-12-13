package app.caboose.agent

import android.content.Context
import app.caboose.automation.ScreenLane
import app.caboose.data.*
import app.caboose.net.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import app.caboose.skills.*

sealed interface AgentEvent {
    data class Text(val delta: String) : AgentEvent
    data class Steps(val steps: List<ToolStep>) : AgentEvent
    data class Gate(val step: ToolStep, val summary: String, val decide: CompletableDeferred<Boolean>, val tool: String = "") : AgentEvent
    data class Image(val path: String, val prompt: String) : AgentEvent
    data class Remembered(val text: String) : AgentEvent
    /** A validated card to store, or [fallback] text to show instead of one. */
    data class Card(val stored: String?, val fallback: String?) : AgentEvent
    /** [model] is what the gateway says served the turn, [asked] the name the app asked for. */
    data class Finished(val model: String?, val asked: String = "") : AgentEvent
}

/** The turn loop: stream the model, run tools (asking first when required), feed results back. */
class Agent(private val ctx: Context, private val db: AppDb = AppDb.get(ctx), private val temporary: Boolean = false, tempDir: java.io.File? = null) {
    private val prefs = Prefs.get(ctx)
    private val registry = ToolRegistry(ctx, db, temporary, tempDir)
    fun registry() = registry

    private val engine = ContextEngine(ctx, db, temporary)
    /** The window each chat was last sent with, so a switch to a smaller model compacts first. Not kept across restarts: the 85% rule still guards the send. */
    private val ctxSeen = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val memo: Sensor.Memo by lazy { if (temporary) TempChat.Memo() else Sensor.PrefsMemo(ctx) }

    /** [history] must already include the new user message as its last item (text only). [lastUser] may carry an image. */
    suspend fun run(
        conversationId: String,
        history: List<Message>,
        lastUser: JsonElement?,
        useTools: Boolean,
        model: String? = null,
        interactive: Boolean = true,
        action: Action = if (interactive) Action.Main else Action.Scheduled,
        emit: suspend (AgentEvent) -> Unit,
    ) {
        val go: suspend () -> Unit = { turn(conversationId, history, lastUser, useTools, model, interactive, action, emit) }
        // Only a person stops a chat turn. The system ending a scheduled run says nothing about the skill it used.
        if (temporary || (action != Action.Main && action != Action.Live)) go()
        else SkillTurns.guard(conversationId, { SkillRuntime.repo(ctx) }, { if (!SkillSessions.of(conversationId).test) SkillCheckWorker.idle(ctx) }, go)
    }

    private suspend fun turn(
        conversationId: String, history: List<Message>, lastUser: JsonElement?, useTools: Boolean, model: String?, interactive: Boolean, action: Action, emit: suspend (AgentEvent) -> Unit,
    ) {
        val s = prefs.value
        val rh = Rh(s)
        val dao = db.dao()
        // The chat's model is chosen once and kept. A new chat takes today's default.
        var conv = dao.conversation(conversationId)
        val wantsImage = lastUser != null
        val base = model ?: conv?.model.orEmpty()
        var pick = Router.pick(action, s, base)
        if (wantsImage) pick = Router.pick(Action.Vision, s, base)
        if (conv != null && conv.model.isBlank() && action == Action.Main) { conv = conv.copy(model = pick.model).also { dao.upsert(it) } }
        val useModel = pick.model
        val toolsState = if (useTools) Router.tools(ctx, s, useModel) else Tri.No
        val prof = Catalog.find(useModel)
        // The gateway's window when it reports one, else what the last overflow showed. Unknown stays small.
        val ctxWindow = ContextWindow.of(ctx, s.url, useModel, prof?.ctx ?: 0)
        val budget = Budget.forCtx(ctxWindow, toolsUnknown = toolsState == Tri.Unknown)
        // One stronger answer must leave the chat as it was: its own session and skill ledger, and no compaction.
        val oneOff = action == Action.Harder
        val session = conversationId + (if ((conv?.epoch ?: 0) > 0) ".${conv!!.epoch}" else "") + if (oneOff) ".think" else ""
        val ledger = if (oneOff) "$conversationId.think".also { SkillSessions.forget(it) } else conversationId

        val userTexts = history.filter { it.role == "user" }.map { it.content }
        val capsNow = Caps.of(Catalog.models, s)
        val skillsOn = capsNow.skills && SkillPrefs.get(ctx).on.value && !temporary
        // Not in the registry: this tool belongs to a chat that started with it, and only one with the user in front of it.
        val lane = if (action == Action.Main && interactive && capsNow.tools) ScreenLane.tools(ctx, conversationId, history.none { it.role == "assistant" }, temporary) else emptyList()
        val offered = (registry.all() + lane).filter { (it.name != "image_generate" || Catalog.has("image_generation")) && (it.name !in Caps.researchTools || capsNow.research) && (it.name !in Caps.cardTools || (capsNow.tools && (action == Action.Main || oneOff))) && (it.name != SkillTool.NAME || skillsOn) && app.caboose.mail.MailTools.mayOffer(it.name, capsNow.email, interactive && action != Action.Scheduled && action != Action.Background) }
        val sensed = if (s.sensor && toolsState != Tri.No) Sensor.plan(memo, s, Catalog.models, conversationId, offered, userTexts, budget) else SensorPlan.None
        val defs = if (toolsState != Tri.No) engine.planTools(offered, userTexts, budget, sensed.extra + Modes.extra(history)) else emptyList()
        val toolSpec = if (defs.isNotEmpty()) registry.spec(defs, budget.tier) else null

        val skillBudget = SkillBudget.forCtx(budget.ctx)
        val skillRepo = if (defs.any { it.name == SkillTool.NAME }) SkillRuntime.repo(ctx) else null
        // The index is chosen once, from the first message, and frozen with the rest of the system prompt.
        val skillBlock: suspend () -> String = { skillRepo?.let { SkillText.block(SkillText.select(it.pool(), userTexts.firstOrNull().orEmpty(), skillBudget)) }.orEmpty() }
        var sys = engine.system(conversationId, budget, skillBlock)
        // Everything since the last summary, as it was. Nothing slides; the chat is compacted once, late.
        fun window(c: Conversation?) = liveWindow(history, c?.summaryUpTo)
        var live = window(conv)
        fun est() = estTokens(sys) + (toolSpec?.let { estTokens(it.toString()) } ?: 0) + live.sumOf { estTokens(it.content) + 4 + (if (it.role == "user" && it.kind == "image") IMAGE_TOKENS else 0) }
        // Re-reads the summary after a compaction, so the prompt and the skill ledger follow it.
        suspend fun reload() { conv = dao.conversation(conversationId); sys = engine.system(conversationId, budget, skillBlock); live = window(conv) }
        val skillSes = SkillSessions.of(ledger)
        fun syncSkills() = SkillSessions.sync(ledger, conv?.summaryUpTo ?: 0, live.filter { it.role == "assistant" }.flatMap { m ->
            m.toolJson?.let { j -> runCatching { Json.decodeFromString<List<ToolStep>>(j) }.getOrNull() }.orEmpty().map { it.name to it.result } }, skillBudget)
        // A switch to a smaller window compacts before the send; the same chat on the same window waits for the end of the turn.
        if (compactFirst(budget, est(), ctxSeen[conversationId]) && action != Action.Background && !oneOff) {
            runCatching { engine.compact(conversationId, budget) }; reload()
        }
        if (!oneOff) ctxSeen[conversationId] = budget.ctx
        syncSkills()
        SkillSessions.beginReply(ledger)
        skillSes.tracker.onUserMessage(userTexts.lastOrNull().orEmpty())

        // The request's front half: system, replayed history, newest message with its tail. Rebuilt only after a compaction.
        suspend fun base(): List<JsonElement> {
            val out = mutableListOf<JsonElement>()
            out += buildJsonObject { put("role", "system"); put("content", sys) }
            // Reasoning is never replayed and a photo keeps its image part (see Replay.kt), so replays match what was sent.
            out += replayMessages(live, Router.vision(useModel) != Tri.No) { p -> runCatching { java.util.Base64.getEncoder().encodeToString(java.io.File(p).readBytes()) }.getOrNull() }
            if (lastUser != null && out.isNotEmpty()) out[out.size - 1] = lastUser
            // Volatile context rides on the newest user message only, so the prefix before it never changes.
            if (out.size > 1) {
                val hint = if (skillRepo == null) "" else SkillText.hintLine(SkillText.hint(skillRepo.pool(), userTexts.lastOrNull().orEmpty(), skillSes.loaded.keys, skillBudget))
                val tail = engine.tail(conversationId, userTexts.lastOrNull().orEmpty(), sys, hint) + Modes.hint(Modes.of(history.lastOrNull { it.role == "user" }?.mediaPath))
                out[out.size - 1] = engine.withTail(out.last().jsonObject, tail)
            }
            return out
        }
        val msgs = base().toMutableList()
        var baseSize = msgs.size
        var recovered = false

        val steps = mutableListOf<ToolStep>()
        val cards = UiShow.Turn()
        var served: String? = null
        var sendTools = toolSpec
        // Tools a loaded skill names that matter (not read-only), and those that have run to a result in this turn.
        val skillNamed = LinkedHashSet<String>()
        val skillOk = HashSet<String>()
        var round = 0
        var maxRounds = budget.maxRounds
        var firstUsage: ChatEvent.Usage? = null
        while (round++ < maxRounds) {
            var text = StringBuilder()
            var calls: List<ToolCall> = emptyList()
            try {
                rh.chat(useModel, JsonArray(msgs), sendTools, session, pick.intent, budget.maxOut) { ev ->
                    when (ev) {
                        is ChatEvent.Delta -> { text.append(ev.text); emit(AgentEvent.Text(ev.text)) }
                        is ChatEvent.Calls -> calls = ev.calls
                        is ChatEvent.Done -> served = ev.model ?: served
                        is ChatEvent.Reasoning -> {}
                        is ChatEvent.Usage -> if (firstUsage == null) firstUsage = ev
                    }
                }
            } catch (e: RhException) {
                // The prompt did not fit. Compact once and send the turn again; a second refusal is the user's to hear, never a loop.
                val over = Overflow.parse(e.code, e.message)
                if (over != null) {
                    if (!recovered && text.isEmpty() && action != Action.Background && !oneOff) {
                        recovered = true
                        ContextWindow.record(ctx, s.url, useModel, ContextWindow.learnFrom(over.limit, est(), prof?.ctx ?: 0))
                        val before = conv?.summaryUpTo ?: 0
                        runCatching { engine.compact(conversationId, budget, force = true) }; reload(); syncSkills()
                        if ((conv?.summaryUpTo ?: 0) != before) {
                            val inTurn = msgs.drop(baseSize)
                            msgs.clear(); msgs += base(); baseSize = msgs.size; msgs += inTurn
                            round--; continue
                        }
                    }
                    throw RhException("This chat no longer fits ${useModel}'s window. Start a new chat or pick a model with a larger one.", e.code)
                }
                // A model that cannot take tools: retry the turn once without them.
                if (e.code == 400 && sendTools != null && text.isEmpty()) { Learned.record(ctx, s.url, useModel, false); sendTools = null; round--; continue }
                throw e
            }
            if (calls.isEmpty()) {
                val miss = SkillGuard.pending(skillNamed.toList(), skillOk)
                if (miss.isNotEmpty()) emit(AgentEvent.Text(SkillGuard.correction(miss)))
                break
            }
            if (sendTools != null) Learned.record(ctx, s.url, useModel, true)

            msgs += buildJsonObject {
                put("role", "assistant")
                if (text.isNotEmpty()) put("content", text.toString()) else put("content", JsonNull)
                put("tool_calls", JsonArray(calls.map { c ->
                    buildJsonObject {
                        put("id", c.id); put("type", "function")
                        put("function", buildJsonObject { put("name", c.name); put("arguments", c.args) })
                    }
                }))
            }
            for (c in calls) {
                val def = defs.firstOrNull { it.name == c.name }
                var step = ToolStep(c.id, def?.label ?: c.name, c.args, "running", risk = def?.risk ?: "read")
                steps += step; emit(AgentEvent.Steps(steps.toList()))
                val result: String
                val t0 = System.currentTimeMillis()
                if (def == null || !registry.enabled(def) || registry.perm(def) == "off") {
                    step = step.copy(status = "failed", result = "Tool is not available.")
                    result = "Error: that tool is not available."
                } else if (def.name == UiShow.NAME) {
                    // Answered here, not by run(): the card needs this turn's finished steps to decide its lamp.
                    val o = cards.handle(c.args, steps.dropLast(1))
                    result = o.result
                    step = step.copy(status = "done", result = o.result)
                    if (o.stored != null || o.fallback != null) emit(AgentEvent.Card(o.stored, o.fallback))
                } else {
                    val args = runCatching { Json.parseToJsonElement(c.args.ifBlank { "{}" }).jsonObject }.getOrNull()
                    if (args == null) {
                        step = step.copy(status = "failed", result = "Bad arguments.")
                        result = "Error: the arguments were not valid JSON."
                    } else {
                        var allowed = true
                        var decision = ""
                        if (registry.perm(def) == "ask" && interactive && prefs.value.autoMode && !app.caboose.mail.MailGate.forced(def.name, args, app.caboose.mail.MailHub.get(ctx).store.value.askMailRecipients)) {
                            decision = "auto"
                        } else if (registry.perm(def) == "ask" && !interactive) {
                            allowed = false; decision = "skipped"
                        } else if (registry.perm(def) == "ask") {
                            step = step.copy(status = "waiting"); steps[steps.lastIndex] = step; emit(AgentEvent.Steps(steps.toList()))
                            val d = CompletableDeferred<Boolean>()
                            emit(AgentEvent.Gate(step, summarize(def.label, args), d, def.name))
                            allowed = d.await()
                            // The UI writes "auto" only for classes GateRule allows, so a changed permission means "always".
                            decision = if (!allowed) "skipped" else if (registry.perm(def) == "auto") "always" else "once"
                        }
                        if (!allowed) {
                            step = step.copy(status = "denied", result = "You said no.", decision = decision)
                            result = "The user declined this action."
                        } else {
                            step = step.copy(status = "running", decision = decision); steps[steps.lastIndex] = step; emit(AgentEvent.Steps(steps.toList()))
                            result = try {
                                val r = def.run(args, registry.env(useModel, { line -> steps[steps.lastIndex] = steps.last().copy(result = line); emit(AgentEvent.Steps(steps.toList())) }, ledger, offered) { p, pr -> emit(AgentEvent.Image(p, pr)) })
                                step = step.copy(status = if (r.startsWith("Error:")) "failed" else "done", result = r.take(400))
                                if (def.name == "memory_save") emit(AgentEvent.Remembered(args["text"]?.jsonPrimitive?.contentOrNull.orEmpty()))
                                r
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e
                            } catch (e: Exception) {
                                step = step.copy(status = "failed", result = e.message ?: "Failed")
                                "Error: ${e.message}"
                            }
                        }
                    }
                }
                step = step.copy(ms = System.currentTimeMillis() - t0)
                steps[steps.lastIndex] = step; emit(AgentEvent.Steps(steps.toList()))
                maxRounds = maxOf(maxRounds, ScreenLane.rounds(c.name, budget.ctx, budget.toolResultChars))
                var shown = capResult(result, budget.toolResultChars)
                if (def != null && step.status == "done") {
                    skillOk += def.name
                    if (def.name == SkillTool.NAME && skillRepo != null) SkillSessions.parseLoad(result)?.let { (n, _) ->
                        val f = runCatching { skillRepo.byName(n) }.getOrNull()
                        if (f != null) {
                            val acts = defs.filter { it.risk != "read" && it.name != SkillTool.NAME }.associate { it.name to listOf(it.label) }
                            skillNamed += SkillGuard.named(f.content.body, f.content.allowedTools, acts)
                            shown += SkillGuard.loadNote(SkillGuard.pending(skillNamed.toList(), skillOk))
                        }
                    }
                }
                msgs += buildJsonObject { put("role", "tool"); put("tool_call_id", c.id); put("content", shown) }
            }
        }
        if (!temporary) firstUsage?.let { Telemetry.last.value = TurnStats(served ?: useModel, it.prompt, it.cached, it.completion, defs.size, budget.tier, System.currentTimeMillis(), if (sensed.extra.isNotEmpty()) "sensor" else "rules") }
        if (skillRepo != null) {
            SkillTurns.record(skillRepo, skillSes.tracker.onTurnEnd(steps.size, steps.any { it.status == "failed" }))
            if (skillSes.useIds.isNotEmpty() && !skillSes.test) SkillCheckWorker.idle(ctx)
        }
        emit(AgentEvent.Finished(served, useModel))
        // Past the threshold: compact after the answer is out, so nobody waits for it.
        if (action == Action.Main && budget.overCompactPoint(est())) ContextEngine.scope.launch { runCatching { engine.compact(conversationId, budget) } }
    }

    /** Asks again for one declined call and runs it if allowed. Returns the step as it ended. */
    suspend fun rerun(step: ToolStep, ask: suspend (AgentEvent.Gate) -> Unit): ToolStep {
        val def = registry.all().firstOrNull { it.label == step.name }
        if (def == null || !registry.enabled(def) || registry.perm(def) == "off") return step.copy(status = "failed", result = "Tool is not available.")
        val args = runCatching { Json.parseToJsonElement(step.args.ifBlank { "{}" }).jsonObject }.getOrNull() ?: return step.copy(status = "failed", result = "Bad arguments.")
        var decision = ""
        if (registry.perm(def) == "ask") {
            val d = CompletableDeferred<Boolean>()
            ask(AgentEvent.Gate(step.copy(status = "waiting"), summarize(def.label, args), d, def.name))
            if (!d.await()) return step.copy(status = "denied", result = "You said no.", decision = "skipped")
            decision = if (registry.perm(def) == "auto") "always" else "once"
        }
        val t0 = System.currentTimeMillis()
        return try {
            val r = def.run(args, registry.env)
            step.copy(status = if (r.startsWith("Error:")) "failed" else "done", result = r.take(400), decision = decision, ms = System.currentTimeMillis() - t0)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) { step.copy(status = "failed", result = e.message ?: "Failed", decision = decision) }
    }

    private fun summarize(label: String, a: JsonObject): String = when (label) {
        "calendar.add" -> "Add \"${a["title"]?.jsonPrimitive?.contentOrNull}\" at ${a["start"]?.jsonPrimitive?.contentOrNull}"
        "alarm.set" -> "Set an alarm for ${a["hour_n"]}:${a["minute_n"]?.jsonPrimitive?.content?.padStart(2, '0')}"
        "timer.set" -> "Start a ${a["seconds_n"]} second timer"
        "message.draft" -> "Draft a text to ${a["to"]?.jsonPrimitive?.contentOrNull}"
        "phone.open" -> "Open ${a["url"]?.jsonPrimitive?.contentOrNull}"
        "email.send", "email.draft", "email.watch" -> app.caboose.mail.MailGate.summary(label, a, app.caboose.mail.MailHub.address(ctx))
        else -> a.entries.joinToString(", ") { "${it.key}: ${it.value.toString().trim('"').take(60)}" }.ifBlank { label }
    }
}
