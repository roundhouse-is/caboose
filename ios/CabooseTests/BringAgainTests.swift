import Foundation
import Testing
@testable import Caboose

/// Lines of what to bring that were kept before are asked about once, and what the person confirmed stays. The same case on Android.
@MainActor struct BringAgainTests {
    private final class NothingBox: MailBackend, @unchecked Sendable {
        func list(all: Bool, _ c: String, _ limit: Int) async throws -> [Mail] { [] }
        func get(all: Bool, _ uid: Int) async throws -> Mail? { nil }
        func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? { nil }
        func saveDraft(_ raw: Data) async throws {}
        func send(_ to: [String], _ raw: Data) async throws {}
    }

    @Test func keptLinesAreAskedAboutOnce() async throws {
        let store = try Store.temporary()
        var asked: [String] = [], said: [String: Bool] = ["The cabin crew is trained for this.": false]
        func work() -> FolderWork {
            let desk = MailDesk(boxes: { [] }, works: { _ in true }, found: FoundAddresses(), open: { _ in NothingBox() })
            var w = FolderWork(store: store, mail: desk, model: { FolderModel(room: 8_000) { _, _ in "{}" } }, now: { Date(milliseconds: 9_000) }, zone: TimeZone(identifier: "UTC")!, language: "English")
            w.brings = { l in asked.append(l); return said[l] }
            return w
        }
        func line(_ id: Int, _ t: String, confirmed: Bool = false) -> FolderEntry {
            var e = FolderEntry(id: id, kind: .term, words: t, value: t, quote: t, mail: 1, at: Date(milliseconds: 1), plan: TermFact(agreementKind: "flight", topic: "bring", summary: t, quote: t).text)
            e.confirmed = confirmed; return e
        }
        let f = Folder(name: "Lisbon", at: Date(milliseconds: 1)); f.state = .kept; f.said = Folder.none
        store.context.insert(f); store.number(f)
        while f.numbered() < 100 {}
        f.entries = [line(11, "The cabin crew is trained for this."), line(12, "A printed voucher"), line(13, "Keep the ticket until you arrive", confirmed: true)]
        try? store.context.save()
        func lines() -> [String] { f.entries.compactMap { TermFact.of($0) }.filter { $0.topic == "bring" }.map(\.summary).sorted() }
        await work().bringAgain(f.id)
        #expect(asked == ["The cabin crew is trained for this.", "A printed voucher"]); #expect(lines() == ["A printed voucher", "Keep the ticket until you arrive"])
        said["A printed voucher"] = true; asked = []
        await work().bringAgain(f.id); await work().bringAgain(f.id)
        #expect(asked == ["A printed voucher"], "without an answer it waits, and with one it is not asked again"); #expect(lines() == ["A printed voucher", "Keep the ticket until you arrive"])
    }
}
