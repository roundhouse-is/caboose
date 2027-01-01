import Foundation
import Testing
@testable import Caboose

/// Moving a mail, a conversation, a paper or a said entry to another folder, and its Undo. The same cases on Android.
@MainActor struct FolderMoveTests {
    final class NothingBox: MailBackend, @unchecked Sendable {
        func list(all: Bool, _ c: String, _ limit: Int) async throws -> [Mail] { [] }
        func get(all: Bool, _ uid: Int) async throws -> Mail? { nil }
        func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? { nil }
        func saveDraft(_ raw: Data) async throws {}
        func send(_ to: [String], _ raw: Data) async throws {}
    }
    let zone = TimeZone(identifier: "Europe/Berlin")!
    let day = Date(timeIntervalSince1970: 1_797_292_800) // 14 December 2026, 09:00 Berlin

    private func folder(_ name: String, told: FolderTold = FolderTold()) -> Folder {
        let f = Folder(name: name, at: Date(timeIntervalSince1970: 1_000))
        f.state = .kept; f.said = Folder.none
        if told != FolderTold() { f.told = told }
        return f
    }
    private func mail(_ id: Int, from: String = "service@garage-nordlicht.example", subject: String = "Service due for CA-8841",
                      messageId: String = "<garage@nordlicht.example>", refs: [String] = [], at: Date? = nil) -> FolderMail {
        var m = FolderMail(id: id, box: 1, uid: id, messageId: messageId, refs: refs, sender: from, name: "Garage Nordlicht",
                           subject: subject, at: at ?? day, text: "Your car CA-8841 is due for service.")
        m.place = .inside; m.fits = .yes; m.read = true; m.readAt = at ?? day; m.filed = at ?? day
        return m
    }
    private func work(_ store: Store) -> FolderWork {
        var b = Mailbox("mara@example.test", Provider(name: "Other", imap: "i", smtp: "s")); b.id = 1
        let desk = MailDesk(boxes: { [b] }, works: { _ in true }, found: FoundAddresses(), open: { _ in NothingBox() })
        return FolderWork(store: store, mail: desk, model: { FolderModel(room: 8_000) { _, _ in "{}" } }, now: { self.day }, zone: zone, language: "English")
    }
    private func add(_ f: Folder, _ store: Store, mails: [FolderMail] = [], entries: [FolderEntry] = []) {
        store.context.insert(f); store.number(f)
        f.mails = mails; f.entries = entries
        try? store.context.save()
    }

    @Test func movedMailTakesItsEntriesAndPapers() async throws {
        let store = try Store.temporary()
        let from = folder("Trip to Lyon"), to = folder("Car service")
        let m = mail(10)
        var paper = FolderMail(id: 11, box: 1, uid: 11, messageId: "<invoice@nordlicht.example>", sender: m.sender, name: m.name,
                               subject: "Invoice 4471.pdf", at: day, text: "Invoice 4471")
        paper.place = .inside; paper.fits = .yes; paper.read = true; paper.readAt = day; paper.paper = .mail; paper.part = 10
        paper.file = PaperFile(name: "invoice.pdf", kind: PaperFile.pdf, size: 10)
        var corrected = FolderEntry(id: 20, kind: .money, label: "paid", words: "Garage Nordlicht", value: "120.00 EUR", quote: "Total paid: 120.00 EUR.", mail: 10, at: day, fix: .mine, fixed: Date(timeIntervalSince1970: 50), was: "100.00 EUR")
        corrected.plan = FolderExpenses.encodeInfo(ExpenseInfo(day: "2026-12-14", merchant: "Garage Nordlicht"))
        let fromPaper = FolderEntry(id: 21, kind: .number, label: "invoice", words: "Invoice number", value: "4471", quote: "Invoice 4471", mail: 11, at: day)
        let said = FolderEntry(id: 22, kind: .event, words: "Called the garage", quote: "I called them", mail: 0, message: UUID(), at: day, fix: .mine, fixed: day)
        add(from, store, mails: [m, paper], entries: [corrected, fromPaper, said])
        add(to, store)

        let r = try #require(work(store).move(from: from, mails: [10], entries: [], to: to))
        #expect(r.toName == "Car service")
        let oldMail = try #require(from.mails.first { $0.id == 10 })
        #expect(oldMail.place == .out && oldMail.byPerson)
        let newMail = try #require(to.mails.first { !$0.isPaper && $0.messageId == "<garage@nordlicht.example>" })
        #expect(newMail.id != 10 && newMail.place == .inside && newMail.byPerson && newMail.readAt == day)
        let movedPaper = try #require(to.mails.first { $0.isPaper && $0.subject == "Invoice 4471.pdf" })
        #expect(movedPaper.part == newMail.id && movedPaper.file?.name == "invoice.pdf")
        #expect(Set(to.entries.map(\.id)) == [20, 21])
        let movedCorrected = try #require(to.entries.first { $0.id == 20 })
        #expect(movedCorrected.was == "100.00 EUR" && movedCorrected.fix == .mine)
        #expect(from.entries.map(\.id) == [22])
        #expect(from.said.isEmpty && to.said.isEmpty)
    }

