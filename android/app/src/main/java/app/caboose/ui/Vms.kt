package app.caboose.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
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
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

data class GateReq(val step: ToolStep, val summary: String, val decide: CompletableDeferred<Boolean>, val tool: String = "")
data class LiveTurn(val text: String = "", val steps: List<ToolStep> = emptyList(), val gate: GateReq? = null, val working: String = "")

enum class Link { Unknown, Checking, Ok, Down, Refused }

/** Debug builds only: pretend the server has no model of these kinds, to see the UI adapt. */
object DebugDrop { var modalities: Set<String> = emptySet() }

/** Shared: connection to the gateway and its model list. */
class AppVm(app: Application) : AndroidViewModel(app) {
    val prefs = Prefs.get(app)
    val settings = prefs.flow
    val models = MutableStateFlow<List<RhModel>>(emptyList())
    val link = MutableStateFlow(Link.Unknown)
    val caps: StateFlow<Caps> = combine(models, prefs.flow) { m: List<RhModel>, st: Settings -> Caps.of(m, st) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, Caps())
    val linkNote = MutableStateFlow("")

    init { refresh() }

    fun refresh() {
        val s = prefs.value
        if (s.url.isBlank() || s.key.isBlank()) { link.value = Link.Unknown; return }
        link.value = Link.Checking
        viewModelScope.launch {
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
                link.value = Link.Ok; linkNote.value = "${models.value.size} models"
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
        val dao = dao
        viewModelScope.launch(Dispatchers.IO) { dao.conversation(id)?.let { c -> if (c.model != model) dao.upsert(c.copy(model = model, epoch = c.epoch + 1)) } }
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
        // The store is switched before the id, so the message flows never look a saved id up in the temporary database.
        if (convId.value != id || temp != null) { cancel(); endTemporary(); convId.value = id; live.value = null }
    }
    fun newChat() = open(null)

    /** A chat that saves and syncs nothing. Whatever chat was open is closed first. */
    fun newTemporaryChat() {
        cancel(); endTemporary()
        val t = TempChat.start(ctx)
        temp = t; tempAgent = Agent(ctx, t.db, temporary = true, tempDir = t.files.dir); temporary.value = true
        convId.value = null; live.value = null
    }

    /** Drops the temporary chat: waits for its turn to stop so nothing writes to a closed database, then deletes it. */
    private fun endTemporary() {
        val t = temp ?: return
        val j = job
        temp = null; tempAgent = null; temporary.value = false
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

    /** [ref] tags a typed message with the card it answers (`ui:`); Search and Phone tag themselves with `mode:`. */
    fun send(text: String, attach: List<Attachment>, mode: String, ref: String? = null) {
        val typed = text.trim()
        if (typed.isEmpty() && attach.isEmpty()) return
        if (busy) return
        val docs = attach.filterIsInstance<Attachment.Doc>()
        val t = withDocs(typed, docs)
        // This turn belongs to the chat that was open when it started, even if the user opens another meanwhile.
        val dao = dao; val agent = agent; val dir = filesDir(); val isTemp = temp != null
        job = viewModelScope.launch(Dispatchers.Default) {
            val partial = StringBuilder()
            var steps: List<ToolStep> = emptyList()
            var served: String? = null
            val remembered = mutableListOf<String>()
            val cards = mutableListOf<AgentEvent.Card>()
            val tag = ref ?: when (mode) { "Search" -> Modes.ref(Modes.SEARCH); "Phone" -> Modes.ref(Modes.PHONE); else -> null }
            val id = ensureConversation(dao, typed.ifBlank { docs.firstOrNull()?.name ?: "Photo" })
            try {
                val imgs = attach.filterIsInstance<Attachment.Image>().mapNotNull { a -> jpeg(a.uri) }
                val paths = imgs.map { img ->
                    val f = dir.resolve("up_${System.nanoTime()}.jpg"); f.writeBytes(img); f.absolutePath
                }
                val now = System.currentTimeMillis()
                // One message per image; the last one carries the words.
                paths.dropLast(1).forEach { dao.insert(Message(conversationId = id, role = "user", content = "", createdAt = now, kind = "image", mediaPath = it)) }
                dao.insert(Message(conversationId = id, role = "user", content = t, createdAt = now, kind = if (paths.isNotEmpty()) "image" else "text", mediaPath = paths.lastOrNull() ?: tag))
                touch(dao, id)
                live.value = LiveTurn(working = if (mode == "Image") "Drawing" else "Thinking")
                if (mode == "Image") {
                    val bytes = Rh(prefs.value).image(prefs.value.imageModel, t)
                    val f = dir.resolve("img_${System.currentTimeMillis()}.png"); f.writeBytes(bytes)
                    dao.insert(Message(conversationId = id, role = "assistant", content = t, createdAt = System.currentTimeMillis(), kind = "image", mediaPath = f.absolutePath, model = prefs.value.imageModel))
                    return@launch
                }
                val history = dao.messagesOnce(id)
                val lastUser = imgs.lastOrNull()?.let { userImageMessage(t, Base64.encodeToString(it, Base64.NO_WRAP)) }
                agent.run(id, history, lastUser, useTools = true) { ev ->
                    when (ev) {
                        is AgentEvent.Text -> { partial.append(ev.delta); live.update { (it ?: LiveTurn()).copy(text = partial.toString(), working = "") } }
                        is AgentEvent.Steps -> { steps = ev.steps; live.update { (it ?: LiveTurn()).copy(steps = ev.steps) } }
                        is AgentEvent.Gate -> live.update { (it ?: LiveTurn()).copy(gate = GateReq(ev.step, ev.summary, ev.decide, ev.tool)) }
                        is AgentEvent.Image -> dao.insert(Message(conversationId = id, role = "assistant", content = ev.prompt, createdAt = System.currentTimeMillis(), kind = "image", mediaPath = ev.path, model = prefs.value.imageModel))
                        is AgentEvent.Remembered -> remembered += ev.text
                        is AgentEvent.Card -> cards += ev
                        is AgentEvent.Finished -> served = ev.model
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                dao.insert(Message(conversationId = id, role = "assistant", content = e.message ?: "Something went wrong.", createdAt = System.currentTimeMillis(), kind = "error"))
            } finally {
                withContext(NonCancellable) {
                    val text = partial.toString().trim()
                    // The ui.show call is shown as its card, not as a tool step.
                    steps = steps.filter { it.name != UiShow.LABEL }
                    if (text.isNotEmpty() || steps.isNotEmpty()) {
                        val m = Message(conversationId = id, role = "assistant", content = text, createdAt = System.currentTimeMillis(),
                            toolJson = if (steps.isNotEmpty()) Json.encodeToString(steps) else null, model = served)
                        val mid = dao.insert(m)
                        if (prefs.value.speakReplies && text.isNotEmpty() && (!isTemp || temp != null)) speak(m.copy(id = mid))
                    }
                    // Role system keeps a card out of every replay and summary: the reply text already carries the answer.
                    cards.forEach { dao.insert(Message(conversationId = id, role = "system", content = it.stored ?: UiShow.textCard(it.fallback.orEmpty()), createdAt = System.currentTimeMillis(), kind = "ui")) }
                    remembered.forEach { dao.insert(Message(conversationId = id, role = "system", content = it, createdAt = System.currentTimeMillis(), kind = "memory")) }
                    live.value = null
                    touch(dao, id)
                }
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
            var first = u
            while (first > 0 && msgs[first - 1].let { it.role == "user" && it.kind == "image" && it.content.isEmpty() }) first--
            val atts = msgs.subList(first, u + 1).mapNotNull { x -> x.mediaPath?.takeIf { x.kind == "image" }?.let { Attachment.Image(Uri.fromFile(File(it)), "image") } }
            val text = msgs[u].content
            // An image drawn in Image mode carries the same words as its prompt.
            val mode = if (m.role == "assistant" && m.kind == "image" && m.content == text) "Image" else when (Modes.of(msgs[u].mediaPath)) { Modes.SEARCH -> "Search"; Modes.PHONE -> "Phone"; else -> "Text" }
            msgs.drop(first).forEach { dao.deleteMessage(it.id) }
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
        if (messages.value.any { UiShow.picksOf(it.mediaPath)?.first == m.id }) return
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
