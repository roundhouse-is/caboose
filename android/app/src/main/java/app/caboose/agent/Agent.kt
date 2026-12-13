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
    /** The last [chars] characters of the text were thinking and not a part of the answer. */
    data class Unsay(val chars: Int) : AgentEvent { fun from(text: StringBuilder) = text.setLength(maxOf(0, text.length - chars)) }
    data class Steps(val steps: List<ToolStep>) : AgentEvent
    data class Gate(val step: ToolStep, val summary: String, val decide: CompletableDeferred<Boolean>, val tool: String = "") : AgentEvent {
        /** Why [decide] was completed with false. Set it first when that was not the user. */
        @Volatile var answer = Answer.No
    }
    data class Image(val path: String, val prompt: String, val model: String, val made: String) : AgentEvent
    data class Remembered(val text: String) : AgentEvent
    /** A validated card to store, or [fallback] text to show instead of one. */
    data class Card(val stored: String?, val fallback: String?) : AgentEvent
    /** [model] is what the gateway says served the turn, [asked] the name the app asked for, [cut] why the answer is not whole. */
    data class Finished(val model: String?, val asked: String = "", val cut: String? = null) : AgentEvent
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
        /** The only tools this run may have: what a scheduled run's draft showed. Null leaves the choice to the turn. */
        only: Set<String>? = null,
        /** The id of the server that has [model], when that is not the one chats run on. */
        server: String? = null,
        emit: suspend (AgentEvent) -> Unit,
    ) {
        val go: suspend () -> Unit = { turn(conversationId, history, lastUser, useTools, model, interactive, action, only, server, emit) }
        // Only a person stops a chat turn. The system ending a scheduled run says nothing about the skill it used.
        if (temporary || (action != Action.Main && action != Action.Live)) go()
        else SkillTurns.guard(conversationId, { SkillRuntime.repo(ctx) }, { if (!SkillSessions.of(conversationId).test) SkillCheckWorker.idle(ctx) }, go)
    }

    private suspend fun turn(
        conversationId: String, history: List<Message>, lastUser: JsonElement?, useTools: Boolean, model: String?, interactive: Boolean, action: Action, only: Set<String>?, server: String?, emit: suspend (AgentEvent) -> Unit,
    ) {
        val usual = prefs.value
        // For this one turn only, chats run on the server that was asked for. Its list, its key and what was learned about it are used.
        val s = if (server == null || model == null) usual else usual.choose(ModelJob.Chat, model, server)
        val elsewhere = s.of(ModelJob.Chat).id != usual.of(ModelJob.Chat).id
        val rh = Rh(s)
        val dao = db.dao()
        var conv = dao.conversation(conversationId)
        val wantsImage = lastUser != null
        val pick = Router.pick(if (wantsImage) Action.Vision else action, s, model.orEmpty())
        // The row remembers the chat model of the last turn, so a change in Settings is seen here, at the next one.
        if (conv != null && (action == Action.Main || action == Action.Live)) Router.follow(conv, s.chatModel).let { if (it != conv) { conv = it; dao.upsert(it) } }
        val useModel = pick.model
        val toolsState = if (useTools) Router.tools(ctx, s, useModel) else Tri.No
        val list = Catalog.lists.value[s.of(ModelJob.Chat).id]
        val prof = list?.models?.firstOrNull { it.id == useModel }
        // The gateway's window when it reports one, else what the last overflow showed. Unknown stays small.
        val ctxWindow = ContextWindow.of(ctx, s.url, useModel, prof?.ctx ?: 0)
        val budget = Budget.forCtx(ctxWindow, toolsUnknown = toolsState == Tri.Unknown)
        // One stronger answer must leave the chat as it was: its own session and skill ledger, and no compaction.
        val oneOff = action == Action.Harder
        val session = conversationId + (if ((conv?.epoch ?: 0) > 0) ".${conv!!.epoch}" else "") + if (oneOff) ".think" else ""
        val ledger = if (oneOff) "$conversationId.think".also { SkillSessions.forget(it) } else conversationId

        val userTexts = history.filter { it.role == "user" }.map { it.content }
        val capsNow = Caps.of(s)
        val skillsOn = capsNow.skills && SkillPrefs.get(ctx).on.value && !temporary
        // Not in the registry: this tool belongs to a chat that started with it, and only one with the user in front of it.
        val lane = if (action == Action.Main && interactive && capsNow.tools) ScreenLane.tools(ctx, conversationId, history.none { it.role == "assistant" }, temporary) else emptyList()
        val offered = (registry.all(conversationId) + lane).filter { (it.name != "image_generate" || capsNow.image) && (it.name !in Caps.researchTools || capsNow.research) && (it.name !in Caps.cardTools || (capsNow.tools && (action == Action.Main || oneOff))) && (it.name != SkillTool.NAME || skillsOn) && app.caboose.mail.MailTools.mayOffer(it.name, capsNow.email, interactive && action != Action.Scheduled && action != Action.Background) }
            .filter { (action != Action.Scheduled && action != Action.Background) || it.name !in app.caboose.place.PlaceTools.needScreen }
            .let { app.caboose.surfaces.RunTools.hold(it, only) }
        val usable = if (toolsState == Tri.No) emptyList() else offered.filter { registry.enabled(it) && registry.perm(it) != "off" }
        val sensed = if (usable.isEmpty()) SensorPlan.None else Sensor.plan(memo, usual, Catalog.models, conversationId, usable, userTexts, history.any { it.role == "assistant" }, budget, given = Modes.extra(history) + only.orEmpty(), decider = Decide.model(usual))
        val kit = ToolKit(usable, budget, sensed.extra) { registry.spec(it, budget.tier) }

        val skillBudget = SkillBudget.forCtx(budget.ctx)
        val skillRepo = if (kit.defs.any { it.name == SkillTool.NAME }) SkillRuntime.repo(ctx) else null
        // The index is chosen once, from the first message, and frozen with the rest of the system prompt.
        val skillBlock: suspend () -> String = { skillRepo?.let { SkillText.block(SkillText.select(it.pool(), userTexts.firstOrNull().orEmpty(), skillBudget)) }.orEmpty() }
        var sys = engine.system(conversationId, budget, skillBlock)
        // Everything since the last summary, as it was. Nothing slides; the chat is compacted once, late.
        fun window(c: Conversation?) = liveWindow(history, c?.summaryUpTo)
        var live = window(conv)
        fun est() = estTokens(sys) + (if (usable.isEmpty()) 0 else estTokens(kit.spec.toString())) + live.sumOf { estTokens(it.content) + 4 + (if (it.role == "user" && it.kind == "image") IMAGE_TOKENS else 0) }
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

        var photos = Router.vision(useModel, list) != Tri.No
        // The request's front half: system, replayed history, newest message with its tail. Rebuilt only after a compaction.
        suspend fun base(): List<JsonElement> {
            val out = mutableListOf<JsonElement>()
            out += buildJsonObject { put("role", "system"); put("content", sys) }
            // Reasoning is never replayed and a photo keeps its image part (see Replay.kt), so replays match what was sent.
            out += replayMessages(live, photos) { p -> runCatching { java.util.Base64.getEncoder().encodeToString(java.io.File(p).readBytes()) }.getOrNull() }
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
        // Builds the front half again under what this turn has added since.
        suspend fun rebase() { val inTurn = msgs.drop(baseSize); msgs.clear(); msgs += base(); baseSize = msgs.size; msgs += inTurn }
        var recovered = false
        var toolsDropped = false

        val steps = mutableListOf<ToolStep>()
        val cards = UiShow.Turn()
        var served: String? = null
        var sendTools = if (usable.isEmpty()) null else kit.next()
        // Tools a loaded skill names that matter (not read-only), and those that have run to a result in this turn.
        val skillNamed = LinkedHashSet<String>()
        val skillOk = HashSet<String>()
        var round = 0
        var maxRounds = budget.maxRounds
        var firstUsage: ChatEvent.Usage? = null
        var spoke = false
        var answered = false
        var finish: String? = null
        // Search was picked, so nothing is shown until there has been a search: an answer from memory would look like one that was looked up.
        var owesSearch = Modes.of(history.lastOrNull { it.role == "user" }?.mediaPath) == Modes.SEARCH && kit.find(SearchCheck.TOOL) != null
        while (round++ < maxRounds) {
            var text = StringBuilder()
            var calls: List<ToolCall> = emptyList()
            val spokeBefore = spoke
            try {
                rh.chat(useModel, JsonArray(msgs), sendTools, session, pick.intent, budget.maxOut) { ev ->
                    when (ev) {
                        is ChatEvent.Delta -> { text.append(ev.text); if (!owesSearch) { if (ev.text.isNotBlank()) spoke = true; emit(AgentEvent.Text(ev.text)) } }
                        is ChatEvent.Calls -> calls = ev.calls
                        is ChatEvent.Done -> { served = ev.model ?: served; finish = ev.finish }
                        ChatEvent.Unsaid -> { if (!owesSearch) emit(AgentEvent.Unsay(text.length)); text.setLength(0); spoke = spokeBefore }
                        is ChatEvent.Reasoning -> {}
                        is ChatEvent.Usage -> if (firstUsage == null) firstUsage = ev
                    }
                }
                registry.sent(conversationId)
                // Known only now: the 400 was about the tools, since the same turn without them went through.
                if (toolsDropped) { toolsDropped = false; Learned.record(ctx, s.url, useModel, false) }
                if (wantsImage) Catalog.photo(s.of(ModelJob.Chat).id, useModel, refused = false)
            } catch (e: Unreachable) { registry.offline(); throw e
            } catch (e: RhException) {
                val asksPhoto = wantsImage || live.lastOrNull { it.role == "user" }?.kind == "image"
                if (text.isEmpty() && (wantsImage || photos && live.any { it.role == "user" && it.kind == "image" }) && PhotoRefusal.told(e.code, e.said)) {
                    // One member of a pool says nothing about the next.
                    if (prof?.pool != true) Catalog.photo(s.of(ModelJob.Chat).id, useModel, refused = true)
                    if (asksPhoto) throw PhotoRefused(useModel, e.code)
                    // Only an older message has a photo, so the chat goes on without it.
                    photos = false; rebase(); round--; continue
                }
                // The prompt did not fit. Compact once and send the turn again; a second refusal is the user's to hear, never a loop.
                val over = Overflow.parse(e.code, e.message)
                if (over != null) {
                    if (!recovered && text.isEmpty() && action != Action.Background && !oneOff) {
                        recovered = true
                        ContextWindow.record(ctx, s.url, useModel, ContextWindow.learnFrom(over.limit, est(), prof?.ctx ?: 0))
                        val before = conv?.summaryUpTo ?: 0
                        runCatching { engine.compact(conversationId, budget, force = true) }; reload(); syncSkills()
                        if ((conv?.summaryUpTo ?: 0) != before) { rebase(); round--; continue }
                    }
                    throw RhException("This chat no longer fits ${useModel}'s window. Start a new chat or pick a model with a larger one.", e.code)
                }
                // A model that cannot take tools: retry the turn once without them.
                if (e.code == 400 && sendTools != null && text.isEmpty()) { toolsDropped = true; sendTools = null; round--; continue }
                throw e
            }
            if (owesSearch) {
                owesSearch = false
                if (calls.isNotEmpty() || sendTools == null) { if (text.isNotBlank()) { spoke = true; emit(AgentEvent.Text(text.toString())) } }
                else {
                    // Some servers ignore a tool choice in the request, so the app makes the call the model left out.
                    text = StringBuilder()
                    calls = listOf(ToolCall("search-${System.nanoTime().toString(36)}", SearchCheck.TOOL, buildJsonObject { put("query", if (elsewhere) SearchCheck.query(Rh(usual), usual, userTexts, session) else SearchCheck.query(rh, s, userTexts, session)) }.toString()))
                }
            }
            if (calls.isEmpty()) {
                if (!spoke && steps.isEmpty()) throw RhException(Fault.empty(finish))
                // A card or a picture answers on its own. Other steps with no words after them still need some.
                answered = text.isNotBlank() || steps.none { it.name != UiShow.LABEL && it.name != "image.generate" }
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
                val def = kit.find(c.name); val more = kit.takes(c.name)
                var step = ToolStep(c.id, if (more) MoreTools.LABEL else def?.label ?: c.name, c.args, "running", risk = def?.risk ?: "read")
                steps += step; emit(AgentEvent.Steps(steps.toList()))
                val result: String
                var t0 = System.currentTimeMillis()
                if (more) {
                    // Answered here too: what it adds is in the block of the next round. One such round per turn is on the house.
                    if (kit.answers == 0) maxRounds++
                    result = kit.answer(c.name, c.args)
                    if (kit.added.isNotEmpty() && !oneOff) Sensor.keep(memo, conversationId, userTexts, kit.added)
                    step = step.copy(status = "done", result = result.take(400))
                } else if (def == null || !registry.enabled(def) || registry.perm(def) == "off") {
                    step = step.copy(status = "failed", result = "Tool is not available.")
                    result = "Error: that tool is not available."
                } else if (def.name == UiShow.NAME) {
                    // Answered here, not by run(): the card needs this turn's finished steps to decide its lamp.
                    val o = cards.handle(c.args, steps.dropLast(1))
                    result = o.result
                    step = step.copy(status = "done", result = o.result)
                    if (o.stored != null || o.fallback != null) emit(AgentEvent.Card(o.stored, o.fallback))
                } else {
                    val given = runCatching { Json.parseToJsonElement(c.args.ifBlank { "{}" }).jsonObject }.getOrNull()
                    val settled = given?.let { runCatching { app.caboose.mail.MailHub.pin(ctx, def.name, it) } }
                    val args = settled?.getOrNull()
                    if (settled == null) {
                        step = step.copy(status = "failed", result = "Bad arguments.")
                        result = "Error: the arguments were not valid JSON."
                    } else if (args == null) {
                        // A mail with no sender settled. Nobody is asked about a call that cannot run.
                        result = "Error: ${settled.exceptionOrNull()?.message}"
                        step = step.copy(status = "failed", result = result)
                    } else {
                        var allowed = true
                        var decision = ""
                        var answer = Answer.No
                        if (registry.perm(def) == "ask" && interactive && prefs.value.autoMode && !app.caboose.mail.MailHub.mustAsk(ctx, def.name, args)) {
                            decision = "auto"
                        } else if (registry.perm(def) == "ask" && !interactive) {
                            allowed = false; decision = "skipped"; answer = Answer.CannotAsk
                        } else if (registry.perm(def) == "ask" && def.name != app.caboose.browser.BrowserTools.OPEN) {
                            step = step.copy(status = "waiting"); steps[steps.lastIndex] = step; emit(AgentEvent.Steps(steps.toList()))
                            val d = CompletableDeferred<Boolean>()
                            val gate = AgentEvent.Gate(step, summarize(def.label, args), d, def.name)
                            allowed = Gates.ask(gate) { emit(gate); ScreenLane.question(conversationId, true) }; answer = gate.answer
                            ScreenLane.question(conversationId, false)
                            // The time a person takes to answer is not the time the step took.
                            t0 = System.currentTimeMillis()
                            // The UI writes "auto" only for classes GateRule allows, so a changed permission means "always".
                            decision = if (!allowed) "skipped" else if (registry.perm(def) == "auto") "always" else "once"
                        }
                        if (!allowed) {
                            step = step.copy(status = "denied", result = answer.line, decision = decision)
                            result = answer.told
                        } else {
                            step = step.copy(status = "running", decision = decision); steps[steps.lastIndex] = step; emit(AgentEvent.Steps(steps.toList()))
                            result = try {
                                val r = def.run(args, registry.env(if (elsewhere) usual.chatModel else useModel, { line -> steps[steps.lastIndex] = steps.last().copy(result = line); emit(AgentEvent.Steps(steps.toList())) }, ledger, offered, attended = action != Action.Scheduled && action != Action.Background) { emit(it) })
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
                maxRounds = maxOf(maxRounds, ScreenLane.rounds(c.name, budget.ctx, budget.toolResultChars), app.caboose.browser.BrowserTools.rounds(c.name, budget.ctx, budget.toolResultChars))
                var shown = capResult(result, budget.toolResultChars)
                if (def != null && step.status == "done") {
                    skillOk += def.name
                    if (def.name == SkillTool.NAME && skillRepo != null) SkillSessions.parseLoad(result)?.let { (n, _) ->
                        val f = skillSes.content(skillRepo, n)
                        if (f != null) {
                            val acts = kit.defs.filter { it.risk != "read" && it.name != SkillTool.NAME }.associate { it.name to listOf(it.label) }
                            skillNamed += SkillGuard.named(f.body, f.allowedTools, acts)
                            shown += SkillGuard.loadNote(SkillGuard.pending(skillNamed.toList(), skillOk))
                        }
                    }
                }
                msgs += buildJsonObject { put("role", "tool"); put("tool_call_id", c.id); put("content", shown) }
            }
            if (sendTools != null) sendTools = kit.next()
        }
        if (!answered) {
            val apart = if (spoke) "\n\n" else ""; var gap = apart; var shown = 0
            Closing.run(rh, useModel, msgs, sendTools, session, pick.intent, budget.maxOut, steps) { ev ->
                if (ev is ChatEvent.Delta) { emit(AgentEvent.Text(gap + ev.text)); shown += gap.length + ev.text.length; gap = "" }
                else if (ev is ChatEvent.Unsaid) { emit(AgentEvent.Unsay(shown)); shown = 0; gap = apart } else if (ev is ChatEvent.Done) { served = ev.model ?: served; finish = ev.finish }
            }
        }
        val miss = SkillGuard.pending(skillNamed.toList(), skillOk)
        if (miss.isNotEmpty()) emit(AgentEvent.Text(SkillGuard.correction(miss)))
        if (!temporary) firstUsage?.let { Telemetry.last.value = TurnStats(served ?: useModel, it.prompt, it.cached, it.completion, kit.defs.size, budget.tier, System.currentTimeMillis(), if (kit.added.isNotEmpty()) SensorPlan.MODEL else sensed.by) }
        if (skillRepo != null) {
            SkillTurns.record(skillRepo, skillSes.tracker.onTurnEnd(steps.size, steps.any { it.status == "failed" }))
            if (skillSes.useIds.isNotEmpty() && !skillSes.test) SkillCheckWorker.idle(ctx)
        }
        ScreenLane.answered(conversationId)
        emit(AgentEvent.Finished(served, useModel, Fault.cut(finish)))
        // Past the threshold: compact after the answer is out, so nobody waits for it.
        if (action == Action.Main && budget.overCompactPoint(est())) ContextEngine.scope.launch { runCatching { engine.compact(conversationId, budget) } }
    }

    /** Asks again for one declined call and runs it if allowed. Returns the step as it ended. */
    suspend fun rerun(step: ToolStep, ask: suspend (AgentEvent.Gate) -> Unit): ToolStep {
        val def = registry.all().firstOrNull { it.label == step.name }
        if (def == null || !registry.enabled(def) || registry.perm(def) == "off") return step.copy(status = "failed", result = "Tool is not available.")
        val given = runCatching { Json.parseToJsonElement(step.args.ifBlank { "{}" }).jsonObject }.getOrNull() ?: return step.copy(status = "failed", result = "Bad arguments.")
        val args = runCatching { app.caboose.mail.MailHub.pin(ctx, def.name, given) }.getOrElse { return step.copy(status = "failed", result = "Error: ${it.message}") }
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
        "calendar.add" -> "Add \"${a["title"]?.jsonPrimitive?.contentOrNull}\" on ${ToolNames.time(a["start"]?.jsonPrimitive?.contentOrNull)}"
        "alarm.set" -> "Set an alarm for ${a["hour_n"]}:${a["minute_n"]?.jsonPrimitive?.content?.padStart(2, '0')}"
        "timer.set" -> "Start a ${ToolNames.duration(a["seconds_n"]?.jsonPrimitive?.intOrNull ?: 0)} timer"
        "message.draft" -> "Draft a text to ${a["to"]?.jsonPrimitive?.contentOrNull}"
        "maps.open" -> (a["to"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() })?.let { "Open the maps app with the way to $it" } ?: "Look for ${a["search"]?.jsonPrimitive?.contentOrNull} in the maps app"
        "phone.open" -> "Open ${a["url"]?.jsonPrimitive?.contentOrNull}"
        "email.send", "email.draft", "email.watch" -> app.caboose.mail.MailHub.summary(ctx, label, a)
        else -> ToolNames.ask(label, a)
    }
}
