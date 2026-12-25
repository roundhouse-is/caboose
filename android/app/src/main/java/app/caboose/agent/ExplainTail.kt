package app.caboose.agent

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import app.caboose.folders.HealthWords

/**
 * The guide at the tail of the first message of an Explain chat, stored with the turn as any tail. Later messages carry no guide.
 * The same pattern as [SelfHelpTail].
 */
object ExplainTail {
    private const val PREFS = "explain_tail"
    private val map = MapSerializer(String.serializer(), String.serializer())

    private fun read(ctx: Context): Map<String, String> = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString("pending", "").orEmpty().let { raw -> if (raw.isBlank()) emptyMap() else runCatching { Json.decodeFromString(map, raw) }.getOrDefault(emptyMap()) }

    private fun write(ctx: Context, all: Map<String, String>) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("pending", Json.encodeToString(map, all)).apply()
    }

    /** Queues the guide [guide] for the first message of [chat]. */
    fun mark(ctx: Context, chat: String, guide: String = HealthWords.EXPLAIN_GUIDE) {
        if (chat.isBlank() || guide.isBlank()) return
        write(ctx, read(ctx) + (chat to guide))
    }

    /** The guide for [chat], taken once so the first message carries it and no later one does. */
    fun consume(ctx: Context, chat: String): String {
        val all = read(ctx).toMutableMap()
        val g = all.remove(chat) ?: return ""
        write(ctx, all)
        return g
    }

    /** The tail as it ends on the first message: the guide, then the language line. */
    fun firstTail(guide: String, languageLine: String): String =
        if (languageLine.isEmpty()) guide else "$guide\n\n$languageLine"
}

/** The paper an Explain chat was started on, like [app.caboose.folders.FolderChats]. With [guess] the folder is only for the lock, see [app.caboose.folders.ChatFolder]. */
@Serializable
data class ExplainInfo(val folderId: Long = 0L, val paperId: Long = 0L, val name: String = "", val paperName: String = "", val guess: Boolean = false) {
    /** Whether the chat leads to its report. */
    val leads get() = !guess
}

object ExplainChats {
    private const val PREFS = "explain_chats"
    private val map = MapSerializer(String.serializer(), ExplainInfo.serializer())

    private fun read(ctx: Context): Map<String, ExplainInfo> =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("chats", "").orEmpty().let { raw ->
            if (raw.isBlank()) emptyMap() else runCatching { Json.decodeFromString(map, raw) }.getOrDefault(emptyMap())
        }

    private fun write(ctx: Context, all: Map<String, ExplainInfo>) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("chats", Json.encodeToString(map, all)).apply()
    }

    fun mark(ctx: Context, chat: String, info: ExplainInfo) {
        if (chat.isBlank()) return
        record(ctx, chat, info)
        ExplainTail.mark(ctx, chat)
    }

    /** Records only the chat's paper, without queueing the guide, for a chat seeded with its answer. */
    fun record(ctx: Context, chat: String, info: ExplainInfo) {
        if (chat.isBlank()) return
        write(ctx, read(ctx) + (chat to info))
    }

    fun all(ctx: Context): Map<String, ExplainInfo> = read(ctx)
    fun replace(ctx: Context, all: Map<String, ExplainInfo>) = write(ctx, all)

    fun of(ctx: Context, chat: String?): ExplainInfo? = chat?.let { read(ctx)[it] }

    fun forget(ctx: Context, chat: String) {
        write(ctx, read(ctx) - chat)
        ExplainTail.consume(ctx, chat)
    }
}
