package app.caboose.ui

import app.caboose.BuildConfig
import app.caboose.agent.Catalog
import app.caboose.agent.ListState
import app.caboose.agent.RealtimeProbe
import app.caboose.agent.SavedList
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.data.keyWords
import app.caboose.net.Checked
import app.caboose.net.Rh
import app.caboose.net.Unreachable
import app.caboose.net.Voices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class Link { Unknown, Checking, Ok, Down, Refused }
data class LinkNote(val link: Link, val note: String = "", val checkedAt: Long = 0L, val lastKnown: Link = Link.Unknown)

/** Whether each server can be reached, one answer for the whole app, so the chat can queue on it. A server that was never asked has no entry. */
object GatewayLink {
    val all = MutableStateFlow<Map<String, LinkNote>>(emptyMap())
    /** False while the phone has no network at all, which is then the thing to say instead of a server's name. */
    val network = MutableStateFlow(true)

    fun of(id: String) = all.value[id]?.link ?: Link.Unknown
    fun noteOf(id: String) = all.value[id]?.note.orEmpty()
    fun down(s: Settings, job: ModelJob) = of(s.of(job).id) == Link.Down
    /** The server chats run on. */
    fun chat(): Flow<LinkNote> = combine(all, Catalog.chat) { l, id -> l[id] ?: LinkNote(Link.Unknown) }.distinctUntilChanged()
    fun set(id: String, link: Link, note: String = "", now: Long = System.currentTimeMillis()) = all.update { cur ->
        val prev = cur[id]
        val last = if (link != Link.Checking && link != Link.Unknown && (network.value || link != Link.Down)) link else prev?.lastKnown ?: Link.Unknown
        val at = if (link != Link.Checking && link != Link.Unknown && (network.value || link != Link.Down)) now else prev?.checkedAt ?: 0L
        cur + (id to LinkNote(link, note, at, last))
    }
    /** A request found its server gone. Only that one is marked. */
    fun down(e: Unreachable) { if (e.server.isNotEmpty()) set(e.server, Link.Down, e.message.orEmpty()) }
    fun forget(id: String) = all.update { it - id }
}

/** Looks at the servers that have a job: at start, when the network changes, when a login changes and when asked. Each has its own check, so a slow one holds nobody up. */
class ServerWatch(private val scope: CoroutineScope, private val prefs: Prefs, private val look: suspend (ModelServer) -> Checked = { Rh(it).look() }) {
    private data class Running(val job: Job, val sv: ModelServer)
    private val checks = HashMap<String, Running>()

    /** Checks each server with a job when it gets one, and again when its address or key changes. */
    fun start() = scope.launch {
        launch { keepVoice() }
        var seen = emptyMap<String, ModelServer>()
        prefs.flow.map { it.inUse }.distinctUntilChanged().collect { now ->
            val due = now.filter { !it.sameLogin(seen[it.id]) }
            due.forEach { check(it.id, quiet = GatewayLink.of(it.id) == Link.Ok) }
            seen = now.associateBy { it.id }
        }
    }

    /** Speech moved to another model or to a server that is known already, or a backup brought a voice from another one: none of these makes a check due. */
    private suspend fun keepVoice() = prefs.flow.map { s -> Triple(s.of(ModelJob.Tts), s.pick(ModelJob.Tts).model, s.ttsVoice) }.distinctUntilChanged { a, b -> a.first.id == b.first.id && a.second == b.second && a.third == b.third }.collect { (sv, model, _) ->
        if (GatewayLink.of(sv.id) == Link.Ok) Voices.settle(prefs, Voices.known(sv, model).ifEmpty { null })
    }

    /** [again] also restarts a check that is running, for when its connection may be gone. */
    fun all(quiet: Boolean, again: Boolean = false) = prefs.value.inUse.forEach { if (again || GatewayLink.of(it.id) != Link.Checking) check(it.id, quiet, again) }
    fun down() = prefs.value.inUse.forEach { if (GatewayLink.of(it.id) == Link.Down) check(it.id, quiet = true) }

    fun lost() {
        synchronized(checks) { checks.values.forEach { it.job.cancel() }; checks.clear() }
        val s = prefs.value
        s.inUse.filter { it.url.isNotBlank() }.forEach { GatewayLink.set(it.id, Link.Down, cannot(s, it)) }
    }

    /** Starts a check, or joins the one already running for the same login. A check never restarts one that is still running. */
    fun check(id: String, quiet: Boolean = false, again: Boolean = false): Job? {
        val sv = prefs.value.server(id)
        if (sv == null || sv.url.isBlank()) { GatewayLink.forget(id); return null }
        if (Catalog.lists.value[id]?.url?.let { it.isNotEmpty() && it != sv.url } == true) Catalog.forget(id)
        sv.keyWords(prefs.value.label(sv))?.let {
            GatewayLink.set(id, Link.Refused, it)
            // Once it opens, the changed settings bring the check.
            scope.launch(Dispatchers.IO) { prefs.reopen() }
            return null
        }
        if (sv.needsKey) { GatewayLink.set(id, Link.Refused, prefs.value.keyTrouble(sv)); return null }
        synchronized(checks) {
            val running = checks[id]
            if (!again && running != null && running.sv.sameLogin(sv) && running.job.isActive) {
                if (!quiet && GatewayLink.of(id) == Link.Down) GatewayLink.set(id, Link.Checking, GatewayLink.noteOf(id))
                return running.job
            }
            if (!quiet) GatewayLink.set(id, Link.Checking, GatewayLink.noteOf(id))
            running?.job?.cancel()
            val job = scope.launch {
                try {
                    val found = look(sv)
                    // A cancelled check must not overrule the newer one, and an answer from an old address or key says nothing about the new one.
                    ensureActive()
                    if (sv.sameLogin(prefs.value.server(id))) settle(sv, found)
                } finally {
                    val me = currentCoroutineContext()[Job]
                    synchronized(checks) { if (checks[id]?.job === me) checks.remove(id) }
                }
            }
            checks[id] = Running(job, sv)
            return job
        }
    }

