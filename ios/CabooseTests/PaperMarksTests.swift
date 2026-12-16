import Foundation
import PDFKit
import Testing
import UIKit
@testable import Caboose

/// The cases of paper-marks.json, which `PaperMarksTest` on Android reads too.
private final class Here {}

@MainActor struct PaperMarksTests {
    let doc: [String: Any]
    init() throws {
        let url = try #require(Bundle(for: Here.self).url(forResource: "paper-marks", withExtension: "json"))
        doc = try #require(try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
    }
    private func l(_ o: [String: Any], _ k: String) -> [[String: Any]] { o[k] as? [[String: Any]] ?? [] }
    private func s(_ o: [String: Any], _ k: String) -> String { o[k] as? String ?? "" }
    private func b(_ o: [String: Any], _ k: String) -> Bool { o[k] as? Bool ?? false }

    @Test func eachKindGetsItsMark() {
        for c in l(doc, "marks") { #expect(PaperMarks.mark(s(c, "kind")).rawValue == s(c, "mark"), "\(s(c, "case"))") }
        #expect(PaperMarks.mark(nil) == .icon)
    }

    @Test func theViewerGoesThroughThePapersInTheirOrder() {
        for c in l(doc, "viewer") {
            let papers = l(c, "papers").map { PaperMarks.Paper(file: b($0, "file"), words: b($0, "words")) }, items = PaperMarks.items(papers)
            #expect(items == c["items"] as? [Int], "\(s(c, "case"))")
            let at = PaperMarks.at(c["tapped"] as? Int ?? -1, in: items)
            #expect(at == c["at"] as? Int, "\(s(c, "case"))")
            #expect(PaperMarks.says(at, items.count) == s(c, "says"))
            #expect(PaperMarks.next(at, items.count) == b(c, "next"))
            #expect(PaperMarks.previous(at) == b(c, "previous"))
        }
    }

    @Test func theViewerOffersWhatThePaperHas() {
        for c in l(doc, "actions") {
            #expect(PaperMarks.bar(file: b(c, "file"), words: b(c, "words")) == c["bar"] as? [String], "\(s(c, "case"))")
            #expect(PaperMarks.menu(file: b(c, "file"), words: b(c, "words"), open: b(c, "open")) == c["menu"] as? [String], "\(s(c, "case"))")
        }
    }

    @Test func theRowSaysThePagesOnceTheFirstIsDrawn() {
        for c in l(doc, "details") {
            #expect(PaperMarks.detail(name: c["name"] as? String, kind: s(c, "kind"), pages: c["pages"] as? Int, size: s(c, "size")) == s(c, "detail"), "\(s(c, "case"))")
        }
    }

    @Test func atTheLargestTextThePictureStandsWideAboveTheWords() {
        #expect(PaperMarks.size(64, large: false) == CGSize(width: 64, height: 64))
        #expect(PaperMarks.size(40, large: false) == CGSize(width: 64, height: 64))
        #expect(PaperMarks.size(80, large: false) == CGSize(width: 80, height: 80))
        #expect(PaperMarks.size(200, large: false) == CGSize(width: 96, height: 96))
        #expect(PaperMarks.size(200, large: true) == CGSize(width: 168, height: 112))
    }

    /// An invented letter of two pages: a dark band on top, as a letterhead, and white below it.
    @Test func aPageShowsItsTopNotItsMiddle() throws {
        let url = URL.temporaryDirectory.appending(path: "letter-\(UUID().uuidString).pdf")
        defer { try? FileManager.default.removeItem(at: url) }
        let page = CGRect(x: 0, y: 0, width: 600, height: 840)
        try UIGraphicsPDFRenderer(bounds: page).pdfData { c in
            c.beginPage()
            UIColor.black.setFill(); UIRectFill(CGRect(x: 0, y: 0, width: 600, height: 60))
            c.beginPage()
        }.write(to: url)
        let made = try #require(PaperMarks.top(url, CGSize(width: 120, height: 120)))
        #expect(made.pages == 2)
        let image = try #require(made.image.cgImage)
        #expect(image.width == 120 && image.height == 120)
        // Black at the top edge, white at the bottom: the top of the page, cut to the width.
        #expect(gray(image, 60, 2) < 60)
        #expect(gray(image, 60, 110) > 200)
    }

    @Test func aLockedPdfKeepsItsIcon() throws {
        let url = URL.temporaryDirectory.appending(path: "locked-\(UUID().uuidString).pdf")
        defer { try? FileManager.default.removeItem(at: url) }
        let d = UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: 200, height: 200)).pdfData { $0.beginPage() }
        let pdf = try #require(PDFDocument(data: d))
        #expect(pdf.write(to: url, withOptions: [.userPasswordOption: "invented", .ownerPasswordOption: "invented"]))
        #expect(PaperMarks.top(url, CGSize(width: 64, height: 64)) == nil)
    }

    private func gray(_ i: CGImage, _ x: Int, _ y: Int) -> Int {
        var px = [UInt8](repeating: 0, count: 4)
        let c = CGContext(data: &px, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        c.draw(i, in: CGRect(x: -x, y: -(i.height - 1 - y), width: i.width, height: i.height))
        return Int(px[0])
    }
}
