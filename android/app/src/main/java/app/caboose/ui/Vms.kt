package app.caboose.ui

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.util.Base64
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import androidx.lifecycle.viewmodel.compose.SavedStateHandleSaveableApi
import androidx.lifecycle.viewmodel.compose.saveable
import app.caboose.BuildConfig
import app.caboose.agent.Caps
import app.caboose.vision.Look
import app.caboose.vision.LookSession
import app.caboose.vision.Photo
import app.caboose.agent.*
import app.caboose.audio.AudioStore
import app.caboose.audio.IcuNumbers
import app.caboose.audio.ReadAloud
import app.caboose.audio.Speakable
import app.caboose.audio.SpeechMaker
import app.caboose.audio.Recorder
import app.caboose.audio.Speaker
import app.caboose.data.*
import app.caboose.surfaces.Mic
import app.caboose.work.ResearchWorker
import app.caboose.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.File
import java.util.UUID

data class GateReq(val step: ToolStep, val summary: String, val decide: CompletableDeferred<Boolean>, val tool: String = "")
data class LiveTurn(val text: String = "", val steps: List<ToolStep> = emptyList(), val gate: GateReq? = null, val working: String = "", /** What the person should know now and not only at the end. */ val note: String = "") {
    /** A card that was answered elsewhere, by a Stop for example, goes when the step moves on. */
    fun stepped(s: List<ToolStep>) = copy(steps = s, gate = gate?.takeUnless { it.decide.isCompleted })
    /** Nothing to show yet but the line that says what is going on. */
    val onlyWorking get() = text.isBlank() && steps.isEmpty() && gate == null
}

/** Debug builds only: pretend the server has no model of these kinds, to see the UI adapt. */
object DebugDrop { var modalities: Set<String> = emptySet() }

/** Shared: the servers, whether each answers, and what each lists. */
class AppVm(app: Application) : AndroidViewModel(app) {
    val prefs = Prefs.get(app)
    val settings = prefs.flow
    /** The list of the server chats run on. */
    val models: StateFlow<List<RhModel>> = combine(Catalog.lists, Catalog.chat) { l, id -> l[id]?.models.orEmpty() }.stateIn(viewModelScope, SharingStarted.Eagerly, Catalog.models)
    val link: StateFlow<Link> = GatewayLink.chat().map { it.link }.stateIn(viewModelScope, SharingStarted.Eagerly, Link.Unknown)
    val linkNote: StateFlow<String> = GatewayLink.chat().map { it.note }.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val caps: StateFlow<Caps> = combine(Catalog.lists, prefs.flow) { lists, st -> Caps.of(st, lists) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, Caps.of(prefs.value))
    val watch = ServerWatch(viewModelScope, prefs)
    val forms = ServerForms()

    private val net = app.getSystemService(ConnectivityManager::class.java)
    private val netWatch = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { GatewayLink.network.value = true; watch.all(quiet = true) }
        override fun onLost(network: Network) { GatewayLink.network.value = false; watch.lost() }
    }

    /** The networks under a VPN. The VPN itself stays the default network when they go, so it never reports the loss: check instead of guessing. */
    private val underWatch = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { watch.all(quiet = true) }
        override fun onLost(network: Network) { watch.all(quiet = true, again = true) }
    }

    init {
        watch.start()
        // The default network: a VPN that comes up counts as a new one, which is when a gateway behind it can be reached.
        runCatching { net.registerDefaultNetworkCallback(netWatch) }
        // A request asks for NOT_VPN unless told otherwise.
        runCatching { net.registerNetworkCallback(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), underWatch) }
    }
    override fun onCleared() { listOf(netWatch, underWatch).forEach { runCatching { net.unregisterNetworkCallback(it) } }; super.onCleared() }

    /** Checks the server chats run on. [quiet] keeps the last state on show until the answer is in, for checks the user did not ask for. */
    fun refresh(quiet: Boolean = false) = watch.check(prefs.value.of(ModelJob.Chat).id, quiet)
    /** Checks every server with a job that does not answer now. */
    fun recheck() = watch.down()
}

class ChatVm(app: Application, state: SavedStateHandle) : AndroidViewModel(app) {
    private val ctx = app
    // What is being written lives here and not in the screen, so a rotation, a fold or a move between Chat and Library keeps it.
    @OptIn(SavedStateHandleSaveableApi::class)
    val draft: MutableState<String> = state.saveable("draft") { mutableStateOf("") }
    @OptIn(SavedStateHandleSaveableApi::class)
    val mode: MutableState<String> = state.saveable("mode") { mutableStateOf("Text") }
    val attached = mutableStateOf<List<Attachment>>(emptyList())
    fun clearDraft() { draft.value = ""; attached.value = emptyList(); mode.value = "Text"; quote.value = "" }
    /** The part of an answer that goes with the next message. Blank for none. It belongs to the open chat and is not kept when that changes. */
    val quote = mutableStateOf("")
    private var lastQuote = ""
    /** A drawing, a clip and a research job are not answers about a part of an answer, so the quote waits while one of those modes is on. */
    fun quotes(mode: String) = mode !in setOf("Image", "Audio", "Research")
    fun askAbout(part: String) { quote.value = Quote.clip(part); if (!quotes(mode.value)) mode.value = "Text"; ComposerFocus.wanted.value = true }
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