    /** Waits for the one check of [id], joining one that is already running and any that replaced it. */
    suspend fun await(id: String, quiet: Boolean = false): Link {
        var job = check(id, quiet)
        while (job != null) {
            job.join()
            job = synchronized(checks) { checks[id]?.job?.takeIf { it !== job && it.isActive } }
        }
        return GatewayLink.of(id)
    }

    /** A computer of the person said by itself how it stands. */
    fun hears(sv: ModelServer, found: Checked) { if (sv.sameLogin(prefs.value.server(sv.id))) scope.launch { settle(sv, found) } }

    /** A check somebody made on a form: its result holds for the server now, with no second look. */
    fun settled(id: String, url: String, list: SavedList) {
        synchronized(checks) { checks.remove(id)?.job?.cancel() }
        keep(id, url, list)
        search(id)
    }

    fun forget(id: String) {
        synchronized(checks) { checks.remove(id)?.job?.cancel() }
        Catalog.forget(id); GatewayLink.forget(id)
    }

    private fun keep(id: String, url: String, list: SavedList) {
        val drop = if (BuildConfig.DEBUG) DebugDrop.modalities else emptySet()
        Catalog.put(id, list.copy(models = list.models.filter { it.modality !in drop }, url = url, at = System.currentTimeMillis()), keep = drop.isEmpty())
        GatewayLink.set(id, Link.Ok, if (list.state == ListState.None) "No model list" else "${list.models.size} models")
    }

    /** Looks beside the screen for live voice on a server whose list is known. For one that was just added, once it is saved. */
    fun search(id: String) {
        val stored = Catalog.lists.value[id] ?: return
        val url = stored.url
        val sv = prefs.value.server(id)?.takeIf { it.url == url && it.computer == null } ?: return
        fun apply(source: String, mark: SavedList.() -> SavedList) {
            val now = prefs.value.server(id) ?: return
            if (!now.sameLogin(sv)) return
            val cur = Catalog.lists.value[id] ?: return
            if (cur.url != url || RealtimeProbe.sourceOf(cur) != source) return
            Catalog.put(id, cur.mark(), keep = true)
        }
        RealtimeProbe.start(scope, sv, stored, onVoices = { voices, source -> apply(source) { markingVoices(voices) } }) { found, source -> apply(source) { marking(found) } }
    }

    private suspend fun settle(sv: ModelServer, found: Checked) {
        val s = prefs.value
        when (found) {
            is Checked.Listed -> keep(sv.id, sv.url, found.list)
            Checked.Empty -> keep(sv.id, sv.url, SavedList())
            Checked.NoList -> keep(sv.id, sv.url, SavedList(state = ListState.None))
            Checked.Refused, Checked.NeedsKey -> GatewayLink.set(sv.id, Link.Refused, s.keyTrouble(sv))
            Checked.BadKey -> GatewayLink.set(sv.id, Link.Refused, app.caboose.net.ServerKey.BAD)
            Checked.NoPlan -> GatewayLink.set(sv.id, Link.Refused, s.label(sv).ifBlank { "The server" } + " says this key has no plan. Paste another key in Settings.")
            // It answers, and what it does not allow can be the list alone. A chat says so when it is refused too.
            is Checked.NotAllowed -> s.label(sv).ifBlank { "The server" }.let { if (found.key) GatewayLink.set(sv.id, Link.Refused, "$it refused this key." + found.said) else GatewayLink.set(sv.id, Link.Ok, "$it does not allow this." + found.said) }
            is Checked.Waits -> GatewayLink.set(sv.id, Link.Down, found.said)
            is Checked.Trouble -> GatewayLink.set(sv.id, Link.Down, if (s.label(sv).isBlank()) "Server error ${found.code}" else "${sv.name} error ${found.code}")
            Checked.NotAServer, Checked.NoAnswer, Checked.Shut, Checked.NoName, Checked.BadAddress -> GatewayLink.set(sv.id, Link.Down, cannot(s, sv))
        }
        // One that has no job, such as a spare, is asked for its list at most.
        if (found is Checked.Listed && s.inUse.any { it.id == sv.id }) search(sv.id)
        if (GatewayLink.of(sv.id) == Link.Ok && s.of(ModelJob.Tts).id == sv.id) scope.launch { Voices.settle(prefs) }
    }

    private fun cannot(s: Settings, sv: ModelServer) = "Cannot reach ${s.label(sv).ifBlank { "the server" }}."
}
