package app.caboose.ui

import app.caboose.cards.CardsAside
import app.caboose.cards.FactCard
import app.caboose.folders.FolderPapers

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.util.Base64
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import app.caboose.BuildConfig
import app.caboose.agent.Caps
import app.caboose.vision.Look
import app.caboose.vision.LookSession
import app.caboose.vision.Photo
import app.caboose.agent.*
import app.caboose.agent.TempChat.readsFrom
import app.caboose.calendar.CalendarAdd
import app.caboose.calendar.EventResults
import app.caboose.calendar.UndoChain
import app.caboose.audio.AudioStore
import app.caboose.audio.Listen
import app.caboose.audio.IcuNumbers
import app.caboose.audio.ReadAloud
import app.caboose.audio.Speakable
import app.caboose.audio.Recorder
import app.caboose.audio.Speaker
import app.caboose.documents.*
import app.caboose.computer.PictureServer
import app.caboose.computer.ComputerWebsites
import app.caboose.computer.JobNote
import app.caboose.computer.JobNotes
import app.caboose.computer.JobRun
import app.caboose.data.*
import app.caboose.folders.FolderOffers
import app.caboose.folders.FolderTool
import app.caboose.folders.PeopleCard
import app.caboose.folders.PeopleDesk
import app.caboose.folders.PrivatePapers
import app.caboose.skills.SkillFull
import app.caboose.skills.SkillOpen
import app.caboose.skills.SkillStart
import app.caboose.skills.SkillsBridge
import app.caboose.speech.LanguageSoFar
import app.caboose.speech.PhoneEar
import app.caboose.speech.PhoneVoice
import app.caboose.speech.SystemEar
import app.caboose.speech.Who
import app.caboose.speech.WhoHears
import app.caboose.speech.WhoSpeaks
import app.caboose.surfaces.Approvals
import app.caboose.surfaces.LiveBus
import app.caboose.surfaces.LiveCmd
import app.caboose.surfaces.Mic
import app.caboose.surfaces.SkillIcon
import app.caboose.automation.ScreenLane
import app.caboose.turns.Away
import app.caboose.turns.End
import app.caboose.turns.SystemStop
import app.caboose.turns.Turn
import app.caboose.turns.Turns
import app.caboose.turns.Words
import app.caboose.work.ResearchWorker
import app.caboose.net.*
import app.caboose.scan.Originals
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.File
import java.util.UUID

data class GateReq(val step: ToolStep, val summary: String, val decide: CompletableDeferred<Boolean>, val tool: String = "", val yes: String = Approvals.YES, val card: app.caboose.calendar.EventCard? = null, val saves: List<String> = emptyList(), val own: String = "", /** The work at the computer whose own card asks in the chat. */ val work: String = "", val secret: app.caboose.computer.TypedSecret? = null, val call: app.caboose.asks.GateCall? = null)
data class LiveTurn(val text: String = "", val steps: List<ToolStep> = emptyList(), val gate: GateReq? = null, val working: String = "", /** What the person should know now and not only at the end. */ val note: String = "", val kept: app.caboose.data.TurnLog? = null, /** Documents this answer writes, see [DocLive]. */ val docs: List<DocLive> = emptyList(), /** What [working] says whenever the model is waited for again. */ val waits: String = THINKING, /** The server has sent nothing for a while, see [app.caboose.net.Silence]. */ val quiet: Boolean = false, /** The text when the last step came. */ val before: String? = null) {
    /** The model has gone on to a step, so nothing more comes to the last line of [text]. */
    val ended get() = before == text
    /** One entry for each document, whatever the number of calls. One without a name came to nothing. */
    fun wrote(d: DocLive) = docs.filter { it.key != d.key && (d.doc == null || it.doc != d.doc) }.let { l -> copy(docs = if (d.name.isEmpty()) l else l + d, working = "", waits = THINKING) }
    /** A card that was answered elsewhere, by a Stop for example, goes when the step moves on. */
    fun stepped(s: List<ToolStep>) = copy(steps = s, before = text, gate = gate?.takeUnless { it.decide.isCompleted }, working = if (busy(s)) "" else if (busy(steps)) waits else working)
    /** What is said during a step is about that step, and not about the model. */
    fun said(line: String) = copy(working = line, waits = if (busy(steps)) waits else line)
    /** The line that says what is waited for. A step that runs and a question to the person say so themselves. */
    val line get() = if (gate != null || busy(steps)) "" else working
    /** Nothing to show yet but the line that says what is going on. */
    val onlyWorking get() = text.isBlank() && steps.isEmpty() && gate == null && docs.isEmpty()

    companion object {
        const val THINKING = "Thinking"
        private fun busy(s: List<ToolStep>) = s.any { it.status == "running" || it.status == "waiting" }
    }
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
    val caps: StateFlow<Caps> = combine(Catalog.lists, prefs.flow, PhoneVoice.voices, PhoneEar.state, SystemEar.availableFlow) { lists, st, voices, ear, system -> Caps.of(st, lists, voices.isNotEmpty(), ear.can, system) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, Caps.of(prefs.value))
    val watch = ServerWatch(viewModelScope, prefs)
    val forms = ServerForms()

    private val net = app.getSystemService(ConnectivityManager::class.java)
    private val netWatch = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { GatewayLink.network.value = true; watch.all(quiet = true, again = true) }
        override fun onLost(network: Network) { GatewayLink.network.value = false; watch.lost() }
    }

    /** The networks under a VPN. The VPN itself stays the default network when they go, so it never reports the loss: check instead of guessing. */
    private val underWatch = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { watch.all(quiet = true, again = true) }
        override fun onLost(network: Network) { watch.all(quiet = true, again = true) }
    }

    init {
        GatewayLink.network.value = net.activeNetwork != null
        watch.start()
        viewModelScope.launch(Dispatchers.IO) { ResearchWorker.follow(getApplication(), prefs.flow) }
        PhoneVoice.look()
        // The default network: a VPN that comes up counts as a new one, which is when a gateway behind it can be reached.
        runCatching { net.registerDefaultNetworkCallback(netWatch) }
        // A request asks for NOT_VPN unless told otherwise.
        runCatching { net.registerNetworkCallback(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), underWatch) }
    }
    override fun onCleared() { listOf(netWatch, underWatch).forEach { runCatching { net.unregisterNetworkCallback(it) } }; super.onCleared() }

    /** Checks the server chats run on. [quiet] keeps the last state on show until the answer is in, for checks the user did not ask for. */
    fun refresh(quiet: Boolean = false) { watch.check(prefs.value.of(ModelJob.Chat).id, quiet) }
    /** Waits for the one check of the chat server, joining a check that is already running. */
    suspend fun awaitChatCheck() { watch.await(prefs.value.of(ModelJob.Chat).id, quiet = true) }
    /** Checks every server with a job that does not answer now. */
    fun recheck() { watch.down(); lookForSpare() }
    /** While the own computer is away: is anybody there who could answer? */
    fun lookForSpare() = Spare.due(prefs.value, Catalog.lists.value, GatewayLink.all.value).forEach { watch.check(it, quiet = true) }
}

class ChatVm(app: Application, state: SavedStateHandle) : AndroidViewModel(app) {
    private val ctx = app
    // What is being written lives here and not in the screen, so a rotation, a fold or a move between Chat and Library keeps it.
    // It belongs to its chat, see [Drafts].
    val draft = mutableStateOf("")
    val mode = mutableStateOf("Text")
    val attached = mutableStateOf<List<Attachment>>(emptyList())
    private val drafts = Drafts(Drafts.dir(app.noBackupFilesDir)) { app.contentResolver.openInputStream(it) }
    private fun written() = Draft(draft.value, mode.value, attached.value)
    private fun show(d: Draft) { draft.value = d.text; mode.value = if (d.empty) "Text" else d.mode; attached.value = d.files }
    /** Keeps what the text box holds for the open chat. A temporary chat keeps nothing. */
    private fun stash() { if (temp == null) drafts.put(draftKey(turn.value.chat), written()) }
    /** A question of a folder that has no chat yet keeps its words apart from those of a new chat. */
    private fun draftKey(chat: String?) = chat ?: exchangeFolder.takeIf { it > 0 }?.let { "folder-$it" + if (exchangePrivate > 0) "-private-$exchangePrivate" else "" }
    /** The folder whose page asks through this model, 0 for the usual chat. See docs/design/folder-work.md. */
    var exchangeFolder = 0L; private set
    private var exchangeCard = ""
    /** The person whose private notes the question is asked from, 0 for none, see [app.caboose.folders.PrivateNotes]. */
    var exchangePrivate = 0L; private set
    /** When the sheet of the question was opened, for [app.caboose.folders.Exchanges.startsNew]. */
    private var sheetOpened = 0L
    /** The clock of the sheet's quiet, which a test sets. */
    internal var clock: () -> Long = System::currentTimeMillis
    /** The question that 30 minutes of quiet ended in this sheet, shown folded above the new one. */
    val folded = MutableStateFlow<String?>(null)

    /** Opens the sheet of a question of [f]: [chat] to go on with one, null for a new one. Nothing is sent. */
    fun openExchange(f: app.caboose.folders.Folder, chat: String?, /** The person of Your people whose page it is asked from, 0 for none. */ person: Long = 0, /** It is asked from the private notes about them. */ private: Boolean = false) {
        exchangeFolder = f.id; exchangePrivate = if (private) person else 0; exchangeCard = if (private) FolderTool.secretCard(f, person) else FolderTool.card(f, person = person); sheetOpened = clock(); folded.value = null
        if (chat == null) { open(null); pickAbout(exchangeCard); show(drafts.of(draftKey(null))) } else open(chat)
    }

    /** The question in the sheet has ended: Close, the page was left, or quiet. An answer being written goes on. */
    fun closeExchange() {
        val id = convId.value ?: return
        if (exchangeFolder == 0L || temp != null) return
        val at = clock()
        ContextEngine.scope.launch { saved.dao().close(id, at) }
    }
    /** The skill the next chat starts with, picked by its icon on the home screen. It goes with the new chat it was picked for. */
    val skill = MutableStateFlow<SkillFull?>(null)
    private val keep = state
    /** The folder that the open chat is about, see [app.caboose.folders.FolderChats]. Blank for none. */
    val about = MutableStateFlow("")
    fun pickAbout(card: String) {
        if (temp != null) return
        val id = convId.value
        // A chat on private notes stays under their lock, whatever folder is picked for it.
        if (app.caboose.folders.PrivateNotes.of(ctx, id) > 0) return
        about.value = card
        if (id == null) { turn.value.about = card; keep["about"] = card } else if (card.isEmpty()) app.caboose.folders.FolderChats.forget(ctx, id) else app.caboose.folders.FolderChats.mark(ctx, id, card)
    }
    /** A new chat about the folder [f]. Nothing is sent. */
    fun askFolder(f: app.caboose.folders.Folder) { newChat(); pickAbout(FolderTool.card(f)); ComposerFocus.wanted.value = true }

    /** Whether [t] is still the open chat and nothing was said in it, so that what was made ready for it may go there. */
    private fun untouched(t: Turn) = turn.value === t && t.chat == null && !t.busy

    /** Opens a new chat to explain [paper] of a health folder, with the paper attached and the guide at the tail of its first message. */
    fun explainPaper(folderId: Long, paper: app.caboose.folders.FolderMail, files: List<app.caboose.folders.FolderFile>) {
        newChat(); val mine = turn.value
        val file = files.firstOrNull { it.id == paper.file && paper.file != 0L }
        val name = paper.subject.ifBlank { if (file != null) file.name else "paper" }
        val shown = if (file != null) file.name else if (name.contains('.')) name else "$name.txt"
        val orig = file?.let { app.caboose.folders.FolderFiles.file(ctx, it) }?.takeIf { it.isFile }
        val text = app.caboose.docs.DocText.ofPages(listOf(paper.text.ifBlank { "(no words were found in it)" }))
        viewModelScope.launch {
            val (folderName, patient) = withContext(Dispatchers.IO) {
                val dao = app.caboose.folders.FolderDesk.dao(ctx)
                val f = dao.one(folderId)
                val mails = dao.mailsOnce(folderId)
                val st = app.caboose.folders.FolderState(mails, mails.let { FolderPapers.counted(it, dao.entriesOnce(folderId)) })
                (f?.name?.ifBlank { app.caboose.folders.HealthWords.TITLE } ?: app.caboose.folders.HealthWords.TITLE) to st.patient
            }
            val info = ExplainInfo(folderId, paper.id, folderName, name)
            val sendFile = withContext(Dispatchers.IO) {
                if (file == null || orig == null) return@withContext orig
                val dir = java.io.File(ctx.cacheDir, "explain-covered")
                val isPdf = file.mime == app.caboose.folders.FolderFile.PDF
                val ext = if (isPdf) "pdf" else "jpg"
                val tmp = java.io.File(dir, "${paper.id}.$ext")
                val covered = runCatching {
                    if (isPdf) {
                        app.caboose.folders.HealthCover.coverPdf(orig, tmp)
                    } else if (file.mime.startsWith("image/")) {
                        val (bytes, changed) = app.caboose.folders.HealthCover.coverJpeg(orig.readBytes())
                        if (changed) { tmp.parentFile?.mkdirs(); tmp.writeBytes(bytes) }
                        changed
                    } else false
                }.getOrDefault(false)
                if (covered && tmp.isFile) {
                    app.caboose.folders.FolderFiles.markCovered(app.caboose.folders.FolderDesk.dao(ctx), folderId, paper.id)
                    tmp
                } else orig
            }
            val att = listOf(Attachment.Doc(shown, text, pdf = sendFile))
            if (!untouched(mine)) { notice.tryEmit("The report was not sent, because another chat was opened. Try again."); return@launch }
            val ok = send(app.caboose.folders.HealthWords.explainAsk(patient), att, "Text", title = app.caboose.folders.HealthWords.explainTitle(name)) { id ->
                ExplainChats.mark(ctx, id, info)
            }
            if (!ok) notice.tryEmit("The report could not be sent now. Try again.")
        }
    }
    /** Opens a new chat with the card of the bill on a paper of Your bills, read again, as Pay on its case does. */
    fun payPaper(file: java.io.File?, words: String, said: app.caboose.folders.BillsPage.Said, medical: Boolean) { newChat(); bills.payFrom(file, words, said, medical) }
    /** A new chat about returning an order, with its page attached and the words in the composer, not sent. */
    fun returnDraft(f: app.caboose.folders.Folder) = folderDraft(f, "Help me return this")
    /** A new chat about [f] with [words] in the composer, not sent. */
    fun folderDraft(f: app.caboose.folders.Folder, words: String) { newChat(); pickAbout(FolderTool.card(f)); draft.value = words; ComposerFocus.wanted.value = true }
    /** Opens a new chat for gift ideas for [target], with its gift list and earlier ideas at the tail of the first message. */
    fun giftIdeas(target: app.caboose.shop.GiftTarget) {
        newChat(); val mine = turn.value
        val words = app.caboose.shop.GiftIdeas.message(target)
        viewModelScope.launch {
            val tail = withContext(Dispatchers.IO) { app.caboose.shop.GiftDesk.tailFor(ctx, target) }
            if (!untouched(mine)) { notice.tryEmit("The question about gifts was not sent, because another chat was opened. Try again."); return@launch }
            send(words, emptyList(), "Text", title = "Gift ideas") { id ->
                app.caboose.shop.GiftChats.mark(ctx, id, target)
                app.caboose.shop.GiftTail.mark(ctx, id, tail)
            }
        }
    }
    private fun pickSkill(f: SkillFull?) { skill.value = f; keep["skill"] = f?.row?.id }
    private val desk = FileDesk()
    /** The document that is open, see [DocDesk]. */
    val papers by lazy { DocDesk(viewModelScope, store, convId, live) }
    /** The bills of the chat that is open, see [BillDesk]. */
    val bills by lazy { BillDesk(ctx, viewModelScope, prefs, { notice.tryEmit(it) }, { chat, id -> place.value = Place(chat, id) }) { here().let { s -> BillDesk.Place(s.db, s.dir, s.temp, sharing(), { Originals.of(ctx, temp?.files?.dir, it) }) { title -> ensureConversation(s, title) } } } }
    /** The paper and PDF forms of the chat that is open, see [FormDesk]. */
    val forms by lazy { FormDesk(ctx, viewModelScope, prefs, { notice.tryEmit(it) }, { chat, id -> place.value = Place(chat, id) }) { here().let { s -> BillDesk.Place(s.db, s.dir, s.temp, sharing(), { Originals.of(ctx, temp?.files?.dir, it) }) { title -> ensureConversation(s, title) } } } }
    /** The letters of the chat that is open, see [LetterDesk]. */
    val letters by lazy { LetterDesk(ctx, viewModelScope, prefs, { notice.tryEmit(it) }, { here().let { s -> BillDesk.Place(s.db, s.dir, s.temp, null, { null }) { convId.value.orEmpty() } } }, { chat, step, then -> oneStep(chat, step) { _, ended -> then(ended) } }) { t, a -> send(t, a, "Text") } }
    /** The file of this chat that is being read, for the line above the text box. Nothing can be sent here before it is done. */
    val readingFile: StateFlow<app.caboose.docs.Reading?> by lazy { combine(desk.reads, turn) { _, t -> desk.line(t) }.stateIn(viewModelScope, SharingStarted.Eagerly, null) }
    private val readJobs = mutableListOf<Job>()
    fun stopReading() = desk.stop(turn.value)
    /** What waits beside the text box came from another app and can be a paper. */
    val paper = mutableStateOf(false)

    /** The text box says [now]. A very long paste becomes a card, so that the words around it stay in sight. */
    fun typed(now: String) {
        val put = if (quotes(mode.value) && attached.value.own().size < MAX_ATTACH) Paste.of(draft.value, now) else null
        draft.value = put?.rest ?: now
        if (put != null) paste(put.text)
    }
    /** Adds a long text as a card, or to the words of the text box when the message holds no more. */
    fun paste(text: String) {
        if (attached.value.own().size < MAX_ATTACH) attached.value += Paste.card(text, attached.value.map { it.name })
        else draft.value = app.caboose.surfaces.Handoff.after(draft.value, text)
    }
    /** A drawing, a clip and a research job work with the words of the text box only, so those of a card go back there. */
    fun pickMode(to: String) {
        mode.value = to
        val cards = attached.value.filter { it is Attachment.Doc && it.text.pasted }
        if (quotes(to) || cards.isEmpty()) return
        draft.value = (listOf(draft.value) + cards.map { Paste.text((it as Attachment.Doc).text) }).filter { it.isNotBlank() }.joinToString("\n\n")
        attached.value -= cards.toSet()
    }
    /** A pasted text was changed. Without a word left its card goes. */
    fun repaste(old: Attachment.Doc, text: String) { attached.value = attached.value.mapNotNull { a -> if (a !== old) a else if (text.isBlank()) null else Attachment.Doc(old.name, Paste.doc(text)) } }

    /** Files picked together. Those that do not fit are left out, and a line says so. */
    fun attachFiles(uris: List<Uri>) {
        val room = (MAX_ATTACH - attached.value.own().size - desk.waiting(turn.value)).coerceAtLeast(0)
        uris.take(room).forEach { attachFile(it) }
        if (uris.size > room) notice.tryEmit("Up to $MAX_ATTACH attachments.")
    }

    /** Reads a file and attaches it. [shared] is the private copy a share made, which goes once it has been read. */
    fun attachFile(uri: Uri, shared: app.caboose.surfaces.SharedFile? = null) {
        // One after the other: each may need all the memory that a large file takes.
        readJobs.removeAll { it.isCompleted }
        val before = readJobs.lastOrNull()
        val temp = temp?.files?.dir; val keepPdf = { id: String, f: File -> Originals.put(ctx, temp, id, f) }
        val page = pageFiles(); val s = prefs.value; val vision = Caps.of(s).vision
        val later = Router.tools(ctx, s, s.chatModel) != Tri.No && ToolLevels.level(s, app.caboose.docs.DocTool.NAME) != "off"
        desk.add(turn.value, app.caboose.docs.Reading(shared?.name ?: "the file")) { id ->
            viewModelScope.launch {
                val r = try {
                    before?.join()
                    app.caboose.docs.DocReader.load(ctx, uri, shared?.name, shared?.mime, MAX_ATTACH - attached.value.own().size - desk.others(id), vision, later, page, keepPdf) { if (isActive) desk.page(id, it) }
                } finally { if (shared != null) withContext(NonCancellable + Dispatchers.IO) { dropCopy(uri) } }
                val home = desk.done(id) ?: return@launch
                val here = FileDesk.same(home, turn.value)
                // Read for a temporary chat that has closed since. It must not turn up in the chat that came after it.
                if (here || !home.temporary) when (r) {
                    is app.caboose.docs.Loaded.No -> notice.tryEmit(r.why)
                    is app.caboose.docs.Loaded.Ok -> if (here) attach(r.items, r.note) else { drafts.of(home.chat).let { d -> drafts.put(home.chat, d.copy(files = added(d.files, r.items))) }; notice.tryEmit("Your file is read. It waits in the chat you added it to.") }
                }
            }
        }.let { id -> desk.reads.value[id]?.job?.let { readJobs += it } }
    }

