import Foundation
import Testing
@testable import Caboose

/// Putting two folders together, with one Undo for both. The same cases on Android.
@MainActor struct FolderJoinTests {
    let zone = TimeZone(identifier: "Europe/Berlin")!
    let day = Date(timeIntervalSince1970: 1_797_292_800)

    final class NothingBox: MailBackend, @unchecked Sendable {
        func list(all: Bool, _ c: String, _ limit: Int) async throws -> [Mail] { [] }
        func get(all: Bool, _ uid: Int) async throws -> Mail? { nil }
        func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? { nil }
        func saveDraft(_ raw: Data) async throws {}
        func send(_ to: [String], _ raw: Data) async throws {}
    }
    private func work(_ store: Store, same: @escaping (String, String) async -> Bool? = { _, _ in nil }) -> FolderWork {
        var b = Mailbox("mara@example.test", Provider(name: "Other", imap: "i", smtp: "s")); b.id = 1
        let desk = MailDesk(boxes: { [b] }, works: { _ in true }, found: FoundAddresses(), open: { _ in NothingBox() })
        var w = FolderWork(store: store, mail: desk, model: { FolderModel(room: 8_000) { _, _ in "{}" } }, now: { self.day }, zone: zone, language: "English")
        w.same = same
        return w
    }
    private func folder(_ name: String, given: String = "", state: Folder.State = .kept, created: TimeInterval, told: FolderTold = FolderTold()) -> Folder {
        let f = Folder(name: name, at: Date(timeIntervalSince1970: created)); f.state = state; f.said = Folder.none; f.given = given; f.told = told
        return f
    }
    private func mail(_ id: Int, _ messageId: String, _ subject: String, at: Date? = nil) -> FolderMail {
        var m = FolderMail(id: id, box: 1, uid: id, messageId: messageId, sender: "help@shop.example", name: "Shop", subject: subject, at: at ?? day, text: subject)
        m.place = .inside; m.fits = .yes; m.read = true; m.readAt = at ?? day; m.byPerson = true
        return m
    }
    private func add(_ f: Folder, _ store: Store, mails: [FolderMail] = [], entries: [FolderEntry] = []) {
        store.context.insert(f); store.number(f); f.mails = mails; f.entries = entries; try? store.context.save()
    }

    @Test func oneCopyOfASharedMail() async throws {
        let store = try Store.temporary()
        let keep = folder("Washing machine", created: 2000), other = folder("New washing machine", created: 1000)
        let sharedKeep = mail(10, "<shared@shop.example>", "Claim KL-4471"), uniqueKeep = mail(11, "<keep@shop.example>", "Delivery")
        let sharedOther = mail(20, "<shared@shop.example>", "Claim KL-4471 again"), uniqueOther = mail(21, "<other@shop.example>", "Repair visit")
        let eKeep = FolderEntry(id: 30, kind: .number, label: "case", words: "Case number", value: "KL-4471", quote: "Claim KL-4471", mail: 10, at: day)
        let eOther = FolderEntry(id: 40, kind: .number, label: "case", words: "Case number", value: "KL-4471", quote: "Claim KL-4471 again", mail: 20, at: day.addingTimeInterval(1))
        let eVisit = FolderEntry(id: 41, kind: .event, words: "Repair visit booked", quote: "Repair visit", mail: 21, at: day.addingTimeInterval(1))
        add(keep, store, mails: [sharedKeep, uniqueKeep], entries: [eKeep])
        add(other, store, mails: [sharedOther, uniqueOther], entries: [eOther, eVisit])
        let r = try #require(await work(store).join(keep: keep, other: other))
        #expect(r.removedTo)
        let mails = keep.mails.filter { $0.place == .inside && !$0.isPaper }
        #expect(mails.count == 3 && Set(mails.map(\.messageId)) == ["<shared@shop.example>", "<keep@shop.example>", "<other@shop.example>"])
        let unique = try #require(mails.first { $0.messageId == "<other@shop.example>" })
        let visit = try #require(keep.entries.first { $0.words == "Repair visit booked" })
        #expect(visit.mail == unique.id)
        let shared = try #require(mails.first { $0.messageId == "<shared@shop.example>" })
        #expect(keep.entries.filter { $0.kind == .number }.allSatisfy { $0.mail == shared.id })
        #expect(other.state == .removed)
    }

