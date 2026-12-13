package app.caboose.ui

import app.caboose.docs.Reading
import app.caboose.turns.Turn
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Files that have to be read before they can be sent. A file stays with the chat it was added to, also when another one is open by the time
 * it is ready: there it is neither shown nor sent, and nothing there waits for it. Used on the main thread only.
 */
class FileDesk {
    class Read(var home: Turn, val file: Reading, val job: Job? = null) { fun at(r: Reading) = Read(home, r, job) }

    /** What is being read or waits for its turn, oldest first. */
    val reads = MutableStateFlow<Map<Long, Read>>(emptyMap())
    private var last = 0L
    private val ready = mutableListOf<Pair<Turn, List<Attachment>>>()

    fun add(home: Turn, file: Reading, job: (Long) -> Job): Long { val id = ++last; reads.update { it + (id to Read(home, file)) }; val j = job(id); reads.update { l -> l[id]?.let { l + (id to Read(it.home, it.file, j)) } ?: l }; return id }
    fun page(id: Long, r: Reading) = reads.update { l -> l[id]?.let { l + (id to it.at(r)) } ?: l }
    /** The line above the text box of [open], null when nothing of it is being read. */
    fun line(open: Turn): Reading? = reads.value.values.firstOrNull { same(it.home, open) }?.file

    /** The file [id] is read. Returns the chat it belongs to, null when that reading was stopped. */
    fun done(id: Long): Turn? { val h = reads.value[id]?.home; reads.update { it - id }; return h }
    /** Keeps [items] until [home] is open again. */
    fun keep(home: Turn, items: List<Attachment>) { if (!home.temporary) ready += home to items }
    /** What became ready for [open] while another chat was open. Each is handed out once. */
    fun take(open: Turn): List<Attachment> = ready.filter { same(it.first, open) }.also { ready.removeAll(it) }.flatMap { it.second }

    fun stop(open: Turn) { val mine = reads.value.filterValues { same(it.home, open) }; reads.update { it - mine.keys }; mine.values.forEach { it.job?.cancel() } }
    /** A chat that has not begun became a temporary one, with all that is in its text box. */
    fun move(from: Turn, to: Turn) = reads.value.values.filter { same(it.home, from) }.forEach { it.home = to }

    companion object {
        /** A saved chat has a new [Turn] each time it is opened, and there is one chat that has not begun. A temporary chat is only itself. */
        fun same(a: Turn, b: Turn) = a === b || (!a.temporary && !b.temporary && a.chat == b.chat)
    }
}
