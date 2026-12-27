package app.caboose.ui

import android.content.Context
import app.caboose.agent.*
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.SavedSteps
import app.caboose.net.Decide
import app.caboose.net.told
import app.caboose.realtime.*
import app.caboose.speech.PhoneEar
import app.caboose.speech.Who
import app.caboose.speech.WhoHears
import app.caboose.turns.Away
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject

/** How a realtime Live ended, when it did not end by End. Each is a line on the screen, then the loop goes on. */
enum class RtSwitch(val line: String) {
    /** It never opened. */
    NotStarted("Talk anytime did not start, so Live goes one at a time."),
    /** It dropped twice, or gave no answer twice. */
    Dropped("Talk anytime stopped, so Live goes one at a time."),
    /** Look was turned on, and the model reads no pictures. */
    Looks("Live goes one at a time, so it can see."),
    /** The prompt and tools leave no room in its window. Said by nobody: the loop simply runs. */
    NoRoom(""),
}

/**
 * Live through a realtime model: one session that hears and speaks, with the chat's prompt, tools and gate. It writes into the same flows
 * of [LiveVm] as the loop, so the screen stays one. Returns why the loop has to take over.
 */
internal class LiveRealtime(private val vm: LiveVm, private val ctx: Context, private val route: RtRoute, private val db: AppDb, private val agent: Agent, private val temporary: Boolean, private val inChat: Boolean, private val level: MutableStateFlow<Float>) {
    private val setup = RtSetup(ctx, db, agent, temporary)
    private val dao get() = db.dao()
    /** What the tools of the turn that is answered now did. */
    private val turnSteps = mutableListOf<ToolStep>()
    /** What the chat model answered in this turn. */
    private val answers = mutableListOf<String>()
    private var plan: RtPlan? = null
    /** Why the last answer did not come, as the screen says it now. */
    private var lost = ""
    /** The session that runs now can be talked to. */
    @Volatile private var opened = false
    /** The rows of the person's words of the saved turns, by the turn's key, for words that are written down only after it. */
    private val userRows = HashMap<String, Long>()
    /** The session that runs now: whether a tap speaks over its answer changes when a headset comes or goes. */
    @Volatile private var current: RtSession? = null

    suspend fun run(): RtSwitch {
        var again = false
        while (true) {
            val chat = vm.chatId()
            val p = setup.plan(route, chat, transcriber()) ?: return RtSwitch.NoRoom
            plan = p
            if (!vm.muted.value) vm.phase.value = LivePhase.Starting
            vm.warm(p.system)
            vm.realtimeModel.value = route.model.name.ifBlank { route.model.id }
            val end = session(p, chat)
            when (end) {
                null -> return RtSwitch.Looks
                is RtEnd.Refused -> if (!again) { RtRoutes.refuse(route, end.status, end.code); return RtSwitch.NotStarted } else return RtSwitch.Dropped
                is RtEnd.Stopped -> return RtSwitch.Dropped
                RtEnd.Dropped, RtEnd.Closed -> if (again) return RtSwitch.Dropped
            }
            // One new session goes on with what was said so far. A second fault is the end of realtime for this Live.
            again = true
        }
    }

    private fun transcriber(): String? {
        val s = vm.prefs.value
        return Jobs.use(s, ModelJob.Stt, Catalog.lists.value)?.takeIf { it.server.id == route.server.id && it.model.isNotBlank() }?.model
    }

