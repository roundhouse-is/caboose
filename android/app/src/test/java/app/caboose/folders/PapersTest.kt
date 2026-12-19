package app.caboose.folders

import app.caboose.share.PicturePdf
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.OffsetDateTime

/** The papers of the claim in folders.json. */
class PapersTest {
    @get:Rule val tmp = TemporaryFolder()
    private val base = FolderCasesTest()
    private fun JsonObject.s(k: String) = base.run { s(k) }
    private fun JsonObject.l(k: String) = base.run { l(k) }
    private val cases = base.doc.l("papers")

    /** Puts the paper [c] into the folder with its words, as the phone does after it read them. */
    private suspend fun FolderCasesTest.Follow.put(c: JsonObject): Long {
        val m = dao.mailsOnce(id).firstOrNull { it.messageId == base.ten.firstOrNull { m -> m.s("id") == c.s("part") }?.s("messageId") }
        val p = if (m != null) FolderPapers.of(m, c.s("name"), 900, "", time) else FolderPapers.added(id, FolderMail.SHARED, c.s("name"), OffsetDateTime.parse(c.s("at")).toInstant().toEpochMilli())
        val n = dao.insertMail(p); dao.setWords(n, c.s("text"), time, "")
        model.all = model.all + JsonObject(c + mapOf("subject" to JsonPrimitive(c.s("name")), "date" to JsonPrimitive(java.time.Instant.ofEpochMilli(p.at).atZone(base.zone).toOffsetDateTime().toString())))
        work.read(id); return n
    }

    @Test fun aPaperIsCheckedLikeAMail() {
        for (c in cases) base.following {
            val n = put(c); val got = dao.entriesOnce(id).filter { it.sourceId == n }.sortedBy { it.id }
            assertEquals(c.s("about"), c.l("expect").map { Triple(it.s("kind"), it.s("value"), it.s("check")) }, got.map { Triple(it.kind, it.value, it.doubt) })
            assertTrue(dao.mailsOnce(id).single { it.id == n }.readAt > 0)
        }
    }

    @Test fun aPaperChangesNothingAboutWhoWroteLast() = base.following {
        val before = state(); put(cases[1]); val s = state()
        assertEquals(before.inside.map { it.id }, s.inside.map { it.id }); assertEquals(before.they, s.they); assertEquals(1, s.papers.size); assertEquals(before.next!!.words, s.next!!.words)
        assertEquals("no new mail on the shelf", 0, FolderState.fresh(s.mails, dao.one(id)!!.seenAt).size); assertEquals(FolderKey.of(before.mails).senders, FolderKey.of(s.mails).senders)
        assertNotEquals("the folder is asked about the same mail", "receipt.jpg", FolderFollow.answered(s.mails)?.subject)
    }

    @Test fun notThisTakesOutWhatItSaysAndUndoBringsItBack() = base.following {
        val n = put(cases[0]); assertTrue(state().numbers.any { it.value == "2027-118" })
        val old = work.decide(id, n, false); assertTrue(state().papers.isEmpty()); assertTrue(state().numbers.none { it.value == "2027-118" })
        assertTrue("the mail stays", state().inside.any { it.id == state().mails.single { m -> m.id == n }.part })
        work.undo(id, mails = old); assertTrue(state().numbers.any { it.value == "2027-118" })
        val mail = state().mails.single { it.id == n }.part; work.decide(id, mail, false)
        assertTrue("a paper goes with its mail", state().papers.isEmpty() && state().numbers.none { it.value == "2027-118" })
    }

    @Test fun aPaperWaitsUntilItsMailIsRead() {
        val m = FolderMail(id = 1, folderId = 1, account = "1", box = "all", uid = 1, sender = "a@b.example", subject = "", at = 1, text = "x", place = FolderMail.IN)
        val p = FolderPapers.of(m, "a.pdf", 5, "", 9).copy(id = 2, text = "words", filesAt = 9)
        assertFalse(FolderPapers.ready(p, listOf(m, p))); assertTrue(FolderPapers.ready(p, listOf(m.copy(readAt = 1), p))); assertFalse("its words are not there", FolderPapers.ready(p.copy(filesAt = 0, text = ""), listOf(m.copy(readAt = 1), p)))
        assertTrue("one that is too large has nothing to read", FolderPapers.of(m, "big.pdf", 0, FolderPapers.BIG, 9).readAt > 0)
        assertNotEquals("two papers of the person are of two writers", FolderPapers.writer(FolderPapers.added(1, FolderMail.SHARED, "a", 1).copy(id = 7)), FolderPapers.writer(FolderPapers.added(1, FolderMail.SHARED, "b", 1).copy(id = 8)))
    }

    @Test fun aRestoredFolderFindsItsPapersAgain() = base.following {
        put(cases[0]); val own = put(cases[1]); dao.setPaper(own, dao.insertFile(FolderFile(id = 901, folderId = id, mailId = own, name = "receipt.jpg", mime = "image/jpeg", size = 3)))
        val c = dao.copy(); assertEquals("only what the person put in", listOf(901L), c.files.map { it.id })
        val to = FakeFolders(); FolderWork.replace(to, c); val l = to.mailsOnce(id)
        assertEquals(0L, l.single { it.subject == "offer.pdf" }.file); assertEquals(901L, l.single { it.subject == "receipt.jpg" }.file); assertTrue("read once", l.filter { it.isPaper }.all { it.readAt > 0 })
        assertEquals(dao.entriesOnce(id).size, to.entriesOnce(id).size); assertEquals(listOf(901L), to.allFiles().map { it.id })
    }