    /**
     * Adds the [picked] mails to the message with the files that came with them. What cannot go along is named in the mail itself, and its card says so.
     * [skip] are the files that the person left out, by the key of the mail and the number of the part.
     */
    fun addMails(all: List<Pair<app.caboose.mail.PickRow, app.caboose.mail.Full>>, skip: Set<Pair<String, String>> = emptySet()) {
        val picked = app.caboose.mail.MailPick.once(all).filterNot { hasMail(it.first) }; if (picked.isEmpty()) return
        readJobs.removeAll { it.isCompleted }; val before = readJobs.lastOrNull(); val s = prefs.value; val vision = Caps.of(s).vision; val page = pageFiles(); val temp = temp?.files?.dir
        val later = Router.tools(ctx, s, s.chatModel) != Tri.No && ToolLevels.level(s, app.caboose.docs.DocTool.NAME) != "off"
        desk.add(turn.value, app.caboose.docs.Reading(app.caboose.mail.MailPick.mails(picked.size))) { id -> viewModelScope.launch {
            before?.join()
            var room = MAX_ATTACH - attached.value.count { it is Attachment.Image }; val got = ArrayList<Attachment>(); val short = ArrayList<String>()
            val links = withContext(Dispatchers.IO) { runCatching { app.caboose.mail.MailHub.linkedAll(ctx) }.getOrDefault(emptyList()) }
            for ((row, mail) in picked) {
                val ref = app.caboose.docs.DocMessage.id().also { mailIds[it] = mail.header.messageId }; val files = ArrayList<Attachment>(); val left = ArrayList<Pair<String, String>>()
                for (f in app.caboose.mail.MailPick.files(mail.files)) {
                    val name = app.caboose.docs.DocMessage.name(f.name)
                    if (row.key to f.section in skip) { left += name to app.caboose.docs.ChatMail.LEFT_OUT; continue }
                    if (isActive) desk.page(id, app.caboose.docs.Reading(name))
                    when (val r = app.caboose.docs.MailFileIn.load(ctx, links.firstOrNull { it.id == row.box }, mail.header, f, ref, room, vision, later, page, { d, pdf -> Originals.put(ctx, temp, d, pdf) }) { if (isActive) desk.page(id, it) }) {
                        is app.caboose.docs.Loaded.No -> left += name to r.why
                        is app.caboose.docs.Loaded.Ok -> { files += r.items; room -= r.items.count { it is Attachment.Image } }
                    }
                }
                val doc = app.caboose.docs.ChatMail.text(mail, mail.header.ref(row.box), files.filter { it is Attachment.Doc || (it as Attachment.Image).of == ref }.map { it.name }.distinct(), left, java.time.ZoneId.systemDefault())
                got += Attachment.Doc(app.caboose.docs.DocMessage.name(app.caboose.docs.ChatMail.subject(mail)), doc, ref); got += files
                left.filter { it.second != app.caboose.docs.ChatMail.LEFT_OUT }.forEach { short += it.second }
            }
            val home = desk.done(id) ?: return@launch; val here = FileDesk.same(home, turn.value)
            if (!here && home.temporary) return@launch
            if (here) attached.value = named(attached.value, got) else drafts.of(home.chat).let { d -> drafts.put(home.chat, d.copy(files = named(d.files, got))) }
            if (short.isNotEmpty()) notice.tryEmit("Not with your message: " + short.distinct().take(2).joinToString(" ") + if (short.size > 2) " And ${short.size - 2} more." else "")
        } }.let { id -> desk.reads.value[id]?.job?.let { readJobs += it } }
    }
    /** The mail behind each card that was added, by its Message-ID: two mailboxes can have the same one. */
    private val mailIds = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun hasMail(r: app.caboose.mail.PickRow) = r.header.messageId.isNotBlank() && attached.value.any { it is Attachment.Doc && mailIds[it.id] == r.header.messageId }
    private fun named(to: List<Attachment>, more: List<Attachment>) = more.fold(to) { l, a -> l + if (a is Attachment.Doc) a.named(app.caboose.docs.DocMessage.unused(a.name, l.map { it.name })) else a }

    private fun attach(more: List<Attachment>, note: String = "") {
        if (more.isEmpty()) { if (note.isNotBlank()) notice.tryEmit(note); return }
        val room = MAX_ATTACH - attached.value.own().size
        attached.value = added(attached.value, more)
        if (more.size > room) notice.tryEmit("Up to $MAX_ATTACH attachments.") else if (note.isNotBlank()) notice.tryEmit(note)
    }

    private fun added(to: List<Attachment>, more: List<Attachment>): List<Attachment> = more.take((MAX_ATTACH - to.own().size).coerceAtLeast(0))
        .fold(to) { l, a -> l + if (a is Attachment.Doc) a.named(app.caboose.docs.DocMessage.unused(a.name, l.map { it.name })) else a }

    /** The window of the chat model, which decides how much of a file goes into a message. */
    fun window(): Int = prefs.value.let { s -> Router.pick(Action.Main, s, "").model.let { ContextWindow.of(ctx, s.url, it, Catalog.find(it)) } }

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
    /** A flow of the open store, which a temporary chat waits for before it closes its database. */
    private fun <T> reading(f: (AppDb) -> Flow<T>): Flow<T> = (temp?.db ?: saved).let { db -> f(db).readsFrom(db) }
    private val agent get() = if (temp != null) tempAgent!! else savedAgent
    private var tempAgent: Agent? = null
    private val speaker = Speaker()
    private val recorder = Recorder()

    private val warmUp = WarmUp(viewModelScope, Turns.running)
    init { viewModelScope.launch { snapshotFlow { draft.value }.drop(1).collect { if (it.isNotBlank()) warm() } } }
    /** The person has started to type or to speak, so the computer at home can start to read. */
    private fun warm() {
        val s = prefs.value; val sv = s.of(ModelJob.Chat); val t = turn.value; val a = agent; val d = dao
        if (mode.value != "Text" || skill.value != null || offline || (temp != null && tempSwitches.value.localOnly) || HomeStart.program(sv, s.chatModel) == null && !app.caboose.computer.ComputerAsServer.warms(sv)) return
        val net = ctx.getSystemService(ConnectivityManager::class.java)
        if (net.getNetworkCapabilities(net.activeNetwork)?.let { c -> WarmUp.free(c::hasTransport) } != true) return
        warmUp.start(listOf(t, messages.value.lastOrNull()?.id, s.chatModel, sv.url)) { a.warm(t.chat.orEmpty(), t.chat?.let { d.messagesOnce(it) }.orEmpty()) }
    }

    /** The chat is no longer looked at. */
    fun left() = warmUp.stop()

    /** Fixed once the chat has its first message, see [setTemporary]. */
    val temporary = MutableStateFlow(false)
    private val _tempSwitches = MutableStateFlow(TempChatPrivacy.forChat(prefs.value))
    /** Observable per-chat switches for temporary chats (empty defaults when not temporary). */
    val tempSwitches: StateFlow<TempChatSwitches> = _tempSwitches
    private val _tempPrivacy = MutableStateFlow<TempChatPrivacySnapshot?>(null)
    /** Observable privacy snapshot for the active temporary chat header, status line, and sheets. */
    val tempPrivacy: StateFlow<TempChatPrivacySnapshot?> = _tempPrivacy
    private var tempPrivacyJob: Job? = null
    private val _memorySummary = MutableStateFlow<MemorySummary?>(null)
    /** Ordinary-chat memory summary for the Privacy sheet and Settings (#484). */
    val memorySummary: StateFlow<MemorySummary?> = _memorySummary
    private val memoryDesk by lazy { MemorySummaryDesk(saved, prefs) }

    /** Per-chat draft redaction bundle before sending a temporary chat message (#480). */
    data class TempRedactionDraft(val text: RedactionProposal, val attachments: Map<String, RedactionProposal>)

    fun setTempWebSearch(on: Boolean) { temp?.privacy?.setWebSearch(on) }
    fun setTempPageReading(on: Boolean) { temp?.privacy?.setPageReading(on) }
    fun setTempResearchAndTools(on: Boolean) { temp?.privacy?.setResearchAndTools(on) }
    fun setTempLocalOnly(on: Boolean): Boolean = temp?.privacy?.setLocalOnly(on) ?: false
    fun setTempRedact(on: Boolean) { temp?.privacy?.setRedact(on) }
    fun setTempReaderFallbacks(on: Boolean) { temp?.privacy?.setReaderFallbacks(on) }
    fun setTempAttachmentRedact(id: String, on: Boolean) { temp?.privacy?.setAttachmentRedact(id, on) }
    fun removeTempAttachment(id: String) { temp?.privacy?.removeAttachment(id) }
    fun refreshTempPrivacy() { temp?.privacy?.refresh() }
    fun setTempProxyUrl(url: String): ProxyState = temp?.privacy?.setProxyUrl(url) ?: NetworkProxyConfig.parse(url)
    fun applyPrivateMode() {
        prefs.update { TempChatPrivacy.applyPrivateMode(it) }
        temp?.privacy?.refresh()
        refreshMemorySummary()
    }

    /** Proposes redactions for outgoing temporary-chat text and only attachments whose per-attachment toggle is ON. */
    suspend fun prepareTempRedaction(text: String, attach: List<Attachment>): TempRedactionDraft {
        val t = temp ?: return TempRedactionDraft(RedactionProposal(text, enabled = false, items = emptyList()), emptyMap())
        val sw = t.privacy?.switches?.value ?: TempChatPrivacy.forChat(prefs.value)
        val textProposal = t.redaction.propose(text, enabled = sw.redact)
        val attProposals = LinkedHashMap<String, RedactionProposal>()
        for (doc in attach.filterIsInstance<Attachment.Doc>()) {
            if (sw.shouldRedactAttachment(doc.id)) {
                attProposals[doc.id] = t.redaction.proposeAttachment(doc.id, doc.text.pages.joinToString("\n\n"), sw)
            }
        }
        return TempRedactionDraft(textProposal, attProposals)
    }

    /** Records an approved proposal mapping in RAM only and returns outgoing text plus any opted-in attachment text. */
    fun applyTempRedaction(draft: TempRedactionDraft): Pair<String, Map<String, String>> {
        val t = temp ?: return draft.text.originalText to emptyMap()
        val outgoing = t.redaction.apply(draft.text).outgoingText
        val outAttachments = draft.attachments.mapValues { (_, prop) -> t.redaction.apply(prop).outgoingText }
        return outgoing to outAttachments
    }

    /** Restores placeholders locally in RAM for display without mutating stored messages. */
    fun restoreTempDisplayText(text: String): String = temp?.redaction?.restore(text) ?: text

    /** Restores placeholders locally in RAM and reports whether any placeholder was replaced. */
    fun tempRestoreResult(text: String): Pair<String, Boolean> {
        val map = temp?.redaction?.snapshot() ?: return text to false
        return TempPrivacyUiLogic.restoredDisplay(text, map)
    }

    /** Counts distinct active redaction placeholders present in [text]. */
    fun tempHiddenCount(text: String): Int {
        val map = temp?.redaction?.snapshot() ?: return 0
        return TempPrivacyUiLogic.hiddenPlaceholderCount(text, map)
    }

    fun refreshMemorySummary() {
        viewModelScope.launch(Dispatchers.IO) { _memorySummary.value = memoryDesk.summary() }
    }

    /** Sets About me to Nothing and deletes all saved facts on this phone. Never touches temporary chat data. */
    suspend fun resetOrdinaryMemory(): MemoryResetResult = withContext(Dispatchers.IO) {
        memoryDesk.reset().also { _memorySummary.value = it.summary }
    }
    /** Where this chat keeps files it makes: its own cache folder when temporary. */
    fun filesDir(): File = TempChat.mediaDir(ctx.filesDir, temp?.files?.dir)
    /** Where a file goes that is handed to another app: null for the usual place, a folder that goes with the chat for a temporary one. */
    fun sharing(): File? = temp?.files?.let { f -> if (!f.closed) f.dir.mkdirs(); f.dir.resolve(TempResidue.OUT_DIR) }
    /** Where the page images of a PDF go, and the PDF when it is needed later. Fixed when the reading starts, so pages read for a temporary chat never land outside it. */
    fun pageFiles(): (String) -> File { val files = temp?.files; return { ext -> files?.file("page", ext) ?: File(ctx.cacheDir, TempChat.PAGES).apply { mkdirs() }.resolve("p_${System.nanoTime()}.$ext") } }
    fun cameraFile(): File = temp?.files?.file("cam", "jpg") ?: File(ctx.cacheDir, TempChat.CAMERA).apply { mkdirs() }.resolve("cam_${System.nanoTime()}.jpg")

    /** Assistant message ids where the decision model judged that missing mail was needed. */
    val offerMailMessages = MutableStateFlow<Set<Long>>(emptySet())

    fun recordSuggestionShown(conv: String?, kind: app.caboose.connections.OfferKind, messageId: Long) = recordSuggestionShown(conv, kind.id, messageId)
    fun declineSuggestion(conv: String?, kind: app.caboose.connections.OfferKind, messageId: Long) = declineSuggestion(conv, kind.id, messageId)
    fun acceptSuggestion(conv: String?, kind: app.caboose.connections.OfferKind, messageId: Long) = acceptSuggestion(conv, kind.id, messageId)

    fun recordSuggestionShown(conv: String?, kind: app.caboose.suggestions.SuggestionKind, messageId: Long) = recordSuggestionShown(conv, kind.id, messageId)
    fun declineSuggestion(conv: String?, kind: app.caboose.suggestions.SuggestionKind, messageId: Long) = declineSuggestion(conv, kind.id, messageId)
    fun acceptSuggestion(conv: String?, kind: app.caboose.suggestions.SuggestionKind, messageId: Long) = acceptSuggestion(conv, kind.id, messageId)

    private fun recordSuggestionShown(conv: String?, kind: String, messageId: Long) {
        val id = conv.orEmpty()
        prefs.update { s -> s.copy(suggestionLedger = s.suggestionLedger.recordShown(kind, System.currentTimeMillis(), id, messageId.toString())) }
    }
    private fun declineSuggestion(conv: String?, kind: String, messageId: Long) {
        val id = conv.orEmpty()
        prefs.update { s -> s.copy(suggestionLedger = s.suggestionLedger.decline(kind, System.currentTimeMillis(), id, messageId.toString())) }
    }
    private fun acceptSuggestion(conv: String?, kind: String, messageId: Long) {
        val id = conv.orEmpty()
        prefs.update { s -> s.copy(suggestionLedger = s.suggestionLedger.accept(kind, System.currentTimeMillis(), id, messageId.toString())) }
    }