    /** Fixed once the chat has its first message, see [setTemporary]. */
    val temporary = MutableStateFlow(false)
    /** Where this chat keeps files it makes: its own cache folder when temporary. */
    fun filesDir(): File = TempChat.mediaDir(ctx.filesDir, temp?.files?.dir)
    /** Where a file goes that is handed to another app: null for the usual place, a folder that goes with the chat for a temporary one. */
    fun sharing(): File? = temp?.files?.let { f -> if (!f.closed) f.dir.mkdirs(); f.dir.resolve("out") }
    /** Where the page images of a PDF go. Fixed when the reading starts, so pages read for a temporary chat never land outside it. */
    fun pageFiles(): () -> File { val files = temp?.files; return { files?.file("page", "jpg") ?: File(ctx.cacheDir, TempChat.PAGES).apply { mkdirs() }.resolve("p_${System.nanoTime()}.jpg") } }
    /** Tells later whether the temporary chat that is open now has closed. Never true for a saved chat. */
    fun draftClosed(): () -> Boolean { val t = temp; return { t != null && temp !== t } }
    fun cameraFile(): File = temp?.files?.file("cam", "jpg") ?: File(ctx.cacheDir, TempChat.CAMERA).apply { mkdirs() }.resolve("cam_${System.nanoTime()}.jpg")

