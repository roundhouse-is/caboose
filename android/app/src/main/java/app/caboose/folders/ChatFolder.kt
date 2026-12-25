package app.caboose.folders

import android.content.Context
import app.caboose.agent.ExplainChats
import app.caboose.agent.ExplainInfo
import app.caboose.data.BackupDoc
import app.caboose.data.Conversation
import kotlinx.serialization.Serializable

/**
 * The folder that a chat was begun about, in a backup. [folder] and [createdAt] name it as the card of a folder does. [explains] is an Explain
 * chat, and [paper] its paper, 0 where the file has no number for it. [health] says that the chat stood under the lock. [guess]: it is
 * a folder about health, and no paper of it is known to have the name in the chat, so it is only for the lock. A backup that anybody can open has none of
 * these four, since each would sort out the chats about health, see [bare].
 */
@Serializable
data class ChatFolder(val chat: String, val folder: Long, val createdAt: Long, val explains: Boolean = false, val paper: Long = 0, val health: Boolean = false, val guess: Boolean = false) {
    companion object {
        /** What the phone knows of its chats, also of a folder that was deleted: an older backup can bring that one back. */
        private suspend fun held(ctx: Context): List<ChatFolder> {
            val all = FolderDesk.dao(ctx).allOnce().associateBy { it.id }
            val begun = FolderChats.all(ctx).mapNotNull { (chat, card) ->
                val (id, at) = card.split(' ').takeIf { it.size > 1 }?.let { it[0].toLongOrNull() to it[1].toLongOrNull() } ?: return@mapNotNull null
                if (id == null || at == null) null else ChatFolder(chat, id, at, health = all[id]?.let(FolderTool::isHealth) == true)
            }
            return begun + ExplainChats.all(ctx).mapNotNull { (chat, info) -> all[info.folderId]?.let { ChatFolder(chat, it.id, it.createdAt, true, info.paperId, FolderTool.isHealth(it), info.guess) } }
        }

        /** For a backup of [chats]. One whose folder was deleted is as any chat, so it is not in it. [locked]: the backup has a password. */
        suspend fun carried(ctx: Context, chats: List<Conversation>, locked: Boolean): List<ChatFolder> {
            val there = FolderDesk.dao(ctx).allOnce(); val ids = chats.map { it.id }.toSet()
            val rows = held(ctx).filter { r -> r.chat in ids && there.any { it.id == r.folder && it.createdAt == r.createdAt } }
            return if (locked) rows else bare(rows)
        }

        /** Only which chat belongs to which folder. Not even the order tells the Explain chats, which are all about health, from the others. */
        fun bare(rows: List<ChatFolder>): List<ChatFolder> = rows.map { ChatFolder(it.chat, it.folder, it.createdAt) }.distinct().sortedBy { it.chat }

        /** Which chats of [d] are about which folder, where [there] are the folders after the restore, with their [mails], and [held] is what the phone knew before it. */
        fun of(d: BackupDoc, held: List<ChatFolder>, there: List<Folder>, mails: List<FolderMail> = d.folders?.mails.orEmpty()): Found {
            val chats = d.conversations.map { it.id }.toSet()
            val mine = held.filter { it.chat in chats }
            // A backup without a password has no folders and no marks: what the phone knew says which chat is an Explain chat, or its own words do.
            val open = d.folders == null
            val rows = d.chatFolders?.filter { it.chat in chats }?.map { r ->
                val known = mine.firstOrNull { it.explains && it.chat == r.chat && it.folder == r.folder && it.createdAt == r.createdAt }
                when {
                    r.paper > 0 -> r
                    known != null && (open || r.explains) -> r.copy(explains = true, paper = known.paper, guess = known.guess && (open || r.guess))
                    open && there.any { it.id == r.folder && it.createdAt == r.createdAt && FolderTool.isHealth(it) } && d.conversations.any { it.id == r.chat && explained(d, it) } -> r.copy(explains = true)
                    else -> r
                }
            } ?: (mine + d.conversations.filter { c -> mine.none { it.chat == c.id } && explained(d, c) }.map { c ->
                val health = there.filter(FolderTool::isHealth); val name = c.title.removePrefix(HealthWords.explainTitle(""))
                val own = mails.filter { m -> m.subject == name && health.any { it.id == m.folderId } }.map { it.folderId }.distinct().singleOrNull()
                // Not sure whose it is: it goes under the lock of a folder about health, and no button leads to it. Only with no such folder is it lost.
                val f = health.firstOrNull { it.id == own } ?: health.firstOrNull()
                ChatFolder(c.id, f?.id ?: 0, f?.createdAt ?: 0, true, health = true, guess = f != null && own == null)
            })
            val (kept, lost) = rows.partition { r -> there.any { it.id == r.folder && it.createdAt == r.createdAt } }
            val known = kept.map { it.chat }.toSet()
            return Found(kept, lost.filter { (it.health || open && d.chatFolders != null) && it.chat !in known }.map { it.chat }.distinct().size)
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
            val found = of(d, held(ctx), there, d.folders?.mails ?: FolderDesk.dao(ctx).allMails()); val names = d.conversations.associate { it.id to it.title.removePrefix(HealthWords.explainTitle("")) }
            val (explain, begun) = found.kept.partition { it.explains }
            FolderChats.replace(ctx, begun.associate { it.chat to "${it.folder} ${it.createdAt}" })
            ExplainChats.replace(ctx, explain.associate { r -> r.chat to ExplainInfo(r.folder, r.paper, there.first { it.id == r.folder }.name.ifBlank { HealthWords.TITLE }, names[r.chat].orEmpty(), r.guess) })
            return found.lost
        }
    }

    /** [lost]: chats whose folder is not on the phone now. Of a backup with a password only those that stood under the lock, of one without it all. */
    class Found(val kept: List<ChatFolder>, val lost: Int)
}
