import Foundation
import SwiftData
import Testing
@testable import Caboose

/// What is kept beside the chats: documents and pictures.
@MainActor struct FilesTests {
    /// A chat with a photo, a drawn picture and a document.
    private func made() throws -> (AppModel, Router, Chat, [Filed]) {
        let (a, _) = try saved(try StandIn()), c = Chat(title: "The flat", system: "")
        a.store.context.insert(c)
        let photo = Entry(order: 0, role: .user, text: "What plant is this?", file: try a.store.keep(Data([1]), as: "jpg")), drawn = Entry(order: 1, role: .assistant, kind: .picture, text: "A red train", file: try a.store.keep(Data([2]), as: "png"))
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
}
