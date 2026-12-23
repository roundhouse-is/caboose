package app.caboose.folders

import app.caboose.scan.PictureLook
import app.caboose.scan.Reader
import app.caboose.ui.FolderWords
import app.caboose.ui.ManyWords
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Round 6: one speaker row per file, copies hold no words, handoff on leave, health and bill readers. */
class Round6Test {
    private val zone = ZoneId.of("Europe/Berlin")
    private val at = LocalDate.parse("2026-11-03").atStartOfDay(zone).toInstant().toEpochMilli()

    private fun mail(id: Long, folder: Long, at: Long = this.at) = FolderMail(folderId = folder, account = "1", box = "INBOX", uid = id, messageId = "<m$id@example>",
        sender = "office@example.test", senderName = "Office", subject = "Mail $id", at = at, text = "Text $id", place = FolderMail.IN, readAt = at, filesAt = at)

    private fun photoRow(folder: Long, parent: FolderMail, file: Long, at: Long) = FolderPapers.of(parent, "IMG.jpg", file, "", at)

    @Test fun newerPhotoCopySpeaksWithTheOlderPhotoRowOnEverySurface() {
        val folder = Folder(id = 1, name = "Repair", createdAt = 1)
        val parent1 = mail(1, 1, at)
        val parent2 = mail(2, 1, at + 1000)
        val first = photoRow(1, parent1, 7, at).copy(id = 10, photoKind = PictureLook.SCREEN, shows = "A booking on a screen.", text = "Booking KL-4471902", reader = Reader.SERVER, filesAt = at, readAt = at, lookedAt = at)
        val copy = FolderPapers.twin(parent2, "IMG.jpg", 7, at + 1000).copy(id = 20, folderId = 1)
        val mails = listOf(parent1, parent2, first, copy)
        val g = FolderPapers.groups(listOf(first, copy), listOf(FolderFile(id = 7, folderId = 1, mailId = parent1.id, name = "IMG.jpg", mime = "image/jpeg", size = 1))).single()
        assertEquals("the newer copy asks the speaker row", first.id, g.speaker.id)
        assertEquals(first.id, g.speaker.id)
        assertEquals(first.id, g.words!!.id)
        assertEquals("Picture of a screen", ManyWords.title(g))
        assertEquals("", ManyWords.detail(g))
        val whole = FolderWhole(folder, mails, emptyList(), zone)
        val page = FolderAsk.page(whole, 4_000)
        assertTrue(page, "Papers: " in page && "A booking on a screen." in page && "what the picture seems to show" in page)
        val found = FolderAsk.found(whole, listOf("KL-4471902"), 4_000)
        assertTrue("the model finds the words of the speaker row: $found", "Booking KL-4471902" in found)
        var unsure = first.copy(photoKind = PictureLook.UNSURE)
        val fromCopyMenu = FolderPapers.speaker(copy, listOf(unsure, copy))
        assertEquals(unsure.id, fromCopyMenu.id)
        assertTrue("Read it as a paper comes from the speaker kind", PictureLook.menuAsPaper(fromCopyMenu.photoKind))
        assertFalse("the copy has no kind of its own", PictureLook.menuAsPaper(copy.photoKind))
        assertEquals("the page of the copy uses the speaker title", FolderPapers.title(FolderPapers.speaker(copy, mails)), ManyWords.title(g))
    }

