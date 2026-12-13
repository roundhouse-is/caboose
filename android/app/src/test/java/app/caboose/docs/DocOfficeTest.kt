package app.caboose.docs

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocOfficeTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun zip(vararg parts: Pair<String, String>): File = tmp.newFile().also { f -> ZipOutputStream(f.outputStream()).use { z -> parts.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } } }
    private fun fault(run: () -> Unit): String = try { run(); fail("no fault"); "" } catch (e: DocFault) { e.message!! }
    private val w = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\""
    private fun p(t: String, pr: String = "") = "<w:p><w:pPr>$pr</w:pPr><w:r><w:t xml:space=\"preserve\">$t</w:t></w:r></w:p>"
    private fun word(body: String, vararg more: Pair<String, String>) = zip("word/document.xml" to "<w:document $w><w:body>$body</w:body></w:document>", *more)
    private fun text(d: DocText) = d.pages.joinToString("\n")

    private val styles = "word/styles.xml" to "<w:styles $w><w:style w:styleId=\"H1\"><w:name w:val=\"heading 1\"/></w:style><w:style w:styleId=\"Clause\"><w:name w:val=\"Clause\"/><w:pPr><w:numPr><w:ilvl w:val=\"1\"/><w:numId w:val=\"7\"/></w:numPr></w:pPr></w:style></w:styles>"
    private val numbering = "word/numbering.xml" to "<w:numbering $w><w:abstractNum w:abstractNumId=\"3\"><w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/><w:numFmt w:val=\"decimal\"/><w:lvlText w:val=\"%1.\"/></w:lvl><w:lvl w:ilvl=\"1\"><w:start w:val=\"1\"/><w:numFmt w:val=\"lowerLetter\"/><w:lvlText w:val=\"%1.%2\"/></w:lvl></w:abstractNum><w:abstractNum w:abstractNumId=\"4\"><w:lvl w:ilvl=\"0\"><w:numFmt w:val=\"bullet\"/><w:lvlText w:val=\"o\"/></w:lvl></w:abstractNum><w:num w:numId=\"7\"><w:abstractNumId w:val=\"3\"/></w:num><w:num w:numId=\"8\"><w:abstractNumId w:val=\"4\"/></w:num></w:numbering>"
    private fun num(id: Int, l: Int) = "<w:numPr><w:ilvl w:val=\"$l\"/><w:numId w:val=\"$id\"/></w:numPr>"

    @Test fun wordKeepsHeadingsListsAndClauseNumbers() {
        val t = text(DocOffice.docx(word(p("Lease", "<w:pStyle w:val=\"H1\"/>") + p("Rent", num(7, 0)) + p("due monthly", "<w:pStyle w:val=\"Clause\"/>") + p("in euro", "<w:pStyle w:val=\"Clause\"/>") + p("Deposit", num(7, 0)) + p("two months", "<w:pStyle w:val=\"Clause\"/>") + p("keys", num(8, 0)), styles, numbering)))
        assertEquals("# Lease\n1. Rent\n  1.a due monthly\n  1.b in euro\n2. Deposit\n  2.a two months\n- keys", t)
    }

    @Test fun wordTablesComeAsRows() {
        fun tc(s: String) = "<w:tc>$s</w:tc>"
        val t = text(DocOffice.docx(word("<w:tbl><w:tr>${tc(p("Room"))}${tc(p("Size"))}</w:tr><w:tr>${tc(p("Kitchen") + p("with oven"))}${tc("<w:tbl><w:tr>${tc(p("12"))}${tc(p("m2"))}</w:tr></w:tbl>" + p(""))}</w:tr></w:tbl>" + p("End"))))
        assertEquals("| Room | Size |\n| Kitchen / with oven | 12 | m2 |\n\nEnd", t)
    }

    @Test fun wordLeavesOutDeletedAndDoubledTextAndAddsNotes() {
        val body = "<w:p><w:r><w:t>Kept</w:t></w:r><w:del><w:r><w:delText>gone</w:delText></w:r></w:del><w:r><w:footnoteReference w:id=\"2\"/></w:r></w:p>" +
            "<w:p><w:r><mc:AlternateContent><mc:Choice><w:txbxContent>${p("Box")}</w:txbxContent></mc:Choice><mc:Fallback><w:txbxContent>${p("Box")}</w:txbxContent></mc:Fallback></mc:AlternateContent></w:r></w:p>"
        val t = text(DocOffice.docx(word(body, "word/footnotes.xml" to "<w:footnotes $w><w:footnote w:type=\"separator\" w:id=\"0\"><w:p/></w:footnote><w:footnote w:id=\"2\">${p("See annex")}</w:footnote></w:footnotes>", "word/header1.xml" to "<w:hdr $w>${p("Acme Ltd")}</w:hdr>", "word/header2.xml" to "<w:hdr $w>${p("Acme Ltd")}</w:hdr>")))
        assertTrue(t, t.contains("Kept [note 2]") && t.contains("Note 2: See annex") && "gone" !in t)
        assertEquals(1, Regex("Box").findAll(t).count()); assertEquals(1, Regex("Acme").findAll(t).count())
    }

    @Test fun entitiesAndOutsideFilesAreRefused() {
        val secret = tmp.newFile("secret").apply { writeText("SECRET") }
        for (dtd in listOf("<!DOCTYPE x [<!ENTITY e SYSTEM \"${secret.toURI()}\">]>", "<!DOCTYPE x [<!ENTITY a \"aaaaaaaaaa\"><!ENTITY e \"&a;&a;&a;&a;\">]>", "<!DOCTYPE x SYSTEM \"http://127.0.0.1:9/x.dtd\">"))
            assertEquals(Parts.BROKEN, fault { DocOffice.docx(zip("word/document.xml" to "$dtd<w:document $w><w:body>${p("&e;".takeIf { "ENTITY" in dtd } ?: "x")}</w:body></w:document>")) })
    }

    @Test fun aZipThatUnpacksToGigabytesIsRefused() {
        val f = tmp.newFile()
        ZipOutputStream(f.outputStream()).use { z -> z.putNextEntry(ZipEntry("word/document.xml")); z.write("<w:document $w><w:body><w:p>".toByteArray())
            val blank = ByteArray(1 shl 20) { ' '.code.toByte() }; repeat(220) { z.write(blank) }; z.closeEntry() }
        assertTrue(f.length() < 1_000_000)
        assertTrue(fault { DocOffice.docx(f) }.contains("unpacks to more"))
    }

    // Small files that grow while they are read, which the count of unpacked bytes does not see.
    private fun odt(body: String) = zip("content.xml" to "<office:document-content xmlns:office=\"o\" xmlns:text=\"t\" xmlns:table=\"b\">$body</office:document-content>")
    private fun startOnly(d: DocText) { assertTrue("${d.chars}", d.chars in 1..DocText.MAX_CHARS); assertTrue(d.status, d.status.startsWith("The start is read")) }

    @Test(timeout = 20_000) fun repeatedCellsInNestedTablesStayBounded() {
        var t = "<text:p>${"cell text ".repeat(5)}</text:p>"
        repeat(4) { t = "<table:table><table:table-row><table:table-cell table:number-columns-repeated=\"64\">$t</table:table-cell></table:table-row></table:table>" }
        val f = odt(t); assertTrue(f.length() < 2_000)
        val d = DocOffice.odt(f); startOnly(d); assertTrue("cell text" in d.pages.first())
    }

    @Test(timeout = 20_000) fun aSharedTextInEveryColumnStaysBounded() {
        fun col(i: Int) = (if (i < 26) "" else "${'A' + (i / 26 - 1)}") + ('A' + i % 26)
        val f = zip("xl/workbook.xml" to "<workbook xmlns=\"m\" xmlns:r=\"r\"><sheets><sheet name=\"A\" r:id=\"r1\"/></sheets></workbook>", "xl/_rels/workbook.xml.rels" to "<Relationships><Relationship Id=\"r1\" Target=\"s.xml\"/></Relationships>",
            "xl/sharedStrings.xml" to "<sst><si><t>${"long text ".repeat(300_000)}</t></si></sst>", "xl/s.xml" to "<worksheet><sheetData><row r=\"1\">${(0 until 500).joinToString("") { "<c r=\"${col(it)}1\" t=\"s\"><v>0</v></c>" }}</row></sheetData></worksheet>")
        assertTrue(f.length() < 100_000); startOnly(DocOffice.xlsx(f))
    }

    @Test(timeout = 20_000) fun aHugeClauseNumberStaysShort() {
        val n = "word/numbering.xml" to "<w:numbering $w><w:abstractNum w:abstractNumId=\"3\"><w:lvl w:ilvl=\"0\"><w:start w:val=\"2000000000\"/><w:numFmt w:val=\"lowerLetter\"/><w:lvlText w:val=\"${"%1".repeat(20)}\"/></w:lvl></w:abstractNum><w:num w:numId=\"7\"><w:abstractNumId w:val=\"3\"/></w:num></w:numbering>"
        assertTrue(DocOffice.docx(word(p("Rent", num(7, 0)), n)).chars < 1_000)
    }

    @Test(timeout = 20_000) fun oneEndlessParagraphKeepsItsStart() {
        startOnly(DocOffice.docx(word(p("word ".repeat(600_000)))))
        startOnly(DocOffice.docx(word("<w:tbl><w:tr><w:tc>${p("word ".repeat(600_000))}</w:tc></w:tr></w:tbl>")))
        val d = DocOffice.odt(odt("<text:p>Start${"<text:s text:c=\"100\"/>".repeat(1_500_000)}end</text:p>")); assertTrue(d.chars <= DocText.MAX_CHARS); assertTrue(d.pages.first().startsWith("Start"))
    }

    @Test fun aDamagedFileSaysSo() {
        assertEquals(Parts.BROKEN, fault { DocOffice.docx(tmp.newFile().apply { writeText("PK not a zip") }) })
        assertEquals(Parts.BROKEN, fault { DocOffice.docx(zip("word/document.xml" to "<w:document $w><w:body><w:p>")) })
        assertEquals(Parts.BROKEN, fault { DocOffice.xlsx(zip("a" to "b")) })
        assertEquals(Parts.BROKEN, fault { DocOffice.rtf("hello") })
    }

    @Test fun aVeryLongFileKeepsItsStartAndSaysSo() {
        val d = DocOffice.docx(word((1..3_000).joinToString("") { p("line $it " + "word ".repeat(200)) }))
        assertTrue(d.chars in 1_900_000..DocText.MAX_CHARS); assertTrue(d.status, d.status.startsWith("The start is read"))
    }

    @Test fun openDocumentText() {
        val ns = "xmlns:office=\"o\" xmlns:text=\"t\" xmlns:table=\"b\""
        val f = zip("content.xml" to "<office:document-content $ns><office:body><office:text><text:tracked-changes><text:p>old</text:p></text:tracked-changes><text:h text:outline-level=\"2\">Terms</text:h><text:p>One<text:s text:c=\"2\"/>two<text:note><text:note-citation>1</text:note-citation><text:note-body><text:p>why</text:p></text:note-body></text:note></text:p><text:list><text:list-item><text:p>a</text:p><text:list><text:list-item><text:p>b</text:p></text:list-item></text:list></text:list-item></text:list><table:table><table:table-row><table:table-cell><text:p>x</text:p></table:table-cell><table:table-cell table:number-columns-repeated=\"2\"><text:p>y</text:p></table:table-cell></table:table-row></table:table></office:text></office:body></office:document-content>")
        assertEquals("## Terms\nOne  two [note 1why]\n\n- a\n  - b\n| x | y | y |", text(DocOffice.odt(f)))
        assertEquals(DocOffice.LOCKED, fault { DocOffice.odt(zip("content.xml" to "\u0001\u0002", "META-INF/manifest.xml" to "<m><encryption-data/></m>")) })
    }

    @Test fun sheetsKeepColumnsDatesAndResults() {
        val ns = "xmlns=\"m\" xmlns:r=\"r\""
        val f = zip("xl/workbook.xml" to "<workbook $ns><sheets><sheet name=\"Costs\" r:id=\"rId1\"/></sheets></workbook>", "xl/_rels/workbook.xml.rels" to "<Relationships><Relationship Id=\"rId1\" Target=\"worksheets/sheet1.xml\"/></Relationships>",
            "xl/sharedStrings.xml" to "<sst $ns><si><t>Day</t></si><si><r><t>To</t></r><r><t>tal</t></r><rPh><t>x</t></rPh></si></sst>",
            "xl/styles.xml" to "<styleSheet $ns><numFmts><numFmt numFmtId=\"170\" formatCode=\"[Red]0.00\"/></numFmts><cellStyleXfs><xf numFmtId=\"14\"/></cellStyleXfs><cellXfs><xf numFmtId=\"0\"/><xf numFmtId=\"14\"/><xf numFmtId=\"170\"/></cellXfs></styleSheet>",
            "xl/worksheets/sheet1.xml" to "<worksheet $ns><sheetData><row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"C1\" t=\"s\"><v>1</v></c></row><row r=\"4\"><c r=\"A4\" s=\"1\"><v>46368</v></c><c r=\"B4\" t=\"inlineStr\"><is><t>tea</t></is></c><c r=\"C4\" s=\"2\"><f>1+1</f><v>0.30000000000000004</v></c></row></sheetData></worksheet>")
        assertEquals("# Sheet: Costs\n1: Day |  | Total\n4: 2026-12-12 | tea | 0.3", text(DocOffice.xlsx(f)))
    }

    @Test fun richText() {
        val s = "{\\rtf1\\ansi\\ansicpg1252{\\fonttbl{\\f0 Arial;}}{\\*\\generator X;}Dear caf\\'e9,\\par \\u937?\\u-10179?\\u-8704? ok {\\b bold}\\par a\\cell b\\cell\\row \\{x\\}}"
        assertEquals("Dear café,\nΩ😀 ok bold\na | b |\n{x}", text(DocOffice.rtf(s)))
    }

    @Test fun textInOlderEncodings() {
        assertEquals("ä €", DocOffice.decode(byteArrayOf(0xe4.toByte(), 0x20, 0x80.toByte())))
        assertEquals("hä", DocOffice.decode("﻿hä".toByteArray(Charsets.UTF_16LE))); assertEquals("hä", DocOffice.decode("﻿hä".toByteArray()))
    }
}