    @Test func aReplyFollowsTheMovedThread() async throws {
        let store = try Store.temporary()
        let from = folder("Trip to Lyon"), to = folder("Car service")
        add(from, store, mails: [mail(10)]); add(to, store)
        _ = try #require(work(store).move(from: from, mails: [10], entries: [], to: to))
        let oldKey = FolderKey(from.mails), newKey = FolderKey(to.mails)
        var reply = mail(20, from: "mara@example.test", subject: "Re: Service due for CA-8841", messageId: "<reply@post.example>", refs: ["<garage@nordlicht.example>"])
        reply.own = true; reply.place = .waits; reply.fits = nil
        #expect(FolderFit.place(reply, oldKey, [newKey]).place == .out)
        #expect(FolderFit.place(reply, newKey, [oldKey]).place == .inside)
    }

    @Test func senderLeavesWithItsLastMail() async throws {
        let store = try Store.temporary()
        let from = folder("Trip to Lyon"), to = folder("Car service")
        add(from, store, mails: [mail(10)]); add(to, store)
        _ = try #require(work(store).move(from: from, mails: [10], entries: [], to: to))
        let oldKey = FolderKey(from.mails), newKey = FolderKey(to.mails)
        #expect(!oldKey.senders.contains(FolderFit.sender("service@garage-nordlicht.example")))
        #expect(newKey.senders.contains(FolderFit.sender("service@garage-nordlicht.example")))
        var fresh = mail(21, subject: "Your car is ready", messageId: "<later@nordlicht.example>")
        fresh.place = .waits
        #expect(FolderFit.place(fresh, oldKey, [newKey]) == (.waits, .sender))
        #expect(FolderFit.place(fresh, newKey, [oldKey]).place == .inside)
    }

    @Test func laterOfAMovedStepMovesToo() async throws {
        let store = try Store.temporary()
        var told = FolderTold(); told.moved = ["turn:30:2026-12-20": "2026-12-21", "turn:99:2026-12-20": "2026-12-21"]
        let from = folder("Trip to Lyon", told: told), to = folder("Car service")
        let step = FolderEntry(id: 30, kind: .step, words: "Send the invoice", value: "", yours: true, due: "2026-12-20",
                               quote: "Please send the invoice by 20 December.", mail: 0, at: day, fix: .mine, fixed: day)
        add(from, store, entries: [step]); add(to, store)
        _ = try #require(work(store).move(from: from, mails: [], entries: [30], to: to))
        let moved = try #require(to.entries.first)
        #expect(moved.id == 30 && moved.due == "2026-12-20" && moved.added)
        #expect(to.told.moved["turn:30:2026-12-20"] == "2026-12-21")
        #expect(from.told.moved["turn:30:2026-12-20"] == nil)
        #expect(from.told.moved["turn:99:2026-12-20"] == "2026-12-21")
    }

    @Test func expenseTotalsFollowTheMove() async throws {
        let store = try Store.temporary()
        let from = folder("Trip to Lyon"), to = folder("Car service")
        var expense = FolderEntry(id: 40, kind: .money, label: "paid", words: "Garage Nordlicht", value: "120.00 EUR", quote: "Total paid: 120.00 EUR.", mail: 0, at: day, fix: .mine, fixed: day)
        expense.plan = FolderExpenses.encodeInfo(ExpenseInfo(day: "2026-12-14", merchant: "Garage Nordlicht"))
        add(from, store, entries: [expense]); add(to, store)
        func totals(_ f: Folder) -> [String: Decimal] { Dictionary(uniqueKeysWithValues: FolderExpenses.totals(FolderExpenses.items(state: FolderState(f.mails, f.entries, zone: zone), zone: zone)).map { ($0.currency, $0.total) }) }
        #expect(totals(from) == ["EUR": Decimal(string: "120.00")!])
        _ = try #require(work(store).move(from: from, mails: [], entries: [40], to: to))
        #expect(totals(from).isEmpty)
        #expect(totals(to) == ["EUR": Decimal(string: "120.00")!])
    }