    /** Null when Look was turned on and the model reads no pictures. */
    private suspend fun session(p: RtPlan, chat: String): RtEnd? = coroutineScope {
        opened = false
        val call = RtCallAudio(ctx)
        val mic = RtMic(call)
        val player = RtPlayer()
        vm.waits.starts()
        val loading = launch { vm.waits.loads(route.server, route.model.id, LiveWait.VOICE) }
        val levels = launch { kotlinx.coroutines.flow.combine(mic.level, player.level) { a, b -> maxOf(a, b) }.collect { level.value = it } }
        val host = object : RtHost {
            override suspend fun tail(): String = RtSetup.tail(here = app.caboose.place.TownNow.line(ctx, chat))
            override suspend fun run(calls: List<RtCall>): List<Pair<String, String>> = calls.map { c -> c.callId to call(p, c) }
            override suspend fun saved(turn: RtTurn) = save(turn, p)
            override suspend fun reheard(key: String, user: String) = rewrite(key, user)
            override fun changed(talk: RtTalk, playing: Boolean) { show(talk, playing); vm.speakOver.value = current?.takeIf { it.tapToSpeak }?.let { it::interrupt } }
            override fun muted() = vm.muted.value
            override suspend fun loads() = RtProbe.loads(app.caboose.net.Rh(route.server).page(), route.model.id)
            // Only Parakeet, where it is the one that hears today: the sound stays on this phone.
            override suspend fun write(pcm: ByteArray): String = if (WhoHears.now(vm.prefs.value).firstOrNull() != Who.Phone) "" else
                PhoneEar.hear(wav(pcm, p))
            private suspend fun scores(q: JsonObject, state: JsonObject, ms: Long) = Decide.of(vm.prefs.value).scores(q, state, ms, "interactive")
            private suspend fun word(name: String, q: String, data: String, ms: Long) = vm.prefs.value.let { s ->
                Decide(s.of(ModelJob.Chat), null).word(Router.pick(Action.Background, s, "").model, q, data, ms, "$chat.$name", "interactive")
            }
            override suspend fun owes(person: String, answer: String) = RtOwes.ask(person, answer, ::scores) { q, data, ms -> word("owes", q, data, ms) }
            // Whoever writes down the person's words in Live one at a time does it here too.
            override suspend fun meant(calls: List<RtCall>, pcm: ByteArray) =
                RtMeant.ask(calls.mapNotNull { RtSetup.question(it.arguments) }.joinToString(" "), WhoHears.hear(vm.prefs, wav(pcm, p)) {}, ::scores) { q, data, ms -> word("meant", q, data, ms) }
        }
        val session = RtSession(route.server.url, route.server.key, route.model.id, p.config.copy(interrupt = call.headset), mic, player, host,
            path = RtProbe.realtimePath(route.server.path(ModelJob.Chat)))
        current = session
        // Look needs a model that reads pictures. Where the list does not say so, the loop takes over.
        val looks = if (route.model.vision == true) null else async { vm.look.state.map { it.camera }.first { it } }
        try {
            val ran = async { session.run() }
            if (looks == null) ran.await() else kotlinx.coroutines.selects.select<RtEnd?> {
                ran.onAwait { it }
                looks.onAwait { ran.cancel(); null }
            }
        } finally {
            current = null; vm.speakOver.value = null
            levels.cancel(); loading.cancel(); vm.waits.over(); looks?.cancel(); player.close(); call.close(); level.value = 0f
        }
    }

    private fun wav(pcm: ByteArray, p: RtPlan) = app.caboose.audio.pcmToWav(app.caboose.audio.Pcm.resample(pcm, p.config.rate, 16_000), 16_000)

    private suspend fun call(p: RtPlan, c: RtCall): String {
        val id = vm.chatId(vm.heard.value, p.system)
        return if (RtSetup.asks(c)) ask(p, id, c) else RtSetup.ONLY_ASK
    }

