package app.caboose.agent

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** The last fault of one part item: a short code, when, and how often since. Never a request, an answer, a key or message text. */
@Serializable
data class FaultRecord(val code: String, val at: Long, val count: Int = 1)

/** A small on-phone store, one file outside the backup. Pure enough to test without a phone. */
class FaultBook(private val file: File?) {
    private val json = Json { ignoreUnknownKeys = true }
    private var map: MutableMap<String, FaultRecord> = load()

    private fun key(part: String, item: String) = "$part:$item"

    @Synchronized
    private fun load(): MutableMap<String, FaultRecord> { val f = file ?: return mutableMapOf(); if (!f.exists()) return mutableMapOf(); return runCatching { json.decodeFromString<Map<String, FaultRecord>>(f.readText()).toMutableMap() }.getOrDefault(mutableMapOf()) }

    @Synchronized
    private fun save() {
        val f = file ?: return
        runCatching { f.parentFile?.mkdirs(); f.writeText(json.encodeToString(map)) }
    }

    @Synchronized
    fun record(part: String, item: String, code: String, now: Long = System.currentTimeMillis()): FaultRecord {
        val k = key(part, item)
        val prev = map[k]
        val next = FaultRecord(code = code.ifBlank { "fault" }.take(160), at = now, count = if (prev == null) 1 else prev.count + 1)
        map[k] = next; save()
        return next
    }

    @Synchronized
    fun clear(part: String, item: String) {
        if (map.remove(key(part, item)) != null) save()
    }

    @Synchronized
    fun get(part: String, item: String): FaultRecord? = map[key(part, item)]

    @Synchronized
    fun all(part: String): Map<String, FaultRecord> = map.filterKeys { it.startsWith("$part:") }.mapKeys { it.key.removePrefix("$part:") }

    @Synchronized
    fun clearPart(part: String) {
        val before = map.size
        map.entries.removeIf { it.key.startsWith("$part:") }
        if (map.size != before) save()
    }
}

/** The app's one fault store, kept in noBackupFilesDir so it is in no backup and goes with the app. */
object SelfHelpFaults {
    @Volatile private var book: FaultBook? = null

    fun of(ctx: Context): FaultBook = book ?: synchronized(this) {
        book ?: FaultBook(File(ctx.applicationContext.noBackupFilesDir, "selfhelp.json")).also { book = it }
    }

    fun record(ctx: Context, part: String, item: String, code: String, now: Long = System.currentTimeMillis()) {
        runCatching { of(ctx).record(part, item, code, now) }
    }

    fun clear(ctx: Context, part: String, item: String) {
        runCatching { of(ctx).clear(part, item) }
    }
}