    val convId = MutableStateFlow<String?>(null)
    @OptIn(ExperimentalCoroutinesApi::class)
    val messages: StateFlow<List<Message>> = convId.flatMapLatest { id -> if (id == null) flowOf(emptyList()) else reading { it.dao().messages(id) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    @OptIn(ExperimentalCoroutinesApi::class)
    val title: StateFlow<String> = convId.flatMapLatest { id -> if (id == null) flowOf("New chat") else reading { it.dao().conversationFlow(id) }.map { it?.title ?: "New chat" } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "New chat")
    @OptIn(ExperimentalCoroutinesApi::class)
    val conv: StateFlow<Conversation?> = convId.flatMapLatest { id -> if (id == null) flowOf(null) else reading { it.dao().conversationFlow(id) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    /** The answers of the open chat. Another chat has its own, which goes on when this one is opened. */
    val turn = MutableStateFlow(Turn())
    @OptIn(ExperimentalCoroutinesApi::class)
    val live: StateFlow<LiveTurn?> = turn.flatMapLatest { it.live }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    /** Estimated tokens of what tools said in the turns the model still sees. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val kept: StateFlow<Int> = conv.flatMapLatest { c -> if (c == null) flowOf(0) else reading { it.turns().size(c.id, c.summaryUpTo) }.map { it * 10 / 36 } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val speakingId = MutableStateFlow<Long?>(null)
    val recording = MutableStateFlow(false)
    val transcribing = MutableStateFlow(false)
    val micLevel get() = recorder.level
    val transcript = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** A passing message for the chat. One that comes while another screen is open waits for it. */
    val notice = MutableSharedFlow<String>(replay = 1, extraBufferCapacity = 4)
    /** Says here what goes wrong with a sound, for as long as this chat is on the screen. There are two of these models, and only one shows. */
    suspend fun hearTrouble() { for (why in Listen.trouble) notice.tryEmit(why) }
    private var stopRec: CompletableDeferred<Unit>? = null

    val busy: Boolean get() = turn.value.busy

    /** Remembers when a saved chat was opened, for the Recent chats sheet. */
    private fun useChat(id: String?) {
        if (id == null) return
        val now = System.currentTimeMillis()
        prefs.update { s ->
            val m = s.chatUsed + (id to now)
            s.copy(chatUsed = if (m.size <= 50) m else m.entries.sortedByDescending { it.value }.take(50).associate { it.key to it.value })
        }
    }

    /** The newest answer in [id] has been seen, so its row shows no dot. */
    fun see(id: String?, answerId: Long) {
        if (id == null || answerId <= 0 || temp != null) return
        viewModelScope.launch { app.caboose.actions.ActionsStore.runLooked(saved, id) }
        prefs.update { s -> if ((s.chatSeen[id] ?: 0L) >= answerId) s else s.copy(chatSeen = s.chatSeen + (id to answerId)) }
    }

    fun open(id: String?) {
        moved = true; pickSkill(null); warmUp.stop()
        useChat(id)
        // The store is switched before the id, so the message flows never look a saved id up in the temporary database.
        if (convId.value == id && temp == null) { if (id == null) pickAbout(""); return }
        stash(); endTemporary(); convId.value = id; keep["chat"] = id; turn.value = id?.let(Turns::of) ?: Turn(chat = id); quote.value = ""
        about.value = app.caboose.folders.FolderChats.of(ctx, id); keep["about"] = null
        show(drafts.of(draftKey(id)))
    }
    fun newChat() = open(null)
    /** Where the thread goes next, once it has loaded. */
    val place = MutableStateFlow<Place?>(null)
    fun openAt(p: Place) { open(p.chat); place.value = p }

    /** A new chat with the skill [id] loaded. Nothing is sent. True when its page should open instead, because it is switched off. */
    suspend fun startWith(id: String, name: String): Boolean {
        newChat()
        when (val o = SkillStart.find(ctx, id, name)) {
            is SkillOpen.Ready -> { pickSkill(o.skill); ComposerFocus.wanted.value = true; if (o.skill.row.name != name || o.skill.row.id != id) SkillIcon.refresh(ctx, id, o.skill.row.name) }
            is SkillOpen.No -> notice.tryEmit(o.why)
            // Its page opens now, and the chat is not there to say why.
            is SkillOpen.Off -> { android.widget.Toast.makeText(ctx, o.why, android.widget.Toast.LENGTH_LONG).show(); SkillsBridge.request.value = SkillsBridge.Open.Skill(o.id); return true }
        }
        return false
    }

    /** From a notification or an answer, which may be older than the chat's end. [id] can be the start of one, when only one chat has it. */
    fun openSaved(id: String) {
        moved = true
        viewModelScope.launch {
            val to = saved.dao().conversation(id)?.id ?: if (id.length < 8) null else saved.dao().chatsByStart(id).singleOrNull()
            if (to != null) open(to)
            else notice.tryEmit("That chat was deleted.")
        }
    }

    /** A chat that saves and syncs nothing. Whatever chat was open is closed first. */
    fun newTemporaryChat() {
        moved = true; pickSkill(null); warmUp.stop()
        stash(); endTemporary()
        val t = TempChat.start(ctx, prefs)
        TempResidue.onTemporaryStarted(t.files.dir)
        temp = t
        tempAgent = Agent(
            ctx,
            t.db,
            temporary = true,
            tempDir = t.files.dir,
            tempSwitches = { t.privacy?.switches?.value ?: TempChatPrivacy.forChat(prefs.value) },
            redactor = t.redaction,
        )
        temporary.value = true; store.value = t.db
        t.privacy?.let { p ->
            _tempSwitches.value = p.switches.value
            _tempPrivacy.value = p.snapshot.value
            tempPrivacyJob = viewModelScope.launch {
                p.snapshot.collect { snap ->
                    _tempSwitches.value = snap.switches
                    _tempPrivacy.value = snap
                }
            }
        }
        convId.value = null; keep["chat"] = null; turn.value = Turn(temporary = true); quote.value = ""; about.value = ""
        show(Draft())
    }

    /** Turns a chat that has not started into a temporary one, or back. What is typed stays, and so does the mode. */
    fun setTemporary(on: Boolean) {
        if (on == temporary.value || !TempChat.canSwitch(convId.value, busy)) return
        if (on) { if (skill.value != null) notice.tryEmit("Skills are not used in a temporary chat.")
            val was = turn.value; val d = written(); newTemporaryChat(); desk.move(was, turn.value)
            // It goes along, so nothing of it stays behind.
            show(d.copy(files = drafts.moved(d.files, temp!!.files.dir))); drafts.put(null, Draft()); return
        }
        val words = draft.value; val how = mode.value; val files = attached.value.isNotEmpty()
        newChat()
        // Something can wait in the new chat, when this one was begun from another chat.
        if (words.isNotBlank()) { if (draft.value.isBlank()) mode.value = how; draft.value = app.caboose.surfaces.Handoff.after(draft.value, words) }
        // Camera pictures and PDF pages are in the folder that goes with the chat.
        if (files) notice.tryEmit("Attachments went with the temporary chat.")
    }

    /** Drops the temporary chat: waits for its turn to stop so nothing writes to a closed database, then deletes it. */
    private fun endTemporary() {
        val t = temp ?: return
        tempPrivacyJob?.cancel(); tempPrivacyJob = null
        _tempPrivacy.value = null
        _tempSwitches.value = TempChatPrivacy.forChat(prefs.value)
        t.redaction.clear()
        stopReading(); stopAloud(); bills.stop(); forms.stop(); attached.value.copies.forEach(::dropCopy)
        Listen.endUnder(ctx, t.files.dir)
        val jobs = turn.value.let { listOfNotNull(it.job, it.talk) }
        if (turn.value.talk?.isActive == true) LiveBus.commands.tryEmit(LiveCmd.End)
        jobs.forEach { it.cancel() }
        temp = null; tempAgent = null; temporary.value = false; store.value = saved
        t.files.discard()
        TempResidue.onTemporaryEnded(ctx.cacheDir, t.files.dir)
        // The screen has already moved to another chat, and its flows leave the old database before it closes.
        ContextEngine.scope.launch { jobs.joinAll(); t.discardUnread() }
    }

    /** Deletes a saved chat and what is only its own. Its turn is stopped first, so nothing is written after it. */
    fun deleteChat(id: String) {
        val job = Turns.of(id)?.job
        job?.cancel(); desk.stop(Turn(chat = id))
        if (temp == null && convId.value == id) newChat()
        drafts.put(id, Draft())
        ContextEngine.scope.launch { job?.join(); ChatFiles.deleteChat(ctx, saved, id) }
    }

    /** The user pressed Stop. */
    fun cancel() { turn.value.job?.cancel(app.caboose.skills.UserStop()) }

    /** The server went silent and the user asks again: the turn stops, and its message is sent once more. */
    fun tryAgain() {
        val job = turn.value.job
        viewModelScope.launch {
            job?.cancel(app.caboose.skills.UserStop()); job?.join()
            messages.value.lastOrNull { it.role == "user" }?.let { regenerateFrom(it) }
        }
    }

    private suspend fun ensureConversation(s: Here, first: String): String {
        // Typing in a closed question goes on with it, also when it waits for the server.
        s.turn.chat?.let { if (exchangeFolder > 0 && !s.temp) s.dao.reopen(it); return it }
        val id = UUID.randomUUID().toString(); val now = System.currentTimeMillis()
        s.dao.upsert(Conversation(id, chatTitle(first), now, now, folder = if (s.temp) 0 else if (FolderTool.secret(s.turn.about) > 0) -FolderTool.secret(s.turn.about) else exchangeFolder))
        began(s.turn, id)
        // It goes with the chat it was picked for, also when another one is open by now.
        s.skill?.let { if (!s.temp) SkillStart.mark(ctx, id, it.row.id); if (skill.value === it) pickSkill(null) }
        return id
    }

    /** The chat of [t] has its first message. Another one may be open by now, and stays open. */
    private fun began(t: Turn, id: String) {
        t.chat = id; if (t.about.isNotEmpty() && !t.temporary) { app.caboose.folders.FolderChats.mark(ctx, id, t.about); if (FolderTool.secret(t.about) > 0) app.caboose.folders.PrivateNotes.begun(ctx, id) }
        if (turn.value !== t) return
        convId.value = id; if (t.temporary) return
        // What is typed by now is for this chat.
        keep["chat"] = id; drafts.put(draftKey(null), Draft()); stash()
    }

    // ----- sending -----

    /** The store, agent and folder of the chat that was open when a turn started. The turn stays there even if the user opens another chat meanwhile. */
    private class Here(val db: AppDb, val agent: Agent, val dir: File, val temp: Boolean, val turn: Turn, val skill: SkillFull?) { val dao = db.dao(); val live get() = turn.live }
    private fun here() = Here(temp?.db ?: saved, agent, filesDir(), temp != null, turn.value, skill.value)

    private fun applyProposalToDoc(doc: Attachment.Doc, proposal: RedactionProposal, session: RedactionSession): Attachment.Doc {
        val pages = doc.text.pages
        if (pages.isEmpty()) return doc
        val sep = "\n\n"
        val joined = pages.joinToString(sep)
        if (proposal.originalText != joined) {
            val out = session.apply(proposal).outgoingText
            return Attachment.Doc(doc.name, app.caboose.docs.DocText(doc.text.unit, listOf(out), 1, doc.text.scan, doc.text.pasted, doc.text.by, doc.text.mail), doc.id, doc.pdf)
        }
        val ranges = ArrayList<IntRange>(pages.size)
        var pos = 0
        for (p in pages) {
            ranges += pos..(pos + p.length)
            pos += p.length + sep.length
        }
        val spansBoundary = proposal.items.any { item -> ranges.none { item.start >= it.first && item.end <= it.last } }
        if (spansBoundary) {
            val out = session.apply(proposal).outgoingText
            return Attachment.Doc(doc.name, app.caboose.docs.DocText(doc.text.unit, listOf(out), 1, doc.text.scan, doc.text.pasted, doc.text.by, doc.text.mail), doc.id, doc.pdf)
        }
        val outPages = pages.mapIndexed { idx, page ->
            val r = ranges[idx]
            val localItems = proposal.items
                .filter { it.start >= r.first && it.end <= r.last }
                .map { it.copy(start = it.start - r.first, end = it.end - r.first) }
            if (localItems.isEmpty()) page
            else session.apply(proposal.copy(originalText = page, items = localItems)).outgoingText
        }
        return Attachment.Doc(doc.name, app.caboose.docs.DocText(doc.text.unit, outPages, doc.text.total, doc.text.scan, doc.text.pasted, doc.text.by, doc.text.mail), doc.id, doc.pdf)
    }

    private fun redactDocLocally(doc: Attachment.Doc, session: RedactionSession, sw: TempChatSwitches): Attachment.Doc {
        if (doc.text.pages.isEmpty()) return doc
        val outPages = doc.text.pages.map { page ->
            if (page.isBlank()) page
            else session.apply(RedactionEngine.proposeAttachment(doc.id, page, sw, session.snapshot())).outgoingText
        }
        return Attachment.Doc(doc.name, app.caboose.docs.DocText(doc.text.unit, outPages, doc.text.total, doc.text.scan, doc.text.pasted, doc.text.by, doc.text.mail), doc.id, doc.pdf)
    }

    /** Copies the photos of a message. When one cannot be read nothing is sent: the message goes back to the composer without it, and null is returned. */
    private suspend fun savePhotos(typed: String, attach: List<Attachment>, mode: String, s: Here, restore: Pair<String, List<Attachment>> = typed to attach): List<String>? {
        val docs = docsOf(attach)
        // An address in a mail is not one that the person typed, so writing to it is asked about.
        docs.filter { it.text.mail.isNotEmpty() }.forEach { d -> d.text.pages.forEach { app.caboose.mail.MailTaint.note(it) } }
        docs.forEach { runCatching { it.pdf?.copyTo(s.dir.resolve(app.caboose.docs.DocScan.pdf(it.id)), overwrite = true); s.dir.resolve(it.id).writeText(it.text.encode()) } }
        val images = attach.filterIsInstance<Attachment.Image>()
        val (paths, bad) = allOrBad(images, { a ->
            Photo.jpeg(ctx, a.uri)?.let { b -> runCatching { s.dir.resolve("up_${System.nanoTime()}.jpg").also { it.writeBytes(b); original(a, it.name, s) }.absolutePath }.getOrNull() }
        }) { File(it).delete() }
        // Before any of them is shown: what the person says of the photo or the file counts for the copy that the chat keeps.
        if (!s.temp) withContext(Dispatchers.IO) { (paths.map(::File) + docs.map { PrivatePapers.kept(s.dir.resolve(it.id)) }).forEach { to ->
            app.caboose.scan.Originals.of(ctx, null, if (to.extension == "pdf") to.nameWithoutExtension + ".txt" else to.name)?.let { from -> runCatching { PrivatePapers.copied(ctx, listOf(from), to) } }
        } }
        if (bad.isEmpty()) { attach.copies.forEach(::dropCopy); return paths }
        // On the main thread, so that it comes after the composer has cleared itself.
        withContext(Dispatchers.Main) {
            val d = Draft(restore.first, mode, restore.second - bad.toSet()); drafts.back(attach.copies)
            if (turn.value === s.turn) { if (written().empty) { show(d); quote.value = lastQuote } } else if (!s.temp && drafts.of(s.turn.chat).empty) drafts.put(s.turn.chat, d)
        }
        notice.tryEmit(photoNote(bad.size) + " Nothing was sent.")
        return null
    }

    /** The photo at its full size, or the PDF that a page is from, for as long as the chat may ask for the bill in it. */
    private fun original(a: Attachment.Image, name: String, s: Here) {
        val temp = s.dir.takeIf { s.temp }
        app.caboose.scan.Originals.of(ctx, temp, a.of)?.let { app.caboose.scan.Originals.put(ctx, temp, name, it); return }
        val f = File(ctx.cacheDir, "${TempChat.SHARED}full-${System.nanoTime()}")
        try { ctx.contentResolver.openInputStream(a.uri)?.use { i -> f.outputStream().use { i.copyTo(it) } }; app.caboose.scan.Originals.put(ctx, temp, name, f) } catch (_: Exception) { } finally { f.delete() }
    }

    /** A picture from outside is left alone. The copy a share, a PDF or the camera made for the draft has done its work. */
    private fun dropCopy(uri: Uri) {
        drafts.done(uri)
        val path = if (uri.authority == "${ctx.packageName}.files") uri.pathSegments.let { p -> if (p.firstOrNull() == "camera") File(ctx.cacheDir, TempChat.CAMERA).resolve(p.last()).path else null } else uri.path.takeIf { uri.scheme == "file" }
        TempChat.draftCopy(ctx.cacheDir, path)?.delete()
    }

    /** True when a feature that cannot wait was asked for while the server of its [job] is away. The user is told. */
    private fun needsGateway(job: ModelJob = ModelJob.Chat): Boolean = GatewayLink.down(prefs.value, job).also { if (it) notice.tryEmit(SendQueue.needs(prefs.value.label(job))) }
    /** What does [job] now. The features without one are hidden, so this fails only when that changed a moment ago. */
    private fun use(job: ModelJob): Use = Jobs.use(prefs.value, job) ?: throw RhException("No model is chosen for ${job.noun}. Pick one in Settings.")

    /**
     * Sends, or queues when the gateway cannot be reached. False when nothing was taken, so the caller keeps the text.
     * [ref] tags a typed message with the card it answers (`ui:`); Search and Phone tag themselves with `mode:`. [count] is for Make a picture.
     * [about] is the quote above the text box. It goes in front of the words, and only the composer sends one.
     */
    fun send(text: String, attach: List<Attachment>, mode: String, ref: String? = null, count: Int = 1, about: String = "", title: String? = null, /** The cards of jobs that the old answer had. */ jobs: List<Long> = emptyList(), redaction: TempRedactionDraft? = null, prepare: ((String) -> Unit)? = null): Boolean {
        val typed = text.trim()
        if (typed.isEmpty() && attach.isEmpty()) return false
        if (busy) return false
        quietEnds()
        talked = false; warmUp.stop()
        val docs = docsOf(attach)
        val tSession = temp
        val sw = tSession?.let { it.privacy?.switches?.value ?: TempChatPrivacy.forChat(prefs.value) }
        if (mode == "Image" && tSession != null && sw != null && (sw.localOnly || !sw.researchAndTools)) {
            notice.tryEmit(
                if (sw.localOnly) "Images are off while Local only is on."
                else "Images are off while research and tools are off in this temporary chat.",
            )
            return false
        }
        val rawQuoted = Quote.join(about, typed)
        val safeTyped: String
        val safeQuoted: String
        val safeDocs: List<Attachment.Doc>
        val safeAttach: List<Attachment>
        if (tSession != null && sw != null) {
            val pair = if (sw.redact) {
                if (redaction != null) {
                    if (redaction.text.originalText == rawQuoted) {
                        val outQuoted = tSession.redaction.apply(redaction.text).outgoingText
                        Quote.split(outQuoted).second.trim() to outQuoted
                    } else {
                        val outTyped = tSession.redaction.apply(redaction.text).outgoingText.trim()
                        val outAbout = if (about.isBlank()) "" else tSession.redaction.apply(RedactionEngine.proposeLocal(about, tSession.redaction.snapshot(), enabled = true)).outgoingText
                        outTyped to Quote.join(outAbout, outTyped)
                    }
                } else {
                    val outTyped = if (typed.isBlank()) "" else tSession.redaction.apply(RedactionEngine.proposeLocal(typed, tSession.redaction.snapshot(), enabled = true)).outgoingText
                    val outAbout = if (about.isBlank()) "" else tSession.redaction.apply(RedactionEngine.proposeLocal(about, tSession.redaction.snapshot(), enabled = true)).outgoingText
                    outTyped to Quote.join(outAbout, outTyped)
                }
            } else {
                typed to rawQuoted
            }
            safeTyped = pair.first
            safeQuoted = pair.second
            // Opted-in attachment redaction applies independently of the message-text redact toggle.
            val redactedDocsById = LinkedHashMap<String, Attachment.Doc>()
            safeDocs = docs.map { doc ->
                if (!sw.shouldRedactAttachment(doc.id)) doc
                else {
                    val reviewed = redaction?.attachments?.get(doc.id)
                    val updated = if (reviewed != null) applyProposalToDoc(doc, reviewed, tSession.redaction)
                    else redactDocLocally(doc, tSession.redaction, sw)
                    redactedDocsById[doc.id] = updated
                    updated
                }
            }
            safeAttach = attach.map { a -> if (a is Attachment.Doc) redactedDocsById[a.id] ?: a else a }
        } else {
            safeTyped = typed
            safeQuoted = rawQuoted
            safeDocs = docs
            safeAttach = attach
        }
        val t = withDocs(safeQuoted, safeDocs, if (safeDocs.isEmpty()) 0 else window())
        val photos = safeAttach.any { it is Attachment.Image }
        // The picture of the chat goes along with the photos. The labels over the text box said which one is changed.
        val pick = if (mode == "Image") changing(messages.value) else null
        val turned = safeAttach.filterIsInstance<Attachment.Image>().indexOfFirst { it.turned }.takeIf { it >= 0 }
        val tag = ref ?: when (mode) { "Search" -> Modes.ref(Modes.SEARCH); "Phone" -> Modes.ref(Modes.PHONE); "Image" -> ImageChange.ref(count, pick, photos || tapped.value != null, turned); else -> null }
        val name = safeTyped.ifBlank { safeDocs.firstOrNull()?.name ?: if (photos) "Photo" else "Message" }
        val s = here()
        if (mode == "Image") { if (needsGateway(ModelJob.Images)) return false; tapped.value = null }
        else if (SendQueue.waits(offline, queue.value.filter { it.conversationId == convId.value }, System.currentTimeMillis())) return enqueue(s, name, t, safeTyped, safeAttach, mode, tag, title, prepare, restore = typed to attach).also { if (it) used(about) }
        used(about); drafts.hold(safeAttach.copies)
        Turns.start(s.turn) {
            // A drawing never goes on without the photo it was to be made from.
            val paths = savePhotos(safeTyped, safeAttach, mode, s, restore = typed to attach) ?: return@start
            val id = ensureConversation(s, title ?: name)
            prepare?.invoke(id)
            turn(s, id, t, paths, tag, if (mode == "Image") count else 0, jobs = jobs)
        }
        return true
    }

    /** A sheet that was quiet for 30 minutes ends its question, and the next message starts a new one. */
    private fun quietEnds() {
        val id = convId.value ?: return
        if (exchangeFolder == 0L || temp != null) return
        val said = messages.value.lastOrNull { it.role == "user" }?.createdAt ?: 0
        val now = clock()
        if (!app.caboose.folders.Exchanges.startsNew(sheetOpened, said, now)) return
        closeExchange(); val text = draft.value; val how = mode.value; val files = attached.value
        open(null); pickAbout(exchangeCard); sheetOpened = now; folded.value = id
        // What is being sent goes with the new question.
        draft.value = text; mode.value = how; attached.value = files
    }

    private fun used(about: String) { lastQuote = about; if (about.isNotEmpty()) quote.value = "" }

    /** Collects what one turn of the agent produces and stores it when the turn ends, however it ends. */
    private inner class Collect(val s: Here, val id: String) {
        private val words = Words(s.live)
        private val usual = prefs.value.chatModel
        private var steps: List<ToolStep> = emptyList()
        private var done: AgentEvent.Finished? = null
        private val remembered = mutableListOf<String>()
        private val offers = mutableListOf<MemoryOffer>()
        private val cards = mutableListOf<AgentEvent.Card>()
        private var plan: String? = null
        val cost = CostMeter()
        /** The answer that this one goes on with. */
        var broken: GoOn.Broken? = null
        private var onward = false
        private val docs = mutableListOf<DocCard>()
        /** Cards of bills and letters. */
        private val sheets = mutableListOf<AgentEvent>()
        /** The website that still asks for a password at the end of the answer. One card is enough for one question. */
        private var signIn: AgentEvent.SignIn? = null
        private val folders = LinkedHashSet<AgentEvent.Offer>()
        private val selfCards = LinkedHashMap<String, String>()
        /** The folders that have a card in this turn already. */
        private val shown = HashSet<Long>()
        private var missingMail = false
        val nothingYet get() = words.isEmpty && steps.isEmpty() && docs.isEmpty()
        val cut get() = done?.cut
        val whole get() = done != null && cut == null
        /** Not even a card came. */
        val failed get() = nothingYet && cards.isEmpty()

        suspend fun on(ev: AgentEvent) {
            when (ev) {
                is AgentEvent.Text -> { words.add(ev); if (!onward && ev.delta.isNotBlank()) { onward = true; broken?.settle(s.db) } }
                is AgentEvent.Unsay -> words.take(ev)
                is AgentEvent.Reworded -> words.put(ev)
                is AgentEvent.Steps -> { steps = ev.steps; if (ev.steps.any { it.name in ScreenLane.phoneTools && it.status == "done" }) s.turn.onScreen = true; s.live.update { (it ?: LiveTurn()).stepped(ev.steps) } }
                is AgentEvent.Gate -> gate(s, ev)
                // Events at once: they are in the calendar now, also when this answer never ends.
                is AgentEvent.Image, is AgentEvent.Clip, is AgentEvent.Events, is AgentEvent.AtComputer, is AgentEvent.Offer -> if (ev is AgentEvent.Offer && ev.late) folders += ev else { if (ev is AgentEvent.Offer) shown += FolderTool.folder(ev.card); MadeRows.row(ev, id, System.currentTimeMillis())?.let { s.dao.insert(it) } }
                is AgentEvent.Plan -> plan = ev.question
                is AgentEvent.Working -> s.live.update { (it ?: LiveTurn()).said(ev.text) }
                is AgentEvent.Quiet -> s.live.update { (it ?: LiveTurn()).copy(quiet = ev.silent) }
                is AgentEvent.Hold -> {}
                is AgentEvent.Remembered -> remembered += ev.text
                is AgentEvent.MayRemember -> offers += ev.offer
                is AgentEvent.Kept -> s.live.update { (it ?: LiveTurn()).copy(kept = ev.log) }
                is AgentEvent.Card -> cards.put(ev)
                is AgentEvent.Writing -> { s.live.update { (it ?: LiveTurn()).wrote(ev.doc) }; papers.wrote(id, ev.doc) }
                is AgentEvent.Doc -> docs += ev.card
                is AgentEvent.Bill, is AgentEvent.Letter, is AgentEvent.ShopDraft, is AgentEvent.ShopListing, is AgentEvent.ShopIdeas, is AgentEvent.WatchDraft, is AgentEvent.WatchUpdate -> sheets += ev
                is AgentEvent.SignIn -> if (ev.note != null || signIn?.note?.let { ComputerWebsites.isAt(ev.address, it.website) } == true) signIn = ev
                is AgentEvent.SelfHelp -> SelfHelp.readState(ev.card)?.let { c -> selfCards[c.title] = ev.card }
                is AgentEvent.Finished -> done = ev
                is AgentEvent.MissingConnection -> if (ev.kind == app.caboose.connections.OfferKind.Mail) missingMail = true
            }
        }

        /** [added] is the tag of an answer that was asked for after a first one, null for an ordinary answer. */
        suspend fun store(added: String? = null, fault: Throwable? = null) {
            val text = words.toString().trim()
            if (text.isEmpty()) broken?.undo(s.db)
            // These calls are shown as their cards, not as tool steps.
            steps = steps.filter { it.name != UiShow.LABEL && it.name != DocWrite.LABEL }.map { CutStep.stopped(it) }
            if (text.isNotEmpty() || steps.isNotEmpty()) {
                val m = Message(conversationId = id, role = "assistant", content = text, createdAt = System.currentTimeMillis(),
                    mediaPath = added ?: done?.asked?.ifBlank { null }?.let { AnswerTag.by(it, usual) },
                    toolJson = SavedSteps.encode(steps), model = done?.model, cost = cost.total)
                val mid = s.dao.insert(m)
                if (m.role == "assistant") {
                    if (prefs.value.connectedLine) prefs.update { it.copy(connectedLine = false) }
                    if (!s.temp && Turns.seen.value === s.turn) see(id, mid)
                }
                if (missingMail && added == null && fault == null && !s.temp) {
                    offerMailMessages.update { it + mid }
                }
                if (prefs.value.speakReplies && text.isNotEmpty() && Turns.seen.value === s.turn && !app.caboose.folders.HealthChats.shut(ctx, id)) speak(m.copy(id = mid))
            }
            // Role system keeps a card out of every replay and summary: the reply text already carries the answer.
            cards.forEach { s.dao.insert(Message(conversationId = id, role = "system", content = it.stored ?: UiShow.textCard(it.fallback.orEmpty()), createdAt = System.currentTimeMillis(), kind = "ui")) }
            docs.forEach { s.dao.insert(it.row(id, System.currentTimeMillis())) }
            folders.filter { FolderTool.folder(it.card) !in shown }.forEach { f -> MadeRows.row(f, id, System.currentTimeMillis())?.let { s.dao.insert(it) } }
            sheets.forEach { b -> MadeRows.row(b, id, System.currentTimeMillis())?.let { s.dao.insert(it) }?.let { if (s.turn.onScreen) place.value = Place(id, it) } }
            signIn?.let { MadeRows.row(it, id, System.currentTimeMillis()) }?.let { s.dao.insert(it) }
            selfCards.values.forEach { c -> s.dao.insert(Message(conversationId = id, role = "system", content = c, createdAt = System.currentTimeMillis(), kind = SelfHelp.KIND)) }
            s.turn.told(some = !failed, whole = done != null, cut = fault != null || cut != null)
            remembered.forEach { s.dao.insert(Message(conversationId = id, role = "system", content = it, createdAt = System.currentTimeMillis(), kind = "memory")) }
            offers.distinctBy { AboutMe.flat(it.text) }.forEach { MadeRows.row(AgentEvent.MayRemember(it), id, System.currentTimeMillis())?.let { m -> s.dao.insert(m) } }
            plan?.let { q -> openPlan(id, ResearchPrep.cutWithoutSplit(q.trim(), 500), given = ResearchPrep.addresses(q)) }
            // Last, so it is the end of the thread and its Try again shows. An added answer has a card of its own, see [again].
            if (added != null) return
            if (fault != null) s.dao.insert(Fault.row(id, fault, partial = !nothingYet))
            else cut?.let { s.dao.insert(Fault.row(id, it, partial = true)) }
        }
    }

    /** One turn. [draw] is how many pictures to make, 0 for a chat turn. [from] is the waiting message this turn sends, if it came from the queue. [on] answers in place of the usual model, see [Spare]. */
    private suspend fun turn(s: Here, id: String, t: String, paths: List<String>, tag: String?, draw: Int, from: QueuedMessage? = null, on: JobPick? = null, jobs: List<Long> = emptyList()) {
        val dao = s.dao
        val tagged = on?.let { AnswerTag.also(it.model, it.server) }
        val c = Collect(s, id)
        val mine = mutableListOf<Long>()
        var back = false
        var fault: Throwable? = null
        // A temporary chat is never written down, so one that is killed is gone.
        val kept = if (s.temp) null else (if (tagged == null) Turns.keep(id, s.live) { c.cost.total } else Turns.keep(id, s.live, tagged) { c.cost.total })
        try {
            val now = from?.typedAt ?: System.currentTimeMillis()
            // Leaving the queue and entering the thread is one step, so a message is never in both or in neither.
            val taken = s.db.withTransaction {
                if (from != null && s.db.queue().delete(from.id) == 0) return@withTransaction false
                // One message per image; the last one carries the words. With Make a picture the words stand alone, since their tag says what to draw.
                val own = if (draw > 0) null else paths.lastOrNull()
                (if (draw > 0) paths else paths.dropLast(1)).forEach { mine += dao.insert(Message(conversationId = id, role = "user", content = "", createdAt = now, kind = "image", mediaPath = it)) }
                mine += dao.insert(Message(conversationId = id, role = "user", content = t, createdAt = now, kind = if (own != null) "image" else "text", mediaPath = own ?: tag))
                true
            }
            if (!taken) return
            if (jobs.isNotEmpty()) JobNotes.below(dao, id, jobs)
            if (!s.temp) app.caboose.actions.ActionsStore.runAnswered(s.db, id)
            touch(dao, id)
            s.live.value = LiveTurn(working = if (draw > 1) "Drawing $draw images" else if (draw == 1) "Drawing" else LiveTurn.THINKING)
            if (draw > 0) {
                val all = dao.messagesOnce(id)
                ImageChange.asked(all, all.indexOfFirst { it.id == mine.last() })?.let { picture(s, id, it); s.turn.end = End.Ready }
                return
            }
            if (t == Fault.GO_ON) c.broken = GoOn.broken(s.db, dao.messagesOnce(id))
            val lastUser = paths.lastOrNull()?.let { userImageMessage(t, Base64.encodeToString(app.caboose.vision.ImageMeta.strip(File(it).readBytes()), Base64.NO_WRAP)) }
            withContext(c.cost) {
                // One answer from somebody else leaves the chat as it was for the usual model.
                if (on != null) s.agent.run(id, dao.messagesOnce(id), null, useTools = true, model = on.model, action = Action.Second, server = on.server) { c.on(it) }
                else s.agent.run(id, dao.messagesOnce(id), lastUser, useTools = true) { c.on(it) }
            }
        } catch (e: CancellationException) {
            if (SystemStop.isIn(e)) fault = RhException(SystemStop.WHY)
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
                    // A chat that was deleted meanwhile has nothing left to wait for.
                    if (dao.conversation(id) != null) s.db.queue().insert(from ?: QueuedMessage(conversationId = id, content = t, photos = paths.joinToString("\n"), ref = tag, typedAt = System.currentTimeMillis()))
                } else {
                    c.store(added = tagged, fault = fault)
                    if (tagged != null && !(fault == null && c.cut == null)) AskAnother.end(id, tagged, fault, c.cut, some = !c.nothingYet, failed = c.failed, first = false) { true }?.let { dao.insert(it) }
                    if (fault == null && c.whole && on == null && !s.temp) { FolderOffers.think(ctx, s.db, id); app.caboose.shop.ShopOffer.think(ctx, s.db, id); app.caboose.shop.GiftOffers.think(ctx, s.db, id) }
                }
                kept?.cancelAndJoin(); Away.journal.done(id)
                s.live.value = null
                touch(dao, id)
            }
        }
    }

    // ----- the offline queue -----

    val offline: Boolean get() = GatewayLink.down(prefs.value, ModelJob.Chat)
    /** The result of a tap on Try again on the line above the box, kept to the server of that tap. */
    val awayRetry = MutableStateFlow(ChatRetry.Away)
    /** What TalkBack says after a tap that ends without a line change, such as no network. */
    val retrySaid = MutableSharedFlow<String>(extraBufferCapacity = 1)
    private var retryToken = 0L
    /** One check at a time: a tap during Trying does nothing, and any check running is joined, never restarted. */
    fun retryServer(app: AppVm) {
        val server = app.prefs.value.of(ModelJob.Chat).id
        val started = clock()
        val cur = awayRetry.value
        if (cur.step == ChatRetry.Step.Trying && cur.server == server) return
        val token = ++retryToken
        awayRetry.value = ChatRetry(ChatRetry.Step.Trying, server, started, started, token)
        viewModelScope.launch {
            app.awaitChatCheck()
            if (awayRetry.value.token != token) return@launch
            val now = clock()
            if (server != app.prefs.value.of(ModelJob.Chat).id || GatewayLink.of(server) != Link.Down) {
                if (awayRetry.value.token == token) awayRetry.value = ChatRetry.Away
                return@launch
            }
            val wait = ChatRetry.TRY_MS - (now - started)
            if (wait > 0) delay(wait)
            if (awayRetry.value.token != token) return@launch
            if (server != app.prefs.value.of(ModelJob.Chat).id || GatewayLink.of(server) != Link.Down) {
                if (awayRetry.value.token == token) awayRetry.value = ChatRetry.Away
                return@launch
            }
            val shownAt = clock()
            awayRetry.value = ChatRetry(ChatRetry.Step.StillAway, server, started, shownAt, token)
            if (!GatewayLink.network.value) retrySaid.tryEmit("No internet.")
            viewModelScope.launch {
                delay(ChatRetry.JUST_NOW_MS)
                if (awayRetry.value.token == token && awayRetry.value.step == ChatRetry.Step.StillAway) awayRetry.value = ChatRetry.Away
            }
        }
    }
    /** Drops a result that a sleep or a pause outlived; the wall clock decides, and the screen refreshes it on resume. */
    fun settleRetry() {
        val r = awayRetry.value
        val server = prefs.value.of(ModelJob.Chat).id
        val shown = r.shown(server, GatewayLink.of(server), clock())
        if (shown !== r) awayRetry.value = shown
    }
    private val store = MutableStateFlow(saved)
    /** Who could answer, or does, while the own computer that chats run on is away. */
    val spare: StateFlow<Spare.Now?> = combine(prefs.flow, Catalog.lists, GatewayLink.all, GatewayLink.network) { s, l, k, n -> Spare.now(s, l, k, n) }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    fun answerSpare(a: Spare.Ask, yes: Boolean) = prefs.update { Spare.answer(it, a, yes, Catalog.lists.value) }

    /** Every waiting message of the open store: all saved chats, or the one temporary chat, whose queue is in memory like the rest of it. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val queue: StateFlow<List<QueuedMessage>> = store.flatMapLatest { db -> db.queue().all().readsFrom(db) }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    /** The waiting message open for editing. It is not sent until the edit is done. */
    val editing = MutableStateFlow<Long?>(null)
    private val enqueueing = Mutex()
    private var moved = false

    init {
        // Android closed the app in the background: back to where it was.
        show(drafts.of(null)); val was = keep.get<String>("chat"); if (was != null) open(was) else keep.get<String>("about")?.let(::pickAbout)
        @OptIn(kotlinx.coroutines.FlowPreview::class)
        viewModelScope.launch { snapshotFlow { written() }.drop(1).debounce(400).collect { stash() } }
        // After a restart the app comes back to the chat that still has something to send.
        viewModelScope.launch { keep.get<String>("skill")?.let { id -> (SkillStart.find(ctx, id, "") as? SkillOpen.Ready)?.let { if (!moved && convId.value == null) skill.value = it.skill } } }
        viewModelScope.launch { saved.queue().first()?.let { if (!moved && temp == null && convId.value == null) open(it.conversationId) } }
        viewModelScope.launch {
            var seenNetwork = GatewayLink.network.value
            combine(GatewayLink.chat(), prefs.flow, GatewayLink.network) { l, s, n -> Triple(l.link, s.of(ModelJob.Chat).id, n) }
                .distinctUntilChanged()
                .collect { (link, server, network) ->
                    val netChanged = network != seenNetwork
                    seenNetwork = network
                    val r = awayRetry.value
                    if (r.step != ChatRetry.Step.Away && (netChanged || r.server != server || link == Link.Ok || link == Link.Refused || link == Link.Unknown)) awayRetry.value = ChatRetry.Away
                }
        }
    }

    private fun enqueue(s: Here, name: String, t: String, typed: String, attach: List<Attachment>, mode: String, tag: String?, title: String? = null, prepare: ((String) -> Unit)? = null, restore: Pair<String, List<Attachment>> = typed to attach): Boolean {
        if (queue.value.size >= SendQueue.MAX) { notice.tryEmit(SendQueue.FULL); return false }
        drafts.hold(attach.copies)
        viewModelScope.launch(Dispatchers.IO) {
            enqueueing.withLock {
                val paths = savePhotos(typed, attach, mode, s, restore = restore) ?: return@withLock
                val id = ensureConversation(s, title ?: name)
                prepare?.invoke(id)
                s.db.queue().insert(QueuedMessage(conversationId = id, content = t, photos = paths.joinToString("\n"), ref = tag, typedAt = System.currentTimeMillis()))
                touch(s.dao, id)
            }
        }
        return true
    }

    /** Sends what waits in the open chat, one at a time. Run it only while the chat is on screen: a turn may need an approval. */
    suspend fun runQueue() {
        while (true) {
            val (next, by) = combine(combine(GatewayLink.chat(), spare) { l, sp -> (l.link == Link.Ok) to (sp as? Spare.Use) }, queue, convId, live, editing) { (there, by), all, id, now, held ->
                if (!there && by == null || now != null) null
                else SendQueue.next(all.filter { it.conversationId == id }, held, System.currentTimeMillis())?.takeIf { there || Spare.reads(by!!.pick, it.photos.isNotBlank(), Catalog.lists.value) }?.let { it to by.takeUnless { there } }
            }.filterNotNull().first()
            idle()
            val s = here(); val seen = sendState()
            val row = s.db.queue().byId(next.id)
            if (row != null && !busy && convId.value == row.conversationId && editing.value != row.id && if (by == null) !offline else spare.value == by)
                Turns.start(s.turn) { turn(s, row.conversationId, row.content, row.photoPaths, row.ref, 0, row, by?.pick) }
            // Not now: the next try is when something it depends on has changed.
            else sendStates().first { it != seen }
            idle()
        }
    }

    /** Waits until the open chat has no answer on its way. Asked again and again, since another chat may be opened meanwhile. */
    /** What decides whether a waiting message can go now. A turn that starts or ends changes [live]. */
    private fun sendStates() = combine(listOf(queue, convId, editing, live, spare, prefs.flow, GatewayLink.all)) { it.toList() }
    private fun sendState() = listOf(queue.value, convId.value, editing.value, live.value, spare.value, prefs.value, GatewayLink.all.value)
    private suspend fun idle() { while (busy) withTimeoutOrNull(500) { turn.value.job?.join() } }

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
            val files = q.photoPaths + ChatFiles.texts(q.content).map { s.dir.resolve(it).path }
            val candidates = if (s.temp) emptySet() else PrivatePapers.hashesOf(ctx, files.map(::File), app.caboose.docs.DocMessage.bodies(q.content).values, s.db)
            files.forEach { File(it).delete() }
            if (!s.temp) PrivatePapers.prune(ctx, candidates, db = s.db)
            // A chat that never held anything else goes with its last waiting message.
            if (s.db.queue().countIn(q.conversationId) == 0 && s.dao.messagesOnce(q.conversationId).isEmpty()) {
                if (convId.value == q.conversationId) { convId.value = null; turn.value = Turn(s.temp) }
                s.dao.deleteConversation(q.conversationId)
            }
        }
    }

