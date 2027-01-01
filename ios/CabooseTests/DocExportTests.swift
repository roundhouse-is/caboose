import Foundation
import PDFKit
import Testing
@testable import Caboose

/// What leaves the app, as `DocExportTest` of the Android app has it.
struct DocExportTests {
    private let text = """
    # Plants

    See [ferns](https://example.org/f) & <b>this</b>.

    ![Three pots](picture:img_1.png)

    ![Far](https://example.org/x.png)

    ```chart
    {"kind":"bar","title":"Water","x":["Fern","Ivy"],"series":[{"name":"Litres","y":[4,1.5]}]}
    ```

    ```
    ![code](https://example.org/no.png)
    ```

    - [x] Soil
    - [ ] Bark
      1. fine

    | Plant | Price |
    |---|---|
    | Fern | 12 |
    """
    private func page(_ t: String? = nil, _ kind: DocKind = .markdown) -> String { DocHtml.page("Plants", kind, t ?? text, picture: { $0 == "img_1.png" ? PagePicture(mime: "image/png", bytes: Data([4])) : nil }) { _ in Data([1, 2, 3]) } }
    private func count(_ p: String, _ s: String) -> Int { Pattern(p).each(s).count }

    @Test func markdownHasChartsAsTablesAndNoPictureThatLoads() {
        let o = DocExport.markdown("Other name", text)
        #expect(o.hasPrefix("# Plants\n") && o.contains("*Three pots*") && o.contains("\n[Far](https://example.org/x.png)") && o.contains("![code](https://example.org/no.png)"))
        #expect(!o.contains("```chart") && o.contains("| Ivy |") && o.contains("- [x] Soil"))
        #expect(DocExport.markdown("N", "Use `![a](https://e.org/b.png)` here").contains("Use `![a](https://e.org/b.png)` here") && DocExport.markdown("Name", "Words").hasPrefix("# Name\n\nWords"))
    }
    @Test func plainTextHasNoMarks() {
        let o = DocExport.text("Plants", .markdown, text)
        #expect(o.hasPrefix("Plants\n") && o.contains("ferns (https://example.org/f)") && o.contains("[x] Soil\n[ ] Bark\n  1. fine") && !o.contains("|---") && !o.contains("# "))
        #expect(DocExport.text("Code", .text, "a * b\n\n") == "a * b\n")
    }
    @Test func aWebPageHasRealHeadingsAndNothingThatLoadsOrRuns() {
        let o = page()
        #expect(o.contains("<h1 dir=\"auto\">Plants</h1>") && count("<h1", o) == 1 && o.contains("default-src 'none'") && !o.contains("<script") && o.contains("&lt;b&gt;this"))
        #expect(Pattern("src=\"([^\"]*)\"").each(o).map { $0.groups[1] } == ["data:image/png;base64,BA==", "data:image/png;base64,AQID"] && o.contains("<figcaption dir=\"auto\">Three pots") && o.contains("<a href=\"https://example.org/x.png\"") && o.contains("<th scope=\"col\""))
        #expect(Pattern(#"<ul class="box"><li dir="auto"><input type="checkbox" checked disabled aria-label="Done"> Soil</li>\s*<li dir="auto"><input[^>]*> Bark<ol start="1"><li dir="auto">fine</li></ol>\s*</li></ul>"#).matches(o))
        #expect(!page("[a](https://e.org/\"onerror=x)").replacingOccurrences(of: "&quot;onerror=x", with: "").contains("onerror=x"))
    }
    @Test(arguments: ["- a\n  - b\n    - c\n- d", "1. a\n   - b\n2. c\n\ntext\n\n3. d", "- a\n1. b", "  - a\n- b"]) func everyListIsClosed(_ t: String) {
        for tag in ["ul", "ol", "li"] { #expect(count("<\(tag)[ >]", page(t)) == count("</\(tag)>", page(t))) }
    }
    @Test func aTableIsWrittenForTheSpreadsheetsOfThisCountry() {
        let t = "Item,Price,Code,Note\nPot,\"1,200.50\",007,\"a \"\"b\"\"\"\nBag,12.5,01067,-5\nBox,3,1,=1+1"
        #expect(DocExport.csv(t, comma: true) == "\u{FEFF}Item;Price;Code;Note\r\nPot;1200,50;007;\"a \"\"b\"\"\"\r\nBag;12,5;01067;-5\r\nBox;3;1;'=1+1\r\n")
        #expect(DocExport.csv(t, comma: false) == "\u{FEFF}Item,Price,Code,Note\r\nPot,1200.50,007,\"a \"\"b\"\"\"\r\nBag,12.5,01067,-5\r\nBox,3,1,'=1+1\r\n")
        #expect(DocExport.csv("A;B\n12,5;\"x;y\"", comma: false) == "\u{FEFF}A,B\r\n12.5,x;y\r\n")
        for f in ["+cmd|x", "@SUM(A1)", "-2+3", "=HYPERLINK(1)"] { #expect(DocExport.csv("A\n\(f)", comma: false) == "\u{FEFF}A\r\n'\(f)\r\n") }
    }
    @Test func noFormSaysAnythingOfTheChatOrThePhone() {
        for o in [page(), DocExport.markdown("Plants", text), DocExport.text("Plants", .markdown, text)] { #expect(!o.contains("img_1") && !o.contains("picture:") && !o.contains("aboose")) }
        #expect(DocExport.fileName(" A/B: \"plan\"... ") == "A B plan" && DocExport.fileName("...") == "Document")
    }

    private func pdf(_ name: String, _ kind: DocKind, _ t: String) async throws -> PDFDocument {
        try #require(PDFDocument(data: try await DocPaper.pdf(name, kind, t) { _ in nil }))
    }
    @Test func aPdfHasWordsLinksAndHeadings() async throws {
        let p = try await pdf("Plants", .markdown, text + "\n\n## Care\n\n" + String(repeating: "Water them. Care is easy, and this line is here to fill a page.\n\n", count: 60) + "## End\n\nThe last words.")
        #expect(p.pageCount > 1 && p.string?.contains("The last words.") == true && p.string?.contains("1 / \(p.pageCount)") == true)
        #expect(p.page(at: p.pageCount - 1)?.annotations.compactMap { $0.url?.absoluteString } == ["https://example.org/f", "https://example.org/x.png"])
        let top = try #require(p.outlineRoot?.child(at: 0))
        #expect(p.outlineRoot?.numberOfChildren == 1 && top.label == "Plants" && (0..<top.numberOfChildren).map { top.child(at: $0)?.label } == ["Care", "End"])
        #expect(top.child(at: 1)?.destination?.page == p.page(at: p.pageCount - 1))
        #expect(p.documentAttributes?[PDFDocumentAttribute.titleAttribute] as? String == "Plants")
        #expect(p.documentAttributes?[PDFDocumentAttribute.authorAttribute] == nil)
        #expect(p.documentAttributes?[PDFDocumentAttribute.subjectAttribute] == nil)
        #expect(p.documentAttributes?[PDFDocumentAttribute.keywordsAttribute] == nil)
        #expect(p.documentAttributes?[PDFDocumentAttribute.creatorAttribute] == nil)
        #expect(p.documentAttributes?[PDFDocumentAttribute.producerAttribute] == nil)
        #expect(p.documentAttributes?[PDFDocumentAttribute.creationDateAttribute] == nil)
        #expect(p.documentAttributes?[PDFDocumentAttribute.modificationDateAttribute] == nil)
        let bytes = String(decoding: try await DocPaper.pdf("Plants", .markdown, text) { _ in nil }, as: UTF8.self)
        #expect(!bytes.contains("Quartz PDFContext") && !bytes.contains("/CreationDate") && !bytes.contains("/ModDate"))
    }

    @Test func stripMetadataRemovesInfoXmpIndirectAndIncrementalMetadata() {
        var offsets: [Int] = []
        var s = "%PDF-1.4\n"
        func obj(_ num: Int, _ body: String) {
            while offsets.count < num { offsets.append(0) }
            offsets[num - 1] = s.utf8.count
            s += "\(num) 0 obj\n\(body)\nendobj\n"
        }
        let xmp = "<?xpacket begin=\"\"?><x:xmpmeta><dc:creator>SecretXmpAuthor</dc:creator><exif:GPSLatitude>46.9N</exif:GPSLatitude></x:xmpmeta><?xpacket end=\"w\"?>"
        let decoy = "BT /Info 1 0 R SecretKeep ET"
        obj(1, "<</Type /Catalog /Pages 2 0 R /Metadata 6 0 R>>")
        obj(2, "<</Type /Pages /Count 1 /Kids [3 0 R]>>")
        obj(3, "<</Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R>>")
        obj(4, "<</Length \(decoy.utf8.count)>>\nstream\n\(decoy)\nendstream")
        obj(5, "<</Title (Lease Draft) /Author 7 0 R /Subject (Home) /Keywords (Rent) /Creator (SecretCreator) /Producer (SecretProducer) /CreationDate (D:20261231100000Z) /ModDate (D:20261231110000Z)>>")
        obj(6, "<</Type /Metadata /Subtype /XML /Length \(xmp.utf8.count)>>\nstream\n\(xmp)\nendstream")
        obj(7, "(SecretIndirectAuthor)")
        let xref1 = s.utf8.count
        s += "xref\n0 8\n0000000000 65535 f \n"
        for off in offsets { s += String(format: "%010d 00000 n \n", off) }
        s += "trailer\n<</Size 8 /Root 1 0 R /Info 5 0 R>>\nstartxref\n\(xref1)\n%%EOF\n"
        let obj8At = s.utf8.count
        s += "8 0 obj\n<</Author (SecretUpdatedAuthor) /Producer (UpdatedProducer)>>\nendobj\n"
        let xref2 = s.utf8.count
        s += "xref\n8 1\n" + String(format: "%010d 00000 n \n", obj8At)
        s += "trailer\n<</Size 9 /Root 1 0 R /Info 8 0 R /Prev \(xref1)>>\nstartxref\n\(xref2)\n%%EOF\n"

        let raw = Data(s.utf8)
        let stripped = DocPaper.stripMetadata(raw, keepTitle: false)
        #expect(stripped.count == raw.count)
        let out = String(decoding: stripped, as: UTF8.self)
        for secret in ["Lease Draft", "SecretIndirectAuthor", "SecretCreator", "SecretProducer", "SecretXmpAuthor", "GPSLatitude", "SecretUpdatedAuthor", "UpdatedProducer", "20261231100000Z", "20261231110000Z", "/Metadata 6 0 R"] {
            #expect(!out.contains(secret), "leaked \(secret)")
        }
        #expect(out.contains(decoy))
        let outBytes = [UInt8](stripped)
        for (idx, off) in offsets.enumerated() {
            let head = String(decoding: outBytes[off..<min(off + 12, outBytes.count)], as: UTF8.self)
            #expect(head.hasPrefix("\(idx + 1) 0 obj"), "object \(idx + 1) offset shifted")
        }

        let withTitle = String(decoding: DocPaper.stripMetadata(raw, keepTitle: true), as: UTF8.self)
        #expect(withTitle.contains("/Title (Lease Draft)"))
        for secret in ["SecretIndirectAuthor", "SecretCreator", "SecretProducer", "SecretXmpAuthor", "SecretUpdatedAuthor", "20261231100000Z"] {
            #expect(!withTitle.contains(secret), "keepTitle leaked \(secret)")
        }

        let xrefPdf = Data("%PDF-1.5\n1 0 obj\n<</Type /XRef /Size 2 /Info 99 0 R /Length 0>>\nstream\n\nendstream\nendobj\n%%EOF\n".utf8)
        let strippedXref = DocPaper.stripMetadata(xrefPdf, keepTitle: false)
        #expect(strippedXref.count == xrefPdf.count)
        #expect(!String(decoding: strippedXref, as: UTF8.self).contains("/Info 99 0 R"))

        let plain = Data("plain text".utf8)
        #expect(DocPaper.stripMetadata(plain) == plain)
    }

    @Test func stripMetadataHandlesIndirectLengthWithoutEol() {
        let s = "%PDF-1.4\n" +
            "1 0 obj\n<</Length 9 0 R>>\nstream\nBT (KeepMe) Tj ETendstream\n% gap\nendobj\n" +
            "2 0 obj\n<</Author (SecretAfterIndirect) /Producer (SecretProd)>>\nendobj\n" +
            "3 0 obj\n<</Length 4>>\nstream\nabcd\nendstream\nendobj\n" +
            "9 0 obj\n17\nendobj\n" +
            "trailer\n<</Size 10 /Info 2 0 R>>\n%%EOF\n"
        let raw = Data(s.utf8)
        let stripped = DocPaper.stripMetadata(raw, keepTitle: false)
        #expect(stripped.count == raw.count)
        let out = String(decoding: stripped, as: UTF8.self)
        #expect(out.contains("KeepMe"))
        #expect(out.contains("abcd"))
        #expect(!out.contains("SecretAfterIndirect"))
        #expect(!out.contains("SecretProd"))
    }
    /// Upright, then on its side, then as lists, on the paper of both worlds.
    @Test(arguments: [CGSize(width: 595, height: 842), CGSize(width: 612, height: 792)]) func aWideTableFindsItsRoom(_ sheet: CGSize) async throws {
        func table(_ n: Int) -> String { (0..<40).map { r in (0..<n).map { r == 0 ? "Column\($0)" : "Words\(r)x\($0)" }.joined(separator: ",") }.joined(separator: "\n") }
        func pdf(_ n: Int) async throws -> PDFDocument { try #require(PDFDocument(data: try await DocPaper.pdf("Table", .csv, table(n), on: sheet) { _ in nil })) }
        let small = try await pdf(4), wide = try await pdf(10), huge = try await pdf(30)
        func size(_ d: PDFDocument) -> CGSize { d.page(at: 0)?.bounds(for: .mediaBox).size ?? .zero }
        #expect(size(small) == sheet && size(wide) == CGSize(width: sheet.height, height: sheet.width) && size(huge) == sheet, "\(size(small)), \(size(wide)), \(size(huge))")
        #expect(huge.string?.contains("Column29: Words39x29") == true && small.string?.contains("Words39x3") == true && wide.string?.contains("Words39x9") == true)
        #expect(small.page(at: 1)?.string?.contains("Column0") == true, "the names stand on each page")
    }
    /// Without the model, so it also works with one that cannot call tools.
    @Test func anAnswerBecomesADocument() async throws {
        let s = try StandIn(.words("## Trains\n\nThe *first* one leaves at seven.")), (_, c) = try saved(s)
        c.submit("When?"); await c.wait()
        c.keep(try #require(c.answer))
        let d = try #require(c.chat?.papers.first)
        #expect(d.name == "Trains" && d.about == "The first one leaves at seven." && d.newest?.text == c.answer?.text && c.reading?.doc == d.id && c.entries.last.flatMap(DocCard.of)?.doc == d.id && s.chats.count == 1)
    }
}
