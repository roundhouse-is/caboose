package app.caboose.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import app.caboose.BuildConfig
import app.caboose.agent.Caps
import app.caboose.vision.Look
import app.caboose.vision.LookSession
import app.caboose.agent.*
import app.caboose.audio.AudioStore
import app.caboose.audio.Recorder
import app.caboose.audio.Speaker
import app.caboose.data.*
import app.caboose.work.ResearchWorker
import app.caboose.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

data class GateReq(val step: ToolStep, val summary: String, val decide: CompletableDeferred<Boolean>, val tool: String = "")
data class LiveTurn(val text: String = "", val steps: List<ToolStep> = emptyList(), val gate: GateReq? = null, val working: String = "")

enum class Link { Unknown, Checking, Ok, Down, Refused }

/** One answer for the whole app to "can the gateway be reached", so the chat can queue on it. */
object GatewayLink { val state = MutableStateFlow(Link.Unknown) }

/** Debug builds only: pretend the server has no model of these kinds, to see the UI adapt. */
object DebugDrop { var modalities: Set<String> = emptySet() }

/** Shared: connection to the gateway and its model list. */
class AppVm(app: Application) : AndroidViewModel(app) {
    val prefs = Prefs.get(app)
    val settings = prefs.flow
    val models = MutableStateFlow<List<RhModel>>(emptyList())
    val link = GatewayLink.state
    val caps: StateFlow<Caps> = combine(models, prefs.flow) { m: List<RhModel>, st: Settings -> Caps.of(m, st) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, Caps())
    val linkNote = MutableStateFlow("")

    private var check: Job? = null
    private val net = app.getSystemService(ConnectivityManager::class.java)
    private val netWatch = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { if (link.value != Link.Checking) refresh(quiet = true) }
        override fun onLost(network: Network) { if (prefs.value.url.isNotBlank()) { check?.cancel(); link.value = Link.Down; linkNote.value = "Cannot reach the gateway." } }
    }

    init {
        refresh()
        // The default network: a VPN that comes up counts as a new one, which is when a gateway behind it can be reached.
        runCatching { net.registerDefaultNetworkCallback(netWatch) }
    }
    override fun onCleared() { runCatching { net.unregisterNetworkCallback(netWatch) }; super.onCleared() }

    /** [quiet] keeps the last state on show until the answer is in, for checks the user did not ask for. */
    fun refresh(quiet: Boolean = false) {
        val s = prefs.value
        if (s.url.isBlank() || s.key.isBlank()) { link.value = Link.Unknown; return }
        if (!quiet) link.value = Link.Checking
        check?.cancel()
        check = viewModelScope.launch {
            try {
                models.value = Rh(prefs.value).models().filter { BuildConfig.DEBUG.not() || it.modality !in DebugDrop.modalities }
                app.caboose.agent.Catalog.models = models.value
                // A saved image, speech-to-text or text-to-speech model the server no longer lists would fail on use. Take its first of that kind.
                fun firstOf(modality: String, saved: String): String? {
                    val ids = models.value.filter { it.modality == modality }.sortedBy { !it.alias }.map { it.id }
                    return if (ids.isEmpty() || saved in ids) null else ids.first()
                }
                firstOf("image_generation", prefs.value.imageModel)?.let { v -> prefs.update { it.copy(imageModel = v) } }
                firstOf("audio", prefs.value.sttModel)?.let { v -> prefs.update { it.copy(sttModel = v) } }
                firstOf("speech", prefs.value.ttsModel)?.let { v -> prefs.update { it.copy(ttsModel = v) } }
                // A saved voice the gateway does not have would fail every read-aloud and Live turn. Fall back to its first one.
                runCatching { Rh(prefs.value).voices() }.getOrDefault(emptyList()).takeIf { it.isNotEmpty() }?.let { v ->
                    if (prefs.value.ttsVoice !in v) prefs.update { it.copy(ttsVoice = v.first()) }
                }
                // The voice lookup swallows a cancel, and a cancelled check must not overrule the newer one.
                ensureActive()
                link.value = Link.Ok; linkNote.value = "${models.value.size} models"
            } catch (e: CancellationException) { throw e
            } catch (e: RhException) {
                link.value = if (e.code == 401 || e.code == 403) Link.Refused else Link.Down; linkNote.value = e.message ?: ""
            } catch (e: Exception) {
                link.value = Link.Down; linkNote.value = "Cannot reach the gateway."
            }
        }
    }

    suspend fun verify(url: String, key: String): Result<List<RhModel>> = try {
        Result.success(Rh(Settings(url = url.trim().trimEnd('/'), key = key.trim())).models())
    } catch (e: RhException) { Result.failure(e)
    } catch (e: Exception) { Result.failure(RhException(if (e is java.net.UnknownHostException) "That address does not resolve. Is this phone on the right network?" else "Cannot reach ${url.trim()}.")) }

    suspend fun voices(): List<String> = Rh(prefs.value).voices()
    fun ofModality(m: String) = models.value.filter { it.modality == m }
}

class ChatVm(app: Application) : AndroidViewModel(app) {
    private val ctx = app
    val prefs = Prefs.get(app)
    private val saved = AppDb.get(app)
    private val savedAgent = Agent(app)
    /** The open temporary chat, if any: its in-memory database and cache folder. Nothing of it reaches [saved]. */
    private var temp: TempChat.Session? = null
    private val dao get() = (temp?.db ?: saved).dao()
    private val agent get() = if (temp != null) tempAgent!! else savedAgent
    private var tempAgent: Agent? = null
    private val speaker = Speaker()
    private val recorder = Recorder()

