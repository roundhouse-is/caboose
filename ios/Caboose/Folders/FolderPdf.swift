import PDFKit
import UIKit

/// Writes a `FolderBook` with the pages of its papers behind it. Everything is drawn on the phone, and the pages of a PDF stay words.
enum FolderPdf {
    /// Pages of papers in one document. With more, few apps could pass it on.
    static let most = 60

    /// A pass is a code for one person, and is never put in.
    static func can(_ p: FolderMail) -> Bool { p.file.map { $0.kind != PaperFile.pass } ?? !p.text.isBlank }

    /// The document, and what did not fit, or a blank.
    static func make(_ book: FolderBook, store: Store) async throws -> (data: Data, lost: String) {
        try await make(name: book.name, markdown: book.text, chosen: book.chosen, store: store)
    }

    /// Renders `markdown` with appended numbered `chosen` paper sheets.
    static func make(name: String, markdown: String, chosen: [(n: Int, paper: FolderMail)], store: Store) async throws -> (data: Data, lost: String) {
        let text = try await DocPaper.pdf(name, .markdown, markdown) { _ in nil }
        guard let doc = PDFDocument(data: text) else { throw CocoaError(.fileWriteUnknown) }
        var lost: [String] = [], pages = 0
        let paper = DocPaper.sheet
        for (n, p) in chosen {
            guard let f = p.file, f.kind != PaperFile.pass else { continue }
            try Task.checkCancellation()
            let title = "\(n). \(p.subject)", url = FolderFiles.url(store, f)
            if f.kind == PaperFile.pdf {
                guard let from = PDFDocument(url: url), !from.isLocked else { lost.append(p.subject); continue }
                for i in 0..<from.pageCount {
                    guard pages < most else { lost.append(p.subject); break }
                    guard let page = from.page(at: i), let drawn = sheet(title, from.pageCount > 1 ? "page \(i + 1) of \(from.pageCount)" : "", page, paper: paper) else { continue }
                    doc.insert(drawn, at: doc.pageCount); pages += 1
                }
            } else {
                guard pages < most else { lost.append(p.subject); continue }
                guard let picture = UIImage(contentsOfFile: url.path).flatMap(PDFPage.init(image:)), let drawn = sheet(title, "", picture, paper: paper) else { lost.append(p.subject); continue }
                doc.insert(drawn, at: doc.pageCount); pages += 1
            }
        }
        guard let raw = doc.dataRepresentation() else { throw CocoaError(.fileWriteUnknown) }
        let data = PdfMetadata.strip(raw, keepTitle: false)
        let names = lost.reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }
        return (data, names.isEmpty ? "" : "Not or only partly in it: \(names.joined(separator: ", ")). A document has room for \(most) pages of papers.")
    }

    /// One page: `title` on top, and under it `page` as large as the sheet allows. A page that lies on its side gets a sheet that does too.
    private static func sheet(_ title: String, _ part: String, _ page: PDFPage, paper: CGSize) -> PDFPage? {
        let box = page.bounds(for: .cropBox), turned = page.rotation % 180 != 0, size = turned ? CGSize(width: box.height, height: box.width) : box.size
        guard size.width.isFinite, size.height.isFinite, size.width > 1, size.height > 1 else { return nil }
        let side = size.width > size.height, w = side ? paper.height : paper.width, h = side ? paper.width : paper.height
        let edge: CGFloat = 28, top: CGFloat = 48
        let data = UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: w, height: h)).pdfData { c in
            c.beginPage()
            let ink: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 10), .foregroundColor: UIColor(red: 87 / 255, green: 87 / 255, blue: 78 / 255, alpha: 1)]
            let right = part.isEmpty ? 0 : (part as NSString).size(withAttributes: ink).width + 12
            let line = NSMutableParagraphStyle()
            line.lineBreakMode = .byTruncatingMiddle
            (title as NSString).draw(with: CGRect(x: edge, y: 20, width: w - 2 * edge - right, height: 14), options: .usesLineFragmentOrigin, attributes: ink.merging([.paragraphStyle: line]) { a, _ in a }, context: nil)
            if !part.isEmpty { (part as NSString).draw(at: CGPoint(x: w - edge - right + 12, y: 20), withAttributes: ink) }
            let scale = min((w - 2 * edge) / size.width, (h - top - edge) / size.height), x = (w - size.width * scale) / 2
            // The page draws itself upright with the origin at the bottom, as PDF does.
            c.cgContext.saveGState()
            c.cgContext.translateBy(x: x, y: top + size.height * scale)
            c.cgContext.scaleBy(x: scale, y: -scale)
            page.draw(with: .cropBox, to: c.cgContext)
            c.cgContext.restoreGState()
        }
        return PDFDocument(data: data)?.page(at: 0)
    }
}
