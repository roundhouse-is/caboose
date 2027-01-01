package app.caboose.docs

import app.caboose.data.ChatFiles
import app.caboose.data.Message
import app.caboose.net.RhException
import app.caboose.ui.Attachment
import app.caboose.ui.docsOf
import app.caboose.ui.withDocs
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A scan of which only the first pages go along, and whose other pages are read when they are asked for. */
class DocScanTest {
    @get:Rule val folder = TemporaryFolder()
    private val id = "doc-abc.txt"
    private val scan = DocText(DocText.PAGE, List(5) { "" }, scan = listOf(1, 2, 3))
    private fun args(vararg a: Pair<String, String>) = JsonObject(a.associate { it.first to JsonPrimitive(it.second) })
    private fun put(d: DocText) { folder.root.resolve(id).writeText(d.encode()); folder.root.resolve(DocScan.pdf(id)).writeText("pdf") }
    private val refs = listOf(DocRef("Scan.pdf", "", id, false))
    private fun ask(vararg a: Pair<String, String>) = DocTool.call(args(*a), refs, folder.root, 32_768)
    private fun unseen(vararg a: Pair<String, String>) = DocTool.unseen(args(*a), refs, folder.root)?.second

    @Test fun theMessageSaysWhichPagesArePicturesAndStaysFindable() {
        val text = DocMessage.compose(listOf(Triple("Scan.pdf", id, scan)), 32_768)
        assertTrue(text, "Pages 1 to 5 are pictures without words. This message has pages 1 to 3 as pictures. document_read with pages looks at one of the others in each call" in text)
        assertEquals(listOf(DocRef("Scan.pdf", "5 pages without words, read when an answer needs them", id, false)), DocMessage.refs(text))
    }
    @Test fun aFileWithWordsOnSomePagesKeepsThemInTheMessage() {
        val d = DocText(DocText.PAGE, listOf("The rent is 900 euros.", "", "Signed in May."), scan = emptyList())
        val text = DocMessage.compose(listOf(Triple("Lease.pdf", id, d)), 32_768)
        assertEquals("2 of 3 pages read, the rest when an answer needs them", d.status)
        assertTrue(text, "The rent is 900 euros." in text && "Signed in May." in text && "Page 2 is a picture without words." in text && "[page 2]" !in text)
    }
    @Test fun onlyPicturesThatGoAlongAreNamed() {
        val sent = listOf(Attachment.Doc("Scan.pdf", scan.with(listOf(1)), id))
        assertTrue("This message has page 1 as a picture." in withDocs("Hi", sent, 32_768))
        assertEquals(emptyList<Int>(), docsOf(listOf(sent[0])).single().text.scan)
    }
    @Test fun itIsStoredWithThePagesThatWent() {
        val d = DocText.decode(scan.encode())!!
        assertEquals(listOf(1, 2, 3), d.scan); assertEquals(listOf(1, 2, 3, 4, 5), d.unread)
        assertEquals(emptyList<Int>(), DocText.decode(scan.with(emptyList()).encode())!!.scan)
        assertNull(DocText.decode("page 2\na\u000cb")!!.scan)
    }
    @Test fun onePageIsLookedAtInEachCall() {
        put(scan)
        assertEquals(4, unseen("pages" to "4-5")); assertEquals(2, unseen("pages" to "2"))
        assertEquals("without a page, one the message did not have", 4, unseen())
        assertNull(unseen("search" to "meter"))
        DocScan.keep(folder.root, id, 4, "Tariff 31.2 cents")
        assertNull("a page is looked at once", unseen("pages" to "4"))
        val said = ask("pages" to "4-5")
        assertTrue(said, said.startsWith("Scan.pdf, page 4 of 5. Still to read: page 5.\n") && "Tariff 31.2 cents" in said && "[page 5]" !in said)
    }
    @Test fun aSearchFindsWhatWasReadAndNamesTheRest() {
        put(scan); DocScan.keep(folder.root, id, 4, "Tariff 31.2 cents")
        ask("search" to "tariff").let { assertTrue(it, it.startsWith("Scan.pdf, found on page 4 of 5. Not searched: page 5, pictures") && "Pages 1 to 3 came with the message as pictures." in it && "31.2" in it) }
        ask("search" to "phone").let { assertTrue(it, "nothing found" in it && "Not searched" in it) }
    }
    @Test fun thePdfStaysAfterTheLastUnreadPage() {
        put(DocText(DocText.PAGE, listOf("", ""), scan = emptyList())); val pdf = folder.root.resolve(DocScan.pdf(id))
        DocScan.keep(folder.root, id, 1, "One"); assertTrue(pdf.exists())
        DocScan.keep(folder.root, id, 2, "Two"); assertTrue(pdf.exists())
        assertEquals("One\nTwo", DocTool.whole("Scan.pdf", refs, folder.root).text)
    }
    @Test fun nothingIsMadeAgainThatWasDeletedMeanwhile() { DocScan.keep(folder.root, id, 1, "One"); assertEquals(0, folder.root.list()!!.size) }
    @Test fun aScriptHearsThatPagesAreMissing() {
        put(scan); assertThrows(RhException::class.java) { DocTool.whole("", refs, folder.root) }
        DocScan.keep(folder.root, id, 1, "One")
        assertTrue("pages 2 to 5" in DocTool.whole("", refs, folder.root).missing)
    }
    @Test fun thePdfBelongsToTheMessage() {
        val m = Message(conversationId = "c", role = "user", content = DocMessage.compose(listOf(Triple("Scan.pdf", id, scan)), 32_768), createdAt = 0)
        assertEquals(listOf(id, "doc-abc.pdf"), ChatFiles.of(m))
    }
    @Test fun theNoticeSaysWhatGoesNowAndWhatLater() {
        val why = "Scan.pdf is a scan without words."
        assertEquals("$why Pages 1 to 3 go as pictures now. The others are read when an answer needs them.", DocReader.laterNote(why, listOf(1, 2, 3)))
        assertEquals("$why Its pages are read when an answer needs them.", DocReader.laterNote(why, emptyList()))
        assertEquals("Page 4 goes as a picture now. The others are read when an answer needs them.", DocReader.laterNote("", listOf(4)))
        assertEquals("Only 3 of 5 pages go, as pictures.", DocReader.scanNote(3, 5))
    }

