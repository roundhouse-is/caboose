package app.caboose.scan

import app.caboose.MockWebServer
import app.caboose.agent.SavedList
import app.caboose.data.one
import app.caboose.folders.FolderEntry
import app.caboose.net.parseModels
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.*
import org.junit.Test

class PaperServerTest {
    private fun list(vararg rows: String) = mapOf("first" to SavedList(parseModels("""{"data":[${rows.joinToString(",")}]}""")))
    private fun row(id: String, input: String, name: String = id) = """{"id":"$id","name":"$name","architecture":{"input_modalities":$input,"output_modalities":["text"]}}"""
    private val s = one("http://home.example", "k", "chat-a")

    @Test fun anOcrModelThatTakesImagesComesFirst() {
        val l = list(row("chat-a", """["text","image"]"""), row("ocr", """["text","image"]"""))
        assertEquals("ocr", PaperServer.model(s, l))
    }
    @Test fun theWordOcrAloneIsNotEnough() {
        // The list says it takes no image, so it cannot read one.
        assertNull(PaperServer.model(s, list(row("chat-a", """["text"]"""), row("ocr", """["text"]"""))))
        // A name that only contains the letters is no job.
        assertEquals("chat-a", PaperServer.model(s, list(row("chat-a", """["text","image"]"""), row("rocroy", """["text","image"]"""))))
    }
    @Test fun aLabelNamesTheJob() {
        val l = list(row("chat-a", """["text","image"]"""), row("m2", """["text","image"]""", "Page OCR"))
        assertEquals("m2", PaperServer.model(s, l))
    }
    @Test fun theChatModelReadsWhenItSeesAndNoOcrModelIsListed() = assertEquals("chat-a", PaperServer.model(s, list(row("chat-a", """["text","image"]"""))))
    @Test fun noModelThatSeesMeansThePhoneReads() = assertNull(PaperServer.model(s, list(row("chat-a", """["text"]"""))))
    @Test fun nobodyIsAskedWithoutAServer() = assertNull(PaperServer.model(one("", "", "chat-a"), list(row("chat-a", """["text","image"]"""))))
    @Test fun nothingIsSentWhenNobodyIsSetUp() = MockWebServer().use { srv ->
        assertNull(runBlocking { PaperServer.read(one("", "", "chat-a"), byteArrayOf(1), list(row("chat-a", """["text","image"]"""))) })
        assertEquals(0, srv.requestCount)
    }

