package app.caboose.agent

import android.content.Context
import androidx.room.Room
import app.caboose.data.AppDb
import app.caboose.data.Settings
import app.caboose.mem.MemHub
import java.io.File

/**
 * What a temporary chat may touch. The mode is chosen when the chat is created and never changes, so everything
 * here is a pure function of that one flag and the tool block stays byte-stable for the life of the chat.
 */
object TempChat {
    /** Every tool that reads or writes long-term memory, local or Nowledge Mem. */
    val memoryTools: Set<String> = setOf("memory_save", "memory_search") + MemTools.names

    /** The tools a chat may carry. Order is kept. */
    fun offer(defs: List<ToolDef>, temporary: Boolean): List<ToolDef> =
        if (temporary) defs.filterNot { it.name in memoryTools } else defs

    /** Nowledge Mem is read or written only by a saved chat with the global switch on. */
    fun memActive(s: Settings, temporary: Boolean) = !temporary && MemHub.active(s)

    /** The place generated and uploaded files go: the chat's own cache folder when temporary, app storage otherwise. */
    fun mediaDir(filesDir: File, temp: File?): File = (temp ?: File(filesDir, "media")).apply { mkdirs() }

    /** A new, empty database that lives only in memory. It has the saved schema but is never written to disk. */
    fun memoryDb(ctx: Context): AppDb = Room.inMemoryDatabaseBuilder(ctx.applicationContext, AppDb::class.java).build()

    /** A temporary chat cannot outlive its process, so anything left in the folder at launch is a leftover. */
    fun sweep(ctx: Context) { File(ctx.cacheDir, ROOT).deleteRecursively() }

    private const val ROOT = "temp"

    /** One temporary chat: its in-memory database and its cache folder. [discard] removes both. */
    class Session(val db: AppDb, val files: Files) {
        fun discard() {
            files.discard()
            runCatching { db.close() }
        }
    }

    fun start(ctx: Context): Session = Session(memoryDb(ctx), Files(File(ctx.cacheDir, ROOT).resolve("c${System.nanoTime()}")))

    /** The files of one temporary chat, all under one folder so that one delete removes them. */
    class Files(val dir: File) {
        fun file(prefix: String, ext: String): File = dir.apply { mkdirs() }.resolve("${prefix}_${System.nanoTime()}.$ext")
        fun discard() { dir.deleteRecursively() }
    }

    /** The sensor's per-chat notes, held in memory instead of preferences. */
    class Memo : Sensor.Memo {
        private val extras = HashMap<String, Set<String>>()
        private val seen = HashMap<String, List<String>>()
        override fun extras(conv: String) = extras[conv].orEmpty()
        override fun seen(conv: String, hash: String) = hash in seen[conv].orEmpty()
        override fun save(conv: String, hash: String, extras: Set<String>) {
            this.extras[conv] = extras
            seen[conv] = (seen[conv].orEmpty() + hash).takeLast(50)
        }
    }
}

/** What a turn may recall about the user, for the frozen prompt and for the tail of the newest message. */
interface Recall {
    suspend fun bundle(chat: String = ""): String?
    suspend fun matches(text: String): List<String>
    suspend fun local(): List<String>
}

/** A temporary chat recalls nothing and reads no store. */
object NoRecall : Recall {
    override suspend fun bundle(chat: String): String? = null
    override suspend fun matches(text: String): List<String> = emptyList()
    override suspend fun local(): List<String> = emptyList()
}