    private fun inventedMetadataPdf(): ByteArray = buildString {
        val offsets = mutableListOf<Int>()
        fun obj(num: Int, body: String) {
            while (offsets.size < num) offsets += 0
            offsets[num - 1] = length
            append("$num 0 obj\n$body\nendobj\n")
        }
        val xmp = "<?xpacket begin=\"\"?><x:xmpmeta><dc:creator>SecretXmpAuthor</dc:creator><exif:GPSLatitude>46.9N</exif:GPSLatitude></x:xmpmeta><?xpacket end=\"w\"?>"
        val decoyStream = "BT /Info 1 0 R SecretKeep ET"
        append("%PDF-1.4\n")
        obj(1, "<</Type /Catalog /Pages 2 0 R /Metadata 6 0 R>>")
        obj(2, "<</Type /Pages /Count 1 /Kids [3 0 R]>>")
        obj(3, "<</Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R>>")
        obj(4, "<</Length ${decoyStream.length}>>\nstream\n$decoyStream\nendstream")
        obj(5, "<</Title (Lease Draft) /Author 7 0 R /Subject (Home) /Keywords (Rent) /Creator (SecretCreator) /Producer (SecretProducer) /CreationDate (D:20261231100000Z) /ModDate (D:20261231110000Z)>>")
        obj(6, "<</Type /Metadata /Subtype /XML /Length ${xmp.length}>>\nstream\n$xmp\nendstream")
        obj(7, "(SecretIndirectAuthor)")
        val xref1 = length
        append("xref\n0 8\n0000000000 65535 f \n")
        offsets.forEach { append("%010d 00000 n \n".format(it)) }
        append("trailer\n<</Size 8 /Root 1 0 R /Info 5 0 R>>\nstartxref\n$xref1\n%%EOF\n")
        // Incremental update pointing at a second Info object.
        val obj8At = length
        append("8 0 obj\n<</Author (SecretUpdatedAuthor) /Producer (UpdatedProducer)>>\nendobj\n")
        val xref2 = length
        append("xref\n8 1\n%010d 00000 n \n".format(obj8At))
        append("trailer\n<</Size 9 /Root 1 0 R /Info 8 0 R /Prev $xref1>>\nstartxref\n$xref2\n%%EOF\n")
    }.toByteArray(Charsets.ISO_8859_1)