    @Test fun aScanHasANameOfItsOwn() {
        val d = LocalDate.parse("2026-12-14"); assertEquals("Scan of 14 December 2026", FolderPapers.name(d, emptyList())); assertEquals("Scan of 14 December 2026, 3", FolderPapers.name(d, listOf("Scan of 14 December 2026", "Scan of 14 December 2026, 2")))
    }

    @Test fun photosBecomeThePagesOfOnePdf() {
        fun jpeg(w: Int, h: Int) = tmp.newFile().apply { val out = java.io.ByteArrayOutputStream(); javax.imageio.ImageIO.write(java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB), "jpg", out); writeBytes(out.toByteArray()) }
        val a = jpeg(60, 80); val b = jpeg(90, 30); assertEquals(Triple(60, 80, 3), PicturePdf.size(a.readBytes())); assertNull(PicturePdf.size(ByteArray(40)))
        val out = java.io.ByteArrayOutputStream(); PicturePdf.write(listOf(a, b), out); val s = String(out.toByteArray(), Charsets.ISO_8859_1)
        assertTrue(s.startsWith("%PDF-1.4")); assertTrue("/Count 2" in s); assertTrue("/MediaBox [0 0 631.5 842.0]" in s && "/MediaBox [0 0 842.0 280.7]" in s)
        val table = s.substring(s.lastIndexOf("startxref")).lines()[1].toInt(); assertTrue(s.startsWith("xref\n0 9\n", table))
        Regex("(\\d{10}) 00000 n").findAll(s.substring(table)).forEachIndexed { i, m -> assertTrue(s.startsWith("${i + 1} 0 obj", m.groupValues[1].toInt())) }
        // The pages of the papers are put behind the pages of the document.
        val more = String(app.caboose.share.PdfMore.add(out.toByteArray(), "x", emptyList(), emptyList(), listOf(app.caboose.share.PdfSheet(b, 842, 595, "2. Offer"))), Charsets.ISO_8859_1)
        assertTrue("/Count 3 /Kids [2 0 R " in more && "/MediaBox [0 0 842 595]" in more && "/Title <FEFF" in more && "/Parent 9 0 R" in more.substring(out.size()))
        Regex("xref\\n([\\s\\S]*)trailer").find(more, out.size())!!.groupValues[1].lines().chunked(2).filter { it.size == 2 }.forEach { (n, at) -> assertTrue(more.startsWith(n.substringBefore(' ') + " 0 obj", at.take(10).toInt())) }
        assertEquals(FolderFile.PDF, FolderFiles.kind(tmp.newFile().apply { writeBytes(out.toByteArray()) }))
    }
    @Test fun aDocumentGoesInAsItsWords() {
        val md = FolderThing.document("Repair notes", app.caboose.documents.DocKind.MARKDOWN, "# Repair notes\n\n**Case** KL-4471902, the *screen* flickers.")
        assertEquals("Repair notes", md.name); assertTrue(md.path.isEmpty()); assertTrue(md.text, "KL-4471902" in md.text && '*' !in md.text && '#' !in md.text)
        val web = FolderThing.document("Opening hours", app.caboose.documents.DocKind.WEB, "<html><body><h1>Open</h1><p>Monday to Friday</p></body></html>")
        assertTrue(web.text, "Monday to Friday" in web.text && '<' !in web.text)
        assertEquals("Day,Hours\nMonday,9-17", FolderThing.document("Hours", app.caboose.documents.DocKind.CSV, "Day,Hours\nMonday,9-17\n").text)
    }

    @Test fun theSameWordsGoInOnce() {
        val p = FolderPapers.added(1, FolderMail.DOC, "Repair notes", 5, "Case KL-4471902.\n\nThe screen flickers.").copy(id = 3)
        assertTrue(FolderPapers.hasWords(listOf(p), "Case KL-4471902.\n\n\nThe screen flickers.  "))
        assertFalse("other words", FolderPapers.hasWords(listOf(p), "Case KL-4471902."))
        assertFalse("one that was taken out", FolderPapers.hasWords(listOf(p.copy(place = FolderMail.OUT)), p.text))
    }

    @Test fun aDocumentSaysItIsFromLibrary() {
        val p = FolderPapers.added(1, FolderMail.DOC, "Repair notes", java.time.LocalDate.of(2026, 12, 14).atTime(10, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(), "Case KL-4471902.")
        assertTrue(app.caboose.ui.PaperWords.from(p), app.caboose.ui.PaperWords.from(p).startsWith("From your Library, put in on "))
        assertNull("its words are what it is", app.caboose.ui.PaperWords.missing(p))
    }

    @Test fun anAddedPaperWithoutItsFileSaysWordsStay() {
        val p = FolderPapers.added(1, FolderMail.SHARED, "letter.pdf", 5, "Words kept.")
        assertEquals("The file is no longer on this phone. Caboose still has its words.", app.caboose.ui.PaperWords.missing(p))
    }

    @Test fun aFolderOfPapersOnlyCountsNoMails() {
        assertEquals("1 paper.", app.caboose.ui.ManyWords.facts(emptyList(), 1))
        assertEquals("2 papers.", app.caboose.ui.ManyWords.facts(emptyList(), 2))
    }
}
