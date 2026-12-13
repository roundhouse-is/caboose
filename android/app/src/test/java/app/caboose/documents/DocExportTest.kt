package app.caboose.documents

import app.caboose.share.PdfHead
import app.caboose.share.PdfLink
import app.caboose.share.PdfMore
import org.junit.Assert.*
import org.junit.Test

class DocExportTest {
    private val chart = "```chart\n{\"kind\":\"bar\",\"title\":\"Water\",\"x\":[\"Fern\",\"Ivy\"],\"series\":[{\"name\":\"Litres\",\"y\":[4,1.5]}]}\n```"
    private val text = "# Plants\n\nSee [ferns](https://example.org/f) & <b>this</b>.\n\n![Three pots](picture:img_1.png)\n\n![Far](https://example.org/x.png)\n\n$chart\n\n```\n![code](https://example.org/no.png)\n```\n\n- [x] Soil\n- [ ] Bark\n  1. fine\n\n| A | B |\n|---|---|\n| `x` | 2 |"
    private fun page(t: String = text, kind: String = DocKind.MARKDOWN, name: String = "Plants") = DocHtml.page(name, kind, t, { s, size, _ -> s.length * size / 2 }) { if (it == "img_1.png") "data:image/png;base64,AAAA" else null }

    @Test fun markdownHasChartsAsTablesAndNoPictureThatLoads() {
        val o = DocExport.markdown("Other name", text)
        assertTrue("its own title stays", o.startsWith("# Plants\n")); assertTrue("*Three pots*" in o); assertTrue("\n[Far](https://example.org/x.png)" in o)
        assertTrue("code is left as it is", "![code](https://example.org/no.png)" in o)
        assertFalse("```chart" in o); assertTrue(o, "| Fern |" in o); assertTrue("- [x] Soil" in o)
        assertTrue("Use `![a](https://e.org/b.png)` here" in DocExport.markdown("N", "Use `![a](https://e.org/b.png)` here"))
        assertTrue(DocExport.markdown("Name", "Words").startsWith("# Name\n\nWords"))
    }

    @Test fun plainTextHasNoMarks() {
        val o = DocExport.text("Plants", DocKind.MARKDOWN, text)
        assertTrue(o, o.startsWith("Plants\n")); assertTrue("ferns (https://example.org/f)" in o); assertTrue("[x] Soil" in o); assertFalse("|---" in o); assertFalse("# " in o)
        assertEquals("a * b\n", DocExport.text("Code", DocKind.TEXT, "a * b\n\n"))
    }

    @Test fun aWebPageHasRealHeadingsAndNothingThatLoadsOrRuns() {
        val o = page()
        assertTrue("<h1 dir=\"auto\">Plants</h1>" in o); assertEquals(1, Regex("<h1").findAll(o).count())
        assertTrue("default-src 'none'" in o); assertFalse("<script" in o); assertTrue("&lt;b&gt;this" in o)
        assertEquals("only the picture of the chat", listOf("data:image/png;base64,AAAA"), Regex("src=\"([^\"]*)\"").findAll(o).map { it.groupValues[1] }.toList())
        assertTrue("<a href=\"https://example.org/x.png\"" in o); assertTrue("<svg" in o && ">Fern</text>" in o); assertTrue("<th scope=\"col\"" in o)
        assertTrue(o, Regex("<ul class=\"box\"><li dir=\"auto\"><input type=\"checkbox\" checked disabled aria-label=\"Done\"> Soil</li>\\s*<li dir=\"auto\"><input[^>]*> Bark<ol start=\"1\"><li dir=\"auto\">fine</li></ol>\\s*</li></ul>").containsMatchIn(o))
        assertFalse("onerror=x" in page("[a](https://e.org/\"onerror=x)").replace("&quot;onerror=x", ""))
    }

    @Test fun everyListIsClosed() = listOf("- a\n  - b\n    - c\n- d", "1. a\n   - b\n2. c\n\ntext\n\n3. d", "- a\n1. b", "  - a\n- b").forEach { t ->
        val o = page(t); for (tag in listOf("ul", "ol", "li")) assertEquals("$tag in $t", Regex("<$tag[ >]").findAll(o).count(), Regex("</$tag>").findAll(o).count())
    }

