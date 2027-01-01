import Foundation
import SwiftData
import Testing
import UIKit
@testable import Caboose

/// What is kept beside the chats: documents and pictures.
@MainActor struct FilesTests {
    /// A chat with a photo, a drawn picture and a document.
    private func made() throws -> (AppModel, Router, Chat, [Filed]) {
        let (a, _) = try saved(try StandIn()), c = Chat(title: "The flat", system: "")
        a.store.context.insert(c)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let tiny = UIGraphicsImageRenderer(size: CGSize(width: 1, height: 1), format: format).image { _ in
            UIColor.red.setFill()
            UIRectFill(CGRect(x: 0, y: 0, width: 1, height: 1))
        }
        let tinyJpg = try #require(tiny.jpegData(compressionQuality: 0.9))
        let tinyPng = try #require(tiny.pngData())
        let photo = Entry(order: 0, role: .user, text: "What plant is this?", file: try a.store.keep(tinyJpg, as: "jpg")), drawn = Entry(order: 1, role: .assistant, kind: .picture, text: "A red train", file: try a.store.keep(tinyPng, as: "png"))
        let d = Document(name: "Report", about: "What the visit showed", kind: .markdown)
        a.store.context.insert(d); d.chat = c
        d.add("# Report\n\n" + String(repeating: "The walls are dry. ", count: 10) + "The **rent** goes up in May, and nothing else changes for anybody who lives in this house until the end of the year.", whole: true)
        let card = Entry(order: 2, role: .system, kind: .document, text: DocCard(doc: d.id, name: d.name, about: d.about).kept)
        for (i, e) in [photo, drawn, card].enumerated() { a.store.context.insert(e); e.chat = c; e.created = .now - Double(100 - i) }
        try a.store.context.save()
        return (a, Router(a), c, [.document(d), .picture(drawn), .picture(photo)])
    }

