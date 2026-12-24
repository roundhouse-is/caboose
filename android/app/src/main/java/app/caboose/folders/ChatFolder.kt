package app.caboose.folders

import android.content.Context
import app.caboose.agent.ExplainChats
import app.caboose.agent.ExplainInfo
import app.caboose.data.BackupDoc
import app.caboose.data.Conversation
import kotlinx.serialization.Serializable

/**
 * The folder that a chat was begun about, in a backup. [folder] and [createdAt] name it as the card of a folder does. [explains] is an Explain
 * chat, and [paper] its paper, 0 where the file has no number for it. [health] says that the chat stood under the lock, for a file without folders.
 */
@Serializable
data class ChatFolder(val chat: String, val folder: Long, val createdAt: Long, val explains: Boolean = false, val paper: Long = 0, val health: Boolean = false) {
    companion object {
        /** What the phone knows of its chats, also of a folder that was deleted: an older backup can bring that one back. */
        private suspend fun held(ctx: Context): List<ChatFolder> {
            val all = FolderDesk.dao(ctx).allOnce().associateBy { it.id }
            val begun = FolderChats.all(ctx).mapNotNull { (chat, card) ->
                val (id, at) = card.split(' ').takeIf { it.size > 1 }?.let { it[0].toLongOrNull() to it[1].toLongOrNull() } ?: return@mapNotNull null
                if (id == null || at == null) null else ChatFolder(chat, id, at, health = all[id]?.let(FolderTool::isHealth) == true)
            }
            return begun + ExplainChats.all(ctx).mapNotNull { (chat, info) -> all[info.folderId]?.let { ChatFolder(chat, it.id, it.createdAt, true, info.paperId, FolderTool.isHealth(it)) } }
        }

        /** For a backup of [chats]. One whose folder was deleted is as any chat, so it is not in it. */
        suspend fun carried(ctx: Context, chats: List<Conversation>): List<ChatFolder> {
            val there = FolderDesk.dao(ctx).allOnce(); val ids = chats.map { it.id }.toSet()
            return held(ctx).filter { r -> r.chat in ids && there.any { it.id == r.folder && it.createdAt == r.createdAt } }
        }

        /** Which chats of [d] are about which folder, where [there] are the folders after the restore and [held] is what the phone knew before it. */
        fun of(d: BackupDoc, held: List<ChatFolder>, there: List<Folder>): Found {
            val chats = d.conversations.map { it.id }.toSet()
            val mine = held.filter { it.chat in chats }
            val rows = d.chatFolders?.filter { it.chat in chats }?.map { r ->
                if (r.paper > 0) r else r.copy(paper = mine.firstOrNull { it.copy(paper = 0, health = r.health) == r }?.paper ?: 0)
            } ?: (mine + d.conversations.filter { c -> mine.none { it.chat == c.id } && explained(d, c) }.map { c ->
                val health = there.filter(FolderTool::isHealth); val name = c.title.removePrefix(HealthWords.explainTitle(""))
                val own = d.folders?.mails.orEmpty().filter { m -> m.subject == name && health.any { it.id == m.folderId } }.map { it.folderId }.distinct().singleOrNull()
                val f = health.firstOrNull { it.id == own } ?: health.firstOrNull()
                ChatFolder(c.id, f?.id ?: 0, f?.createdAt ?: 0, true, health = true)
            })
            val (kept, lost) = rows.partition { r -> there.any { it.id == r.folder && it.createdAt == r.createdAt } }
            val known = kept.map { it.chat }.toSet()
            return Found(kept, lost.filter { it.health && it.chat !in known }.map { it.chat }.distinct().size)
        }

        /** True when [c] can only have come from Explain on a paper of a health folder: the title and the question are both the app's own words. */
        internal fun explained(d: BackupDoc, c: Conversation): Boolean {
            if (!c.title.startsWith(HealthWords.explainTitle(""))) return false
            val first = d.messages.filter { it.conversationId == c.id && it.role == "user" }.minByOrNull { it.id }?.content?.substringBefore("\n\n[attached: ")?.trim() ?: return false
            return first == HealthWords.EXPLAIN_ASK || first.startsWith(HealthWords.explainAsk("|").substringBefore('|')) && first.endsWith(HealthWords.explainAsk("|").substringAfter('|'))
        }

        /** In the place of what the phone had, since its chats go too. Returns [Found.lost]. Called before the chats are there, so none is seen without its lock. */
        suspend fun restore(ctx: Context, d: BackupDoc): Int {
            val there = d.folders?.folders ?: FolderDesk.dao(ctx).allOnce()
            val found = of(d, held(ctx), there); val names = d.conversations.associate { it.id to it.title.removePrefix(HealthWords.explainTitle("")) }
            val (explain, begun) = found.kept.partition { it.explains }
            FolderChats.replace(ctx, begun.associate { it.chat to "${it.folder} ${it.createdAt}" })
            ExplainChats.replace(ctx, explain.associate { r -> r.chat to ExplainInfo(r.folder, r.paper, there.first { it.id == r.folder }.name.ifBlank { HealthWords.TITLE }, names[r.chat].orEmpty()) })
            return found.lost
        }
    }

    /** [lost]: chats that stood under the lock, and their folder is not on the phone now. */
    class Found(val kept: List<ChatFolder>, val lost: Int)
}
