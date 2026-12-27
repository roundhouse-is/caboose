import Foundation
import Testing
@testable import Caboose

/// A matter with more mails than one search gives: the folder has all of them, also the oldest. The same cases as `FolderLongMatterTest`.
@MainActor struct FolderLongMatterTests {
    private static let zone = TimeZone(identifier: "Europe/Berlin")!
    private static func at(_ day: Int) -> Date { Moment(Day("2026-11-01")!.plus(days: day), 600).date(zone) }

    /// One mail a day, each with the number of the case, as uid 1 to 31. It keeps to the days asked for and gives the newest, as each real server does.
    nonisolated final class Box: MailBackend, @unchecked Sendable {
        let mails: [Mail]
        var asked: [(criteria: String, most: Int)] = []
        init(_ mails: [Mail]) { self.mails = mails }
        func list(all: Bool, _ c: String, _ limit: Int) async throws -> [Mail] {
            asked.append((c, limit))
            let f = DateFormatter()
            f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = TimeZone(identifier: "Europe/Berlin"); f.dateFormat = "dd-MMM-yyyy"
            let since = c.components(separatedBy: "SINCE ").dropFirst().first.flatMap { f.date(from: String($0.prefix(11))) }
            return Array(mails.filter { m in since.map { (m.date ?? .distantPast) >= $0 } ?? true }.sorted { $0.uid > $1.uid }.prefix(limit))
        }
        func get(all: Bool, _ uid: Int) async throws -> Mail? { mails.first { $0.uid == uid } }
        func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? { nil }
        func saveDraft(_ raw: Data) async throws {}
        func send(_ to: [String], _ raw: Data) async throws { Issue.record("nothing is sent") }
    }

    private let box = Box((0..<31).map { n in
        Mail(uid: n + 1, from: "support@kestrel-laptops.example", name: "Kestrel Laptops", to: "owner@example.test", subject: "Your repair, part \(n + 1)", date: at(n), id: "<long\(n)@mail.example>", unread: false,
             parsed: Parsed(text: "News about case KL-4471902.", links: []))
    })
    private func work(_ store: Store, now: Date) -> FolderWork {
        var b = Mailbox("owner@example.test", Provider(name: "Other", imap: "i", smtp: "s"))
        b.id = 1
        let says = "{\"mails\":[" + (1...30).map { "{\"mail\":\"\($0)\",\"fits\":\"yes\",\"number\":\"KL-4471902\"}" }.joined(separator: ",") + "]}", box = box
        return FolderWork(store: store, mail: MailDesk(boxes: { [b] }, works: { _ in true }, found: FoundAddresses(), open: { _ in box }), model: { FolderModel(room: 50_000) { _, _ in says } }, now: { now }, zone: Self.zone, language: "English")
    }
    private func inside(_ f: Folder) -> [Int] { f.mails.filter { $0.place == .inside }.map(\.uid).sorted() }

    @Test func theFirstSearchGoesBackToTheOldestMail() async throws {
        let store = try Store.temporary(), f = try #require(try await work(store, now: Self.at(31)).find("Laptop repair", ["laptop", "repair"]))
        #expect(inside(f) == Array(1...31))
        #expect(box.asked.count <= 8 && box.asked.allSatisfy { $0.most <= 200 }, "\(box.asked)")
    }

    /// As one that was made before: the newest are in, and one of the oldest was put away by the person.
    @Test func aFolderFromBeforeGetsItsOldestMailsOnce() async throws {
        let store = try Store.temporary(), f = Folder(name: "Laptop repair", at: Self.at(30))
        f.state = .kept; f.checked = Self.at(30)
        store.context.insert(f); store.number(f)
        f.mails = box.mails.filter { $0.uid >= 12 || $0.uid == 3 }.map { m in
            var r = FolderWork.row({ var b = Mailbox("owner@example.test", Provider(name: "Other", imap: "i", smtp: "s")); b.id = 1; return b }(), m)
            r.id = f.numbered(); r.fits = .yes; r.number = "KL-4471902"; r.place = m.uid == 3 ? .out : .inside; r.byPerson = m.uid == 3
            return r
        }
        #expect(try await work(store, now: Self.at(31)).look(f.id) == [])
        #expect(inside(f) == (1...31).filter { $0 != 3 }, "the person put the third away")
        #expect(f.trip.whole)
        box.asked = []
        _ = try await work(store, now: Self.at(32)).look(f.id)
        #expect(!box.asked.isEmpty && box.asked.allSatisfy { $0.criteria.contains("SINCE") }, "\(box.asked)")
    }
}