    @Test func undoPutsBothBack() async throws {
        let store = try Store.temporary()
        let from = folder("Trip to Lyon"), to = folder("Car service")
        let m1 = mail(10), m2 = mail(50, subject: "Car ready", messageId: "<ready@nordlicht.example>")
        var paper = FolderMail(id: 11, box: 1, uid: 11, messageId: "<inv@nordlicht.example>", sender: m1.sender, name: m1.name,
                               subject: "Invoice.pdf", at: day, text: "Invoice")
        paper.place = .inside; paper.fits = .yes; paper.read = true; paper.readAt = day; paper.paper = .mail; paper.part = 10
        paper.file = PaperFile(name: "invoice.pdf", kind: PaperFile.pdf, size: 10)
        let e1 = FolderEntry(id: 20, kind: .money, label: "paid", words: "Garage", value: "120.00 EUR", quote: "Paid 120.00 EUR.", mail: 10, at: day, fix: .mine, fixed: Date(timeIntervalSince1970: 50), was: "100.00 EUR")
        let e2 = FolderEntry(id: 22, kind: .event, words: "Called the garage", quote: "I called them", mail: 0, message: UUID(), at: day, fix: .mine, fixed: day)
        let e3 = FolderEntry(id: 30, kind: .step, words: "Book service", quote: "Book the service", mail: 0, at: day, fix: .mine, fixed: day)
        add(from, store, mails: [m1, paper], entries: [e1, e2])
        add(to, store, mails: [m2], entries: [e3])
        let beforeFrom = from.mails, beforeFromEntries = from.entries, beforeTo = to.mails, beforeToEntries = to.entries
        let w = work(store)
        let r = try #require(w.move(from: from, mails: [10], entries: [22], to: to))
        w.undoMove(r)
        #expect(from.mails == beforeFrom && from.entries == beforeFromEntries && from.state == .kept)
        #expect(to.mails == beforeTo && to.entries == beforeToEntries && to.state == .kept)
    }

    /// The card with Undo stays in the chat, so weeks can lie between the move and the tap.
    @Test func undoKeepsWhatCameInSince() async throws {
        for new in [true, false] {
            let store = try Store.temporary(), from = folder("Trip to Lyon"), there = folder("Car service")
            add(from, store, mails: [mail(10), mail(12, subject: "Tickets", messageId: "<tickets@rail.example>")],
                entries: [FolderEntry(id: 20, kind: .money, words: "Garage", value: "120.00 EUR", quote: "Paid", mail: 10, at: day)])
            add(there, store)
            let w = work(store), r = try #require(new ? w.moveNew(from: from, mails: [10], entries: [], name: "Dryer claim") : w.move(from: from, mails: [10], entries: [], to: there))
            let to = try #require(store.folder(r.to))
            _ = w.addTyped(to, FolderEntry(id: 0, kind: .event, words: "Müller called", quote: "", mail: 0, at: day + 5))
            let later = to.numbered(), photo = to.numbered(), step = to.numbered()
            var p = mail(photo, subject: "Photo", messageId: "", at: day + 7); p.paper = .shared; p.file = PaperFile(name: "photo.jpg", kind: "image/jpeg", size: 10)
            to.mails += [mail(later, subject: "Pick it up at Café Straße", messageId: "<later@nordlicht.example>", at: day + 6), p]
            to.entries += [FolderEntry(id: step, kind: .step, words: "Pick it up", quote: "Pick it up", mail: later, at: day + 6)]
            w.undoMove(r)
            let home = new ? from : there
            #expect(Set(home.entries.map(\.words)) == Set(["Müller called", "Pick it up"] + (new ? ["Garage"] : [])), "new \(new)")
            let mail = try #require(home.mails.first { $0.messageId == "<later@nordlicht.example>" })
            #expect(home.entries.first { $0.words == "Pick it up" }?.mail == mail.id && home.mails.contains { $0.file?.name == "photo.jpg" })
            #expect(Set((home.mails.map(\.id) + home.entries.map(\.id))).count == home.mails.count + home.entries.count, "every number is there once")
            #expect((from.mails + there.mails).count { $0.messageId == "<garage@nordlicht.example>" } == 1 && from.mails.first { $0.id == 10 }?.place == .inside)
            #expect(store.everyFolder.count == 2)
        }
    }