    @Test func twinStepsStayOnce() async throws {
        let store = try Store.temporary()
        let keep = folder("Washing machine", created: 2000), other = folder("New washing machine", created: 1000)
        let m1 = mail(10, "<m1@shop.example>", "Pay the invoice"), m2 = mail(20, "<m2@shop.example>", "Settle the bill")
        let s1 = FolderEntry(id: 50, kind: .step, words: "Pay the invoice", value: "", yours: true, due: "2026-12-20", quote: "Pay the invoice.", mail: 10, at: day)
        let s2 = FolderEntry(id: 60, kind: .step, words: "Settle the bill", value: "", yours: true, due: "2026-12-21", quote: "Settle the bill.", mail: 20, at: day.addingTimeInterval(1))
        add(keep, store, mails: [m1], entries: [s1]); add(other, store, mails: [m2], entries: [s2])
        let same: (String, String) async -> Bool? = { a, b in (a == "Pay the invoice" && b == "Settle the bill") || (a == "Settle the bill" && b == "Pay the invoice") }
        _ = try #require(await work(store, same: same).join(keep: keep, other: other))
        #expect(Set(keep.entries.filter { $0.kind == .step }.map(\.words)) == ["Pay the invoice", "Settle the bill"])
        let ids = Dictionary(uniqueKeysWithValues: keep.mails.map { ($0.messageId, $0.id) })
        #expect(Set(keep.entries.filter { $0.kind == .step }.map(\.mail)) == [ids["<m1@shop.example>"]!, ids["<m2@shop.example>"]!])
        #expect(FolderState(keep.mails, keep.entries, zone: zone).stepCards.count == 1)
    }

    /// What the decision model said when the folders were put together is kept only in the link, so opening the folder must leave it.
    @Test func twinStepsStayOnceWhenTheFolderIsReadAgain() async throws {
        for shared in [false, true] {
            let store = try Store.temporary()
            let keep = folder("Washing machine", created: 2000), other = folder("New washing machine", created: 1000)
            let m1 = mail(10, "<m1@shop.example>", "Pay the invoice"), m2 = mail(20, shared ? "<m1@shop.example>" : "<m2@shop.example>", "Settle the bill")
            let s1 = FolderEntry(id: 50, kind: .step, words: "Pay the invoice", yours: true, quote: "Pay the invoice.", mail: 10, at: day)
            let s2 = FolderEntry(id: 60, kind: .step, words: "Settle the bill", yours: true, quote: "Settle the bill.", mail: 20, at: shared ? day : day.addingTimeInterval(1))
            add(keep, store, mails: [m1], entries: [s1]); add(other, store, mails: [m2], entries: [s2])
            let w = work(store, same: { _, _ in true })
            _ = try #require(await w.join(keep: keep, other: other))
            let stored = keep.entries
            try await w.read(keep.id); try await w.read(keep.id)
            #expect(FolderState(keep.mails, keep.entries, zone: zone).stepCards.count == 1, "one mail in both: \(shared)")
            #expect(keep.entries == stored)
        }
    }

    private func step(_ id: Int, _ mail: Int, _ words: String, _ after: TimeInterval = 0, yours: Bool = true, replaced: Int? = nil) -> FolderEntry {
        FolderEntry(id: id, kind: .step, words: words, yours: yours, quote: "\(words).", mail: mail, at: day.addingTimeInterval(after), replaced: replaced)
    }
    private func page(_ f: Folder) -> FolderState { FolderState(f.mails, f.entries, zone: zone) }

    /// The answer is kept and not only the link, so settling the folder anew after an edit leaves one step.
    @Test func twinStepsStayOnceAfterAnEdit() async throws {
        for shared in [false, true] {
            let store = try Store.temporary()
            let keep = folder("Washing machine", created: 2000), other = folder("New washing machine", created: 1000)
            add(keep, store, mails: [mail(10, "<m1@shop.example>", "Mail")], entries: [step(50, 10, "Pay the invoice")])
            add(other, store, mails: [mail(20, shared ? "<m1@shop.example>" : "<m2@shop.example>", "Mail")], entries: [step(60, 20, "Settle the bill", shared ? 0 : 1)])
            let w = work(store, same: { _, _ in true })
            _ = try #require(await w.join(keep: keep, other: other))
            var open = try #require(page(keep).stepCards.first)
            open.words = "Pay it by card"
            await w.correct(keep, open)
            #expect(page(keep).stepCards.map(\.words) == ["Pay it by card"], "one mail in both: \(shared)")
        }
    }

