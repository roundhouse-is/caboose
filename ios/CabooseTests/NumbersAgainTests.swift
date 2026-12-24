import Foundation
import Testing
@testable import Caboose

/// Numbers that an earlier version read are held to the person's own matter once, and what the person said about them stays. The same cases on
/// Android.
@MainActor struct NumbersAgainTests {
    private final class Model {
        var asked: [String] = []
        /// What the decision model says of a number: not in it when it has no answer.
        var mine: [String: Bool] = ["LK-4471": true, "HRB 20931": false, "0800 5550199": false, "TX-118": true]
    }
    private final class NothingBox: MailBackend, @unchecked Sendable {
        func list(all: Bool, _ c: String, _ limit: Int) async throws -> [Mail] { [] }
        func get(all: Bool, _ uid: Int) async throws -> Mail? { nil }
        func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? { nil }
        func saveDraft(_ raw: Data) async throws {}
        func send(_ to: [String], _ raw: Data) async throws {}
    }
    private func work(_ store: Store, _ model: Model, before: Int = 100) -> FolderWork {
        let desk = MailDesk(boxes: { [] }, works: { _ in true }, found: FoundAddresses(), open: { _ in NothingBox() })
        var w = FolderWork(store: store, mail: desk, model: { FolderModel(room: 8_000) { _, _ in "{}" } }, now: { Date(milliseconds: 9_000) }, zone: TimeZone(identifier: "UTC")!, language: "English")
        w.numbersBefore = before == 0 ? .distantPast : Date(milliseconds: before)
        w.generic = { o in let n = o["name"]?.text ?? ""; model.asked.append(n); return n == "Terms" }
        w.personal = { o in let n = o["number"]?.text ?? ""; model.asked.append(n); return model.mine[n] }
        return w
    }
    private func folder(_ store: Store, _ mails: [FolderMail], _ entries: [FolderEntry]) -> Folder {
        let f = Folder(name: "Kestrel Cars", at: Date(milliseconds: 1)); f.state = .kept; f.said = Folder.none
        store.context.insert(f); store.number(f)
        while f.numbered() < 100 {}
        f.mails = mails; f.entries = entries; try? store.context.save()
        return f
    }
    private func mail(_ id: Int, _ read: Int, paper: Bool = false, _ name: String = "") -> FolderMail {
        var m = FolderMail(id: id, box: 1, uid: id, messageId: "<\(id)@cars.example>", sender: "help@cars.example", name: "Cars", subject: name.isEmpty ? "Mail \(id)" : name, at: Date(milliseconds: id), text: "LK-4471 HRB 20931")
        m.place = .inside; m.fits = .yes; m.read = true; m.readAt = Date(milliseconds: read)
        if paper { m.paper = .shared }
        return m
    }
    private func number(_ id: Int, _ mail: Int, _ value: String, fix: FolderEntry.Fix? = nil, confirmed: Bool = false) -> FolderEntry {
        var e = FolderEntry(id: id, kind: .number, label: "other", words: "Number", value: value, quote: value, mail: mail, at: Date(milliseconds: mail)); e.fix = fix; e.confirmed = confirmed
        return e
    }
    private func numbers(_ f: Folder) -> [String] { f.entries.filter { $0.kind == .number }.map(\.value).sorted() }

    @Test func oldNumbersOfNobodysMatterGoOnceAndWhatThePersonSaidStays() async throws {
        let store = try Store.temporary(), model = Model()
        let f = folder(store, [mail(1, 50), mail(2, 60, paper: true, "Terms"), mail(3, 500)],
                       [number(11, 1, "LK-4471"), number(12, 1, "HRB 20931"), number(13, 1, "0800 5550199", confirmed: true), number(14, 1, "HRB 1", fix: .mine), number(15, 2, "TX-118"), number(16, 3, "0800 5550199")])
        try await work(store, model).read(f.id)
        #expect(numbers(f) == ["0800 5550199", "0800 5550199", "HRB 1", "LK-4471"], "the terms paper gives none, the new mail is not asked about")
        #expect(model.asked.sorted() == ["HRB 20931", "LK-4471", "Terms"])
        try await work(store, model).read(f.id)
        #expect(model.asked.count == 3, "nothing is asked twice")
    }

    @Test func withoutAnAnswerItWaitsAndGoesOnWhereItStopped() async throws {
        let store = try Store.temporary(), model = Model(), all = model.mine
        let f = folder(store, [mail(1, 50), mail(2, 60)], [number(11, 1, "HRB 20931"), number(12, 2, "0800 5550199")])
        model.mine = ["0800 5550199": false]
        try await work(store, model).read(f.id)
        #expect(numbers(f) == ["HRB 20931"], "the newest mail goes first")
        model.asked = []; model.mine = all
        try await work(store, model).read(f.id)
        #expect(model.asked == ["HRB 20931"], "only what is left is asked"); #expect(numbers(f).isEmpty)
    }

    @Test func aFolderReadByThisVersionIsLeftAlone() async throws {
        let store = try Store.temporary(), model = Model(), f = folder(store, [mail(1, 500)], [number(11, 1, "HRB 20931")])
        try await work(store, model).read(f.id); try await work(store, model, before: 0).read(f.id)
        #expect(model.asked.isEmpty); #expect(numbers(f) == ["HRB 20931"])
    }

    @Test func aMailThatWasGoneThroughIsNotAskedAgainInAnotherFolder() async throws {
        let store = try Store.temporary(), model = Model(), f = folder(store, [mail(1, 50)], [number(11, 1, "LK-4471")])
        try await work(store, model).read(f.id); model.asked = []
        let r = try #require(work(store, model).moveNew(from: f, mails: [1], name: "Another car"))
        try await work(store, model).read(r.to)
        #expect(model.asked.isEmpty)
    }
}
