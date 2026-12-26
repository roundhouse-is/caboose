package app.caboose.folders

import android.content.Context
import app.caboose.agent.ExplainChats
import app.caboose.data.AppLock
import kotlinx.coroutines.awaitCancellation

/** A chat that belongs under the one lock: an Explain chat on a health folder's paper, or a chat begun on a health folder or from the private notes about a person. */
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

    // The chats whose model was given something of a health folder, with the time. Kept, because a run goes on after Android ended the app.
    private fun told(ctx: Context) = ctx.getSharedPreferences("health_told", Context.MODE_PRIVATE)
    fun tell(ctx: Context, chat: String) {
        if (chat.isEmpty()) return
        val kv = told(ctx); val now = System.currentTimeMillis()
        kv.edit().apply { kv.all.forEach { (k, at) -> if (now - (at as? Long ?: 0) > 7 * 86_400_000L) remove(k) } }.putLong(chat, now).apply()
    }
    /** The answer in [chat] may have words of a health folder that has the lock, so a notice, which can be read on a locked phone, does not repeat it. */
    fun told(ctx: Context, chat: String): Boolean = told(ctx).contains(chat) && AppLock.applies(ctx)

    /** True while the chat stands behind the shut lock: nothing of it is spoken then. */
    suspend fun shut(ctx: Context, chat: String?): Boolean = AppLock.applies(ctx) && AppLock.shut(ctx) && healthFolder(ctx, chat) != null

    /** Returns once [chat] stands behind the shut lock, never for one that is not under it. */
    suspend fun awaitShut(ctx: Context, chat: String) { if (healthFolder(ctx, chat) == null) awaitCancellation(); AppLock.awaitShut(ctx) }

    /** Those of [chats] that stand behind the shut lock. No list, search or tool gives anything of them then but the title that Chats shows. */
    suspend fun shut(ctx: Context, chats: Collection<String>): Set<String> = if (!AppLock.applies(ctx) || !AppLock.shut(ctx)) emptySet() else chats.filter { healthFolder(ctx, it) != null }.toSet()

    /** Those of [chats] that are on a health folder, each with it. */
    suspend fun folders(ctx: Context, chats: Collection<String>): Map<String, Folder> = chats.mapNotNull { c -> healthFolder(ctx, c)?.let { c to it } }.toMap()

    /** The folder whose lock [chat] stands under, null for none. That of [PrivateNotes] has their name, and it is there also when Your people is not any more. */
    suspend fun healthFolder(ctx: Context, chat: String?): Folder? {
        val id = folderId(ctx, chat)
        if (PrivateNotes.of(ctx, chat) > 0) return (FolderDesk.dao(ctx).one(id) ?: Folder(id = id, name = "", state = Folder.REMOVED, createdAt = 0, kind = Folder.PEOPLE)).copy(name = PrivateNotes.NAME, given = "")
        if (id <= 0L) return null
        val dao = FolderDesk.dao(ctx)
        // A chat that only stands under the lock of a folder about health stands under it still when that folder is gone, as long as there is another.
        return dao.one(id)?.takeIf { it.kind == Folder.HEALTH } ?: if (ExplainChats.of(ctx, chat)?.guess == true) dao.allOnce().firstOrNull { it.kind == Folder.HEALTH } else null
    }
}
