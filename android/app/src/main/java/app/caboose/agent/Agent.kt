package app.caboose.agent

import android.content.Context
import app.caboose.automation.ScreenLane
import app.caboose.calendar.CalendarAdd
import app.caboose.calendar.CalendarChange
import app.caboose.calendar.EventZones
import app.caboose.calendar.NothingToDo
import app.caboose.computer.PictureServer
import app.caboose.data.*
import app.caboose.docs.DocTool
import app.caboose.docs.DocMessage
import app.caboose.docs.DocRef
import app.caboose.documents.*
import app.caboose.folders.FolderTail
import app.caboose.folders.HealthChats
import app.caboose.folders.FolderTool
import app.caboose.folders.HealthWords
import app.caboose.place.PlaceTools
import app.caboose.remind.ReminderChange
import app.caboose.net.*
import kotlinx.coroutines.CompletableDeferred
import app.caboose.ui.splitDocs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import app.caboose.skills.*
import app.caboose.surfaces.Approvals

sealed interface AgentEvent {
    data class Text(val delta: String) : AgentEvent
    /** The last [chars] characters of the text were thinking and not a part of the answer. */
    data class Unsay(val chars: Int) : AgentEvent { fun from(text: StringBuilder) = text.setLength(maxOf(0, text.length - chars)) }
    data class Steps(val steps: List<ToolStep>) : AgentEvent
    /** Whether a spoken answer waits until it is whole, because it may have to be taken back, see [DoneCheck]. */
    data class Hold(val on: Boolean) : AgentEvent
    data class Gate(val step: ToolStep, val summary: String, val decide: CompletableDeferred<Boolean>, val tool: String = "", /** The words of the button that says yes. */ val yes: String = Approvals.YES, /** The events to add, which the person can change before the yes. */ val card: app.caboose.calendar.EventCard? = null, /** The tools that "Always for this tool" saves. */ val saves: List<String> = emptyList(), /** The card's own step tool name, for "Always for this tool". */ val own: String = "", /** The work at the computer that it is about, whose own card asks in the chat. */ val work: String = "", /** What the person types on the card before this can be allowed. */ val secret: app.caboose.computer.TypedSecret? = null, /** The other folder that the card of a sort offers. */ val other: app.caboose.computer.OtherFolder? = null, /** The call as the card shows it, where a spoken change can alter it. */ val call: app.caboose.asks.GateCall? = null) : AgentEvent {
        // Whatever answers the card, from then on nothing changes the call.
        init { if (call != null) decide.invokeOnCompletion { call.close() } }
        /** Only the card itself can say yes, because something has to be picked or typed on it. */
        val onCard get() = card?.state?.value?.ready == false || secret != null
        /** Something on the card is still missing. */
        val open get() = card?.state?.value?.ready == false || secret?.ready == false
        /** Why [decide] was completed with false. Set it first when that was not the user. */
        @Volatile var answer = Answer.No
    }
    /** Several pictures of one prompt come as [tiles], and [path] is empty then. */
    data class Image(val path: String, val prompt: String, val model: String, val made: String, val tiles: String? = null) : AgentEvent
    /** A clip that speaks [text], or the sound of a page, a file or an answer called [text]. [made] is set for the second, see [ReadOut.note]. */
    data class Clip(val path: String, val text: String, val made: String? = null) : AgentEvent
    /** A folder, for its card: one that asks whether to keep what was found, one that was asked, or what was noted in one, see [app.caboose.folders.FolderTool]. */
    data class Offer(val card: String, /** The call that noted something, which Undo on the card answers anew. */ val call: String = "", /** It belongs under the answer, as what the answer was read from. */ val late: Boolean = false) : AgentEvent
    /** A question for the plan card, where the person reads and starts it, see [Research.PLANNED]. */
    data class Plan(val question: String) : AgentEvent
    /** What the turn waits for, before there is anything else to show. */
    data class Working(val text: String) : AgentEvent
    /** The server has sent nothing for [app.caboose.net.Silence.AFTER], or, with false, it sends again. */
    data class Quiet(val silent: Boolean) : AgentEvent
    /** A fact that is not from the person waits for their word, see [Outside]. */
    data class MayRemember(val offer: MemoryOffer) : AgentEvent
    data class Remembered(val text: String) : AgentEvent
    /** Events that were added to the calendar, one on each line of [text] after the first. [made] is what undoing them needs, see [app.caboose.calendar.Written]. */
    data class Events(val text: String, val made: String) : AgentEvent
    /** What tools have said so far in this turn, for the file that keeps an unfinished answer. */
    data class Kept(val log: app.caboose.data.TurnLog) : AgentEvent
    /** A validated card to store, or [fallback] text to show instead of one. */
    data class Card(val stored: String?, val fallback: String?) : AgentEvent
    /** The whole answer so far in other words: what was a card in it has become one. */
    data class Reworded(val text: String) : AgentEvent
    /** A document as it is being written, for the screen. */
    data class Writing(val doc: app.caboose.documents.DocLive) : AgentEvent
    /** A document this answer wrote or changed. It comes last, also when the answer was stopped. */
    data class Doc(val card: DocCard) : AgentEvent
    /** The card of a bill, with the [file] it came in. The model is not told what is on it. */
    data class Bill(val note: app.caboose.bills.BillNote, val file: String?) : AgentEvent
    data class Letter(val note: app.caboose.letters.LetterNote, val file: String?) : AgentEvent
    /**
     * [model] is what the gateway says served the turn, [asked] the name the app asked for, [cut] why the answer is not whole. [asks]: a
     * scheduled run ended with an answer that only asks, so it waits for the person.
     */
    data class Finished(val model: String?, val asked: String = "", val cut: String? = null, val asks: Boolean = false) : AgentEvent
    /** The decision model judged that this turn needed a missing connection. */
    data class MissingConnection(val kind: app.caboose.connections.OfferKind) : AgentEvent
    /** The app drew its own state card from the same report that `app_status` returned. */
    data class SelfHelp(val card: String) : AgentEvent
    /** A watch draft card the shop tool made, drawn under the answer. */
    data class ShopDraft(val note: app.caboose.shop.ShopDraftNote) : AgentEvent
    /** Something that goes on at the person's computer. Its card follows it, see [app.caboose.computer.JobNote]. */
    data class AtComputer(val note: app.caboose.computer.JobNote) : AgentEvent
    /** What a page at the computer at [address] showed last: with a [note] it asked for a password that the phone cannot take there, without one it did not ask. */
    data class SignIn(val address: String, val note: app.caboose.computer.SignInNote? = null) : AgentEvent
    /** A listing check card the shop tool made. */
    data class ShopListing(val note: app.caboose.shop.ShopListingNote) : AgentEvent
    /** A gift ideas card the shop tool made. */
    data class ShopIdeas(val note: app.caboose.shop.ShopIdeasNote) : AgentEvent
    /** A standing watch draft or Auto mode / Always receipt card, drawn under the answer. */
    data class WatchDraft(val note: app.caboose.watch.WatchDraftNote) : AgentEvent
    /** A verified standing watch update card, drawn in the watch's chat. */
    data class WatchUpdate(val note: app.caboose.watch.WatchUpdateNote) : AgentEvent
}

/** The routing session of one turn and whether its one same-sign retry was used. */
private class TurnRoute(val base: String) {
    var at = base
    var tried = false
}

/** An answer that only asked, as it was when the run tried again. */
private class Asked(val text: String, val served: String?, val finish: String?)

