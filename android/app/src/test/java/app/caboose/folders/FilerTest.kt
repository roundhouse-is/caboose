package app.caboose.folders

import app.caboose.drive.*
import app.caboose.mail.MapKv
import app.caboose.mail.PlainBox
import app.caboose.ui.FilingWords
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.ZoneId

/** Papers in the person's Drive, against the stand-in of the backup. */
class FilerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val drive = FakeDrive()
    private val store = DriveStore(MapKv(), PlainBox())
    private val api = DriveApi(OkHttpClient(), drive.hosts, DriveTokens(store, OkHttpClient(), drive.hosts) { 1_000 }::get) { drive.heal() }
    private val place = DriveFiled(api, "sam@example.com")
    private var dao = FakeFolders(); private var now = 1_799_000_000_000L
    init { store.put(DriveAccount("sam@example.com", "client-1", "t1", "refresh-1", 3_600_000, DriveAuth.SCOPE)) }
    @After fun stop() { drive.server.shutdown() }

    private val filer get() = FolderFiler(dao, place, tmp.root, { java.io.File(tmp.root, "${it.id}") }, { now }, ZoneId.of("Europe/Berlin")) { name, pieces, f -> f.writeText("$name $pieces") }
    private fun run() = runBlocking { filer.run() }
    private fun fails() = assertThrows(DriveException::class.java) { run() }.fault
    private fun names(of: Long = 5) = drive.files.values.filter { !it.folder && it.props["matter"]?.jsonPrimitive?.content == "$of" }.map { it.name }.sorted()
    private fun mail(id: Long, subject: String, folder: Long = 1) = FolderMail(id = id, folderId = folder, account = "1", box = "all", uid = id, messageId = "<$id@x>", sender = "a@b.example", senderName = "Kestrel", subject = subject, at = 1_797_000_000_000 + id, text = "text $id", place = FolderMail.IN)
    private suspend fun paper(id: Long, name: String, bytes: String, part: Long = 1, folder: Long = 1) {
        val f = dao.insertFile(FolderFile(id = id + 100, folderId = folder, mailId = part, name = name, mime = FolderFile.PDF, size = bytes.length.toLong())); java.io.File(tmp.root, "$f").writeText(bytes)
        dao.insertMail(mail(id, name, folder).copy(paper = FolderMail.ATTACHED, part = part, file = f))
    }
    private fun folder(on: Boolean = true) = runBlocking {
        dao.insert(Folder(id = 1, name = "Laptop repair", state = Folder.KEPT, createdAt = 5, filed = if (on) place.id else ""))
        dao.insertMails(listOf(mail(1, "Your repair: KL/44"), mail(2, "Your repair: KL/44"))); paper(3, "offer.pdf", "one"); paper(4, "offer.pdf", "two", 2); paper(5, "Scan", "three", 1)
    }

    private val all = listOf("2026-12-11 Your repair KL 44 (2).pdf", "2026-12-11 Your repair KL 44.pdf", "Overview.pdf", "Scan.pdf", "offer (2).pdf", "offer.pdf")

    @Test fun papersStandUnderNamesThatAPersonCanRead() {
        folder(); run(); assertEquals(all, names())
        val top = drive.files.values.single { it.name == "Caboose folders" }; val dir = drive.files.values.single { it.name == "Laptop repair" }; assertEquals(top.id, dir.parent); assertTrue(drive.files.values.filter { !it.folder }.all { it.parent == dir.id })
        assertEquals("two", String(drive.files.values.single { it.name == "offer (2).pdf" }.bytes)); assertTrue(runBlocking { api.backups() }.isEmpty())
        val n = drive.log.size; run(); assertEquals("nothing is asked when nothing is new", n, drive.log.size)
        now += 86_400_000; run(); assertEquals("a new day alone is no new overview", n, drive.log.size)
    }

    @Test fun nothingLeavesWithoutAYesForThisPlace() {
        folder(on = false); run(); assertTrue(drive.log.isEmpty())
        runBlocking { dao.setPlace(1, DriveFiled.id("other@example.com")) }; run(); assertTrue("a yes for another account", drive.log.isEmpty())
        runBlocking { dao.setPlace(1, Folder.NOT_FILED) }; run(); assertTrue(drive.log.isEmpty())
    }

    @Test fun theOverviewIsRenewedInItsPlace() = runBlocking {
        folder(); run(); val page = drive.files.values.single { it.name == "Overview.pdf" }; val before = page.bytes
        dao.setSaid(1, "The screen is late."); run()
        assertEquals(all, names()); assertFalse(before.contentEquals(page.bytes)); assertTrue("The screen is late." in String(page.bytes))
    }

    @Test fun itGoesOnAfterAConnectionWasLost() {
        folder(); drive.first = { c -> if (c.startsWith("PUT") && drive.files.size >= 5) drive.error(503, "backendError") else null }
        assertEquals(DriveFault.Busy, fails()); val there = names(); assertTrue(there.size in 1..5)
        assertTrue(FilingWords.state(runBlocking { dao.mailsOnce(1) }, dao.filed.values.map { it.source }.toSet(), "Google Drive").endsWith("not in Google Drive yet."))
        drive.first = { null }; run(); assertEquals(all, names())
    }

    @Test fun afterARestoreNothingIsThereTwice() {
        folder(); run(); val n = drive.files.size; val c = runBlocking { dao.copy() }; dao = FakeFolders()
        runBlocking { FolderWork.replace(dao, FolderCopy(c.folders, c.mails.filter { !it.isPaper }, c.entries)); paper(13, "offer.pdf", "two", 2); paper(14, "offer.pdf", "four") }
        run(); assertEquals("one new paper", n + 1, drive.files.size); assertEquals("four", String(drive.files.values.single { it.name == "offer (3).pdf" }.bytes))
        run(); assertEquals(n + 1, drive.files.size)
    }

    @Test fun onlyThePersonDeletesThere() = runBlocking {
        folder(); run()
        dao.updateMails(listOf(dao.mails.getValue(3).copy(place = FolderMail.OUT))); run(); assertEquals("Not this is for the phone", all, names())
        dao.setGone(dao.filed.values.filter { it.source == 3L }.map { it.id }, true); run(); assertEquals(all - "offer.pdf", names())
        dao.setPlace(1, Folder.NOT_FILED); run(); assertEquals("off is no delete", all - "offer.pdf", names())
        dao.drop(1); run(); assertEquals("nor is the folder on the phone", all - "offer.pdf", names()); assertTrue(dao.filed.isEmpty())
    }

    @Test fun aDeletedFolderTakesItsCopiesOnceThePageIsLeft() = runBlocking {
        folder(); run(); dao.setGone(dao.filed.keys.toList(), true); dao.setState(1, Folder.REMOVED); run(); assertEquals("it can still be undone", all, names())
        dao.drop(1); drive.first = { drive.error(503, "backendError") }; assertEquals(DriveFault.Busy, fails()); assertTrue("it waits", dao.filed.isNotEmpty())
        drive.first = { null }; run(); assertTrue(names().isEmpty()); assertTrue(dao.filed.isEmpty())
        assertTrue("somebody may have put something into the folder", drive.files.values.any { it.name == "Laptop repair" })
    }

    @Test fun twoMattersOfOneNameDoNotMix() = runBlocking {
        folder(); dao.insert(Folder(id = 2, name = "Laptop repair", state = Folder.KEPT, createdAt = 6, filed = place.id)); dao.insertMails(listOf(mail(21, "Hello", 2))); run()
        assertEquals(listOf("Laptop repair", "Laptop repair (2)"), drive.files.values.filter { it.folder && it.parent.isNotEmpty() }.map { it.name }); assertEquals(listOf("2026-12-11 Hello.pdf", "Overview.pdf"), names(6)); assertEquals(all, names())
    }

    /** A folder of the phone, which keeps no marks. */
    private class Shelf : FiledPlace {
        val files = linkedMapOf<String, String>()
        override val id = "folder:shelf"
        override suspend fun dir(f: Folder, known: String?, taken: Set<String>) = f.name
        override suspend fun there(dir: String, f: Folder) = files.keys.map { FiledCopy(it, it) }
        override suspend fun put(dir: String, f: Folder, name: String, mime: String, mark: String, from: java.io.File, onto: String?): FiledCopy { files[onto ?: name] = from.readText(); return FiledCopy(onto ?: name, name) }
        override suspend fun same(c: FiledCopy, mark: String, from: java.io.File, made: Boolean) = made || files[c.ref] == from.readText()
        override suspend fun delete(ref: String) { files.remove(ref) }
    }

    @Test fun theKeptOverviewOfAnOlderFolderIsNotWrittenOver() = runBlocking {
        val shelf = Shelf().apply { files["Overview.pdf"] = "older" }; folder(); dao.setPlace(1, shelf.id)
        val f = FolderFiler(dao, shelf, tmp.root, { java.io.File(tmp.root, "${it.id}") }, { now }, ZoneId.of("Europe/Berlin")) { name, pieces, to -> to.writeText("$name $pieces") }
        f.run(); assertEquals("older", shelf.files["Overview.pdf"]); assertTrue("Laptop repair" in shelf.files.getValue("Overview (2).pdf"))
        dao.setSaid(1, "The screen is late."); f.run(); assertEquals("older", shelf.files["Overview.pdf"]); assertTrue("The screen is late." in shelf.files.getValue("Overview (2).pdf")); assertFalse("Overview (3).pdf" in shelf.files)
    }

    @Test fun thePlaceIsWhereBackupsGo() {
        val s = app.caboose.data.Settings(); val d = DriveView("sam@example.com")
        assertNull(FilingPlace.of(s, null)); assertEquals("drive:sam@example.com", FilingPlace.of(s, d)!!.id); assertEquals("drive:sam@example.com", FilingPlace.of(s.copy(backupUri = "content://x", backupDrive = true), d)!!.id)
        assertFalse(FilingPlace.of(s.copy(backupUri = "content://x"), d)!!.drive); assertNull(FilingPlace.of(s.copy(backupUri = "content://x", backupDrive = true), null))
    }

    @Test fun whatIsMissingIsSaidInPlainWords() {
        val l = listOf(mail(1, "a"), mail(2, "b"), mail(3, "c").copy(paper = FolderMail.SHARED))
        assertEquals("1 paper and 2 mails are not in Google Drive yet.", FilingWords.state(l, emptySet(), "Google Drive")); assertEquals("1 paper is not in Google Drive yet.", FilingWords.state(l, setOf(1, 2), "Google Drive")); assertEquals("Everything is in Google Drive.", FilingWords.state(l, setOf(1, 2, 3), "Google Drive"))
    }
}