    /** The chat model answers with every tool of the chat. Its steps show as the turn's own, and its gate is the same. */
    private suspend fun ask(p: RtPlan, id: String, c: RtCall): String {
        val question = RtSetup.question(c.arguments) ?: return "Error: say the question in the argument question."
        vm.phase.value = LivePhase.Thinking
        vm.warmed(); vm.waits.starts()
        val before = turnSteps.toList()
        return try { coroutineScope {
            val s = vm.prefs.value; val loading = launch { vm.waits.loads(s.of(ModelJob.Chat), s.chatModel, LiveWait.CHAT) }
            // Its links are judged already, by what its tools said.
            setup.ask(p, id, question, inChat, c.person, c.heard) { ev ->
                vm.waits.hears(ev)
                when (ev) {
                    is AgentEvent.Steps -> { turnSteps.clear(); turnSteps += before + ev.steps; vm.steps.value = turnSteps.toList(); vm.gate.update { g -> g?.takeUnless { it.decide.isCompleted } } }
                    is AgentEvent.Gate -> { vm.gate.value = GateReq(ev.step, ev.summary, ev.decide, ev.tool, ev.yes, ev.picks, ev.saves, ev.own, secret = ev.secret); Away.ask(ev, Away.front.map { !it }, id, temporary, live = true) }
                    is AgentEvent.Card -> dao.insert(Message(conversationId = id, role = "system", content = ev.stored ?: UiShow.textCard(ev.fallback.orEmpty()), createdAt = System.currentTimeMillis(), kind = "ui"))
                    is AgentEvent.Doc -> dao.insert(ev.card.row(id, System.currentTimeMillis()))
                    is AgentEvent.Image, is AgentEvent.Clip, is AgentEvent.Remembered, is AgentEvent.MayRemember, is AgentEvent.Events, is AgentEvent.AtComputer, is AgentEvent.Bill, is AgentEvent.Letter, is AgentEvent.Offer, is AgentEvent.SelfHelp -> MadeRows.row(ev, id, System.currentTimeMillis())?.let { dao.insert(it) }
                    else -> {}
                }
            }.also { answers += it; loading.cancel() }
        } } catch (e: CancellationException) { throw e } catch (e: Exception) { "Error: the chat model did not answer. ${e.told("")}".trim() }
        finally { vm.gate.value = null; vm.waits.over() }
    }

    private suspend fun save(t: RtTurn, p: RtPlan) {
        val id = vm.chatId(t.user, p.system)
        val now = System.currentTimeMillis()
        val row = dao.insert(Message(conversationId = id, role = "user", content = t.user, createdAt = now))
        if (t.key.isNotEmpty()) userRows[t.key] = row
        if (t.assistant.isNotBlank()) {
            val said = AnswerLinks.of(t.assistant) { FoundLinks.inChat(db, id, vm.prefs.value.instructions, turnSteps.toList(), read = answers.toList()) }
            val answerId = dao.insert(Message(conversationId = id, role = "assistant", content = said, createdAt = now, toolJson = SavedSteps.encode(turnSteps.toList())))
            if (!temporary) vm.seenAnswer(id, answerId)
        }
        dao.conversation(id)?.let { dao.upsert(it.copy(updatedAt = now)) }
        vm.savedTurns++
        turnSteps.clear(); answers.clear()
    }

    private suspend fun rewrite(key: String, user: String) {
        val row = userRows[key]?.let { dao.message(it) } ?: return
        dao.update(row.copy(content = user))
        if (vm.heard.value.isEmpty() || vm.heard.value == RtTalk.SPOKEN) vm.heard.value = user
    }

    private fun show(talk: RtTalk, playing: Boolean) {
        if (talk.ready) { RtRoutes.opened(route); if (!opened) { opened = true; vm.waits.over() } }
        RtProbe.lostLine(talk.lost).let { if (it != lost) { lost = it; vm.wait.value = it } }
        // The last words stay on the screen until the next turn has some.
        val question = talk.question
        if (question.isNotEmpty() && question != vm.heard.value) { vm.heard.value = question; if (talk.said.isEmpty()) { vm.said.value = ""; vm.saying.value = ""; vm.steps.value = emptyList() } }
        if (talk.said.isNotEmpty()) { vm.said.value = talk.said; vm.saying.value = lastWords(talk.said, CAPTION_CHARS) }
        vm.phase.value = when { talk.asking -> LivePhase.Thinking; playing -> LivePhase.Speaking; talk.answering -> LivePhase.Thinking; !talk.ready -> LivePhase.Starting; else -> LivePhase.Listening }
    }

    companion object {
        private const val CAPTION_CHARS = 180
    }
}
