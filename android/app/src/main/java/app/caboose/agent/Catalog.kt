package app.caboose.agent

import android.content.Context
import android.content.SharedPreferences
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.net.Checked
import app.caboose.net.HomeProgram
import app.caboose.net.Rh
import app.caboose.net.RhModel
import app.caboose.net.TakesPictures
import app.caboose.net.running
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** How much a server says: what each model does, only names, or no list at all. */
enum class ListState { Full, Names, None }

/** The window Caboose found a model has room for, how many bytes the model took with it, and until when that counts. A [ctx] of 0: no more than the program gives by itself. */
@Serializable
data class Room(val ctx: Int, val bytes: Long, val until: Long)

/** The last good model list of a server: names and abilities, and the address it came from, so it never speaks for another one. */
@Serializable
data class SavedList(
    val models: List<RhModel> = emptyList(), val state: ListState = ListState.Full,
    /** False once a list shows that the server is not a Roundhouse. */
    val roundhouse: Boolean = true, val at: Long = 0, val url: String = "",
    /** Models that refused a photo, and until when that counts. */
    val noPhotos: Map<String, Long> = emptyMap(),
    /** The program on somebody's own computer that sent this list, when it is one Caboose knows. */
    val program: HomeProgram? = null,
    val room: Map<String, Room> = emptyMap(),
    /** The order is that of the server, its first one is what it offers first, and its models have names for people, see [title]. */
    val ordered: Boolean = false,
    /** Models that the service keeps for its own app, and until when that counts, see [app.caboose.net.Service.closes]. */
    val closed: Map<String, Long> = emptyMap(),
    /** What one tap measured for each model, see [ModelCheck]. */
    val checks: Map<String, ModelCheck> = emptyMap(),
    /** Fingerprint of the rows as the server listed them, before any probe marked a model. */
    val source: String = "",
    /** Models a probe found able to open a realtime session, while [source] is unchanged. */
    val probed: List<String> = emptyList(),
) {
    fun check(id: String): ModelCheck? = checks[id]?.takeIf { it.isCurrent }
    /** Whether the service said that Caboose may not use [id]. */
    fun closed(id: String, now: Long = System.currentTimeMillis()) = now < (closed[id] ?: 0)

    /** What a person reads for the model [id]. */
    fun title(id: String) = if (ordered) models.firstOrNull { it.id == id }?.name ?: id else id

    /** The server answered and has no list of its models, so only a person knows their names. */
    val unlisted get() = state == ListState.None || models.isEmpty()

    /** The list may leave out what can do [job]: it has names only or nothing at all, or it is not from a Roundhouse and has nothing for it. So a name can be typed. An [ordered] list is everything there is. */
    fun open(job: ModelJob) = unlisted || state != ListState.Full || !roundhouse && !ordered && forJob(job).isEmpty()

    /** Whether [id] can read photos. A refusal beats what the list says. */
    fun photos(id: String, now: Long = System.currentTimeMillis()): Tri = if (now < (noPhotos[id] ?: 0)) Tri.No else when (claim(id)) { true -> Tri.Yes; false -> Tri.No; null -> Tri.Unknown }
    private fun claim(id: String) = models.firstOrNull { it.id == id }?.vision

    /** This list in place of [was]. A refusal and a measurement are kept for the models the list still has, and what a probe found while the rows are unchanged. */
    fun after(was: SavedList?): SavedList {
        if (was == null || was.url != url) return this
        val same = was.source.isNotEmpty() && was.source == source
        val kept = if (same) was.probed else emptyList()
        val keptVoices = if (same) was.models.filter { it.ttsProbed && it.voices.isNotEmpty() }.associate { it.id to it.voices } else emptyMap()
        val base = needing(was.models.mapNotNull { m -> m.needsPicture?.let { m.id to TakesPictures(it, m.pictures) } }.toMap(), over = false)
            .copy(noPhotos = was.noPhotos.filterKeys { was.claim(it) == claim(it) }, room = was.room, closed = was.closed, checks = was.checks.filter { (id, c) -> c.isCurrent && models.any { it.id == id } })
        val withRt = if (kept.isEmpty()) base else base.marking(kept.associateWith { id -> was.models.firstOrNull { it.id == id }?.voices.orEmpty() })
        return if (keptVoices.isEmpty()) withRt else withRt.markingVoices(keptVoices)
    }

    /** Marks the models a probe found realtime, keeping the rows and the source they came from. */
    fun marking(ids: Set<String>) = marking(ids.associateWith { emptyList() })
    /** The same with the voices that the server named for each of them. */
    fun marking(found: Map<String, List<String>>): SavedList {
        if (found.isEmpty()) return this
        val marked = models.map { m -> found[m.id]?.let { v -> (if (m.realtime) m else m.copy(realtime = true, probed = true)).let { if (it.probed && v.isNotEmpty()) it.copy(voices = v, ttsProbed = it.ttsProbed || it.llamaCpp) else it } } ?: m }
        return copy(models = marked, probed = (probed + found.keys).distinct())
    }

    /** Stores voices from `/props?model=` without marking a chat model as realtime. */
    fun markingVoices(found: Map<String, List<String>>): SavedList {
        val voiced = found.filterValues { it.isNotEmpty() }
        if (voiced.isEmpty()) return this
        val marked = models.map { m -> voiced[m.id]?.let { v -> m.copy(voices = v, ttsProbed = true) } ?: m }
        return if (marked == models) this else copy(models = marked)
    }

    /** False for an image model that is known to need a picture. */
    fun draws(id: String) = models.none { it.id == id && it.needsPicture == true }

    /** This list with what [facts] say of its image models. What it knows already stays unless [over]. */
    fun needing(facts: Map<String, TakesPictures>?, over: Boolean = true) = if (facts.isNullOrEmpty()) this else copy(models = models.map { m ->
        if (m.modality != ModelJob.Images.kind || !over && m.needsPicture != null) m else facts[m.id]?.let { m.copy(needsPicture = it.needs, pictures = it.most) } ?: m })

    /** Whether [id] is listed as a model of [job]'s kind, also when nobody is offered it, see [forJob]. */
    fun has(job: ModelJob, id: String) = (state == ListState.Full && models.any { it.id == id && it.modality == job.kind }) || (job == ModelJob.Tts && models.any { it.id == id && it.speaks })

    /** The models offered for [job]: not an image model that cannot draw from words. A list of names says nothing about kinds, so it answers only for chat. Research preserves the server's own order. */
    fun forJob(job: ModelJob): List<RhModel> = when {
        job == ModelJob.Live -> return app.caboose.realtime.RtPicker.options(models.filter { !closed(it.id) })
        job == ModelJob.Decisions -> models.filter { it.decision }
        job == ModelJob.Research -> models.filter { it.modality == ModelJob.Chat.kind && !closed(it.id) }
        job == ModelJob.Chat || state == ListState.Full -> models.filter { it.modality == job.kind && it.needsPicture != true && !closed(it.id) }
        else -> emptyList()
    }.let { l -> if (ordered || job == ModelJob.Research) l else l.sortedWith(compareBy({ !it.alias }, { it.id })) }
    /** The same for a person to pick from: last those that [speak][RhModel.speaks] with server-named voices. They read aloud only when somebody picked them. */
    fun offered(job: ModelJob): List<RhModel> = forJob(job).let { l -> if (job != ModelJob.Tts) l else l + models.filter { it.speaks && it !in l && !closed(it.id) } }
}