    /** Fixed when the chat is created; true until the chat is closed. */
    val temporary = MutableStateFlow(false)
    /** Where this chat keeps files it makes: its own cache folder when temporary. */
    fun filesDir(): File = TempChat.mediaDir(ctx.filesDir, temp?.files?.dir)
    fun cameraFile(): File = temp?.files?.file("cam", "jpg") ?: File(ctx.cacheDir, "camera").apply { mkdirs() }.resolve("cam_${System.nanoTime()}.jpg")

    val convId = MutableStateFlow<String?>(null)
    @OptIn(ExperimentalCoroutinesApi::class)
    val messages: StateFlow<List<Message>> = convId.flatMapLatest { id -> if (id == null) flowOf(emptyList()) else dao.messages(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    @OptIn(ExperimentalCoroutinesApi::class)
    val title: StateFlow<String> = convId.flatMapLatest { id -> if (id == null) flowOf("New chat") else dao.conversationFlow(id).map { it?.title ?: "New chat" } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "New chat")
    @OptIn(ExperimentalCoroutinesApi::class)
    val pin: StateFlow<String> = convId.flatMapLatest { id -> if (id == null) flowOf("") else dao.conversationFlow(id).map { it?.model.orEmpty() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")
    @OptIn(ExperimentalCoroutinesApi::class)
    val conv: StateFlow<Conversation?> = convId.flatMapLatest { id -> if (id == null) flowOf(null) else dao.conversationFlow(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    /** Move this chat to another model on purpose. The next turn is a cold prefill, so the session id changes with it. */
    fun repin(model: String) {
        prefs.update { it.copy(chatModel = model) }
        val id = convId.value ?: return
        switchModel(id, model)
    }
    val live = MutableStateFlow<LiveTurn?>(null)
    val speakingId = MutableStateFlow<Long?>(null)
    val recording = MutableStateFlow(false)
    val transcribing = MutableStateFlow(false)
    val micLevel get() = recorder.level
    val transcript = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val notice = MutableSharedFlow<String>(extraBufferCapacity = 4)
    private var job: Job? = null
    private var stopRec: CompletableDeferred<Unit>? = null

    val busy: Boolean get() = job?.isActive == true

    fun open(id: String?) {
        moved = true
        // The store is switched before the id, so the message flows never look a saved id up in the temporary database.
        if (convId.value != id || temp != null) { cancel(); endTemporary(); convId.value = id; live.value = null }
    }
    fun newChat() = open(null)

    /** A chat that saves and syncs nothing. Whatever chat was open is closed first. */
    fun newTemporaryChat() {
        moved = true
        cancel(); endTemporary()
        val t = TempChat.start(ctx)
        temp = t; tempAgent = Agent(ctx, t.db, temporary = true, tempDir = t.files.dir); temporary.value = true; store.value = t.db
        convId.value = null; live.value = null
    }

    /** Drops the temporary chat: waits for its turn to stop so nothing writes to a closed database, then deletes it. */
    private fun endTemporary() {
        val t = temp ?: return
        val j = job
        temp = null; tempAgent = null; temporary.value = false; store.value = saved
        // The screen has already moved to another chat; the delay lets its flows leave the old database before it closes.
        ContextEngine.scope.launch { j?.join(); delay(1_500); t.discard() }
    }

    fun cancel() { job?.cancel() }

    private suspend fun ensureConversation(dao: ChatDao, first: String): String {
        convId.value?.let { return it }
        val id = UUID.randomUUID().toString(); val now = System.currentTimeMillis()
        dao.upsert(Conversation(id, first.lineSequence().first().trim().take(48).ifBlank { "New chat" }, now, now))
        convId.value = id
        return id
    }

    private fun jpeg(uri: Uri): ByteArray? = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1; while (opts.outWidth / sample > 2000) sample *= 2
        val bmp = ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }!!
        val scale = 1280f / maxOf(bmp.width, bmp.height)
        val b = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }.getOrNull()

    // ----- sending -----

    /** The store, agent and folder of the chat that was open when a turn started. The turn stays there even if the user opens another chat meanwhile. */
    private class Here(val db: AppDb, val agent: Agent, val dir: File, val temp: Boolean) { val dao = db.dao() }
    private fun here() = Here(temp?.db ?: saved, agent, filesDir(), temp != null)

    private fun savePhotos(attach: List<Attachment>, dir: File): List<String> =
        attach.filterIsInstance<Attachment.Image>().mapNotNull { a -> jpeg(a.uri)?.let { b -> dir.resolve("up_${System.nanoTime()}.jpg").also { it.writeBytes(b) }.absolutePath } }

    /** True when a feature that cannot wait was asked for with no gateway. The user is told. */
    private fun needsGateway(): Boolean = offline.also { if (it) notice.tryEmit(SendQueue.NEEDS) }

    /**
     * Sends, or queues when the gateway cannot be reached. False when nothing was taken, so the caller keeps the text.
     * [ref] tags a typed message with the card it answers (`ui:`); Search and Phone tag themselves with `mode:`. [count] is for Image mode.
     */
    fun send(text: String, attach: List<Attachment>, mode: String, ref: String? = null, count: Int = 1): Boolean {
        val typed = text.trim()
        if (typed.isEmpty() && attach.isEmpty()) return false
        if (busy) return false
        val docs = attach.filterIsInstance<Attachment.Doc>()
        val t = withDocs(typed, docs)
        val tag = ref ?: when (mode) { "Search" -> Modes.ref(Modes.SEARCH); "Phone" -> Modes.ref(Modes.PHONE); "Image" -> Tiles.ref(count); else -> null }
        val name = typed.ifBlank { docs.firstOrNull()?.name ?: "Photo" }
        val s = here()
        if (mode == "Image") { if (needsGateway()) return false }
        else if (SendQueue.waits(offline, queue.value.filter { it.conversationId == convId.value }, System.currentTimeMillis())) return enqueue(s, name, t, attach, tag)
        job = viewModelScope.launch(Dispatchers.Default) {
            val id = ensureConversation(s.dao, name)
            val paths = runCatching { savePhotos(attach, s.dir) }.getOrDefault(emptyList())
            turn(s, id, t, paths, tag, if (mode == "Image") count else 0)
        }
        return true
    }

    /** Collects what one turn of the agent produces and stores it when the turn ends, however it ends. */
    private inner class Collect(val s: Here, val id: String) {
        private val partial = StringBuilder()
        private var steps: List<ToolStep> = emptyList()
        private var done: AgentEvent.Finished? = null
        private val remembered = mutableListOf<String>()
        private val cards = mutableListOf<AgentEvent.Card>()
        val nothingYet get() = partial.isEmpty() && steps.isEmpty()

        suspend fun on(ev: AgentEvent) {
            when (ev) {
                is AgentEvent.Text -> { partial.append(ev.delta); live.update { (it ?: LiveTurn()).copy(text = partial.toString(), working = "") } }
                is AgentEvent.Steps -> { steps = ev.steps; live.update { (it ?: LiveTurn()).copy(steps = ev.steps) } }
                is AgentEvent.Gate -> live.update { (it ?: LiveTurn()).copy(gate = GateReq(ev.step, ev.summary, ev.decide, ev.tool)) }
                is AgentEvent.Image -> s.dao.insert(Message(conversationId = id, role = "assistant", content = ev.prompt, createdAt = System.currentTimeMillis(), kind = "image", mediaPath = ev.path, model = prefs.value.imageModel))
                is AgentEvent.Remembered -> remembered += ev.text
                is AgentEvent.Card -> cards += ev
                is AgentEvent.Finished -> done = ev
            }
        }

        /** [thought] is the rung Think harder asked, null for an ordinary answer. */
        suspend fun store(thought: String? = null) {
            val text = partial.toString().trim()
            // The ui.show call is shown as its card, not as a tool step.
            steps = steps.filter { it.name != UiShow.LABEL }
            if (text.isNotEmpty() || steps.isNotEmpty()) {
                val m = Message(conversationId = id, role = "assistant", content = text, createdAt = System.currentTimeMillis(),
                    mediaPath = thought?.let { AnswerTag.think(it) } ?: done?.asked?.ifBlank { null }?.let { AnswerTag.by(it) },
                    toolJson = if (steps.isNotEmpty()) Json.encodeToString(steps) else null, model = done?.model)
                val mid = s.dao.insert(m)
                if (prefs.value.speakReplies && text.isNotEmpty() && (!s.temp || temp != null)) speak(m.copy(id = mid))
            }
            // Role system keeps a card out of every replay and summary: the reply text already carries the answer.
            cards.forEach { s.dao.insert(Message(conversationId = id, role = "system", content = it.stored ?: UiShow.textCard(it.fallback.orEmpty()), createdAt = System.currentTimeMillis(), kind = "ui")) }
            remembered.forEach { s.dao.insert(Message(conversationId = id, role = "system", content = it, createdAt = System.currentTimeMillis(), kind = "memory")) }
        }
    }

    /** One turn. [draw] is how many pictures to make, 0 for a chat turn. [from] is the waiting message this turn sends, if it came from the queue. */
    private suspend fun turn(s: Here, id: String, t: String, paths: List<String>, tag: String?, draw: Int, from: QueuedMessage? = null) {
        val dao = s.dao
        val c = Collect(s, id)
        val mine = mutableListOf<Long>()
        var back = false
        try {
            val now = from?.typedAt ?: System.currentTimeMillis()
            // Leaving the queue and entering the thread is one step, so a message is never in both or in neither.
            val taken = s.db.withTransaction {
                if (from != null && s.db.queue().delete(from.id) == 0) return@withTransaction false
                // One message per image; the last one carries the words.
                paths.dropLast(1).forEach { mine += dao.insert(Message(conversationId = id, role = "user", content = "", createdAt = now, kind = "image", mediaPath = it)) }
                mine += dao.insert(Message(conversationId = id, role = "user", content = t, createdAt = now, kind = if (paths.isNotEmpty()) "image" else "text", mediaPath = paths.lastOrNull() ?: tag))
                true
            }
            if (!taken) return
            touch(dao, id)
            live.value = LiveTurn(working = if (draw > 1) "Drawing $draw images" else if (draw == 1) "Drawing" else "Thinking")
            if (draw > 0) { this.draw(s, id, t, draw); return }
            val lastUser = paths.lastOrNull()?.let { userImageMessage(t, Base64.encodeToString(File(it).readBytes(), Base64.NO_WRAP)) }
            s.agent.run(id, dao.messagesOnce(id), lastUser, useTools = true) { c.on(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is Unreachable) {
                GatewayLink.state.value = Link.Down
                // The gateway never saw it, so the message waits instead of failing. Once anything has come back it is an ordinary fault.
                back = c.nothingYet
            }
            if (!back) dao.insert(Message(conversationId = id, role = "assistant", content = e.message ?: "Something went wrong.", createdAt = System.currentTimeMillis(), kind = "error"))
        } finally {
            withContext(NonCancellable) {
                if (back) s.db.withTransaction {
                    mine.forEach { dao.deleteMessage(it) }
                    s.db.queue().insert(from ?: QueuedMessage(conversationId = id, content = t, photos = paths.joinToString("\n"), ref = tag, typedAt = System.currentTimeMillis()))
                } else c.store()
                live.value = null
                touch(dao, id)
            }
        }
    }

    // ----- the offline queue -----

    val offline: Boolean get() = GatewayLink.state.value == Link.Down
    private val store = MutableStateFlow(saved)
    /** Every waiting message of the open store: all saved chats, or the one temporary chat, whose queue is in memory like the rest of it. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val queue: StateFlow<List<QueuedMessage>> = store.flatMapLatest { it.queue().all() }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    /** The waiting message open for editing. It is not sent until the edit is done. */
    val editing = MutableStateFlow<Long?>(null)
    private val enqueueing = Mutex()
    private var moved = false

    init {
        // After a restart the app comes back to the chat that still has something to send.
        viewModelScope.launch { saved.queue().first()?.let { if (!moved && temp == null && convId.value == null) convId.value = it.conversationId } }
    }

    private fun enqueue(s: Here, name: String, t: String, attach: List<Attachment>, tag: String?): Boolean {
        if (queue.value.size >= SendQueue.MAX) { notice.tryEmit(SendQueue.FULL); return false }
        viewModelScope.launch(Dispatchers.IO) {
            enqueueing.withLock {
                val id = ensureConversation(s.dao, name)
                s.db.queue().insert(QueuedMessage(conversationId = id, content = t, photos = savePhotos(attach, s.dir).joinToString("\n"), ref = tag, typedAt = System.currentTimeMillis()))
                touch(s.dao, id)
            }
        }
        return true
    }

    /** Sends what waits in the open chat, one at a time. Run it only while the chat is on screen: a turn may need an approval. */
    suspend fun runQueue() {
        while (true) {
            val next = combine(GatewayLink.state, queue, convId, live, editing) { l, all, id, now, held ->
                if (l != Link.Ok || now != null) null else SendQueue.next(all.filter { it.conversationId == id }, held, System.currentTimeMillis())
            }.filterNotNull().first()
            job?.join()
            val s = here()
            val row = s.db.queue().byId(next.id)
            if (row != null && !busy && convId.value == row.conversationId && editing.value != row.id && !offline)
                job = viewModelScope.launch(Dispatchers.Default) { turn(s, row.conversationId, row.content, row.photoPaths, row.ref, 0, row) }
            else delay(100)
            job?.join()
        }
    }

    fun editQueued(q: QueuedMessage, typed: String) {
        val s = here()
        viewModelScope.launch(Dispatchers.IO) {
            // Only the typed words are edited. The text of attached files follows them unchanged.
            val files = q.content.removePrefix(splitDocs(q.content).first)
            if (typed.isNotBlank() || files.isNotEmpty() || q.photos.isNotBlank()) s.db.queue().edit(q.id, typed.trim() + files)
            editing.value = null
        }
    }

    fun cancelQueued(q: QueuedMessage) {
        val s = here()
        viewModelScope.launch(Dispatchers.IO) {
            if (s.db.queue().delete(q.id) == 0) return@launch
            q.photoPaths.forEach { File(it).delete() }
            // A chat that never held anything else goes with its last waiting message.
            if (s.db.queue().countIn(q.conversationId) == 0 && s.dao.messagesOnce(q.conversationId).isEmpty()) {
                if (convId.value == q.conversationId) convId.value = null
                s.dao.deleteConversation(q.conversationId)
            }
        }
    }

    fun sendAnyway(q: QueuedMessage) { val s = here(); viewModelScope.launch(Dispatchers.IO) { s.db.queue().agree(q.id) } }

    // ----- several takes of one image -----

    /** Image messages whose takes are being made now. A take marked as being made in any other message was cut off. */
    val drawing = MutableStateFlow<Set<Long>>(emptySet())

    private suspend fun draw(s: Here, id: String, prompt: String, n: Int) {
        val model = prefs.value.imageModel
        val m = Message(conversationId = id, role = "assistant", content = prompt, createdAt = System.currentTimeMillis(), kind = "image", model = model)
        if (n <= 1) {
            val f = s.dir.resolve("img_${System.currentTimeMillis()}.png"); f.writeBytes(Rh(prefs.value).image(model, prompt))
            s.dao.insert(m.copy(createdAt = System.currentTimeMillis(), mediaPath = f.absolutePath)); return
        }
        val start = Tiles.start(n)
        val row = m.copy(tiles = Tiles.encode(start)).let { it.copy(id = s.dao.insert(it)) }
        val end = fill(s, row, start, start.indices.toList())
        Tiles.failure(end)?.let { s.dao.deleteMessage(row.id); throw RhException(it) }
    }

    /** Makes the takes at [which], each as its own request, and stores every one as it ends. */
    private suspend fun fill(s: Here, m: Message, from: List<Tile>, which: List<Int>): List<Tile> {
        val lock = Mutex()
        var tiles = from.mapIndexed { i, t -> if (i in which) Tile() else t }
        suspend fun save(f: (List<Tile>) -> List<Tile>) = lock.withLock { tiles = f(tiles); s.dao.setTiles(m.id, Tiles.encode(tiles)) }
        val model = m.model ?: prefs.value.imageModel
        val seeded = Catalog.find(model)?.seed == true
        drawing.update { it + m.id }
        try {
            save { it }
            coroutineScope {
                which.forEach { i ->
                    launch {
                        val made = try {
                            val f = s.dir.resolve("img_${System.nanoTime()}_$i.png")
                            f.writeBytes(Rh(prefs.value).image(model, m.content, seed = if (seeded) kotlin.random.Random.nextLong(1, Int.MAX_VALUE.toLong()) else null))
                            Tile(Tile.READY, f.absolutePath)
                        } catch (e: CancellationException) { throw e
                        } catch (e: Exception) { Tile(Tile.FAILED, why = (e.message ?: "Could not draw that.").take(120)) }
                        save { l -> l.mapIndexed { j, t -> if (j == i) made else t } }
                    }
                }
            }
        } finally {
            withContext(NonCancellable) { save { Tiles.settle(it) }; drawing.update { it - m.id } }
        }
        return tiles
    }

    fun retryTile(m: Message, i: Int) {
        if (busy) { notice.tryEmit("Wait for this reply to end, then retry."); return }
        if (needsGateway()) return
        val s = here()
        job = viewModelScope.launch(Dispatchers.Default) {
            live.value = LiveTurn(working = "Drawing image ${i + 1}")
            try {
                val now = s.dao.messagesOnce(m.conversationId).firstOrNull { it.id == m.id } ?: return@launch
                fill(s, now, Tiles.settle(Tiles.decode(now.tiles)), listOf(i))
            } finally { live.value = null }
        }
    }

    // ----- Think harder -----

    /** Answers the turn of [o] again with the stronger model and adds that answer at the end. The chat's model, session and summary are not touched. */
    fun thinkHarder(o: Ladder.Offer) {
        if (busy || needsGateway()) return
        val s = here(); val id = o.answer.conversationId
        job = viewModelScope.launch(Dispatchers.Default) {
            val all = s.dao.messagesOnce(id)
            val u = all.subList(0, all.indexOfFirst { it.id == o.answer.id }.coerceAtLeast(0)).indexOfLast { it.role == "user" }
            if (u < 0) return@launch
            if ((s.dao.conversation(id)?.summaryUpTo ?: 0) >= all[u].id) { notice.tryEmit("That message is already summarized. Ask it again."); return@launch }
            val c = Collect(s, id)
            try {
                live.value = LiveTurn(working = "Thinking with ${o.to}")
                s.agent.run(id, all.subList(0, u + 1), null, useTools = true, model = o.to, action = Action.Harder) { c.on(it) }
                if (c.nothingYet) notice.tryEmit(NO_SECOND)
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                if (e is Unreachable) GatewayLink.state.value = Link.Down
                notice.tryEmit(NO_SECOND)
            } finally {
                withContext(NonCancellable) { c.store(thought = o.to); live.value = null; touch(s.dao, id) }
            }
        }
    }

    /** Keep: this chat moves to [model] for good. Unlike [repin] the default for new chats stays. */
    fun keepModel(model: String) { convId.value?.let { switchModel(it, model) } }
    private fun switchModel(id: String, model: String) {
        val dao = dao
        viewModelScope.launch(Dispatchers.IO) { dao.conversation(id)?.let { c -> if (c.model != model) dao.upsert(c.copy(model = model, epoch = c.epoch + 1)) } }
    }

    private suspend fun touch(dao: ChatDao, id: String) { dao.conversation(id)?.let { dao.upsert(it.copy(updatedAt = System.currentTimeMillis())) } }

    fun resolveGate(allow: Boolean, always: Boolean = false) {
        val g = live.value?.gate
        if (g != null && allow && always) rememberApproval(prefs, g)
        g?.decide?.complete(allow); live.update { it?.copy(gate = null) }
    }

    /** Re-runs the chat from the user message at or before [m], dropping everything after it. */
    fun regenerateFrom(m: Message) {
        val id = convId.value ?: return
        // It drops the old answer first, so it must not start without a gateway to give the new one.
        if (busy || needsGateway()) return
        val dao = dao
        viewModelScope.launch {
            val msgs = dao.messagesOnce(id)
            val at = msgs.indexOfFirst { it.id == m.id }
            if (at < 0) return@launch
            val u = msgs.subList(0, at + 1).indexOfLast { it.role == "user" }
            if (u < 0) return@launch
            var first = u
            while (first > 0 && msgs[first - 1].let { it.role == "user" && it.kind == "image" && it.content.isEmpty() }) first--
            val atts = msgs.subList(first, u + 1).mapNotNull { x -> x.mediaPath?.takeIf { x.kind == "image" }?.let { Attachment.Image(Uri.fromFile(File(it)), "image") } }
            val text = msgs[u].content
            // An image drawn in Image mode carries the same words as its prompt.
            val drawn = Tiles.countOf(msgs[u].mediaPath) ?: if (m.role == "assistant" && m.kind == "image" && m.content == text) 1 else null
            val mode = if (drawn != null) "Image" else when (Modes.of(msgs[u].mediaPath)) { Modes.SEARCH -> "Search"; Modes.PHONE -> "Phone"; else -> "Text" }
            msgs.drop(first).forEach { dao.deleteMessage(it.id) }
            send(text, atts, mode, ref = msgs[u].mediaPath?.takeIf { it.startsWith("ui:") }, count = drawn ?: 1)
        }
    }

    fun regenerate() { messages.value.lastOrNull { it.role == "assistant" }?.let { regenerateFrom(it) } }

    /** Asks again for a call the user skipped, then updates the receipt in place. */
    fun askAgain(m: Message, step: ToolStep) {
        if (busy) return
        val dao = dao; val agent = agent
        job = viewModelScope.launch(Dispatchers.Default) {
            try {
                live.value = LiveTurn()
                val ended = agent.rerun(step) { g -> live.update { (it ?: LiveTurn()).copy(gate = GateReq(g.step, g.summary, g.decide, g.tool)) } }
                val list = m.toolJson?.let { runCatching { Json.decodeFromString<List<ToolStep>>(it) }.getOrNull() }.orEmpty().map { if (it.id == step.id) ended else it }
                dao.update(m.copy(toolJson = Json.encodeToString(list)))
            } finally { withContext(NonCancellable) { live.value = null } }
        }
    }

    // ----- cards, research and audio (rich chat) -----

    /** A tap on a card. It is one ordinary user message, tagged with the card it answers so the card stays locked. */
    fun pickCard(m: Message, picks: List<Int>) {
        if (busy) return
        val card = (UiShow.load(m.content) as? UiShow.Loaded.Shown)?.card ?: return
        if ((messages.value.map { it.mediaPath } + queue.value.map { it.ref }).any { UiShow.picksOf(it)?.first == m.id }) return
        val text = UiShow.pickText(card, picks) ?: return
        send(text, emptyList(), "Text", ref = UiShow.refOf(m.id, picks))
    }

    /**
     * Research starts with a check, not a search: the question may need clarifying, then a plan is drafted and shown.
     * Nothing is searched or fetched until the user taps Start on the plan.
     */
    fun planResearch(question: String) {
        val q = question.trim().take(500)
        if (q.isEmpty() || temp != null) return
        viewModelScope.launch(Dispatchers.IO) {
            val id = ensureConversation(dao, q)
            val now = System.currentTimeMillis()
            dao.insert(Message(conversationId = id, role = "user", content = q, createdAt = now))
            val m = Message(conversationId = id, role = "system", content = ResearchJob.encode(ResearchRun(question = q, status = ResearchRun.PREP, stage = "Checking the question", startedAt = now)), createdAt = now, kind = ResearchJob.KIND)
            touch(dao, id)
            prepare(m.copy(id = dao.insert(m)), askFirst = true)
        }
    }

    /** One short call to see if the question is clear; then the plan. A failed call goes straight to a plan from the question. */
    private suspend fun prepare(m: Message, askFirst: Boolean) {
        val j = ResearchJob.decode(m.content) ?: return
        val s = prefs.value; val model = pin.value.ifBlank { s.chatModel }
        suspend fun save(n: ResearchRun) = dao.update(m.copy(content = ResearchJob.encode(n)))
        try {
            if (askFirst) {
                val qs = runCatching { ResearchPrep.clarify(s, j.question, app.caboose.agent.Catalog.models, model) }.getOrDefault(emptyList())
                if (qs.isNotEmpty()) { save(j.copy(status = ResearchRun.CLARIFY, stage = "", questions = qs)); return }
            }
            save(j.copy(status = ResearchRun.PREP, stage = "Drafting the plan", startedAt = System.currentTimeMillis()))
            val d = ResearchPrep.draft(s, ResearchJob.asked(j), model)
            save(j.copy(status = ResearchRun.PLAN, stage = "", subs = d.subs, sources = d.sources, expected = d.expected))
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) { save(j.copy(status = ResearchRun.FAILED, stage = "", reason = (e.message ?: "Could not plan.").take(120))) }
    }

    /** The user's answers, or an empty string to skip the questions. The plan is drafted from them. */
    fun answerResearch(m: Message, answers: String) {
        val j = ResearchJob.decode(m.content)?.takeIf { it.status == ResearchRun.CLARIFY } ?: return
        viewModelScope.launch(Dispatchers.IO) { prepare(m.copy(content = ResearchJob.encode(j.copy(answers = answers.trim().take(500), status = ResearchRun.PREP))), askFirst = false) }
    }

    /** The user's edit of the plan: the sub-questions that will be searched. */
    fun editResearch(m: Message, subs: List<String>) {
        val j = ResearchJob.decode(m.content)?.takeIf { it.status == ResearchRun.PLAN } ?: return
        val clean = subs.map { it.trim().take(200) }.filter { it.length >= 3 }.distinct().take(ResearchPlan.MAX)
        if (clean.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) { dao.update(m.copy(content = ResearchJob.encode(j.copy(subs = clean)))) }
    }

    /** Start is the approval. It works only from an approved plan, or reruns a stopped or failed one. */
    fun startResearch(m: Message) {
        val j = ResearchJob.decode(m.content) ?: return
        if (temp != null) return
        if (j.active || j.status == ResearchRun.PREP || j.status == ResearchRun.CLARIFY) return
        viewModelScope.launch(Dispatchers.IO) {
            if (j.subs.isEmpty()) { prepare(m.copy(content = ResearchJob.encode(j.copy(status = ResearchRun.PREP, startedAt = System.currentTimeMillis()))), askFirst = false); return@launch }
            dao.update(m.copy(content = ResearchJob.encode(j.copy(status = ResearchRun.QUEUED, stage = "Waiting to start", startedAt = System.currentTimeMillis(), endedAt = 0, reason = ""))))
            ResearchWorker.enqueue(ctx, m.conversationId, m.id, pin.value.ifBlank { prefs.value.chatModel })
        }
    }

    /** From the plan card this removes it. While running it stops the job. */
    fun cancelResearch(m: Message) {
        val j = ResearchJob.decode(m.content) ?: return
        viewModelScope.launch(Dispatchers.IO) {
            if (j.status == ResearchRun.PLAN || j.status == ResearchRun.CLARIFY || j.status == ResearchRun.PREP) { dao.deleteMessage(m.id); return@launch }
            ResearchWorker.cancel(ctx, m.id)
            if (j.active) dao.update(m.copy(content = ResearchJob.encode(j.copy(status = ResearchRun.STOPPED, stage = "", endedAt = System.currentTimeMillis()))))
        }
    }

    val making = MutableStateFlow<Set<Long>>(emptySet())

    /** Audio mode: the typed text goes straight to the speech model. No chat model is called. */
    fun makeAudio(text: String) {
        val t = text.trim()
        if (t.isEmpty() || t.length > AudioStore.MAX_CHARS) return
        val dao = dao; val clips = temp?.files
        viewModelScope.launch(Dispatchers.IO) {
            val id = ensureConversation(dao, t)
            val m = Message(conversationId = id, role = "user", content = t, createdAt = System.currentTimeMillis(), kind = "audio", mediaPath = AudioStore.MAKING)
            produce(dao, clips, m.copy(id = dao.insert(m)))
            touch(dao, id)
        }
    }

    fun remakeAudio(m: Message) { val dao = dao; val clips = temp?.files; viewModelScope.launch(Dispatchers.IO) { produce(dao, clips, m) } }

    private suspend fun produce(dao: ChatDao, clips: TempChat.Files?, m: Message) {
        making.update { it + m.id }
        dao.update(m.copy(mediaPath = AudioStore.MAKING))
        try {
            val (pcm, rate) = Rh(prefs.value).speech(m.content, prefs.value.ttsModel, prefs.value.ttsVoice)
            // A temporary chat's clips live in its own folder, which is deleted with it, and are not part of the shared audio cache.
            val clip = clips?.file("clip", "wav")?.also { it.writeBytes(AudioStore.wav(pcm, rate)) } ?: AudioStore.write(ctx, pcm, rate)
            dao.update(m.copy(mediaPath = clip.path))
            if (clips == null) AudioStore.trim(ctx)
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            dao.update(m.copy(mediaPath = AudioStore.FAILED)); notice.tryEmit(e.message ?: "Could not make audio.")
        } finally { making.update { it - m.id } }
    }

    fun deleteMessage(m: Message) { val dao = dao; viewModelScope.launch { dao.deleteMessage(m.id) } }

    /** Pins the words of [m] to memory and leaves a "Remembered" chip in the thread. */
    fun saveToMemory(m: Message) {
        if (temp != null) { notice.tryEmit("A temporary chat saves nothing."); return }
        viewModelScope.launch(Dispatchers.IO) {
            val t = splitDocs(m.content).first.trim().replace(Regex("\\s+"), " ").take(280)
            if (t.isBlank()) { notice.tryEmit("Nothing to save."); return@launch }
            val dup = dao.memoriesOnce().firstOrNull { it.text.equals(t, true) }
            if (dup != null) {
                if (!dup.pinned) dao.update(dup.copy(pinned = true))
                notice.tryEmit("Already in memory."); return@launch
            }
            dao.insert(Memory(text = t, source = "you", pinned = true, createdAt = System.currentTimeMillis()))
            dao.insert(Message(conversationId = m.conversationId, role = "system", content = t, createdAt = System.currentTimeMillis(), kind = "memory"))
        }
    }

    fun undoMemory(m: Message) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.memoriesOnce().firstOrNull { it.text == m.content }?.let { dao.deleteMemory(it.id) }
            dao.deleteMessage(m.id)
        }
    }

    // ----- voice in and out -----
    fun startDictation() {
        if (recording.value || transcribing.value) return
        val stop = CompletableDeferred<Unit>(); stopRec = stop
        viewModelScope.launch {
            recording.value = true
            try {
                val wav = recorder.record(vad = false, stop = stop, maxSeconds = 90)
                recording.value = false
                if (wav == null) { notice.tryEmit("Nothing heard."); return@launch }
                transcribing.value = true
                val text = Rh(prefs.value).transcribe(wav, prefs.value.sttModel)
                if (text.isBlank()) notice.tryEmit("Nothing heard.") else transcript.emit(text)
            } catch (e: Exception) { notice.tryEmit(e.message ?: "Could not use the microphone.") }
            finally { recording.value = false; transcribing.value = false }
        }
    }
    fun stopDictation() { stopRec?.complete(Unit) }

    fun speak(m: Message) {
        if (speakingId.value == m.id) { speaker.stop(); speakingId.value = null; return }
        speaker.stop()
        viewModelScope.launch {
            speakingId.value = m.id
            try {
                val clean = m.content.replace(Regex("[*`#>]"), "").take(1500)
                val (pcm, rate) = Rh(prefs.value).speech(clean, prefs.value.ttsModel, prefs.value.ttsVoice)
                speaker.play(pcm, rate)
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { notice.tryEmit(e.message ?: "Could not read that aloud.") }
            finally { if (speakingId.value == m.id) speakingId.value = null }
        }
    }

    override fun onCleared() {
        speaker.stop()
        // The app is closing or its task is gone: the temporary chat goes with it, now and not on a timer.
        temp?.let { job?.cancel(); temp = null; it.discard() }
        super.onCleared()
    }
}

/** Think harder never removes what is there. */
private const val NO_SECOND = "That model did not answer. Your first answer stands."

enum class LivePhase { Idle, Listening, Thinking, Speaking, Error }

/** Live: hands-free turns. VAD ends each utterance, then STT, the agent, and streamed TTS sentence by sentence. */
class LiveVm(app: Application) : AndroidViewModel(app) {
    private val ctx = app
    val prefs = Prefs.get(app)
    private val dao = AppDb.get(app).dao()
    private val agent = Agent(app)
    private val recorder = Recorder()
    private val speaker = Speaker()

    val phase = MutableStateFlow(LivePhase.Idle)
    val muted = MutableStateFlow(false)
    val heard = MutableStateFlow("")
    val said = MutableStateFlow("")
    val steps = MutableStateFlow<List<ToolStep>>(emptyList())
    val gate = MutableStateFlow<GateReq?>(null)
    val error = MutableStateFlow("")
    val seconds = MutableStateFlow(0)
    val level: Flow<Float> get() = combine(recorder.level, speaker.level) { a, b -> maxOf(a, b) }
    private var loop: Job? = null
    private var clock: Job? = null
    private var convId: String? = null
    val look = LookSession(viewModelScope)

    fun start() {
        if (loop?.isActive == true) return
        look.reset()
        error.value = ""; heard.value = ""; said.value = ""; seconds.value = 0
        clock = viewModelScope.launch { while (true) { delay(1000); seconds.value += 1 } }
        loop = viewModelScope.launch(Dispatchers.Default) { runLoop() }
    }

    fun end() { loop?.cancel(); clock?.cancel(); look.cameraOff(); speaker.stop(); phase.value = LivePhase.Idle; gate.value?.decide?.complete(false); gate.value = null }
    fun toggleMute() { muted.value = !muted.value }
    fun resolve(allow: Boolean, always: Boolean = false) {
        val g = gate.value
        if (g != null && allow && always) rememberApproval(prefs, g)
        g?.decide?.complete(allow); gate.value = null
    }
    /** Turns written to the thread, so the screen can confirm a saved transcript once on end. */
    @Volatile var savedTurns = 0

    private suspend fun runLoop() {
        val rh = Rh(prefs.value)
        try {
            while (currentCoroutineContext().isActive) {
                if (muted.value) { phase.value = LivePhase.Idle; delay(250); continue }
                phase.value = LivePhase.Listening
                val wav = try { recorder.record(vad = true) } catch (e: Exception) { error.value = e.message ?: "Microphone unavailable."; phase.value = LivePhase.Error; return }
                if (wav == null) continue
                phase.value = LivePhase.Thinking
                // Taken at the end of speech, before transcription, so the frame matches what was said.
                val frame = look.takeForTurn()
                val text = try { rh.transcribe(wav, prefs.value.sttModel) } catch (e: CancellationException) { throw e } catch (e: Exception) { look.finishSend(false); error.value = e.message ?: "Could not transcribe."; delay(1500); error.value = ""; continue }
                if (text.isBlank()) { look.finishSend(false); continue }
                heard.value = text; said.value = ""; steps.value = emptyList()
                turn(text, frame)
            }
        } finally { phase.value = LivePhase.Idle }
    }

    private suspend fun turn(text: String, frame: ByteArray?) = coroutineScope {
        val now = System.currentTimeMillis()
        val id = convId ?: UUID.randomUUID().toString().also { convId = it; dao.upsert(Conversation(it, "Live " + java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.ENGLISH).format(java.util.Date()), now, now)) }
        // The frame itself is never stored: the thread keeps a text marker and the frame stays in memory for this request.
        dao.insert(Message(conversationId = id, role = "user", content = Look.stored(text, frame != null), createdAt = now))
        val history = dao.messagesOnce(id)
        val lastUser = frame?.let { userImageMessage(text, Base64.encodeToString(it, Base64.NO_WRAP)) }
        var sentFrame = false
        val full = StringBuilder(); val pending = StringBuilder()
        val queue = Channel<Pair<ByteArray, Int>>(2)
        val tts = launch {
            for ((pcm, rate) in queue) { phase.value = LivePhase.Speaking; speaker.play(pcm, rate) }
        }
        suspend fun flushSentence(force: Boolean) {
            while (true) {
                val m = Regex("""[.!?…]+["')\]]*(\s|$)|\n""").find(pending)
                val cut = if (m != null) m.range.last + 1 else if (force && pending.isNotBlank()) pending.length else if (pending.length > 220) pending.lastIndexOf(' ').takeIf { it > 40 } ?: pending.length else -1
                if (cut <= 0) break
                val s = pending.substring(0, cut).trim(); pending.delete(0, cut)
                val clean = s.replace(Regex("[*`#>_]"), "").trim()
                if (clean.length > 1) runCatching { queue.send(Rh(prefs.value).speech(clean, prefs.value.ttsModel, prefs.value.ttsVoice)) }
                if (!force && m == null) break
            }
        }
        try {
            agent.run(id, history, lastUser, useTools = true, action = app.caboose.agent.Action.Live) { ev ->
                if (!sentFrame) { sentFrame = true; look.finishSend(frame != null) }
                when (ev) {
                    is AgentEvent.Text -> { full.append(ev.delta); pending.append(ev.delta); said.value = full.toString(); flushSentence(false) }
                    is AgentEvent.Steps -> steps.value = ev.steps
                    is AgentEvent.Gate -> gate.value = GateReq(ev.step, ev.summary, ev.decide, ev.tool)
                    is AgentEvent.Image -> {}
                    is AgentEvent.Remembered -> {}
                    is AgentEvent.Card -> {}
                    is AgentEvent.Finished -> {}
                }
            }
            flushSentence(true)
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) { error.value = e.message ?: "The turn failed."; delay(2000); error.value = "" }
        finally {
            look.finishSend(false)
            queue.close(); tts.join()
            if (full.isNotBlank()) dao.insert(Message(conversationId = id, role = "assistant", content = full.toString().trim(), createdAt = System.currentTimeMillis(),
                toolJson = steps.value.takeIf { it.isNotEmpty() }?.let { Json.encodeToString(it) }))
            savedTurns++
        }
    }

    override fun onCleared() { end(); super.onCleared() }
}
