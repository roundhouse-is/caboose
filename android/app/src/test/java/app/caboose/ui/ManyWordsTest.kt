package app.caboose.ui

import app.caboose.folders.FolderFile
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderPapers
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Previews of a mail in a list, from the shared cases in `mail-view.json`. */
class ManyWordsTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/mail-view.json")!!.readText()).jsonObject
    private val cases = doc.getValue("previews").jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = this.getValue(k).jsonPrimitive.content

    @Test fun cutsAtAWord() {
        for (c in cases) assertEquals(c.s("name"), c.s("preview"), ManyWords.preview(c.s("text")))
        val long = cases.map { ManyWords.preview(it.s("text")) }
        assertTrue(long.all { it.length <= 121 })
        assertTrue("one case is cut", long.any { it.endsWith("…") })
    }

    @Test fun skipsLongWords() {
        val p = ManyWords.preview("See https://rentacar.example/booking/manage?id=4400112233 for it")
        assertEquals("See for it", p)
    }

    @Test fun openingDoesNotRepeatTheSender() {
        fun mail(name: String, text: String) = FolderMail(id = 1, folderId = 1, account = "1", box = "all", uid = 1, sender = "stays@example", senderName = name, subject = "Stay", at = 1, text = text)
        assertEquals("Selvhaven. Check-in 2 May.", ManyWords.opening(mail("Hotel Brygga", "Hotel Brygga, Selvhaven. Check-in 2 May."), emptyList()))
        assertEquals("Check-in 2 May.", ManyWords.opening(mail("Tindvik Fjordhotell", "Tindvik Fjordhotell, Tindvik. Check-in 2 May."), emptyList()))
        assertEquals("Your stay at Hotel Brygga is confirmed.", ManyWords.opening(mail("Hotel Brygga", "Your stay at Hotel Brygga is confirmed."), emptyList()))
    }

    @Test fun personFacingPaperTitles() {
        val at = Instant.parse("2026-12-12T10:00:00Z").toEpochMilli()
        val scanPdf = FolderFile(id = 1, folderId = 1, mailId = 1, name = "Scan of 14 Dec 2026", mime = FolderFile.PDF, size = 312_000)
        val scan = FolderPapers.Group(listOf(FolderPapers.added(1, FolderMail.CAMERA, "Scan of 14 Dec 2026", at).copy(id = 1, file = 1)), scanPdf)
        assertEquals("Scan of 14 Dec 2026", ManyWords.title(scan))
        assertEquals("Scan, 2 pages", ManyWords.detail(scan, pages = 2))

        val doc = FolderPapers.Group(listOf(FolderPapers.added(1, FolderMail.DOC, "Repair notes", at).copy(id = 2)), null)
        assertEquals("Repair notes", ManyWords.title(doc))
        assertEquals("", ManyWords.detail(doc))

        val sharedPdf = FolderFile(id = 3, folderId = 1, mailId = 3, name = "Pass_5190_2026__K.pdf", mime = FolderFile.PDF, size = 180_000)
        val rawShared = FolderPapers.Group(listOf(FolderPapers.added(1, FolderMail.SHARED, "Pass_5190_2026__K.pdf", at).copy(id = 3, file = 3)), sharedPdf)
        assertEquals("Paper you added on 12 Dec", ManyWords.title(rawShared))

        val titledShared = FolderPapers.Group(listOf(rawShared.first.copy(title = "Train ticket, Hamburg to Munich")), sharedPdf)
        assertEquals("Train ticket, Hamburg to Munich", ManyWords.title(titledShared))

        val mailPdf = FolderFile(id = 4, folderId = 1, mailId = 4, name = "Repair quote KL-4471902.pdf", mime = FolderFile.PDF, size = 180_000)
        val attached = FolderPapers.Group(listOf(FolderMail(id = 4, folderId = 1, account = "1", box = "all", uid = 4, sender = "a@b.example", subject = "Repair quote KL-4471902.pdf", at = at, text = "", place = FolderMail.IN, paper = FolderMail.ATTACHED, file = 4)), mailPdf)
        assertEquals("Repair quote KL-4471902", ManyWords.title(attached))
    }
}
