package app.caboose.documents

import app.caboose.agent.KeptLog
import app.caboose.agent.KeptTurn
import app.caboose.agent.ToolKit
import app.caboose.data.DocVersion
import app.caboose.data.Document
import app.caboose.data.DocumentDao
import app.caboose.data.Message
import app.caboose.docs.DocRef
import app.caboose.docs.DocText
import app.caboose.docs.DocTool
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.ConcurrentHashMap

/** The documents of one chat as the model gets to know of them. They are read by the tool for attached files, by parts. */
class DocsOf(private val docs: List<Document>, private val newest: suspend (Long) -> DocVersion?) {
    val refs: List<DocRef> = docs.map { DocRef(it.name, "", ref(it.id), whole = false) }
    /** What a chat with documents carries, also where the window has room for few tools. */
    val tools: Set<String> = if (docs.isEmpty()) emptySet() else setOf(DocTool.NAME, DocWrite.NAME)

    suspend fun texts(): Map<String, DocText> = docs.mapNotNull { d -> newest(d.id)?.let { ref(d.id) to text(it.text, d.kind) } }.toMap()

    /** [unseen] during a turn: a request with the words only shows none of the calls. */
    fun unseen(log: KeptLog, tools: Boolean) = unseen(if (tools) log.byId.values.mapNotNull { KeptTurn.decode(it.rounds) } else emptyList())
    /** [tail] during a turn of [chat] that may use [kit]. */
    suspend fun tail(chat: String, log: KeptLog, kit: ToolKit, plain: Boolean, history: List<Message>): String {
        val has = { n: String -> kit.defs.any { it.name == n } }
        val write = has(DocWrite.NAME)
        return tail(DocOpen.of(chat), unseen(log, has(DocTool.NAME) && !plain), history, has(DocTool.NAME), if (write) DocPictures.hint(DocPictures.of(history)) else "", write)
    }

    /** Those whose whole text is in none of the calls that the model sees again. */
    fun unseen(turns: List<KeptTurn>): List<DocRef> {
        val seen = turns.flatMap { t -> t.rounds.flatMap { it.calls } }.filter { it.name == DocWrite.NAME }.mapNotNull { DocCall.read(it.args)?.takeIf { c -> c.text != null }?.name }
        val ids = seen.mapNotNull { DocTurn.find(docs, it)?.id }.map(::ref)
        return refs.filter { it.id !in ids }
    }

    /**
     * What the model cannot know from the chat itself, for the newest message only: the document on the screen, a version that the person
     * put back since the last message, one that the last answer did not finish, and the names of those it does not see. Blank without any of it.
     */
    suspend fun tail(open: Long?, unseen: List<DocRef>, history: List<Message>, canRead: Boolean, pictures: String = "", canWrite: Boolean = false): String {
        val last = history.filter { it.role == "user" }.dropLast(1).lastOrNull()?.createdAt ?: 0
        val l = mutableListOf<String>()
        docs.firstOrNull { it.id == open }?.let { d -> newest(d.id)?.let { v -> l += "On the user's screen: the document \"${d.name}\", version ${v.number}, ${count(text(v.text, d.kind).total)}." } }
        docs.forEach { d -> newest(d.id)?.takeIf { it.byUser && it.createdAt > last }?.let { l += "The user went back to an earlier text of \"${d.name}\"." + if (canRead) " Read it with ${DocTool.NAME} before you change it." else "" } }
        if (canWrite) docs.forEach { d -> newest(d.id)?.takeIf { !it.whole && !it.byUser && it.createdAt > last }?.let { l += "\"${d.name}\" is not finished: you were stopped. Its text ends with: \"${it.text.trimEnd().takeLast(160)}\". To go on, write the rest with ${DocWrite.NAME}, change and only put." } }
        if (canRead && unseen.isNotEmpty()) l += "Documents of this chat: " + unseen.takeLast(8).joinToString(", ") { "\"${it.name}\"" } + ". ${DocTool.NAME} reads them."
        if (pictures.isNotEmpty()) l += pictures
        return if (l.isEmpty()) "" else l.joinToString(" ", "\n\n[", "]")
    }

    companion object {
        suspend fun load(dao: DocumentDao, chat: String) = DocsOf(dao.of(chat)) { dao.newest(it) }
        private fun ref(id: Long) = "document-$id"
        private fun count(n: Int) = if (n == 1) "1 part" else "$n parts"
        internal fun text(text: String, kind: String) = DocText(DocText.PART, DocParts.of(text, kind).map { text.substring(it.from, it.to).trim('\n') })
    }
}

/** The document on the screen, with its chat. */
object DocOpen {
    val now = MutableStateFlow<Pair<String, Long>?>(null)
    fun of(chat: String): Long? = now.value?.takeIf { it.first == chat }?.second
}

/** The documents whose answer is asked for again, until that answer starts. */
object DocAgain {
    private val docs = ConcurrentHashMap<String, List<Long>>()
    fun put(chat: String, ids: List<Long>) { if (ids.isEmpty()) docs.remove(chat) else docs[chat] = ids }
    fun take(chat: String): List<Long> = docs.remove(chat).orEmpty()
}