/**
 * The model lists, shared so the agent can size a turn without asking the network again. They are kept on the phone: what a chat may use
 * comes from the last good list, so a server that goes away or a fresh start changes nothing in a prompt.
 */
object Catalog {
    private val _lists = MutableStateFlow<Map<String, SavedList>>(emptyMap())
    /** By server id. A server with no entry has never answered. */
    val lists: StateFlow<Map<String, SavedList>> = _lists
    private var disk: SharedPreferences? = null
    private val json = Json { ignoreUnknownKeys = true }

    /** The id of the server chats run on, kept in step with the settings. */
    val chat = MutableStateFlow(ModelServer.FIRST)
    /** The list of that server. */
    var models: List<RhModel>
        get() = _lists.value[chat.value]?.models.orEmpty()
        set(v) { val id = chat.value; _lists.update { if (v.isEmpty()) it - id else it + (id to (it[id] ?: SavedList()).copy(models = v)) } }

    /** Reads the saved lists, once per process and before any turn. One from an address the server no longer has is left out. */
    fun attach(ctx: Context, servers: List<ModelServer>) = attach(ctx.getSharedPreferences("model_lists", Context.MODE_PRIVATE), servers)
    @Synchronized fun attach(sp: SharedPreferences, servers: List<ModelServer>) {
        disk = sp
        val saved = servers.mapNotNull { s ->
            val raw = sp.getString(s.id, null)?.let { runCatching { json.decodeFromString(SavedList.serializer(), it) }.getOrNull() }?.takeIf { it.url == s.url } ?: return@mapNotNull null
            val current = raw.checks.filterValues { it.isCurrent }
            val cleaned = if (current.size == raw.checks.size) raw else raw.copy(checks = current).also { sp.edit().putString(s.id, json.encodeToString(SavedList.serializer(), it)).apply() }
            s.id to cleaned
        }
        _lists.update { saved.toMap() + it }
    }

