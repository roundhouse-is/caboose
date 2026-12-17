package app.caboose.agent

import android.content.Context
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

/**
 * One short line at the tail of the newest user message after the person changed something on a screen opened from this chat.
 * The state before the screen opened is kept per chat; the first message after it compares and clears it.
 */
object SelfHelpTail {
    private const val PREFS = "selfhelp_tail"
    private val inner = MapSerializer(String.serializer(), String.serializer())
    private val map = MapSerializer(String.serializer(), inner)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val lock = Any()

    private fun read(ctx: Context): Map<String, Map<String, String>> = synchronized(lock) {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("before", "").orEmpty()
        if (raw.isBlank()) emptyMap() else runCatching { Json.decodeFromString(map, raw) }.getOrDefault(emptyMap())
    }

    private fun write(ctx: Context, all: Map<String, Map<String, String>>) = synchronized(lock) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("before", Json.encodeToString(map, all)).apply()
    }

    /** The parts whose screen [screen] opens. */
    fun partsForScreen(screen: String): List<String> = when {
        screen.startsWith("server:") -> listOf("server")
        screen == "models" -> listOf("models")
        screen == "search" -> listOf("search")
        screen.startsWith("services") -> listOf("services")
        screen.startsWith("mail:") -> listOf("mail")
        screen == "memory" -> listOf("memory")
        screen.startsWith("run:") || screen == "timetable" -> listOf("runs")
        screen == "phone" -> listOf("phone")
        screen == "tools" -> listOf("tools")
        else -> SelfHelp.PARTS
    }

    /** Takes the state of [parts] now, before the screen opens, and keeps the earliest state of each part for [chat]. */
    fun watch(ctx: Context, chat: String, parts: List<String>) {
        if (chat.isBlank() || parts.isEmpty()) return
        val job = ContextEngine.scope.launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            val now = LinkedHashMap<String, String>()
            for (p in parts) SelfHelpApp.status(ctx, p)?.let { now[p] = SelfHelp.encodeState(it) }
            if (now.isEmpty()) return@launch
            val all = read(ctx).toMutableMap()
            val kept = LinkedHashMap(all[chat].orEmpty())
            now.forEach { (p, state) -> if (p !in kept) kept[p] = state }
            all[chat] = kept
            write(ctx, all)
        }
        jobs[chat] = job
    }

    /** The tail line for [chat] when a watched part changed, else empty. It is used once. */
    suspend fun consume(ctx: Context, chat: String): String {
        jobs.remove(chat)?.join()
        val beforeRaw = synchronized(lock) {
            val all = read(ctx).toMutableMap()
            val one = all.remove(chat) ?: return@synchronized null
            write(ctx, all)
            one
        } ?: return ""
        val before = beforeRaw.mapNotNull { (p, raw) -> SelfHelp.readState(raw)?.let { p to it } }.toMap()
        val after = before.keys.mapNotNull { p -> SelfHelpApp.status(ctx, p)?.let { p to it } }.toMap()
        val line = SelfHelp.changedTail(before, after) ?: return ""
        return "\n\n[$line]"
    }
}
