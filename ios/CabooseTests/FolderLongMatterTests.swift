import Foundation
import Testing
@testable import Caboose

/// A matter with more mails than one search gives: the folder has all of them, also the oldest. The same cases as `FolderLongMatterTest`.
@MainActor struct FolderLongMatterTests {
    private static let zone = TimeZone(identifier: "Europe/Berlin")!
    private static func at(_ day: Int) -> Date { Moment(Day("2026-11-01")!.plus(days: day), 600).date(zone) }

    /// One mail a day, each with the number of the case, as uid 1 to 31. It keeps to the days asked for and gives the newest, as each real server does.
    nonisolated final class Box: MailBackend, @unchecked Sendable {
        var mails: [Mail]
        /// Stands in for a server that is too slow for a search without a day.
        var refusesOld = false
        var asked: [(criteria: String, most: Int)] = []
        init(_ mails: [Mail]) { self.mails = mails }
        func list(all: Bool, _ c: String, _ limit: Int) async throws -> [Mail] {
            asked.append((c, limit))
            if refusesOld, !c.contains("SINCE") { throw MailFault(.offline, "too slow") }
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

    private func mail(_ uid: Int, _ day: Int, _ text: String) -> Mail {
        Mail(uid: uid, from: "support@kestrel-laptops.example", name: "Kestrel Laptops", to: "owner@example.test", subject: "Your repair", date: Self.at(day), id: "<more\(uid)@mail.example>", unread: false, parsed: Parsed(text: text, links: []))
    }
    /// A folder that an earlier version made: the newest are in, and one of the oldest was put away by the person.
    private func before(_ store: Store, number: String = "KL-4471902") -> Folder {
        let f = Folder(name: "Laptop repair", at: Self.at(30))
        f.state = .kept; f.checked = Self.at(30)
        store.context.insert(f); store.number(f)
        f.mails = box.mails.filter { 12...31 ~= $0.uid || $0.uid == 3 }.map { m in
            var r = FolderWork.row({ var b = Mailbox("owner@example.test", Provider(name: "Other", imap: "i", smtp: "s")); b.id = 1; return b }(), m)
            r.id = f.numbered(); r.fits = .yes; r.number = number; r.place = m.uid == 3 ? .out : .inside; r.byPerson = m.uid == 3; r.read = true; r.readAt = Self.at(30)
            return r
        }
        f.saw(Self.at(30))
        return f
    }

    @Test func aFolderFromBeforeGetsItsOldestMailsOnce() async throws {
        let store = try Store.temporary(), f = before(store)
        #expect(try await work(store, now: Self.at(31)).look(f.id) == [])
        #expect(inside(f) == (1...31).filter { $0 != 3 }, "the person put the third away")
        box.asked = []
        _ = try await work(store, now: Self.at(32)).look(f.id)
        #expect(!box.asked.isEmpty && box.asked.allSatisfy { $0.criteria.contains("SINCE") }, "\(box.asked)")
    }

    /// What is kept of the look back is no trip: the page draws one for each folder that has something of a trip.
    @Test func aLongMatterIsNoTrip() async throws {
        let store = try Store.temporary(), old = before(store)
        _ = try await work(store, now: Self.at(31)).look(old.id)
        #expect(old.tripData == nil)
        let other = try Store.temporary(), new = try #require(try await work(other, now: Self.at(31)).find("Laptop repair", ["laptop", "repair"]))
        #expect(new.tripData == nil)
    }

    /// The search for all mails of any age is the heavy one. When it fails, the folder still gets its new mails, and the server is not asked at each look.
    @Test func newMailsComeAlsoWhenTheOldOnesCannot() async throws {
        let store = try Store.temporary(), f = before(store)
        box.refusesOld = true; box.mails.append(mail(32, 31, "News about case KL-4471902."))
        func olds() -> Int { box.asked.count { !$0.criteria.contains("SINCE") } }
        #expect((try? await work(store, now: Self.at(31)).look(f.id)) == [])
        #expect(inside(f) == Array(12...32) && f.checked == Self.at(31))
        #expect(olds() == 1)
        _ = try? await work(store, now: Self.at(31) + 400).look(f.id)
        #expect(olds() == 1, "once a day")
        for day in 32...40 { _ = try? await work(store, now: Self.at(day)).look(f.id) }
        #expect(olds() == 3, "on three days")
    }
    @Test func theOldMailsComeOnAnotherDay() async throws {
        let store = try Store.temporary(), f = before(store)
        box.refusesOld = true; _ = try? await work(store, now: Self.at(31)).look(f.id); box.refusesOld = false
        _ = try await work(store, now: Self.at(32)).look(f.id)
        #expect(inside(f) == (1...31).filter { $0 != 3 })
    }

    /// Mails of long ago that come only now are no news: no mark at the folder and no notice. A new one is.
    @Test func oldMailsAreNoNews() async throws {
        let store = try Store.temporary(), f = before(store)
        box.mails.append(mail(32, 31, "News about case KL-4471902."))
        _ = try await work(store, now: Self.at(31)).look(f.id)
        f.mails = f.mails.map { m in var m = m; if m.place == .inside, m.readAt == nil { m.read = true; m.readAt = Self.at(31) + 1 }; return m }
        #expect(f.fresh == 1)
        #expect(FolderState(f.mails, [], zone: Self.zone).news(Self.at(30)).mails.map(\.uid) == [32])
    }

    /// A server finds a number also inside a longer one, and a short one stands in nearly every mail of a shop.
    @Test func aLongLookTakesOnlyWhatNamesTheMatter() async throws {
        let store = try Store.temporary(), f = before(store)
        box.mails.append(mail(40, 2, "Our offers of the week, item KL-44719025."))
        _ = try await work(store, now: Self.at(31)).look(f.id)
        #expect(!f.mails.contains { $0.uid == 40 })
        let other = try Store.temporary(), short = before(other, number: "2025")
        box.asked = []
        _ = try await work(other, now: Self.at(31)).look(short.id)
        #expect(!box.asked.isEmpty && box.asked.allSatisfy { $0.criteria.contains("SINCE") }, "\(box.asked)")
    }

    /// The bookings of a journey that was over long ago do not make a trip of the folder, which would then close by itself.
    @Test func anOldJourneyDoesNotCloseTheFolder() async throws {
        let store = try Store.temporary(), f = before(store)
        _ = try await work(store, now: Self.at(31)).look(f.id)
        func flight(_ uid: Int, _ day: String, _ from: String, _ to: String) throws -> FolderEntry {
            var e = FolderEntry(kind: .plan, quote: "", mail: try #require(f.mails.first { $0.uid == uid }).id, at: Self.at(uid - 1))
            e.id = f.numbered(); e.value = day; e.words = "\(from) to \(to)"
            e.plan = Leg(type: Leg.flight, from: TripSpot(name: from), to: TripSpot(name: to)).text
            return e
        }
        f.entries = [try flight(1, "2026-11-02T09:00", "Kornmark", "Selvhaven"), try flight(2, "2026-11-05T09:00", "Selvhaven", "Kornmark")]
        let later = work(store, now: Self.at(60))
        #expect(FolderTrip.of(FolderState(f.mails, f.entries, zone: Self.zone), Self.zone, doubts: false) != nil)
        later.trips([f])
        #expect(f.kindName.isEmpty)
        #expect(later.closeAfterTrips([f]).isEmpty && f.state == .kept)
    }

    /// Above the bound the newest are in, and the page can say so.
    @Test func moreThanTheBoundIsKnown() async throws {
        let store = try Store.temporary(), few = before(store)
        _ = try await work(store, now: Self.at(31)).look(few.id)
        #expect(!few.told.backMore)
        box.mails += (100..<330).map { mail($0, 30, "News about case KL-4471902.") }
        let other = try Store.temporary(), old = before(other), third = try Store.temporary()
        _ = try await work(other, now: Self.at(31)).look(old.id)
        #expect(old.told.backMore)
        let new = try #require(try await work(third, now: Self.at(31)).find("Laptop repair", ["laptop"]))
        #expect(new.told.backMore)
    }
}