    /** An empty list never replaces one with models: the server may only be starting. [keep] false leaves the saved copy alone. */
    @Synchronized fun put(id: String, list: SavedList, keep: Boolean = true) {
        val was = _lists.value[id]
        if (list.models.isEmpty() && was != null && was.url == list.url && was.models.isNotEmpty()) return
        val next = list.after(was)
        _lists.update { it + (id to next) }
        if (keep) disk?.edit()?.putString(id, json.encodeToString(SavedList.serializer(), next))?.apply()
    }

    /** Keeps what a tap measured about [model] on the server [id]. */
    @Synchronized fun recordCheck(id: String, url: String, model: String, check: ModelCheck) {
        val was = _lists.value[id]
        val base = was ?: SavedList(url = url, state = ListState.None)
        val next = base.copy(url = base.url.ifEmpty { url }, checks = base.checks + (model to check))
        _lists.update { it + (id to next) }
        disk?.edit()?.putString(id, json.encodeToString(SavedList.serializer(), next))?.apply()
    }

    /** A photo sent to [model] on the server [id] was [refused], or is worth another try. */
    fun photo(id: String, model: String, refused: Boolean) =
        revise(id) { l -> l.copy(noPhotos = if (refused) l.noPhotos + (model to System.currentTimeMillis() + LearnedRule.NO_TTL_MS) else l.noPhotos - model) }
    /** The service at [id] keeps [model] for its own app. */
    fun close(id: String, model: String) = revise(id) { it.copy(closed = it.closed + (model to System.currentTimeMillis() + LearnedRule.NO_TTL_MS)) }
    /** How large a window [model] has room for on the server [id], see [HomeStart]. */
    fun room(id: String, model: String, ctx: Int, bytes: Long = 0) = revise(id) { it.copy(room = it.room + (model to Room(ctx, bytes, System.currentTimeMillis() + LearnedRule.YES_TTL_MS))) }
    /** What the server [id] has loaded now, see [running]. */
    fun running(id: String, now: Map<String, Int>) = revise(id) { it.running(now) }

    /** Asks the server [sv] again which image models need a picture. False when it does not say. */
    suspend fun askPictures(sv: ModelServer): Boolean { val facts = Rh(sv).needPicture() ?: return false; revise(sv.id) { it.needing(facts) }; return true }

