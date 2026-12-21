package app.caboose.folders

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDate
import java.time.ZoneId

/** Make changes of Tidy up, its one Undo, and what an unticked row teaches. The iPhone has the same in FolderTidyTests. */
class FolderTidyMakeTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val day = LocalDate.of(2026, 12, 14).atStartOfDay(zone).toInstant().toEpochMilli()

    private fun folder(id: Long, name: String) = Folder(id = id, name = name, state = Folder.KEPT, createdAt = 1000L + id, checkedAt = 1000L, said = Folder.NONE)
    private fun mail(id: Long, from: String, subject: String, messageId: String) = FolderMail(id = id, folderId = 1, account = "1", box = "all", uid = id,
        messageId = messageId, sender = from, senderName = from.substringBefore('@'), subject = subject, at = day, text = subject, place = FolderMail.IN, fits = "yes", readAt = day)

    private suspend fun seeded(): Pair<FakeFolders, List<TidyProposal>> {
        val dao = FakeFolders()
        dao.insert(folder(1, "Trip to Lyon")); dao.insert(folder(2, "Car service"))
        dao.insertMails(listOf(mail(10, "service@garage-nordlicht.example", "Service due for CA-8841", "<garage@nordlicht.example>"),
            mail(11, "receipts@taxis-lyon.example", "Your ride receipt", "<taxi@taxis.example>")))
        fun tf(id: Long) = runBlocking { TidyFolder(dao.one(id)!!, dao.mailsOnce(id), dao.entriesOnce(id)) }
        val proposals = listOf(
            TidyProposal(key = "move", verb = TidyVerb.MOVE, folderId = 1, folderName = "Trip to Lyon", mailId = 10, title = "Service due for CA-8841",
                toId = 2, toName = "Car service", reason = "About the car", mark = FolderTidy.marks(tf(1), tf(2))),
            TidyProposal(key = "out", verb = TidyVerb.TAKE_OUT, folderId = 1, folderName = "Trip to Lyon", mailId = 11, title = "Your ride receipt",
                reason = "Dated 2 November; the trip was 12 to 16 December", mark = FolderTidy.mark(tf(1))),
        )
        return dao to proposals
    }

    private fun work(dao: FakeFolders) = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "{}" } }, { day }, zone)

    @Test fun makeChangesMakesBothAndOneUndoPutsThemBack() = runBlocking {
        val (dao, proposals) = seeded()
        val w = work(dao)
        val r = w.tidyMake(proposals, setOf("move", "out"))
        assertEquals(2, r.made); assertEquals(0, r.skipped)
        assertEquals("1 moved, 1 taken out.", r.summary)
        assertEquals("the garage mail is in Car service", FolderMail.IN, dao.mailsOnce(2).single { it.messageId == "<garage@nordlicht.example>" }.place)
        assertEquals(FolderMail.OUT, dao.mailsOnce(1).single { it.id == 10L }.place)
        assertEquals("the taxi mail is out of the trip", FolderMail.OUT, dao.mailsOnce(1).single { it.id == 11L }.place)
        w.undoMake(r)
        assertEquals(listOf(FolderMail.IN, FolderMail.IN), dao.mailsOnce(1).sortedBy { it.id }.map { it.place })
        assertTrue("Car service has no mail again", dao.mailsOnce(2).isEmpty())
    }

    @Test fun anUntickedRowIsKeptByThePersonAndNotProposedAgain() = runBlocking {
        val (dao, proposals) = seeded()
        suspend fun asked() = FolderTidy.propose(listOf(1L, 2L).map { TidyFolder(dao.one(it)!!, dao.mailsOnce(it), dao.entriesOnce(it)) }, focus = 1,
            today = LocalDate.of(2026, 12, 14), nowMs = day, zone = zone, asks = TidyAsks(belongs = { _, m -> m.id != 10L }))
        assertTrue("before, the garage mail is asked about", asked().any { it.mailId == 10L })
        val r = work(dao).tidyMake(proposals, setOf("out"))
        assertEquals(1, r.made)
        val garage = dao.mailsOnce(1).single { it.id == 10L }
        assertEquals(FolderMail.IN, garage.place); assertTrue("the person kept it", garage.byPerson)
        assertTrue(dao.mailsOnce(2).isEmpty())
        val again = asked()
        assertTrue("not asked again: $again", again.none { it.mailId == 10L })
    }

    // ---- Keep: the other answer of a row, remembered per folder and mail

    private val hr = mail(20, "people@northwind-works.example", "Your contract", "<contract@northwind.example>").copy(folderId = 3)
    private val away = mail(21, "lena.berg@northwind-works.example", "Away until 4 January", "<away@northwind.example>").copy(folderId = 3, auto = true,
        text = "I am out of the office until 4 January. For contract questions write to people@northwind-works.example.")

    private suspend fun workFolder(): FakeFolders = FakeFolders().apply {
        insert(folder(3, "Northwind contract")); insertMails(listOf(hr, away))
    }
    private suspend fun proposeFor(folders: List<TidyFolder>) = FolderTidy.propose(folders, focus = 3, today = LocalDate.of(2026, 12, 14), nowMs = day, zone = zone,
        asks = TidyAsks(belongs = { _, m -> m.id != 21L }))
    private suspend fun proposeOn(dao: FakeFolders) = proposeFor(listOf(TidyFolder(dao.one(3)!!, dao.mailsOnce(3), dao.entriesOnce(3))))

    @Test fun keepingEveryRowChangesNothingAndRecordsEachKeep() = runBlocking {
        val (dao, proposals) = seeded()
        val r = work(dao).tidyMake(proposals, emptySet())
        assertEquals(0, r.made); assertEquals(0, r.skipped); assertEquals(2, r.kept)
        assertEquals("2 kept.", r.summary)
        val mails = dao.mailsOnce(1).sortedBy { it.id }
        assertEquals(listOf(FolderMail.IN, FolderMail.IN), mails.map { it.place })
        assertTrue("both are the person's word now", mails.all { it.byPerson })
        assertTrue("nothing went to Car service", dao.mailsOnce(2).isEmpty())
    }

    @Test fun aKeptTakeOutIsNeverProposedAgainAlsoAfterABackup() = runBlocking {
        val dao = workFolder()
        val first = proposeOn(dao)
        val row = first.single()
        assertEquals(TidyVerb.TAKE_OUT, row.verb); assertEquals(21L, row.mailId)
        work(dao).tidyMake(first, emptySet())
        assertTrue("kept: not proposed again", proposeOn(dao).isEmpty())
        val d = app.caboose.data.BackupDoc(createdAt = 1_700_000_000_000, conversations = emptyList(), messages = emptyList(), memories = emptyList(), automations = emptyList(),
            servers = emptyList(), chatModel = "auto", imageModel = "image", sttModel = "t", ttsModel = "s", ttsVoice = "v", theme = "system", instructions = "",
            toolOn = emptyMap(), toolPerm = emptyMap(), folders = FolderCopy(dao.allOnce(), dao.allMails(), dao.allEntries()))
        val bytes = app.caboose.data.BackupFiles.pack(d, app.caboose.data.BackupCodec.headerOf(d, 0, 0, false, true), emptyList(), "a good passphrase")
        val back = app.caboose.data.BackupFiles.open(bytes, "a good passphrase").doc.folders!!
        val restored = TidyFolder(back.folders.single(), back.mails, back.entries)
        assertTrue("the keep came back with the backup", restored.mails.single { it.id == 21L }.byPerson)
        assertTrue("not proposed again after a restore", proposeFor(listOf(restored)).isEmpty())
    }

    @Test fun theCheckReadsTheFolderSendersAndThePersonsKeepsLast() = runBlocking {
        val dao = workFolder()
        dao.insertMails(listOf(mail(22, "noreply@parcel.example", "Parcel on its way", "<parcel@parcel.example>").copy(folderId = 3, place = FolderMail.OUT, byPerson = true)))
        work(dao).tidyMake(proposeOn(dao), emptySet())
        val f = TidyFolder(dao.one(3)!!, dao.mailsOnce(3), dao.entriesOnce(3))
        val asked = mail(23, "lena.berg@northwind-works.example", "Signed copy", "<signed@northwind.example>").copy(folderId = 3)
        val st = FolderTidy.belongsState(f, asked, zone)
        assertEquals("the folder first, the person's word last", listOf("folder", "mail", "decided"), st.keys.toList())
        assertEquals(kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("northwind-works.example"))), st["folder"]!!.jsonObject["senders"])
        assertEquals(kotlinx.serialization.json.JsonPrimitive(true), st["mail"]!!.jsonObject["known_sender"])
        val decided = st["decided"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("Away until 4 January" to true, "Parcel on its way" to false),
            decided.map { it["subject"]!!.jsonPrimitive.content to it["belongs"]!!.jsonPrimitive.boolean })
    }

    @Test fun theMainButtonSaysWhatItMakesAndKeeps() {
        assertEquals("Make 2 changes", FolderTidy.makeLabel(2, 0))
        assertEquals("Make 1 change", FolderTidy.makeLabel(1, 0))
        assertEquals("Make 1, keep 1", FolderTidy.makeLabel(1, 1))
        assertEquals("Keep as it is", FolderTidy.makeLabel(0, 2))
        assertEquals("Make 1 change, keep 2 as they are", FolderTidy.makeSpoken(1, 2))
        assertEquals(listOf("Keep here", "Keep in this folder", "Keep apart", "Keep whole", "Keep open"), TidyVerb.entries.map(FolderTidy::keepWord))
        assertEquals("1 taken out, 1 kept.", FolderTidy.doneSummary(listOf(TidyVerb.TAKE_OUT), kept = 1))
    }
}
