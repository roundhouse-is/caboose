package app.caboose.actions

import app.caboose.agent.AgentEvent
import app.caboose.agent.Answer
import app.caboose.agent.Gates
import app.caboose.agent.OpenGate
import app.caboose.agent.ToolStep
import app.caboose.data.FakePrefs
import app.caboose.data.Prefs
import app.caboose.mail.PlainBox
import app.caboose.folders.Filed
import app.caboose.folders.Folder
import app.caboose.folders.FolderCare
import app.caboose.folders.FolderCopy
import app.caboose.folders.FolderDao
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderFile
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderState
import app.caboose.folders.FolderWork
import app.caboose.letters.Letter
import app.caboose.letters.LetterItem
import app.caboose.letters.LetterNote
import app.caboose.mail.MailStore
import app.caboose.mail.MapKv
import app.caboose.mail.Reminder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ActionsMutationTest {
    private class LocalFolderDao : FolderDao {
        val folders = LinkedHashMap<Long, Folder>()
        val mails = LinkedHashMap<Long, FolderMail>()
        val entries = LinkedHashMap<Long, FolderEntry>()
        var nextId = 1L

        override fun shelf(): Flow<List<Folder>> = flowOf(folders.values.toList())
        override fun shelfMails(): Flow<List<FolderMail>> = flowOf(mails.values.toList())
        override fun shelfEntries(): Flow<List<FolderEntry>> = flowOf(entries.values.toList())
        override suspend fun any(): Boolean = folders.isNotEmpty()
        override suspend fun keptOnce(): List<Folder> = folders.values.filter { it.state == Folder.KEPT }
        override suspend fun allOnce(): List<Folder> = folders.values.toList()
        override suspend fun allMails(): List<FolderMail> = mails.values.toList()
        override suspend fun allEntries(): List<FolderEntry> = entries.values.toList()
        override fun flow(id: Long): Flow<Folder?> = flowOf(folders[id])
        override suspend fun one(id: Long): Folder? = folders[id]
        override fun mails(id: Long): Flow<List<FolderMail>> = flowOf(mails.values.filter { it.folderId == id })
        override suspend fun asking() = emptyList<FolderEntry>()
        override suspend fun turnedAway() = emptyList<Long>()
        override suspend fun mailsOf(ids: List<Long>) = ids.mapNotNull { mails[it] }
        override suspend fun mailsOnce(id: Long): List<FolderMail> = mails.values.filter { it.folderId == id }
        override fun entries(id: Long): Flow<List<FolderEntry>> = flowOf(entries.values.filter { it.folderId == id })
        override suspend fun entriesOnce(id: Long): List<FolderEntry> = entries.values.filter { it.folderId == id }
        override suspend fun insert(f: Folder): Long { val id = if (f.id == 0L) nextId++ else f.id; folders[id] = f.copy(id = id); return id }
        override suspend fun updateFolder(f: Folder) { folders[f.id] = f }
        override suspend fun insertMails(l: List<FolderMail>): List<Long> = l.map { insertMail(it) }
        override suspend fun insertMail(m: FolderMail): Long { val id = if (m.id == 0L) nextId++ else m.id; mails[id] = m.copy(id = id); return id }
        override suspend fun dropMails(ids: List<Long>) { ids.forEach { mails.remove(it) } }
        override suspend fun insertEntries(l: List<FolderEntry>): List<Long> = l.map { e -> val id = if (e.id == 0L) nextId++ else e.id; entries[id] = e.copy(id = id); id }
        override suspend fun dropEntries(ids: List<Long>) { ids.forEach { entries.remove(it) } }
        override fun privateNotes(id: Long): Flow<List<app.caboose.folders.PrivateNote>> = flowOf(emptyList())
        override suspend fun privateOnce(id: Long): List<app.caboose.folders.PrivateNote> = emptyList()
        override suspend fun allPrivate(): List<app.caboose.folders.PrivateNote> = emptyList()
        override suspend fun insertPrivate(l: List<app.caboose.folders.PrivateNote>): List<Long> = emptyList()
        override suspend fun updatePrivate(l: List<app.caboose.folders.PrivateNote>) {}
        override suspend fun dropPrivate(ids: List<Long>) {}
        override suspend fun updateMails(l: List<FolderMail>) { l.forEach { mails[it.id] = it } }
        override suspend fun updateEntries(l: List<FolderEntry>) { l.forEach { entries[it.id] = it } }
        override suspend fun setState(id: Long, state: String) { folders[id]?.let { folders[id] = it.copy(state = state) } }
        override suspend fun setGiven(id: Long, given: String) { folders[id]?.let { folders[id] = it.copy(given = given) } }
        override suspend fun setSaid(id: Long, said: String) { folders[id]?.let { folders[id] = it.copy(said = said) } }
        override suspend fun setName(id: Long, name: String) { folders[id]?.let { folders[id] = it.copy(name = name) } }
        override suspend fun setTold(id: Long, told: String) { folders[id]?.let { folders[id] = it.copy(told = told) } }
        override suspend fun setBoxes(id: Long, boxes: String) { folders[id]?.let { folders[id] = it.copy(boxes = boxes) } }
        override suspend fun setTrip(id: Long, trip: String) { folders[id]?.let { folders[id] = it.copy(trip = trip) } }
        override suspend fun setKind(id: Long, kind: String) { }
        override suspend fun setChecked(id: Long, at: Long) { folders[id]?.let { folders[id] = it.copy(checkedAt = at) } }
        override suspend fun setSeen(id: Long, at: Long) { folders[id]?.let { folders[id] = it.copy(seenAt = maxOf(it.seenAt, at)) } }
        override suspend fun confirm(entry: Long) { entries[entry]?.let { entries[entry] = it.copy(confirmed = true) } }
        override suspend fun drop(id: Long) { folders.remove(id) }
        override suspend fun clear() { folders.clear(); mails.clear(); entries.clear() }
        override fun files(id: Long): Flow<List<FolderFile>> = flowOf(emptyList())
        override suspend fun allFiles(): List<FolderFile> = emptyList()
        override suspend fun file(id: Long): FolderFile? = null
        override suspend fun insertFile(f: FolderFile): Long = 0L
        override suspend fun updateFiles(l: List<FolderFile>) {}
        override suspend fun dropFiles(ids: List<Long>) {}
        override suspend fun setFiles(mail: Long, at: Long) {}
        override suspend fun setPaper(paper: Long, file: Long) {}
        override suspend fun setCodes(paper: Long, codes: String) {}
        override suspend fun setWords(paper: Long, text: String, at: Long, reader: String) {}
        override suspend fun setLook(paper: Long, text: String, at: Long, reader: String, kind: String, shows: String) {
            mails[paper]?.let { m -> mails[paper] = m.copy(text = text, filesAt = at, reader = reader, readAt = if (text.isEmpty()) at else m.readAt, photoKind = kind, shows = shows, lookedAt = at) }
        }
        override suspend fun beginReading(paper: Long, at: Long) { mails[paper]?.let { mails[paper] = it.copy(filesAt = at, lookedAt = -1) } }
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
        override fun filed(id: Long): Flow<List<Filed>> = flowOf(emptyList())
        override suspend fun allFiled(): List<Filed> = emptyList()
        override suspend fun putFiled(f: Filed) {}
        override suspend fun dropFiled(ids: List<Long>) {}
        override suspend fun setGone(ids: List<Long>, gone: Boolean) {}
        override suspend fun clearFiled() {}
        override suspend fun setPlace(id: Long, place: String) {}
        override suspend fun purge(id: Long) {}
        override suspend fun sweep(before: Long) {}
    }

    @Test fun `gate resolve handles allow once, always for this tool, not now, and late tap`() {
        val prefs = Prefs(FakePrefs(), PlainBox())
        val d1 = CompletableDeferred<Boolean>()
        val g1 = OpenGate("g1", "c1", "Laptop repair", isRun = false, temporary = false, at = 1L, gate = AgentEvent.Gate(ToolStep("s1", "email.send", "{}", "waiting", risk = "phone"), "Send mail?", d1, tool = "email_send"))
        Gates.put(g1)
        assertTrue(Gates.openFlow.value.any { it.id == "g1" })
        assertTrue(Gates.resolve("g1", allow = true, always = true, prefs = prefs))
        assertTrue(d1.getCompleted())
        assertEquals(Answer.Yes, g1.gate.answer)
        assertEquals("auto", prefs.value.toolPerm["email_send"])
        // Second tap fails cleanly ("Already answered")
        assertFalse(Gates.resolve("g1", allow = true, always = false, prefs = prefs))

        val d2 = CompletableDeferred<Boolean>()
        val g2 = OpenGate("g2", "c2", "Chat", isRun = false, temporary = false, at = 2L, gate = AgentEvent.Gate(ToolStep("s2", "alarm.set", "{}", "waiting", risk = "phone"), "Set alarm?", d2, tool = "alarm_set"))
        Gates.put(g2)
        assertTrue(Gates.resolve("g2", allow = false, always = false, prefs = prefs))
        assertFalse(d2.getCompleted())
        assertEquals(Answer.No, g2.gate.answer)
        assertNull(prefs.value.toolPerm["alarm_set"])
    }

    @Test fun `done on folder step changes original folder and undo reverts it`() = runBlocking {
        val dao = LocalFolderDao()
        val fid = dao.insert(Folder(name = "Flat on Elm Street", state = Folder.KEPT, createdAt = 100L))
        dao.insertEntries(
            listOf(
                FolderEntry(
                    folderId = fid,
                    kind = "step",
                    words = "E-sign the flat contract",
                    who = "person",
                    due = "2026-12-31",
                    quote = "Please sign.",
                    source = FolderEntry.SAID,
                    sourceId = -1L,
                    at = 100L,
                    fix = FolderEntry.MINE,
                    fixedAt = 100L,
                ),
            ),
        )
        val work = FolderWork(dao, { emptyList() }, { error("unused") }, clock = { 200L }, zone = ZoneId.of("UTC"))
        val care = FolderCare(work)
        val before = FolderState(dao.mailsOnce(fid), dao.entriesOnce(fid), ZoneId.of("UTC"))
        assertTrue(before.next?.yours == true)

        val doneId = care.done(fid)!!
        val after = FolderState(dao.mailsOnce(fid), dao.entriesOnce(fid), ZoneId.of("UTC"))
        assertFalse(after.next?.yours == true)

        work.untell(fid, listOf(doneId))
        val reverted = FolderState(dao.mailsOnce(fid), dao.entriesOnce(fid), ZoneId.of("UTC"))
        assertTrue(reverted.next?.yours == true)
    }

    @Test fun `done on letter step mutates original letter note and undone reverts it`() {
        val today = LocalDate.of(2026, 12, 17)
        val letter = Letter(
            sender = "Elm Water",
            date = "2026-12-01",
            country = "DE",
            says = "Water bill",
            items = listOf(LetterItem(kind = LetterItem.DO, words = "Pay the water bill", value = "2026-12-15", quote = "Pay 64.20 EUR.")),
        )
        val note = LetterNote(letter = letter)
        val done = note.did(listOf(0), today)
        assertEquals("2026-12-17", done.doneOn)
        assertEquals("2026-12-17", done.letter.items[0].doneOn)
        assertTrue(done.letter.items.none { it.open })

        val undone = done.undone()
        assertNull(undone.doneOn)
        assertNull(undone.letter.items[0].doneOn)
        assertTrue(undone.letter.items[0].open)
    }

    @Test fun `mail store reminder removal and restore`() {
        val store = MailStore(MapKv())
        val r = Reminder(id = "r1", threadRef = "<1@x.example>", person = "kestrel@x.example", due = 1000L, label = "Follow up")
        store.update { it.copy(reminders = listOf(r)) }
        assertEquals(1, store.value.reminders.size)
        store.update { it.copy(reminders = it.reminders.filter { x -> x.id != "r1" }) }
        assertTrue(store.value.reminders.isEmpty())
    }
}