    @Synchronized private fun revise(id: String, f: (SavedList) -> SavedList) {
        val l = _lists.value[id] ?: return
        val next = f(l); if (next == l) return
        _lists.update { it + (id to next) }
        disk?.takeIf { it.contains(id) }?.edit()?.putString(id, json.encodeToString(SavedList.serializer(), next))?.apply()
    }
    @Synchronized fun forget(id: String) { _lists.update { it - id }; disk?.edit()?.remove(id)?.apply() }

    /** False when a list showed that the server at [url] is not a Roundhouse. */
    fun roundhouse(url: String) = _lists.value.values.none { it.url == url && !it.roundhouse }

    /** True once the server chats run on has answered, also when it has no model list. */
    val known get() = chat.value in _lists.value
    private val loading = Mutex()

    /**
     * Fetches the lists that nothing has loaded yet. Background work calls this first: Android may have started the process for that
     * work, and only a screen loads a list otherwise. False when the one of the server chats run on is still unknown.
     */
    suspend fun load(s: Settings, look: suspend (ModelServer) -> Checked = { Rh(it).look() }): Boolean {
        fun missing() = s.inUse.filter { it.ready && it.id !in _lists.value }
        if (missing().isNotEmpty()) loading.withLock {
            coroutineScope {
                missing().map { sv -> async {
                    val list = when (val c = look(sv)) { is Checked.Listed -> c.list; Checked.NoList -> SavedList(state = ListState.None); else -> null }
                    if (list != null && sv.id !in _lists.value) {
                        put(sv.id, list.copy(url = sv.url, at = System.currentTimeMillis()))
                        _lists.value[sv.id]?.let { stored ->
                            RealtimeProbe.start(ContextEngine.scope, sv, stored, onVoices = { voices, source ->
                                val cur = _lists.value[sv.id] ?: return@start
                                if (cur.url != sv.url || RealtimeProbe.sourceOf(cur) != source) return@start
                                put(sv.id, cur.markingVoices(voices), keep = true)
                            }) { found, source ->
                                val cur = _lists.value[sv.id] ?: return@start
                                if (cur.url != sv.url || RealtimeProbe.sourceOf(cur) != source) return@start
                                put(sv.id, cur.marking(found), keep = true)
                            }
                        }
                    }
                } }.awaitAll()
            }
        }
        return known
    }

    fun find(id: String) = models.firstOrNull { it.id == id }
    /** [name] when the server of the chats is a Roundhouse that declares it as an alias. A model that only has that name is a model like any other. */
    fun role(name: String): String? = name.takeIf { models.any { it.id == name && it.modality == "text" && it.alias } }
    /** What a Roundhouse has for short jobs on the side, such as a summary. Null when the server declares nothing for them: then the chat model does it. */
    fun helper(): String? = role("fast") ?: role("background")
}

/** What does a job now. [gone] is the chosen model when its server no longer lists it and [model] stands in for it. */
data class Use(val server: ModelServer, val model: String, val gone: String = "", /** Nothing was chosen. */ val usual: Boolean = false)

object Jobs {
    fun use(s: Settings, job: ModelJob): Use? = use(s, job, Catalog.lists.value)

