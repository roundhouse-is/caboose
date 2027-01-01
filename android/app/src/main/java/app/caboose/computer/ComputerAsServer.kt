package app.caboose.computer

import android.content.Context
import app.caboose.agent.SavedList
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.net.Checked
import app.caboose.net.RhModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import app.caboose.net.Rh
import java.io.IOException

/**
 * A computer as one of the servers of this phone. It stands among them only after the person chose it, and goes with its connection. Its address
 * names no place, and nothing of it is kept in a backup: another phone has to be let in anew. The iPhone app has the same, held by
 * `computer/server.json`.
 */
object ComputerAsServer {
    private const val SCHEME = "computer://"
    fun url(id: ComputerId) = SCHEME + id
    fun id(url: String): ComputerId? = if (url.startsWith(SCHEME)) url.removePrefix(SCHEME).ifEmpty { null } else null

    /** What the phone asks a computer for, and by what the computer says that it can. One more is one more row, and [Rh] sends it. */
    private enum class Does(val can: ComputerCan, val job: ModelJob, val model: String) { Chats(ComputerCan.Chat, ModelJob.Chat, "answers") }
    /**
     * Who is named for an answer that the computer called [name] signed with [served]. The name of a row says nothing to the person, so the name of
     * the computer is kept with the answer, and stays when the chats move or the computer goes. The row that was asked is in [app.caboose.agent.AnswerTag].
     */
    fun signed(served: String?, name: String): String? = if (served == null || row(served)) name.ifBlank { served } else served
    /** The computer's current display name, or [fallback] if it is no longer known. */
    fun currentName(desk: ComputerDesk, fallback: String): String =
        if (desk.view.value.computer == null) fallback else runCatching { desk.name }.getOrDefault(fallback)
    /** The current display name of each connected computer. */
    fun names(computers: List<KnownComputer>): Map<ComputerId, String> {
        val shown = ComputerPageWords.names(computers)
        return computers.indices.associate { computers[it].id to shown[it] }
    }
    /** Whether [model] is a row of a computer, and so no name to show. Answers from before [signed] have only that. */
    fun row(model: String) = Does.entries.any { it.model == model }
    fun does(job: ModelJob) = Does.entries.any { it.job == job.at }

    /**
     * Whether nobody does [job] now. A decision goes along with a chat by itself, and would take words of it to the server of before. The person asks
     * for a picture in words of their own, so that goes there, see [PictureServer].
     */
    fun nobody(s: Settings, job: ModelJob) = s.of(ModelJob.Chat).computer != null && !does(job) && job == ModelJob.Decisions

    /** The computers of this phone. None where the app has no such part. */
    @Volatile var desk: (ComputerId) -> ComputerDesk? = { null }

    /** Its list of models: one row for each thing it can do, called like the computer. Which AI that is, the computer says with each answer. */
    fun list(state: ComputerState, name: String): SavedList {
        val can = ComputerCan.read(state.can)
        return SavedList(Does.entries.filter { it.can in can }.map { d ->
            RhModel(d.model, d.job.kind, name.ifBlank { d.model }, alias = true, ctx = state.ai.room, vision = state.ai.photos != ComputerDoer.Nobody && state.ai.photos != ComputerDoer.ThisPhone)
        }, roundhouse = false, ordered = true)
    }

    /** Asks the computer how it stands. */
    suspend fun look(sv: ModelServer): Checked {
        val desk = sv.computer?.let(desk) ?: return Checked.Waits(ComputerWords.notConnected(sv.name))
        desk.refresh()
        return stands(desk.view.value, sv.name, System.currentTimeMillis() / 1000)
    }

    /** Whether a question goes out now. Without a network the app says so itself. */
    fun stands(view: ComputerDesk.View, name: String, now: Long): Checked {
        val computer = view.computer ?: return Checked.Waits(ComputerWords.notConnected(name))
        if (view.reach == ComputerDesk.Reach.UpdatePhone || view.reach == ComputerDesk.Reach.UpdateComputer) return Checked.Waits(ComputerPageWords.not(if (view.reach == ComputerDesk.Reach.UpdatePhone) NotConnected.UpdatePhone else NotConnected.UpdateComputer).title)
        val standing = Standing.of(computer, true, view.reached, null, view.key, now)
        if (standing.question != Standing.Question.GoesOut) return Checked.Waits(ComputerWords.line(standing, name, ownAi = false, now)?.title ?: ComputerWords.nobody(name))
        val state = computer.state
        return when (val by = WhoAnswers.of(computer)) {
            is WhoAnswers.Known -> Checked.Listed(list(state!!, name))
            is WhoAnswers.NotSeen -> Checked.Waits(ComputerWords.answers(by.service, name).title)
            WhoAnswers.Nobody -> Checked.Waits(ComputerWords.nobody(name))
            WhoAnswers.NotKnown -> Checked.Waits(ComputerWords.line(Standing.Away(now), name, ownAi = false, now)!!.title)
        }
    }

