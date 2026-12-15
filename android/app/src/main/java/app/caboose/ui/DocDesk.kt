package app.caboose.ui

import app.caboose.agent.TempChat.readsFrom
import app.caboose.data.AppDb
import app.caboose.data.ChatFiles
import app.caboose.data.DocVersion
import app.caboose.data.Document
import app.caboose.data.Message
import app.caboose.data.VersionHead
import app.caboose.documents.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/** What the reader shows of a document. [at] is set while an earlier version is read, [busy] while an answer writes or changes it. */
data class DocPage(val doc: Long?, val name: String, val about: String, val kind: String, val text: String, val version: Int, val whole: Boolean = true, val busy: Boolean = false, val at: Boolean = false)

/** The document that is open, if one is, and what a person does with it. It is one of the chat on the screen, in whichever store that chat is. */
@OptIn(ExperimentalCoroutinesApi::class)
class DocDesk(private val scope: CoroutineScope, private val db: StateFlow<AppDb>, private val chat: StateFlow<String?>, private val live: StateFlow<LiveTurn?>) {
    /** [key] is that of a call which is still writing, see [DocLive]. */
    private data class Open(val chat: String, val doc: Long?, val key: String = "", val at: Int? = null)
    private val open = MutableStateFlow<Open?>(null)
    private val dao get() = db.value.documents()

    val page: StateFlow<DocPage?> = open.flatMapLatest { o ->
        val docs = live.map { it?.docs.orEmpty() }.distinctUntilChanged()
        if (o == null) flowOf(null)
        else if (o.doc == null) docs.map { l -> l.firstOrNull { it.key == o.key }?.let { DocPage(null, it.name, it.about, it.kind, it.text, 0, whole = !it.busy, busy = it.busy) } }
        else db.value.let { store -> val dao = store.documents(); combine(dao.flow(o.doc).readsFrom(store), if (o.at == null) dao.newestFlow(o.doc).readsFrom(store) else flow { emit(dao.version(o.doc, o.at)) }, docs) { d, v, l ->
            if (d == null || v == null) null else DocPage(d.id, d.name, d.about, d.kind, v.text, v.number, v.whole, busy = l.any { it.doc == d.id && it.busy }, at = o.at != null)
        } }
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, null)

    /** The reader lies over the chat and has a text box of its own, which then gets the focus. */
    @Volatile var covers = false

    /** The documents of the chat on the screen that can be opened, without one whose deletion can still be undone. */
    private val going = MutableStateFlow(setOf<Long>())
    val list: StateFlow<List<Document>?> = combine(db, chat) { d, c -> d to c }.flatMapLatest { (d, c) -> if (c == null) flowOf(emptyList()) else d.documents().flowOf(c).readsFrom(d) }
        .combine(going) { l, g -> l.filter { it.id !in g } }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)
    /** Deleted a moment ago, for the line with Undo. */
    val removed = MutableSharedFlow<Document>(extraBufferCapacity = 4)

    init {
        scope.launch { chat.collect { c -> if (open.value?.chat != c) close() } }
        scope.launch { open.collect { o -> DocOpen.now.value = o?.doc?.let { o.chat to it } } }
    }

    fun open(doc: Long) { open.value = Open(chat.value ?: return, doc) }
    /** Opens it with its chat, which the caller has put on the screen. */
    fun open(chat: String, doc: Long) { open.value = Open(chat, doc) }
    fun open(d: DocLive) { open.value = Open(chat.value ?: return, d.doc, d.key) }
    fun close() { open.value = null }
    /** Shows version [n], or the newest with null. */
    fun show(n: Int?) = open.update { it?.copy(at = n) }

    /** A call of [chat] has come further. Once it has a row, the reader goes on with that. */
    fun wrote(chat: String, d: DocLive) = open.update { o -> if (o != null && o.chat == chat && o.doc == null && o.key == d.key) (if (d.doc != null) o.copy(doc = d.doc) else if (d.name.isEmpty()) null else o) else o }

    fun versions(doc: Long): Flow<List<VersionHead>> = dao.heads(doc)
    fun back(doc: Long, number: Int) { val d = dao; scope.launch { Versions.back(d, doc, number); show(null) } }
    fun tick(doc: Long, nth: Int) { val d = dao; scope.launch { Versions.tick(d, doc, nth) } }

    /** Loads the picture at [address] into [dir] and shows it from then on. Returns what to say when that fails. */
    suspend fun picture(doc: Long, address: String, dir: java.io.File): String? = try {
        val d = dao; ChatFiles.lock.withLock { Versions.loaded(d, doc, address, WebPicture.load(address, dir)) }; null
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: app.caboose.net.RhException) { e.message } catch (_: Exception) { "It could not be loaded." }

    /** It goes at once. The row goes when [settle] says so, at the end of the offer to undo. */
    fun remove(doc: Long) { val d = dao; scope.launch { val row = d.one(doc) ?: return@launch; going.update { it + doc }; close(); removed.emit(row) } }
    fun settle(doc: Document, undo: Boolean) { val store = db.value; scope.launch { if (!undo) ChatFiles.deleteDocument(store, doc.id); going.update { it - doc.id } } }

    /** Keeps the words of an answer as a document, without the model. */
    fun make(m: Message, title: String) {
        val store = db.value
        scope.launch {
            val call = DocCall(DocCall.titleOf(m.content) ?: title, DocCall.about(m.content), DocKind.MARKDOWN, m.content, emptyList(), true)
            val now = System.currentTimeMillis()
            val d = Document(conversationId = m.conversationId, name = call.name, about = call.about, kind = DocKind.MARKDOWN, createdAt = now, updatedAt = now)
            val id = store.documents().insert(d)
            store.documents().insert(DocVersion(documentId = id, number = 1, text = m.content.take(DocWrite.MAX_CHARS), createdAt = now))
            store.dao().insert(DocCard(id, d.name, d.about).row(m.conversationId, now))
            if (chat.value == m.conversationId) open(id)
        }
    }
}