    /**
     * The server and model for [job], or null when its server has none, which hides the feature. Nothing here ever looks at a second server.
     * A server whose list has not loaded hides nothing. One that answered with an empty list is asked only for what a person named, since a made-up name can only fail.
     */
    fun use(s: Settings, job: ModelJob, lists: Map<String, SavedList>): Use? {
        val pick = s.pick(job); val server = s.of(job); val list = lists[pick.server]
        fun of(model: String, gone: String = "") = Use(server, model, gone, usual = pick.model.isBlank())
        if (app.caboose.computer.ComputerAsServer.nobody(s, job)) return null
        val named = s.named(ModelJob.Chat)
        if (job == ModelJob.Chat && unnamed(server, list, named)) return Use(server, stand(server, list).orEmpty(), usual = true)
        // A chat says that its model is gone. It is never moved to another one.
        if (job == ModelJob.Chat) return of(named, if (lists(server, list, named)) "" else named)
        // Nobody is asked for a second opinion or a research model until somebody was chosen, and then nobody else is.
        if (job == ModelJob.Second || job == ModelJob.Research) return if (pick.model.isEmpty()) null else of(pick.model, if (lists(server, list, pick.model)) "" else pick.model)
        if (job == ModelJob.Live) {
            if (server.login.isNotEmpty() || list == null) return null
            val res = app.caboose.realtime.RtPicker.resolve(list.models.filter { !list.closed(it.id) }, pick.model)
            val m = res.model ?: return if (res.gone.isEmpty()) null else Use(server, "", res.gone, usual = true)
            return Use(server, m.id, res.gone, usual = pick.model.isBlank() || res.gone.isNotEmpty())
        }
        if (!server.does(job)) return null
        if (list == null) return of(pick.model.ifBlank { job.usual })
        if (list.state == ListState.Full && list.models.isEmpty()) return if (pick.model.isBlank()) null else of(pick.model)
        if (pick.model in server.typedFor(job)) return of(pick.model)
        if (list.open(job) && job != ModelJob.Decisions) return if (list.models.any { it.id == pick.model }) of(pick.model) else null
        val ids = list.forJob(job).map { it.id }
        return when {
            pick.model in ids || list.has(job, pick.model) -> of(pick.model)
            ids.isEmpty() -> null
            else -> of(usual(job, list)!!, pick.model)
        }
    }

    /** Nobody has said which model chats use: [model] is only the usual name, no person typed it, and the server has answered without it. */
    fun unnamed(server: ModelServer, list: SavedList?, model: String) =
        list != null && model == ModelJob.Chat.usual && model !in server.typedFor(ModelJob.Chat) && (list.unlisted || list.models.none { it.id == model })

    /** What chats use there instead: the service's own word for "pick one for me", the first one of a server whose order says so, or the only model there is. Null when a person has to say, because no name is better than another. */
    fun stand(server: ModelServer, list: SavedList?): String? = if (list == null || list.unlisted) null else
        (list.forJob(ModelJob.Chat).map { it.id } + server.typedFor(ModelJob.Chat)).distinct().let { ids -> server.service?.auto?.takeIf { it in ids } ?: if (list.ordered) ids.firstOrNull() else ids.singleOrNull() }

    /** The model chats use now. While nobody chose one and several are there it is the usual name, which [Rh.chat] does not send. */
    fun chat(s: Settings): String = use(s, ModelJob.Chat)?.model.orEmpty().ifEmpty { s.named(ModelJob.Chat) }

    /** The server and model that run research: the Research job when chosen and listed, else the chat model. */
    fun research(s: Settings, lists: Map<String, SavedList> = Catalog.lists.value): Use {
        val chosen = use(s, ModelJob.Research, lists)
        if (chosen != null && chosen.gone.isEmpty()) return chosen
        return Use(s.of(ModelJob.Chat), chat(s))
    }

    /** The model taken when nothing was chosen. */
    fun usual(job: ModelJob, list: SavedList, last: String? = null): String? = if (job == ModelJob.Second || job == ModelJob.Research || job == ModelJob.Live) null else list.forJob(job).map { it.id }.let { ids ->
        if (job == ModelJob.Decisions) Sensor.model(list.models) else fallback(ids, job.usual, last)
    }

    /**
     * The one model to take when a person chose none: what the server states (its router or default) if it lists it, else the one used
     * last on that server, else the first of [ids]. That last step is no ranking of the models: it only makes the same one come every time.
     */
    fun fallback(ids: List<String>, stated: String? = null, last: String? = null): String? =
        listOf(stated, last).firstOrNull { it != null && it in ids } ?: ids.firstOrNull()

    private fun lists(server: ModelServer, list: SavedList?, model: String) =
        list == null || list.models.isEmpty() || list.models.any { it.id == model } || model in server.typedFor(ModelJob.Chat) || model in server.typedFor(ModelJob.Second) || model in server.typedFor(ModelJob.Research)
}