    @Test func filesAreFoundByWords() throws {
        let (a, _, _, f) = try made()
        #expect(a.store.files("report") == [f[0]] && a.store.files("RENT") == [f[0]] && a.store.files("red") == [f[1]] && a.store.files("plant") == [f[2]] && a.store.files(" ").isEmpty && a.store.files("boat").isEmpty)
        #expect(f[0].near("report") == nil && f[1].near("red") == nil)
        let near = try #require(f[0].near("rent"))
        #expect(near.hasPrefix("\u{2026}") && near.hasSuffix("\u{2026}") && near.contains("dry. The rent goes up in May") && near.count < 140)
        #expect(f.map(\.name) == ["Report", "A red train", "Photo"] && f.map(\.what) == ["Document", "Picture", "Photo"] && f[2].line == "What plant is this?" && f[0].from.hasPrefix("The flat, "))
    }
    @Test func theChatTitleIsLeftOutWhereItOnlyRepeatsTheNameOrTheLine() {
        #expect(Filed.fromLine(chat: "Plan the garden", name: "Garden plan", line: "Plan the garden for spring", day: "Mon") == "Mon")
        #expect(Filed.fromLine(chat: "garden plan", name: "Garden plan", line: "", day: "Mon") == "Mon")
        #expect(Filed.fromLine(chat: "Spring jobs", name: "Garden plan", line: "Beds and seeds", day: "Mon") == "Spring jobs, Mon")
        #expect(Filed.fromLine(chat: "", name: "Garden plan", line: "", day: "Mon") == "Mon")
        #expect(Filed.fromLine(chat: "Spring jobs", name: "Garden plan", line: "Seen Mon", day: "Mon") == "Spring jobs")
    }
    @Test func aDeletedFileIsOutOfSightAndComesBack() throws {
        let (a, r, c, f) = try made()
        r.removal.start(f[1])
        #expect(f.map(r.shows) == [true, false, true] && r.deleted == nil)
        r.removal.undo()
        #expect(f.allSatisfy(r.shows))
        r.removal.start(f[1]); r.removal.start(f[0])
        #expect(a.store.files("red").isEmpty && c.ordered[1].gone, "a second one ends the time of the first")
        r.removal.finish()
        #expect(c.documents.isEmpty && c.entries.count == 3)
        r.delete(c)
        #expect(!r.shows(f[2]) && r.deleted == c, "what goes with the chat is out of sight with it")
    }
    @Test func severalGoAndComeBackTogether() throws {
        let (a, r, c, f) = try made()
        r.removal.start([f[0], f[2]])
        #expect(f.map(r.shows) == [false, true, false] && Filed.deleted(r.removal.things) == "Deleted: 2 files" && Filed.deleted([f[2]]) == "Photo deleted" && Filed.deleted([.chat(c)]) == "Chat deleted, with 1 document.")
        r.removal.undo()
        #expect(f.allSatisfy(r.shows) && c.documents.count == 1)
        r.removal.start([f[0], f[2]]); r.removal.finish()
        #expect(c.documents.isEmpty && c.ordered[0].gone && !c.ordered[1].gone && a.store.files("red") == [f[1]])
    }
    @Test func severalAreSharedAsFiles() async throws {
        let (a, _, c, f) = try made(), twin = Document(name: "Report", about: "", kind: .csv)
        a.store.context.insert(twin); twin.chat = c; twin.add("a,b", whole: true)
        let third = Document(name: "Report", about: "", kind: .markdown)
        a.store.context.insert(third); third.chat = c; third.add("Again", whole: true)
        let urls = await DocFile.make(f + [.document(twin), .document(third)], media: a.store.media)
        #expect(urls.map(\.lastPathComponent) == ["Report.md", c.ordered[1].file, c.ordered[0].file, "Report.csv", "Report 2.md"])
        let copied = try Data(contentsOf: urls[1])
        #expect(copied.starts(with: [0x89, 0x50, 0x4E, 0x47]) && UIImage(data: copied) != nil)
        DocFile.clear()
    }
    @Test(arguments: ["png", "jpg"]) func aPictureIsTurnedToTheRight(_ type: String) async throws {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        // Red on the left, so it is on top after a quarter to the right.
        let image = UIGraphicsImageRenderer(size: CGSize(width: 60, height: 20), format: format).image { c in
            UIColor.blue.setFill(); c.fill(CGRect(x: 0, y: 0, width: 60, height: 20))
            UIColor.red.setFill(); c.fill(CGRect(x: 0, y: 0, width: 30, height: 20))
        }
        let data = try #require(type == "png" ? image.pngData() : image.jpegData(compressionQuality: 1)), name = "\(UUID().uuidString).\(type)", url = URL.temporaryDirectory.appending(path: name)
        try data.write(to: url)
        #expect(await Pictures.turn(url) && Pictures.turned.times[name] == 1)
        let next = try Data(contentsOf: url), turned = try #require(UIImage(data: next)?.cgImage)
        #expect(turned.width == 20 && turned.height == 60 && next.starts(with: [0xFF, 0xD8]) == (type == "jpg"))
        let top = try #require(turned.cropping(to: CGRect(x: 8, y: 8, width: 1, height: 1))), one = UIGraphicsImageRenderer(size: CGSize(width: 1, height: 1), format: format).image { _ in UIImage(cgImage: top).draw(at: .zero) }
        let dot = try #require(one.cgImage?.dataProvider?.data as Data?)
        #expect(dot.contains { $0 > 200 } && Pictures.small(next, 60)?.size == CGSize(width: 20, height: 60))
        #expect(await !Pictures.turn(.temporaryDirectory.appending(path: "nothing.png")))
    }
    @Test func theChatOfAFileOpensAtItsPlace() throws {
        let (_, r, c, f) = try made()
        r.path = [.files]
        r.open(f[0])
        #expect(r.now?.chat == c && r.now?.place == c.ordered[2].id && r.path.first == .files)
        // Deleted files are not sent again from there.
        r.path = [.files]; r.removal.start(f[2]); r.open(f[1])
        #expect(r.removal.thing == nil && c.ordered[0].gone && r.now?.place == c.ordered[1].id)
        r.new()
        #expect(r.path.count == 1)
    }
    /// The answer that changes a document goes on when the reader is closed, and the chat shows it.
    @Test func aReaderThatClosesKeepsItsAnswer() async throws {
        let (_, r, c, _) = try made(), m = r.model(c)
        m.submit("Shorter"); r.left(m)
        #expect(r.model(c) == m)
        await m.wait()
        #expect(r.model(c) != m)
    }
    @Test func manyFilesHaveMonths() {
        func some(_ n: Int) -> [Filed] { (0..<n).map { i in let e = Entry(order: 0, role: .user, text: ""); e.created = Date(timeIntervalSince1970: 1_790_000_000 - Double(i) * 86_400 * 5); return .picture(e) } }
        #expect(Filed.byMonth([]).isEmpty && Filed.byMonth(some(12)).map(\.month) == [""] && Filed.byMonth(some(13)).count > 1 && Filed.byMonth(some(13)).flatMap(\.files).count == 13)
    }
    @Test func documentFromDateMatchesReportDateFormat() throws {
        let (a, _, c, _) = try made()
        let fixed = try #require(When.date("2026-12-18T12:00:00Z"))
        let reportText = ResearchReport.assemble(ReportAssembly(
            question: "Which account?",
            proposedTitle: "Checking account comparison",
            depth: .normal,
            pagesRead: 4,
            minutes: 2,
            date: fixed,
            light: LightResult(isLight: false, reasons: []),
            confidence: "clear",
            verdict: "Summary.",
            sections: [],
            table: nil,
            claims: [],
            disagreements: [],
            unknowns: [],
            sources: [],
            extractedCount: 0,
            unfoundedCount: 0,
            notConfirmedCount: 0,
            modelName: "test-model"
        ))
        let doc = Document(name: "Checking account comparison", about: DocCall.about(of: Citations.bare(reportText)), kind: .markdown)
        doc.changed = fixed
        a.store.context.insert(doc)
        doc.chat = c
        try a.store.context.save()
        let filed = Filed.document(doc)
        #expect(filed.from == "The flat")
        #expect(filed.line.contains("18 Dec 2026"))
        #expect(!filed.from.contains("18 Dec 2026"), "the date is not repeated on the row")
    }
}
