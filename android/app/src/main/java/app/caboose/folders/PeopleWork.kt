package app.caboose.folders

import kotlinx.coroutines.sync.withLock
import java.time.Instant

/**
 * What the person writes into Your people, see [People]. No mailbox and no model has a part in it, so nothing is asked after a change. What is
 * taken out leaves the phone at once: nothing reads it a second time, so no mark has to keep it away.
 */
class PeopleWork(private val work: FolderWork) {
    private val dao = work.dao

    /** Your people, made once. One that was closed is given as it is. */
    suspend fun folder(): Long = FolderWork.writing.withLock {
        dao.allOnce().filter { it.isPeople && (it.state == Folder.KEPT || it.state == Folder.CLOSED) }.minByOrNull { it.state == Folder.CLOSED }?.id
            ?: work.clock().let { t -> dao.insert(Folder(name = People.NAME, state = Folder.KEPT, createdAt = t, checkedAt = t, said = Folder.NONE, kind = Folder.PEOPLE, recipe = Recipes.text(Recipes.builtin(Folder.PEOPLE)!!))) }
    }

    /**
     * Writes [change] over the entries with their ids, adds [add] and drops [drop] in one go. An added entry about [FIRST] is about the first
     * added one, which has no id before. Gives what [undo] needs.
     */
    suspend fun save(id: Long, change: List<FolderEntry> = emptyList(), add: List<FolderEntry> = emptyList(), drop: Set<Long> = emptySet()): FolderWork.Was? = FolderWork.writing.withLock {
        if (dao.one(id)?.let { it.isPeople && it.state == Folder.KEPT } != true) return null
        val held = dao.entriesOnce(id); val now = work.clock()
        fun mine(e: FolderEntry) = e.copy(folderId = id, quote = "Added by you", source = FolderEntry.ADDED, sourceId = 0, fix = FolderEntry.MINE, fixedAt = now, at = if (e.at > 0) e.at else now)
        val was = held.filter { h -> h.id in drop || change.any { it.id == h.id } }
        dao.updateEntries(change.filter { c -> held.any { it.id == c.id } }.map(::mine))
        if (drop.isNotEmpty()) dao.dropEntries(drop.toList())
        // What is private about somebody goes with them.
        val notes = if (drop.isEmpty()) emptyList() else dao.privateOnce(id).filter { it.about in drop }; if (notes.isNotEmpty()) dao.dropPrivate(notes.map { it.id })
        val first = add.firstOrNull()?.let { dao.insertEntries(listOf(mine(it).copy(id = 0))).single() }
        val rest = if (add.size < 2) emptyList() else dao.insertEntries(add.drop(1).map { mine(it).copy(id = 0, about = if (it.about == FIRST) first!! else it.about) })
        FolderWork.Was(was, listOfNotNull(first) + rest, notes)
    }

    /** Writes [words] as a private note about [person], or over [old]. What [undo] needs, or null when the folder is not open or the person is not there. */
    suspend fun keepPrivate(id: Long, person: Long, words: String, old: PrivateNote? = null): FolderWork.Was? = FolderWork.writing.withLock {
        val said = words.trim(); val now = work.clock()
        if (said.isEmpty() || dao.one(id)?.let { it.isPeople && it.state == Folder.KEPT } != true || dao.entriesOnce(id).none { it.id == person && it.kind == People.PERSON && it.about == 0L }) return null
        if (old == null) return FolderWork.Was(emptyList(), emptyList(), newNotes = dao.insertPrivate(listOf(PrivateNote(folderId = id, about = person, words = said, at = now))))
        val held = dao.privateOnce(id).firstOrNull { it.id == old.id } ?: return null
        dao.updatePrivate(listOf(held.copy(words = said, changed = now))); FolderWork.Was(emptyList(), emptyList(), listOf(held))
    }
    suspend fun dropPrivate(id: Long, note: Long): FolderWork.Was? = FolderWork.writing.withLock {
        val held = dao.privateOnce(id).firstOrNull { it.id == note } ?: return null
        dao.dropPrivate(listOf(note)); FolderWork.Was(emptyList(), emptyList(), listOf(held))
    }

    /** Writes several people at once, each group as the one of [save]. One [undo] takes them all back. */
    suspend fun saveAll(id: Long, groups: List<List<FolderEntry>>): FolderWork.Was? {
        // Each has a time of their own, since a gift list knows them by it.
        val now = work.clock(); val done = groups.mapIndexedNotNull { i, l -> save(id, add = l.map { it.copy(at = now + i) }) }
        return if (done.isEmpty()) null else FolderWork.Was(done.flatMap { it.entries }, done.flatMap { it.added })
    }

    /** Puts back what [was] has: changed entries as they were, dropped ones under their old ids, and what was added goes. */
    suspend fun undo(id: Long, was: FolderWork.Was) = FolderWork.writing.withLock {
        if (dao.one(id) == null) return@withLock
        val all = dao.entriesOnce(id); val held = all.map { it.id }.toSet(); val (there, away) = was.entries.partition { it.id in held }
        // What was written since about somebody who goes now would stay in the store where no page shows it.
        var out = was.added.toSet(); while (true) { val more = out + all.filter { it.about in out }.map { it.id }; if (more == out) break; out = more }
        dao.updateEntries(there); if (away.isNotEmpty()) dao.insertEntries(away); if (out.isNotEmpty()) dao.dropEntries(out.toList())
        val notes = dao.privateOnce(id); val (stand, went) = was.notes.partition { n -> notes.any { it.id == n.id } }
        if (stand.isNotEmpty()) dao.updatePrivate(stand); if (went.isNotEmpty()) dao.insertPrivate(went)
        (was.newNotes + notes.filter { it.about in out }.map { it.id }).let { if (it.isNotEmpty()) dao.dropPrivate(it) }
    }

    /** Undo on [card], see [PeopleCard.back]. */
    suspend fun back(card: PeopleCard): PeopleCard.Back? = FolderWork.writing.withLock {
        if (dao.one(card.folder)?.createdAt != card.createdAt) return@withLock null
        card.back(dao.entriesOnce(card.folder) + dao.privateOnce(card.folder).map(PeopleCard::stands)).also { b -> dao.updateEntries(b.put)
            val (entries, notes) = b.drop.partition { it > 0 }; if (entries.isNotEmpty()) dao.dropEntries(entries); if (notes.isNotEmpty()) dao.dropPrivate(notes.map { -it }) }
    }

    /** Ticks [entry] off, or opens it again. */
    suspend fun tick(id: Long, entry: Long, done: Boolean): FolderWork.Was? {
        val e = dao.entriesOnce(id).firstOrNull { it.id == entry && (it.kind == People.NEXT || it.kind == People.OWE) && (it.label == People.DONE) != done } ?: return null
        val today = Instant.ofEpochMilli(work.clock()).atZone(work.zone).toLocalDate()
        return save(id, change = listOf(if (done) e.copy(label = People.DONE, value = "$today") else e.copy(label = "", value = "")))
    }

    companion object { const val FIRST = -1L }
}
