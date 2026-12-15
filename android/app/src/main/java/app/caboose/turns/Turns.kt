package app.caboose.turns

import app.caboose.agent.AgentEvent
import app.caboose.ui.LiveTurn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How an answer ended, for somebody who was not looking. Null on a turn means that there is nothing to tell. */
enum class End {
    Ready, Cut;

    companion object {
        /** [some]: part of an answer came. [whole]: the model said that it was done, and nothing cut it short. One that never began is not told: the thread has the reason. */
        fun of(some: Boolean, whole: Boolean, cut: Boolean): End? = if (!some) null else if (cut) Cut else if (whole) Ready else null
    }
}

/** Android ended the work, not the user. What came so far is kept, with a card that says so. */
class SystemStop : CancellationException("ended by Android") {
    companion object {
        const val WHY = "Android stopped Caboose before the answer was finished."
        /** [e] can come wrapped in the cancellation of whatever was waiting. */
        fun isIn(e: Throwable) = generateSequence(e) { it.cause }.any { it is SystemStop }
    }
}

/** The answers of one open chat, one at a time. It belongs to the chat and not to a screen, so leaving the chat or the app does not end it. */
class Turn(val temporary: Boolean = false, @Volatile var chat: String? = null) {
    /** What is on the screen of the answer being written, null when there is none. */
    val live = MutableStateFlow<LiveTurn?>(null)
    @Volatile var job: Job? = null
    /** The folder that a chat is begun about, until it has its first message, see [app.caboose.folders.FolderChats]. */
    @Volatile var about = ""
    /** A Live session that writes into this chat. */
    @Volatile var talk: Job? = null
    @Volatile var end: End? = null
    /** It uses other apps for the user. Screen control then asks and reports with notices of its own. */
    @Volatile var onScreen = false
    val busy get() = job?.isActive == true
    /** Sets [end] for the words of an answer, see [End.of]. Without any it stays as it is: a drawing has none and has set it already. */
    fun told(some: Boolean, whole: Boolean, cut: Boolean) { End.of(some, whole, cut)?.let { end = it } }
}

/** The words of an answer as they come. What the thread keeps in the end and what [live] shows, and so what the [Journal] writes down, are always the same. */
class Words(private val live: MutableStateFlow<LiveTurn?>) {
    private val text = StringBuilder()
    val isEmpty get() = text.isEmpty()
    fun add(ev: AgentEvent.Text) { text.append(ev.delta); live.update { (it ?: LiveTurn()).copy(text = text.toString(), working = "") } }
    /** The last words were thinking. They go everywhere at once. */
    fun take(ev: AgentEvent.Unsay) { ev.from(text); live.update { it?.copy(text = text.toString()) } }
    fun put(ev: AgentEvent.Reworded) { text.setLength(0); text.append(ev.text); live.update { it?.copy(text = ev.text) } }
    override fun toString() = text.toString()
}

/** Every answer being written now, in any chat. They run here and not in a view model, which ends with its window. */
class TurnBook(private val scope: CoroutineScope, private val ended: suspend (Turn) -> Unit) {
    private val _running = MutableStateFlow<List<Turn>>(emptyList())
    val running: StateFlow<List<Turn>> = _running
    /** The chat the user has before their eyes, null when that is none. */
    val seen = MutableStateFlow<Turn?>(null)

    fun start(t: Turn, body: suspend CoroutineScope.() -> Unit): Job {
        t.end = null; t.onScreen = false
        val j = scope.launch(start = CoroutineStart.LAZY) {
            // Also after Android has ended the work: then the notice is the only thing that still tells.
            try { body() } finally { if (t.end != null) withContext(NonCancellable) { ended(t) } }
        }
        t.job = j
        _running.update { l -> if (t in l) l else l + t }
        j.invokeOnCompletion { if (t.job === j) _running.update { l -> l - t } }
        j.start()
        return j
    }

    /** The running answer of a saved chat. */
    fun of(chat: String): Turn? = _running.value.firstOrNull { !it.temporary && it.chat == chat }

    /** Whether [t] is out of sight. Turning or folding the phone hides a chat for a moment, which does not count. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun away(t: Turn): Flow<Boolean> = seen.transformLatest { if (it === t) emit(false) else { delay(GRACE_MS); emit(true) } }.distinctUntilChanged()

    /** Image messages whose takes are being made now. A take marked as being made in any other message was cut off. */
    val drawing = MutableStateFlow<Set<Long>>(emptySet())

    /** Writes the answer of [chat] down while it comes, see [Journal]. Cancel it at the end. */
    fun keep(chat: String, live: StateFlow<LiveTurn?>, tag: String? = null, cost: () -> Double? = { null }): Job = scope.launch(Dispatchers.IO) { Away.journal.follow(chat, live, tag, cost) }

    /** The chat came on screen, or left it. A screen that goes must not take away what the next one has set. */
    fun show(t: Turn) { seen.value = t }
    fun hide(t: Turn) { seen.compareAndSet(t, null) }

    /** Ends every answer nobody is looking at. */
    fun stopAway(why: () -> CancellationException) = running.value.filter { it !== seen.value }.forEach { it.job?.cancel(why()) }

    /** Turning or folding the phone hides a chat for less than this, which is not being away. */
    companion object { const val GRACE_MS = 1_000L }
}

/** The one book of the app. */
val Turns = TurnBook(CoroutineScope(SupervisorJob() + Dispatchers.Default)) { Away.ended(it) }
