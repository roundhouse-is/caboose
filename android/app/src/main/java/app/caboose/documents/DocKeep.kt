package app.caboose.documents

import app.caboose.data.Conversation
import app.caboose.data.DocVersion
import app.caboose.data.Document
import app.caboose.data.DocumentDao
import app.caboose.data.Message

/** What stays of documents beyond the answer that writes them: in a backup, and after Android closed the app. */
object DocKeep {
    /** The documents of [chats] that have a text, and their versions. A file that was changed by hand must not stop a restore half way. */
    fun belonging(chats: List<Conversation>, docs: List<Document>, versions: List<DocVersion>): Pair<List<Document>, List<DocVersion>> {
        val ids = chats.map { it.id }.toSet(); val written = versions.map { it.documentId }.toSet()
        val d = docs.filter { it.conversationId in ids && it.id in written }; val kept = d.map { it.id }.toSet()
        return d to versions.filter { it.documentId in kept }
    }

    /**
     * The cards that an answer still owes its chat after its process was killed. [drafts] are the new documents it was writing, which
     * are stored as after a stop. Those it had stored get the card that comes at the end of an answer. [history] is the chat so far.
     */
    suspend fun rescue(dao: DocumentDao, chat: String, drafts: List<DocLive>, history: List<Message>, now: Long, pictures: suspend () -> List<String>): List<DocCard> {
        val since = history.lastOrNull { it.role == "user" }?.createdAt ?: return emptyList()
        val have = history.mapNotNull(DocCard::of).map { it.doc to it.version }.toSet()
        val done = dao.of(chat).mapNotNull { d -> dao.newest(d.id)?.takeIf { !it.byUser && it.createdAt >= since && (d.id to it.number) !in have }?.let { DocCard(d.id, d.name, d.about, it.number, it.whole, d.kind) } }
        val turn = DocTurn(dao, chat, pictures = pictures) { now }
        drafts.forEach { turn.keep(it.name, it.about, it.kind, it.text, false) }
        return done + turn.cards()
    }
}