    /// An earlier version let a step of the others hide both, and kept nowhere that the two are one.
    @Test func twinsThatAStepOfTheOthersHidComeBackAsOne() async throws {
        let store = try Store.temporary(), f = folder("Washing machine", created: 1000)
        var asked = 0
        add(f, store, mails: [mail(10, "<m1@shop.example>", "Mail"), mail(11, "<m2@shop.example>", "Mail", at: day.addingTimeInterval(1)), mail(12, "<m3@shop.example>", "Mail", at: day.addingTimeInterval(2))],
            entries: [step(50, 10, "Send the photos", replaced: 52), step(51, 11, "Mail them the pictures", 1, replaced: 52), step(52, 12, "Send the offer", 2, yours: false)])
        let w = work(store, same: { _, _ in asked += 1; return true })
        try await w.read(f.id)
        #expect(page(f).stepCards.map(\.id) == [51, 52])
        f.settle(zone); try await w.read(f.id)
        #expect(page(f).stepCards.map(\.id) == [51, 52], "it holds after a full settle")
        #expect(asked == 1, "and is asked once")
    }

    @Test func theSentencesGoWhenOnlyTheHeadlineChanges() async throws {
        let store = try Store.temporary(), f = folder("Washing machine", created: 1000)
        var own = mail(12, "<m3@home.example>", "Mail", at: day.addingTimeInterval(2)); own.own = true
        add(f, store, mails: [mail(10, "<m1@shop.example>", "Mail"), mail(11, "<m2@shop.example>", "Mail", at: day.addingTimeInterval(1)), own],
            entries: [step(50, 10, "Send the photos", replaced: 52), step(52, 11, "Look at the machine", 1, yours: false)])
        f.said = "The shop looks at it now."
        #expect(page(f).next?.words == "Look at the machine")
        try await work(store).read(f.id)
        #expect(page(f).stepCards.map(\.id) == [52], "the cards are the same")
        #expect(page(f).next?.words == "You answered. Wait for Shop")
        #expect(f.said != "The shop looks at it now.")
    }