    @Test fun aTableIsWrittenForTheSpreadsheetsOfThisCountry() {
        val t = "Item,Price,Code,Note\nPot,\"1,200.50\",007,\"a \"\"b\"\"\"\nBag,12.5,01067,-5\nBox,3,1,=1+1"
        assertEquals("\uFEFFItem;Price;Code;Note\r\nPot;1200,50;007;\"a \"\"b\"\"\"\r\nBag;12,5;01067;-5\r\nBox;3;1;'=1+1\r\n", DocExport.csv(t, comma = true))
        assertEquals("\uFEFFItem,Price,Code,Note\r\nPot,1200.50,007,\"a \"\"b\"\"\"\r\nBag,12.5,01067,-5\r\nBox,3,1,'=1+1\r\n", DocExport.csv(t, comma = false))
        assertEquals("\uFEFFA,B\r\n12.5,x;y\r\n", DocExport.csv("A;B\n12,5;\"x;y\"", comma = false))
        for (f in listOf("+cmd|x", "@SUM(A1)", "-2+3", "=HYPERLINK(1)")) assertEquals("\uFEFFA\r\n'$f\r\n", DocExport.csv("A\n$f", comma = false))
    }

    @Test fun noFormSaysAnythingOfTheChatOrThePhone() {
        // The name of the file of a picture holds the time at which it was made.
        for (o in listOf(page(), DocExport.markdown("Plants", text), DocExport.text("Plants", DocKind.MARKDOWN, text))) assertFalse(o, "img_1" in o || "picture:" in o || "aboose" in o)
    }

    // ----- what is added to a PDF -----

    private val pdf: ByteArray = buildString {
        val at = mutableListOf<Int>()
        fun obj(s: String) { at += length; append("${at.size} 0 obj\n$s\nendobj\n") }
        append("%PDF-1.4\n"); obj("<</Type /Catalog\n/Pages 2 0 R>>"); obj("<</Type /Pages\n/Count 2\n/Kids [3 0 R 4 0 R]>>"); obj("<</Type /Page\n/Parent 2 0 R\n/MediaBox [0 0 595 842]>>"); obj("<</Type /Page\n/Parent 2 0 R\n/MediaBox [0 0 595 842]>>"); obj("<</Producer (P)>>")
        val x = length; append("xref\n0 6\n0000000000 65535 f \n" + at.joinToString("") { "%010d 00000 n \n".format(it) } + "trailer\n<</Size 6\n/Root 1 0 R\n/Info 5 0 R>>\nstartxref\n$x\n%%EOF\n")
    }.toByteArray(Charsets.ISO_8859_1)

    @Test fun headingsAndLinksArePutBehindThePdf() {
        val b = PdfMore.add(pdf, "Tür", listOf(PdfHead("A", 1, 0, 800f), PdfHead("B", 2, 0, 400f), PdfHead("C", 2, 1, 800f), PdfHead("D", 1, 1, 300f)), listOf(PdfLink(1, 10f, 20f, 30f, 40f, "https://e.org/a(b) ä")))
        val s = String(b, Charsets.ISO_8859_1)
        assertArrayEquals("what Android wrote is not touched", pdf, b.copyOf(pdf.size))
        assertTrue("<FEFF005400FC0072>" in s); assertTrue("/URI (https://e.org/a%28b%29%20%C3%A4)" in s); assertTrue("/Outlines 6 0 R" in s)
        // B and C lie under A, and D beside it.
        assertTrue(s, Regex("7 0 obj\n<</Title <FEFF0041> /Parent 6 0 R /Dest \\[3 0 R /XYZ 0 800.0 0] /Next 10 0 R /First 8 0 R /Last 9 0 R /Count 2>>").containsMatchIn(s))
        val start = s.substringAfterLast("startxref\n").substringBefore("\n").toInt(); assertTrue(s.startsWith("xref", start))
        Regex("(\\d+) 1\n(\\d{10}) 00000 n ").findAll(s, start).forEach { m -> assertTrue(m.value, s.startsWith("${m.groupValues[1]} 0 obj", m.groupValues[2].toInt())) }
    }
    @Test fun aPdfThatLooksDifferentIsLeftAlone() { val x = "%PDF-1.7 something".toByteArray(); assertSame(x, PdfMore.add(x, "T", emptyList(), emptyList())) }
}