    val convId = MutableStateFlow<String?>(null)
    @OptIn(ExperimentalCoroutinesApi::class)
    val messages: StateFlow<List<Message>> = convId.flatMapLatest { id -> if (id == null) flowOf(emptyList()) else dao.messages(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    @OptIn(ExperimentalCoroutinesApi::class)
    val title: StateFlow<String> = convId.flatMapLatest { id -> if (id == null) flowOf("New chat") else dao.conversationFlow(id).map { it?.title ?: "New chat" } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "New chat")
    @OptIn(ExperimentalCoroutinesApi::class)
    val conv: StateFlow<Conversation?> = convId.flatMapLatest { id -> if (id == null) flowOf(null) else dao.conversationFlow(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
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
        if (convId.value != id || temp != null) { job?.cancel(); endTemporary(); convId.value = id; live.value = null; quote.value = "" }
    }
    fun newChat() = open(null)

    /** From a notification, which may be older than the chat's end. */
    fun openSaved(id: String) {
        moved = true
        viewModelScope.launch {
            if (saved.dao().conversation(id) != null) open(id)
            else android.widget.Toast.makeText(ctx, "That chat was deleted.", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    /** A chat that saves and syncs nothing. Whatever chat was open is closed first. */
    fun newTemporaryChat() {
        moved = true
        job?.cancel(); endTemporary()
        val t = TempChat.start(ctx)
        temp = t; tempAgent = Agent(ctx, t.db, temporary = true, tempDir = t.files.dir); temporary.value = true; store.value = t.db
        convId.value = null; live.value = null; quote.value = ""
    }

    /** Turns a chat that has not started into a temporary one, or back. What is typed stays, and so does the mode. */
    fun setTemporary(on: Boolean) {
        if (on == temporary.value || !TempChat.canSwitch(convId.value, busy)) return
        if (on) { newTemporaryChat(); return }
        val words = draft.value; val how = mode.value; val files = attached.value.isNotEmpty()
        newChat()
        draft.value = words; mode.value = how
        // Camera pictures and PDF pages are in the folder that goes with the chat.
        if (files) notice.tryEmit("Attachments went with the temporary chat.")
    }

    /** Drops the temporary chat: waits for its turn to stop so nothing writes to a closed database, then deletes it. */
    private fun endTemporary() {
        val t = temp ?: return
        clearDraft()
        val j = job
        temp = null; tempAgent = null; temporary.value = false; store.value = saved
        // The screen has already moved to another chat; the delay lets its flows leave the old database before it closes.
        ContextEngine.scope.launch { j?.join(); delay(1_500); t.discard() }
    }

    /** Deletes a saved chat and what is only its own. Its turn is stopped first, so nothing is written after it. */
    fun deleteChat(id: String) {
        val turn = job.takeIf { temp == null && convId.value == id }
        if (temp == null && convId.value == id) newChat()
        ContextEngine.scope.launch { turn?.join(); ChatFiles.deleteChat(ctx, saved, id) }
    }

    /** The user pressed Stop. Leaving the chat cancels the turn too, but says nothing about how it was going. */
    fun cancel() { job?.cancel(app.caboose.skills.UserStop()) }

    private suspend fun ensureConversation(dao: ChatDao, first: String): String {
        convId.value?.let { return it }
        val id = UUID.randomUUID().toString(); val now = System.currentTimeMillis()
        dao.upsert(Conversation(id, chatTitle(first), now, now))
        convId.value = id
        return id
    }

    // ----- sending -----

    /** The store, agent and folder of the chat that was open when a turn started. The turn stays there even if the user opens another chat meanwhile. */
    private class Here(val db: AppDb, val agent: Agent, val dir: File, val temp: Boolean) { val dao = db.dao() }
    private fun here() = Here(temp?.db ?: saved, agent, filesDir(), temp != null)

    /** Copies the photos of a message. When one cannot be read nothing is sent: the message goes back to the composer without it, and null is returned. */
    private suspend fun savePhotos(typed: String, attach: List<Attachment>, mode: String, dir: File): List<String>? {
        val images = attach.filterIsInstance<Attachment.Image>()
        val (paths, bad) = allOrBad(images, { a ->
            Photo.jpeg(ctx, a.uri)?.let { b -> runCatching { dir.resolve("up_${System.nanoTime()}.jpg").also { it.writeBytes(b) }.absolutePath }.getOrNull() }
        }) { File(it).delete() }
        if (bad.isEmpty()) { images.forEach { dropCopy(it.uri) }; return paths }
        // On the main thread, so that it comes after the composer has cleared itself.
        withContext(Dispatchers.Main) { if (draft.value.isBlank() && attached.value.isEmpty()) { draft.value = typed; attached.value = attach - bad.toSet(); this@ChatVm.mode.value = mode; quote.value = lastQuote } }
        notice.tryEmit(photoNote(bad.size) + " Nothing was sent.")
        return null
    }

    /** A picture from outside is left alone. The copy a share, a PDF or the camera made for the draft has done its work. */
    private fun dropCopy(uri: Uri) {
        val path = if (uri.authority == "${ctx.packageName}.files") uri.pathSegments.let { p -> if (p.firstOrNull() == "camera") File(ctx.cacheDir, TempChat.CAMERA).resolve(p.last()).path else null } else uri.path.takeIf { uri.scheme == "file" }
        TempChat.draftCopy(ctx.cacheDir, path)?.delete()
    }

    /** True when a feature that cannot wait was asked for while the server of its [job] is away. The user is told. */
    private fun needsGateway(job: ModelJob = ModelJob.Chat): Boolean = GatewayLink.down(prefs.value, job).also { if (it) notice.tryEmit(SendQueue.needs(prefs.value.label(job))) }
    /** What does [job] now. The features without one are hidden, so this fails only when that changed a moment ago. */
    private fun use(job: ModelJob): Use = Jobs.use(prefs.value, job) ?: throw RhException("No model is chosen for ${job.noun}. Pick one in Settings.")

    /**
     * Sends, or queues when the gateway cannot be reached. False when nothing was taken, so the caller keeps the text.
     * [ref] tags a typed message with the card it answers (`ui:`); Search and Phone tag themselves with `mode:`. [count] is for Image mode.
     * [about] is the quote above the text box. It goes in front of the words, and only the composer sends one.
     */
    fun send(text: String, attach: List<Attachment>, mode: String, ref: String? = null, count: Int = 1, about: String = ""): Boolean {
        val typed = text.trim()
        if (typed.isEmpty() && attach.isEmpty()) return false
        if (busy) return false
        val docs = attach.filterIsInstance<Attachment.Doc>()
        val t = withDocs(Quote.join(about, typed), docs)
        val photos = attach.any { it is Attachment.Image }
        val pick = if (mode == "Image" && !photos) changing(messages.value) else null
        val tag = ref ?: when (mode) { "Search" -> Modes.ref(Modes.SEARCH); "Phone" -> Modes.ref(Modes.PHONE); "Image" -> ImageChange.ref(count, pick, tapped.value != null); else -> null }
        val name = typed.ifBlank { docs.firstOrNull()?.name ?: "Photo" }
        val s = here()
        if (mode == "Image") { if (needsGateway(ModelJob.Images)) return false; tapped.value = null }
        else if (SendQueue.waits(offline, queue.value.filter { it.conversationId == convId.value }, System.currentTimeMillis())) return enqueue(s, name, t, typed, attach, mode, tag).also { if (it) used(about) }
        used(about)
        job = viewModelScope.launch(Dispatchers.Default) {
            // A drawing never goes on without the photo it was to be made from.
            val paths = savePhotos(typed, attach, mode, s.dir) ?: return@launch
            val id = ensureConversation(s.dao, name)
            turn(s, id, t, paths, tag, if (mode == "Image") count else 0)
        }
        return true
    }

    private fun used(about: String) { lastQuote = about; if (about.isNotEmpty()) quote.value = "" }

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
                is AgentEvent.Unsay -> { ev.from(partial); live.update { it?.copy(text = partial.toString()) } }
                is AgentEvent.Steps -> { steps = ev.steps; live.update { (it ?: LiveTurn()).stepped(ev.steps) } }
                is AgentEvent.Gate -> live.update { (it ?: LiveTurn()).copy(gate = GateReq(ev.step, ev.summary, ev.decide, ev.tool)) }
                is AgentEvent.Image -> s.dao.insert(Message(conversationId = id, role = "assistant", content = ev.prompt, createdAt = System.currentTimeMillis(), kind = "image", mediaPath = ev.path, model = ev.model, made = ev.made))
                is AgentEvent.Remembered -> remembered += ev.text
                is AgentEvent.Card -> cards += ev
                is AgentEvent.Finished -> done = ev
            }
        }

        /** [added] is the tag of an answer that was asked for after a first one, null for an ordinary answer. */
        suspend fun store(added: String? = null, fault: Throwable? = null) {
            val text = partial.toString().trim()
            // The ui.show call is shown as its card, not as a tool step.
            steps = steps.filter { it.name != UiShow.LABEL }
            if (text.isNotEmpty() || steps.isNotEmpty()) {
                val m = Message(conversationId = id, role = "assistant", content = text, createdAt = System.currentTimeMillis(),
                    mediaPath = added ?: done?.asked?.ifBlank { null }?.let { AnswerTag.by(it) },
                    toolJson = if (steps.isNotEmpty()) Json.encodeToString(steps) else null, model = done?.model)
                val mid = s.dao.insert(m)
                if (prefs.value.speakReplies && text.isNotEmpty() && (!s.temp || temp != null)) speak(m.copy(id = mid))
            }
            // Role system keeps a card out of every replay and summary: the reply text already carries the answer.
            cards.forEach { s.dao.insert(Message(conversationId = id, role = "system", content = it.stored ?: UiShow.textCard(it.fallback.orEmpty()), createdAt = System.currentTimeMillis(), kind = "ui")) }
            remembered.forEach { s.dao.insert(Message(conversationId = id, role = "system", content = it, createdAt = System.currentTimeMillis(), kind = "memory")) }
            // Last, so it is the end of the thread and its Try again shows.
            if (fault != null) s.dao.insert(Fault.row(id, fault, partial = !nothingYet))
            else done?.cut?.let { if (added == null) s.dao.insert(Fault.row(id, it, partial = true)) else notice.tryEmit(it) }
        }
    }

    /** One turn. [draw] is how many pictures to make, 0 for a chat turn. [from] is the waiting message this turn sends, if it came from the queue. */
    private suspend fun turn(s: Here, id: String, t: String, paths: List<String>, tag: String?, draw: Int, from: QueuedMessage? = null) {
        val dao = s.dao
        val c = Collect(s, id)
        val mine = mutableListOf<Long>()
        var back = false
        var fault: Throwable? = null
        try {
            val now = from?.typedAt ?: System.currentTimeMillis()
            // Leaving the queue and entering the thread is one step, so a message is never in both or in neither.
            val taken = s.db.withTransaction {
                if (from != null && s.db.queue().delete(from.id) == 0) return@withTransaction false
                // One message per image; the last one carries the words. In Image mode the words stand alone, since their tag says what to draw.
                val own = if (draw > 0) null else paths.lastOrNull()
                (if (draw > 0) paths else paths.dropLast(1)).forEach { mine += dao.insert(Message(conversationId = id, role = "user", content = "", createdAt = now, kind = "image", mediaPath = it)) }
                mine += dao.insert(Message(conversationId = id, role = "user", content = t, createdAt = now, kind = if (own != null) "image" else "text", mediaPath = own ?: tag))
                true
            }
            if (!taken) return
            touch(dao, id)
            live.value = LiveTurn(working = if (draw > 1) "Drawing $draw images" else if (draw == 1) "Drawing" else "Thinking")
            if (draw > 0) {
                val all = dao.messagesOnce(id)
                ImageChange.asked(all, all.indexOfFirst { it.id == mine.last() })?.let { picture(s, id, it) }
                return
            }
            val lastUser = paths.lastOrNull()?.let { userImageMessage(t, Base64.encodeToString(File(it).readBytes(), Base64.NO_WRAP)) }
            s.agent.run(id, dao.messagesOnce(id), lastUser, useTools = true) { c.on(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is Unreachable) {
                GatewayLink.down(e)
                // The gateway never saw it, so the message waits instead of failing. Once anything has come back it is an ordinary fault.
                // A drawing cannot wait: it would come back as a chat message.
                back = c.nothingYet && draw == 0
            }
            fault = e
        } finally {
            withContext(NonCancellable) {
                if (back) s.db.withTransaction {
                    mine.forEach { dao.deleteMessage(it) }
                    s.db.queue().insert(from ?: QueuedMessage(conversationId = id, content = t, photos = paths.joinToString("\n"), ref = tag, typedAt = System.currentTimeMillis()))
                } else c.store(fault = fault)
                live.value = null
                touch(dao, id)
            }
        }
    }

    // ----- the offline queue -----

    val offline: Boolean get() = GatewayLink.down(prefs.value, ModelJob.Chat)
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

    private fun enqueue(s: Here, name: String, t: String, typed: String, attach: List<Attachment>, mode: String, tag: String?): Boolean {
        if (queue.value.size >= SendQueue.MAX) { notice.tryEmit(SendQueue.FULL); return false }
        viewModelScope.launch(Dispatchers.IO) {
            enqueueing.withLock {
                val paths = savePhotos(typed, attach, mode, s.dir) ?: return@withLock
                val id = ensureConversation(s.dao, name)
                s.db.queue().insert(QueuedMessage(conversationId = id, content = t, photos = paths.joinToString("\n"), ref = tag, typedAt = System.currentTimeMillis()))
                touch(s.dao, id)
            }
        }
        return true
    }

    /** Sends what waits in the open chat, one at a time. Run it only while the chat is on screen: a turn may need an approval. */
    suspend fun runQueue() {
        while (true) {
            val next = combine(GatewayLink.chat(), queue, convId, live, editing) { l, all, id, now, held ->
                if (l.link != Link.Ok || now != null) null else SendQueue.next(all.filter { it.conversationId == id }, held, System.currentTimeMillis())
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
            val old = splitDocs(q.content).first; val files = q.content.removePrefix(old)
            if (typed.isNotBlank() || files.isNotEmpty() || q.photos.isNotBlank()) s.db.queue().edit(q.id, Quote.join(Quote.split(old).first, typed.trim()) + files)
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

    private fun maker() = ImageMaker(prefs.value, note = { n -> live.update { it?.copy(working = "Drawing", note = n) } })
    private fun now(working: String, note: String = live.value?.note.orEmpty()) { live.value = LiveTurn(working = working, note = note) }

    /** Works out what [a] refers to, then draws it. */
    private suspend fun picture(s: Here, id: String, a: ImageAsk) = draw(s, id, maker().plan(a, prefs.value.chatModel) { now(it) })

    private suspend fun draw(s: Here, id: String, r: Redraw) {
        now((if (r.source != null) "Editing" else "Drawing") + if (r.n > 1) " ${r.n} images" else "", ImageChange.note(r.made).orEmpty())
        if (r.n <= 1) {
            val d = maker().one(r, prefs.value.chatModel)
            val f = s.dir.resolve("img_${System.currentTimeMillis()}.png"); f.writeBytes(d.bytes)
            s.dao.insert(Message(conversationId = id, role = "assistant", content = d.prompt, createdAt = System.currentTimeMillis(), kind = "image", mediaPath = f.absolutePath, model = d.model, made = ImageChange.encode(d.made))); return
        }
        val start = maker().seeds(r).map { Tile(seed = it) }
        val row = Message(conversationId = id, role = "assistant", content = r.prompt, createdAt = System.currentTimeMillis(), kind = "image", model = r.model, tiles = Tiles.encode(start), made = ImageChange.encode(r.made))
            .let { it.copy(id = s.dao.insert(it)) }
        val end = fill(s, row, start, start.indices.toList(), r.source)
        val why = Tiles.failure(end) ?: return
        s.dao.deleteMessage(row.id)
        // Every edit was turned down, so the server has none after all.
        if (r.source != null && (why == NoEdits.CANNOT || why == NoEdits.GONE)) draw(s, id, maker().without(r, prefs.value.chatModel)) else throw RhException(why)
    }

    /** Makes the takes at [which], each as its own request, and stores every one as it ends. */
    private suspend fun fill(s: Here, m: Message, from: List<Tile>, which: List<Int>, source: Source?): List<Tile> {
        val lock = Mutex()
        var tiles = from.mapIndexed { i, t -> if (i in which) Tile(seed = t.seed) else t }
        suspend fun save(f: (List<Tile>) -> List<Tile>) = lock.withLock { tiles = f(tiles); s.dao.setTiles(m.id, Tiles.encode(tiles)) }
        // After Images moved, the new server may not list the model that drew the others.
        val now = use(ModelJob.Images); val listed = Catalog.lists.value[now.server.id]?.models.orEmpty()
        val old = m.model?.substringAfterLast(", ")
        val model = old?.takeIf { o -> listed.isEmpty() || listed.any { it.id == o } } ?: now.model
        if (old != null && model != old) s.dao.update(m.copy(model = "${m.model}, $model"))
        val r = Redraw(m.content, model, from.size, ImageChange.decode(m.made) ?: Made(), source)
        drawing.update { it + m.id }
        try {
            save { it }
            coroutineScope {
                which.forEach { i ->
                    launch {
                        val made = try {
                            val f = s.dir.resolve("img_${System.nanoTime()}_$i.png")
                            f.writeBytes(maker().bytes(r, from[i].seed))
                            Tile(Tile.READY, f.absolutePath, seed = from[i].seed)
                        } catch (e: CancellationException) { throw e
                        } catch (e: Exception) { Tile(Tile.FAILED, why = (e.message ?: "Could not draw that.").take(120), seed = from[i].seed) }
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
        if (needsGateway(ModelJob.Images)) return
        val s = here()
        job = viewModelScope.launch(Dispatchers.Default) {
            live.value = LiveTurn(working = "Drawing image ${i + 1}")
            try {
                val all = s.dao.messagesOnce(m.conversationId)
                val now = all.firstOrNull { it.id == m.id } ?: return@launch
                fill(s, now, Tiles.settle(Tiles.decode(now.tiles)), listOf(i), editSource(all, ImageChange.decode(now.made)))
            } catch (e: RhException) { notice.tryEmit(e.message ?: "Could not draw that.")
            } finally { live.value = null }
        }
    }

    /** Draws the image of [m] again as a new message at the end. Nothing before it is touched, also when it fails. */
    fun drawAgain(m: Message) {
        if (busy) { notice.tryEmit("Wait for this reply to end, then try again."); return }
        if (needsGateway(ModelJob.Images)) return
        val now = Jobs.use(prefs.value, ModelJob.Images) ?: return
        val r = Tiles.again(m.copy(model = m.model?.substringAfterLast(", ")), Catalog.lists.value[now.server.id]?.models.orEmpty(), now.model) ?: return
        redraw(m.conversationId, null) { s, id ->
            val from = editSource(s.dao.messagesOnce(id), r.made)
            draw(s, id, if (r.made.how == Made.EDITED && from == null) r.copy(made = r.made.copy(how = Made.REDRAWN)) else r.copy(source = from))
        }
    }

    /** The picture an edited image is edited from, null for one drawn from words. */
    private fun editSource(all: List<Message>, made: Made?): Source? = if (made?.how == Made.EDITED) ImageChange.source(all, made) else null

    /** For a change that may not have been one: draws the words of [m] on their own. */
    fun newPicture(m: Message) {
        if (busy) { notice.tryEmit("Wait for this reply to end, then try again."); return }
        val words = ImageChange.decode(m.made)?.words?.ifBlank { null } ?: return
        if (needsGateway(ModelJob.Images)) return
        redraw(m.conversationId, null) { s, id -> draw(s, id, Redraw(words, use(ModelJob.Images).model, Tiles.decode(m.tiles).size.coerceAtLeast(1))) }
    }

    /** [card]: the error card this replaces, if it answers one. A new failure takes its place. */
    private fun redraw(id: String, card: Message?, make: suspend (Here, String) -> Unit) {
        val s = here()
        job = viewModelScope.launch(Dispatchers.Default) {
            now("Drawing")
            try { make(s, id); card?.let { s.dao.deleteMessage(it.id) } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val why = e.message ?: "Could not draw that."
                if (card == null) notice.tryEmit("Could not draw it again. " + why.take(120))
                else { s.dao.deleteMessage(card.id); s.dao.insert(card.copy(id = 0, content = why, createdAt = System.currentTimeMillis())) }
            } finally { withContext(NonCancellable) { live.value = null; touch(s.dao, id) } }
        }
    }

    /** Puts the prompt of an image back in the composer, in Image mode. Nothing is sent. */
    fun editPrompt(m: Message) {
        // A whole prompt is a new picture, so nothing is marked for a change.
        tapped.value = null; away.value = ImageChange.latest(messages.value)?.path
        draft.value = m.content; mode.value = "Image"; ComposerFocus.wanted.value = true
    }

    // ----- the image a message would change -----

    /** The path of the picture the user picked with Change, and of the newest one when the user took it away. */
    private val tapped = mutableStateOf<String?>(null)
    private val away = mutableStateOf<String?>(null)

    /** The picture the chip above the text box shows. Sending in Image mode uses the same one. */
    fun changing(all: List<Message>): Source? = ImageChange.chip(all, tapped.value, away.value)
    fun change(path: String) { tapped.value = path; mode.value = "Image"; ComposerFocus.wanted.value = true }
    fun dropChange() { tapped.value = null; away.value = ImageChange.latest(messages.value)?.path }

    /** Whether the server can change a photo. Asked without sending one. */
    suspend fun editsPhotos(): Boolean = withContext(Dispatchers.Default) { try { maker().editor(null) != null } catch (_: RhException) { false } }

    // ----- another answer -----

    /** Answers the turn of [o] again with the stronger model and adds that answer at the end. The chat's session and summary are not touched. */
    fun thinkHarder(o: Ladder.Offer) { if (!busy && !needsGateway()) again(o.answer, o.to, null, AnswerTag.think(o.to), "Thinking with ${o.to}") }

    /** The same with a model that the person picked, on any of their servers. */
    fun askAnother(o: AskAnother.Offer, c: AskAnother.Choice) {
        if (busy) return
        if (GatewayLink.of(c.server) == Link.Down) { notice.tryEmit(SendQueue.needs(c.on)); return }
        if (temp == null) prefs.update { it.copy(lastAsked = c.pick) }
        again(o.answer, c.model, c.server, AnswerTag.also(c.model, c.server), "Asking ${c.model}")
    }

    private fun again(answer: Message, to: String, server: String?, tag: String, working: String) {
        val s = here(); val id = answer.conversationId; val first = answer.kind != "error"
        job = viewModelScope.launch(Dispatchers.Default) {
            val all = s.dao.messagesOnce(id)
            val u = all.subList(0, all.indexOfFirst { it.id == answer.id }.coerceAtLeast(0)).indexOfLast { it.role == "user" }
            if (u < 0) return@launch
            if ((s.dao.conversation(id)?.summaryUpTo ?: 0) >= all[u].id) { notice.tryEmit("That message is already summarized. Ask it again."); return@launch }
            val c = Collect(s, id)
            live.value = LiveTurn(working = working)
            // No list says how long a start takes, so this only says what may be going on.
            val slow = launch { delay(SLOW_MS); live.update { l -> if (l?.onlyWorking == true) l.copy(working = "Waiting for $to. It may still be starting.") else l } }
            try {
                s.agent.run(id, all.subList(0, u + 1), null, useTools = true, model = to, action = Action.Harder, server = server) { c.on(it) }
                if (c.nothingYet) notice.tryEmit(AskAnother.failed(to, null, first))
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                if (e is Unreachable) GatewayLink.down(e)
                notice.tryEmit(if (c.nothingYet) AskAnother.failed(to, e.message, first) else "That answer was cut off." + if (first) " Your first answer stands." else "")
            } finally {
                slow.cancel()
                withContext(NonCancellable) { c.store(added = tag); live.value = null; touch(s.dao, id) }
            }
        }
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
        if (busy) return
        val dao = dao
        viewModelScope.launch {
            val msgs = dao.messagesOnce(id)
            val at = msgs.indexOfFirst { it.id == m.id }
            if (at < 0) return@launch
            val u = msgs.subList(0, at + 1).indexOfLast { it.role == "user" }
            if (u < 0) return@launch
            val drawn = Tiles.countOf(msgs[u].mediaPath)
            // It drops the old answer first, so it must not start without a server to give the new one.
            if (needsGateway(if (drawn != null) ModelJob.Images else ModelJob.Chat)) return@launch
            // A drawing that failed is asked for again in place of its card. Pictures above it stay.
            ImageChange.asked(msgs, u)?.let { a -> redraw(id, m.takeIf { it.kind == "error" }) { s, c -> picture(s, c, a) }; return@launch }
            var first = u
            while (first > 0 && msgs[first - 1].let { it.role == "user" && it.kind == "image" && it.content.isEmpty() }) first--
            val atts = msgs.subList(first, u + 1).mapNotNull { x -> x.mediaPath?.takeIf { x.kind == "image" }?.let { Attachment.Image(Uri.fromFile(File(it)), "image") } }
            // The old answer is dropped below, so a message that cannot be sent again must be left as it is.
            if (atts.any { it.uri.path?.let(::File)?.exists() != true }) { notice.tryEmit("A photo of that message is no longer on this phone, so it cannot be asked again."); return@launch }
            val text = msgs[u].content
            val mode = when (Modes.of(msgs[u].mediaPath)) { Modes.SEARCH -> "Search"; Modes.PHONE -> "Phone"; else -> "Text" }
            msgs.drop(first).forEach { if (it.kind == ResearchJob.KIND) ResearchWorker.cancel(ctx, it.id); dao.deleteMessage(it.id) }
            send(text, atts, mode, ref = msgs[u].mediaPath?.takeIf { it.startsWith("ui:") })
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

    /** Research runs in saved chats only. Its writes go there whichever chat is open by the time an answer comes. */
    private val research get() = saved.dao()

    /**
     * Research starts with a check, not a search: the question may need clarifying, then a plan is drafted and shown.
     * Nothing is searched or fetched until the user taps Start on the plan.
     */
    fun planResearch(question: String) {
        val q = question.trim().take(500)
        if (q.isEmpty() || temp != null) return
        viewModelScope.launch(Dispatchers.IO) {
            val id = ensureConversation(research, q)
            val now = System.currentTimeMillis()
            research.insert(Message(conversationId = id, role = "user", content = q, createdAt = now))
            val m = Message(conversationId = id, role = "system", content = ResearchJob.encode(ResearchRun(question = q, status = ResearchRun.PREP, stage = "Checking the question", startedAt = now)), createdAt = now, kind = ResearchJob.KIND)
            touch(research, id)
            prepare(m.copy(id = research.insert(m)), askFirst = true)
        }
    }

    /** One short call to see if the question is clear; then the plan. A failed call goes straight to a plan from the question. */
    private suspend fun prepare(m: Message, askFirst: Boolean) {
        val j = ResearchJob.decode(m.content) ?: return
        val s = prefs.value; val model = s.chatModel
        suspend fun save(n: ResearchRun) = research.update(m.copy(content = ResearchJob.encode(n)))
        try {
            if (askFirst) {
                val qs = runCatching { ResearchPrep.clarify(s, j.question, model) }.getOrDefault(emptyList())
                if (qs.isNotEmpty()) { save(j.copy(status = ResearchRun.CLARIFY, stage = "", questions = qs)); return }
            }
            save(j.copy(status = ResearchRun.PREP, stage = "Drafting the plan", startedAt = System.currentTimeMillis()))
            val d = ResearchPrep.draft(s, ResearchJob.asked(j), model)
            save(j.copy(status = ResearchRun.PLAN, stage = "", subs = d.subs, sources = d.sources, expected = d.expected, paidBy = Prefs.get(ctx).value.searchKind.takeIf { it.billed }?.label.orEmpty()))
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
        viewModelScope.launch(Dispatchers.IO) { research.update(m.copy(content = ResearchJob.encode(j.copy(subs = clean)))) }
    }

    /** Start is the approval. It works only from an approved plan, or reruns a stopped or failed one. */
    fun startResearch(m: Message) {
        val j = ResearchJob.decode(m.content) ?: return
        if (temp != null) return
        if (j.active || j.status == ResearchRun.PREP || j.status == ResearchRun.CLARIFY) return
        viewModelScope.launch(Dispatchers.IO) {
            if (j.subs.isEmpty()) { prepare(m.copy(content = ResearchJob.encode(j.copy(status = ResearchRun.PREP, startedAt = System.currentTimeMillis()))), askFirst = false); return@launch }
            research.update(m.copy(content = ResearchJob.encode(j.copy(status = ResearchRun.QUEUED, stage = "Waiting to start", startedAt = System.currentTimeMillis(), endedAt = 0, reason = ""))))
            ResearchWorker.enqueue(ctx, m.conversationId, m.id, prefs.value.chatModel)
        }
    }

    /** From the plan card this removes it. While running it stops the job. */
    fun cancelResearch(m: Message) {
        val j = ResearchJob.decode(m.content) ?: return
        viewModelScope.launch(Dispatchers.IO) {
            if (j.status == ResearchRun.PLAN || j.status == ResearchRun.CLARIFY || j.status == ResearchRun.PREP) { research.deleteMessage(m.id); return@launch }
            ResearchWorker.cancel(ctx, m.id)
            if (j.active) research.update(m.copy(content = ResearchJob.encode(j.copy(status = ResearchRun.STOPPED, stage = "", endedAt = System.currentTimeMillis()))))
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
            val s = prefs.value; val model = use(ModelJob.Tts).model
            val made = ReadAloud.clip(m.content, s.ttsVoice, { IcuNumbers.of(ctx, it) }) { Voices.speech(prefs, it, model) }
            val (pcm, rate) = made.sound
            // A temporary chat's clips live in its own folder, which is deleted with it, and are not part of the shared audio cache.
            val clip = clips?.file("clip", "wav")?.also { it.writeBytes(AudioStore.wav(pcm, rate)) } ?: AudioStore.write(ctx, pcm, rate)
            dao.update(m.copy(mediaPath = clip.path))
            if (clips == null) AudioStore.trim(ctx)
            if (!made.whole) notice.tryEmit("The server could not read a part of this text. The clip is shorter.")
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            // A temporary chat that closed meanwhile has no thread left to say it in.
            if (clips?.closed == true) return
            if (e is Unreachable) GatewayLink.down(e)
            dao.update(m.copy(mediaPath = AudioStore.FAILED)); notice.tryEmit(ReadAloud.why(e, prefs.value.ttsVoice))
        } finally { making.update { it - m.id } }
    }

    fun deleteMessage(m: Message) { val s = here(); viewModelScope.launch { if (s.temp) s.dao.deleteMessage(m.id) else ChatFiles.deleteMessage(ctx, s.db, m) } }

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
                val text = Rh(prefs.value, ModelJob.Stt).transcribe(wav, use(ModelJob.Stt).model)
                if (text.isBlank()) notice.tryEmit("Nothing heard.") else transcript.emit(text)
            } catch (e: Exception) { if (e is Unreachable) GatewayLink.down(e); notice.tryEmit(e.message ?: "Could not use the microphone.") }
            finally { recording.value = false; transcribing.value = false }
        }
    }
    fun stopDictation() { stopRec?.complete(Unit) }

    @Volatile private var reading: Job? = null

    fun speak(m: Message) {
        // The job and not only the player: the speech may still be on its way, and would play later.
        val again = speakingId.value == m.id
        reading?.cancel(); reading = null; speaker.stop(); speakingId.value = null
        if (again) return
        speakingId.value = m.id
        reading = viewModelScope.launch {
            try {
                val s = prefs.value; val now = use(ModelJob.Tts)
                ReadAloud.read(m.content, s.ttsVoice, { Voices.speech(prefs, it, now.model) }, { IcuNumbers.of(ctx, it) }) { (pcm, rate) -> speaker.play(pcm, rate, prefs.value.ttsSpeed) }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { if (e is Unreachable) GatewayLink.down(e); notice.tryEmit(ReadAloud.why(e, prefs.value.ttsVoice)) }
            // Not when the same message was started again meanwhile.
            finally { if (reading == null || reading === coroutineContext[Job]) speakingId.value = null }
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
/** How long another model may be silent before the app says that it may be starting. */
private const val SLOW_MS = 8_000L

enum class LivePhase { Idle, Listening, Thinking, Speaking, Error }

internal fun micOf(p: LivePhase, muted: Boolean): Mic = when {
    p == LivePhase.Error -> Mic.Failed
    // The answer goes on while muted, and the microphone stays off after it.
    muted -> Mic.Muted
    p == LivePhase.Listening -> Mic.Listening
    p == LivePhase.Idle -> Mic.Off
    else -> Mic.Answering
}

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
    /** The sentence the voice is at, or was at last in this turn. Empty before the first one and when the voice fails. */
    val saying = MutableStateFlow("")
    val steps = MutableStateFlow<List<ToolStep>>(emptyList())
    val gate = MutableStateFlow<GateReq?>(null)
    val error = MutableStateFlow("")
    val seconds = MutableStateFlow(0)
    /** The recorder is open only while listening, so every other phase is off. */
    val mic: Flow<Mic> = combine(phase, muted) { p, m -> micOf(p, m) }
    val level: Flow<Float> get() = combine(recorder.level, speaker.level) { a, b -> maxOf(a, b) }
    private var loop: Job? = null
    private var clock: Job? = null
    private var convId: String? = null
    val look = LookSession(viewModelScope)

    fun start() {
        if (loop?.isActive == true) return
        look.reset(); clock?.cancel()
        error.value = ""; heard.value = ""; said.value = ""; saying.value = ""; seconds.value = 0
        clock = viewModelScope.launch { while (true) { delay(1000); seconds.value += 1 } }
        loop = viewModelScope.launch(Dispatchers.Default) { runLoop() }
    }

    /** The next session is a new chat. */
    fun end() { loop?.cancel(); clock?.cancel(); look.cameraOff(); speaker.stop(); phase.value = LivePhase.Idle; gate.value?.decide?.complete(false); gate.value = null; convId = null; savedTurns = 0 }
    fun toggleMute() { muted.value = !muted.value }
    fun resolve(allow: Boolean, always: Boolean = false) {
        val g = gate.value
        if (g != null && allow && always) rememberApproval(prefs, g)
        g?.decide?.complete(allow); gate.value = null
    }
    /** Turns written to the thread, so the screen can confirm a saved transcript once on end. */
    @Volatile var savedTurns = 0
    /** The model wrote its thinking as an answer once, so the voice waits for the whole answer from then on. */
    private var thinksAloud = false

    private suspend fun runLoop() {
        val rh = Rh(prefs.value, ModelJob.Stt)
        try {
            while (currentCoroutineContext().isActive) {
                if (muted.value) { phase.value = LivePhase.Idle; muted.first { !it } }
                phase.value = LivePhase.Listening
                val wav = try { recorder.record(vad = true, muted = { muted.value }) } catch (e: CancellationException) { throw e } catch (e: Exception) { error.value = e.message ?: "The microphone is not available."; phase.value = LivePhase.Error; clock?.cancel(); return }
                if (wav == null) continue
                phase.value = LivePhase.Thinking
                // Taken at the end of speech, before transcription, so the frame matches what was said.
                val frame = look.takeForTurn()
                val text = try { rh.transcribe(wav, Jobs.use(prefs.value, ModelJob.Stt)?.model.orEmpty()) } catch (e: CancellationException) { throw e } catch (e: Exception) { look.finishSend(false); error.value = e.message ?: "Could not transcribe."; delay(1500); error.value = ""; continue }
                if (text.isBlank()) { look.finishSend(false); continue }
                heard.value = text; said.value = ""; saying.value = ""; error.value = ""; steps.value = emptyList()
                turn(text, frame)
            }
        } finally { if (phase.value != LivePhase.Error) phase.value = LivePhase.Idle }
    }

    private suspend fun turn(text: String, frame: ByteArray?) = coroutineScope {
        val now = System.currentTimeMillis()
        val id = convId ?: UUID.randomUUID().toString().also { convId = it; dao.upsert(Conversation(it, chatTitle(text), now, now)) }
        // The frame itself is never stored: the thread keeps a text marker and the frame stays in memory for this request.
        dao.insert(Message(conversationId = id, role = "user", content = Look.stored(text, frame != null), createdAt = now))
        savedTurns++
        val history = dao.messagesOnce(id)
        val lastUser = frame?.let { userImageMessage(text, Base64.encodeToString(it, Base64.NO_WRAP)) }
        var sentFrame = false
        var fault: Throwable? = null
        var cut: String? = null
        val full = StringBuilder()
        val voice = LiveVoice(this, { Speakable.Stream(text) { IcuNumbers.of(ctx, it) } }, SpeechMaker(prefs.value.ttsVoice) { Voices.speech(prefs, it, Jobs.use(prefs.value, ModelJob.Tts)?.model.orEmpty()) },
            play = { words, sound -> phase.value = LivePhase.Speaking; saying.value = words; speaker.play(sound.first, sound.second, prefs.value.ttsSpeed) },
            failed = { if (fault == null) error.value = ReadAloud.why(it, prefs.value.ttsVoice) })
        voice.patient = thinksAloud
        try {
            agent.run(id, history, lastUser, useTools = true, action = app.caboose.agent.Action.Live) { ev ->
                if (!sentFrame) { sentFrame = true; look.finishSend(frame != null) }
                when (ev) {
                    is AgentEvent.Text -> { full.append(ev.delta); said.value = full.toString(); voice.add(ev.delta) }
                    is AgentEvent.Unsay -> {
                        ev.from(full); said.value = full.toString(); thinksAloud = true; voice.patient = true
                        voice.unsay(); saying.value = ""; phase.value = LivePhase.Thinking
                    }
                    is AgentEvent.Steps -> { steps.value = ev.steps; gate.update { g -> g?.takeUnless { it.decide.isCompleted } } }
                    is AgentEvent.Gate -> gate.value = GateReq(ev.step, ev.summary, ev.decide, ev.tool)
                    is AgentEvent.Image, is AgentEvent.Remembered -> MadeRows.row(ev, id, System.currentTimeMillis())?.let { dao.insert(it) }
                    is AgentEvent.Card -> {}
                    is AgentEvent.Finished -> cut = ev.cut
                }
            }
            voice.last()
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) { fault = e; error.value = e.message ?: "The turn failed." }
        finally {
            look.finishSend(false)
            // Before the speech ends, and whatever ends the turn: an answer that was cut short by End is kept.
            withContext(NonCancellable) {
                if (full.isNotBlank()) dao.insert(Message(conversationId = id, role = "assistant", content = full.toString().trim(), createdAt = System.currentTimeMillis(),
                    toolJson = steps.value.takeIf { it.isNotEmpty() }?.let { Json.encodeToString(it) }))
                (fault?.let { Fault.row(id, it, partial = full.isNotBlank()) } ?: cut?.let { Fault.row(id, it, partial = full.isNotBlank()) })?.let { dao.insert(it) }
            }
            if (!voice.end()) saying.value = ""
        }
        if (fault != null) { delay(2000); error.value = "" }
    }

    override fun onCleared() { end(); super.onCleared() }
}
