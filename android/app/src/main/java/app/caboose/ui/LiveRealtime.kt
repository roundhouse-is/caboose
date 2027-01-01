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
internal class LiveRealtime(private val vm: LiveVm, private val ctx: Context, private val route: RtRoute, private val db: AppDb, private val agent: Agent, private val temporary: Boolean, private val inChat: Boolean, /** Takes what tells the loudness that is heard now, null when the session ends. */ private val hears: ((() -> Float)?) -> Unit) {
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

    /** Answers of the chat model that go on when their session is gone, because their card waits for the person. */
    private lateinit var lasting: CoroutineScope
    private val orphans = mutableListOf<Deferred<String>>()

    suspend fun run(): RtSwitch = coroutineScope {
        lasting = this
        val calls = launch { app.caboose.audio.PhoneCall.on(ctx).collect { if (it) vm.cards.asks.lost() else vm.cards.asks.back() } }
        try { drive() } finally { calls.cancel(); orphans.forEach { it.cancel() } }
    }

    /** A card outlives its session: until it is answered the phone asks and listens by itself, and what came of it is said and kept. */
    private suspend fun settle(chat: String) {
        val open = orphans.toList(); orphans.clear()
        vm.cards.mouth = vm::tell; vm.cards.aside = { words -> beside(words, vm::tell) }
        coroutineScope {
            val ear = launch { vm.answers() }
            vm.cards.asks.back()
            try { open.forEach { job -> val said = try { job.await() } catch (e: CancellationException) { currentCoroutineContext().ensureActive(); "" }
                if (said.isNotBlank()) { val words = RtSetup.aloud(said, turnSteps.toList()); dao.insert(Message(conversationId = chat, role = "assistant", content = words, createdAt = System.currentTimeMillis(), toolJson = SavedSteps.encode(vm.cards.now(turnSteps.toList())))); vm.savedTurns++; vm.tell(words) } }
                // One that something else asked, which has no session to go back to either.
                vm.cards.asks.open.first { !it } }
            finally { ear.cancel() }
        }
        turnSteps.clear(); answers.clear()
    }

    /** Something else that was said while a card waits: the chat model answers it beside, and [say] says it. */
    private suspend fun beside(words: String, say: suspend (String) -> Boolean) {
        val p = plan ?: return; val id = vm.chatId(words, p.system); val now = System.currentTimeMillis()
        dao.insert(Message(conversationId = id, role = "user", content = words, createdAt = now))
        val said = RtSetup.aloud(ask(p, id, words, null, words), turnSteps.toList())
        if (said.isBlank()) return
        dao.insert(Message(conversationId = id, role = "assistant", content = said, createdAt = System.currentTimeMillis())); vm.savedTurns++
        say(said)
    }

