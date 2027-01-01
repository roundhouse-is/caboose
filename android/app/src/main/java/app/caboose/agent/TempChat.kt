package app.caboose.agent

import android.content.Context
import androidx.room.Room
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.docs.DocTool
import app.caboose.documents.DocWrite
import app.caboose.mem.MemHub
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * What a temporary chat may touch. The mode is chosen when the chat is created and never changes, so everything
 * here is a pure function of that one flag and the tool block stays byte-stable for the life of the chat.
 */
object TempChat {
    /** Every tool that reads or writes long-term memory, local or Nowledge Mem, or reads the saved chats. */
    val memoryTools: Set<String> = setOf("memory_save", "memory_search", PastChats.NAME, app.caboose.notforme.NotForMeTool.NAME) + MemTools.names

    /** Tools that require persistent storage and cannot run in a temporary chat. */
    val watchTools: Set<String> = setOf(app.caboose.watch.WatchTool.NAME)

    /** Strictly local tools allowed even when research and external tools are off or local-only mode is on. */
    val localTools: Set<String> = setOf("code_run", DocTool.NAME, DocWrite.NAME, UiShow.NAME, "device_info")

    /** Web search tool gated by [TempChatSwitches.webSearch]. */
    val webSearchTools: Set<String> = setOf("web_search")

    /** Page reading tools gated by [TempChatSwitches.pageReading]. Browser and open_url actions require researchAndTools. */
    val pageReadingTools: Set<String> = setOf(WebPages.NAME)

    /** Research tools gated by [TempChatSwitches.researchAndTools] and [TempChatSwitches.webSearch]. */
    val researchTools: Set<String> = setOf("research")

    /** A chat can change its kind until its first message makes it ([chat] is its id). After that its store and its prompt are fixed. */
    fun canSwitch(chat: String?, busy: Boolean) = chat == null && !busy

    /** The tools a chat may carry. Order is kept. */
    fun offer(defs: List<ToolDef>, temporary: Boolean): List<ToolDef> =
        if (temporary) defs.filterNot { it.name in memoryTools || it.name in watchTools } else defs

    /** The tools a temporary chat may carry under per-chat [switches]. Memory tools are always excluded; order is kept. */
    fun offer(defs: List<ToolDef>, temporary: Boolean, switches: TempChatSwitches?): List<ToolDef> {
        if (!temporary) return defs
        if (switches == null) return offer(defs, true)
        return defs.filter { def -> allowsTool(def.name, switches) }
    }

    /** Whether [name] may be offered in a temporary chat with [switches]. */
    fun allowsTool(name: String, switches: TempChatSwitches): Boolean {
        if (name in memoryTools || name in watchTools) return false
        if (name in localTools) return true
        if (switches.localOnly) return false
        if (name in webSearchTools) return switches.webSearch
        if (name in pageReadingTools) return switches.pageReading
        if (name in researchTools) return switches.researchAndTools && switches.webSearch
        return switches.researchAndTools
    }

    /** Nowledge Mem is read or written only by a saved chat with the global switch on. */
    fun memActive(s: Settings, temporary: Boolean) = !temporary && MemHub.active(s)

    /** The place generated and uploaded files go: the chat's own cache folder when temporary, app storage otherwise. */
    fun mediaDir(filesDir: File, temp: File?): File = (temp ?: File(filesDir, "media")).apply { mkdirs() }

    /** A new, empty database that lives only in memory. It has the saved schema but is never written to disk. */
    fun memoryDb(ctx: Context): AppDb = Room.inMemoryDatabaseBuilder(ctx.applicationContext, AppDb::class.java).build()

    /** A temporary chat cannot outlive its process, so anything left in the folder at launch is a leftover. */
    fun sweep(ctx: Context) = sweep(ctx.cacheDir, System.currentTimeMillis())

    /** The copies an attachment makes go too: a draft has its own by then. A camera picture may be what the restart was for, so it gets a day. */
    internal fun sweep(cache: File, now: Long) {
        File(cache, ROOT).deleteRecursively(); File(cache, PAGES).deleteRecursively(); File(cache, app.caboose.mail.MailFiles.DIR).deleteRecursively()
        cache.listFiles { f -> f.isFile && f.name.startsWith(SHARED) }?.forEach { it.delete() }
        app.caboose.scan.Originals.sweep(cache, now)
        File(cache, CAMERA).listFiles()?.forEach { if (now - it.lastModified() > 86_400_000L) it.delete() }
    }

    private const val ROOT = "temp"
    const val PAGES = "pdf"
    const val CAMERA = "camera"
    const val SHARED = "share-"