    /// The cases of next-step.json, which the Android app runs too.
    @Test func theHeadlineWaitsForWhatTheOthersSaidLast() throws {
        let doc = try vectors("next-step"), zone = try #require(TimeZone(identifier: doc["zone"]?.text ?? ""))
        func at(_ j: JSON?) -> Date? { j?.text.flatMap { try? Date($0, strategy: .iso8601) } }
        for c in try #require(doc["cases"]?.items) {
            let name = c["name"]?.text ?? ""
            let mails = try (c["mails"]?.items ?? []).map { m in
                let id = try #require(m["id"]?.count)
                var r = mail(id, "<\(id)@hinge.example>", "Mail", at: try #require(at(m["at"])))
                r.name = "Hinge Works"; r.own = m["own"]?.flag == true
                return r
            }
            var steps = try (c["steps"]?.items ?? []).map { e in
                let from = try #require(mails.first { $0.id == e["mail"]?.count })
                return FolderEntry(id: try #require(e["id"]?.count), kind: .step, words: e["words"]?.text ?? "", yours: e["yours"]?.flag == true, due: e["due"]?.text ?? "", quote: "Hinge", mail: from.id, at: from.at)
            }
            if let done = at(c["done"]) {
                var d = FolderEntry(id: 9, kind: .event, label: FolderEntry.done, words: FolderState.did(steps[0].words), quote: "Done", mail: 0, at: done, fix: .mine)
                d.message = UUID(); steps.append(d)
            }
            let n = try #require(FolderState(mails, steps, zone: zone).next)
            #expect([n.words, n.by?.iso ?? "", "\(n.yours)"] == [c["next"]?.text ?? "", c["by"]?.text ?? "", "\(c["yours"]?.flag == true)"], "\(name)")
        }
    }

    @Test func givenNameWins() async throws {
        let cases: [(String, String, TimeInterval, String, String, TimeInterval, String, String?)] = [
            ("Washing machine", "My washer", 1000, "New washing machine", "Other name", 2000, "My washer", nil),
            ("Older name", "", 1000, "Newer name", "The person's name", 2000, "The person's name", nil),
            ("Older name", "", 1000, "Newer name", "", 2000, "Older name", nil),
            ("Kept name", "", 2000, "Older name", "", 1000, "Older name", nil),
            ("Kept name", "", 2000, "Older name", "", 1000, "Chosen name", "Chosen name"),
        ]
        for (i, c) in cases.enumerated() {
            let store = try Store.temporary()
            let keep = folder(c.0, given: c.1, created: c.2), other = folder(c.3, given: c.4, created: c.5)
            add(keep, store); add(other, store)
            _ = try #require(await work(store).join(keep: keep, other: other, name: c.7))
            #expect(keep.shown == c.6, "case \(i)")
        }
    }

    @Test func remindersOffOnlyIfBothOff() async throws {
        for (a, b, want) in [(true, false, false), (false, true, false), (true, true, true), (false, false, false)] {
            let store = try Store.temporary()
            var t1 = FolderTold(); t1.off = a; var t2 = FolderTold(); t2.off = b
            let keep = folder("One", created: 2000, told: t1), other = folder("Two", created: 1000, told: t2)
            add(keep, store); add(other, store)
            _ = try #require(await work(store).join(keep: keep, other: other))
            #expect(keep.told.off == want, "\(a) and \(b)")
        }
    }

    @Test func aJoinLeavesOutAnswersOfDroppedEntries() async throws {
        let store = try Store.temporary()
        let keep = folder("Fitting", created: 2000), other = folder("Handover", created: 1000)
        keep.next = 5
        var answer = FolderTold(); answer.movedSame = ["3:5": true]; other.told = answer
        let fitting = FolderEntry(id: 3, kind: .appointment, words: "Fitting", value: "2027-01-12", quote: "The fitting is on 12 January.", mail: 0, at: day)
        let handover = FolderEntry(id: 4, kind: .appointment, words: "Handover", value: "2027-01-20", quote: "The handover is on 20 January.", mail: 0, at: day.addingTimeInterval(1_000))
        add(keep, store, entries: [fitting]); add(other, store, entries: [handover])
        _ = try #require(await work(store).join(keep: keep, other: other))
        let values = keep.entries.filter { $0.kind == .appointment && $0.current }.map(\.value).sorted()
        #expect(values == ["2027-01-12", "2027-01-20"])
        #expect(keep.told.movedSame.isEmpty, "an answer whose entry is not mapped is left out")
    }

    /// Each folder counts its rows by itself, so two papers with one number are two papers.
    @Test func everyPaperOfBothStays() async throws {
        let store = try Store.temporary()
        let keep = folder("Washing machine", created: 2000), other = folder("New washing machine", created: 1000)
        func paper(_ part: Int, _ name: String) -> FolderMail { var p = mail(2, "", name); p.paper = .mail;p.part = part; p.file = PaperFile(name: name, kind: PaperFile.pdf, size: 4); return p }
        add(keep, store, mails: [mail(1, "<m1@shop.example>", "Mail"), paper(1, "quote.pdf")]); add(other, store, mails: [mail(1, "<m2@shop.example>", "Mail"), paper(1, "invoice.pdf")])
        keep.next = 3
        _ = try #require(await work(store).join(keep: keep, other: other))
        #expect(keep.mails.filter(\.isPaper).compactMap(\.file?.name).sorted() == ["invoice.pdf", "quote.pdf"])
    }

    @Test func undoBringsBothBack() async throws {
        let store = try Store.temporary()
        var t1 = FolderTold(); t1.off = true; t1.moved = ["turn:50:2026-12-20": "2026-12-21"]
        var t2 = FolderTold(); t2.apart = ["1:2"]
        let keep = folder("Washing machine", created: 2000, told: t1), other = folder("New washing machine", given: "New washer", created: 1000, told: t2)
        let m1 = mail(10, "<m1@shop.example>", "Claim KL-4471"), m2 = mail(20, "<m2@shop.example>", "Repair visit")
        let e1 = FolderEntry(id: 50, kind: .step, words: "Pay the invoice", quote: "Pay it", mail: 0, at: day)
        let e2 = FolderEntry(id: 60, kind: .event, words: "Visit booked", quote: "Visit", mail: 20, at: day)
        add(keep, store, mails: [m1], entries: [e1]); add(other, store, mails: [m2], entries: [e2])
        let beforeKeep = keep.mails, beforeKeepE = keep.entries, beforeOther = other.mails, beforeOtherE = other.entries
        let w = work(store)
        let r = try #require(await w.join(keep: keep, other: other))
        w.undoMove(r)
        #expect(keep.state == .kept && other.state == .kept)
        #expect(keep.mails == beforeKeep && keep.entries == beforeKeepE)
        #expect(other.mails == beforeOther && other.entries == beforeOtherE)
        #expect(keep.told == t1 && other.told == t2)
    }
}
