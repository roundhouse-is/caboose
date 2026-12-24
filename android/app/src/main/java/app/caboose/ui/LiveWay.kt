package app.caboose.ui

import app.caboose.agent.Caps
import app.caboose.agent.Catalog
import app.caboose.agent.RtRoute
import app.caboose.agent.RtRoutes
import app.caboose.agent.SavedList
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.data.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select

/**
 * How Live talks, named by what the person gets. [Anytime] is one realtime session that hears and speaks by itself; [Turns] is the loop:
 * hear, think with the chat model, speak. See section 7 of the realtime design.
 */
enum class LiveWay(val key: String, val word: String, val line: String, val now: String) {
    Anytime("anytime", "Talk anytime", "Answers at once, and you can speak over it.", "Now talk anytime."),
    Turns("turns", "One at a time", "Waits until you finish. Works with every model and on the loudspeaker.", "Now one at a time."),
}

object LiveWays {
    /** The way kept for the server that chats run on. Until the person picks one it is the usual: anytime where that can run. */
    fun chosen(s: Settings): LiveWay = s.liveWays[s.of(ModelJob.Chat).id]?.let { k -> LiveWay.entries.firstOrNull { it.key == k } } ?: LiveWay.Anytime

    fun choose(s: Settings, way: LiveWay): Settings = s.copy(liveWays = s.liveWays + (s.of(ModelJob.Chat).id to way.key))

    /** Said for an alias, which names no model, before any answer in the chat says which model took it. */
    const val CHOSEN = app.caboose.realtime.RtPicker.CHOSEN

    /**
     * The chat model of the loop by its name in the list. An alias such as `auto` names no model: then the one that gave the last answer
     * in this chat, [answered], else [CHOSEN].
     */
    fun turnsModel(chosen: String, models: List<app.caboose.net.RhModel>, answered: String?): String {
        fun name(id: String) = models.firstOrNull { it.id == id }?.name?.takeIf { it.isNotBlank() } ?: id
        val alias = chosen.isBlank() || models.firstOrNull { it.id == chosen }?.alias == true
        // A server that names the alias itself as the one that answered says no more than the alias.
        return if (alias) answered?.takeIf { a -> a.isNotBlank() && a != chosen && models.none { it.id == a && it.alias } }?.let(::name) ?: CHOSEN else name(chosen)
    }

    /** Both ways can run, so there is something to choose (invariant 2). */
    fun offered(s: Settings, lists: Map<String, SavedList> = Catalog.lists.value, caps: Caps = Caps.of(s, lists)): Boolean =
        RtRoutes.pick(s, lists) != null && caps.stt && caps.tts
}

/**
 * Which way a Live session runs, and the moves between them: a pick of the person moves the same chat at once; an end that realtime came
 * to by itself moves it to the loop and leaves the kept choice alone. [route] is the realtime route that may run now, null where none.
 */
class LiveDrive internal constructor(
    private val prefs: Prefs,
    private val route: () -> RtRoute?,
    private val turnsCan: () -> Boolean,
    private val anytime: suspend (RtRoute) -> RtSwitch,
    private val turns: suspend () -> Unit,
    /** Why the way the person chose cannot run now, empty where there is nothing to say. */
    private val refused: () -> String = { "" },
) {
    /** The way that runs now, null before and after. */
    val now = MutableStateFlow<LiveWay?>(null)
    private val picks = MutableStateFlow(0)
    @Volatile private var pendingNote: String? = null

    /** Kept for the server. A way other than the one that runs moves the session to it. */
    fun pick(way: LiveWay) {
        prefs.update { LiveWays.choose(it, way) }
        if (now.value != null && now.value != way) picks.value++
    }

    /** Restarts an open realtime session cleanly so a newly picked Live voice model takes effect at once. */
    fun restart(note: String? = null) {
        if (now.value != LiveWay.Anytime) return
        pendingNote = note
        picks.value++
    }

    /** Runs until End. Returns why realtime ended where the loop cannot take over, else null. [told] gets the line of a move. */
    suspend fun run(told: (String) -> Unit): RtSwitch? {
        // Realtime ended by itself: the loop runs until the person picks again.
        var broken = false
        var was: LiveWay? = null
        try {
            while (true) {
                val wanted = !broken && LiveWays.chosen(prefs.value) == LiveWay.Anytime
                val r = if (wanted) route() else null
                if (wanted && r == null) refused().ifEmpty { null }?.let(told)
                val mark = picks.value
                val way = if (r != null) LiveWay.Anytime else LiveWay.Turns
                val restartNote = pendingNote?.also { pendingNote = null }
                if (restartNote != null) told(restartNote)
                else if (was != null && was != way) told(way.now)
                now.value = way; was = null
                val ended: Pair<Boolean, RtSwitch?> = coroutineScope {
                    val ran = async {
                        // A way that is let go of may fail on its way out, as a socket or a microphone closed under it: that is the move, not a fault.
                        try { if (r != null) anytime(r) else { turns(); null } } catch (e: Exception) { if (e !is CancellationException && !isActive) throw CancellationException("moved").apply { initCause(e) } else throw e }
                    }
                    val asked = async { picks.first { it != mark } }
                    select {
                        ran.onAwait { asked.cancel(); true to it }
                        asked.onAwait { ran.cancel(); false to null }
                    }
                }
                val (byItself, why) = ended
                if (!byItself) { broken = false; was = way; continue }
                if (why == null) return null
                if (!turnsCan()) return why
                told(why.line); broken = true
            }
        } finally { now.value = null }
    }
}
