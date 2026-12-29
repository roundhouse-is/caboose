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
    private func work(_ store: Store, same: @escaping (String, String) async -> Bool? = { _, _ in nil }, answered: @escaping (FolderEntry, FolderMail) async -> Bool? = { _, _ in nil }, now: Date? = nil, ask: @escaping (String, String) -> String = { _, _ in #"{"entries":[]}"# }) -> FolderWork {
        var b = Mailbox("mara@example.test", Provider(name: "Other", imap: "i", smtp: "s")); b.id = 1
        let desk = MailDesk(boxes: { [b] }, works: { _ in true }, found: FoundAddresses(), open: { _ in NothingBox() })
        var w = FolderWork(store: store, mail: desk, model: { FolderModel(room: 8_000, ask: ask) }, now: { now ?? self.day }, zone: zone, language: "English")
        w.same = same
        w.answered = answered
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
            entries: [
                step(50, 10, "Send the photos", replaced: 52),
                step(52, 11, "Look at the machine", 1, yours: false),
                FolderEntry(id: 53, kind: .event, label: FolderEntry.done, words: FolderState.did("Send the photos"), quote: FolderEntry.answered, mail: 12, at: day.addingTimeInterval(2)),
            ])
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
            let rawMails = c["mails"]?.items ?? []
            let mails = try rawMails.map { m in
                let id = try #require(m["id"]?.count)
                let mid = m["messageId"]?.text ?? "<\(id)@hinge.example>"
                var r = mail(id, mid, m["text"]?.text ?? "Mail", at: try #require(at(m["at"])))
                r.name = "Hinge Works"; r.own = m["own"]?.flag == true
                if let refs = m["refs"]?.text, !refs.isEmpty { r.refs = refs.split(separator: " ").map(String.init) }
                return r
            }
            var steps = try (c["steps"]?.items ?? []).map { e in
                let from = try #require(mails.first { $0.id == e["mail"]?.count })
                return FolderEntry(id: try #require(e["id"]?.count), kind: .step, label: e["label"]?.text ?? "", words: e["words"]?.text ?? "", yours: e["yours"]?.flag == true, due: e["due"]?.text ?? "", quote: "Hinge", mail: from.id, at: from.at)
            }
            var nextId = 9
            for m in rawMails {
                if let sid = m["answered"]?.count, let target = steps.first(where: { $0.id == sid }), let from = mails.first(where: { $0.id == m["id"]?.count }) {
                    steps.append(FolderEntry(id: nextId, kind: .event, label: FolderEntry.done, words: FolderState.did(target.words), quote: "Answered", mail: from.id, at: from.at))
                    nextId += 1
                }
            }
            if let done = at(c["done"]) {
                var d = FolderEntry(id: nextId, kind: .event, label: FolderEntry.done, words: FolderState.did(steps[0].words), quote: "Done", mail: 0, at: done, fix: .mine)
                d.message = UUID(); steps.append(d)
            }
            let s = FolderState(mails, steps, zone: zone), n = try #require(s.next)
            #expect([n.words, n.by?.iso ?? "", "\(n.yours)"] == [c["next"]?.text ?? "", c["by"]?.text ?? "", "\(c["yours"]?.flag == true)"], "\(name)")
            if let open = c["open"]?.items?.compactMap(\.text) {
                #expect(s.openSteps.map(\.words) == open, "\(name)")
            }
        }
    }

    @Test func aPoliteReplyAfterAnEditedStepStillAsks() {
        let m1 = mail(1, "<m1@shop.example>", "Send photos", at: day)
        var polite = mail(2, "<m2@home.example>", "Thanks, I will look into it.", at: day.addingTimeInterval(86_400))
        polite.own = true; polite.refs = ["<m1@shop.example>"]
        let m3 = mail(3, "<m3@shop.example>", "Send photos tomorrow", at: day.addingTimeInterval(2 * 86_400))
        let edited = FolderEntry(id: 1, kind: .step, words: "Send photos on Friday", yours: true, quote: "Send photos.", mail: 1, at: m1.at, fix: .mine, fixed: m1.at.addingTimeInterval(1), was: "Send photos")
        let later = FolderEntry(id: 2, kind: .step, words: "Send photos tomorrow", yours: true, quote: "Send photos tomorrow.", mail: 3, at: m3.at)
        let settled = FolderState.settle([edited, later], [m1, polite, m3], zone: zone)
        #expect(FolderState([m1, polite, m3], settled, zone: zone).asks.map(\.words) == ["Send photos tomorrow"])
    }

    @Test func theLatestCompletedStepSetsTheWait() throws {
        let m1 = mail(1, "<m1@shop.example>", "Send laptop", at: day)
        let m2 = mail(2, "<m2@shop.example>", "Repair hinge?", at: day.addingTimeInterval(5 * 86_400))
        var ans = mail(3, "<m3@home.example>", "Yes, repair it.", at: day.addingTimeInterval(7 * 86_400))
        ans.own = true; ans.refs = ["<m2@shop.example>"]
        var s1 = step(1, 1, "Hand the laptop over"); s1.due = "2026-12-18"
        var s2 = step(2, 2, "Say yes or no to the hinge", 5 * 86_400); s2.due = "2027-01-05"
        var done1 = FolderEntry(id: 3, kind: .event, label: FolderEntry.done, words: FolderState.did(s1.words), quote: "Done", mail: 0, at: day.addingTimeInterval(2 * 86_400), fix: .mine)
        done1.message = UUID()
        let done2 = FolderEntry(id: 4, kind: .event, label: FolderEntry.done, words: FolderState.did(s2.words), quote: FolderEntry.answered, mail: 3, at: ans.at)
        let next = try #require(FolderState([m1, m2, ans], [s1, s2, done1, done2], zone: zone).next)
        #expect(!next.yours && next.words == "You answered. Wait for Shop" && next.since.iso == "2026-12-22")
    }

    @Test func aReplyMailEndsTheStepOnlyWhenItActuallyAnswersIt() async throws {
        func run(_ replyText: String, _ decide: Bool?, mailAt: Date = day.addingTimeInterval(86_400)) async throws -> (Store, Folder, FolderWork, FolderState) {
            let store = try Store.temporary(), f = folder("Laptop repair", created: 1000)
            let m1 = mail(10, "<m1@shop.example>", "Send photos")
            var reply = mail(11, "<m2@home.example>", replyText, at: mailAt)
            reply.own = true; reply.refs = ["<m1@shop.example>"]; reply.read = false; reply.readAt = nil
            var open = step(50, 10, "Send photos of the hinge"); open.due = "2026-12-15"
            add(f, store, mails: [m1, reply], entries: [open])
            f.next = 100
            let w = work(store, answered: { _, _ in decide }, now: mailAt)
            try await w.read(f.id)
            return (store, f, w, FolderState(f.mails, f.entries, zone: zone))
        }
        // Polite reply rejected by decision model: step stays open, no DONE entry.
        let (stFalse, fFalse, _, sFalse) = try await run("Thanks, I will look into it.", false)
        #expect(sFalse.openSteps.map(\.words) == ["Send photos of the hinge"] && sFalse.next?.yours == true)
        #expect(!fFalse.entries.contains { $0.label == FolderEntry.done })
        // Polite reply with no decision model answer (offline/missing): fails open.
        let (stNull, fNull, _, sNull) = try await run("Thanks, I will look into it.", nil)
        #expect(sNull.openSteps.map(\.words) == ["Send photos of the hinge"] && sNull.next?.yours == true)
        #expect(!fNull.entries.contains { $0.label == FolderEntry.done })
        // Real answering reply confirmed by decision model: step ends with ANSWERED DONE entry.
        let (stTrue, fTrue, _, sTrue) = try await run("Here are the photos of the hinge.", true)
        #expect(sTrue.openSteps.isEmpty && sTrue.next?.words == "You answered. Wait for Shop" && sTrue.next?.yours == false)
        #expect(fTrue.entries.contains { $0.label == FolderEntry.done && $0.quote == FolderEntry.answered && $0.mail == 11 })
        // Late step kept open after a newer mail can still be ended by Done or Take out.
        let (stDone, fDone, wDone, sDone) = try await run("Thanks, I will look into it.", false, mailAt: day.addingTimeInterval(5 * 86_400))
        #expect(sDone.openSteps.map(\.words) == ["Send photos of the hinge"])
        #expect(wDone.done(fDone, step: 50) != nil)
        #expect(FolderState(fDone.mails, fDone.entries, zone: zone).openSteps.isEmpty)
        let (stOut, fOut, wOut, _) = try await run("Thanks, I will look into it.", false, mailAt: day.addingTimeInterval(5 * 86_400))
        #expect(!(await wOut.takeOut(fOut, 50)).isEmpty)
        #expect(FolderState(fOut.mails, fOut.entries, zone: zone).openSteps.isEmpty)
        withExtendedLifetime((stFalse, stNull, stTrue, stDone, stOut)) {}
    }

    @Test func aReplyReadBeforeOrSeparatelyFromItsStepStillClosesIt() async throws {
        let stepJSON = #"{"entries":[{"mail":"1","kind":"todo","who":"owner","label":"send","words":"Send photos of the hinge","quote":"Please send photos of the hinge."}]}"#
        let ask: (String, String) -> String = { _, user in !user.contains("My hinge broke.") && user.contains("Please send photos of the hinge.") ? stepJSON : #"{"entries":[]}"# }
        // Multi-batch in one read: owner started the thread so the own batch runs before the shop batch.
        let s1 = try Store.temporary(), f1 = folder("Laptop repair", created: 1000)
        var m0 = mail(10, "<m0@home.example>", "My hinge broke.", at: day.addingTimeInterval(-1))
        m0.sender = "me@home.example"; m0.name = "Me"; m0.own = true; m0.read = false; m0.readAt = nil
        var m1 = mail(11, "<m1@shop.example>", "Please send photos of the hinge.", at: day)
        m1.refs = ["<m0@home.example>"]; m1.read = false; m1.readAt = nil
        var m2 = mail(12, "<m2@home.example>", "Here are the photos of the hinge.", at: day.addingTimeInterval(86_400))
        m2.sender = "me@home.example"; m2.name = "Me"; m2.own = true; m2.refs = ["<m0@home.example>", "<m1@shop.example>"]; m2.read = false; m2.readAt = nil
        add(f1, s1, mails: [m0, m1, m2])
        f1.next = 100
        var asked1: [Int] = []
        try await work(s1, answered: { _, m in asked1.append(m.id); return m.id == 12 }, now: day.addingTimeInterval(86_400), ask: ask).read(f1.id)
        #expect(!asked1.contains(10), "thread starter before step is not asked")
        #expect(asked1 == [12])
        let p1 = page(f1)
        #expect(p1.openSteps.isEmpty && p1.next?.words == "You answered. Wait for Shop" && p1.next?.yours == false)
        #expect(f1.entries.filter { $0.label == FolderEntry.done && $0.quote == FolderEntry.answered && $0.mail == 12 }.count == 1)
        // Incoming mail accepted or retried after the own reply was already read.
        let s2 = try Store.temporary(), f2 = folder("Laptop repair", created: 1000)
        var late = mail(11, "<m1@shop.example>", "Please send photos of the hinge.", at: day)
        late.read = false; late.readAt = nil
        var already = mail(12, "<m2@home.example>", "Here are the photos of the hinge.", at: day.addingTimeInterval(86_400))
        already.sender = "me@home.example"; already.name = "Me"; already.own = true; already.refs = ["<m1@shop.example>"]
        add(f2, s2, mails: [late, already])
        f2.next = 100
        try await work(s2, answered: { _, m in m.id == 12 }, now: day.addingTimeInterval(86_400), ask: ask).read(f2.id)
        let p2 = page(f2)
        #expect(p2.openSteps.isEmpty && p2.next?.words == "You answered. Wait for Shop")
        #expect(f2.entries.filter { $0.label == FolderEntry.done && $0.quote == FolderEntry.answered && $0.mail == 12 }.count == 1)
        withExtendedLifetime((s1, s2)) {}
    }

    @Test func twoOwnRepliesCloseAStepOnceWithoutExtraModelCalls() async throws {
        // Two answering own mails in the same batch: only the earliest runs and only one DONE event is written.
        let s1 = try Store.temporary(), f1 = folder("Laptop repair", created: 1000)
        var r1 = mail(11, "<r1@home.example>", "Here are the photos.", at: day.addingTimeInterval(1))
        r1.own = true; r1.refs = ["<m1@shop.example>"]; r1.read = false; r1.readAt = nil
        var r2 = mail(12, "<r2@home.example>", "Just confirming I sent the photos.", at: day.addingTimeInterval(2))
        r2.own = true; r2.refs = ["<m1@shop.example>"]; r2.read = false; r2.readAt = nil
        add(f1, s1, mails: [mail(10, "<m1@shop.example>", "Send photos"), r1, r2], entries: [step(50, 10, "Send photos of the hinge")])
        f1.next = 100
        var calls1 = 0
        try await work(s1, answered: { _, _ in calls1 += 1; return true }, now: day.addingTimeInterval(2)).read(f1.id)
        #expect(calls1 == 1)
        #expect(f1.entries.filter { $0.label == FolderEntry.done && $0.quote == FolderEntry.answered }.map(\.mail) == [11])
        #expect(page(f1).openSteps.isEmpty)
        // Polite reply first, real answer second: polite one is rejected and cached, second closes the step.
        let s2 = try Store.temporary(), f2 = folder("Laptop repair", created: 1000)
        var p1 = mail(11, "<r1@home.example>", "Thanks, I will look into it.", at: day.addingTimeInterval(1))
        p1.own = true; p1.refs = ["<m1@shop.example>"]; p1.read = false; p1.readAt = nil
        var a2 = mail(12, "<r2@home.example>", "Here are the photos.", at: day.addingTimeInterval(2))
        a2.own = true; a2.refs = ["<m1@shop.example>"]; a2.read = false; a2.readAt = nil
        add(f2, s2, mails: [mail(10, "<m1@shop.example>", "Send photos"), p1, a2], entries: [step(50, 10, "Send photos of the hinge")])
        f2.next = 100
        var calls2 = 0
        try await work(s2, answered: { _, m in calls2 += 1; return m.id == 12 }, now: day.addingTimeInterval(2)).read(f2.id)
        #expect(calls2 == 2)
        #expect(f2.entries.filter { $0.label == FolderEntry.done && $0.quote == FolderEntry.answered }.map(\.mail) == [12])
        withExtendedLifetime((s1, s2)) {}
    }

    @Test func existingReadOwnRepliesAreCheckedOnceOnRead() async throws {
        // Offline decision model retries later; false is cached so a second read skips it.
        let s1 = try Store.temporary(), f1 = folder("Laptop repair", created: 1000)
        var r1 = mail(11, "<r1@home.example>", "Thanks, I will look into it.", at: day.addingTimeInterval(1))
        r1.own = true; r1.refs = ["<m1@shop.example>"]
        add(f1, s1, mails: [mail(10, "<m1@shop.example>", "Send photos"), r1], entries: [step(50, 10, "Send photos of the hinge")])
        f1.next = 100
        var decide: Bool? = nil, calls = 0
        let w1 = work(s1, answered: { _, _ in calls += 1; return decide }, now: day.addingTimeInterval(2))
        try await w1.read(f1.id)
        #expect(calls == 1 && page(f1).openSteps.map(\.words) == ["Send photos of the hinge"])
        decide = false
        try await w1.read(f1.id)
        #expect(calls == 2)
        try await w1.read(f1.id)
        #expect(calls == 2, "rejected pair is not asked again")
        // Already-read real reply from before upgrade closes the step with no unread mails.
        let s2 = try Store.temporary(), f2 = folder("Laptop repair", created: 1000)
        f2.said = "Old sentence."
        var a1 = mail(11, "<r1@home.example>", "Here are the photos.", at: day.addingTimeInterval(1))
        a1.own = true; a1.refs = ["<m1@shop.example>"]
        add(f2, s2, mails: [mail(10, "<m1@shop.example>", "Send photos"), a1], entries: [step(50, 10, "Send photos of the hinge")])
        f2.next = 100
        try await work(s2, answered: { _, _ in true }, now: day.addingTimeInterval(2)).read(f2.id)
        #expect(page(f2).openSteps.isEmpty && page(f2).next?.words == "You answered. Wait for Shop" && f2.said != "Old sentence.")
        withExtendedLifetime((s1, s2)) {}
    }

    @Test func takingOutAnAnsweredEventDoesNotRecloseItOnRead() async throws {
        // False-positive answeredAgain event: Take out reopens the step, read skips (e, m), Undo restores it.
        let s1 = try Store.temporary(), f1 = folder("Laptop repair", created: 1000)
        var r1 = mail(11, "<r1@home.example>", "Thanks, I will look into it.", at: day.addingTimeInterval(1))
        r1.own = true; r1.refs = ["<m1@shop.example>"]
        add(f1, s1, mails: [mail(10, "<m1@shop.example>", "Send photos"), r1], entries: [step(50, 10, "Send photos of the hinge")])
        f1.next = 100
        var calls1 = 0
        let w1 = work(s1, answered: { _, _ in calls1 += 1; return true }, now: day.addingTimeInterval(2))
        try await w1.read(f1.id)
        #expect(calls1 == 1)
        let done1 = try #require(f1.entries.first { $0.label == FolderEntry.done && $0.quote == FolderEntry.answered })
        let old1 = await w1.takeOut(f1, done1.id)
        #expect(page(f1).openSteps.map(\.words) == ["Send photos of the hinge"])
        calls1 = 0
        try await w1.read(f1.id)
        #expect(calls1 == 0, "taken-out pair is not asked again")
        #expect(page(f1).openSteps.map(\.words) == ["Send photos of the hinge"])
        #expect(!f1.entries.contains { !$0.gone && $0.label == FolderEntry.done && $0.quote == FolderEntry.answered })
        #expect(f1.told.answeredRead.isEmpty)
        await w1.undo(f1, entries: old1)
        #expect(page(f1).openSteps.isEmpty)
        #expect(f1.entries.filter { !$0.gone && $0.label == FolderEntry.done && $0.quote == FolderEntry.answered && $0.id == done1.id }.count == 1)
        try await w1.read(f1.id)
        #expect(calls1 == 0)
        #expect(f1.entries.filter { !$0.gone && $0.label == FolderEntry.done && $0.quote == FolderEntry.answered }.count == 1)
        // replySent event: Take out reopens the step, read skips the sent mail, Undo restores it.
        let s2 = try Store.temporary(), f2 = folder("Laptop repair", created: 1000)
        add(f2, s2, mails: [mail(10, "<m1@shop.example>", "Send photos")], entries: [step(50, 10, "Send photos of the hinge")])
        f2.next = 100
        var calls2 = 0
        let w2 = work(s2, answered: { _, _ in calls2 += 1; return true }, now: day.addingTimeInterval(2))
        w2.replySent(f2, FolderReplyDraft(step: 50, choice: "", mail: 10, to: "help@shop.example", subject: "Re: Send photos", body: "Here are the photos."), "<r1@home.example>")
        if let idx = f2.mails.firstIndex(where: { $0.own }) { f2.mails[idx].read = true; f2.mails[idx].readAt = f2.mails[idx].at }
        let done2 = try #require(f2.entries.first { $0.label == FolderEntry.done && $0.quote == FolderEntry.answered })
        let old2 = await w2.takeOut(f2, done2.id)
        #expect(page(f2).openSteps.map(\.words) == ["Send photos of the hinge"])
        try await w2.read(f2.id)
        #expect(calls2 == 0, "taken-out replySent pair is not asked again")
        #expect(page(f2).openSteps.map(\.words) == ["Send photos of the hinge"])
        #expect(!f2.entries.contains { !$0.gone && $0.label == FolderEntry.done && $0.quote == FolderEntry.answered })
        #expect(f2.told.answeredRead.isEmpty)
        await w2.undo(f2, entries: old2)
        #expect(page(f2).openSteps.isEmpty)
        #expect(f2.entries.filter { !$0.gone && $0.label == FolderEntry.done && $0.quote == FolderEntry.answered && $0.id == done2.id }.count == 1)
        withExtendedLifetime((s1, s2)) {}
    }

    @Test func closingFolderWhileCheckingAnswersStopsRemainingCalls() async throws {
        // answered returns false after folder is removed: stops without calling again or writing answeredRead.
        let s1 = try Store.temporary(), f1 = folder("Laptop repair", created: 1000)
        var r1 = mail(11, "<r1@home.example>", "First reply.", at: day.addingTimeInterval(1))
        r1.own = true; r1.refs = ["<m1@shop.example>"]
        var r2 = mail(12, "<r2@home.example>", "Second reply.", at: day.addingTimeInterval(2))
        r2.own = true; r2.refs = ["<m1@shop.example>"]
        add(f1, s1, mails: [mail(10, "<m1@shop.example>", "Send photos"), r1, r2], entries: [step(50, 10, "Send photos of the hinge")])
        f1.next = 100
        var calls1 = 0
        try await work(s1, answered: { _, _ in calls1 += 1; f1.state = .removed; return false }, now: day.addingTimeInterval(3)).read(f1.id)
        #expect(calls1 == 1)
        #expect(f1.told.answeredRead.isEmpty)
        // answered returns true after folder is removed: stops without checking remaining steps or inserting DONE.
        let s2 = try Store.temporary(), f2 = folder("Laptop repair", created: 1000)
        var r3 = mail(12, "<r1@home.example>", "Here is both.", at: day.addingTimeInterval(1))
        r3.own = true; r3.refs = ["<m1@shop.example>", "<m2@shop.example>"]
        add(f2, s2, mails: [mail(10, "<m1@shop.example>", "Send photos"), mail(11, "<m2@shop.example>", "Send serial"), r3],
            entries: [step(50, 10, "Send photos of the hinge"), step(51, 11, "Send the serial number")])
        f2.next = 100
        var calls2 = 0
        try await work(s2, answered: { _, _ in calls2 += 1; f2.state = .removed; return true }, now: day.addingTimeInterval(2)).read(f2.id)
        #expect(calls2 == 1)
        #expect(!f2.entries.contains { $0.label == FolderEntry.done })
        withExtendedLifetime((s1, s2)) {}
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