    fun sendAnyway(q: QueuedMessage) { val s = here(); viewModelScope.launch(Dispatchers.IO) { s.db.queue().agree(q.id) } }

    // ----- several takes of one image -----

    /** Image messages whose takes are being made now. A take marked as being made in any other message was cut off. */
    val drawing get() = Turns.drawing

    /** [s] is the chat the drawing is for. What is said of it goes there, whichever chat is open. */
    private fun maker(s: Here) = ImageMaker(
        prefs.value,
        ephemeral = s.temp,
        proxyUrl = if (s.temp) prefs.value.tempProxyUrl else "",
        note = { n -> s.live.update { it?.copy(working = "Drawing", note = n) } },
    )
    private fun now(s: Here, working: String, note: String = s.live.value?.note.orEmpty()) { s.live.value = LiveTurn(working = working, note = note) }

    /** Works out what [a] refers to, then draws it. */
    private suspend fun picture(s: Here, id: String, a: ImageAsk) = draw(s, id, maker(s).plan(a, prefs.value.chatModel) { now(s, it) })

    /** Asks once before the first picture that another server draws for a chat with a computer. */
    private suspend fun drawsThere(s: Here, id: String) {
        val now = prefs.value; val question = PictureServer.question(now) ?: return
        val g = AgentEvent.Gate(ToolStep("pictures", "image.generate", status = "waiting"), question, CompletableDeferred(), yes = PictureServer.YES)
        if (!Gates.ask(g, chatId = id, chatTitle = s.dao.conversation(id)?.title.orEmpty(), temporary = s.temp) { gate(s, g) }) throw RhException(PictureServer.refused(now))
        PictureServer.agreed(prefs)
    }

    private suspend fun draw(s: Here, id: String, r: Redraw) {
        drawsThere(s, id)
        now(s, (if (r.source != null) "Editing" else "Drawing") + if (r.n > 1) " ${r.n} images" else "", ImageChange.note(r.made).orEmpty())
        if (r.n <= 1) {
            val d = maker(s).one(r, prefs.value.chatModel)
            val f = s.dir.resolve("img_${System.currentTimeMillis()}.png"); f.writeBytes(d.bytes)
            s.dao.insert(Message(conversationId = id, role = "assistant", content = d.prompt, createdAt = System.currentTimeMillis(), kind = "image", mediaPath = f.absolutePath, model = d.model, made = ImageChange.encode(d.made))); return
        }
        val start = maker(s).seeds(r).map { Tile(seed = it) }
        val row = Message(conversationId = id, role = "assistant", content = r.prompt, createdAt = System.currentTimeMillis(), kind = "image", model = r.model, tiles = Tiles.encode(start), made = ImageChange.encode(r.made))
            .let { it.copy(id = s.dao.insert(it)) }
        val end = fill(s, row, start, start.indices.toList(), r.source, r.with)
        val why = Tiles.failure(end) ?: return
        s.dao.deleteMessage(row.id)
        maker(s).instead(r)?.let { draw(s, id, it); return }
        // Every edit was turned down, so another model changes it, or the server has none after all.
        if (r.source != null && why in NoEdits.all) draw(s, id, maker(s).without(r, prefs.value.chatModel))
        else throw if (why.startsWith(NoSeveral.START)) maker(s).refused(r) else RhException(why)
    }

