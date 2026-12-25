package app.caboose.data

import app.caboose.documents.DocKind
import app.caboose.documents.DocWeb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the texts say to [query]: the line of each chat and the place in each document. [late] has the chats, and the documents as "p" with their id, that came after the first were shown. */
data class TextHits(val query: String, val lines: Map<String, String>, val papers: List<DocHit>, val late: Set<String> = emptySet(), val done: Boolean = false)

/**
 * The texts of the one search. The texts are read once and kept folded while the search is open. Until that is done the database finds what was typed as it is written.
 * [seen] gives a message without what a search may not find it by, such as the words of a private file.
 */
class SearchTexts(private val dao: ChatDao, private val docs: DocumentDao, private val scope: CoroutineScope,
    /** What the cards of an answer say, from its steps. */
    private val rows: (String) -> String = { "" }, private val seen: (String) -> String = { it }) {
    private class Text(val id: Long, val chat: String, val words: String)
    private class Texts(val messages: List<Text>, val papers: List<Text>)
    private var kept: Deferred<Texts>? = null
    /** What is typed goes ahead of the reading, which holds this for a few messages at a time. */
    private val turn = Mutex()

    private fun all(content: String, cards: String?): String = seen(content) + cards?.let { rows(it).let { r -> if (r.isEmpty()) "" else "\n" + r } }.orEmpty()

    /** Begins to read. It goes on while more is typed. */
    fun open() { texts() }
    private fun texts(): Deferred<Texts> = kept ?: scope.async(Dispatchers.Default) { read() }.also { kept = it }
    /** A text was written, so the next search reads again. One that waits goes on with the new reading. */
    fun changed() = close()
    fun close() { kept?.cancel(); kept = null }
    private fun Deferred<Texts>.there() = isCompleted && !isCancelled
    /** The texts, from a new reading when a change ended the one that was waited for. */
    private suspend fun all(): Texts {
        while (true) try { return texts().await() } catch (e: CancellationException) { currentCoroutineContext().ensureActive(); if (!scope.isActive) throw e }
    }

    private suspend fun read(): Texts {
        val messages = mutableListOf<Text>(); var before = Long.MAX_VALUE
        while (true) {
            val some = turn.withLock { dao.messageTexts(before).also { l -> messages += sift(l) { Text(it.id, it.conversationId, Folded.words(all(it.content, it.cards))) } } }
            before = some.lastOrNull()?.id ?: break
        }
        return Texts(messages, sift(docs.allOnce()) { d -> (d.name + "\n" + d.about + "\n" + shown(d.id, d.kind)).let { Text(d.id, d.conversationId, Folded.words(it)) } })
    }

    /** What a person reads in the document. */
    private suspend fun shown(id: Long, kind: String) = docs.newest(id)?.text.orEmpty().let { if (kind == DocKind.WEB) DocWeb.words(it) else it }
    private suspend fun hit(d: DocItem, q: String): DocHit {
        val t = shown(d.id, d.kind); val at = Folded.of(t).find(Folded.of(q))?.first
        return DocHit(d.id, if (at == null) "" else t.substring(maxOf(0, at - 40), minOf(t.length, at + 80)))
    }

    /** [hits] as the screen may show them, without those that had [w] only in what is not [seen]. */
    private suspend fun shown(hits: List<MessageHit>, w: String) = sift(hits) { h -> val t = all(h.content, h.cards); if (t == h.content) h else h.copy(content = t).takeIf { w in Folded.words(t) } }
    private suspend fun typed(q: String, w: String, papers: List<DocItem>) =
        TextHits(q, matchingLines(shown(dao.searchMessageHits(likeEscape(q), likeEscape(w)), w), q), listOf(q, w).distinct().flatMap { docs.find(it, papers) }.distinctBy { it.id })

    /** All at once when the texts are read by then. Else first what the database finds, and then the rest as well. */
    fun find(words: String, papers: List<DocItem>): Flow<TextHits> = flow {
        val q = words.trim(); val w = Folded.words(q); val texts = texts()
        // A lone accent folds to nothing, which stands everywhere.
        if (w.isEmpty()) return@flow emit(TextHits(q, emptyMap(), emptyList(), done = true))
        val first = (if (texts.there()) null else turn.withLock { typed(q, w, papers) }).takeIf { !texts.there() }
        first?.let { emit(it) }
        val all = all(); val had = first ?: TextHits(q, emptyMap(), emptyList()); val hadPapers = had.papers.map { it.id }.toSet(); val byId = papers.associateBy { it.id }
        val found = sift(all.messages) { t -> t.takeIf { it.chat !in had.lines && w in it.words } }.distinctBy { it.chat }
        val lines = matchingLines(found.map { it.id }.chunked(500).flatMap { shown(dao.messageHits(it), w) }, q)
        val more = sift(all.papers) { t -> if (t.id in hadPapers || w !in t.words) null else byId[t.id]?.let { hit(it, q) } }
        emit(TextHits(q, had.lines + lines, had.papers + more, if (first == null) emptySet() else lines.keys + more.map { "p${it.id}" }, done = true))
    }
}