    /** Nobody had the question, and it can go out later by itself. A fault that would only come again is for the person. */
    fun waits(not: Asked.Not) = not.again || !not.had && (not.refusal?.why in LATER || when (not.said) {
        ComputerDesk.Said.NotReached, ComputerDesk.Said.NotChecked, ComputerDesk.Said.Removed, is ComputerDesk.Said.Later, is ComputerDesk.Said.Paused -> true
        else -> false
    })
    private val LATER = setOf(ComputerWhy.SwitchedOff, ComputerWhy.Nobody, ComputerWhy.NoRoom, ComputerWhy.GettingReady, ComputerWhy.Busy, ComputerWhy.Paused)

    /** For the queue one sentence is enough, because the line above the message field says the rest. */
    fun not(not: Asked.Not, name: String) = ComputerPageWords.notAnswered(not, name, System.currentTimeMillis() / 1000).let { if (waits(not) || it.rest.isEmpty()) it.title else "${it.title} ${it.rest}" }

    // The entry among the servers

    /** The person wants this computer to answer the chats. */
    fun chosen(s: Settings, id: ComputerId, name: String): Settings {
        val was = s.of(ModelJob.Chat)
        // Where the chats go back to. A server of this kind has no endpoints that could stand here.
        val back = if (was.computer == null && was.id.isNotEmpty()) mapOf(BACK to was.id, BACK_MODEL to s.pick(ModelJob.Chat).model) else was.paths
        val sv = s.servers.firstOrNull { it.computer == id } ?: ModelServer("computer-$id", url(id), name)
        return s.put(sv.copy(name = name, paths = back)).choose(ModelJob.Chat, Does.Chats.model, sv.id)
    }
    /** The chats go back to who had them before, or to the main server. */
    fun left(s: Settings, id: ComputerId): Settings {
        val sv = s.servers.firstOrNull { it.computer == id } ?: return s
        val back = sv.paths[BACK]?.takeIf { s.server(it) != null }?.let { JobPick(it, sv.paths[BACK_MODEL].orEmpty()) }
        return s.remove(sv.id, if (back != null && answersChats(s, id)) mapOf(ModelJob.Chat to back) else emptyMap())
    }
    private const val BACK = "back"
    private const val BACK_MODEL = "backModel"
    /** Who has the chats after [left]. Blank when nobody does. */
    fun after(s: Settings, id: ComputerId): String = left(s, id).of(ModelJob.Chat).name
    /** The computer can begin to read before a question comes. A service on the internet would be paid for that. */
    fun warms(sv: ModelServer) = sv.computer?.let(desk)?.view?.value?.computer?.let(WhoAnswers::atHome) == true
    fun answersChats(s: Settings, id: ComputerId) = s.of(ModelJob.Chat).computer == id
    /** Only those that are still connected, with the name each has now. */
    fun settled(s: Settings, connected: Set<ComputerId>, names: Map<ComputerId, String> = emptyMap()): Settings {
        val left = s.servers.mapNotNull { it.computer }.filter { it !in connected }.fold(s, ::left)
        if (names.isEmpty()) return left
        return left.copy(servers = left.servers.map { sv ->
            val fresh = sv.computer?.let(names::get)?.takeIf { it.isNotBlank() }
            if (fresh == null || fresh == sv.name) sv else sv.copy(name = fresh)
        })
    }

    /** At the start of the app. */
    fun start(ctx: Context, scope: CoroutineScope) {
        if (!ComputerSwitch.on) { Prefs.get(ctx).let { p -> if (p.value.servers.any { it.computer != null }) p.update { settled(it, emptySet()) } }; return }
        // A file that cannot be read now says nothing about who is connected.
        desk = { id -> try { ComputerDesk.of(ctx, id).takeIf { it.view.value.computer != null } } catch (_: IOException) { null } }
        val store = ComputerStore.get(ctx)
        scope.launch {
            store.changes.map { store.connected()?.let { ids -> ids to runCatching { names(store.book.computers) }.getOrDefault(emptyMap()) } }
                .filterNotNull().distinctUntilChanged().collect { (ids, names) ->
                    Prefs.get(ctx).let { p -> if (settled(p.value, ids, names) != p.value) p.update { settled(it, ids, names) } }
                }
        }
    }
}
