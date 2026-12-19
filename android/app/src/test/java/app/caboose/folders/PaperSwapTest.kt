package app.caboose.folders

import app.caboose.scan.Reader
import org.junit.Assert.*
import org.junit.Test

class PaperSwapTest {
    private fun mail(place: String = FolderMail.IN, reader: String = Reader.POOR, paper: String = FolderMail.CAMERA) =
        FolderMail(id = 3, folderId = 1, account = "", box = "paper", uid = 0, sender = "", subject = "p", at = 0, text = "", place = place, paper = paper, reader = reader)

    @Test fun aNewPictureTakesTheOutPoorPaperAndNothingElse() {
        assertEquals(FolderMail.OUT, FolderPapers.leaving(mail())!!.place)
        assertTrue(FolderPapers.leaving(mail())!!.byPerson)
        assertNull(FolderPapers.leaving(mail(reader = Reader.SERVER)))
        assertNull(FolderPapers.leaving(mail(place = FolderMail.WAITS)))
        assertNull(FolderPapers.leaving(mail(paper = "")))
    }
}