    private fun escape(t: String) = t.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
    private fun answer(text: String) = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"${escape(text)}\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")

    @Test(timeout = 30_000) fun theServerReadsAndThePictureGoesToTheOcrModelOnce() = MockWebServer().use { srv ->
        srv.enqueue(answer("Summe 5,90 EUR\nDanke"))
        val st = one(srv.url("/").toString(), "k", "chat-a")
        val said = runBlocking { PaperServer.read(st, byteArrayOf(1, 2, 3), list(row("chat-a", """["text","image"]"""), row("ocr", """["text","image"]"""))) }
        assertEquals("Summe 5,90 EUR\nDanke", said)
        assertEquals(1, srv.requestCount)
        val r = srv.takeRequest(); assertEquals("POST /v1/chat/completions HTTP/1.1", r.requestLine)
        val body = r.body.readUtf8()
        assertTrue(body, "\"model\":\"ocr\"" in body); assertTrue(PaperServer.ASK in body)
    }

    @Test(timeout = 30_000) fun aFailedReadGivesNullSoThePhoneReads() = MockWebServer().use { srv ->
        srv.enqueue(MockResponse().setResponseCode(500).setBody("{}"))
        val st = one(srv.url("/").toString(), "k", "chat-a")
        assertNull(runBlocking { PaperServer.read(st, byteArrayOf(1), list(row("chat-a", """["text","image"]"""))) })
    }

    @Test fun theServerLooksOnceAndThePictureGoesToTheChatModelOnce() = MockWebServer().use { srv ->
        srv.enqueue(answer("paper\n\nSumme 5,90 EUR\nDanke"))
        val st = one(srv.url("/").toString(), "k", "chat-a")
        val lists = list(row("chat-a", """["text","image"]"""), row("ocr", """["text","image"]"""))
        val got = runBlocking { PaperServer.look(st, byteArrayOf(1, 2, 3), lists) }
        val look = (got as PictureLook.Outcome.Stated).look
        assertEquals(PictureLook.PAPER, look.kind); assertEquals(listOf("Summe 5,90 EUR", "Danke"), look.lines)
        assertEquals(1, srv.requestCount)
        val r = srv.takeRequest(); assertEquals("POST /v1/chat/completions HTTP/1.1", r.requestLine)
        val body = r.body.readUtf8()
        assertTrue(body, "\"model\":\"chat-a\"" in body); assertTrue(body, "Look at the picture" in body); assertTrue(body, "paper, screen, label, thing or unsure" in body)
        assertFalse("no JSON answer requested", "JSON object" in body)
    }

    @Test fun theLookChoicePrefersTheChatModelThatSeesThenAReader() {
        val sees = """["text","image"]"""
        val both = list(row("chat-a", sees), row("ocr", sees))
        assertEquals(PaperServer.Eyes.Model("chat-a", PaperServer.ROLE_CHAT), PaperServer.eyes(s, both))
        assertEquals(PaperServer.Eyes.Model("ocr", PaperServer.ROLE_READER, true), PaperServer.eyes(s, list(row("chat-a", """["text"]"""), row("ocr", sees))))
        assertEquals(PaperServer.Eyes.Model("ocr", PaperServer.ROLE_READER, true), PaperServer.eyes(s, list(row("ocr", sees))))
        assertEquals(PaperServer.Eyes.Model("chat-a", PaperServer.ROLE_CHAT, true), PaperServer.eyes(s, list(row("chat-a", sees, "Chat OCR"))))
        assertEquals(PaperServer.Eyes.None, PaperServer.eyes(s, list(row("chat-a", """["text"]"""))))
        assertEquals(PaperServer.Eyes.Away, PaperServer.eyes(s, emptyMap()))
        // Main's text request still takes the reader first.
        assertEquals("ocr", PaperServer.model(s, both))
    }

    @Test(timeout = 30_000) fun aThingAnswerKeepsNoWordsOrLines() = MockWebServer().use { srv ->
        srv.enqueue(answer("thing\nA chair with a broken leg.\nre. m.> Al"))
        val st = one(srv.url("/").toString(), "k", "chat-a")
        val lists = list(row("chat-a", """["text","image"]"""))
        val look = (runBlocking { PaperServer.look(st, byteArrayOf(1), lists) } as PictureLook.Outcome.Stated).look
        assertEquals(PictureLook.THING, look.kind); assertTrue(look.lines.isEmpty())
        // Main's text request still reads a thing as text when the person named it or it is a page.
        srv.enqueue(answer("A chair with a broken leg."))
        assertEquals("A chair with a broken leg.", runBlocking { PaperServer.read(st, byteArrayOf(1), lists) })
    }

    @Test(timeout = 30_000) fun aPlainTextReaderAnswerIsKeptForAScannedPageAsItWasOnMain() = MockWebServer().use { srv ->
        srv.enqueue(answer("Summe 5,90 EUR\nDanke"))
        val st = one(srv.url("/").toString(), "k", "chat-a")
        val lists = list(row("chat-a", """["text","image"]"""), row("ocr", """["text","image"]"""))
        assertEquals("Summe 5,90 EUR\nDanke", runBlocking { PaperServer.read(st, byteArrayOf(1), lists) })
        val r = srv.takeRequest(); val body = r.body.readUtf8(); assertTrue(body, "Return the text in reading order" in body)
    }

    @Test(timeout = 30_000) fun aLongReceiptKeepsAllItsLines() = MockWebServer().use { srv ->
        val lines = (1..150).joinToString("\n") { "Item $it   1,00 EUR" } + "\nTotal 150,00 EUR"
        srv.enqueue(answer("paper\n\n$lines"))
        val st = one(srv.url("/").toString(), "k", "chat-a")
        val look = (runBlocking { PaperServer.look(st, byteArrayOf(1), list(row("chat-a", """["text","image"]"""))) } as PictureLook.Outcome.Stated).look
        assertEquals(151, look.lines.size); assertEquals("Total 150,00 EUR", look.lines.last())
    }

    @Test(timeout = 30_000) fun aFailedLookIsCouldNotLookAndTheServerGetsNoSecondRequest() = MockWebServer().use { srv ->
        srv.enqueue(MockResponse().setResponseCode(500).setBody("{}"))
        val st = one(srv.url("/").toString(), "k", "chat-a")
        val both = list(row("chat-a", """["text","image"]"""), row("ocr", """["text","image"]"""))
        assertEquals(PictureLook.Outcome.CouldNotLook, runBlocking { PaperServer.look(st, byteArrayOf(1), both) })
        assertEquals(1, srv.requestCount)
        assertTrue(srv.takeRequest().body.readUtf8().contains("\"model\":\"chat-a\""))
    }

    @Test(timeout = 30_000) fun aRefusedPictureIsNotJustCouldNotLook() = MockWebServer().use { srv ->
        srv.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"bad image"}}"""))
        val st = one(srv.url("/").toString(), "k", "chat-a")
        val both = list(row("chat-a", """["text","image"]"""), row("ocr", """["text","image"]"""))
        val got = runBlocking { PaperServer.look(st, byteArrayOf(1), both) }
        assertEquals(PictureLook.Outcome.Refused(400), got)
        assertEquals(1, srv.requestCount)
        assertTrue(srv.takeRequest().body.readUtf8().contains("\"model\":\"chat-a\""))
    }

    private fun page(text: String, by: String, poor: Boolean = false) =
        PaperPage(text.lines().map { Piece(it, PaperPages.NOWHERE) }, emptyList(), by.isNotEmpty(), if (poor) ReadQuality(10, 0f) else ReadQuality.NONE, by) { null }

    @Test fun aPoorPhoneReadGivesNoWordsAndSaysSo() {
        val w = PaperRead.words(listOf(page("yr er des EL TEIE", Reader.PHONE, poor = true))) { it }
        assertEquals("", w.text); assertEquals(Reader.POOR, w.by)
    }
    @Test fun theServerAnswerIsKeptAsTheServers() {
        val w = PaperRead.words(listOf(page("Summe 5,90", Reader.SERVER), page("junk", Reader.PHONE, poor = true))) { it }
        assertEquals("Summe 5,90", w.text); assertEquals(Reader.SERVER, w.by)
    }
    @Test fun aGoodPhoneReadIsThePhones() = assertEquals(Reader.PHONE, PaperRead.words(listOf(page("Summe", Reader.PHONE))) { it }.by)
    @Test fun aPaperWithItsWordsHasNoReader() = assertEquals("", PaperRead.words(listOf(page("Summe", ""))) { it }.by)

    @Test fun readingAgainMarksTheEntriesWhoseSentenceIsGoneAndDropsNone() {
        fun e(id: Long, quote: String, source: Long = 7, fix: String = "") = FolderEntry(id = id, kind = "deadline", quote = quote, sourceId = source, fix = fix)
        val text = "Zahlung bis 12.01.2027 faellig"
        val out = PaperRead.recheck(listOf(e(1, "Zahlung bis 12.01.2027 faellig"), e(2, "Zahlung bis 21.01.2027"), e(3, "Zahlung bis 21.01.2027", source = 8), e(4, "Zahlung bis 21.01.2027", fix = FolderEntry.MINE)), 7, text)
        assertEquals(listOf(2L), out.map { it.id }); assertEquals(FolderEntry.COMPARE, out.single().doubt)
    }
}