    /// What the person decided since the move is theirs, also on what was there before it.
    @Test func undoKeepsWhatThePersonChangedSince() async throws {
        for new in [true, false] {
            let store = try Store.temporary(), from = folder("Trip to Lyon"), there = folder("Car service"), taxes = folder("Taxes")
            func entry(_ id: Int, _ words: String, mail: Int = 0) -> FolderEntry { FolderEntry(id: id, kind: .money, words: words, value: "120.00 EUR", quote: "Paid", mail: mail, at: day + Double(id)) }
            var tickets = mail(12, subject: "Tickets", messageId: "<tickets@rail.example>"); tickets.place = .waits
            add(from, store, mails: [mail(10), tickets, mail(13, subject: "Advert", messageId: "<advert@rail.example>")], entries: [entry(20, "Garage", mail: 10), entry(21, "Hotel"), entry(22, "Museum"), entry(23, "Tax adviser")])
            // The other folder has a number that a moved entry has too.
            add(there, store, entries: [FolderEntry(id: 20, kind: .event, words: "Oil changed", quote: "", mail: 0, at: day)]); add(taxes, store)
            from.next = 100; there.next = 100; taxes.next = 100
            let w = work(store), r = try #require(new ? w.moveNew(from: from, mails: [10], entries: [], name: "Dryer claim") : w.move(from: from, mails: [10], entries: [], to: there))
            let to = try #require(store.folder(r.to)); to.next = max(to.next, 100)
            func correct(_ f: Folder, _ words: String, _ value: String) { f.entries = f.entries.map { var e = $0; if e.words == words { e.value = value; e.fix = .mine; e.fixed = day + 50 }; return e } }
            correct(to, "Garage", "95.00 EUR"); correct(from, "Hotel", "88.00 EUR")
            await w.takeOut(from, 22); w.decide(from, 12, belongs: true); w.decide(from, 13, belongs: false)
            _ = try #require(w.move(from: from, mails: [], entries: [23], to: taxes))
            to.entries.append(entry(to.numbered(), "Deposit", mail: try #require(to.mails.first { $0.messageId == "<garage@nordlicht.example>" }).id))
            from.given = "Lyon in May"
            w.undoMove(r)
            let at = Dictionary(from.entries.map { ($0.words, $0) }) { a, _ in a }
            #expect(at["Garage"]?.value == "95.00 EUR" && at["Garage"]?.mail == 10, "new \(new)")
            #expect(at["Hotel"]?.value == "88.00 EUR" && at["Museum"]?.fix == .gone && at["Deposit"]?.mail == 10, "new \(new)")
            #expect(at["Tax adviser"] == nil && taxes.entries.map(\.words) == ["Tax adviser"], "new \(new)")
            #expect(from.mails.first { $0.id == 12 }?.place == .inside && from.mails.first { $0.id == 10 }?.place == .inside && from.given == "Lyon in May", "new \(new)")
            #expect(from.mails.first { $0.id == 13 }?.place == .out, "a mail that the person took out stays out, new \(new)")
            #expect(there.entries.map(\.words) == ["Oil changed"] && there.mails.isEmpty, "new \(new)")
            #expect(Set(from.entries.map(\.id)).count == from.entries.count, "every number is there once")
        }
    }

    @Test func someIntoANewFolderTakesTheirName() async throws {
        let store = try Store.temporary()
        let wash = folder("Washing machine")
        var a = mail(10, from: "orders@appliance.example", subject: "Order 30-118, washer", messageId: "<a1@shop.example>"); a.number = "30-118"
        var b = mail(11, from: "orders@appliance.example", subject: "Re: Delivery slot for 30-207", messageId: "<b1@shop.example>", at: day.addingTimeInterval(1)); b.number = "30-207"
        var c = mail(12, from: "orders@appliance.example", subject: "Order 30-207, dryer", messageId: "<b2@shop.example>", at: day.addingTimeInterval(2)); c.number = "30-207"
        add(wash, store, mails: [a, b, c])
        let w = work(store)
        let r = try #require(w.moveNew(from: wash, mails: [10, 11, 12], entries: [], name: nil))
        let made = try #require(store.everyFolder.first { $0.name != "Washing machine" })
        #expect(made.name == "Order 30-207, dryer" && made.id == r.to)
        #expect(made.mails.filter { !$0.isPaper && $0.place == .inside }.count == 3)
        w.undoMove(r)
        #expect(store.everyFolder.count == 1)
        #expect(wash.mails.filter { !$0.isPaper && $0.place == .inside }.count == 3)
        let named = try #require(w.moveNew(from: wash, mails: [10, 11, 12], entries: [], name: "Dryer claim"))
        #expect(named.toName == "Dryer claim")
    }

    @Test func aHealthPaperStaysBehindTheLock() async throws {
        let store = try Store.temporary()
        let health = Folder(name: "Your health", at: Date(timeIntervalSince1970: 1_000)); health.kindName = Folder.healthKind; health.state = .kept
        let other = folder("Trip to Lyon")
        var paper = mail(10); paper.paper = .shared; paper.part = nil
        add(health, store, mails: [paper]); add(other, store)
        #expect(work(store).move(from: health, mails: [10], entries: [], to: other) == nil)
        #expect(health.mails.map(\.id) == [10])
    }

    @Test func unsetMailCheckSaysNotCheckedYet() {
        #expect(FolderWords.checked(Date(timeIntervalSince1970: 0), now: day, zone: zone) == "Mail not checked yet")
        #expect(FolderWords.checked(Date(timeIntervalSince1970: -100), now: day, zone: zone) == "Mail not checked yet")
        #expect(FolderWords.checked(day, now: day, zone: zone).hasPrefix("Mail checked today at "))
    }

    @Test func emptyFactsAndWaitingPaperGrammar() {
        #expect(ManyWords.facts([], papers: 0, now: day) == "0 mails.")
        #expect(ManyWords.facts([], papers: 0, now: day, hasMail: false) == "")
        let m = mail(10)
        let t = Conversations.of([m])
        #expect(ManyWords.facts(t, papers: 0, now: day, omitDate: true) == "From Garage Nordlicht \u{00B7} 1 mail.")
        #expect(FolderWords.standsShort(folder("Dryer claim"), FolderState([], [], zone: zone)) == "No mail yet")
        #expect(PaperWords.waitingLine(1) == "1 mail has papers not on this iPhone yet. Tap Look now while you are online.")
        #expect(PaperWords.waitingLine(3) == "3 mails have papers not on this iPhone yet. Tap Look now while you are online.")
    }

    @Test func moveTargetWordsHandleOneAndMany() {
        let one = FolderMoveTarget.of(mails: [mail(10)])
        #expect(one.subtitle == "Moving: Service due for CA-8841")
        #expect(one.movedLine("Car service", isHealth: false) == "Moved to Car service")
        #expect(one.movedLine("Your health", isHealth: true) == "Moved to Your health. It will be locked with Your health.")
        let many = FolderMoveTarget.of(mails: [mail(10), mail(11, messageId: "<b@x>"), mail(12, messageId: "<c@x>")])
        #expect(many.subtitle == "Moving 3 mails")
        #expect(many.movedLine("Dryer claim", isHealth: false) == "Moved 3 mails to Dryer claim")
    }

    @Test func decideResolvesGroupedWaitingSiblingsAndUndoRestoresThem() async throws {
        let store = try Store.temporary()
        let shopping = folder("Your shopping")
        func row(_ id: Int, from: String, msgId: String, place: FolderMail.Place, why: FolderMail.Why) -> FolderMail {
            var m = mail(id, from: from, subject: msgId, messageId: msgId, at: day.addingTimeInterval(Double(id)))
            m.place = place; m.why = why; m.fits = .unsure; m.read = false; m.readAt = nil
            return m
        }
        let rep = row(1, from: "npm@registry.example", msgId: "<1@wait.example>", place: .waits, why: .unsure)
        let sib1 = row(2, from: "info@registry.example", msgId: "<2@wait.example>", place: .out, why: .grouped("unsure"))
        let sib2 = row(3, from: "alerts@registry.example", msgId: "<3@wait.example>", place: .out, why: .grouped("unsure"))
        let otherWhy = row(4, from: "npm@registry.example", msgId: "<4@wait.example>", place: .waits, why: .failed)
        let single = row(5, from: "orders@solo.example", msgId: "<5@solo.example>", place: .waits, why: .unsure)
        add(shopping, store, mails: [rep, sib1, sib2, otherWhy, single])
        store.context.insert(ShopPage(folderId: shopping.id, role: "shopping"))
        try store.context.save()

        let w = work(store)
        let oldOut = w.decide(shopping, 1, belongs: false)
        let afterOut = Dictionary(uniqueKeysWithValues: shopping.mails.map { ($0.id, $0) })
        for id in [1, 2, 3] {
            #expect(afterOut[id]?.place == .out && afterOut[id]?.why == nil && afterOut[id]?.byPerson == true)
        }
        #expect(afterOut[4]?.place == .waits && afterOut[4]?.why == .failed)
        #expect(afterOut[5]?.place == .waits && afterOut[5]?.why == .unsure)

        await w.undo(shopping, mails: oldOut)
        let restored = Dictionary(uniqueKeysWithValues: shopping.mails.map { ($0.id, $0) })
        #expect(restored[1]?.place == .waits && restored[1]?.why == .unsure && restored[1]?.byPerson == false)
        #expect(restored[2]?.place == .out && restored[2]?.why == .grouped("unsure") && restored[2]?.byPerson == false)
        #expect(restored[3]?.place == .out && restored[3]?.why == .grouped("unsure") && restored[3]?.byPerson == false)

        let oldIn = w.decide(shopping, 1, belongs: true)
        let afterIn = Dictionary(uniqueKeysWithValues: shopping.mails.map { ($0.id, $0) })
        for id in [1, 2, 3] {
            #expect(afterIn[id]?.place == .inside && afterIn[id]?.why == nil && afterIn[id]?.byPerson == true)
        }
        // Unrelated waiting mails stay waiting; the existing settle pass may reclassify their reason.
        #expect(afterIn[4]?.place == .waits)
        #expect(afterIn[5]?.place == .waits)

        await w.undo(shopping, mails: oldIn)
        let restoredAgain = Dictionary(uniqueKeysWithValues: shopping.mails.map { ($0.id, $0) })
        #expect(restoredAgain[1]?.place == .waits && restoredAgain[1]?.why == .unsure)
        #expect(restoredAgain[2]?.place == .out && restoredAgain[2]?.why == .grouped("unsure"))
        #expect(restoredAgain[3]?.place == .out && restoredAgain[3]?.why == .grouped("unsure"))
    }

    @Test func moveAndAddMailPromoteOldestGroupedSiblingAndUndoRestoresHiddenState() async throws {
        let store = try Store.temporary()
        let shopping = folder("Your shopping"), other = folder("Other")
        func row(_ id: Int, from: String, msgId: String, place: FolderMail.Place, why: FolderMail.Why) -> FolderMail {
            var m = mail(id, from: from, subject: msgId, messageId: msgId, at: day.addingTimeInterval(Double(id)))
            m.place = place; m.why = why; m.fits = .unsure; m.read = false; m.readAt = nil
            return m
        }
        let rep = row(1, from: "npm@registry.example", msgId: "<1@wait.example>", place: .waits, why: .unsure)
        let sib1 = row(2, from: "info@registry.example", msgId: "<2@wait.example>", place: .out, why: .grouped("unsure"))
        let sib2 = row(3, from: "alerts@registry.example", msgId: "<3@wait.example>", place: .out, why: .grouped("unsure"))
        add(shopping, store, mails: [rep, sib1, sib2])
        add(other, store)
        store.context.insert(ShopPage(folderId: shopping.id, role: "shopping"))
        try store.context.save()

        let w = work(store)
        let receipt = try #require(w.move(from: shopping, mails: [1], to: other))
        let afterMove = Dictionary(uniqueKeysWithValues: shopping.mails.map { ($0.id, $0) })
        #expect(afterMove[1]?.place == .out && afterMove[1]?.byPerson == true)
        #expect(afterMove[2]?.place == .waits && afterMove[2]?.why == .unsure && afterMove[2]?.byPerson == false)
        #expect(afterMove[3]?.place == .out && afterMove[3]?.why == .grouped("unsure") && afterMove[3]?.byPerson == false)

        w.undoMove(receipt)
        let afterUndoMove = Dictionary(uniqueKeysWithValues: shopping.mails.map { ($0.id, $0) })
        #expect(afterUndoMove[1]?.place == .waits && afterUndoMove[1]?.why == .unsure && afterUndoMove[1]?.byPerson == false)
        #expect(afterUndoMove[2]?.place == .out && afterUndoMove[2]?.why == .grouped("unsure") && afterUndoMove[2]?.byPerson == false)
        #expect(afterUndoMove[3]?.place == .out && afterUndoMove[3]?.why == .grouped("unsure") && afterUndoMove[3]?.byPerson == false)
        #expect(other.mails.isEmpty)

        let receipt2 = try #require(w.move(from: shopping, mails: [1], to: other))
        let oldPromoted = w.decide(shopping, 2, belongs: true)
        w.undoMove(receipt2)
        let afterGuardedUndo = Dictionary(uniqueKeysWithValues: shopping.mails.map { ($0.id, $0) })
        #expect(afterGuardedUndo[1]?.place == .waits && afterGuardedUndo[1]?.why == .unsure)
        #expect(afterGuardedUndo[2]?.place == .inside && afterGuardedUndo[2]?.byPerson == true)
        await w.undo(shopping, mails: oldPromoted)
        shopping.mails = shopping.mails.map { m in
            var m = m
            if m.id == 2 { m.place = .out; m.why = .grouped("unsure"); m.byPerson = false }
            return m
        }

        var box = Mailbox("mara@example.test", Provider(name: "Other", imap: "i", smtp: "s")); box.id = 1
        let repFull = Mail(uid: 1, from: "npm@registry.example", name: "", to: "mara@example.test", subject: "<1@wait.example>", date: day.addingTimeInterval(1), id: "<1@wait.example>", unread: false, parsed: Parsed(text: "Published."))
        let added = try await w.addMail(shopping, box, repFull)
        #expect(added.status == .movedFromWaits)
        let afterAdd = Dictionary(uniqueKeysWithValues: shopping.mails.map { ($0.id, $0) })
        #expect(afterAdd[1]?.place == .inside && afterAdd[1]?.byPerson == true)
        #expect(afterAdd[2]?.place == .waits && afterAdd[2]?.why == .unsure && afterAdd[2]?.byPerson == false)
        #expect(afterAdd[3]?.place == .out && afterAdd[3]?.why == .grouped("unsure") && afterAdd[3]?.byPerson == false)

        w.unadd(shopping, mailIds: [added.mail.id], oldMails: [try #require(added.oldMail)], entryIds: [])
        let afterUnadd = Dictionary(uniqueKeysWithValues: shopping.mails.map { ($0.id, $0) })
        #expect(afterUnadd[1]?.place == .waits && afterUnadd[1]?.why == .unsure && afterUnadd[1]?.byPerson == false)
        #expect(afterUnadd[2]?.place == .out && afterUnadd[2]?.why == .grouped("unsure") && afterUnadd[2]?.byPerson == false)
        #expect(afterUnadd[3]?.place == .out && afterUnadd[3]?.why == .grouped("unsure") && afterUnadd[3]?.byPerson == false)

        // Regular folders keep separate waiting rows from the same sender intact on unadd().
        let regular = folder("Work")
        let reg1 = row(11, from: "info@acme.example", msgId: "<11@acme.example>", place: .waits, why: .unsure)
        let reg2 = row(12, from: "info@acme.example", msgId: "<12@acme.example>", place: .waits, why: .unsure)
        add(regular, store, mails: [reg1, reg2])
        let regFull = Mail(uid: 11, from: "info@acme.example", name: "", to: "mara@example.test", subject: "<11@acme.example>", date: day.addingTimeInterval(11), id: "<11@acme.example>", unread: false, parsed: Parsed(text: "One."))
        let regAdded = try await w.addMail(regular, box, regFull)
        w.unadd(regular, mailIds: [regAdded.mail.id], oldMails: [try #require(regAdded.oldMail)], entryIds: [])
        #expect(regular.mails.count == 2 && regular.mails.allSatisfy { $0.place == .waits && $0.why == .unsure })
    }
}