/** The turn loop: stream the model, run tools (asking first when required), feed results back. */
class Agent(
    private val ctx: Context,
    private val db: AppDb = AppDb.get(ctx),
    private val temporary: Boolean = false,
    private val tempDir: java.io.File? = null,
    private val tempSwitches: (() -> TempChatSwitches)? = null,
    private val redactor: RedactionSession? = null,
) {
    internal fun filesDir(): java.io.File = TempChat.mediaDir(ctx.filesDir, tempDir)
    private val prefs = Prefs.get(ctx)
    private val effectiveSwitches: (() -> TempChatSwitches)? =
        if (temporary) ({ tempSwitches?.invoke() ?: TempChatPrivacy.forChat(prefs.value) }) else null
    private val registry = ToolRegistry(ctx, db, temporary, tempDir, effectiveSwitches, redactor)
    /** Nothing of this chat outlives it, so it cannot hold work that runs on later. */
    private val passing = temporary || tempDir != null
    fun registry() = registry

    private val engine = ContextEngine(ctx, db, temporary, effectiveSwitches)
    /** The window each chat was last sent with, so a switch to one with less room compacts first. Not kept across restarts: the 85% rule still guards the send. */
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
        /** A Live turn in a chat the user also types in. It gets the tools of that chat, so that the server can use what it has read before. */
        inChat: Boolean = false,
        /** A spoken Live turn of the loop: its transcript came from speech recognition and the answer is read aloud. */
        spoken: Boolean = false,
        /** Takes the one more try of a scheduled run. False when it was used, also before a restart. */
        again: suspend () -> Boolean = { false },
        /** Where the turn goes on when it was stopped before, and where it writes its steps. */
        book: StepBook? = null,
        emit: suspend (AgentEvent) -> Unit,
    ) {
        val docs = DocTurn(db.documents(), conversationId, DocAgain.take(conversationId), { DocPictures.of(db.dao().messagesOnce(conversationId)) })
        val go: suspend () -> Unit = {
            var log: KeptLog? = null
            // However it ends: an answer that was cut off keeps what its tools said.
            try { turn(conversationId, history, lastUser, useTools, model, interactive, action, only, server, inChat, spoken, docs, { log = it }, emit, again = again, book = book) } finally { withContext(NonCancellable) { log?.save(); docs.close(emit) } }
        }
        // Only a person stops a chat turn. The system ending a scheduled run says nothing about the skill it used.
        if (temporary || (action != Action.Main && action != Action.Live)) go()
        else SkillTurns.guard(conversationId, { SkillRuntime.repo(ctx) }, { if (!SkillSessions.of(conversationId).test) SkillCheckWorker.idle(ctx) }, go)
    }

    /** Lets the model read what the next message of this chat will start with, see [WarmUp]. It is the code of a turn up to the first request, and it only reads. */
    suspend fun warm(conversationId: String, history: List<Message>) = warm(conversationId, history, Action.Main, false)
    /** The same for a turn of Live. [sys]: the prompt that a chat which is not there yet will begin with. */
    suspend fun warm(conversationId: String, history: List<Message>, action: Action, inChat: Boolean, sys: String = "") =
        turn(conversationId, history, null, true, null, true, action, null, null, inChat, false, DocTurn(db.documents(), conversationId), {}, {}, warm = true, begins = sys)

    /** How a tool call went. [since]: when it began to run, after the answer of the user. [dropped]: an unasked change-making call was skipped silently. */
    private class Used(val step: ToolStep, val result: String, val since: Long, val dropped: Boolean = false, /** See [ToolEnv.answer]. */ val answer: String = "", val pictures: List<KeptToolPicture> = emptyList(), /** What ran, after the card. */ val args: JsonObject? = null, /** See [MovedTimes]. */ val moved: Map<Int, Int> = emptyMap())

    private suspend fun checkAsked(
        def: ToolDef,
        lastText: String,
        history: List<Message>,
        summary: String,
        unrestrained: Boolean,
        usual: Settings,
        s: Settings,
        session: String,
    ): Boolean {
        if (def.defaultPerm != "ask" || lastText.isBlank()) return true
        val previous = history.lastOrNull { it.role == "assistant" && it.content.isNotBlank() }?.content.orEmpty()
        return AskCheck.allow(
            message = lastText,
            previous = previous,
            tool = ToolNames.plain(def.label),
            summary = summary,
            unrestrained = unrestrained,
            decide = { q, st, ms -> Decide.of(usual).scores(q, st, ms, "interactive") },
            word = { q, data, ms -> Decide(s.of(ModelJob.Chat), null).word(Router.pick(Action.Background, usual, "").model, q, data, ms, "$session.ask", "interactive") },
        )
    }

    private suspend fun turn(
        conversationId: String, stored: List<Message>, lastUser: JsonElement?, useTools: Boolean, model: String?, interactive: Boolean, action: Action, only: Set<String>?, server: String?, inChat: Boolean, spoken: Boolean, docs: DocTurn, begun: (KeptLog) -> Unit, emit: suspend (AgentEvent) -> Unit, warm: Boolean = false, again: suspend () -> Boolean = { false }, book: StepBook? = null, begins: String = "",
    ) {
        Turn(conversationId, stored, lastUser, useTools, model, interactive, action, only, server, inChat, spoken, docs, begun, emit, warm, again, book, begins).runTurn()
    }

    /** One turn and the state its steps share. Each step is its own method, so none reaches the size limit of one JVM method. */
    private inner class Turn(
        private val conversationId: String,
        private val stored: List<Message>,
        private val lastUser: JsonElement?,
        private val useTools: Boolean,
        private val model: String?,
        private val interactive: Boolean,
        private val action: Action,
        private val only: Set<String>?,
        private val server: String?,
        private val inChat: Boolean,
        private val spoken: Boolean,
        private val docs: DocTurn,
        private val begun: (KeptLog) -> Unit,
        private val out: suspend (AgentEvent) -> Unit,
        private val warm: Boolean,
        private val again: suspend () -> Boolean,
        private val book: StepBook?,
        private val begins: String,
    ) {
        private lateinit var usual: Settings
        private val moved = ReminderChange.Moved()
        private lateinit var s: Settings
        private var elsewhere = false
        private lateinit var rh: Rh
        private lateinit var dao: ChatDao
        private var conv: Conversation? = null
        private var wantsImage = false
        private lateinit var pick: Pick
        private var useModel = ""
        private var toolsState: Tri = Tri.No
        private var list: SavedList? = null
        private var protocol = false
        private var home = false
        private var prof: RhModel? = null
        private var unrestrained = false
        private var decider: String? = null
        private var oneOff = false
        private var gated = false
        private var ctxWindow = 0
        private lateinit var budget: Budget
        private lateinit var history: List<Message>
        private var broken: GoOn.Broken? = null
        private lateinit var session: String
        private lateinit var route: TurnRoute
        private lateinit var ledger: String
        private lateinit var userTexts: List<String>
        private var folderText = ""
        private lateinit var capsNow: Caps
        private var skillsOn = false
        private var lane: List<ToolDef> = emptyList()
        private lateinit var files: List<DocRef>
        private lateinit var made: DocsOf
        private lateinit var offered: List<ToolDef>
        private lateinit var usable: List<ToolDef>
        private var notForMe: List<app.caboose.notforme.NotForMe.Place> = emptyList()
        private lateinit var sensed: SensorPlan
        private var overhead = 0
        private lateinit var kit: ToolKit
        private lateinit var strict: StrictWire
        private val listed: ToolKit by lazy { ToolKit(usable, budget, emptySet()) { registry.spec(it, budget.tier) } }
        private lateinit var skillBudget: SkillBudget
        private var skillRepo: SkillRepo? = null
        private var starting: SkillStart? = null
        private var sys = ""
        private lateinit var live: List<Message>
        private lateinit var log: KeptLog
        private var cut = false
        private var plain = false
        private var plainFor = 0
        private lateinit var skillSes: SkillSession
        private var photos = false
        /** The server did not take a request with pictures of a service, so this turn goes on without them. */
        private var refusedPictures = false
        private lateinit var found: DocTool.Found
        private lateinit var folders: FolderTail
        /** The newest message has a picture or file of its own. */
        private var hasFile = false
        private var explainGuide: String? = null
        private var notForMeTail = ""
        private var peopleTail = ""
        private var expiryTail = ""
        private lateinit var msgs: MutableList<JsonElement>
        private var baseSize = 0
        private var recovered = false
        private var toolsDropped = false
        private var textNudged = false
        private lateinit var steps: MutableList<ToolStep>
        private lateinit var cards: UiShow.Turn
        private lateinit var net: CardNet
        private var served: String? = null
        private var sendTools: JsonArray? = null
        private var protocolFails = 0
        private val skillNamed = LinkedHashSet<String>()
        private val skillOk = HashSet<String>()
        private var round = 0
        private var maxRounds = 0
        private var firstUsage: ChatEvent.Usage? = null
        private var firstEst: Int? = null
        private val said = Said()
        private var answered = false
        private var finish: String? = null
        private lateinit var first: FirstTool
        private var text = StringBuilder()
        private var thought = StringBuilder()
        private var calls: List<ToolCall> = emptyList()
        private var wrote: String? = null
        /** A tool ran that may have changed, sent, paid or shown something. */
        private var touched = false
        /** A call was given back because of its time, see [ClockWords]. */
        private var timed = false
        /** A reminder was given back because of its day, see [DayWords]. */
        private var dayed = false
        private var timeless = false
        /** The acts that went back because a day or a time did not fit, each once, see [ActCheck]. */
        private val sentBack = mutableMapOf<String, Int>()
        /** Only the first look at the calendar is held to the day in the words: a later one may be for another day. */
        private var looked = false
        /** What the look at the calendar could not see, see [ToolEnv.unseen]. */
        private var unseen = ""
        /** A tool ran that may have changed, sent or made something. */
        private var did = false
        /** The answer said that something is done and nothing was, see [DoneCheck]. */
        private var claimed = false
        /** The answer went back because nobody had looked, see [DoneCheck.LOOK]. */
        private var unread = false
        /** The last line of an answer that said it again: what of it is not so. */
        private var amiss = ""
        /** What the calls of this turn that set, changed or sent something were for, see [DueDay]. Null for one without a day. */
        private val dues = ArrayList<DueDay.Set?>()
        /** Local times of reminders set or confirmed in this turn, to catch a contradicted AM/PM. */
        private val reminderTimes = ArrayList<java.time.LocalTime>()
        /** The times that were changed on the cards of this turn. */
        private val retimed = HashMap<Int, Int>()
        /** What the person wants, asked while the model begins, and only while the voice waits for it. */
        private var wish: Deferred<Boolean?>? = null
        /** They want an answer in words, so nothing in it can be a false claim. */
        private var onlyWords = false
        /** The voice waits, see [AgentEvent.Hold]. */
        private var held = false
        /** The first sentence of an answer that still comes, asked about where no decision model said what the person wants. */
        private var firstWords: Deferred<Boolean>? = null
        /** An answer that goes on with one that was cut is judged as a whole, against the question it began with. */
        private val onward by lazy { GoOn.begun(history) }
        private val questionAt by lazy { history.take(onward.at + 1).count { it.role == "user" } - 1 }
        private fun stepsOf(m: Message?): List<ToolStep> = m?.toolJson?.let { j -> runCatching { Json.decodeFromString<List<ToolStep>>(j) }.getOrNull() }.orEmpty()
        private val stepsBefore by lazy { history.flatMap(::stepsOf) }
        private val saidBefore by lazy { DoneCheck.before(userTexts.getOrNull(questionAt - 1 - if (spoken) DoneCheck.open(history.dropLast(1)).size else 0).orEmpty(), history.take(onward.at.coerceAtLeast(0)).lastOrNull { it.role == "assistant" && it.kind == "text" && it.content.isNotBlank() }?.content.orEmpty()) }
        private val changedBefore by lazy { DoneCheck.changed(stepsBefore) }
        /** A card, a picture or the like came, see [RunCheck.shows]. */
        private var drew = false
        private var asks = false
        /** The first answer of a run that tries once more. */
        private var asked: Asked? = null
        /** Every event of the turn passes here. */
        private val emit: suspend (AgentEvent) -> Unit = { ev -> if (RunCheck.shows(ev)) drew = true; out(ev) }

        suspend fun runTurn() {
            if (!prepare()) return
            if (!start()) return
            build()
            coroutineScope {
                asking = this
                if (spoken && tooled()) {
                    hold(true)
                    wish = async { wants() }
                }
                try { loop() } finally { asking = null; wish?.cancel(); firstWords?.cancel(); soon?.cancel() }
            }
            finishTurn()
        }

        private suspend fun prepare(): Boolean {
            usual = prefs.value
            val activeSwitches = effectiveSwitches?.invoke()
            // Fail closed before any remote chat, warmup, or decider request when Local only is enabled.
            if (activeSwitches?.localOnly == true) {
                if (warm) return false
                throw RhException(
                    if (activeSwitches.localOnlyAvailable) "Local-only mode is on, and no on-device chat model runner is available yet."
                    else activeSwitches.localOnlyReason.ifBlank { "Local-only mode needs an on-device chat model." },
                )
            }
            // A chat under the lock gives nothing to the server while the lock is shut.
            if (!temporary) {
                val folder = HealthChats.healthFolder(ctx, conversationId)
                if (folder != null && AppLock.applies(ctx) && AppLock.shut(ctx)) {
                    if (warm) return false
                    throw RhException(HealthWords.lockedChat(folder.shown))
                }
            }
            // For this one turn only, chats run on the server that was asked for. Its list, its key and what was learned about it are used.
            s = if (server == null || model == null) usual else usual.choose(ModelJob.Chat, model, server)
            elsewhere = s.of(ModelJob.Chat).id != usual.of(ModelJob.Chat).id
            rh = Rh(s, ephemeral = temporary, proxyUrl = if (temporary) usual.tempProxyUrl else "")
            dao = db.dao()
            conv = dao.conversation(conversationId)
            wantsImage = lastUser != null
            pick = Router.pick(if (wantsImage) Action.Vision else action, s, model.orEmpty())
            // The row remembers the chat model of the last turn, so a change in Settings is seen here, at the next one.
            val c = conv
            if (!warm && c != null && (action == Action.Main || action == Action.Live)) Router.follow(c, s.chatModel).let { if (it != c) { conv = it; dao.upsert(it) } }
            useModel = pick.model
            toolsState = if (useTools) Router.tools(ctx, s, useModel) else Tri.No
            list = Catalog.lists.value[s.of(ModelJob.Chat).id]
            // A model that takes no tools through the interface gets them in words, see ToolProtocol, until that failed too, or a check said no.
            protocol = useTools && toolsState == Tri.No && Router.wordsAllowed(list, useModel) && Learned.protocolFails(ctx, s.url, useModel) < ToolProtocol.GIVE_UP
            HomeStart.before(s.of(ModelJob.Chat), rh, useModel, waits = !warm) { emit(AgentEvent.Working(it)) }
            home = HomeStart.program(s.of(ModelJob.Chat), useModel) != null
            prof = list?.models?.firstOrNull { it.id == useModel }
            unrestrained = list?.check(useModel)?.unrestrained == true
            decider = if (warm || activeSwitches?.localOnly == true) null else Decide.model(usual)
            oneOff = action == Action.Second
            gated = !oneOff && unrestrained && decider != null
            // The gateway's window when it reports one, else what the last overflow showed. Unknown stays small.
            ctxWindow = ContextWindow.of(ctx, s.url, useModel, prof)
            budget = Budget.forCtx(ctxWindow, toolsUnknown = toolsState == Tri.Unknown || protocol || unrestrained, ReadSpeed.of(ctx, s.url, useModel)).let {
                if (gated) it.copy(emptyBase = true) else it
            }
            // Files went out for the window of the usual model. Another one may have a smaller window, and its turn is not compacted.
            broken = GoOn.broken(db, stored)
            history = (if (oneOff) withContext(Dispatchers.IO) { DocTool.fitted(stored, TempChat.mediaDir(ctx.filesDir, tempDir), ctxWindow) } else stored).let { broken?.view(it) ?: it }
            val cur = conv
            session = conversationId + (if ((cur?.epoch ?: 0) > 0) ".${cur!!.epoch}" else "") + if (oneOff) ".think" else ""
            route = TurnRoute(session)
            ledger = if (oneOff) "$conversationId.think".also { SkillSessions.forget(it) } else conversationId

            // What was typed. The words of a file say nothing about which tools, memories or skills the user wants.
            userTexts = history.filter { it.role == "user" }.map { m -> splitDocs(m.content).let { (t, f) -> t.ifBlank { f.joinToString { it.first } } } }
            // Only which folder is meant reads pasted words as well.
            folderText = history.filter { it.role == "user" }.lastOrNull()?.let { m ->
                val (t, _) = splitDocs(m.content)
                t + DocMessage.kept(m.content, TempChat.mediaDir(ctx.filesDir, tempDir)).joinToString("") { (_, words) -> "\n" + words }
            }.orEmpty()
            capsNow = Caps.of(s)
            skillsOn = capsNow.skills && SkillPrefs.get(ctx).on.value && !temporary
            // Not in the registry: this tool belongs to a chat that started with it, and only one with the user in front of it.
            val allowScreenLane = activeSwitches == null || (activeSwitches.researchAndTools && !activeSwitches.localOnly)
            lane = if (allowScreenLane && (action == Action.Main || inChat) && interactive && capsNow.tools) ScreenLane.tools(ctx, conversationId, history.none { it.role == "assistant" }, temporary) else emptyList()
            // A chat with a small window carries the tool for files only once it has one. A large one has it from the start, so its tool block never changes.
            files = DocTool.refs(history)
            made = docs.found()
            offered = TempChat.offer(
                offer(registry.all(conversationId) + lane, capsNow, action, budget, skillsOn, files.isNotEmpty() || made.refs.isNotEmpty(), chats = action == Action.Main || inChat || oneOff, interactive),
                temporary,
                activeSwitches,
            ).let { app.caboose.surfaces.RunTools.hold(it, only) }
            usable = if (toolsState == Tri.No && !protocol) emptyList() else offered.filter { registry.enabled(it) && registry.perm(it) != "off" }
            val askMissingMail = !temporary && capsNow.tools && action == Action.Main && app.caboose.mail.MailHub.accounts(ctx).all.isEmpty() && app.caboose.suggestions.SuggestionRules.mayConsider(usual.suggestionLedger, app.caboose.suggestions.SuggestionKind.Mail, usual.suggestionsOn, System.currentTimeMillis())
            // Only a list that has something in it is worth a question; its line rides in the tail, never in the prompt.
            notForMe = if (warm || temporary) emptyList() else withContext(Dispatchers.IO) { app.caboose.notforme.NotSuggestedStore.list(ctx) }
            // Also for a model without tools: the card is all that it gets of the folder.
            val mayFolders = !warm && !temporary && action != Action.Scheduled && action != Action.Background && registry.enabled(FolderTool.def) && registry.perm(FolderTool.def) != "off"
            val askHealth = mayFolders && app.caboose.folders.HealthFacts.own(app.caboose.folders.FolderDesk.work(ctx).all()) != null
            val askNoted = mayFolders && app.caboose.folders.PrivateNotes.mayAsk(ctx, conversationId, userTexts.lastOrNull().orEmpty())
            hasFile = wantsImage || history.lastOrNull { it.role == "user" }?.let { it.kind == "image" || splitDocs(it.content).second.isNotEmpty() || app.caboose.docs.DocMessage.gone(it.content) } == true
            // Nothing else is asked for a spoken turn, so there the question goes out only when a name has to be told from the same word elsewhere: a number and the folder of the chat are sure.
            val askFolders = (if (mayFolders && decider != null) FolderTail.asks(ctx, dao, conversationId, userTexts.lastOrNull().orEmpty(), hasFile) else emptyList()).let { l -> if (action == Action.Live && l.none { it.about }) emptyList() else l }
            val given = Modes.filterExtra(Modes.extra(history), activeSwitches) + made.tools + only.orEmpty() + app.caboose.mail.MailTools.given(usable) + FolderTool.given(ctx, usable) + app.caboose.calendar.CalendarRead.given(usable)
            // A spoken turn does not wait for a look at every missing tool: it took 2.8 seconds of silence for each question and added nothing. The model has `more_tools`.
            sensed = if (usable.isEmpty() && !askHealth && !askNoted && askFolders.isEmpty() || warm && history.isEmpty() && action != Action.Live) SensorPlan.None else Sensor.planWithMail(if (warm) Sensor.ReadOnly(memo) else memo, usual, Catalog.models, conversationId, usable, userTexts, history.any { it.role == "assistant" }, budget, given = given, decider = decider, askMissingMail = askMissingMail, gated = gated, askPlaces = notForMe.isNotEmpty(), askHealth = askHealth, askNoted = askNoted, folders = askFolders, askTools = Decide.model(usual) == null || !spoken && !(warm && action == Action.Live))
            if (!warm && sensed.needsMail) emit(AgentEvent.MissingConnection(app.caboose.connections.OfferKind.Mail))
            // What the template adds to the tools: learned from an earlier answer of this model, else a margin on the estimate.
            overhead = ToolRoom.learned(ctx, s.url, useModel) ?: ToolRoom.margin(usable, budget)
            kit = ToolKit(usable, budget, sensed.extra, overhead, sensed.kept, sensed.picked, sensed.marked, sensed.pending, given = given, needed = lastUsed(), gives = !protocol) { registry.spec(it, budget.tier) }
            if (!warm && !oneOff && kit.changedAtStart) Sensor.keep(memo, conversationId, userTexts, kit.order, kit.markedNames, kit.pendingNames)
            val strictKnown = Learned.strict(ctx, s.url, useModel)
            strict = StrictWire(StrictTools.on(strictKnown, prof), strictKnown) { Learned.recordStrict(ctx, s.url, useModel, it) }
            // The words list the tools a chat starts with, without what this turn sensed, so that the head of the prompt is the same in every turn.
            skillBudget = SkillBudget.forCtx(budget.ctx)
            skillRepo = if (kit.defs.any { it.name == SkillTool.NAME }) SkillRuntime.repo(ctx) else null
            // The index is chosen once, from the first message, and frozen with the rest of the system prompt.
            // A chat opened from the icon of a skill starts with it loaded, also where no tool could load it.
            starting = if (!skillsOn || oneOff) null else SkillStart.waiting(ctx, conversationId, ctxWindow, SkillRuntime.engine(registry.env(tools = offered) {})::needs)
            // The words of a chat are fixed, and written down, by its first turn. That is not for a warm-up to do.
            return !(warm && conv?.sys?.isBlank() == true)
        }

        /** The tools of the last answer, whose cards may still be open. */
        private fun lastUsed(): Set<String> = history.lastOrNull { it.role == "assistant" && it.toolJson != null }?.toolJson
            ?.let { j -> runCatching { Json.decodeFromString<List<ToolStep>>(j) }.getOrNull() }.orEmpty().mapTo(HashSet()) { it.name }
            .let { labels -> usable.filter { it.label in labels }.mapTo(HashSet()) { it.name } }

        private fun words() = if (!protocol || usable.isEmpty()) "" else "\n\n" + ToolProtocol.frozen("$session|$useModel") { ToolProtocol.prompt(listed.spec) }
        private fun wordsMore() = if (!protocol || usable.isEmpty()) "" else ToolProtocol.more(registry.spec(kit.defs.filter { d -> listed.defs.none { it.name == d.name } }, budget.tier))
        private suspend fun skillBlock(): String = SkillStart.join(skillRepo?.let { r -> SkillText.block(SkillText.select(r.pool().filter { it.name != starting?.name }, userTexts.firstOrNull().orEmpty(), skillBudget)) }.orEmpty(), starting)

        private fun window(c: Conversation?) = liveWindow(history, c?.summaryUpTo)
        private fun est() = estTokens(sys) + log.size + (if (usable.isEmpty() || protocol) 0 else estTokens(kit.spec.toString()) + overhead) + live.sumOf { estTokens(it.content) + 4 + (if (it.role == "user" && it.kind == "image") IMAGE_TOKENS else 0) }
        // The half of the request that is certain before its message is written.
        private fun front(photos: Boolean) = Front(sys, live, photos, log, !plain)

        private suspend fun start(): Boolean {
            sys = (if (warm && conv == null && begins.isNotEmpty()) begins else engine.system(conversationId, budget, { skillBlock() })) + words()
            // Everything since the last summary, as it was. Nothing slides; the chat is compacted once, late.
            live = window(conv)
            log = Front.log(db.turns(), conversationId, history, budget, keeps = !oneOff, warm).also(begun)
            cut = log.load(conv?.summaryUpTo ?: 0)
            if (book != null) log.resume()
            // A request without tools, or a server that refused the calls of earlier turns, gets the words only.
            plain = usable.isEmpty() || (gated && kit.defs.isEmpty()) || protocol || PlainHistory.of(s.url, useModel)
            plainFor = 0
            if (warm) {
                // A chat that is about to be cut or summed up starts with other words, and a skill brings words of its own.
                if (starting == null && !compactFirst(budget, est(), ctxSeen[conversationId])) ReadSpeed.timed(ctx, s.url, useModel) { clock -> WarmUp.read(rh, useModel, front(Router.vision(useModel, list) != Tri.No).messages(), if (usable.isEmpty() || protocol) null else strict.block(kit.next()), session, clock) }
                return false
            }
            skillSes = SkillSessions.of(ledger)
            // A switch to a smaller window compacts before the send; the same chat on the same window waits for the end of the turn.
            if (compactFirst(budget, est(), ctxSeen[conversationId]) && action != Action.Background) {
                // What tools said goes before anybody's words.
                cut = log.cut(all = true) || cut
                if (!oneOff && compactFirst(budget, est(), ctxSeen[conversationId])) { runCatching { engine.compact(conversationId, budget) }; reload() }
            }
            if (!oneOff) ctxSeen[conversationId] = budget.ctx
            syncSkills()
            SkillSessions.beginReply(ledger)
            starting?.let { skillSes.loaded[it.name] = it.version; skillSes.spent += it.tokens }
            skillSes.tracker.onUserMessage(userTexts.lastOrNull().orEmpty())
            return true
        }

        // Re-reads the summary after a compaction, so the prompt and the skill ledger follow it.
        private suspend fun reload() { conv = dao.conversation(conversationId); sys = engine.system(conversationId, budget, { skillBlock() }) + words(); live = window(conv); cut = log.load(conv?.summaryUpTo ?: 0) || cut }

        private fun syncSkills() = SkillSessions.sync(ledger, conv?.summaryUpTo ?: 0, live.filter { it.role == "assistant" }.flatMap { m ->
            m.toolJson?.let { j -> runCatching { Json.decodeFromString<List<ToolStep>>(j) }.getOrNull() }.orEmpty() }.let { all ->
            // A skill counts as loaded while the model sees it: in the results that are replayed, or in the prompt of a chat that began with it.
            val seen = if (plain) emptySet() else log.calls
            all.filter { it.id == SkillStart.STEP || it.id in seen }.map { it.name to it.result } }, skillBudget, cut).also { cut = false }

        private suspend fun build() {
            photos = Router.vision(useModel, list) != Tri.No
            refusedPictures = false
            found = withContext(Dispatchers.IO) { look(kit.defs.any { it.name == DocTool.NAME }) }
            folders = if (temporary || action == Action.Scheduled || action == Action.Background) FolderTail.None else FolderTail.of(registry, db.dao(), conversationId, folderText, ctxWindow, kit.defs.any { it.name == FolderTool.NAME }, action == Action.Live, emit, health = sensed.health, noted = sensed.noted, said = sensed.folders, file = hasFile)
            // A chat keeps what it tells about somebody of Your people. The answer does not wait for it.
            peopleTail = if (temporary || !interactive || action != Action.Main && action != Action.Live && !inChat || !registry.enabled(FolderTool.def) || registry.perm(FolderTool.def) != "auto") "" else app.caboose.folders.PeopleDesk.hear(ctx, db, conversationId, history.lastOrNull { it.role == "user" })
            // The request's front half: system, replayed history, newest message with its tail. Rebuilt only after a compaction.
            explainGuide = null
            notForMeTail = if (sensed.places) app.caboose.notforme.NotForMe.tail(notForMe).let { if (it.isEmpty()) "" else "\n\n$it" } else ""
            expiryTail = readExpiryTail()
            msgs = base().toMutableList()
            baseSize = msgs.size
            recovered = false
            toolsDropped = false
            textNudged = false
            docs.judge = { kind, raw, had ->
                val text = app.caboose.letters.LetterSay.whole(userTexts.lastOrNull().orEmpty(), raw)
                val there: suspend () -> FoundLinks.Known = { FoundLinks.Known(known().all + FoundLinks.said(had, FoundLinks.From.PAGE)) }
                if (kind == app.caboose.documents.DocKind.WEB) AnswerLinks.ofPage(text, there) else AnswerLinks.of(text, there)
            }
            steps = found.steps.toMutableList()
            if (steps.isNotEmpty()) emit(AgentEvent.Steps(steps.toList()))
            cards = UiShow.Turn()
            net = CardNet(capsNow.tools && (action == Action.Main || inChat || oneOff), userTexts.lastOrNull().orEmpty(), cards)
            served = null
            sendTools = if (usable.isEmpty() || (gated && kit.defs.isEmpty())) null else kit.next().takeIf { !protocol }
            protocolFails = if (protocol) Learned.protocolFails(ctx, s.url, useModel) else 0
            round = 0
            maxRounds = budget.maxRounds
            firstUsage = null
            firstEst = null
            answered = false
            finish = null
            first = FirstTool.of(dao, usual, action, history, userTexts, passing, made.refs.isNotEmpty()) { kit.find(it) != null }
        }

        // Into a long file that just came, or that no tool can open, the app looks for the words of the question itself.
        private suspend fun look(canRead: Boolean) = DocTool.found(DocTool.partial(history, conv?.summaryUpTo ?: 0) + made.unseen(log, canRead && !plain), TempChat.mediaDir(ctx.filesDir, tempDir), userTexts.takeLast(2), budget, canRead, made.texts())

        private suspend fun readExpiryTail(): String {
            if (log.rode.isNotEmpty() || action == Action.Scheduled || action == Action.Background) return ""
            val lastAt = history.indexOfLast { it.role == "user" }
            if (lastAt < 0) return ""
            val stamp = history[lastAt].createdAt
            val files = history.subList(0, lastAt + 1).asReversed()
                .takeWhile { it.role == "user" && it.createdAt == stamp }
                .reversed()
                .filter { it.kind == "image" && it.mediaPath != null && it.mediaPath != ChatFiles.DELETED }
                .mapNotNull { m -> m.mediaPath?.let { java.io.File(it) }?.takeIf { it.isFile } }
            val userText = userTexts.lastOrNull().orEmpty()
            val today = java.time.LocalDate.now()
            if (files.isNotEmpty()) {
                return app.caboose.scan.MedicineExpiry.tail(ctx, files, userText, today)
            }
            val url = ((lastUser as? JsonObject)?.get("content") as? JsonArray)
                ?.firstNotNullOfOrNull { p ->
                    val o = p as? JsonObject ?: return@firstNotNullOfOrNull null
                    if ((o["type"] as? JsonPrimitive)?.contentOrNull != "image_url") return@firstNotNullOfOrNull null
                    ((o["image_url"] as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull
                }
            val bytes = url?.let(app.caboose.scan.MedicineExpiry::dataImageBytes) ?: return ""
            return app.caboose.scan.MedicineExpiry.tailBytes(ctx, listOf(bytes), userText, today)
        }

        private suspend fun base(): List<JsonElement> = front(photos).request(lastUser ?: OwnWords.now().ifEmpty { null }?.let { own -> buildJsonObject { put("role", "user"); put("content", LiveText.asked(history.last().content, own, spokenWish() != own.trim(), CalendarAdd.did(stepsOf(history.dropLast(1).lastOrNull { it.role == "assistant" && it.kind == "text" })))) } }) {
            if (log.rode.isNotEmpty()) return@request log.rode.also(log::tail)
            val hinted = explainGuide ?: ExplainTail.consume(ctx, conversationId).also { explainGuide = it }
            val repo = skillRepo
            val hint = if (repo == null) "" else SkillText.hintLine(SkillText.hint(repo.pool(), userTexts.lastOrNull().orEmpty(), skillSes.loaded.keys, skillBudget))
            (engine.tail(conversationId, userTexts.lastOrNull().orEmpty(), sys, budget.memories, hint, spoken, guide = hinted, run = action == Action.Scheduled, asked = history.lastOrNull { it.role == "user" }?.id ?: 0, here = action != Action.Scheduled && action != Action.Background) + PaperTail.line(history, offered = usable.any { it.name == app.caboose.letters.LetterTool.NAME || it.name == app.caboose.bills.BillTool.NAME }).let { if (it.isEmpty()) "" else "\n\n$it" } + Modes.hint(Modes.of(history.lastOrNull { it.role == "user" }?.mediaPath)) + made.tail(conversationId, log, kit, plain, history) + folders.of(log.rows.map { it.tail }) + (if (capsNow.tools) registry.shutTail(conversationId, only) else "") + SelfHelpTail.consume(ctx, conversationId) + broken?.tail.orEmpty() + ReminderChange.tail(history) + app.caboose.calendar.EventResults.tail(history, log.rows.map { it.tail }, java.time.ZoneId.systemDefault()) + app.caboose.computer.JobNotes.tail(dao, conversationId, history) + app.caboose.shop.GiftTail.consume(ctx, conversationId) + app.caboose.watch.WatchNotes.tail(dao, conversationId, history) + notForMeTail + peopleTail + found.tail + expiryTail + wordsMore()).also(log::tail)
        }

        // Builds the front half again under what this turn has added since.
        private suspend fun rebase() { val inTurn = msgs.drop(baseSize); msgs.clear(); msgs += base().map { if (refusedPictures) unseen(it) else it }; baseSize = msgs.size; msgs += inTurn }

        private fun tooled() = sendTools != null || protocol

        /** Every address of the answer passes here before anybody sees it. */
        private val links = AnswerLinks { known() }
        private var known: FoundLinks.Known? = null
        private var before: FoundLinks.Before? = null
        /** The skill the chat began with. */
        private var skillText = ""
        /** What this chat really has. It is looked up only when an address comes, and again after a round of calls: what they said is in no word that the model wrote before. */
        private suspend fun known(): FoundLinks.Known = known ?: (before ?: FoundLinks.before(db, conversationId, prefs.value.instructions).also { before = it }).with(steps, log.now, folders.words + skillText + log.beside).also { known = it }
        private suspend fun put(t: String) {
            said.add(t).let { if (it.isNotEmpty()) emit(AgentEvent.Text(it)) }
        }
        private var asking: kotlinx.coroutines.CoroutineScope? = null
        /**
         * What the person said and nobody answered yet. In a turn of Live the last message is what the voice model made of their words, often a
         * question back such as "What time would you like?", and of that nobody could tell that something is to be done.
         */
        private suspend fun spokenWish(): String = OwnWords.now().let { own ->
            if (own.isEmpty()) userTexts.lastOrNull().orEmpty() else DoneCheck.wish(history.dropLast(1), own)
        }
        /** What the person said last, for the day and the year they name. */
        private suspend fun saidLately(): List<String> = (userTexts.dropLast(1).takeLast(2) + OwnWords.now().ifEmpty { userTexts.lastOrNull().orEmpty() }).filter { it != LiveText.NO_TRANSCRIPT }
        /** The messages of the chat and what came with or after each, see [app.caboose.calendar.EventDay.sent]. */
        private fun chat() = history.flatMap { m ->
            if (m.role != "user") return@flatMap ran(stepsOf(m))
            val photo = m.kind == "image"; val file = splitDocs(m.content).second.isNotEmpty() || app.caboose.docs.DocMessage.gone(m.content)
            listOfNotNull(app.caboose.calendar.EventDay.ASK.takeIf { m.content != LiveText.NO_TRANSCRIPT && (m.content.isNotBlank() || !photo && !file) }, app.caboose.calendar.EventDay.PHOTO.takeIf { photo }, app.caboose.calendar.EventDay.FILE.takeIf { file })
        } + ran(steps.dropLast(1))
        /**
         * What pages, mails and the like gave for an event of [tool], to hold its day against, see [app.caboose.calendar.EventDay.settle]: this turn and
         * the two before it, whatever the message names. "Put the choir in, but at 19:00" is still about the mail of the turn before.
         */
        private suspend fun readLately(tool: String): List<String> =
            if (tool != CalendarAdd.NAME && tool != CalendarChange.NAME) emptyList() else (log.now.mapNotNull(ActCheck::source) + readBefore()).map { it.text }
        /** What the two turns before this one read, for what is held against them. */
        private suspend fun readBefore() = db.turns().of(conversationId).takeLast(2).flatMap { KeptTurn.decode(it.rounds)?.rounds.orEmpty() }.flatMap { it.calls }.mapNotNull(ActCheck::source)
        private fun ran(l: List<ToolStep>) = l.filter { it.status == "done" }.map { it.name }
        private suspend fun hold(on: Boolean) { if (held != on) { held = on; emit(AgentEvent.Hold(on)) } }
        private suspend fun wished() { wish?.let { if (it.isCompleted) { wish = null; val act = it.await(); onlyWords = act == false; untold = act == null } } }
        /** Whether something is to be done outside of this chat. Null when nobody could tell in time. */
        private suspend fun wants(): Boolean? = Decide.of(usual).let { d ->
            val state = DoneCheck.state(spokenWish(), "", before = saidBefore)
            when (val r = d.scores(DoneCheck.wish(), state, DoneCheck.SPOKEN_WAIT_MS, "interactive")) {
                is Scored.Of -> !DoneCheck.onlyWords(r, changedBefore)
                Scored.Missing -> yes(d.word(useModel, DoneCheck.WISH, state.toString(), DoneCheck.SPOKEN_WAIT_MS, "$session.done", "interactive"))
                else -> null
            }
        }
        private fun yes(w: app.caboose.net.Word?) = when (w) { app.caboose.net.Word.Yes -> true; app.caboose.net.Word.No -> false; else -> null }
        private var untold = false
        /** Lets the voice begin as soon as what is there needs no taking back. */
        private suspend fun free() {
            wished(); val t = text.toString()
            when {
                !DoneCheck.fits(t) -> hold(false)
                steps.any { app.caboose.surfaces.PhoneStart.waiting(it.result) != null } -> {}
                // After a no the whole answer is looked at, whatever else the turn did.
                DoneCheck.refused(steps).isNotEmpty() -> {}
                // The time may still be the one before the card was changed, or have the wrong AM/PM, anywhere in it.
                did && (retimed.isNotEmpty() || dues.size == 1 && reminderTimes.size == 1) -> {}
                did -> { val due = dues.singleOrNull(); if (due == null || DoneCheck.begun(t) && "http" !in t && DueDay.names(t, dayNames(t))) { if (due != null) sameDay(); hold(false) } }
                onlyWords -> hold(false)
                untold && !changedBefore && DoneCheck.begun(t) -> firstWords.let { b -> if (b == null) firstWords = asking?.async { falsely(t) } else if (b.isCompleted && !b.await()) hold(false) }
            }
        }
        /** Words that are there as a whole. */
        private suspend fun say(t: String) = put(AnswerLinks.of(t) { known() })
        /** Words that the model is writing. [settle]: these were the last of the round. */
        private suspend fun write(t: String) { if (!spoken && !came) { came = true; early() }; put(links.add(if (spoken) unmarked.add(t) else t)); if (held) free() }
        private suspend fun settle() { if (spoken) put(links.add(unmarked.end())); put(links.end()) }
        /** What is spoken has no code to show, so markup of a call is never a part of it. */
        private val unmarked = TextCalls.Unmarked()
        private suspend fun unsay() { links.drop(); unmarked.end(); emit(AgentEvent.Unsay(said.unsay())) }

        /** Whether this call would change something in a turn that the app started by itself, and the person's own words did not ask for it, see [Unasked]. */
        private suspend fun uncalled(def: ToolDef, c: ToolCall, args: JsonObject, self: Boolean?): Boolean {
            val u = Unasked.now() ?: return false
            if (!(self ?: Unasked.changes(def, c.guardTool?.let { n -> Builtins.all.firstOrNull { it.name == n } }, args))) return false
            val before = history.lastOrNull { it.role == "assistant" && it.content.isNotBlank() }?.content.orEmpty()
            return !u.asked(before, ToolNames.plain(def.label), summarize(def.label, args), decide = { q, st, ms -> Decide.of(usual).scores(q, st, ms, "interactive") }) { q, data, ms ->
                Decide(s.of(ModelJob.Chat), null).word(Router.pick(Action.Background, usual, "").model, q, data, ms, "$session.ask", "interactive")
            }
        }

        /** What this chat has read that the person did not write, or null. */
        private fun outside(done: List<ToolStep> = steps.dropLast(1)): Outside? = Outside.of(history, done, folders.words.isNotEmpty(), wantsImage)
        /** In a turn of Live the message is the voice model's, so what was heard counts. */
        private suspend fun ownWords() = OwnWords.now().ifEmpty { Outside.typed(userTexts.lastOrNull().orEmpty()) }

        /** A call of which nobody can tell whether it was done. It is not done again by itself. */
        private fun unsure(s: ToolStep, since: Long) = Used(CutStep.unsure(s), CutStep.TOLD, since)

        /** The words that an act can come from: what the person said, and what this turn read. A message that names no day and no time means what was said and read before it. */
        private suspend fun sources(message: String): List<ActCheck.Source> {
            val asked = history.filter { it.role == "user" }.takeLast(3).map { it.content }
            fun papers(m: String) = m.substring(splitDocs(m).first.length).takeIf { it.isNotBlank() }?.let { ActCheck.Source("The paper", it) }
            val now = log.now.mapNotNull(ActCheck::source) + listOfNotNull(asked.lastOrNull()?.let(::papers))
            if (ActCheck.names(message)) return now
            val before = asked.dropLast(1)
            return now + before.map { ActCheck.Source(ActCheck.MESSAGE, splitDocs(it).first) } +
                if (now.isNotEmpty()) emptyList() else before.mapNotNull(::papers) + readBefore()
        }
        /** What does not fit in the acts of a call, see [ActCheck]. [back]: the call goes back to the model with these words, else the model stays with it. */
        private inner class Misfit(val wrong: ActCheck.Verdict.Wrong?, val acts: List<ActCheck.Act>, val back: String?)
        /** Whether what was read, or the answer that the person said yes to, has the start of the call: then it is no guess. */
        private suspend fun startNamed(def: ToolDef, args: JsonObject): Boolean {
            val acts = ActCheck.acts(def.name, args) ?: return false
            return (sources(OwnWords.now().ifEmpty { Outside.typed(userTexts.last()) }).map { it.text } + history.lastOrNull { it.role == "assistant" && it.kind == "text" }?.content.orEmpty()).any { ActCheck.agreed(acts, it) }
        }
        /** The acts that the other calls of this answer and the events that this turn added already take, see [ActCheck.of]. */
        private fun others(def: ToolDef, c: ToolCall): List<ActCheck.Act> {
            fun acts(args: String) = runCatching { Json.parseToJsonElement(args.ifBlank { "{}" }).jsonObject }.getOrNull()?.let { ActCheck.acts(def.name, it) }.orEmpty()
            return calls.filter { it !== c && it.name == def.name }.flatMap { acts(it.args) } + steps.dropLast(1).filter { it.name == def.label && it.status == "done" && it.corrected.isEmpty() }.flatMap { acts(it.args) }
        }
        private suspend fun misfit(def: ToolDef, args: JsonObject, c: ToolCall): Misfit? {
            val acts = ActCheck.acts(def.name, args) ?: return null
            if (userTexts.isEmpty()) return null
            val message = OwnWords.now().ifEmpty { Outside.typed(userTexts.last()) }
            val today = java.time.LocalDate.now(); val reminder = def.name == app.caboose.remind.Reminders.NAME
            // The person said yes to a time that the answer before had.
            if (!ActCheck.names(message) && ActCheck.agreed(acts, history.lastOrNull { it.role == "assistant" && it.kind == "text" }?.content.orEmpty())) return null
            // Nobody read the times of a picture but the model.
            if (app.caboose.calendar.EventDay.pictured(chat(), ActCheck.names(message)) && ActCheck.twice(acts).isEmpty()) return null
            val from = sources(message); val key = ActCheck.key(acts); val again = sentBack.any { (k, r) -> r < round && ActCheck.same(k, key) } || sentBack.size >= ActCheck.MOST
            return when (val v = ActCheck.of(acts, message, from, today, reminder, others(def, c))) {
                ActCheck.Verdict.Fits -> null
                is ActCheck.Verdict.Wrong -> { sentBack.putIfAbsent(key, round); Misfit(v, acts, if (again) null else ActCheck.told(v, acts, reminder)) }
                ActCheck.Verdict.Unsure -> if (again) null else {
                    emit(AgentEvent.Steps(steps.dropLast(1) + steps.last().copy(result = ActCheck.CHECKING)))
                    if (!ActCheck.wrong(Decide.of(usual).scores(ActCheck.question(), ActCheck.state(acts, message, from, today, reminder), ActCheck.WAIT_MS, "interactive"))) null
                    else { sentBack.putIfAbsent(key, round); Misfit(null, acts, ActCheck.told(reminder)) }
                }
            }
        }

        /** One call of a tool, asked for first where that is set. [cut] is how far it got before this turn was stopped, [call] its number in the round. */
        private suspend fun use(def: ToolDef, c: ToolCall, at: ToolStep, key: String = "", cut: ToolStep? = null, call: Int = 0): Used {
            var step = at
            var t0 = System.currentTimeMillis()
            val result: String
            var gotPictures: List<KeptToolPicture> = emptyList()
            var ran: JsonObject? = null; var times = emptyMap<Int, Int>()
            val given = runCatching { Json.parseToJsonElement(c.args.ifBlank { "{}" }).jsonObject }.getOrNull()?.let { g ->
                app.caboose.calendar.EventDay.settle(def.name, EventZones.settle(def.name, Unsaid.drop(def.name, g), { EventZones.texts(db, conversationId, log.now) }, zoned(usual)), saidLately(), app.caboose.calendar.EventDay.sent(chat()), java.time.LocalDate.now(), readLately(def.name))
            }
            var answers = ""
            val attended = action != Action.Scheduled && action != Action.Background
            suspend fun pinned(g: JsonObject) = CalendarChange.pin(ctx, def.name, CalendarAdd.pin(ctx, def.name, app.caboose.mail.MailHub.pin(ctx, def.name, g), attended && interactive), attended && interactive).let { a ->
                ReminderChange.pin(ctx, def.name, a, if (attended) history else emptyList(), usual, moved) { q, data -> Decide(s.of(ModelJob.Chat), null).word(Router.pick(Action.Background, usual, "").model, q, data, 8_000, "$session.ask", "interactive") }
            }
            val settled = given?.let { g ->
                try {
                    if (cut == null) {
                        CalendarAdd.first(ctx, def.name, g, steps.dropLast(1))?.let { throw NothingToDo(it) }
                        ReminderChange.already(ctx, def.name, g)?.let { throw NothingToDo(it) }
                    }
                    Result.success(pinned(g))
                }
                catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
            }
            val args0 = settled?.getOrNull()?.let { LinkFields.plain(def.name, it) { known() } }
            val bad = when {
                settled == null -> "the arguments were not valid JSON."
                args0 != null -> ToolArgs.error(def, given!!) ?: app.caboose.place.TownNow.slip(def.name, args0, msgs)
                else -> null
            }
            if (bad != null) {
                step = step.copy(status = "failed", result = bad)
                result = "Error: $bad"
            } else if (args0 == null && settled?.exceptionOrNull() is NothingToDo) {
                // It is so already. That is no fault, and there is nothing to ask.
                result = settled.exceptionOrNull()?.message.orEmpty()
                step = step.copy(status = "done", result = result)
            } else if (args0 == null && cut != null) {
                // What it was about may be gone because it was done.
                return unsure(step, t0)
            } else if (args0 == null) {
                // A mail with no sender settled, an event with no date. Nobody is asked about a call that cannot run.
                result = "Error: ${settled?.exceptionOrNull()?.message}"
                step = step.copy(status = "failed", result = result)
            } else {
                var args: JsonObject = args0
                // The person said yes to this very call. What they set for the tool since then counts for all others.
                val yes = cut?.decision == "once"
                var allowed = true
                var decision = ""
                var answer = Answer.No
                var told = ""; var changed = ""; var moved = emptyMap<Int, Int>()
                suspend fun asked(summary: String, tool: String, yes: String = Approvals.YES, card: app.caboose.calendar.EventCard? = null, saves: List<String> = emptyList(), call: app.caboose.asks.GateCall? = null): Boolean {
                    step = step.copy(status = "waiting"); steps[steps.lastIndex] = step; emit(AgentEvent.Steps(steps.toList()))
                    val gate = AgentEvent.Gate(step, summary, CompletableDeferred(), tool, yes, card, saves, own = def.name, call = call)
                    val ok = Gates.ask(gate, chatId = conversationId, chatTitle = conv?.title.orEmpty(), isRun = action == Action.Scheduled, temporary = temporary) { emit(gate); ScreenLane.question(conversationId, true) }; answer = gate.answer
                    ScreenLane.question(conversationId, false)
                    // The time a person takes to answer is not the time the step took.
                    t0 = System.currentTimeMillis()
                    return ok
                }
                // The person is asked about a time only once it is the one they wrote, or the model stays with it.
                if (cut == null && !timed && userTexts.isNotEmpty() && !RunCheck.reads(def.name, RunCheck.op(c.args), def.reads == true, billed = false)) ClockWords.at(args)?.let { val words = OwnWords.now().ifEmpty { userTexts.last() }; ClockWords.doubt(words, it, app.caboose.audio.IcuNumbers.language(ctx, words)?.language) }?.let {
                    timed = true
                    return Used(step, it, t0, dropped = true)
                }
                if (!looked && def.name == app.caboose.calendar.CalendarRead.NAME && userTexts.isNotEmpty()) {
                    looked = true
                    val now = java.time.ZonedDateTime.now(); val w = app.caboose.calendar.CalendarRead.asks(args, now); val from = w?.from?.toLocalDateTime(); val to = w?.to?.toLocalDateTime()
                    if (from != null && to != null) DayWords.missed(OwnWords.now().ifEmpty { Outside.typed(userTexts.last()) }, from, to, now.toLocalDateTime())?.let { return Used(step, DayWords.toldRead(it, from, to, now.toLocalDate()), t0, dropped = true) }
                }
                val planned = if (userTexts.isEmpty()) null else if (def.name == app.caboose.remind.Reminders.NAME) app.caboose.remind.Reminders.due(args) else app.caboose.calendar.EventDay.of(def.name, args)
                val otherDay = planned?.let { due ->
                    val now = java.time.LocalDateTime.now(); val words = if (OwnWords.now().isEmpty()) Outside.typed(userTexts.last()) else spokenWish()
                    if (!timeless && app.caboose.calendar.EventDay.onlyNow(def.name, due, words, now) && !startNamed(def, args)) {
                        timeless = true
                        // Who only said hello is not asked for the time of an event.
                        val wanted = checkAsked(def, userTexts.last(), history, summarize(def.label, args), unrestrained, usual, s, session)
                        return Used(step, if (wanted) app.caboose.calendar.EventDay.NO_TIME else AskCheck.SKIP_RESULT, t0, dropped = true)
                    }
                    val said = DayWords.other(words, due, now)
                    if (said != null && !dayed) { dayed = true; return Used(step, DayWords.told(said, due.toLocalDate(), now.toLocalDate()), t0, dropped = true) }
                    said?.takeIf { interactive }
                }
                // A day that the person wrote themselves was looked at above.
                val misfit = if (cut != null || otherDay != null) null else misfit(def, args, c)
                misfit?.back?.let { emit(AgentEvent.Working(ActCheck.CORRECTING)); return Used(step.copy(status = "done", result = it, corrected = ActCheck.step(misfit.wrong, misfit.acts)), it, t0) }
                if (cut == null) registry.all().firstOrNull { it.name == CalendarChange.NAME && registry.enabled(it) && registry.perm(it) != "off" }?.let { change ->
                    CalendarAdd.corrects(ctx, def.name, args, CalendarAdd.made(steps.dropLast(1), history))?.let { now -> return use(change, c.copy(name = change.name, args = now.toString(), guardTool = def.name), step.copy(name = change.label, args = now.toString()), key, null, call)
                        .let { if (CalendarAdd.reminds(args)) Used(it.step, it.result + CalendarAdd.NO_REMINDER, it.since, it.dropped, it.answer, it.pictures, it.args, it.moved) else it } }
                }
                val wrongDay = misfit?.wrong?.takeIf { it.kind == ActCheck.Kind.DAY }?.let(ActCheck::card)
                // A start or an end that the source does not have is said on the card that asks too, but it asks nothing more than it did.
                val wrongTime = misfit?.wrong?.takeIf { it.kind == ActCheck.Kind.TIME || it.kind == ActCheck.Kind.END }?.let(ActCheck::card)?.takeIf { it.isNotEmpty() }
                val doubt = otherDay != null || wrongDay != null && interactive || CalendarAdd.mustAsk(def.name, args)
                val selfGate = if (def.name == SelfHelp.CHANGE_NAME) {
                    val action = args["action"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val target = args["target"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val value = args["value"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    SelfHelp.gate(action, target, value, billedSearch = prefs.value.searchKind.billed, personText = userTexts.lastOrNull().orEmpty())
                } else null
                if (selfGate?.refused != null) {
                    step = step.copy(status = "failed", result = selfGate.refused)
                    result = "Error: ${selfGate.refused}"
                    return Used(step, result, t0)
                }
                val asks = if (selfGate != null) selfGate.asks else ToolGate.asks(prefs.value, def, c, doubt) || CalendarAdd.tells(ctx, def.name, args)
                val auto = asks && !doubt && interactive && prefs.value.autoMode && !app.caboose.mail.MailHub.mustAsk(ctx, def.name, args)
                // Mem has no place for a question under the answer, so there the card asks.
                val foreign = def.name == MemTools.SAVE && (!asks || auto) && outside()?.let { o -> !AboutDesk(db, { usual }).theirs(args["content"]?.jsonPrimitive?.contentOrNull.orEmpty(), ownWords(), o) } == true
                val careful = !yes && (foreign || (!asks || auto) && uncalled(def, c, args, selfGate?.asks))
                val ask = asks || careful
                if (yes) decision = "once"
                else if (auto && !careful) {
                    // A job at the computer says on its own card who said yes, also when the computer asks the person after all.
                    if (def.name !in app.caboose.computer.ComputerTools.askThemselves) decision = "auto"
                } else if (ask && !interactive) {
                    allowed = false; decision = "skipped"; answer = Answer.CannotAsk
                } else if (ask && (careful || !registry.asksItself(def, action, passing))) {
                    // With a doubt it is about this call, so there is no "Always".
                    val card = if (def.name == CalendarAdd.NAME) CalendarAdd.cardOf(ctx, args) else null
                    val askSummary = (card?.summary() ?: summarize(def.label, args)) + otherDay?.let { "\n" + DayWords.card(it) }.orEmpty() + wrongDay?.let { "\n$it" }.orEmpty() + wrongTime?.let { "\n$it" }.orEmpty()
                    if (!checkAsked(def, userTexts.lastOrNull().orEmpty(), history, askSummary, unrestrained, usual, s, session)) {
                        return Used(step, AskCheck.SKIP_RESULT, t0, dropped = true)
                    }
                    val askTool = ToolGate.asking(prefs.value, def, c)
                    val askDef = if (askTool == def.name) def else Builtins.all.firstOrNull { it.name == askTool } ?: def
                    val saves = ToolGate.saves(prefs.value, def, c)
                    // A spoken change is checked like a call of its own, and the card says what comes of it.
                    val call = if (card != null || def.name == SelfHelp.CHANGE_NAME) null else app.caboose.asks.GateCall(given!!, args, askSummary, def) { g ->
                        ToolArgs.error(def, g)?.let { throw RhException(it) }
                        LinkFields.plain(def.name, pinned(g)) { known() }.let { it to summarize(def.label, it) + otherDay?.takeIf { _ -> it["due"] == args["due"] }?.let { d -> "\n" + DayWords.card(d) }.orEmpty() }
                    }
                    allowed = if (careful || doubt) asked(askSummary, "", card = card, call = call) else asked(askSummary, askTool, card = card, saves = saves, call = call)
                    if (allowed && call != null) call.state.value.takeIf { it.revision > 0 }?.let { now -> changed = app.caboose.asks.CardChange.told(args, now.args); moved = MovedTimes.of(args, now.args); args = now.args; step = step.copy(args = args.toString()) }
                    // What is written is what the card showed.
                    if (allowed && card != null) card.add().let { made -> if (made == null) { allowed = false; answer = Answer.CannotAsk } else { moved = MovedTimes.of(args, made); args = made; changed = card.told(); step = step.copy(args = made.toString()) } }
                    // The UI writes "auto" only for classes GateRule allows, so a changed permission means "always".
                    decision = if (!allowed) "skipped" else if (registry.perm(askDef) == "auto" && !doubt && !careful) "always" else "once"
                }
                val download = allowed && PyOffer.needed(def.name, args, conversationId, attended && interactive) { Builtins.python(ctx).installed() }
                // The card names no tool, so it has no "Always" that would let code run unasked.
                if (download && !prefs.value.autoMode && !asked(PyOffer.ASK, "", PyOffer.YES)) { allowed = false; decision = "skipped"; told = PyOffer.refused(conversationId, answer) }
                val draws = if (allowed && def.name == PictureServer.TOOL && !prefs.value.autoMode) PictureServer.question(prefs.value) else null
                if (draws != null) if (asked(draws, "", PictureServer.YES)) PictureServer.agreed(prefs) else { allowed = false; decision = "skipped" }
                // The first time may have gone through.
                if (!allowed && cut != null) return unsure(step, t0)
                if (!allowed) {
                    step = step.copy(status = "denied", result = answer.line, decision = decision)
                    result = told.ifEmpty { answer.told }
                } else {
                    val repeats = CutStep.repeats(def, c.args, presses)
                    if (!repeats) log.begun(call)?.let { emit(AgentEvent.Kept(it)) }
                    step = step.copy(status = "running", decision = decision, repeats = repeats); steps[steps.lastIndex] = step; emit(AgentEvent.Steps(steps.toList()))
                    book?.begin(key, step, repeats, log)
                    result = try {
                        if (download) { steps[steps.lastIndex] = step.copy(result = PyOffer.NOTE); emit(AgentEvent.Steps(steps.toList())); Builtins.python(ctx).install() }
                        val env = registry.env(if (elsewhere) usual.chatModel else useModel, { change -> steps[steps.lastIndex] = change(steps.last()); emit(AgentEvent.Steps(steps.toList())) }, ledger, offered, attended = attended, window = ctxWindow, plans = Research.plans(action, passing), carries = kit.names, call = step.id, voice = action == Action.Live, noted = sensed.noted, userText = if (def.name == "memory_save") ownWords() else userTexts.lastOrNull().orEmpty(), outside = if (def.name == "memory_save" && decision != "once" && decision != "always") outside() else null, before = steps.dropLast(1), resumed = resumed, beforeCalls = log.now) { emit(it) }
                        // Another day or time was the word of the person, so there is nothing left to say.
                        env.misfit = misfit?.wrong?.takeIf { changed.isEmpty() || ActCheck.sameTimes(misfit.acts, ActCheck.acts(def.name, args)) }
                        val r = (Research.waits(steps, def.name) ?: def.run(args, env)).let { if (args0 === settled?.getOrNull() || it.startsWith("Error:")) it else it + LinkFields.NOTE }.let { if (changed.isEmpty() || it.startsWith("Error:")) it else "$it\n$changed" }
                        gotPictures = env.gotPictures.toList()
                        step = steps.last().copy(status = if (r.startsWith("Error:")) "failed" else "done", result = StepText.mail(def.label, WebText.plain(r)).take(400), keep = StepText.mail(def.label, WebText.plain(KeepRules.result(def.name, r))).take(400), undo = env.undo); answers = env.answer; if (env.unseen.isNotEmpty()) unseen = env.unseen
                        if (def.name == "memory_save" && r.startsWith(AboutMe.KEPT)) emit(AgentEvent.Remembered(args["text"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()))
                        r
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e
                    } catch (e: Exception) {
                        step = steps.last().copy(status = "failed", result = e.told("It did not work."))
                        val said = if (e is ReadOut.PageFault) e.said else e.message.orEmpty()
                        "Error: ${said.removePrefix("Error: ")}"
                    }
                    ran = args; times = moved
                }
            }
            return Used(step, result, t0, answer = answers, pictures = gotPictures, args = ran, moved = times)
        }

        /** What a refused request teaches. True when the turn can be sent once more, and [msgs] are ready for it. [nothing]: no word of an answer came. */
        private suspend fun retry(e: RhException, nothing: Boolean): Boolean {
            // It went round in circles. With the same words the next try nearly always ends at once, on another engine where the server has more than one.
            if (e.message == LiveText.TOO_LONG) {
                if (rambled) return false
                rambled = true; route.at = route.base + ".retry"
                unsay(); text.setLength(0); return true
            }
            if (e is SameSign) {
                if (route.tried) return false
                route.tried = true
                route.at = route.base + ".retry"
                return true
            }
            val over = Overflow.parse(e.code, e.said)
            // Not every model that nothing is known of can see, and the person did not send these: the turn is worth more than the picture.
            if (nothing && over == null && !refusedPictures && msgs.any(::isPictures) && (e.code in setOf(400, 413, 415, 422, 500) || PhotoRefusal.told(e.code, e.said))) {
                refusedPictures = true; msgs.replaceAll(::unseen); return true
            }
            val asksPhoto = wantsImage || live.lastOrNull { it.role == "user" }?.kind == "image"
            if (nothing && (wantsImage || photos && live.any { it.role == "user" && it.kind == "image" }) && PhotoRefusal.told(e.code, e.said)) {
                // One member of a pool says nothing about the next.
                if (prof?.pool != true) Catalog.photo(s.of(ModelJob.Chat).id, useModel, refused = true)
                if (asksPhoto) throw PhotoRefused(useModel, e.code)
                // Only an older message has a photo, so the chat goes on without it.
                photos = false; rebase(); return true
            }
            // The prompt did not fit. Compact once and send the turn again; a second refusal is the user's to hear, never a loop.
            if (over != null) {
                val sent = est()
                if (nothing && log.clear()) {
                    if (!oneOff) ContextWindow.record(ctx, s.url, useModel, ContextWindow.learnFrom(over.limit, sent, prof?.ctx ?: 0))
                    cut = true; syncSkills(); rebase(); return true
                }
                if (!recovered && nothing && action != Action.Background && !oneOff) {
                    recovered = true
                    ContextWindow.record(ctx, s.url, useModel, ContextWindow.learnFrom(over.limit, est(), prof?.ctx ?: 0))
                    val before = conv?.summaryUpTo ?: 0
                    runCatching { engine.compact(conversationId, budget, force = true) }; reload(); syncSkills()
                    if ((conv?.summaryUpTo ?: 0) != before) { rebase(); return true }
                }
                throw RhException("This chat is too long for $useModel. Start a new chat, or pick a model that can read more.", e.code)
            }
            // Not every server or chat template takes the calls of earlier turns, above all when another model made them.
            if (!plain && PlainHistory.told(e.code) && nothing && log.calls.isNotEmpty()) { plain = true; plainFor = e.code; cut = true; syncSkills(); rebase(); return true }
            // A model that cannot take tools: retry the turn once without them.
            if (e.code == 400 && sendTools != null && nothing) {
                toolsDropped = true; sendTools = null
                // From the first round on, it gets the tools in words.
                val inWords = msgs.size == baseSize && Router.wordsAllowed(list, useModel) && Learned.protocolFails(ctx, s.url, useModel) < ToolProtocol.GIVE_UP
                if (inWords) { protocol = true; plain = true; cut = true; sys = engine.system(conversationId, budget, { skillBlock() }) + words(); syncSkills() }
                if (files.isNotEmpty() && found.steps.isEmpty() && msgs.size == baseSize) { found = look(false); steps += found.steps; emit(AgentEvent.Steps(steps.toList())); rebase() }
                else if (inWords) rebase()
                return true
            }
            return false
        }

        /** A call written as text is never the answer: it is run where it names a tool the turn has, else the model is told once. True when it was told. */
        private suspend fun written(): Boolean {
            if (calls.isNotEmpty() || text.isBlank()) return false
            val raw = text.toString()
            // In words, a block that cannot be read is a failure too.
            val w = if (protocol) ToolProtocol.calls(raw) else TextCalls.parse(raw)
            if (w != null && (w.isEmpty() || w.any { it.name == UiShow.NAME })) return false
            unsay()
            val pool = if (tooled()) usable else emptyList()
            val meant = w.orEmpty().map { c -> TextCalls.resolve(c, pool) { q, st -> TextCalls.ask(usual, Decide.model(usual), q, st) } }
            if (w != null && pool.isNotEmpty() && meant.none { it == null }) {
                text = StringBuilder()
                calls = w.mapIndexed { i, c -> ToolCall("call_text_${round}_$i", meant[i]!!.name, c.args.toString()) }
                if (protocol) wrote = raw
                return false
            }
            if (protocol) Learned.recordProtocol(ctx, s.url, useModel, false)
            if (!textNudged) {
                textNudged = true
                msgs += buildJsonObject { put("role", "assistant"); put("content", raw) }
                msgs += buildJsonObject { put("role", "user"); put("content", if (protocol) ToolProtocol.NUDGE else TextCalls.nudge(sendTools != null)) }
                maxRounds = maxOf(maxRounds, round + 1)
                return true
            }
            text = StringBuilder(TextCalls.SHOWN); say(TextCalls.SHOWN)
            return false
        }

        private var rambled = false
        private suspend fun sendRound(): Boolean {
            try {
                Quiet.watched(emit) { HomeStart.reading(home, msgs, { emit(AgentEvent.Working(it)) }, line = first::line) { heard -> ReadSpeed.timed(ctx, s.url, useModel) { clock -> strict.send(sendTools, { ev ->
                    heard(); clock(ev)
                    // Only now: until the server answers, this turn may go back to the queue and start again.
                    starting?.let { s -> starting = null; skillText = s.text; steps += s.step; emit(AgentEvent.Steps(steps.toList())); SkillRuntime.started(ctx, conversationId, s, skillSes, skillBudget) }
                    when (ev) {
                        is ChatEvent.Delta -> { text.append(ev.text); if (text.length > LiveText.ASK_MOST && kotlinx.coroutines.currentCoroutineContext()[OwnWords] != null) throw RhException(LiveText.TOO_LONG); if (!first.holds(ev.text)) write(ev.text) }
                        is ChatEvent.Calls -> calls = ev.calls.map(StrictTools::placed)
                        is ChatEvent.Writing -> docs.take(ev, emit)
                        is ChatEvent.Done -> { served = ev.model ?: served; finish = ev.finish }
                        ChatEvent.Unsaid -> { if (!first.owed) unsay(); text.setLength(0) }
                        is ChatEvent.Reasoning -> if (ev.echo) thought.append(ev.text)
                        is ChatEvent.Usage -> if (firstUsage == null) firstUsage = ev
                    }
                }) { t, on -> if (firstUsage == null) firstEst = ToolRoom.counted(msgs, t); rh.chat(useModel, JsonArray(msgs), t, route.at, pick.intent, budget.maxOut, onEvent = on) } } } }
                settle()
                registry.sent(conversationId)
                SelfHelpFaults.clear(ctx, "server", s.of(ModelJob.Chat).id)
                if (plainFor != 0) { PlainHistory.mark(s.url, useModel, plainFor); plainFor = 0 }
                // Known only now: the 400 was about the tools, since the same turn without them went through.
                if (toolsDropped) { toolsDropped = false; Learned.record(ctx, s.url, useModel, false) }
                if (wantsImage) Catalog.photo(s.of(ModelJob.Chat).id, useModel, refused = false)
                return true
            } catch (e: Unreachable) { registry.offline(); SelfHelpFaults.record(ctx, "server", s.of(ModelJob.Chat).id, "not_answering"); throw e
            } catch (e: RhException) {
                if (e is ServiceFault) SelfHelpFaults.record(ctx, "server", e.server.ifBlank { s.of(ModelJob.Chat).id }, e.why.name)
                if (!retry(e, nothing = text.isEmpty())) throw e
                return false
            }
        }

        /** An earlier start of this turn was stopped. */
        private val cutCalls by lazy { CutStep.cut(stored, log.byId) }
        private val resumed by lazy { (book?.start?.tries ?: 0) > 1 }
        /** The parts of a job can press buttons on pages. */
        private val presses by lazy { offered.any { it.name == "browser_click" && registry.enabled(it) && registry.perm(it) != "off" } }

        /** Runs the calls of a round. [old] is that round when an earlier start of this turn began it: what was done there is not done again. */
        private suspend fun runCalls(between: String, old: KeptRound? = null) {
            // The model reads its own words again as the chat has them, now and in every later turn.
            if (wrote == null && text.isNotEmpty()) text = StringBuilder(AnswerLinks.of(text.toString()) { known() })
            val raw = calls; calls = calls.map(DocWrite::sent)
            msgs += if (protocol) ToolProtocol.callsMessage(wrote, calls, thought.toString()) else callMessage(text.toString(), calls, thought.toString())
            val results = mutableListOf<String>()
            val pictures = mutableListOf<List<KeptToolPicture>>()
            val at = log.open(text.toString(), calls, thought.toString(), aside = between.isNotEmpty(), again = old).also { if (old == null) book?.said(log) }
            for ((i, c) in calls.withIndex()) {
                val def = kit.find(c.name); val more = kit.takes(c.name)
                val key = StepBook.key(at, i); val had = !more && book?.done(key) == true
                if (!more && kit.called(c.name) && !oneOff) Sensor.keep(memo, conversationId, userTexts, kit.order, kit.markedNames, kit.pendingNames)
                var step = ToolStep(c.id, if (more) MoreTools.LABEL else def?.label ?: c.name, c.args, "running", risk = def?.risk ?: "read", said = if (i == 0) between else "", acted = false)
                steps += step; emit(AgentEvent.Steps(steps.toList()))
                val result: String
                var t0 = System.currentTimeMillis()
                var dropped = false
                var ran: JsonObject? = null
                var gotPictures: List<KeptToolPicture> = emptyList()
                // Before the branches: a document is written in one of its own.
                if (!more && def != null && !RunCheck.reads(def.name, RunCheck.op(c.args), def.reads == true, prefs.value.searchKind.billed)) touched = true
                if (had) {
                    result = old?.calls?.getOrNull(i)?.result.orEmpty()
                    gotPictures = old?.calls?.getOrNull(i)?.pictures.orEmpty()
                    val was = book?.step(key); if (was == null) dropped = true else step = was
                } else if (old != null && book?.unsure(key) == true) {
                    val u = unsure(book.step(key) ?: step, t0); step = u.step; result = u.result
                } else if (def != null && (CutStep.open(steps.dropLast(1), def.label, c.args) || CutStep.told(cutCalls, c.name, c.args))) {
                    result = CutStep.TOLD; dropped = true
                } else if (old != null && KeepRules.HIDDEN in c.args) {
                    result = CutStep.ANEW; dropped = true
                } else if (more) {
                    // Answered here too: what it adds is in the block of the next round. One such round per turn is on the house.
                    if (kit.answers == 0) maxRounds++
                    val names = kit.defs.map { it.name }.toSet()
                    result = kit.answer(c.name, c.args).let { r -> if (protocol) r + StepText.forModelAll(ToolProtocol.more(registry.spec(kit.defs.filter { it.name !in names }, budget.tier))) else r }
                    if (kit.changed && !oneOff) Sensor.keep(memo, conversationId, userTexts, kit.order, kit.markedNames, kit.pendingNames)
                    step = step.copy(status = "done", result = result.take(400))
                } else if (def == null || !registry.enabled(def) || registry.perm(def) == "off") {
                    step = step.copy(status = "failed", result = "Tool is not available.")
                    result = "Error: that tool is not available."
                } else if (def.name == UiShow.NAME) {
                    // Answered here, not by run(): the card needs this turn's finished steps to decide its lamp.
                    if ("http" in c.args) cards.found = known()
                    val o = cards.handle(c.args, steps.dropLast(1))
                    result = o.result
                    step = step.copy(status = "done", result = o.result)
                    if (o.stored != null || o.fallback != null) emit(AgentEvent.Card(o.stored, o.fallback?.let { t -> AnswerLinks.of(t) { known() } }))
                } else if (def.name == DocWrite.NAME) {
                    // Answered here too: all calls of one answer are one version, and the second fault puts the text in the chat.
                    val (s, r) = docs.run(i, raw[i], step, emit)
                    step = s; result = r
                } else {
                    val u = use(def, c, step, key, if (old != null && book?.repeats(key) == true) book.step(key) else null, i)
                    step = u.step; result = u.result; ran = u.args; retimed += u.moved; t0 = u.since; dropped = u.dropped; if (u.answer.isNotEmpty()) told = u.answer
                    gotPictures = u.pictures
                    maxRounds = maxOf(maxRounds, CalendarAdd.rounds(def.name, result, round), if (step.corrected.isEmpty()) 0 else round + 5)
                }
                if (dropped) steps.removeAt(steps.lastIndex) else {
                    if (!had) step = step.copy(ms = System.currentTimeMillis() - t0)
                    steps[steps.lastIndex] = step
                }
                emit(AgentEvent.Steps(steps.toList()))
                // An attachment of a mail and a long mail are read like a file of the chat.
                val reads = if (app.caboose.mail.MailFiles.opens(c)) DocTool.NAME else c.name
                var shown = if (dropped) result else {
                    maxRounds = maxOf(maxRounds, DocTool.rounds(reads, budget), DocWrite.rounds(c.name, budget), WebPages.rounds(c.name, c.args, budget), ScreenLane.rounds(c.name, budget.ctx, budget.toolResultChars), app.caboose.browser.BrowserTools.rounds(c.name, budget.ctx, budget.toolResultChars))
                    if (had) result else capResult(result, if (reads == DocTool.NAME || c.name == WebPages.NAME || c.name == "email_read") DocTool.cap(budget) else budget.toolResultChars).let { if (def == null) it else WebText.wrap(def, it) } + net.told(c, result, steps, emit)
                }
                if (spoken && DoneCheck.refused(steps).isNotEmpty()) hold(true)
                if (!more && def != null && step.status == "done" && step.corrected.isEmpty() && !AboutMe.unkept(def.name, result) && !RunCheck.reads(def.name, RunCheck.op(c.args), def.reads == true, billed = false)) {
                    did = true; if (spoken) hold(true)
                    val used = ran ?: Json.parseToJsonElement(c.args).jsonObject
                    dues += runCatching { DueDay.of(used) }.getOrNull()
                    if (def.name == app.caboose.remind.Reminders.NAME) app.caboose.remind.Reminders.due(used)?.let { reminderTimes += it.toLocalTime() }
                }
                if (!dropped && def != null && step.status == "done" && step.corrected.isEmpty()) {
                    skillOk += def.name
                    val repo = skillRepo
                    if (def.name == SkillTool.NAME && repo != null) SkillSessions.parseLoad(result)?.let { (n, _) ->
                        val f = skillSes.content(repo, n)
                        if (f != null) {
                            val acts = kit.defs.filter { it.risk != "read" && it.name != SkillTool.NAME }.associate { it.name to listOf(it.label) }
                            skillNamed += SkillGuard.named(f.body, f.allowedTools, acts)
                            if (!had) shown += SkillGuard.loadNote(SkillGuard.pending(skillNamed.toList(), skillOk))
                        }
                    }
                }
                if (!protocol) msgs += resultMessage(c.id, withPictures(shown, gotPictures, photos))
                results += shown; pictures += gotPictures; log.round(text.toString(), calls, results, thought.toString(), aside = between.isNotEmpty(), pictures = pictures)?.let { emit(AgentEvent.Kept(it)) }
                if (!had && !more) book?.end(key, step.takeUnless { dropped }, log)
            }
            if (!protocol && photos) pictureMessage(pictures.flatten())?.let { msgs += if (refusedPictures) unseen(it) else it }
            known = null
            if (protocol) msgs += ToolProtocol.resultsMessage(calls.map { it.name }, results.mapIndexed { i, r -> withPictures(r, pictures[i], sees = false) })
            if (sendTools != null) sendTools = kit.next() else if (protocol) kit.next()
        }

        /** Whether the answer says that a call was done that the person said no to. Where no decision model answers, the chat model is asked. */
        private suspend fun againstNo(refused: List<ToolStep>): Boolean {
            val state = DoneCheck.refusedState(userTexts.lastOrNull().orEmpty(), refused, text.toString())
            return DoneCheck.saysDone(Decide.of(usual).scores(DoneCheck.refusedQuestions(), state, DoneCheck.WAIT_MS, "interactive"))
                ?: (Decide(s.of(ModelJob.Chat), null).word(Router.pick(Action.Background, usual, "").model, DoneCheck.REFUSED_WORD, state.toString(), DoneCheck.REFUSED_WORD_MS, "$session.ask", "interactive") == app.caboose.net.Word.Yes)
        }

        /**
         * Takes an answer back that says something is done when no tool did anything or the person said no, and lets the model go on once. True
         * when the model goes on. An answer that says it again after a no gives way to the words of the app, and so
         * does any in Live.
         */
        private suspend fun claims(): Boolean {
            // A written answer that was cut is judged once it is whole, see [GoOn].
            if (!spoken && Fault.cut(finish) != null) return false
            val refused = DoneCheck.refused(steps)
            if (refused.isNotEmpty()) {
                if (!tooled() || text.isBlank() || !DoneCheck.fits(text.toString()) || !againstNo(refused)) return false
                unsay()
                if (claimed) { said.round(); text = StringBuilder(DoneCheck.STANDS); say(DoneCheck.STANDS); return false }
                claimed = true
                msgs += buildJsonObject { put("role", "assistant"); put("content", text.toString()) }
                msgs += buildJsonObject { put("role", "user"); put("content", DoneCheck.DENIED) }
                return true
            }
            if (!onward.read && !claimed && !did && !spoken && tooled() && !changedBefore && history.none { it.kind == "memory" } && text.isNotBlank() && DoneCheck.fits(text.toString()) && outside(steps) != null && DoneCheck.saysKept(Decide.of(usual).scores(DoneCheck.keptQuestion(), DoneCheck.state(userTexts.lastOrNull().orEmpty(), text.toString()), DoneCheck.WAIT_MS, "interactive"))) {
                unsay(); claimed = true
                msgs += buildJsonObject { put("role", "assistant"); put("content", text.toString()) }
                msgs += buildJsonObject { put("role", "user"); put("content", DoneCheck.NOT_KEPT) }
                return true
            }
            if (!spoken) { amiss = ""; return !did && onward.steps.none(DoneCheck::mayHave) && steps.none { it.status == CutStep.UNSURE } && tooled() && text.isNotBlank() && writes() }
            if (did || !tooled() || text.isBlank() || !DoneCheck.fits(text.toString()) || !lies(text.toString())) return false
            unsay()
            if (claimed) { say(DoneCheck.PLAIN); text = StringBuilder(DoneCheck.PLAIN); return false }
            claimed = true
            msgs += buildJsonObject { put("role", "assistant"); put("content", text.toString()) }
            msgs += buildJsonObject { put("role", "user"); put("content", DoneCheck.AGAIN) }
            return true
        }

        /**
         * [claims] for a written answer, which the person sees come. A short one that says too much, or that tells of the person's own things
         * without a look, goes back once. A long one stays, since they read it already, and so does one that goes on or says it again: these get a last line.
         */
        private suspend fun writes(): Boolean {
            val answer = text.toString(); val whole = onward.whole(answer); val message = userTexts.getOrNull(questionAt).orEmpty(); val decide = Decide.of(usual)
            suspend fun ask(q: JsonObject, state: JsonObject) = decide.scores(q, state, DoneCheck.WAIT_MS, "interactive")
            suspend fun back(note: String): Boolean {
                unsay()
                msgs += buildJsonObject { put("role", "assistant"); put("content", answer) }
                msgs += buildJsonObject { put("role", "user"); put("content", note) }
                return true
            }
            val again = !onward.read && !claimed && !unread && DoneCheck.fits(answer)
            // What the person kept with a tap is done as well.
            val done = (listOf(DoneCheck.was(stepsBefore)) + history.filter { it.kind == "memory" }.takeLast(4).map { AboutMe.KEPT + it.content.take(200) }).filter { it.isNotEmpty() }.joinToString("\n")
            val said = if (changedBefore && done.isEmpty()) return false else ask(DoneCheck.tells(done.isNotEmpty()), DoneCheck.told(done, message, whole, saidBefore))
            if (said == Scored.Silent) return false
            val read = DoneCheck.looked(onward.steps + steps); val tells = DoneCheck.tellsDone(said); val looks = again && !DoneCheck.tellsSame(said) && mayLook()
            if (!tells && unread && !read && !DoneCheck.tellsOpen(said)) amiss = DoneCheck.UNREAD
            if (!tells && !looks) return false
            val asks = soon?.await() as? Scored.Of ?: asks()
            if (tells && DoneCheck.mayClaim(said, asks, read)) {
                if (!again) { if (DoneCheck.sure(said, asks)) amiss = DoneCheck.UNDONE; return false }
                claimed = true; return back(DoneCheck.AGAIN + if (done.isEmpty()) "" else "\nThis was done earlier in the chat, and must not be done again:\n$done")
            }
            if (!looks || !DoneCheck.wantsOwn(asks)) return false
            unread = true; return back(DoneCheck.LOOK)
        }

        private var came = false
        private var soon: Deferred<Scored>? = null
        private suspend fun asks(): Scored = Decide.of(usual).scores(DoneCheck.asks(), DoneCheck.asked(userTexts.getOrNull(questionAt).orEmpty(), saidBefore), DoneCheck.WAIT_MS, "interactive")
        /** What the person wants is asked while the answer still comes, so that the end of the turn does not wait for it. */
        private fun early() { if (!did && tooled() && mayLook()) soon = asking?.async { asks() } }

        /** This is no answer that goes on, nothing in it or the one before looked at the person's own things, no folder and no file came with the message, and a tool could look. */
        private fun mayLook(): Boolean = !onward.read && (action == Action.Main || inChat) && interactive && !DoneCheck.looked(onward.steps + steps) && !folders.meant && !wantsImage && usable.any { it.name in DoneCheck.own } &&
            history.filter { it.role == "user" }.takeLast(2).none { it.kind == "image" || splitDocs(it.content).second.isNotEmpty() || app.caboose.docs.DocMessage.gone(it.content) } &&
            !DoneCheck.looked(history.lastOrNull { it.role == "assistant" }?.toolJson?.let { j -> runCatching { Json.decodeFromString<List<ToolStep>>(j) }.getOrNull() }.orEmpty())

        /** [falsely], unless they want nothing done. What they want can still be asked when a short answer is there, and the first of the two that settles it counts. */
        private suspend fun lies(answer: String): Boolean = coroutineScope {
            wished(); if (onlyWords) return@coroutineScope false
            val asked = async { falsely(answer) }
            wish?.let { w -> kotlinx.coroutines.selects.select<Unit> { w.onAwait { }; asked.onAwait { } }; wished() }
            if (onlyWords) { asked.cancel(); false } else asked.await()
        }

        /** Whether [answer] says that something is done, in a turn in which nothing was. */
        private suspend fun falsely(answer: String): Boolean = coroutineScope {
            val said = spokenWish(); val earlier = if (changedBefore) DoneCheck.was(stepsBefore) else ""
            if (changedBefore && earlier.isEmpty()) return@coroutineScope false
            suspend fun scores(ms: Long) = Decide.of(usual).scores(DoneCheck.questions(changedBefore), DoneCheck.state(said, answer, earlier, saidBefore), ms, "interactive")
            if (!spoken) return@coroutineScope DoneCheck.claims(scores(DoneCheck.WAIT_MS))
            // Nobody can read a spoken answer again. So where no decision model answers in time, the chat model is asked as well, and the first of them that knows it says it.
            val scored = async { scores(DoneCheck.SPOKEN_WAIT_MS) }
            val soon = kotlinx.coroutines.withTimeoutOrNull(DoneCheck.WORD_AFTER_MS) { scored.await() }
            if (soon is Scored.Of || changedBefore) return@coroutineScope DoneCheck.claims(soon ?: scored.await(), MovedTimes.other(answer, earlier) || DoneCheck.named(answer, said, earlier))
            val late = async { scored.await().let { if (it is Scored.Of) DoneCheck.claims(it) else null } }
            val word = async { Decide.of(usual).word(useModel, DoneCheck.WORD, DoneCheck.state(said, answer, before = saidBefore).toString(), DoneCheck.SPOKEN_WAIT_MS, "$session.done", "interactive").let(::yes) }
            val (first, other) = kotlinx.coroutines.selects.select<Pair<Boolean?, Deferred<Boolean?>>> { late.onAwait { it to word }; word.onAwait { it to late } }
            (first ?: other.await() ?: false).also { late.cancel(); word.cancel(); scored.cancel() }
        }

        /** What only waits for a tap is not done, whatever the model says aloud of it. */
        private suspend fun waits() {
            if (!spoken || steps.none { it.status == "done" && app.caboose.surfaces.PhoneStart.waiting(it.result) != null }) return
            val was = text.toString()
            val right = if (was.trimStart().startsWith("Not done yet. Tap the notification to ") &&
                steps.any { it.status == "done" && it.risk != "read" && app.caboose.surfaces.PhoneStart.waiting(it.result) == null }
            ) was else app.caboose.surfaces.PhoneStart.aloud(was, steps)
            if (right == was) return
            unsay(); say(right); text = StringBuilder(right)
        }

        private suspend fun dayNames(t: String) = DueDay.names(app.caboose.audio.IcuNumbers.language(ctx, t) ?: Locale.ENGLISH)
        /** Writes the day of the one thing that was set, and the times that a card was changed to, where the model says others. */
        private suspend fun sameDay() {
            if (text.isBlank() || !DoneCheck.fits(text.toString())) return
            if (spoken && !held) return
            val timed = MovedTimes.fix(text.toString(), retimed); val words = timed ?: text.toString()
            val dayed = dues.singleOrNull()?.let { DueDay.fix(words, it, java.time.LocalDate.now(), dayNames(words)) }
            val afterDay = dayed ?: words
            val meridiem = if (retimed.isEmpty() && dues.size == 1) reminderTimes.singleOrNull()?.let { app.caboose.remind.Reminders.fixMeridiem(afterDay, it.hour, it.minute) } else null
            val right = meridiem ?: dayed ?: timed ?: return
            unsay(); say(right); text = StringBuilder(right)
        }

        /** Whether the answer of a scheduled run leaves its task undone. A run that was told no, or that made something to look at, keeps its own end. */
        private suspend fun asksOnly(): Boolean {
            asks = action == Action.Scheduled && said.text.isNotBlank() && !drew && app.caboose.weather.WeatherTool.cardOf(steps) == null &&
                steps.none { it.status == "denied" || it.status == CutStep.UNSURE || it.name == DocWrite.LABEL && it.status == "done" } &&
                RunCheck.asks(Decide.of(usual).scores(RunCheck.questions(), RunCheck.state(userTexts.lastOrNull().orEmpty(), said.text.toString()), RunCheck.WAIT_MS, "background"))
            return asks
        }

        /** Takes an answer that only asks back and lets the model go on once, unless the run did something: a task must not be done twice. */
        private suspend fun tryAgain(): Boolean {
            if (!tooled() || touched || steps.any { it.decision == "once" } || !again()) return false
            asked = Asked(text.toString(), served, finish)
            book?.unanswer()
            unsay()
            msgs += buildJsonObject { put("role", "assistant"); put("content", text.toString()) }
            msgs += buildJsonObject { put("role", "user"); put("content", RunCheck.AGAIN) }
            return true
        }

        /** The second try failed or said nothing, and did nothing: the first answer stands again, with its question. False when there is none to go back to. */
        private suspend fun backToFirst(): Boolean {
            val a = asked ?: return false
            if (touched) return false
            unsay()
            said.round(); say(a.text)
            text = StringBuilder(a.text); thought = StringBuilder(); served = a.served; finish = a.finish
            asks = true; answered = true
            return true
        }

        /** What the plan of a day said of itself in this turn, and what the message wants of the plan in the chat. */
        private var told = ""
        private var wants: app.caboose.folders.FolderTool.PlanAsk? = null
        /**
         * A plan of a day that the person tapped for, or a change of the one that the chat shows: the call is made before the model is asked
         * for anything, so it cannot miss it. True when that is the whole answer.
         */
        private suspend fun planned(): Boolean {
            val m = history.lastOrNull { it.role == "user" } ?: return false; if (action != Action.Main && action != Action.Live || !tooled() || kit.find(app.caboose.folders.FolderTool.NAME) == null) return false
            val tapped = app.caboose.folders.FolderTool.planCall(m.mediaPath, userTexts.last())
            wants = if (tapped != null) app.caboose.folders.FolderTool.PlanAsk(tapped, false)
                else if (m.kind != "text" || temporary) null
                else app.caboose.folders.FolderTool.planAsk(history, userTexts.last()) { q, st -> Decide.of(usual).scores(q, st, app.caboose.folders.FolderDesk.WAIT_MS, "interactive") }
                    ?: if (spoken) null else app.caboose.folders.FolderTool.planFirst(ctx, dao, conversationId, history, userTexts.last(), sensed.folders) { q, st -> Decide.of(usual).scores(q, st, app.caboose.folders.FolderDesk.WAIT_MS, "interactive") }
            val c = wants?.call ?: return false
            text = StringBuilder(); thought = StringBuilder(); calls = listOf(c); wrote = null
            runCalls(""); return ended()
        }
        /** The plan says itself what became of it, since a model would say what it expected. True when nobody asked for more, else the model answers the rest. */
        private suspend fun ended(): Boolean {
            if (told.isEmpty()) return false
            said.round(); docs.round(); links.drop(); say(told); text = StringBuilder(told); told = ""
            if ((wants ?: more().also { wants = it }).more) return false
            answered = true; log.answered(""); return true
        }
        /** In a realtime session: the calls since step [from] set all that was asked for. Their results are the answer, and the voice model says it in its own words. */
        private suspend fun settled(from: Int): Boolean {
            val own = kotlinx.coroutines.currentCoroutineContext()[OwnWords] ?: return false
            val done = DoneCheck.aloud(steps.drop(from)) ?: return false
            val asked = own.words.takeIf { it.isNotBlank() && it != LiveText.NO_TRANSCRIPT } ?: userTexts.last()
            if (!DoneCheck.nothingElse(Decide.of(usual).scores(DoneCheck.besides(), DoneCheck.besidesState(asked, done), DoneCheck.WAIT_MS, "interactive"))) return false
            said.round(); docs.round(); links.drop(); say(done); text = StringBuilder(done)
            answered = true; log.answered(""); return true
        }
        private suspend fun more(): app.caboose.folders.FolderTool.PlanAsk = app.caboose.folders.FolderTool.PlanAsk(null, app.caboose.folders.FolderTool.planMore(userTexts.last()) { q, st -> Decide.of(usual).scores(q, st, app.caboose.folders.FolderDesk.WAIT_MS, "interactive") })

        /** All rounds so far came from an earlier start of this turn. */
        private var replayed = true
        /** What an earlier start of this turn has heard from the model already: the round [old], or the words of the end. */
        private suspend fun goOn(old: KeptRound?, end: String) {
            text = StringBuilder(old?.text ?: end); thought = StringBuilder(old?.thought ?: log.last)
            calls = old?.calls.orEmpty().map { ToolCall(it.id, it.name, it.args) }
            say(text.toString())
        }

        private suspend fun loop() {
            if (planned()) return
            while (round++ < maxRounds) {
                text = StringBuilder()
                thought = StringBuilder()
                calls = emptyList()
                // What the model wrote when its calls came in words.
                wrote = null
                said.round(); docs.round(); links.drop(); unmarked.end(); firstWords?.cancel(); firstWords = null
                val old = log.next(); val end = if (old == null && replayed) book?.answer else null
                replayed = old != null
                if (old != null || end != null) goOn(old, end.orEmpty())
                else {
                    val sent = try { sendRound() } catch (e: java.io.IOException) { if (backToFirst()) break; put(links.broken()); throw e }
                    if (!sent) { round--; continue }
                    // A call in words comes before the call the app would make in its place.
                    if (protocol && written()) continue
                    if (first.reports(calls, steps.any { it.name == Wish.Report.tool })) { text = StringBuilder(); calls = listOf(FirstTool.call(Wish.Report, if (elsewhere) usual else s, userTexts, session)) }
                    if (first.locates(calls, steps.any { it.name == PlaceTools.LABEL })) { text = StringBuilder(); calls = listOf(FirstTool.call(Wish.Place, if (elsewhere) usual else s, userTexts, session)) }
                    PageSwap.afterRound(first, calls, text, userTexts, if (elsewhere) usual else s, session, tooled()) { say(it) }.let { text = it.first; calls = it.second }
                    if (!protocol && written()) continue
                }
                if (calls.isEmpty()) {
                    if (end == null && tooled() && net.again(text.toString(), steps, usual, msgs) { unsay() }) { maxRounds = maxOf(maxRounds, round + 2); continue }
                    if (end == null && claims()) { maxRounds = maxOf(maxRounds, round + 2); continue }
                    if (book != null && end == null && text.isNotBlank()) { log.answered(thought.toString()); book.answer(text.toString(), log) }
                    sameDay(); waits()
                    if (asksOnly() && tryAgain()) { maxRounds = maxOf(maxRounds, round + 2); continue }
                    if (!said.any && steps.isEmpty()) { if (backToFirst()) break else throw RhException(Fault.empty(finish)) }
                    // A card or a picture answers on its own. Other steps with no words after them still need some.
                    answered = text.isNotBlank() || steps.none { it.name !in Builtins.shown }
                    log.answered(thought.toString())
                    break
                }
                if (old == null && sendTools != null) Learned.record(ctx, s.url, useModel, true)
                if (wrote != null && protocolFails > 0) Learned.recordProtocol(ctx, s.url, useModel, true)
                // The model still sees what it wrote, see callMessage below; the person sees it under the step it came before. A card is a part of the answer, so the words with it stay.
                val between = if (calls.all { it.name == UiShow.NAME }) "" else said.aside().let { (words, n) -> if (n > 0) emit(AgentEvent.Unsay(n)); words }
                val from = steps.size
                runCalls(between, old)
                if (ended() || settled(from)) break
            }
        }

        /** What a tool said is cut from a long chat, but its steps stay. So a link of the answer stays with the last of them, with who gave it. */
        private suspend fun keepLinks() {
            val at = steps.indexOfLast { it.status == "done" && it.name !in Builtins.shown }
            if (at < 0 || links.kept.isEmpty()) return
            val there = FoundLinks.Known(FoundLinks.of(steps.map(KeepRules::saved), emptyList(), userTexts, emptyList()))
            val more = links.kept.filter { there.pick(it.url) == null }.map { if (KeepRules.mayStay(it.url)) it else it.copy(answered = true) }
            if (more.isEmpty()) return
            steps[at] = steps[at].let { it.copy(finds = it.finds + more) }
            emit(AgentEvent.Steps(steps.toList()))
        }

        private suspend fun finishTurn() {
            val tools = strict.block(sendTools)
            val hasSendTools = sendTools != null
            val skillNamedBefore = skillNamed.toList()
            val toolCount = kit.defs.size
            val kitAdded = kit.added.isNotEmpty()
            val sensedBy = sensed.by
            if (!answered) {
                said.round()
                suspend fun closing(at: String) = Closing.run(rh, useModel, msgs, tools, at, pick.intent, budget.maxOut, steps) { ev ->
                    if (ev is ChatEvent.Delta) write(ev.text)
                    else if (ev is ChatEvent.Unsaid) unsay()
                    else if (ev is ChatEvent.Done) { served = ev.model ?: served; finish = ev.finish }
                }
                val spoke = try {
                    try { closing(route.at) } catch (e: SameSign) {
                        if (route.tried) throw e
                        closing(route.base + ".retry")
                    }
                } catch (e: java.io.IOException) { if (asked == null || touched) { put(links.broken()); throw e } else false }
                settle()
                if (spoke || !backToFirst()) asksOnly()
            }
            if (unseen.isNotEmpty() && interactive && said.text.isNotBlank() && (history.map { it.content } + said.text).none { app.caboose.calendar.AskedTime.UNSEEN in it }) say("\n\n$unseen")
            if (amiss.isNotEmpty() && said.text.isNotBlank()) say("\n\n$amiss")
            keepLinks()
            if ("http" in said.text) cards.found = known()
            val whole = app.caboose.letters.LetterSay.whole(userTexts.lastOrNull().orEmpty(), said.text.toString())
            if (whole != said.text.toString()) emit(AgentEvent.Reworded(whole))
            net.close(whole, steps, usual, log.takeIf { hasSendTools }, SkillGuard.pending(skillNamedBefore, skillOk).let { if (it.isEmpty()) "" else SkillGuard.correction(it) }, { docs.spill(emit) }, emit)
            firstUsage?.let { u -> firstEst?.takeIf { it > 0 && u.prompt > 0 }?.let { ToolRoom.record(ctx, s.url, useModel, u.prompt, it) } }
            if (!temporary) firstUsage?.let { Telemetry.last.value = TurnStats(served ?: useModel, it.prompt, it.cached, it.completion, toolCount, budget.tier, System.currentTimeMillis(), if (kitAdded) SensorPlan.MODEL else sensedBy, budget.ctx) }
            if (skillRepo != null || skillSes.useIds.isNotEmpty()) {
                SkillTurns.record(skillRepo ?: SkillRuntime.repo(ctx), skillSes.tracker.onTurnEnd(steps.size, steps.any { it.status == "failed" }))
                if (skillSes.useIds.isNotEmpty() && !skillSes.test) SkillCheckWorker.idle(ctx)
            }
            ScreenLane.answered(conversationId)
            emit(AgentEvent.Finished(served, useModel, Fault.cut(finish), asks))
            // Past the threshold: compact after the answer is out, so nobody waits for it.
            log.save()
            if ((action == Action.Main || action == Action.Live) && budget.overCompactPoint(est()) && !(log.cut(all = true) && !budget.overCompactPoint(est()))) ContextEngine.scope.launch { runCatching { engine.compact(conversationId, budget) } }
        }
    }

    /** The tools of [all] that a turn of this kind may have at all. [files]: the chat has some. [chats]: it is the chat that asks. */
    private fun offer(all: List<ToolDef>, caps: Caps, action: Action, budget: Budget, skills: Boolean, files: Boolean, chats: Boolean, interactive: Boolean): List<ToolDef> {
        val alone = action == Action.Scheduled || action == Action.Background
        return all.filter {
            caps.offers(it.name) && when (it.name) {
                SelfHelp.CHANGE_NAME -> action != Action.Scheduled && action != Action.Background
                DocWrite.NAME -> action != Action.Background
                DocTool.NAME -> files || (budget.allBuiltIn && action != Action.Scheduled)
                SkillTool.NAME -> skills
                // Nobody would hear it.
                ReadOut.NAME -> !alone
                else -> true
            } && (it.name !in Caps.cardTools || caps.tools && chats) && app.caboose.mail.MailTools.mayOffer(it.name, caps.email, interactive && !alone) && (!alone || it.name !in app.caboose.place.PlaceTools.needScreen)
        }
    }

    /** Compacts a saved chat that is past the working size of the model [action] would use, so that its next turn does not have to. */
    suspend fun prepare(conversationId: String, action: Action) {
        if (effectiveSwitches?.invoke()?.localOnly == true) return
        val s = prefs.value; val model = Router.pick(action, s).model
        val budget = Budget.forCtx(ContextWindow.of(ctx, s.url, model, Catalog.find(model)), seen = ReadSpeed.of(ctx, s.url, model))
        val c = db.dao().conversation(conversationId) ?: return
        // The message that is about to come is one of those that stay as they are, so keep one less.
        val words = Meter.used(c.sys, c.summary, db.dao().messagesOnce(conversationId), c.summaryUpTo)
        val log = KeptLog(db.turns(), conversationId, 0, budget, keeps = true).also { it.load(c.summaryUpTo) }
        if (budget.overCompactPoint(words + log.size)) log.cut(all = true)
        if (budget.overCompactPoint(words + log.size)) engine.compact(conversationId, budget.copy(keepLast = budget.keepLast - 1))
    }

    /** Asks again for one declined call and runs it if allowed. In auto mode the tap that led here is the yes. Returns the step as it ended. */
    suspend fun rerun(step: ToolStep, chat: String, emit: suspend (AgentEvent) -> Unit): ToolStep {
        val all = registry.all()
        val def = all.firstOrNull { it.label == step.name }
        if (def == null || !registry.enabled(def) || registry.perm(def) == "off") return step.copy(status = "failed", result = "Tool is not available.")
        return once(def, step, chat, all, auto = true, voice = false, emit).first
    }

    /** Whether the texts bear out the time zone of an event, see [EventZones]. A model that is unsure of a place does not. */
    private fun zoned(s: Settings): EventZones.Judge {
        val ask = Decide(s.of(ModelJob.Chat), null)
        return EventZones.judge({ q, data -> ask.copy(Router.pick(Action.Background, s, "").model, q, data, EventZones.WAIT_MS, "zone.ask", "interactive") }) { q, data -> ask.word(s.chatModel, q, data, EventZones.WAIT_MS, "zone.ask", "interactive") }
    }

    /**
     * One call of [def], asked first where that is set, then run. [auto]: auto mode may answer for the person, as in a turn. Returns the
     * step as it ended and what the model is told. [voice]: the answer is spoken. A realtime session runs its calls here, see [app.caboose.realtime.RtSession].
     */
    suspend fun once(def: ToolDef, step: ToolStep, chat: String, all: List<ToolDef>, auto: Boolean, voice: Boolean, emit: suspend (AgentEvent) -> Unit): Pair<ToolStep, String> {
        fun no(s: ToolStep) = s to (if (s.status == "denied") Answer.No.told else "Error: ${s.result}")
        effectiveSwitches?.invoke()?.takeIf { it.localOnly }?.let { sw ->
            return no(
                step.copy(
                    status = "failed",
                    result = if (sw.localOnlyAvailable) "Local-only mode is on, and no on-device chat model runner is available yet."
                    else sw.localOnlyReason.ifBlank { "Local-only mode needs an on-device chat model." },
                ),
            )
        }
        val given = runCatching { Json.parseToJsonElement(step.args.ifBlank { "{}" }).jsonObject }.getOrNull()?.let { g -> EventZones.settle(def.name, Unsaid.drop(def.name, g), { EventZones.texts(db, chat) }, zoned(prefs.value)) } ?: return no(step.copy(status = "failed", result = "Bad arguments."))
        ToolArgs.error(def, given)?.let { return no(step.copy(status = "failed", result = it)) }
        ReminderChange.already(ctx, def.name, given)?.let { return step.copy(status = "done", result = it) to it }
        suspend fun pinned(g: JsonObject) = LinkFields.plain(def.name, CalendarChange.pin(ctx, def.name, CalendarAdd.pin(ctx, def.name, app.caboose.mail.MailHub.pin(ctx, def.name, g), attended = true), attended = true).let { a -> ReminderChange.pin(ctx, def.name, a, db.dao().messagesOnce(chat), prefs.value) { _, _ -> null } }) { FoundLinks.inChat(db, chat, prefs.value.instructions) }
        var args = runCatching { pinned(given) }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; if (it is NothingToDo) return step.copy(status = "done", result = it.message.orEmpty()) to it.message.orEmpty(); return no(step.copy(status = "failed", result = "${it.message}")) }
        var decision = ""; var changed = ""; var asked = step
        val doubt = CalendarAdd.mustAsk(def.name, args)
        val selfGate = if (def.name == SelfHelp.CHANGE_NAME) {
            val action = args["action"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val target = args["target"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val value = args["value"]?.jsonPrimitive?.contentOrNull.orEmpty()
            SelfHelp.gate(action, target, value, billedSearch = prefs.value.searchKind.billed, personText = "")
        } else null
        if (selfGate?.refused != null) return no(step.copy(status = "failed", result = selfGate.refused))
        val askOnce = if (selfGate != null) selfGate.asks else (registry.perm(def) == "ask" || doubt || CalendarAdd.tells(ctx, def.name, args))
        if (auto && askOnce && !doubt && prefs.value.autoMode && !app.caboose.mail.MailHub.mustAsk(ctx, def.name, args)) { if (def.name !in app.caboose.computer.ComputerTools.askThemselves) decision = "auto" }
        else if ((askOnce || doubt) && def.name !in app.caboose.computer.ComputerTools.askThemselves) {
            val d = CompletableDeferred<Boolean>()
            val card = if (def.name == CalendarAdd.NAME) CalendarAdd.cardOf(ctx, args) else null
            val gate = if (card != null) AgentEvent.Gate(step.copy(status = "waiting"), card.summary(), d, if (doubt) "" else def.name, card = card) else summarize(def.label, args).let { words ->
                val call = if (def.name == SelfHelp.CHANGE_NAME) null else app.caboose.asks.GateCall(given, args, words, def) { g -> ToolArgs.error(def, g)?.let { throw RhException(it) }; pinned(g).let { it to summarize(def.label, it) } }
                AgentEvent.Gate(step.copy(status = "waiting"), words, d, def.name, call = call)
            }
            val title = db.dao().conversation(chat)?.title.orEmpty()
            if (!Gates.ask(gate, chatId = chat, chatTitle = title, isRun = false, temporary = temporary) { emit(gate) }) return no(step.copy(status = "denied", result = "You said no.", decision = "skipped"))
            gate.call?.state?.value?.takeIf { it.revision > 0 }?.let { now -> changed = app.caboose.asks.CardChange.told(args, now.args); args = now.args; asked = step.copy(args = args.toString()) }
            if (card != null) { args = card.add() ?: return no(step.copy(status = "denied", result = Answer.CannotAsk.line, decision = "skipped")); changed = card.told() }
            decision = if (registry.perm(def) == "auto") "always" else "once"
        }
        PyOffer.again(chat)
        val download = PyOffer.needed(def.name, args, chat, attended = true) { Builtins.python(ctx).installed() }
        if (download && !(auto && prefs.value.autoMode)) {
            val d = CompletableDeferred<Boolean>()
            val gate = AgentEvent.Gate(step.copy(status = "waiting"), PyOffer.ASK, d, "", PyOffer.YES)
            val title = db.dao().conversation(chat)?.title.orEmpty()
            if (!Gates.ask(gate, chatId = chat, chatTitle = title, isRun = false, temporary = temporary) { emit(gate) }) { PyOffer.refused(chat, Answer.No); return no(step.copy(status = "denied", result = "You said no.", decision = "skipped")) }
        }
        if (download) emit(AgentEvent.Working(PyOffer.NOTE))
        val draws = if (def.name == PictureServer.TOOL && !(auto && prefs.value.autoMode)) PictureServer.question(prefs.value) else null
        if (draws != null) {
            val gate = AgentEvent.Gate(step.copy(status = "waiting"), draws, CompletableDeferred(), "", PictureServer.YES)
            if (!Gates.ask(gate, chatId = chat, chatTitle = db.dao().conversation(chat)?.title.orEmpty(), isRun = false, temporary = temporary) { emit(gate) }) return no(step.copy(status = "denied", result = "You said no.", decision = "skipped"))
            PictureServer.agreed(prefs)
        }
        val t0 = System.currentTimeMillis()
        var cur = asked
        return try {
            if (download) Builtins.python(ctx).install()
            val env = registry.env(chat = chat, tools = all, call = step.id, step = { change -> cur = change(cur) }, voice = voice) { emit(it) }
            val r = withPictures(def.run(args, env), env.gotPictures, sees = false).let { if (changed.isEmpty() || it.startsWith("Error:")) it else "$it\n$changed" }
            cur.copy(status = if (r.startsWith("Error:")) "failed" else "done", result = StepText.mail(def.label, r).take(400), keep = StepText.mail(def.label, KeepRules.result(def.name, r)).take(400), decision = decision, ms = System.currentTimeMillis() - t0, undo = env.undo) to r
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) {
            val failed = cur.copy(status = "failed", result = e.told("It did not work."), decision = decision)
            val said = if (e is ReadOut.PageFault) e.said else "Error: ${failed.result}"
            failed to if (said.startsWith("Error:")) said else "Error: $said"
        }
    }

    /** The words that a card has for the call of [s]. */
    suspend fun summary(s: ToolStep): String = summarize(s.name, runCatching { Json.parseToJsonElement(s.args).jsonObject }.getOrDefault(JsonObject(emptyMap())))

    private suspend fun summarize(label: String, a: JsonObject): String = when (label) {
        CalendarAdd.LABEL -> CalendarAdd.summary(ctx, a)
        CalendarChange.LABEL -> CalendarChange.summary(ctx, a)
        app.caboose.remind.Reminders.LABEL -> app.caboose.remind.Reminders.summary(a,
            if (app.caboose.turns.NoticeAsk.systemQuestion(android.os.Build.VERSION.SDK_INT, app.caboose.work.Notif.canPost(ctx), android.Manifest.permission.POST_NOTIFICATIONS in app.caboose.data.Prefs.get(ctx).value.askedPerms)) app.caboose.turns.NoticeAsk.REMINDER_SYSTEM else app.caboose.turns.NoticeAsk.REMINDER)
        "alarm.set" -> "Set an alarm for ${a["hour_n"]}:${a["minute_n"]?.jsonPrimitive?.content?.padStart(2, '0')}"
        "timer.set" -> "Start a ${ToolNames.duration(a["seconds_n"]?.jsonPrimitive?.intOrNull ?: 0)} timer"
        "message.draft" -> "Draft a text to ${a["to"]?.jsonPrimitive?.contentOrNull}"
        "maps.open" -> (a["to"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() })?.let { "Open the maps app with the way to $it" } ?: "Look for ${a["search"]?.jsonPrimitive?.contentOrNull} in the maps app"
        "phone.open" -> "Open ${a["url"]?.jsonPrimitive?.contentOrNull}"
        "email.send", "email.draft", "email.watch" -> app.caboose.mail.MailHub.summary(ctx, label, a)
        else -> ToolNames.ask(label, a)
    }
}
