import Foundation
import PDFKit
import Testing
import UIKit
@testable import Caboose

/// A generated PDF with an invented two-row table, written cell by cell in column order like a rail reservation.
@MainActor struct PdfRowsTests {
    static func pdf(_ cells: [(String, CGFloat, CGFloat)]) -> Data {
        UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: 595, height: 842)).pdfData { c in
            c.beginPage()
            let attributes: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 12)]
            for (text, x, y) in cells { (text as NSString).draw(at: CGPoint(x: x, y: y), withAttributes: attributes) }
        }
    }

    @Test func pdfTextKeepsEachTableRowOnOneLine() async throws {
        let data = Self.pdf([
            ("Harrowmere Hbf", 30, 70), ("Berlin Hbf", 30, 98),
            ("17.12.", 160, 70), ("18.12.", 160, 98),
            ("ab 23:17", 230, 70), ("an 00:31", 230, 98),
            ("Platform 14", 320, 70), ("Platform 5", 320, 98),
            ("ICE 592", 420, 70),
        ])
        let store = try Store.temporary(), file = try FolderFiles.put(store, data, PaperFile.pdf)
        let text = await FolderFiles.words(FolderFiles.url(store, file), file).text
        let lines = text.components(separatedBy: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        let first = lines.first { $0.contains("Harrowmere Hbf") } ?? ""
        let second = lines.first { $0.contains("Berlin Hbf") } ?? ""
        #expect(first.contains("17.12.") && first.contains("ab 23:17") && first.contains("Platform 14") && first.contains("ICE 592"), Comment(rawValue: text))
        #expect(second.contains("18.12.") && second.contains("an 00:31") && second.contains("Platform 5"), Comment(rawValue: text))
        #expect(lines.firstIndex(of: first).flatMap { i in lines.firstIndex(of: second).map { i < $0 } } == true)
    }
}