    /** Makes the takes at [which], each as its own request, and stores every one as it ends. */
    private suspend fun fill(s: Here, m: Message, from: List<Tile>, which: List<Int>, source: Source?, with: List<Source> = emptyList()): List<Tile> {
        val lock = Mutex()
        var tiles = from.mapIndexed { i, t -> if (i in which) Tile(seed = t.seed) else t }
        suspend fun save(f: (List<Tile>) -> List<Tile>) = lock.withLock { tiles = f(tiles); s.dao.setTiles(m.id, Tiles.encode(tiles)) }
        // After Images moved, the new server may not list the model that drew the others.
        val now = use(ModelJob.Images); val listed = Catalog.lists.value[now.server.id]?.models.orEmpty()
        val old = m.model?.substringAfterLast(", ")
        val model = old?.takeIf { o -> listed.isEmpty() || listed.any { it.id == o && (source != null || it.needsPicture != true) } } ?: now.model
        if (old != null && model != old) s.dao.update(m.copy(model = "${m.model}, $model"))
        val r = Redraw(m.content, model, from.size, ImageChange.decode(m.made) ?: Made(), source, with)
        drawing.update { it + m.id }
        try {
            save { it }
            coroutineScope {
                which.forEach { i ->
                    launch {
                        val made = try {
                            val f = s.dir.resolve("img_${System.nanoTime()}_$i.png")
                            f.writeBytes(maker(s).bytes(r, from[i].seed))
                            Tile(Tile.READY, f.absolutePath, seed = from[i].seed)
                        } catch (e: CancellationException) { throw e
                        } catch (e: Exception) { Tile(Tile.FAILED, why = e.told("Could not draw that.").take(120), seed = from[i].seed) }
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
        Turns.start(s.turn) {
            now(s, "Drawing image ${i + 1}")
            try {
                val all = s.dao.messagesOnce(m.conversationId)
                val now = all.firstOrNull { it.id == m.id } ?: return@start
                drawsThere(s, m.conversationId)
                val made = ImageChange.decode(now.made)
                fill(s, now, Tiles.settle(Tiles.decode(now.tiles)), listOf(i), editSource(all, made), used(all, made))
            } catch (e: RhException) { notice.tryEmit(e.told("Could not draw that."))
            } finally { s.live.value = null }
        }
    }

    /** Draws the image of [m] again as a new message at the end. Nothing before it is touched, also when it fails. */
    fun drawAgain(m: Message) {
        if (busy) { notice.tryEmit("Wait for this reply to end, then try again."); return }
        if (needsGateway(ModelJob.Images)) return
        val now = Jobs.use(prefs.value, ModelJob.Images) ?: return
        val r = Tiles.again(m.copy(model = m.model?.substringAfterLast(", ")), Catalog.lists.value[now.server.id]?.models.orEmpty(), now.model) ?: return
        redraw(m.conversationId, null) { s, id ->
            val all = s.dao.messagesOnce(id); val from = editSource(all, r.made); val with = used(all, r.made)
            if (with.isNotEmpty() && from != null) { val m = maker(s); return@redraw draw(s, id, m.with(r.copy(source = from, model = m.editor(r.model)?.id ?: r.model), with)) }
            draw(s, id, if (r.made.how == Made.EDITED && from == null) r.copy(made = r.made.copy(how = Made.REDRAWN), model = maker(s).drawer(r.model)) else r.copy(source = from, model = from?.let { maker(s).editor(r.model)?.id } ?: r.model))
        }
    }

    /** The picture an edited image is edited from, null for one drawn from words. */
    private fun editSource(all: List<Message>, made: Made?): Source? = if (made?.how == Made.EDITED) ImageChange.source(all, made) else null

    /** The pictures that were only used for that edit. Fails when one of all of them is no longer in the chat: without it another picture would come. */
    private fun used(all: List<Message>, made: Made?): List<Source> =
        if (made?.how != Made.EDITED || made.with.isEmpty()) emptyList() else ImageChange.used(all, made)?.takeIf { ImageChange.source(all, made) != null } ?: throw RhException(ImageChange.GONE_FROM)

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
        Turns.start(s.turn) {
            now(s, "Drawing")
            try { make(s, id); s.turn.end = End.Ready; card?.let { s.dao.deleteMessage(it.id) } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val why = e.told("Could not draw that.")
                if (card == null) notice.tryEmit("Could not draw it again. " + why.take(120))
                else { s.dao.deleteMessage(card.id); s.dao.insert(card.copy(id = 0, content = why, createdAt = System.currentTimeMillis(), mediaPath = Fault.row(id, e, false).mediaPath)) }
            } finally { withContext(NonCancellable) { s.live.value = null; touch(s.dao, id) } }
        }
    }

    /** Puts the prompt of an image back in the composer, with Make a picture picked. Nothing is sent. */
    fun editPrompt(m: Message) {
        // A whole prompt is a new picture, so nothing is marked for a change.
        tapped.value = null; away.value = ImageChange.latest(messages.value)?.path
        draft.value = m.content; mode.value = "Image"; ComposerFocus.wanted.value = true
    }

    // ----- the image a message would change -----

    /** The path of the picture the user picked with Change, and of the newest one when the user took it away. */
    private val tapped = mutableStateOf<String?>(null)
    private val away = mutableStateOf<String?>(null)

    /** The picture the chip above the text box shows. Sending it uses the same one. */
    fun changing(all: List<Message>): Source? = ImageChange.chip(all, tapped.value, away.value)
    fun change(path: String) { tapped.value = path; turn(null); mode.value = "Image"; ComposerFocus.wanted.value = true }
    fun dropChange() { tapped.value = null; away.value = ImageChange.latest(messages.value)?.path }

    /** Makes the photo at [at] among those attached the one that is changed, or the picture of the chat again with null. */
    fun turn(at: Int?) { var i = 0; attached.value = attached.value.map { if (it is Attachment.Image) it.copy(turned = i++ == at) else it } }

    /** How many pictures the model takes that would change [from], or a photo with null, that one included. 0 when the server cannot change any. Asked without sending one. */
    suspend fun picturesTaken(from: Source?): Int {
        val isTemp = temp != null
        val proxyUrl = if (isTemp) prefs.value.tempProxyUrl else ""
        return withContext(Dispatchers.Default) { try { ImageMaker(prefs.value, ephemeral = isTemp, proxyUrl = proxyUrl).most(from?.model) } catch (_: RhException) { 0 } }
    }

    // ----- another answer -----

    /** Answers the turn of [o] again with a model that the person picked, on any of their servers, and adds that answer at the end. The chat's session and summary are not touched. [reads] says how much that reads. */
    fun askAnother(o: AskAnother.Offer, c: AskAnother.Choice, reads: String = "") {
        if (busy) return
        if (GatewayLink.of(c.server) == Link.Down) { notice.tryEmit(SendQueue.needs(c.on)); return }
        if (temp == null) prefs.update { it.copy(lastAsked = c.pick) }
        again(o.answer, c.model, c.server, AnswerTag.also(c.model, c.server), listOf("Asking ${AskAnother.who(prefs.value, c)}.", reads).filter { it.isNotEmpty() }.joinToString(" ").let { if (reads.isEmpty()) it.dropLast(1) else it })
    }

    /** Asks for the added answer that [card] is about once more, in its place. The first answer stays. */
    private fun retry(card: Message, tag: String) {
        val to = AnswerTag.added(tag) ?: return
        val on = AnswerTag.server(tag) ?: prefs.value.pick(ModelJob.Chat).server
        val server = prefs.value.server(on) ?: return
        askAnother(AskAnother.Offer(card, false, emptySet()), AskAnother.Choice(on, to, prefs.value.label(server)))
    }

    /** [answer] is the one above the new answer, or a card about an added one. */
    private fun again(answer: Message, to: String, server: String?, tag: String, working: String) {
        val s = here(); val id = answer.conversationId
        Turns.start(s.turn) {
            val all = s.dao.messagesOnce(id)
            val u = all.subList(0, all.indexOfFirst { it.id == answer.id }.coerceAtLeast(0)).indexOfLast { it.role == "user" }
            if (u < 0) return@start
            if ((s.dao.conversation(id)?.summaryUpTo ?: 0) >= all[u].id) { notice.tryEmit("That message is already summarized. Ask it again."); return@start }
            val c = Collect(s, id)
            s.live.value = LiveTurn(working = working)
            val old = AskAnother.stale(all, answer, tag)
            old.forEach { s.dao.deleteMessage(it.id) }
            val first = AskAnother.answered(all - old.toSet())
            val kept = if (s.temp) null else Turns.keep(id, s.live, tag) { c.cost.total }
            val called = AskAnother.named(to, prefs.value.server(server.orEmpty())?.name.orEmpty())
            var fault: Throwable? = null; var stopped = false
            // Most lists do not say how long a start takes, so this only says what may be going on. A server that is known to load says it itself.
            val slow = launch { delay(SLOW_MS); s.live.update { l -> if (l?.onlyWorking == true && l.working == working) l.copy(working = "Waiting for $called. It may still be starting.") else l } }
            try {
                withContext(c.cost) { s.agent.run(id, all.subList(0, u + 1), null, useTools = true, model = to, action = Action.Second, server = server) { c.on(it) } }
            } catch (e: CancellationException) {
                if (SystemStop.isIn(e)) fault = RhException(SystemStop.WHY) else stopped = true
                throw e
            } catch (e: Exception) {
                if (e is Unreachable) GatewayLink.down(e)
                fault = e
            } finally {
                slow.cancel()
                withContext(NonCancellable) {
                    c.store(added = tag, fault = fault)
                    if (!stopped) {
                        val card = AskAnother.end(id, tag, fault, c.cut, some = !c.nothingYet, failed = c.failed, first = first, called = called) { Turns.away(s.turn).first() }
                        if (card != null) s.dao.insert(card) else if (c.failed) notice.tryEmit(AskAnother.failed(called, fault?.told("The connection was lost."), first))
                    }
                    kept?.cancelAndJoin(); Away.journal.done(id)
                    s.live.value = null; touch(s.dao, id)
                }
            }
        }
    }

    private suspend fun touch(dao: ChatDao, id: String) { dao.conversation(id)?.let { dao.upsert(it.copy(updatedAt = System.currentTimeMillis())) } }

    private suspend fun gate(s: Here, g: AgentEvent.Gate) {
        s.live.update { (it ?: LiveTurn()).copy(gate = GateReq(g.step, g.summary, g.decide, g.tool, g.yes, g.card, g.saves, g.own, g.work, g.secret, call = g.call)) }
        g.decide.invokeOnCompletion { s.live.update { l -> if (l?.gate?.decide === g.decide) l.copy(gate = null) else l } }
        if (!s.turn.onScreen) Away.ask(g, Turns.away(s.turn), s.turn.chat, s.temp)
    }

    fun resolveGate(allow: Boolean, always: Boolean = false) {
        val live = turn.value.live; val g = live.value?.gate
        // A day that is in doubt is picked first, whatever asks. From the yes on the card stays as it is.
        if (allow && (g?.card?.let { it.add() == null } == true || g?.secret?.ready == false)) return
        if (!allow) g?.card?.close()
        if (g != null && allow && always) rememberApproval(prefs, g)
        g?.decide?.complete(allow); live.update { it?.copy(gate = null) }
    }

    /** Re-runs the chat from the user message at or before [m], dropping everything after it. */
    /** [alone]: of several pictures for a change only the one that is changed goes along. */
    fun regenerateFrom(m: Message, alone: Boolean = false) {
        val id = convId.value ?: return
        if (busy) return
        Fault.asked(m)?.let { return retry(m, it) }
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
            ImageChange.asked(msgs, u)?.let { if (alone) it.copy(with = emptyList()) else it }?.let { a -> redraw(id, m.takeIf { it.kind == "error" }) { s, c -> picture(s, c, a) }; return@launch }
            val asked = onceMore(msgs, u) ?: return@launch
            DocAgain.put(id, msgs.drop(u + 1).takeWhile { it.role != "user" }.mapNotNull { DocCard.of(it)?.doc })
            // A job at a computer goes on whatever the answer says, and its card is the only place for its Undo.
            // What was noted about somebody of Your people stays noted, so its card and Undo stay too. A card of this very message stays as it is, so nothing is noted twice or against an Undo.
            val (jobs, old) = msgs.drop(asked.first).partition { x -> x.kind == JobNote.KIND || PeopleCard.of(x.content)?.let { it.state == PeopleCard.KEPT || it.message == msgs[u].id } == true }
            jobs.forEach { j -> PeopleCard.of(j.content)?.takeIf { it.message == msgs[u].id }?.let { dao.update(j.copy(content = it.copy(message = PeopleCard.NEWEST).text())) } }
            jobs.forEach { j -> JobNote.of(j.content)?.let { JobRun.handed -= it.work } }
            old.forEach { if (it.kind == ResearchJob.KIND) ResearchWorker.cancel(ctx, it.id); dao.deleteMessage(it.id) }
            send(asked.text, asked.photos, asked.mode, ref = msgs[u].mediaPath?.takeIf { it.startsWith("ui:") }, jobs = jobs.map { it.id })
        }
    }

    /** What is sent when the question at [first] is asked once more. */
    private class Asked(val first: Int, val text: String, val photos: List<Attachment.Image>, val mode: String)
    /** The question whose words are in [msgs] at [u], or null when it says why that cannot be asked again. */
    private fun onceMore(msgs: List<Message>, u: Int): Asked? {
        var first = u
        while (first > 0 && msgs[first - 1].let { it.role == "user" && it.kind == "image" && it.content.isEmpty() }) first--
        val atts = msgs.subList(first, u + 1).mapNotNull { x -> x.mediaPath?.takeIf { x.kind == "image" && it != ChatFiles.DELETED }?.let { Attachment.Image(Uri.fromFile(File(it)), "image") } }
        // The old answer is dropped below, so a message that cannot be sent again must be left as it is.
        if (atts.any { it.uri.path?.let(::File)?.exists() != true }) { notice.tryEmit("A photo of that message is no longer on this phone, so it cannot be asked again."); return null }
        val text = msgs[u].content
        if (text.isBlank() && atts.isEmpty()) { notice.tryEmit("The picture of that message was deleted, so it cannot be asked again."); return null }
        val mode = when (Modes.of(msgs[u].mediaPath)) { Modes.SEARCH -> "Search"; Modes.PHONE -> "Phone"; else -> "Text" }
        return Asked(first, text, atts, mode)
    }

    /** **Try again** on the card of a website. Its answer is made anew, and once the chat went on, the same question is asked at the end and nothing is dropped. */
    fun lookAgain(m: Message) {
        val id = convId.value ?: return
        if (busy) return
        val dao = dao
        viewModelScope.launch {
            val msgs = dao.messagesOnce(id); val at = msgs.indexOfFirst { it.id == m.id }
            if (at < 0) return@launch
            if (msgs.drop(at).none { it.role == "user" }) { regenerateFrom(m); return@launch }
            val asked = onceMore(msgs, msgs.subList(0, at).indexOfLast { it.role == "user" }.also { if (it < 0) return@launch }) ?: return@launch
            if (send(asked.text, asked.photos, asked.mode)) dao.deleteMessage(m.id)
        }
    }

    fun regenerate(alone: Boolean = false) { messages.value.lastOrNull { it.role == "assistant" }?.let { regenerateFrom(it, alone) } }

    /** Takes back an `app_change` from its receipt and updates the receipt in place. */
    fun undoChange(m: Message?, step: ToolStep) {
        val u = app.caboose.agent.SelfHelp.readUndo(step.undo) ?: return
        val s = here()
        viewModelScope.launch {
            val said = app.caboose.agent.SelfHelpApp.undo(ctx, u)
            if (said == null) { notice.tryEmit(app.caboose.cards.FactCards.SINCE); return@launch }
            val ended = step.copy(undo = "", result = said)
            if (m != null) {
                val list = m.toolJson?.let { runCatching { Json.decodeFromString<List<ToolStep>>(it) }.getOrNull() }.orEmpty().map { if (it.id == step.id) ended else it }
                val updated = m.copy(toolJson = SavedSteps.encode(list))
                withContext(Dispatchers.IO) { s.dao.update(updated) }
                answerAnew(s.db, updated, step.id, "The user undid this change. $said")
            }
            s.turn.live.update { lt -> lt?.let { l -> l.copy(steps = l.steps.map { if (it.id == step.id) ended else it }) } }
            notice.tryEmit(said)
        }
    }

    /** The person changed the card of step [at] under [m]. The next message tells the model, see [app.caboose.remind.ReminderChange.tail]: what it read before stays as it was. */
    fun changeCard(m: Message, at: Int, card: FactCard) {
        val s = here()
        viewModelScope.launch(Dispatchers.IO) {
            val now = s.dao.messagesOnce(m.conversationId).firstOrNull { it.id == m.id } ?: return@launch
            s.dao.update(now.copy(toolJson = SavedSteps.encode(CardsAside.steps(now.toolJson).mapIndexed { i, x -> if (i == at) x.copy(card = card) else x })))
        }
    }

    /** Set up on the card of [step] under [m]. The card keeps what it added, so that Undo takes out nothing else. */
    fun setUpFromLink(m: Message, step: ToolStep): kotlinx.coroutines.Job {
        val s = here()
        return viewModelScope.launch(Dispatchers.IO) {
            app.caboose.skills.SetUpDesk.setUp(ctx, step.setup ?: return@launch) { made ->
                val now = s.dao.messagesOnce(m.conversationId).firstOrNull { it.id == m.id } ?: return@setUp
                SavedSteps.setUp(now.toolJson, step.id, made)?.let { s.dao.update(now.copy(toolJson = it)) }
            }
        }
    }

    /** Asks again for a call the user skipped, then updates the receipt in place. */
    fun askAgain(m: Message, step: ToolStep) {
        oneStep(m.conversationId, step) { s, now ->
            val ended = CutStep.again(step, now)
            val list = m.toolJson?.let { runCatching { Json.decodeFromString<List<ToolStep>>(it) }.getOrNull() }.orEmpty().map { if (it.id == step.id && it.status == step.status) ended else it }
            s.dao.update(m.copy(toolJson = SavedSteps.encode(list)))
            // The model has read that nobody knows. Now it is known.
            if (step.status == CutStep.UNSURE && ended !== step) answerAnew(s.db, m, step.id, ended.result)
        }
    }

    /** Opens a stopped scheduled run's chat and asks again for the step that waited for an OK. */
    fun goOnRun(convId: String) {
        open(convId)
        viewModelScope.launch {
            val msgs = saved.dao().messagesOnce(convId)
            for (m in msgs.asReversed()) {
                val steps = m.toolJson?.let { runCatching { Json.decodeFromString<List<ToolStep>>(it) }.getOrNull() }.orEmpty()
                val waiting = SavedSteps.waiting(steps)
                if (waiting.isEmpty()) continue
                // As under its receipt, a call that lost a value is not made again.
                val step = waiting.lastOrNull(KeepRules::whole)
                if (step != null) askAgain(m, step) else notice.tryEmit("A code, password or link of this step was not kept, so it cannot be asked again.")
                return@launch
            }
        }
    }

    /** Runs one call of a tool without a model. It asks as any other. False while something else runs. */
    private fun oneStep(chat: String, step: ToolStep, then: suspend (Here, ToolStep) -> Unit): Boolean {
        if (busy) return false
        val s = here()
        Turns.start(s.turn) {
            try {
                s.live.value = LiveTurn()
                val ended = s.agent.rerun(step, chat) { ev ->
                    if (ev is AgentEvent.Gate) gate(s, ev) else if (ev is AgentEvent.Working) s.live.value = LiveTurn(working = ev.text) else MadeRows.row(ev, chat, System.currentTimeMillis())?.let { s.dao.insert(it) }
                }
                then(s, ended)
            } finally { withContext(NonCancellable) { s.live.value = null } }
        }
        return true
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
        val given = ResearchPrep.addresses(question)
        val q = ResearchPrep.cutWithoutSplit(question.trim(), 500)
        if (q.isEmpty() || temp != null) return
        val s = here()
        viewModelScope.launch(Dispatchers.IO) {
            val id = ensureConversation(s, q)
            val now = System.currentTimeMillis()
            research.insert(Message(conversationId = id, role = "user", content = q, createdAt = now))
            touch(research, id)
            openPlan(id, q, given = given)
        }
    }

    /** Puts the card in the chat and fills it in beside whatever runs. */
    private suspend fun openPlan(id: String, q: String, forcedDepth: ResearchDepth? = null, given: List<String> = emptyList(), answers: String = "") {
        val now = System.currentTimeMillis()
        val run = ResearchRun(
            question = q,
            status = ResearchRun.PREP,
            stage = "Checking the question",
            startedAt = now,
            depth = forcedDepth?.key ?: ResearchDepth.Normal.key,
            depthChosen = forcedDepth != null,
            given = given,
            answers = answers,
        )
        val m = Message(conversationId = id, role = "system", content = ResearchJob.encode(run), createdAt = now, kind = ResearchJob.KIND)
        val row = m.copy(id = research.insert(m))
        viewModelScope.launch(Dispatchers.IO) { prepare(row, askFirst = forcedDepth == null) }
    }

    /** One short call to see if the question is clear; then the plan. A failed call goes straight to a plan from the question. */
    private suspend fun prepare(m: Message, askFirst: Boolean) {
        val j = ResearchJob.decode(m.content) ?: return
        val s = prefs.value
        val used = Jobs.research(s)
        val model = used.model
        suspend fun save(n: ResearchRun) = research.update(m.copy(content = ResearchJob.encode(n)))
        try {
            ResearchGiven.forgetFailures()
            val given = try {
                ResearchPrep.readGiven(j.question, j.answers, given = ResearchJob.givenAddresses(j))
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) { GivenPages(emptyList(), emptyList()) }
            if (askFirst) {
                val qs = runCatching { ResearchPrep.clarify(s, j.question, model) }.getOrDefault(emptyList())
                if (qs.isNotEmpty()) { save(j.copy(status = ResearchRun.CLARIFY, stage = "", questions = qs)); return }
            }
            save(j.copy(status = ResearchRun.PREP, stage = "Drafting the plan", startedAt = System.currentTimeMillis()))
            val words = j.question.lowercase().split(Regex("\\W+")).filter { it.length >= 4 }.toSet()
            val mems = if (s.aboutOff) emptyList() else runCatching { dao.memoriesOnce().filter { !it.never && !app.caboose.agent.AboutMe.packs(it) } }.getOrDefault(emptyList())
            val relevant = mems.filter { mem -> words.any { w -> w in mem.text.lowercase() } }
            val memNote = relevant.take(2).joinToString(", ") { it.text.trim().take(60) }.take(120)
            val d = ResearchPrep.draftDeep(s, ResearchJob.asked(j), memNote, given.pages, given.failed)
            val depth = if (j.depthChosen) j.parsedDepth else ResearchDepth.defaultFor(d.lines.size)
            val listModel = Catalog.lists.value[used.server.id]?.models?.firstOrNull { it.id == model }
            val deepModel = listModel?.searches == true
            val lineStates = d.lines.mapIndexed { i, l -> ResearchLineState("L${i + 1}", l.question, l.avenues) }
            save(j.copy(
                status = ResearchRun.PLAN,
                stage = "",
                subs = d.lines.map { it.question },
                lines = lineStates,
                perspectives = d.perspectives,
                forYou = d.forYou,
                expected = d.expected,
                planFallback = d.fallback,
                depth = depth.key,
                deepModel = deepModel,
                priceNote = depth.priceEstimate(listModel?.price),
                paidBy = Prefs.get(ctx).value.searchKind.takeIf { it.billed }?.label.orEmpty(),
            ))
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) { save(j.copy(status = ResearchRun.FAILED, stage = "", reason = e.told("Caboose could not make a plan for this question. Try again, or ask it another way.").take(120))) }
    }

    /** The user's answers, or an empty string to skip the questions. The plan is drafted from them. */
    fun answerResearch(m: Message, answers: String) {
        val j = ResearchJob.decode(m.content)?.takeIf { it.status == ResearchRun.CLARIFY } ?: return
        val given = (j.given + ResearchPrep.addresses(answers)).distinctBy { Citations.key(it) }.take(3)
        viewModelScope.launch(Dispatchers.IO) { prepare(m.copy(content = ResearchJob.encode(j.copy(answers = answers.trim(), given = given, status = ResearchRun.PREP))), askFirst = false) }
    }

    /** The user's edit of the plan: the sub-questions that will be searched. */
    fun editResearch(m: Message, subs: List<String>) {
        val j = ResearchJob.decode(m.content)?.takeIf { it.status == ResearchRun.PLAN } ?: return
        val max = j.parsedDepth.maxLines
        val clean = subs.map { it.trim().take(200) }.filter { it.length >= 3 }.distinct().take(max)
        if (clean.isEmpty()) return
        val existingByQ = j.lines.associateBy { it.question.lowercase() }
        val nextLines = clean.mapIndexed { i, q ->
            existingByQ[q.lowercase()]?.copy(id = "L${i + 1}") ?: ResearchLineState("L${i + 1}", q, ResearchPrep.defaultAvenues(q))
        }
        val nextDepth = if (j.depthChosen) j.parsedDepth else ResearchDepth.defaultFor(clean.size)
        val used = Jobs.research(prefs.value)
        val listModel = Catalog.lists.value[used.server.id]?.models?.firstOrNull { it.id == used.model }
        viewModelScope.launch(Dispatchers.IO) {
            research.update(m.copy(content = ResearchJob.encode(j.copy(subs = clean, lines = nextLines, depth = nextDepth.key, priceNote = nextDepth.priceEstimate(listModel?.price)))))
        }
    }

    fun setResearchDepth(m: Message, depth: ResearchDepth) {
        val j = ResearchJob.decode(m.content)?.takeIf { it.status == ResearchRun.PLAN } ?: return
        val used = Jobs.research(prefs.value)
        val listModel = Catalog.lists.value[used.server.id]?.models?.firstOrNull { it.id == used.model }
        val nextSubs = j.subs.take(depth.maxLines)
        val nextLines = j.lines.take(depth.maxLines)
        viewModelScope.launch(Dispatchers.IO) {
            research.update(m.copy(content = ResearchJob.encode(j.copy(depth = depth.key, depthChosen = true, subs = nextSubs, lines = nextLines, priceNote = depth.priceEstimate(listModel?.price)))))
        }
    }

    fun stopResearchLine(stopKey: String) {
        ResearchLines.stop(stopKey)
    }

    fun runResearchDeeper(question: String, depth: ResearchDepth, given: List<String> = emptyList(), answers: String = "") {
        val id = conv.value?.id ?: return
        if (temp != null) return
        val addresses = if (given.isNotEmpty()) given else ResearchPrep.addresses(question)
        viewModelScope.launch(Dispatchers.IO) {
            openPlan(id, question, forcedDepth = depth, given = addresses, answers = answers)
        }
    }

    /** Start is the approval. It works only from an approved plan, or reruns a stopped or failed one. */
    fun startResearch(m: Message) {
        val j = ResearchJob.decode(m.content) ?: return
        if (temp != null) return
        if (j.active || j.status == ResearchRun.PREP || j.status == ResearchRun.CLARIFY) return
        viewModelScope.launch(Dispatchers.IO) {
            if (j.subs.isEmpty() && !j.planFallback) { prepare(m.copy(content = ResearchJob.encode(j.copy(status = ResearchRun.PREP, startedAt = System.currentTimeMillis()))), askFirst = false); return@launch }
            if (j.status == ResearchRun.FAILED || j.status == ResearchRun.STOPPED || j.status == ResearchRun.DONE) ResearchGiven.forgetFailures()
            research.update(m.copy(content = ResearchJob.encode(j.copy(status = ResearchRun.QUEUED, stage = "Waiting to start", startedAt = System.currentTimeMillis(), endedAt = 0, reason = "", refusals = 0, checkedClaims = 0, disagreements = 0, light = false, lightReasons = emptyList()))))
            ResearchWorker.forget(ctx, m.id)
            ResearchWorker.enqueue(ctx, m.conversationId, m.id, "")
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

    /** Make a clip: the typed text goes straight to the speech model. No chat model is called. */
    fun makeAudio(text: String) {
        val t = text.trim()
        if (t.isEmpty() || t.length > AudioStore.MAX_CHARS) return
        val dao = dao; val clips = temp?.files; val s = here()
        viewModelScope.launch(Dispatchers.IO) {
            val id = ensureConversation(s, t)
            val m = Message(conversationId = id, role = "user", content = t, createdAt = System.currentTimeMillis(), kind = "audio", mediaPath = AudioStore.MAKING)
            produce(dao, clips, m.copy(id = dao.insert(m)))
            touch(dao, id)
        }
    }

    fun remakeAudio(m: Message) {
        if (ReadOut.of(m) != null) { readOut(m, null); return }
        val dao = dao; val clips = temp?.files; viewModelScope.launch(Dispatchers.IO) { produce(dao, clips, m) }
    }

    /** Keeps an answer as sound: the same card as when the model reads one out. */
    fun keepAsAudio(answer: Message) = readOut(null, answer)

    /**
     * Reads a source out into a new file and plays it. [m] is the card of an earlier reading, which gets the new file. Without it a card
     * is made for [answer].
     */
    private fun readOut(m: Message?, answer: Message?) {
        val s = here(); val clips = temp?.files
        val sw = if (s.temp) temp?.privacy?.switches?.value ?: TempChatPrivacy.forChat(prefs.value) else null
        viewModelScope.launch(Dispatchers.IO) {
            val chat = m?.conversationId ?: answer?.conversationId ?: return@launch
            val env = ToolEnv(ctx, s.db, prefs, {}, chat = chat, temporary = s.temp, tempDir = clips?.dir, tempSwitches = sw)
            try {
                if (WhoSpeaks.now(prefs.value).isEmpty()) { notice.tryEmit("Neither your server nor this phone has a voice."); return@launch }
                val w = if (answer != null) ReadOut.words(answer).let { x -> CardsAside.aloud(answer, CardsAside.look(ctx)).let { r -> if (r.isEmpty()) x else ReadOut.Words(x.title, x.text + "\n\n" + r, x.source) } } else ReadOut.words(ReadOut.of(m!!)!!, env)
                val f = ReadOut.file(env)
                m?.mediaPath?.takeIf { it.startsWith("/") }?.let { Listen.end(ctx, it); File(it).delete(); AudioStore.making(it).delete() }
                val row = m?.copy(mediaPath = f.path, content = w.title, made = ReadOut.note(w.source, w.cardLine)) ?: Message(conversationId = chat, role = "assistant", content = w.title, createdAt = System.currentTimeMillis(), kind = "audio", mediaPath = f.path, made = ReadOut.note(w.source, w.cardLine))
                ReadOut.begin(env, w, f, chat.takeIf { !s.temp })
                if (m != null) s.dao.update(row) else { s.dao.insert(row); touch(s.dao, chat) }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { if (e is Unreachable) GatewayLink.down(e); notice.tryEmit(e.message ?: ReadAloud.UNREADABLE) }
        }
    }

    private suspend fun produce(dao: ChatDao, clips: TempChat.Files?, m: Message) {
        making.update { it + m.id }
        dao.update(m.copy(mediaPath = AudioStore.MAKING))
        try {
            val s = prefs.value; val model = use(ModelJob.Tts).model
            val made = ReadAloud.clip(m.content, s.ttsVoice, { IcuNumbers.of(ctx, it) }) { Voices.speech(prefs, it, model) }
            val (pcm, rate) = made.sound
            // A temporary chat's clips live in its own folder, which is deleted with it, and are not part of the shared audio cache.
            val clip = clips?.file("clip", AudioStore.KEPT)?.let { AudioStore.keep(it, pcm, rate) } ?: AudioStore.write(ctx, pcm, rate)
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

    /** Keeps the words of [m] in About me, where they count always, and leaves a note in the thread. */
    fun saveToMemory(m: Message) {
        if (temp != null) { notice.tryEmit("A temporary chat saves nothing."); return }
        if (prefs.value.aboutOff) { notice.tryEmit("About me is off. Turn it on under Chats, About me."); return }
        viewModelScope.launch(Dispatchers.IO) {
            val t = splitDocs(m.content).first.trim().replace(Regex("\\s+"), " ").take(280)
            if (t.isBlank()) { notice.tryEmit("Nothing to save."); return@launch }
            val dup = dao.memoriesOnce().firstOrNull { it.text.equals(t, true) }
            if (dup != null && !dup.never) {
                if (!dup.pinned) dao.update(dup.copy(pinned = true))
                notice.tryEmit("Already in About me."); return@launch
            }
            // The person asks for it, so it is no longer turned down.
            if (dup != null) dao.update(dup.copy(pinned = true, never = false, neverAt = 0))
            else dao.insert(Memory(text = t, source = "you", pinned = true, createdAt = System.currentTimeMillis(), chat = m.conversationId))
            dao.insert(Message(conversationId = m.conversationId, role = "system", content = t, createdAt = System.currentTimeMillis(), kind = "memory"))
        }
    }

    fun undoMemory(m: Message) {
        viewModelScope.launch(Dispatchers.IO) { app.caboose.agent.AboutDesk(ctx).undo(m.content, m.conversationId); dao.deleteMessage(m.id) }
    }

    /** What the person says to **Remember this?**. Kept, it is the same note with **Undo** as any other. */
    fun answerOffer(m: Message, keep: Boolean) {
        val o = MemoryOffer.of(m) ?: return
        viewModelScope.launch(Dispatchers.IO) {
            if (!keep) { dao.update(m.copy(content = o.copy(state = MemoryOffer.NO).encode())); return@launch }
            if (app.caboose.agent.AboutDesk(ctx).keep(o, m.conversationId)) dao.update(m.copy(content = o.text, kind = "memory")) else notice.tryEmit("About me is off. Turn it on under Chats, About me.")
        }
    }

    /** True while **Keep track of this** can lead to a folder, see [keepTrack]. */
    fun tracks() = app.caboose.folders.FolderDesk.offered(ctx)

    /** Finds the matter that the open chat is about and puts the card of a folder in the chat, the same that asking for it by words leads to. */
    fun keepTrack() = track("Reading this chat", "Nothing to keep track of was found. Say what it is, like: Keep track of my laptop repair.") { work, lines, said -> work.from(lines, said) }

    /** The same from the line under an answer, see [FolderOffers]. It begins with the mail that the line is about, so it finds the same matter. */
    fun keepTrack(l: FolderOffers.Line) {
        val id = convId.value ?: return
        track("Reading the mail", "That mail is no longer there.") { work, lines, said -> work.mail(l.mail)?.let { (account, mail) -> work.from(account, mail, lines, said) }?.also { FolderOffers.done(ctx, id) } }
    }

    private fun track(first: String, none: String, find: suspend (app.caboose.folders.FolderWork, List<app.caboose.folders.ChatLine>, suspend (String) -> Unit) -> Long?) {
        val id = convId.value ?: return
        if (temp != null || busy || needsGateway()) return
        val s = here(); warmUp.stop()
        s.live.value = LiveTurn(working = first)
        Turns.start(s.turn) {
            try {
                val desk = app.caboose.folders.FolderDesk
                val found = withContext(Dispatchers.IO) { find(desk.work(ctx), FolderTool.lines(s.dao.messagesOnce(id))) { line -> s.live.update { (it ?: LiveTurn()).copy(working = line) } } }
                val f = found?.let { desk.dao(ctx).one(it) }
                if (f == null) notice.tryEmit(none)
                else { MadeRows.row(AgentEvent.Offer(FolderTool.card(f)), id, System.currentTimeMillis())?.let { s.dao.insert(it) }; touch(s.dao, id) }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { if (e is Unreachable) GatewayLink.down(e); notice.tryEmit(app.caboose.folders.FolderDesk.why(e)) }
            finally { s.live.value = null }
        }
    }

    /** Takes back what the card [m] says was noted or changed in a folder. The next turn reads that it is not in there. */
    fun undoNote(m: Message) {
        val s = here(); val call = m.made
        viewModelScope.launch(Dispatchers.IO) {
            FolderTool.undoReceipt(ctx, s.db, m)
            if (call != null) answerAnew(s, m, call, FolderTool.UNTOLD)
        }
    }

    /** A tap on the card [m] that asks about somebody of Your people, 0 for somebody new. */
    fun choosePerson(m: Message, person: Long) { val s = here(); viewModelScope.launch(Dispatchers.IO) { app.caboose.folders.PeopleDesk.choose(ctx, s.db, m, person) } }
    /** A tap on the plan of a day [m]: use it, leave it, or take it back. */
    fun planTap(m: Message, to: String) { val s = here(); viewModelScope.launch(Dispatchers.IO) { FolderTool.planTap(ctx, s.db, m, to) } }

    /** Copies the events of a calendar receipt [m] into the active open [folderId] of this chat. */
    fun addCalendarReceiptToFolder(m: Message, folderId: Long) {
        val s = here()
        viewModelScope.launch(Dispatchers.IO) {
            val work = app.caboose.folders.FolderDesk.work(ctx)
            val written = CalendarAdd.written(m.made)
            val zone = java.time.ZoneId.systemDefault()
            val now = System.currentTimeMillis()
            val items = if (written.isNotEmpty()) {
                written.map { w ->
                    val zdt = java.time.Instant.ofEpochMilli(w.begin).atZone(zone)
                    val start = zdt.toLocalDateTime().toString().take(16)
                    app.caboose.folders.FolderEntry(
                        folderId = folderId, kind = app.caboose.folders.Leg.KIND, words = w.title, value = start,
                        quote = "", source = app.caboose.folders.FolderEntry.ADDED, sourceId = 0L, at = now,
                        plan = app.caboose.folders.Leg(type = app.caboose.folders.Leg.OTHER, name = w.title).text,
                    )
                }
            } else {
                m.content.lines().drop(1).filter { it.isNotBlank() && !it.startsWith("And ") }.map { line ->
                    val title = line.substringBefore(',').trim().ifEmpty { line.trim() }
                    app.caboose.folders.FolderEntry(
                        folderId = folderId, kind = "event", words = title,
                        quote = "", source = app.caboose.folders.FolderEntry.ADDED, sourceId = 0L, at = now,
                    )
                }
            }
            if (items.isEmpty()) return@launch
            val added = items.map { work.addTyped(folderId, it) }
            val f = work.dao.one(folderId) ?: return@launch
            val receipt = app.caboose.folders.FolderReceipt(
                folder = f.id, createdAt = f.createdAt, action = "note",
                entries = added.map { it.id },
            )
            val cid = convId.value ?: return@launch
            app.caboose.agent.MadeRows.row(app.caboose.agent.AgentEvent.Offer(FolderTool.receiptText(receipt)), cid, System.currentTimeMillis())?.let {
                s.dao.insert(it)
            }
        }
    }

    /** What the call [call] said is replaced in the turn that the card [m] came with, so the model reads what became of it. */
    private suspend fun answerAnew(s: Here, m: Message, call: String, text: String) {
        // A turn is kept when it ends, and the card is there before that.
        s.live.first { it == null }; answerAnew(s.db, m, call, text)
    }

    /** The cards of what was written to the calendar. */
    internal val events = EventDesk(ctx, viewModelScope, { here().db }, { notice.tryEmit(it) }) { u, m ->
        val s = here()
        viewModelScope.launch {
            if (u.call != null) { answerAnew(s, m, u.call, u.told); stepAnew(s.dao, m, u.call, u.step) }
            for (o in u.others) { answerAnew(s, o.card, o.call, o.told); if (o.step.isNotEmpty()) stepAnew(s.dao, o.card, o.call, o.step) }
        }
    }

    // ----- voice in and out -----

    /** The thread was left for Live, so what was said there does not move a reader who was further up. */
    @Volatile var talked = false

    /** The open chat, for a Live session that goes on in it. */
    fun talkHere(): TalkIn {
        val s = here(); talked = true; reading?.cancel(); speaker.stop()
        return TalkIn(s.db, s.agent, s.turn, title.value.takeIf { convId.value != null }.orEmpty()) { began(s.turn, it) }
    }

    fun startDictation() {
        if (recording.value || transcribing.value) return
        val stop = CompletableDeferred<Unit>(); stopRec = stop
        warm()
        if (WhoHears.now(prefs.value).firstOrNull() == Who.Phone) PhoneEar.warm()
        val liveSystem = WhoHears.usesLiveSystem(prefs.value)
        viewModelScope.launch {
            recording.value = true
            try {
                if (liveSystem) {
                    val text = SystemEar.listen(90_000) { stop.isCompleted }
                    recording.value = false
                    transcribing.value = true
                    if (text.isBlank()) notice.tryEmit("Nothing heard.") else transcript.emit(text)
                } else {
                    val wav = recorder.record(vad = false, stop = stop, maxSeconds = 90)
                    recording.value = false
                    if (wav == null) { notice.tryEmit("Nothing heard."); return@launch }
                    transcribing.value = true
                    val text = WhoHears.hear(prefs, wav) { notice.tryEmit(WhoHears.STEPPED_IN) }
                    if (text.isBlank()) notice.tryEmit("Nothing heard.") else transcript.emit(text)
                }
            } catch (e: Exception) { if (e is Unreachable) GatewayLink.down(e); notice.tryEmit(e.told("Could not use the microphone.")) }
            finally { recording.value = false; transcribing.value = false }
        }
    }
    fun stopDictation() { stopRec?.complete(Unit) }

    @Volatile private var reading: Job? = null

    private fun stopAloud() {
        reading?.cancel(); reading = null; speaker.stop(); speakingId.value = null
    }

    fun speak(m: Message) {
        // The job and not only the player: the speech may still be on its way, and would play later.
        val again = speakingId.value == m.id
        stopAloud()
        if (again) return
        val tempFiles = temp?.files
        speakingId.value = m.id
        reading = viewModelScope.launch {
            var aloud: File? = null
            try {
                val question = withContext(Dispatchers.IO) { dao.messagesOnce(m.conversationId) }.takeWhile { it.id != m.id }.lastOrNull { it.role == "user" }?.content.orEmpty()
                val language = IcuNumbers.language(ctx, Speakable.of(m.content), question)
                val maker = WhoSpeaks.maker(prefs, { language }) { e -> if (e is Unreachable) GatewayLink.down(e); notice.tryEmit(WhoSpeaks.STEPPED_IN) }
                val numbers = if (m.content.any { it.isDigit() }) language?.let { IcuNumbers.of(it) } else null
                // It plays like a kept sound, so it goes on with the screen off and has controls on the lock screen. Its WAV is not kept.
                val f = AudioStore.making((tempFiles?.file("aloud", AudioStore.KEPT) ?: AudioStore.file(ctx, "aloud")).path).also { aloud = it }
                val cards = CardsAside.aloud(m, CardsAside.look(ctx))
                Listen.start(f, listOf(Speakable.of(m.content, numbers), cards).filter { it.isNotBlank() }.joinToString("\n\n"), maker, { ReadAloud.why(it, prefs.value.ttsVoice) })
                Listen.play(ctx, f.path, ReadOut.title(m.content), m.conversationId.takeIf { tempFiles == null }, speed = prefs.value.ttsSpeed)
                Listen.firstSound(f.path, FIRST_SOUND_MS)?.let { notice.tryEmit(it) }
                Listen.now.first { it?.path != f.path }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { if (e is Unreachable) GatewayLink.down(e); notice.tryEmit(ReadAloud.why(e, prefs.value.ttsVoice)) }
            // Not when the same message was started again meanwhile.
            finally {
                aloud?.let { f -> Listen.end(ctx, f.path); f.delete() }
                if (reading == null || reading === coroutineContext[Job]) speakingId.value = null
            }
        }
    }

    override fun onCleared() {
        stash(); stopAloud()
        // The app is closing or its task is gone: the temporary chat goes with it, now and not on a timer. Answers of other chats go on.
        temp?.let { t ->
            tempPrivacyJob?.cancel(); tempPrivacyJob = null
            _tempPrivacy.value = null
            t.redaction.clear()
            stopReading(); bills.stop(); forms.stop(); attached.value.copies.forEach(::dropCopy)
            Listen.endUnder(ctx, t.files.dir)
            val jobs = turn.value.let { listOfNotNull(it.job, it.talk) }
            temp = null; jobs.forEach { it.cancel() }; t.files.discard()
            TempResidue.onTemporaryEnded(ctx.cacheDir, t.files.dir)
            ContextEngine.scope.launch { jobs.joinAll(); t.discard() }
        }
        super.onCleared()
    }
}

/** How long the first words of Read aloud may take before it says that they failed. Only a bound: they end the wait. */
private const val FIRST_SOUND_MS = 90_000L
/** How long another model may be silent before the app says that it may be starting. */
private const val SLOW_MS = 8_000L
/** The talk shows how long it has gone on, in seconds. */
private const val SECOND_MS = 1_000L
/** The talk listens again after the line that it did not understand has been read. */
private const val SAY_AGAIN_MS = 1_500L
/** How long a fault of the talk stays on the screen. */
private const val FAULT_SHOWN_MS = 2_000L

private const val CARD_SAID = "I put it in the chat."

/** In a chat whose answer is stored, see [ChatVm]: the turn that the card [m] came with reads [text] as what its [call] said. */
/** What became of taking events out. [call]: of the turn that wrote them, whose result is [told] now, or null when nothing was taken out. */
internal class EventsOut(val said: String, val out: Boolean, val call: String? = null, val told: String = "", /** For the step of the call, see [CalendarAdd.back]. */ val step: String = "", /** How many new events went, when all of them did and nothing else had changed. */ val gone: Int = 0,
    /** The other cards that were about the same events. */ val others: List<Beside> = emptyList())
/** Another [card] whose events went too. [told] and [step] are for its call as in [EventsOut], and [row] is the card with what it still holds, or null when nothing is left. */
internal class Beside(val card: Message, val call: String, val told: String, val step: String, val row: Message?)

private class EventLockSlot { val mutex = Mutex(); var refs = 0 }
private val eventLockMap = HashMap<String, EventLockSlot>()
/** Short DB-only lock so concurrent Undos in the same chat do not overwrite each other's step row updates. */
private val settlingEvents = Mutex()

private fun calendarLockKey(w: app.caboose.calendar.Written): String = when {
    w.remoteHref.isEmpty() -> "phone"
    w.remoteAccount.isNotEmpty() && w.remoteCalendar.isNotEmpty() -> "remote:${w.remoteAccount}:${w.remoteCalendar}"
    else -> "remote:${w.remoteHref.substringBeforeLast('/')}"
}

private fun undoLockKeys(rows: List<Message>, m: Message): Set<String> {
    val initial = CalendarAdd.written(m.made)
    if (initial.isEmpty()) return emptySet()
    val keys = initial.mapTo(HashSet()) { it.key }
    val locks = HashSet<String>()
    for (w in initial) locks += calendarLockKey(w)
    for (r in rows) if (r.kind == CalendarAdd.KIND) {
        val all = CalendarAdd.written(r.made)
        if (all.any { it.key in keys }) for (w in all) locks += calendarLockKey(w)
    }
    return locks
}

private suspend fun <T> withEventLocks(keys: Collection<String>, block: suspend () -> T): T {
    val sorted = keys.distinct().sorted()
    if (sorted.isEmpty()) return block()
    val locked = ArrayList<Pair<String, EventLockSlot>>(sorted.size)
    try {
        for (k in sorted) {
            val slot = synchronized(eventLockMap) { eventLockMap.getOrPut(k) { EventLockSlot() }.also { it.refs++ } }
            try { slot.mutex.lock() } catch (t: Throwable) {
                synchronized(eventLockMap) { if (--slot.refs == 0 && eventLockMap[k] === slot) eventLockMap.remove(k) }
                throw t
            }
            locked += k to slot
        }
        return block()
    } finally {
        for ((k, slot) in locked.asReversed()) {
            slot.mutex.unlock()
            synchronized(eventLockMap) { if (--slot.refs == 0 && eventLockMap[k] === slot) eventLockMap.remove(k) }
        }
    }
}

/** Takes the events of [tapped] out of the calendar again, with what later cards did to them, see [UndoChain]. Null when its card is a note by now. */
internal suspend fun undoEvents(ctx: android.content.Context, dao: app.caboose.data.ChatDao, tapped: Message): EventsOut? {
    var need = emptySet<String>()
    while (true) {
        val previewRows = dao.messagesOnce(tapped.conversationId)
        // The screen may still show a card that is a note by now.
        val preview = previewRows.firstOrNull { it.id == tapped.id && it.kind == CalendarAdd.KIND } ?: return null
        need = need + undoLockKeys(previewRows, preview)
        var retry = false
        val result = withEventLocks(need) {
            val rows = dao.messagesOnce(tapped.conversationId)
            val m = rows.firstOrNull { it.id == tapped.id && it.kind == CalendarAdd.KIND } ?: return@withEventLocks null
            val actual = undoLockKeys(rows, m)
            if (!need.containsAll(actual)) { need = need + actual; retry = true; return@withEventLocks null }
            val given = CalendarAdd.given(rows, m); val made = CalendarAdd.written(m.made)
            val u = UndoChain.of(rows, m, given).undo(ctx)
            val out = u.out ?: return@withEventLocks EventsOut("Android no longer lets Caboose change the calendar. Delete the events there.", false)
            // What the Undo made of the other cards, their steps in the answers and the note of this card are written in one go: a restart between
            // them must not leave a step that says "Added" beside a card that is out.
            val delete = ArrayList<Long>(); val write = ArrayList<Message>(); val steps = ArrayList<Triple<Message, String, String>>()
            val earlierOut = ArrayList(CalendarAdd.allWritten(m.made).filter { it.undone })
            val others = u.others.mapNotNull { o ->
                val earlier = CalendarAdd.allWritten(o.row.made).filter { it.undone }
                val row = o.row.copy(content = if (o.gone.isEmpty()) o.row.content else UndoChain.content(o.row, o.left), made = UndoChain.encode(o.left + earlier)).takeIf { o.left.isNotEmpty() }
                if (row == null) { earlierOut += earlier; delete += o.row.id } else write += row
                o.gone.firstOrNull()?.let { Beside(o.row, it.call, CalendarAdd.wentToo(o.gone, o.left), if (row == null) CalendarAdd.BACK else "", row) }
            }
            others.filter { it.step.isNotEmpty() }.forEach { steps += Triple(it.card, it.call, it.step) }
            if (u.offline) {
                // The card, the step of the call and the kept turn say the same: which events are out and which stand. Nothing out, nothing to tell them.
                val words = CalendarAdd.offline(out, u.left.filter { !CalendarAdd.unproven(it, given) })
                val call = if (out.isEmpty()) null else made.firstOrNull { it.call.isNotEmpty() }?.call; val step = CalendarAdd.back(made, out)
                val taken = earlierOut + out.filter { it.how.isEmpty() }.map { it.copy(undone = true) }
                if (out.isNotEmpty() || others.isNotEmpty()) write += m.copy(made = UndoChain.encode(u.left + taken))
                if (call != null && EventResults.on(m) == 0L) steps += Triple(m, call, step)
                settlingEvents.withLock { dao.settle(delete, write + stepRows(dao, steps), null) }
                return@withEventLocks EventsOut(words, false, call, "The user took it back, but only in part. $words", step, others = others)
            }
            val said = CalendarAdd.undone(made, out, given, u.between, u.bare)
            if (out.isEmpty() && !CalendarAdd.undoes(rows, m)) { settlingEvents.withLock { dao.settle(delete, write, null) }; return@withEventLocks EventsOut(said, false) }
            val call = made.firstOrNull { it.call.isNotEmpty() }?.call; val step = CalendarAdd.back(made, out, u.between, u.bare)
            // What a tap wrote has no step of its own.
            if (call != null && EventResults.on(m) == 0L) steps += Triple(m, call, step)
            // The row stays where it is, as a note that the answer shows below itself, and the next turn reads what became of the call.
            // It keeps the new events that are out, including any from an earlier offline try, so that a list from before does not show them as if they were there.
            val keptOut = earlierOut.map { it.copy(undone = false) } + out.filter { it.how.isEmpty() }
            settlingEvents.withLock { dao.settle(delete, write + stepRows(dao, steps), m.copy(kind = CalendarAdd.OUT, content = said, made = keptOut.ifEmpty { null }?.let(UndoChain::encode))) }
            EventsOut(said, true, call, CalendarAdd.takenBack(made, out, u.between, u.bare), step, if (out.size == made.size && CalendarAdd.onlyAdded(m.made)) out.size else 0, others)
        }
        if (!retry) return result
    }
}

/** The rows of the answers with the step of each call in its new words. [said]: the card that the call came with, the call and its words. The row is that of the first answer from the card on that holds the call. */
private suspend fun stepRows(dao: app.caboose.data.ChatDao, said: List<Triple<Message, String, String>>): List<Message> {
    val rows = LinkedHashMap<Long, Message>()
    for ((m, call, words) in said) {
        for (all in dao.messagesOnce(m.conversationId)) {
            val r = rows[all.id] ?: all
            if (r.id < m.id) continue
            val steps = r.toolJson?.let { runCatching { Json.decodeFromString<List<ToolStep>>(it) }.getOrNull() } ?: continue
            if (steps.none { it.id == call }) continue
            rows[r.id] = r.copy(toolJson = SavedSteps.encode(steps.map { if (it.id == call) it.copy(result = words) else it })); break
        }
    }
    return rows.values.toList()
}

/** The step of [call] in the answer that the card [m] came with says [words] from now on, also after a restart. [undoEvents] has done it when the answer was there; this is for one that a running turn keeps only when it ends. */
internal suspend fun stepAnew(dao: app.caboose.data.ChatDao, m: Message, call: String, words: String) {
    settlingEvents.withLock { stepRows(dao, listOf(Triple(m, call, words))).forEach { dao.update(it) } }
}

internal suspend fun answerAnew(db: AppDb, m: Message, call: String, text: String) {
    settlingEvents.withLock {
        val asked = db.dao().messagesOnce(m.conversationId).lastOrNull { it.role == "user" && it.id < m.id }?.id
        val turns = db.turns(); val row = turns.of(m.conversationId).firstOrNull { it.messageId == asked } ?: return@withLock
        KeptTurn.decode(row.rounds)?.answering(call, text)?.let { turns.put(row.copy(rounds = it.encode())) }
    }
}

/** A chat that is open, for Live to talk in. [title] is blank before its first message, and [began] is told when that has made it. */
class TalkIn(val db: AppDb, val agent: Agent, val turn: Turn, val title: String, val began: (String) -> Unit)

enum class LivePhase { Idle, /** A realtime session opens. The server may have to load its model first. */ Starting, Listening, Thinking, Speaking, Error }

internal fun micOf(p: LivePhase, muted: Boolean): Mic = when {
    p == LivePhase.Error -> Mic.Failed
    // The answer goes on while muted, and the microphone stays off after it.
    muted -> Mic.Muted
    p == LivePhase.Listening -> Mic.Listening
    p == LivePhase.Idle || p == LivePhase.Starting -> Mic.Off
    else -> Mic.Answering
}

/** Live: hands-free turns. VAD ends each utterance, then STT, the agent, and streamed TTS sentence by sentence. */
class LiveVm internal constructor(app: Application, private val speaker: Speaker) : AndroidViewModel(app) {
    constructor(app: Application) : this(app, Speaker())
    private val ctx = app
    val prefs = Prefs.get(app)
    private val saved = AppDb.get(app)
    private val own = Agent(app)
    /** The open chat this session writes into. Null for a session that makes a chat of its own. */
    val into = MutableStateFlow<TalkIn?>(null)
    private val dao get() = (into.value?.db ?: saved).dao()
    private val recorder = Recorder()

    val phase = MutableStateFlow(LivePhase.Idle)
    val muted = MutableStateFlow(false)
    val heard = MutableStateFlow("")
    val said = MutableStateFlow("")
    /** The sentence the voice is at, or was at last in this turn. Empty before the first one and when the voice fails. */
    val saying = MutableStateFlow("")
    /** What became of an Undo by a tap. It stands in the place of the answer, which says what was true before, until somebody says something new. */
    val tookBack = MutableStateFlow("")
    val steps = MutableStateFlow<List<ToolStep>>(emptyList())
    /** What asks in this talk and what was done, see [LiveCards]. */
    internal val cards = LiveCards(ctx, prefs, viewModelScope, { into.value?.db ?: saved }, { convId ?: into.value?.turn?.chat }) { speaker.playing }
    /** Working row, generated pictures, and compact result rows for this talk. */
    internal val rich = LiveRichTracker()
    private val turnCancels = java.util.concurrent.ConcurrentHashMap<Long, () -> Unit>()
    internal fun registerTurnCancel(turnId: Long, cancel: () -> Unit) { turnCancels[turnId] = cancel }
    internal fun unregisterTurnCancel(turnId: Long) { turnCancels.remove(turnId) }
    internal fun dbNow(): AppDb = into.value?.db ?: saved
    internal fun filesDir(): java.io.File = (into.value?.agent ?: own).filesDir()
    internal fun shareDir(): java.io.File? = if (into.value?.turn?.temporary == true) filesDir().resolve(TempResidue.OUT_DIR) else null
    /** Cancels the active turn's work without ending Live. Late results stay in the chat only. */
    internal fun stopWork() {
        val turnId = rich.requestStop() ?: return
        steps.value = steps.value.filterNot { it.status == "running" || it.status == "waiting" }
        turnCancels[turnId]?.invoke()
    }
    val error = MutableStateFlow("")
    val seconds = MutableStateFlow(0)
    /** The card of a folder that the last turn made. It is in the chat too. */
    val folder = MutableStateFlow<Message?>(null)
    private val answering = MutableStateFlow(false)
    /** The microphone is open while the person's words are worked on, for what they still say. */
    private val hearsOn = MutableStateFlow(false)
    /** The chat of this session, once it has one. */
    val chat get() = convId
    /** The recorder is open while listening and while [hearsOn], and else off. */
    val mic: Flow<Mic> = combine(phase, muted, hearsOn) { p, m, h -> micOf(if (h) LivePhase.Listening else p, m) }
    /** The loudness of a realtime session, whose microphone and player are its own. */
    @Volatile private var rtLoud: (() -> Float)? = null
    /** What is heard now, the person or Caboose: the root mean square of the sound, 1 for full scale. */
    fun loud(): Float = rtLoud?.invoke() ?: speaker.loud ?: recorder.level.value
    /** The realtime model this session talks to, empty while Live runs the loop. */
    val realtimeModel = MutableStateFlow("")
    /** Set while a realtime session runs on a phone that cannot hear the person over the answer: a tap on the circle speaks over it. */
    val speakOver = MutableStateFlow<(() -> Unit)?>(null)
    private var loop: Job? = null
    private var clock: Job? = null
    @Volatile private var convId: String? = null
    val look = LookSession(viewModelScope)
    init { viewModelScope.launch { PeopleDesk.placed.collect { if (it.conversationId == convId && folder.value == null) folder.value = it } } }

    val on get() = loop?.isActive == true

    /** Before the Live screen opens: the chat to talk in, or null for a new one. A session that is going on keeps its chat. */
    fun about(t: TalkIn?) { if (!on) { into.value = t; convId = t?.turn?.chat } }

    fun start() {
        if (on) return
        look.reset(); clock?.cancel()
        error.value = ""; heard.value = ""; said.value = ""; saying.value = ""; tookBack.value = ""; steps.value = emptyList(); cards.clear(); rich.clear(); turnCancels.clear(); folder.value = null; seconds.value = 0; wait.value = ""; waitTold = false; stepped = false; earStepped = false
        clock = viewModelScope.launch { while (true) { delay(SECOND_MS); seconds.value += 1 } }
        loop = viewModelScope.launch(Dispatchers.Default) { runLive() }
        into.value?.turn?.talk = loop
    }

    /** The model that gave the last answer in the chat of this session, if any. */
    suspend fun answeredBy(): String? = (convId ?: into.value?.turn?.chat)?.let { dao.lastModel(it) }

    /** The next session is a new chat, unless [about] says otherwise. */
    fun end() { loop?.cancel(); clock?.cancel(); look.cameraOff(); speaker.stop(); phase.value = LivePhase.Idle; cards.end(convId, into.value?.db ?: saved); rich.clear(); turnCancels.clear(); convId = null; pendingId = null; realtimeModel.value = ""; into.value = null; savedTurns = 0; app.caboose.surfaces.LiveBus.stop(ctx) }
    /** A spoken answer was heard, so its saved chat needs no dot. */
    internal fun seenAnswer(chat: String, answerId: Long) {
        if (answerId <= 0) return
        prefs.update { s -> if ((s.chatSeen[chat] ?: 0L) >= answerId) s else s.copy(chatSeen = s.chatSeen + (chat to answerId)) }
    }
    fun toggleMute() { muted.value = !muted.value }
    fun resolve(id: String, allow: Boolean, always: Boolean = false) = cards.resolve(id, allow, always)
    /** Undo on a card. */
    fun undo(id: String) { viewModelScope.launch { cards.undo(id)?.let { tookBack.value = it } } }
    /** Turns written to the thread, so the screen can confirm a saved transcript once on end. */
    @Volatile var savedTurns = 0
    /** The model wrote its thinking as an answer once, so the voice waits for the whole answer from then on. */
    private var thinksAloud = false
    /** That the last answer was slow to begin, see [liveWait]. Said once in a session. */
    val wait = MutableStateFlow("")
    private var waitTold = false
    internal val waits = LiveWait(wait)
    private val warmUp = WarmUp(viewModelScope, MutableStateFlow(emptyList()))
    /**
     * Live opens, so the model that will answer is loaded and reads what is certain already, as while somebody types. Only on their own server: a
     * service would bill it. Also on mobile data: it is 30 to 60 KB, less than a second of the sound that Live sends.
     * Only the prompt and the tools: a server may read on after the phone hung up, and then the first question waits for it. [sys]: the prompt that
     * a new chat will begin with.
     */
    internal suspend fun warm(sys: String = "") {
        val s = prefs.value; val sv = s.of(ModelJob.Chat); val here = into.value; val list = Catalog.lists.value[sv.id]?.takeIf { it.url == sv.url }
        val own = HomeStart.program(sv, s.chatModel) != null || app.caboose.computer.ComputerAsServer.warms(sv) || list?.roundhouse == true && list.models.none { it.id == s.chatModel && it.local == false }
        if (!own || here?.turn?.job?.isActive == true) return
        val id = chatId(); val a = here?.agent ?: this.own
        warmUp.start(listOf(id, s.chatModel, sv.url)) { a.warm(id, emptyList(), Action.Live, here != null, sys) }
    }
    internal fun warmed() = warmUp.stop()
    /** That the phone took over from the voice of the server. Said once in a session. */
    @Volatile private var stepped = false
    /** The same for what the server did not hear. */
    @Volatile private var earStepped = false

    /** Which way runs: realtime where the chat server has a model for it and the person did not pick the loop, else the loop. */
    val drive = LiveDrive(prefs, route = { RtRoutes.pick(prefs.value)?.takeUnless { look.state.value.camera && it.model.vision != true } },
        turnsCan = { Caps.of(prefs.value).let { it.stt && it.tts } }, anytime = ::runRealtime, turns = ::runTurns, refused = { RtRoutes.refusedLine(prefs.value, turns = true) })

    private suspend fun runLive() {
        val why = try { drive.run { wait.value = it } } catch (e: CancellationException) { throw e } catch (e: Exception) { error.value = e.told("The microphone is not available."); phase.value = LivePhase.Error; clock?.cancel(); return }
        if (why != null) { error.value = if (why == RtSwitch.NoRoom) "This chat is too long for the live voice. Start a new chat." else "The live voice did not start. Try again later."; phase.value = LivePhase.Error; clock?.cancel() }
    }

    private suspend fun runRealtime(r: RtRoute): RtSwitch {
        val here = into.value
        try { return LiveRealtime(this, ctx, r, here?.db ?: saved, here?.agent ?: own, here?.turn?.temporary == true, here != null, { rtLoud = it }).run() }
        finally { realtimeModel.value = ""; heard.value = ""; said.value = ""; saying.value = ""; tookBack.value = "" }
    }

    /** The loop until End, or until the person picks the other way: a question that waits then gets a no. */
    private suspend fun runTurns() {
        try { runLoop() } finally { speaker.stop(); cards.list.value.forEach { it.gate?.decide?.complete(false) }; answering.value = false }
    }

    /** An answer to something else can still be spoken when a tap lets the first one go on. */
    private val oneVoice = kotlinx.coroutines.sync.Mutex()
    /** The cards hear when it ended, whoever spoke: words that began before that may be the app's own. */
    private suspend fun aloud(words: String, sound: app.caboose.audio.PcmStream, answer: LiveMore? = null) = oneVoice.withLock {
        // Not into the middle of what the person says.
        if (answer != null) if (cards.asks.open.value) answer.pause() else answer.sounds()
        try { speaker.play(sound, prefs.value.ttsSpeed) { phase.value = LivePhase.Speaking; saying.value = words } } finally { cards.asks.sounded() }
    }
    /** Says [words] of the app itself, and returns true when they were heard to their end. */
    internal suspend fun tell(words: String): Boolean = coroutineScope {
        var fault: Exception? = null; val was = phase.value
        said.value = words; tookBack.value = ""
        val maker = WhoSpeaks.streamMaker(prefs, { IcuNumbers.language(ctx, it, words) }) { e -> if (e is Unreachable) GatewayLink.down(e); if (!stepped) { stepped = true; wait.value = WhoSpeaks.STEPPED_IN } }
        val voice = LiveVoice(this, { Speakable.Stream(words) { IcuNumbers.of(ctx, it) } }, maker,
            play = { s, sound -> aloud(s, sound) },
            failed = { fault = it; error.value = ReadAloud.why(it, prefs.value.ttsVoice) }, close = { it.close() })
        try { voice.add(words); voice.last(); voice.end() && fault == null && maker.skipped == 0 }
        // A question stays on the screen in full while it waits for its answer.
        finally { saying.value = if (cards.asks.open.value) words else ""; if (phase.value == LivePhase.Speaking) phase.value = if (cards.asks.open.value) LivePhase.Listening else was }
    }

    /**
     * Listens while a card waits, and gives what it hears to the card first. The phone has no echo cancelling here, so it never listens while
     * the app itself speaks. Runs until it is cancelled. [more]: it listens until the answer sounds too, and gets what is for no card.
     */
    internal suspend fun answers(more: LiveMore? = null) = coroutineScope {
        // In the order in which they were said, while the next words are already recorded.
        val order = kotlinx.coroutines.sync.Mutex()
        while (true) {
            val asks = cards.asks
            fun on() = asks.open.value || more?.sounded?.value == false
            if (more == null) asks.open.first { it } else combine(asks.open, more.sounded, more.closed) { open, sounds, closed -> open || !sounds && !closed }.first { it }
            asks.silent()
            if (muted.value) { if (asks.open.value) phase.value = LivePhase.Idle; muted.first { !it }; continue }
            if (asks.open.value) phase.value = LivePhase.Listening
            fun off() = muted.value || asks.sounding || !on()
            if (WhoHears.usesLiveSystem(prefs.value)) {
                // This one tells the start of words to nobody, so an answer could not wait for their end.
                if (!asks.open.value) { asks.open.first { it }; continue }
                val since = asks.now(); val words = try { SystemEar.listen(60_000) { off() } } catch (e: CancellationException) { throw e } catch (e: Exception) { error.value = e.told("Caboose could not make out the words. Say it again."); delay(SAY_AGAIN_MS); error.value = ""; continue }
                // Android does not say when the words began. The microphone was shut until the question was out.
                if (words.isNotBlank() && !muted.value) { asks.began(); heard.value = words; asks.heard(words, since + app.caboose.realtime.RtWire.ECHO_MS + 1) }
                continue
            }
            var since = 0L; var spoke = false; var card = false
            suspend fun none() { if (card) asks.heard("", since); if (spoke) more?.heard("") }
            hearsOn.value = true
            val wav = try { recorder.record(vad = true, began = { since = asks.now(); spoke = true; more?.began(); card = asks.open.value; if (card) asks.began() }, enough = { more?.closed?.value == true && !asks.open.value }) { off() } }
                catch (e: CancellationException) { throw e } catch (e: Exception) { none(); error.value = e.told("The microphone is not available."); delay(SAY_AGAIN_MS); error.value = ""; continue }
                finally { hearsOn.value = false }
            if (wav == null || muted.value) { none(); continue }
            val start = since
            launch(start = CoroutineStart.UNDISPATCHED) { order.lock(); try {
                val words = try { WhoHears.hear(prefs, wav) { if (!earStepped) { earStepped = true; wait.value = WhoHears.STEPPED_IN } } } catch (e: CancellationException) { throw e } catch (e: Exception) { error.value = e.told("Caboose could not make out the words. Say it again."); "" }
                if (words.isNotBlank()) { error.value = ""; heard.value = words }
                // The card may have been answered since, by the first of these words or by a tap.
                val open = asks.open.value
                if (open && !card) asks.began()
                if (open || more == null) asks.heard(words, start) else if (card) asks.heard("", start)
                more?.heard(if (open) "" else words)
            } finally { order.unlock() } }
        }
    }

    private var pendingId: String? = null
    private val chatIdLock = Mutex()
    /** The chat of this session. Made the first time a [title] comes, with the prompt [sys] it was frozen with. Until then only its id is chosen. */
    internal suspend fun chatId(title: String? = null, sys: String = ""): String = chatIdLock.withLock {
        convId?.let { return@withLock it }
        val id = pendingId ?: UUID.randomUUID().toString().also { pendingId = it }
        if (title == null) return@withLock id
        val now = System.currentTimeMillis()
        dao.upsert(Conversation(id, chatTitle(title.takeUnless { it.isBlank() || it == app.caboose.realtime.RtTalk.SPOKEN } ?: "Live"), now, now, sys = sys))
        convId = id; pendingId = null; into.value?.began?.invoke(id)
        id
    }

    /** Words said while others were worked on. */
    private val more = LiveMore({ asked, words -> meant(asked, words) }) { LiveMore.acts(steps.value) }
    private suspend fun meant(asked: String, words: String): app.caboose.realtime.Meant = app.caboose.realtime.RtMeant.ask(asked, words,
        { q, state, ms -> Decide.of(prefs.value).scores(q, state, ms, "interactive") }) { q, data, ms -> prefs.value.let { s -> Decide(s.of(ModelJob.Chat), null).word(Router.pick(Action.Background, s, "").model, q, data, ms, "live.meant", "interactive") } }

    private suspend fun runLoop() {
        more.clear()
        if (WhoHears.now(prefs.value).firstOrNull() == Who.Phone) PhoneEar.hold(true)
        try {
            // A long chat is made shorter while the user is still speaking, and not after it, when they wait for the voice.
            val ready = into.value?.let { t -> t.turn.chat?.let { id -> CoroutineScope(currentCoroutineContext()).launch { t.turn.job?.join(); runCatching { t.agent.prepare(id, Action.Live) }; warm() } } }
            if (ready == null) warm()
            while (currentCoroutineContext().isActive) {
                val next = more.next()
                if (next == null && muted.value) { phase.value = LivePhase.Idle; muted.first { !it } }
                phase.value = if (next == null) LivePhase.Listening else LivePhase.Thinking
                val liveSystem = WhoHears.usesLiveSystem(prefs.value)
                // Taken at the end of speech, before transcription, so the frame matches what was said.
                var frame: ByteArray? = null
                if (next != null) frame = look.takeForTurn()
                suspend fun lost(e: Exception) { look.finishSend(false); error.value = e.told("Caboose could not make out the words. Say it again."); delay(SAY_AGAIN_MS); error.value = "" }
                var wav: ByteArray? = null
                var text = next
                if (next == null) try {
                    if (liveSystem) { text = SystemEar.listen(60_000) { muted.value }; frame = look.takeForTurn() }
                    else { wav = recorder.record(vad = true, muted = { muted.value }) ?: continue; phase.value = LivePhase.Thinking; frame = look.takeForTurn() }
                } catch (e: CancellationException) { throw e } catch (e: Exception) { lost(e); continue }
                if (liveSystem) phase.value = LivePhase.Thinking
                var row = 0L
                // The microphone opens again at once: somebody who goes on after a pause is heard from the first word.
                asking { more.run({
                    val words = text ?: try { WhoHears.hear(prefs, wav!!) { if (!earStepped) { earStepped = true; wait.value = WhoHears.STEPPED_IN } } } catch (e: CancellationException) { throw e } catch (e: Exception) { lost(e); "" }
                    if (words.isBlank() || next == null && muted.value) { look.finishSend(false); "" }
                    else { heard.value = words; said.value = ""; saying.value = ""; tookBack.value = ""; error.value = ""; steps.value = emptyList(); folder.value = null; words }
                }) { words, again ->
                    if (again) { heard.value = words; steps.value = emptyList() } else ready?.join()
                    val back = if (again) null else cards.undoes(words)
                    if (back != null) { more.sounds(); undone(words, back) } else turn(words, frame, row = row) { row = it }
                } }
            }
        } finally { PhoneEar.hold(false); if (phase.value != LivePhase.Error) phase.value = LivePhase.Idle }
    }

    /** Runs [turn], and listens for the answer to its cards meanwhile. */
    private suspend fun asking(turn: suspend () -> Unit) = coroutineScope {
        cards.mouth = ::tell; cards.aside = { words -> turn(words, null, beside = true) }
        val calls = launch { app.caboose.audio.PhoneCall.on(ctx).collect { if (it) cards.asks.lost() else cards.asks.back() } }
        val ear = launch { answers(more) }
        try { turn() } finally { ear.cancel(); calls.cancel() }
    }
    /** What was said and answered without a turn of the chat model is in the chat too. */
    internal suspend fun undone(text: String, answer: String) {
        val id = chatId(text); val now = System.currentTimeMillis()
        dao.insert(Message(conversationId = id, role = "user", content = text, createdAt = now)); dao.insert(Message(conversationId = id, role = "assistant", content = answer, createdAt = now)); savedTurns++
        tell(answer)
    }

    /** [beside]: it is answered while a card of another turn waits. [row]: the person's words are in the chat already, and [text] is all of them now. */
    private suspend fun turn(text: String, frame: ByteArray?, beside: Boolean = false, row: Long = 0, kept: (Long) -> Unit = {}) = coroutineScope {
        val now = System.currentTimeMillis(); val here = into.value; val dao = dao
        val id = chatId(text)
        // The frame itself is never stored: the thread keeps a text marker and the frame stays in memory for this request.
        val words = Look.stored(text, frame != null)
        val old = if (row > 0) dao.message(row) else null
        // An answer that was whole and waited with its sound is in the chat already. The new one takes its place.
        if (old != null) { LiveMore.stale(dao.messagesOnce(id), row).forEach { dao.deleteMessage(it.id) }; dao.update(old.copy(content = words)) } else { kept(dao.insert(Message(conversationId = id, role = "user", content = words, createdAt = now))); savedTurns++ }
        val history = dao.messagesOnce(id)
        val lastUser = frame?.let { userImageMessage(text, Base64.encodeToString(it, Base64.NO_WRAP)) }
        var sentFrame = false
        var finished = false
        var fault: Throwable? = null
        var cut: String? = null
        val turnId = rich.beginTurn()
        val stoppedByUser = java.util.concurrent.atomic.AtomicBoolean(false)
        /** The model that answered, as the server named it, as a chat keeps it. */
        var served: String? = null
        val cards = mutableListOf<AgentEvent.Card>()
        val docs = mutableListOf<DocCard>()
        val folders = LinkedHashSet<AgentEvent.Offer>()
        val full = StringBuilder(); answering.value = true
        val language = LanguageSoFar { IcuNumbers.language(ctx, it, text) }
        val voice = LiveVoice(this, { Speakable.Stream(text) { IcuNumbers.of(ctx, it) } }, WhoSpeaks.streamMaker(prefs, language::of) { e -> if (e is Unreachable) GatewayLink.down(e); if (!stepped) { stepped = true; wait.value = WhoSpeaks.STEPPED_IN } },
            play = { words, sound -> aloud(words, sound, more.takeIf { !beside }) },
            failed = { if (fault == null) error.value = ReadAloud.why(it, prefs.value.ttsVoice) },
            close = { it.close() })
        voice.patient = thinksAloud
        val asked = android.os.SystemClock.elapsedRealtime(); wait.value = ""
        warmed(); waits.starts()
        val s = prefs.value; val loading = launch { waits.loads(s.of(ModelJob.Chat), s.chatModel, LiveWait.CHAT) }
        try {
            val workJob = launch {
                (here?.agent ?: own).run(id, history, lastUser, useTools = true, action = Action.Live, inChat = here != null, spoken = true) { ev ->
                    if (!sentFrame) { sentFrame = true; look.finishSend(frame != null) }
                    waits.hears(ev)
                    when (ev) {
                        is AgentEvent.Text -> {
                            if (full.isEmpty() && !waitTold) liveWait(prefs.value.let { AskAnother.first(AskAnother.named(it.chatModel, it.of(ModelJob.Chat).name)) }, android.os.SystemClock.elapsedRealtime() - asked, busy = frame != null || steps.value.isNotEmpty()).let { if (it.isNotEmpty()) { wait.value = it; waitTold = true } }
                            full.append(ev.delta); said.value = CardText.soFar(full.toString()); voice.add(ev.delta)
                        }
                        is AgentEvent.Unsay -> {
                            ev.from(full); said.value = full.toString(); // Words that nobody heard yet did no harm.
                            if (!voice.patient) { thinksAloud = true; voice.patient = true }
                            voice.unsay(); saying.value = ""; phase.value = LivePhase.Thinking
                        }
                        is AgentEvent.Hold -> { voice.patient = ev.on || thinksAloud; voice.add("") }
                        is AgentEvent.Steps -> if (rich.acceptsTurn(turnId)) { steps.value = ev.steps; this@LiveVm.cards.stepped(ev.steps); rich.onSteps(turnId, ev.steps) }
                        // The question comes after what is said already, not in the middle of it.
                        is AgentEvent.Gate -> { voice.drain(); this@LiveVm.cards.ask(ev); Away.ask(ev, Away.front.map { !it }, id, here?.turn?.temporary == true, live = true) }
                        is AgentEvent.Image, is AgentEvent.Clip, is AgentEvent.Remembered, is AgentEvent.MayRemember, is AgentEvent.Events, is AgentEvent.AtComputer, is AgentEvent.Bill, is AgentEvent.Letter, is AgentEvent.ShopDraft, is AgentEvent.ShopListing, is AgentEvent.ShopIdeas, is AgentEvent.WatchDraft, is AgentEvent.WatchUpdate, is AgentEvent.SignIn -> MadeRows.row(ev, id, System.currentTimeMillis())?.let { r ->
                            val row = r.copy(id = dao.insert(r))
                            if (ev is AgentEvent.Events) this@LiveVm.cards.wrote(row, steps.value)
                            when (ev) {
                                is AgentEvent.Image -> rich.onImage(turnId, ev, row.id)
                                is AgentEvent.Bill -> rich.onBill(turnId, ev.note, row)
                                is AgentEvent.Letter -> rich.onLetter(turnId, ev.note, row)
                                else -> {}
                            }
                        }
                        is AgentEvent.SelfHelp -> MadeRows.row(ev, id, System.currentTimeMillis())?.let { dao.insert(it) }
                        is AgentEvent.Offer -> if (ev.late) folders += ev else MadeRows.row(ev, id, System.currentTimeMillis())?.let { folder.value = it.copy(id = dao.insert(it)) }
                        is AgentEvent.Card -> { cards.put(ev); rich.onCard(turnId, ev) }
                        is AgentEvent.Reworded -> { full.setLength(0); full.append(ev.text); said.value = ev.text }
                        is AgentEvent.Doc -> { docs += ev.card; rich.onDoc(turnId, ev.card) }
                        is AgentEvent.Working, is AgentEvent.Quiet, is AgentEvent.Kept, is AgentEvent.Writing, is AgentEvent.Plan, is AgentEvent.MissingConnection -> {}
                        is AgentEvent.Finished -> { cut = ev.cut; finished = true; served = ev.model }
                    }
                }
            }
            registerTurnCancel(turnId) { stoppedByUser.set(true); workJob.cancel() }
            workJob.join()
            if (stoppedByUser.get()) {
                voice.unsay(); speaker.stop(); saying.value = ""
                steps.value = steps.value.filterNot { it.status == "running" || it.status == "waiting" }
                rich.finishStop(turnId)
            } else {
                // A card cannot be spoken. It is in the chat, so say that it is.
                if (full.isBlank() && cards.isNotEmpty()) { said.value = CARD_SAID; voice.add(CARD_SAID) }
                voice.last()
            }
        } catch (e: CancellationException) {
            if (!beside && more.joins) rich.supersede(turnId)
            throw e
        } catch (e: Exception) { fault = e; error.value = e.told("Something went wrong. Say it again.") }
        finally {
            unregisterTurnCancel(turnId)
            look.finishSend(false); loading.cancel(); waits.over()
            if (stoppedByUser.get()) {
                steps.value = steps.value.filterNot { it.status == "running" || it.status == "waiting" }
                rich.finishStop(turnId)
            }
            // Before the speech ends, and whatever ends the turn: an answer that was cut short by End is kept.
            withContext(NonCancellable) {
                // Nobody heard the start of an answer that begins again with more words.
                val unheard = !beside && more.joins
                if (unheard) rich.supersede(turnId)
                if (full.isNotBlank() && !unheard && !stoppedByUser.get()) {
                    val answerId = dao.insert(Message(conversationId = id, role = "assistant", content = full.toString().trim(), createdAt = System.currentTimeMillis(),
                        toolJson = SavedSteps.encode(this@LiveVm.cards.now(steps.value)), model = served))
                    if (here?.turn?.temporary != true) seenAnswer(id, answerId)
                }
                if (unheard) { cards.clear(); docs.clear(); folders.clear() }
                cards.forEach { dao.insert(Message(conversationId = id, role = "system", content = it.stored ?: UiShow.textCard(it.fallback.orEmpty()), createdAt = System.currentTimeMillis(), kind = "ui")) }
                docs.forEach { dao.insert(it.row(id, System.currentTimeMillis())) }
                folders.filter { folder.value == null }.forEach { f -> MadeRows.row(f, id, System.currentTimeMillis())?.let { dao.insert(it) } }
                dao.conversation(id)?.let { dao.upsert(it.copy(updatedAt = System.currentTimeMillis())) }
                if (!stoppedByUser.get()) (fault?.let { Fault.row(id, it, partial = full.isNotBlank()) } ?: cut?.let { Fault.row(id, it, partial = full.isNotBlank()) })?.let { dao.insert(it) }
                if (fault == null && cut == null && finished && !stoppedByUser.get() && here?.turn?.temporary != true) { val db = into.value?.db ?: saved; FolderOffers.think(ctx, db, id); app.caboose.shop.ShopOffer.think(ctx, db, id); app.caboose.shop.GiftOffers.think(ctx, db, id) }
            }
            if (!beside) answering.value = false
            if (stoppedByUser.get() || !voice.end()) saying.value = ""
        }
        if (fault != null) { delay(FAULT_SHOWN_MS); error.value = "" }
    }

    /** Undo on the screen, while the talk goes on. */
    fun undoNote(m: Message) {
        val db = into.value?.db ?: saved
        val call = m.made
        viewModelScope.launch(Dispatchers.IO) {
            FolderTool.undoReceipt(ctx, db, m); reread(db, m)
            if (call != null) { answering.first { !it }; answerAnew(db, m, call, FolderTool.UNTOLD) }
        }
    }

    /** The card on the screen as it is after a tap. */
    private suspend fun reread(db: AppDb, m: Message) { val now = db.dao().message(m.id); folder.update { if (it?.id == m.id) now ?: it else it } }
    fun choosePerson(m: Message, person: Long) { val db = into.value?.db ?: saved; viewModelScope.launch(Dispatchers.IO) { app.caboose.folders.PeopleDesk.choose(ctx, db, m, person); reread(db, m) } }

    override fun onCleared() { end(); super.onCleared() }
}
