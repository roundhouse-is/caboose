package app.caboose.scan

import app.caboose.MockWebServer
import app.caboose.agent.SavedList
import app.caboose.data.one
import app.caboose.docs.DocText
import app.caboose.net.parseModels
import kotlinx.coroutines.Job
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.*
import org.junit.Test

class LibraryReadTest {
    private fun page(text: String, by: String, poor: Boolean = false) =
        PaperPage(text.lines().map { Piece(it, PaperPages.NOWHERE) }, listOf("code"), by.isNotEmpty(), if (poor) ReadQuality(10, 0f) else ReadQuality.NONE, by) { null }
    private fun doc(vararg pages: String) = DocText(DocText.PAGE, pages.toList(), pages.size, scan = emptyList())

    @Test fun aGoodNewReadReplacesThePictureWordsAndSaysWhoReadThem() {
        val got = PaperRead.fill(doc("", "Alte Zeile"), listOf(page("Summe 5,90", Reader.SERVER), page("Neue Zeile", Reader.SERVER)))!!
        assertEquals(listOf("Summe 5,90", "Neue Zeile"), got.doc.pages); assertEquals(Reader.SERVER, got.doc.by); assertEquals(Reader.SERVER, got.by)
    }
    @Test fun aPoorNewReadKeepsTheOldWords() {
        val got = PaperRead.fill(doc("Alte Zeile", ""), listOf(page("yr er des", Reader.PHONE, poor = true), page("Summe 5,90", Reader.PHONE)))!!
        assertEquals(listOf("Alte Zeile", "Summe 5,90"), got.doc.pages); assertEquals(Reader.PHONE, got.by)
    }
    @Test fun whenNothingIsReadNothingChanges() {
        assertNull(PaperRead.fill(doc("Alte Zeile"), listOf(page("junk", Reader.PHONE, poor = true))))
        assertNull(PaperRead.fill(doc("Alte Zeile"), listOf(page("  ", Reader.SERVER))))
    }
    @Test fun aPageWithItsOwnWordsIsNotTouched() {
        assertNull(PaperRead.fill(doc("Eigene Worte"), listOf(page("Andere Worte", ""))))
    }
    @Test fun theReaderLineIsStoredWithTheWords() {
        val d = DocText(DocText.PAGE, listOf("a", "b"), 2, scan = listOf(1), by = Reader.SERVER)
        assertEquals(Reader.SERVER, DocText.decode(d.encode())!!.by)
        assertEquals(Reader.SERVER, d.with(1, "c").by)
        assertEquals("", DocText.decode(doc("a").encode())!!.by)
    }

    private fun list(vararg rows: String) = mapOf("first" to SavedList(parseModels("""{"data":[${rows.joinToString(",")}]}""")))
    private fun row(id: String) = """{"id":"$id","name":"$id","architecture":{"input_modalities":["text","image"],"output_modalities":["text"]}}"""
    private fun answer(text: String) = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"${text.replace("\"", "\\\"")}\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")

    @Test(timeout = 30_000) fun theSharedEyeAsksTheServerOncePerPageAndNobodyWithoutAServer() = MockWebServer().use { srv ->
        assertNull(PaperRead.eye(one("", "", "chat-a"), Job(), list(row("chat-a"))))
        assertEquals(0, srv.requestCount)
        srv.enqueue(answer("Summe 5,90"))
        val eye = PaperRead.eye(one(srv.url("/").toString(), "k", "chat-a"), Job(), list(row("chat-a")))!!
        assertEquals("Summe 5,90", eye(byteArrayOf(1, 2)))
        assertEquals(1, srv.requestCount); assertEquals("POST /v1/chat/completions HTTP/1.1", srv.takeRequest().requestLine)
    }

    @Test fun theWordsOfAPictureStandBesideItAndGoWithIt() {
        assertEquals("/media/photo.jpg.read", LibraryRead.words("/media/photo.jpg"))
        assertTrue("photo.jpg.read" in app.caboose.data.ChatFiles.names(listOf("/media/photo.jpg")))
    }
    @Test fun thePdfStaysWhenEveryPageHasWords() {
        val dir = java.nio.file.Files.createTempDirectory("scan").toFile()
        try {
            java.io.File(dir, "doc-a.txt").writeText(DocText(DocText.PAGE, listOf(""), 1, scan = listOf(1)).encode())
            java.io.File(dir, "doc-a.pdf").writeBytes(byteArrayOf(1))
            app.caboose.docs.DocScan.keep(dir, "doc-a.txt", 1, "Summe 5,90")
            assertTrue(java.io.File(dir, "doc-a.pdf").isFile)
            assertTrue(LibraryRead.scanned(java.io.File(dir, "doc-a.txt")))
        } finally { dir.deleteRecursively() }
    }
    @Test fun aFileWithNoPicturePagesIsNotOffered() {
        val dir = java.nio.file.Files.createTempDirectory("scan").toFile()
        try {
            java.io.File(dir, "doc-b.txt").writeText(DocText(DocText.PAGE, listOf("Hallo"), 1).encode())
            assertFalse(LibraryRead.scanned(java.io.File(dir, "doc-b.txt")))
        } finally { dir.deleteRecursively() }
    }
}
