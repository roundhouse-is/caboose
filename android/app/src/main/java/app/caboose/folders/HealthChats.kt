package app.caboose.folders

import android.content.Context
import app.caboose.agent.ExplainChats
import app.caboose.data.AppLock

/** A chat that belongs under the one lock: an Explain chat on a health folder's paper, or a chat begun on a health folder. */
object HealthChats {
    /** The folder id named by the chat, or 0 when the chat is not about a folder. */
    fun folderId(ctx: Context, chat: String?): Long {
        if (chat.isNullOrBlank()) return 0L
        ExplainChats.of(ctx, chat)?.folderId?.takeIf { it > 0L }?.let { return it }
        val card = FolderChats.of(ctx, chat)
        return if (card.isNotEmpty()) FolderTool.folder(card) else 0L
    }

    /** True when the chat was begun on the folder [folderId] with Ask about this. */
    fun begunOn(ctx: Context, chat: String?, folderId: Long): Boolean =
        folderId > 0L && !chat.isNullOrBlank() && FolderChats.of(ctx, chat).takeIf { it.isNotEmpty() }?.let { FolderTool.folder(it) == folderId } == true

    /** True while the chat stands behind the shut lock: nothing of it is spoken then. */
    suspend fun shut(ctx: Context, chat: String?): Boolean = AppLock.applies(ctx) && AppLock.shut(ctx) && healthFolder(ctx, chat) != null

    /** Those of [chats] that stand behind the shut lock. No list, search or tool gives anything of them then but the title that Chats shows. */
    suspend fun shut(ctx: Context, chats: Collection<String>): Set<String> = if (!AppLock.applies(ctx) || !AppLock.shut(ctx)) emptySet() else chats.filter { healthFolder(ctx, it) != null }.toSet()

    /** Those of [chats] that are on a health folder, each with it. */
    suspend fun folders(ctx: Context, chats: Collection<String>): Map<String, Folder> = chats.mapNotNull { c -> healthFolder(ctx, c)?.let { c to it } }.toMap()

    suspend fun healthFolder(ctx: Context, chat: String?): Folder? {
        val id = folderId(ctx, chat)
        if (id <= 0L) return null
        val dao = FolderDesk.dao(ctx)
        // A chat that only stands under the lock of a folder about health stands under it still when that folder is gone, as long as there is another.
        return dao.one(id)?.takeIf { it.kind == Folder.HEALTH } ?: if (ExplainChats.of(ctx, chat)?.guess == true) dao.allOnce().firstOrNull { it.kind == Folder.HEALTH } else null
    }
}
