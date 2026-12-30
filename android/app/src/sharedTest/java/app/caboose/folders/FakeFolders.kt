package app.caboose.folders

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** In-memory folder tables for the tests, on the JVM and on a phone. */
class FakeFolders : FolderDao {
    val folders = LinkedHashMap<Long, Folder>(); val mails = LinkedHashMap<Long, FolderMail>(); val entries = LinkedHashMap<Long, FolderEntry>(); private var n = 0L
    override fun shelf(): Flow<List<Folder>> = flowOf(folders.values.toList())
    override fun shelfMails(): Flow<List<FolderMail>> = flowOf(mails.values.toList())
    override fun shelfEntries(): Flow<List<FolderEntry>> = flowOf(entries.values.toList())
    override suspend fun keptOnce() = folders.values.filter { it.state == Folder.KEPT }
    override fun flow(id: Long): Flow<Folder?> = flowOf(folders[id])
    override suspend fun one(id: Long) = folders[id]
    override fun mails(id: Long) = flowOf(mails.values.toList())
    /** The papers that a recheck of bills loaded. */
    val loaded = mutableListOf<Long>()
    override suspend fun asking() = entries.values.filter { "\"check\":true" in it.plan }
    override suspend fun turnedAway() = folders.values.filter { it.kind == Folder.BILLS && it.state == Folder.KEPT && entries.values.any { e -> e.folderId == it.id && e.kind == "event" && e.label.isEmpty() && e.plan.startsWith("{") && mails[e.sourceId]?.let { m -> m.added && m.place == FolderMail.IN && m.readAt > 0 } == true } }.map { it.id }
    override suspend fun mailsOf(ids: List<Long>) = ids.distinct().mapNotNull { mails[it] }.also { l -> loaded += l.map { it.id } }
    override suspend fun mailsOnce(id: Long) = mails.values.filter { it.folderId == id }.sortedByDescending { it.at }
    override fun entries(id: Long) = flowOf(entries.values.toList())
    override suspend fun entriesOnce(id: Long) = entries.values.filter { it.folderId == id }.sortedByDescending { it.at }
    /** Like the real tables, which give a number only to a row that has none. */
    private fun id(own: Long) = if (own == 0L) ++n else own.also { n = maxOf(n, it) }
    override suspend fun insert(f: Folder) = id(f.id).also { folders[it] = f.copy(id = it) }
    override suspend fun updateFolder(f: Folder) { folders[f.id] = f }
    override suspend fun insertMails(l: List<FolderMail>) = l.map { m -> id(m.id).also { mails[it] = m.copy(id = it) } }
    override suspend fun insertMail(m: FolderMail) = id(m.id).also { mails[it] = m.copy(id = it) }
    override suspend fun dropMails(ids: List<Long>) = ids.forEach { mails.remove(it) }
    override suspend fun insertEntries(l: List<FolderEntry>) = l.map { e -> id(e.id).also { entries[it] = e.copy(id = it) } }
    override suspend fun dropEntries(ids: List<Long>) = ids.forEach { entries.remove(it) }
    val secrets = LinkedHashMap<Long, PrivateNote>()
    override fun privateNotes(id: Long) = flowOf(secrets.values.filter { it.folderId == id })
    override suspend fun privateOnce(id: Long) = secrets.values.filter { it.folderId == id }
    override suspend fun allPrivate() = secrets.values.toList()
    override suspend fun insertPrivate(l: List<PrivateNote>) = l.map { e -> id(e.id).also { secrets[it] = e.copy(id = it) } }
    override suspend fun updatePrivate(l: List<PrivateNote>) = l.forEach { secrets[it.id] = it }
    override suspend fun dropPrivate(ids: List<Long>) = ids.forEach { secrets.remove(it) }
    override suspend fun any() = folders.values.any { it.state == Folder.KEPT || it.state == Folder.CLOSED }
    override suspend fun updateMails(l: List<FolderMail>) = l.forEach { mails[it.id] = it }
    override suspend fun updateEntries(l: List<FolderEntry>) = l.forEach { entries[it.id] = it }
    override suspend fun setState(id: Long, state: String) { folders[id] = folders[id]!!.copy(state = state) }
    override suspend fun setGiven(id: Long, given: String) { folders[id] = folders[id]!!.copy(given = given) }
    override suspend fun setTold(id: Long, told: String) { folders[id] = folders[id]!!.copy(told = told) }
    override suspend fun setBoxes(id: Long, boxes: String) { folders[id] = folders[id]!!.copy(boxes = boxes) }
    override suspend fun setTrip(id: Long, trip: String) { folders[id] = folders[id]!!.copy(trip = trip) }
    override suspend fun setKind(id: Long, kind: String) { folders[id] = folders[id]!!.copy(kind = kind) }
    override suspend fun setSaid(id: Long, said: String) { folders[id] = folders[id]!!.copy(said = said) }
    override suspend fun setName(id: Long, name: String) { folders[id] = folders[id]!!.copy(name = name) }
    override suspend fun confirm(entry: Long) { entries[entry] = entries[entry]!!.copy(confirmed = true) }
    override suspend fun allOnce() = folders.values.toList()
    override suspend fun allMails() = mails.values.toList()
    override suspend fun allEntries() = entries.values.toList()
    override suspend fun setChecked(id: Long, at: Long) { folders[id] = folders[id]!!.copy(checkedAt = at) }
    override suspend fun setSeen(id: Long, at: Long) { folders[id] = folders[id]!!.copy(seenAt = maxOf(folders[id]!!.seenAt, at)) }
    override suspend fun drop(id: Long) { folders.remove(id); mails.values.removeAll { it.folderId == id }; entries.values.removeAll { it.folderId == id } }
    override suspend fun clear() = folders.keys.toList().forEach { drop(it) }
    override suspend fun purge(id: Long) { folders.remove(id) }
    override suspend fun sweep(before: Long) {}
    val filed = LinkedHashMap<Long, Filed>()
    override fun filed(id: Long) = flowOf(filed.values.filter { it.folderId == id })
    override suspend fun allFiled() = filed.values.toList()
    override suspend fun putFiled(f: Filed) { id(f.id).let { filed[it] = f.copy(id = it) } }
    override suspend fun dropFiled(ids: List<Long>) = ids.forEach { filed.remove(it) }
    override suspend fun setGone(ids: List<Long>, gone: Boolean) = ids.forEach { filed[it] = filed[it]!!.copy(gone = gone) }
    override suspend fun clearFiled() { filed.values.removeAll { !it.gone } }
    override suspend fun setPlace(id: Long, place: String) { folders[id] = folders[id]!!.copy(filed = place) }
    val files = LinkedHashMap<Long, FolderFile>()
    override fun files(id: Long) = flowOf(files.values.filter { it.folderId == id })
    override suspend fun allFiles() = files.values.toList()
    override suspend fun file(id: Long): FolderFile? = files[id]
    override suspend fun insertFile(f: FolderFile) = id(f.id).also { files[it] = f.copy(id = it) }
    override suspend fun updateFiles(l: List<FolderFile>) = l.forEach { files[it.id] = it }
    override suspend fun dropFiles(ids: List<Long>) = ids.forEach { files.remove(it) }
    override suspend fun setPaper(paper: Long, file: Long) { mails[paper] = mails[paper]!!.copy(file = file) }
    override suspend fun setCodes(paper: Long, codes: String) { mails[paper] = mails[paper]!!.copy(codes = codes) }
    override suspend fun setWords(paper: Long, text: String, at: Long, reader: String) { mails[paper] = mails[paper]!!.let { it.copy(text = text, filesAt = at, reader = reader, readAt = if (text.isEmpty()) at else it.readAt) } }
    override suspend fun setLook(paper: Long, text: String, at: Long, reader: String, kind: String, shows: String) {
        mails[paper]?.let { m ->
            mails[paper] = m.copy(text = text, filesAt = at, reader = reader, readAt = if (text.isEmpty()) at else m.readAt, photoKind = kind, shows = shows, lookedAt = at)
        }
    }
    override suspend fun beginReading(paper: Long, at: Long) { mails[paper]?.let { mails[paper] = it.copy(filesAt = at, lookedAt = if (it.lookedAt < 0) it.lookedAt - 1 else -1) } }
    override suspend fun takeBackReading(paper: Long, at: Long) { mails[paper]?.let { if (it.filesAt == at && it.text.isEmpty() && it.photoKind.isEmpty()) mails[paper] = it.copy(filesAt = 0, lookedAt = 0) } }
    override suspend fun markOldLook(paper: Long, at: Long): Int {
        val m = mails[paper] ?: return 0
        if (m.paper.isEmpty() || m.photoKind.isNotEmpty() || m.photoBy.isNotEmpty() || m.filesAt <= 0 || m.text.isEmpty() || m.lookedAt != 0L) return 0
        mails[paper] = m.copy(lookedAt = at); return 1
    }
    override suspend fun clearOldLook(paper: Long, at: Long): Int {
        val m = mails[paper] ?: return 0
        if (m.lookedAt != at || m.photoKind.isNotEmpty() || m.photoBy.isNotEmpty()) return 0
        mails[paper] = m.copy(lookedAt = 0); return 1
    }
    override suspend fun finishOldLook(paper: Long, kind: String, by: String, at: Long): Int {
        val m = mails[paper] ?: return 0
        if (m.lookedAt != at || m.photoKind.isNotEmpty() || m.photoBy.isNotEmpty()) return 0
        mails[paper] = m.copy(photoKind = kind, photoBy = by); return 1
    }
    override suspend fun undoOldLook(folder: Long): Int {
        val l = mails.values.filter { it.folderId == folder && it.photoBy == "old" && it.place == FolderMail.IN }
        l.forEach { mails[it.id] = it.copy(photoKind = "", photoBy = "person") }
        return l.size
    }
    override suspend fun setFiles(mail: Long, at: Long) { mails[mail] = mails[mail]!!.copy(filesAt = at) }
}