    private suspend fun drive(): RtSwitch {
        var again = false
        while (true) {
            val chat = vm.chatId()
            val p = setup.plan(route, chat, transcriber()) ?: return RtSwitch.NoRoom
            plan = p
            if (!vm.muted.value) vm.phase.value = LivePhase.Starting
            vm.warm(p.system)
            vm.realtimeModel.value = route.model.name.ifBlank { route.model.id }
            val end = try { session(p, chat) } finally { vm.cards.session = null }
            if (vm.cards.asks.open.value) { vm.waits.over(); settle(vm.chatId()) }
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
        /** Set while the app says something of its own through the player of the session, so that the guard knows the sound. */
        val told = java.util.concurrent.atomic.AtomicReference<CompletableDeferred<Unit>?>()
        /** The app says something in the place of the model, see [RtOut.Say]. */
        var own: Job? = null
        val sink = object : RtSink by player {
            override fun stop() { own?.cancel(); own = null; player.stop() }
            override var drained: () -> Unit = {}
                set(value) { field = value; player.drained = { value(); told.getAndSet(null)?.complete(Unit); vm.cards.asks.sounded() } }
        }
        val say: suspend (String) -> Boolean = { words -> speak(words, player, told, p.config.rate) }
        val voice = say
        vm.cards.mouth = say; vm.cards.aside = { words -> beside(words, say) }; vm.cards.session = { player.playing }
        var spoke = false; var noises = 0; var counted = false
        vm.waits.starts()
        val loading = launch { vm.waits.loads(route.server, route.model.id, LiveWait.VOICE) }
        // While Caboose speaks, what the microphone hears is no part of its voice.
        hears { player.loud ?: if (vm.phase.value == LivePhase.Speaking) 0f else mic.level.value }
        val host = object : RtHost {
            override suspend fun tail(): String = RtSetup.tail(here = app.caboose.place.TownNow.line(ctx, chat))
            override suspend fun run(calls: List<RtCall>): List<Pair<String, String>> = calls.map { c -> c.callId to call(p, c) }
            override suspend fun saved(turn: RtTurn) = save(turn, p)
            override suspend fun reheard(key: String, user: String) = rewrite(key, user)
            override fun changed(talk: RtTalk, playing: Boolean) {
                if (talk.speaks != spoke) { spoke = talk.speaks; if (spoke) { counted = vm.cards.asks.open.value; if (counted) vm.cards.asks.began() } else if (counted && talk.noises > noises) vm.cards.asks.nothing() }
                noises = talk.noises
                show(talk, playing); vm.speakOver.value = current?.takeIf { it.tapToSpeak }?.let { it::interrupt } }
            override fun muted() = vm.muted.value
            override fun say(words: String) { val aloud = RtSetup.aloud(words, turnSteps.toList()); own?.cancel(); own = launch { voice(aloud) } }
            override suspend fun loads() = RtProbe.loads(app.caboose.net.Rh(route.server).page(), route.model.id)
            // Only Parakeet, where it is the one that hears today: the sound stays on this phone.
            override suspend fun write(pcm: ByteArray): String = if (WhoHears.now(vm.prefs.value).firstOrNull() != Who.Phone) "" else
                PhoneEar.hear(wav(pcm, p))
            private suspend fun scores(q: JsonObject, state: JsonObject, ms: Long) = Decide.of(vm.prefs.value).scores(q, state, ms, "interactive")
            private suspend fun word(name: String, q: String, data: String, ms: Long) = vm.prefs.value.let { s ->
                Decide(s.of(ModelJob.Chat), null).word(Router.pick(Action.Background, s, "").model, q, data, ms, "$chat.$name", "interactive")
            }
            override suspend fun owes(person: String, answer: String, claims: Boolean) = RtOwes.ask(person, answer, claims, ::scores) { q, data, ms -> word("owes", q, data, ms) }
            // Whoever writes down the person's words in Live one at a time does it here too.
            override suspend fun meant(calls: List<RtCall>, pcm: ByteArray): Meant {
                val asks = vm.cards.asks; val waits = asks.open.value
                // The sound begins a little before the words.
                val since = asks.now() - pcm.size * 1000L / (p.config.rate * 2) + app.caboose.realtime.TurnEar.LEAD * app.caboose.realtime.RtWire.PART_MS
                val words = try { WhoHears.hear(vm.prefs, wav(pcm, p)) {} } catch (e: CancellationException) { throw e } catch (e: Exception) { if (waits) asks.heard("", since); throw e }
                // While a card waits its words are for the card, and the voice model never gets them.
                if (waits || asks.open.value) { if (words.isNotBlank()) vm.heard.value = words; asks.heard(words, since); return Meant.NOTHING }
                val what = RtMeant.ask(calls.mapNotNull { RtSetup.question(it.arguments) }.joinToString(" "), words, ::scores) { q, data, ms -> word("meant", q, data, ms) }
                // What was changed already is told, and is what these words are about.
                return if (what != Meant.NOTHING && LiveMore.acts(turnSteps.toList())) Meant.MORE else what
            }
        }
        val session = RtSession(route.server.url, route.server.key, route.model.id, p.config.copy(interrupt = call.headset), mic, sink, host,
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
            if (vm.cards.asks.open.value) vm.cards.asks.lost()
            hears(null); loading.cancel(); vm.waits.over(); looks?.cancel(); player.close(); call.close()
        }
    }

    private fun wav(pcm: ByteArray, p: RtPlan) = app.caboose.audio.pcmToWav(app.caboose.audio.Pcm.resample(pcm, p.config.rate, 16_000), 16_000)

    private suspend fun call(p: RtPlan, c: RtCall): String {
        val id = vm.chatId(vm.heard.value, p.system)
        return if (RtSetup.asks(c)) ask(p, id, c) else RtSetup.ONLY_ASK
    }

    private fun stopTurn(turnId: Long): String {
        val stopped = turnSteps.map { CutStep.stopped(it) }
        turnSteps.clear(); turnSteps += stopped
        vm.steps.value = vm.steps.value.filterNot { it.status == "running" || it.status == "waiting" }
        vm.rich.finishStop(turnId)
        return "The user stopped that work. Do not say it is done."
    }

    /** The chat model answers with every tool of the chat. Its steps show as the turn's own, and its gate is the same. */
    private suspend fun ask(p: RtPlan, id: String, c: RtCall): String {
        val question = RtSetup.question(c.arguments) ?: return "Error: say the question in the argument question."
        vm.cards.undoes(c.heard.ifBlank { question })?.let { return it }
        val turnId = vm.rich.beginTurn()
        val stoppedByUser = java.util.concurrent.atomic.AtomicBoolean(false)
        val job = lasting.async { ask(p, id, question, c.person, c.heard, turnId) }
        vm.registerTurnCancel(turnId) { stoppedByUser.set(true); job.cancel() }
        return try {
            val answer = job.await()
            if (stoppedByUser.get()) stopTurn(turnId) else answer
        } catch (e: CancellationException) {
            if (stoppedByUser.get() && currentCoroutineContext().isActive) {
                stopTurn(turnId)
            } else {
                // The session went, or the person called it off. A card that waits is theirs to answer, and stays.
                if (vm.cards.asks.open.value && !job.isCancelled) orphans += job else { vm.rich.supersede(turnId); job.cancel() }
                throw e
            }
        } finally {
            vm.unregisterTurnCancel(turnId)
        }
    }

    /** Says [words] with the voice of the phone or the server, through the player of the session. True when they were heard to their end. */
    private suspend fun speak(words: String, player: RtPlayer, told: java.util.concurrent.atomic.AtomicReference<CompletableDeferred<Unit>?>, rate: Int): Boolean {
        vm.said.value = words; vm.saying.value = words; vm.tookBack.value = ""
        val maker = app.caboose.speech.WhoSpeaks.maker(vm.prefs, { app.caboose.audio.IcuNumbers.language(ctx, it, words) })
        val end = CompletableDeferred<Unit>()
        try {
            val clean = app.caboose.audio.Speakable.of(words); if (clean.isBlank()) return false
            val sounds = maker.make(clean).map { (pcm, from) -> app.caboose.audio.Pcm.resample(pcm, from, rate) }
            maker.check()
            // One write, so that the end of the sound is the end of the words.
            told.set(end); player.play(sounds.fold(ByteArray(0), ByteArray::plus)); end.await(); return maker.skipped == 0
        } catch (e: CancellationException) { if (told.compareAndSet(end, null)) player.stop(); throw e }
    }

    private suspend fun ask(p: RtPlan, id: String, question: String, person: String?, heard: String, turnId: Long = vm.rich.beginTurn()): String {
        vm.phase.value = LivePhase.Thinking
        vm.warmed(); vm.waits.starts()
        val before = turnSteps.toList()
        return try { coroutineScope {
            val s = vm.prefs.value; val loading = launch { vm.waits.loads(s.of(ModelJob.Chat), s.chatModel, LiveWait.CHAT) }
            // Its links are judged already, by what its tools said.
            setup.ask(p, id, question, inChat, person, heard) { ev ->
                vm.waits.hears(ev)
                when (ev) {
                    is AgentEvent.Steps -> if (vm.rich.acceptsTurn(turnId)) { turnSteps.clear(); turnSteps += before + ev.steps; vm.steps.value = turnSteps.toList(); vm.cards.stepped(ev.steps); vm.rich.onSteps(turnId, ev.steps) }
                    is AgentEvent.Gate -> { vm.cards.ask(ev); Away.ask(ev, Away.front.map { !it }, id, temporary, live = true) }
                    is AgentEvent.Card -> { dao.insert(Message(conversationId = id, role = "system", content = ev.stored ?: UiShow.textCard(ev.fallback.orEmpty()), createdAt = System.currentTimeMillis(), kind = "ui")); vm.rich.onCard(turnId, ev) }
                    is AgentEvent.Doc -> { dao.insert(ev.card.row(id, System.currentTimeMillis())); vm.rich.onDoc(turnId, ev.card) }
                    is AgentEvent.Image, is AgentEvent.Clip, is AgentEvent.Remembered, is AgentEvent.MayRemember, is AgentEvent.Events, is AgentEvent.AtComputer, is AgentEvent.Bill, is AgentEvent.Letter, is AgentEvent.Offer, is AgentEvent.SelfHelp, is AgentEvent.WatchDraft, is AgentEvent.WatchUpdate -> MadeRows.row(ev, id, System.currentTimeMillis())?.let { r ->
                        val row = r.copy(id = dao.insert(r))
                        if (ev is AgentEvent.Events) vm.cards.wrote(row, vm.steps.value)
                        when (ev) {
                            is AgentEvent.Image -> vm.rich.onImage(turnId, ev, row.id)
                            is AgentEvent.Bill -> vm.rich.onBill(turnId, ev.note, row)
                            is AgentEvent.Letter -> vm.rich.onLetter(turnId, ev.note, row)
                            else -> {}
                        }
                    }
                    else -> {}
                }
            }.also { answers += it; loading.cancel() }
        }        } catch (e: CancellationException) { throw e } catch (e: Exception) { "Error: the chat model did not answer. ${e.told("")}".trim() }
        finally { vm.waits.over() }
    }

    private suspend fun save(t: RtTurn, p: RtPlan) {
        val id = vm.chatId(t.user, p.system)
        val now = System.currentTimeMillis()
        val row = dao.insert(Message(conversationId = id, role = "user", content = t.user, createdAt = now))
        if (t.key.isNotEmpty()) userRows[t.key] = row
        if (t.assistant.isNotBlank()) {
            val said = AnswerLinks.of(if (t.app) RtSetup.aloud(t.assistant, turnSteps.toList()) else t.assistant) { FoundLinks.inChat(db, id, vm.prefs.value.instructions, turnSteps.toList(), read = answers.toList()) }
            val answerId = dao.insert(Message(conversationId = id, role = "assistant", content = said, createdAt = now, toolJson = SavedSteps.encode(vm.cards.now(turnSteps.toList()))))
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
        // The last words stay on the screen until the next turn has some, and the question of a card until the card is answered.
        val question = talk.question; val asks = vm.cards.asks.open.value
        if (!asks && question.isNotEmpty() && question != vm.heard.value) {
            if (!talk.asking) vm.rich.supersedeActive()
            vm.heard.value = question; vm.tookBack.value = ""; if (talk.said.isEmpty()) { vm.said.value = ""; vm.saying.value = ""; vm.steps.value = emptyList() }
        }
        if (!asks && talk.said.isNotEmpty()) { vm.said.value = talk.said; vm.saying.value = talk.said }
        vm.phase.value = when { asks && talk.ready -> if (playing) LivePhase.Speaking else LivePhase.Listening; talk.asking -> LivePhase.Thinking; playing -> LivePhase.Speaking; talk.answering -> LivePhase.Thinking; !talk.ready -> LivePhase.Starting; else -> LivePhase.Listening }
    }
}