    @Test fun stripPdfMetadataRemovesInfoXmpIndirectAndIncrementalMetadata() {
        val raw = inventedMetadataPdf()
        val stripped = DocReader.stripPdfMetadata(raw, keepTitle = false)
        assertEquals(raw.size, stripped.size)
        val s = String(stripped, Charsets.ISO_8859_1)
        for (secret in listOf("Lease Draft", "SecretIndirectAuthor", "SecretCreator", "SecretProducer", "SecretXmpAuthor", "GPSLatitude", "SecretUpdatedAuthor", "UpdatedProducer", "20261231100000Z", "20261231110000Z", "/Metadata 6 0 R")) {
            assertFalse("leaked $secret", secret in s)
        }
        assertTrue("stream payload must stay intact", "BT /Info 1 0 R SecretKeep ET" in s)
        // Confirm xref offsets still point at each object header.
        val rawS = String(raw, Charsets.ISO_8859_1)
        val xrefAt = rawS.indexOf("xref\n0 8\n")
        Regex("(\\d{10}) 00000 n ").findAll(rawS, xrefAt).take(7).forEachIndexed { idx, m ->
            assertTrue("object ${idx + 1} offset shifted", s.startsWith("${idx + 1} 0 obj", m.groupValues[1].toInt()))
        }

        val withTitle = String(DocReader.stripPdfMetadata(raw, keepTitle = true), Charsets.ISO_8859_1)
        assertTrue("/Title (Lease Draft)" in withTitle)
        for (secret in listOf("SecretIndirectAuthor", "SecretCreator", "SecretProducer", "SecretXmpAuthor", "SecretUpdatedAuthor", "20261231100000Z")) {
            assertFalse("keepTitle leaked $secret", secret in withTitle)
        }
    }

    @Test fun stripPdfMetadataDetachesXRefInfoAndCopyLeavesSourceUntouched() {
        val raw = inventedMetadataPdf()
        val src = folder.newFile("source.pdf").apply { writeBytes(raw) }
        val dst = folder.root.resolve("stripped.pdf")
        DocReader.copyStrippedPdf(src, dst)
        assertArrayEquals(raw, src.readBytes())
        assertFalse("SecretIndirectAuthor" in String(dst.readBytes(), Charsets.ISO_8859_1))

        val xrefPdf = "%PDF-1.5\n1 0 obj\n<</Type /XRef /Size 2 /Info 99 0 R /Length 0>>\nstream\n\nendstream\nendobj\n%%EOF\n".toByteArray(Charsets.ISO_8859_1)
        val strippedXref = DocReader.stripPdfMetadata(xrefPdf, keepTitle = false)
        assertEquals(xrefPdf.size, strippedXref.size)
        assertFalse("/Info 99 0 R" in String(strippedXref, Charsets.ISO_8859_1))

        val notPdf = "plain text".toByteArray()
        assertArrayEquals(notPdf, DocReader.stripPdfMetadata(notPdf))
    }

    @Test fun stripPdfMetadataHandlesIndirectLengthWithoutEolAndHugeDirectLength() {
        val indirectPdf = buildString {
            append("%PDF-1.4\n")
            append("1 0 obj\n<</Length 9 0 R>>\nstream\nBT (KeepMe) Tj ETendstream\n% gap\nendobj\n")
            append("2 0 obj\n<</Author (SecretAfterIndirect) /Producer (SecretProd)>>\nendobj\n")
            append("3 0 obj\n<</Length 4>>\nstream\nabcd\nendstream\nendobj\n")
            append("9 0 obj\n17\nendobj\n")
            append("trailer\n<</Size 10 /Info 2 0 R>>\n%%EOF\n")
        }.toByteArray(Charsets.ISO_8859_1)
        val strippedIndirect = DocReader.stripPdfMetadata(indirectPdf, keepTitle = false)
        assertEquals(indirectPdf.size, strippedIndirect.size)
        val out = String(strippedIndirect, Charsets.ISO_8859_1)
        assertTrue("KeepMe" in out)
        assertTrue("abcd" in out)
        assertFalse("SecretAfterIndirect" in out)
        assertFalse("SecretProd" in out)

        val hugeLengthPdf = (
            "%PDF-1.4\n" +
                "1 0 obj\n<</Length 2147483647>>\nstream\nBT (KeepHuge) Tj ET\nendstream\nendobj\n" +
                "2 0 obj\n<</Author (SecretAfterHuge)>>\nendobj\n" +
                "trailer\n<</Size 3 /Info 2 0 R>>\n%%EOF\n"
            ).toByteArray(Charsets.ISO_8859_1)
        val strippedHuge = DocReader.stripPdfMetadata(hugeLengthPdf, keepTitle = false)
        assertEquals(hugeLengthPdf.size, strippedHuge.size)
        val hugeOut = String(strippedHuge, Charsets.ISO_8859_1)
        assertTrue("KeepHuge" in hugeOut)
        assertFalse("SecretAfterHuge" in hugeOut)
    }
}