    @Test fun m2AHealthLetterInTwoMailsIsReadForHealthOnce()   = runBlocking {
        val dao = FakeFolders()
        val fid = dao.insert(Folder(name = "Your health", state = Folder.KEPT, createdAt = 1000, kind = Folder.HEALTH))
        val parent1 = dao.insertMail(mail(1, fid).copy(text = ""))
        val parent2 = dao.insertMail(mail(2, fid, at + 1000).copy(text = ""))
        val file = dao.insertFile(FolderFile(folderId = fid, mailId = parent1, name = "letter.pdf", mime = FolderFile.PDF, size = 10))
        val page = "Praxis Dr. Beispiel\nKöln, 03.11.2026\nDiagnosen:\nArterielle Hypertonie I10.90 G (Dauerdiagnose)\nMedikation:\nRamipril 5 mg 1-0-0 bei arterieller Hypertonie"
        val answer = """{"letter_date":"2026-11-03","date_quote":"Köln, 03.11.2026","medicines":[{"name":"Ramipril","strength":"5 mg","dose_words":"1-0-0","per_day":"1","for":"1","for_quote":"bei arterieller Hypertonie","quote":"Ramipril 5 mg 1-0-0 bei arterieller Hypertonie"}],"diagnoses":[{"words":"Arterielle Hypertonie","translation":"High blood pressure","code":"I10.90","certainty":"G","chronic_quote":"Arterielle Hypertonie I10.90 G (Dauerdiagnose)","quote":"Arterielle Hypertonie I10.90 G (Dauerdiagnose)"}]}"""
        val first = dao.insertMail(photoRow(fid, dao.mails.getValue(parent1), file, at).copy(text = page, reader = Reader.SERVER, filesAt = at, readAt = at))
        val copy = dao.insertMail(FolderPapers.twin(dao.mails.getValue(parent2), "letter.pdf", file, at + 1000))
        var asked = 0
        val work = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { sys, _ -> if (sys.startsWith("You read a paper from a person's health")) { asked++; answer } else "" } }, { at }, zone, "English")
        work.healthRead(fid)
        assertEquals("the copy has no words and is skipped", 1, asked)
        assertEquals(1, dao.entriesOnce(fid).count { it.kind == "diagnosis" })
        assertTrue(first != copy)
    }

    @Test fun healthReadSkipsLookedPictureKindsAndUnreadCountSkipsThemToo() = runBlocking {
        val dao = FakeFolders()
        val fid = dao.insert(Folder(name = "Your health", state = Folder.KEPT, createdAt = 1000, kind = Folder.HEALTH))
        val parent = dao.insertMail(mail(1, fid).copy(text = ""))
        val page = "Praxis Dr. Beispiel\nKöln, 03.11.2026\nDiagnosen:\nArterielle Hypertonie I10.90 G (Dauerdiagnose)"
        val answer = """{"letter_date":"2026-11-03","date_quote":"Köln, 03.11.2026","diagnoses":[{"words":"Arterielle Hypertonie","translation":"High blood pressure","code":"I10.90","certainty":"G","chronic_quote":"Arterielle Hypertonie I10.90 G (Dauerdiagnose)","quote":"Arterielle Hypertonie I10.90 G (Dauerdiagnose)"}]}"""
        val parentRow = dao.mails.getValue(parent)
        val label = dao.insertMail(photoRow(fid, parentRow, 11, at).copy(text = page, reader = Reader.SERVER, filesAt = at, readAt = at,
            photoKind = PictureLook.LABEL, shows = "A medicine box.", lookedAt = at))
        val thing = dao.insertMail(photoRow(fid, parentRow, 12, at).copy(text = page, reader = Reader.SERVER, filesAt = at, readAt = at,
            photoKind = PictureLook.THING, shows = "A chair.", lookedAt = at))
        val unsure = dao.insertMail(photoRow(fid, parentRow, 13, at).copy(text = page, reader = Reader.SERVER, filesAt = at, readAt = at,
            photoKind = PictureLook.UNSURE, shows = "A blurry photo.", lookedAt = at))
        val added = dao.insertMail(FolderPapers.added(fid, FolderMail.CAMERA, "photo.jpg", at, page).copy(file = 14, readAt = at))
        var asked = 0
        val work = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { sys, _ ->
            if (sys.startsWith("You read a paper from a person's health")) { asked++; answer } else ""
        } }, { at }, zone, "English")
        work.healthRead(fid)
        assertEquals("only the picture the person added is read", 1, asked)
        val entries = dao.entriesOnce(fid)
        assertTrue("health values come only from the added picture", entries.isNotEmpty() && entries.all { it.sourceId == added })
        assertEquals("a looked label, thing or unsure row is not unread",
            listOf(added), HealthBring.unreadPaperIds(dao.mailsOnce(fid).filter { it.isPaper }, emptySet()))
    }

    @Test fun m3ABillOnTheOlderRowIsFoundForThePaperWithANewerCopy() {
        val parent1 = mail(1, 1, at)
        val parent2 = mail(2, 1, at + 1000)
        val first = photoRow(1, parent1, 7, at).copy(id = 10, text = "Invoice 4471\nTotal 84.00 EUR", filesAt = at, readAt = at)
        val copy = FolderPapers.twin(parent2, "invoice.pdf", 7, at + 1000).copy(id = 20, folderId = 1)
        val info = FolderBill.Info(payee = "Stromwerk Beispiel", amount = "84.00", currency = "EUR", due = "2026-12-30")
        val step = FolderEntry(folderId = 1, kind = "step", label = FolderBill.PAY, words = FolderBill.pay(info), quote = "Total 84.00 EUR", source = FolderEntry.MAIL, sourceId = first.id, at = at, plan = FolderBill.write(info))
        val mails = listOf(parent1, parent2, first, copy)
        val g = FolderPapers.groups(listOf(first, copy), listOf(FolderFile(id = 7, folderId = 1, mailId = parent1.id, name = "invoice.pdf", mime = FolderFile.PDF, size = 1))).single()
        val line = BillMail.mailLine(g.speaker, listOf(step), LocalDate.parse("2026-12-20"), mails)
        assertTrue("the bill is found on the speaker row: $line", line != BillMail.NO_BILL && "84.00 EUR" in line)
        assertEquals(first.id, g.speaker.id)
    }

    @Test fun labelPictureInYourBillsIsNoBillAndKeepsTheBillOfItsMail() = runBlocking {
        val dao = FakeFolders()
        val work = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> """{"entries":[]}""" } }, { at }, zone, "English")
        val id = work.bills()
        val mailText = "Stromwerk Beispiel\nRechnung Nr. R-100\nRechnungsbetrag 84,00 EUR\nZahlbar bis 30.12.2026\nIBAN: DE89 3704 0044 0532 0130 00"
        val mailId = dao.insertMail(mail(1, id).copy(sender = "billing@example.test", senderName = "Stromwerk Beispiel", subject = "Invoice R-100", text = mailText, readAt = 0))
        work.read(id)
        assertEquals("the mail made one bill", 1, dao.entriesOnce(id).count { FolderBill.of(it) != null && !it.gone })
        val label = dao.insertMail(mail(2, id).copy(sender = "billing@example.test", senderName = "Stromwerk Beispiel", subject = "label.jpg", text = "Typenschild\nDE89 3704 0044 0532 0130 00\n84,00 EUR",
            paper = FolderMail.ATTACHED, part = mailId, file = 1, photoKind = PictureLook.LABEL, shows = "A type plate.", reader = Reader.SERVER, lookedAt = at + 2000, readAt = 0))
        work.read(id)
        val bills = dao.entriesOnce(id).filter { FolderBill.of(it) != null && !it.gone }
        assertEquals("only the bill of the mail remains", listOf(mailId), bills.map { it.sourceId })
        assertTrue("the label made no step", dao.entriesOnce(id).none { it.sourceId == label && it.kind == "step" })
    }

    @Test fun aPictureNobodyHasLookedAtSaysSoOnItsPage() {
        val row = FolderMail(folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "office@example.test", senderName = "Office", subject = "IMG.jpg",
            at = at, text = "", place = FolderMail.IN, paper = FolderMail.ATTACHED, file = 1)
        assertEquals("Not looked at yet.", FolderWords.paperText(row))
        val read = row.copy(filesAt = 5, reader = Reader.SERVER, lookedAt = 5, photoKind = PictureLook.PAPER)
        assertEquals("No words were found in it.", FolderWords.paperText(read))
        assertEquals("Dear customer", FolderWords.paperText(read.copy(text = "Dear customer")))
    }

    @Test fun aPaperPutBackAfterItsFactsWereReadIsSpokenForByItsWords() {
        val parent1 = mail(1, 1, at)
        val parent2 = mail(2, 1, at + 1000)
        val text = "Alpha one\nother column line\nbeta two\ngamma three\n2026-12-21 09:00"
        val putBack = photoRow(1, parent1, 7, at).copy(id = 10, text = "", reader = "", title = "", photoKind = "", shows = "", lookedAt = 0, filesAt = 50, readAt = 60)
        val speaker = photoRow(1, parent2, 7, at + 1000).copy(id = 20, folderId = 1, text = text, reader = Reader.SERVER, photoKind = PictureLook.PAPER,
            shows = "", lookedAt = 80, filesAt = 70, readAt = 70)
        val mails = listOf(parent1, parent2, putBack, speaker)
        val booking = FolderEntry(folderId = 1, kind = Leg.KIND, words = "Train to Berlin", value = "2026-12-21 09:00", quote = "2026-12-21 09:00",
            source = FolderEntry.MAIL, sourceId = putBack.id, at = at)
        val doubtful = FolderEntry(folderId = 1, kind = "event", words = "Alpha beta gamma", quote = "Alpha one beta two gamma three",
            source = FolderEntry.MAIL, sourceId = putBack.id, at = at, doubt = FolderEntry.COMPARE)
        val state = FolderState(mails, listOf(booking, doubtful), zone)
        assertFalse("the booking day is read from the paper that speaks", state.dayless(booking))
        assertTrue("the scattered sentence is checked against the same paper", state.unchecked(doubtful))
    }

    @Test fun aPictureAfterThreeCutOffTriesIsNotShownAsNotLookedAtYet() {
        val row = FolderMail(folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "office@example.test", senderName = "Office", subject = "IMG.jpg",
            at = at, text = "", place = FolderMail.IN, paper = FolderMail.ATTACHED, file = 1)
        assertEquals("Not looked at yet.", FolderWords.paperText(row.copy(lookedAt = -2)))
        assertEquals("No words were found in it.", FolderWords.paperText(row.copy(lookedAt = -3)))
    }
}