    /** The copy Caboose made for a draft, when [path] is one. The message keeps its own file, so the copy can go once it is sent. */
    fun draftCopy(cache: File, path: String?): File? = path?.let(::File)?.takeIf { f ->
        f.parentFile == cache && f.name.startsWith(SHARED) || f.parentFile == File(cache, PAGES) || f.parentFile == File(cache, CAMERA)
    }

    /** One temporary chat: its in-memory database, cache folder, switches, and RAM-only redaction map. [discard] removes all. */
    class Session(
        val db: AppDb,
        val files: Files,
        val privacy: TempChatPrivacyState? = null,
        val redaction: RedactionSession = RedactionSession(),
    ) {
        fun discard() {
            redaction.clear()
            files.discard()
            runCatching { db.close() }
        }
        /** Discards once no flow of the screen reads the database any more, so none of them meets it closed. */
        suspend fun discardUnread() { withTimeoutOrNull(UNREAD_MS) { readers.first { db !in it } }; discard() }
    }

    /** How many flows read each database, see [readsFrom]. */
    private val readers = MutableStateFlow<Map<AppDb, Int>>(emptyMap())
    /** A flow of the screen that reads [db]. A temporary chat's database is closed only once no such flow is left. */
    fun <T> Flow<T>.readsFrom(db: AppDb): Flow<T> =
        onStart { readers.update { it + (db to (it[db] ?: 0) + 1) } }.onCompletion { readers.update { m -> val n = (m[db] ?: 1) - 1; if (n == 0) m - db else m + (db to n) } }
    /** A flow that moved to the other chat ends within moments. The bound is for one that does not, so the memory is given back all the same. */
    private const val UNREAD_MS = 10_000L

    fun start(ctx: Context): Session = Session(memoryDb(ctx), Files(File(ctx.cacheDir, ROOT).resolve("c${System.nanoTime()}")))

    fun start(ctx: Context, prefs: Prefs): Session = Session(
        db = memoryDb(ctx),
        files = Files(File(ctx.cacheDir, ROOT).resolve("c${System.nanoTime()}")),
        privacy = TempChatPrivacyState.forPrefs(prefs),
    )

    /** The files of one temporary chat, all under one folder so that one delete removes them. */
    class Files(val dir: File) {
        @Volatile var closed = false; private set
        /** Once the chat is closed the folder is not made again, so what finishes late cannot be written. */
        fun file(prefix: String, ext: String): File = dir.apply { if (!closed) mkdirs() }.resolve("${prefix}_${System.nanoTime()}.$ext")
        fun discard() { closed = true; dir.deleteRecursively() }
    }

    /** The notes on which tools the chat was given, held in memory instead of preferences. */
    class Memo : Sensor.Memo {
        private val extras = HashMap<String, Set<String>>()
        private val seen = HashMap<String, List<String>>()
        private val marks = HashMap<String, Set<String>>()
        private val pending = HashMap<String, List<String>>()
        private val picks = HashMap<String, Pair<String, List<String>>>()
        override fun extras(conv: String) = extras[conv]
        override fun seen(conv: String, hash: String) = hash in seen[conv].orEmpty()
        override fun marks(conv: String) = marks[conv].orEmpty()
        override fun pending(conv: String) = pending[conv].orEmpty()
        override fun picks(conv: String, hash: String) = picks[conv]?.takeIf { it.first == hash }?.second.orEmpty()
        override fun savePicks(conv: String, hash: String, picks: Collection<String>) { this.picks[conv] = hash to picks.toList() }
        override fun saveMarks(conv: String, marks: Set<String>) { this.marks[conv] = marks }
        override fun savePending(conv: String, pending: Collection<String>) { this.pending[conv] = pending.toList() }
        override fun save(conv: String, hash: String, extras: Set<String>) = saveState(conv, hash, extras, marks[conv].orEmpty(), pending[conv].orEmpty())
        override fun saveState(conv: String, hash: String, extras: Collection<String>, marked: Set<String>, pending: Collection<String>) {
            this.extras[conv] = LinkedHashSet(extras)
            this.marks[conv] = marked
            this.pending[conv] = pending.toList()
            seen[conv] = (seen[conv].orEmpty() + hash).takeLast(50)
        }
    }
}

/** What a turn may recall from Nowledge Mem, for the frozen prompt and for the tail of the newest message. What the phone knows itself is in [AboutDesk]. */
interface Recall {
    suspend fun bundle(chat: String = ""): String?
    suspend fun matches(text: String): List<String>
}

/** A temporary chat recalls nothing and reads no store. */
object NoRecall : Recall {
    override suspend fun bundle(chat: String): String? = null
    override suspend fun matches(text: String): List<String> = emptyList()
}
