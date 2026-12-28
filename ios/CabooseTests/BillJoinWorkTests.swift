import Foundation
import Testing
@testable import Caboose

/// The work of Your bills with reminders: papers matched in the order they came, the model's row only offering Compare, the person's answer, and
/// the notices. The same as `BillJoinWorkTest` of the Android app.
@MainActor struct BillJoinWorkTests {
    private let invoice = FolderBill.Info(payee: "Abrechnungsstelle Nord GmbH", amount: "187.40", currency: "EUR", due: "2027-01-05", number: "2026-118")
    private var reminder: FolderBill.Info { var r = invoice; r.amount = "189.90"; r.due = "2027-01-20"; r.kind = BillJoin.reminder; r.lines = [.init(label: "fee", amount: "2.50 EUR")]; return r }

    private func work(_ store: Store, follows: @escaping ([BillJoin.Group], FolderBill.Info) async -> [String: Double]? = { _, _ in nil }) -> FolderWork {
        var w = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }), model: { FolderModel(room: 4_000) { _, _ in "" } },
                           now: { Date(milliseconds: 100_000) }, zone: .init(identifier: "UTC")!, language: "English")
        w.follows = follows
        return w
    }
    private func put(_ f: Folder, _ id: Int, _ at: Int, _ info: FolderBill.Info) {
        var paper = FolderMail(); paper.id = id; paper.subject = "Scan"; paper.text = "Bill"; paper.at = Date(milliseconds: at); paper.place = .inside; paper.read = true; paper.paper = .camera
        f.mails += [paper]
        var step = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(info), quote: "Bill", mail: id, at: Date(milliseconds: at))
        step.id = id + 10; step.yours = true; step.due = info.due; step.plan = FolderBill.write(info)
        f.entries += [step]
    }
    private func infos(_ f: Folder) -> [FolderBill.Info] { f.entries.sorted { $0.at < $1.at }.compactMap(FolderBill.of) }

    @Test func aReminderWithTheNumberOfTheInvoiceJoinsItAndTakesItsSection() async throws {
        let store = try Store.temporary(), w = work(store), f = w.startBills()
        var first = invoice; first.section = "medical"; first.how = BillSections.model; first.creditor = "Praxis Dr. Muster"
        put(f, 1, 1_000, first); put(f, 2, 2_000, reminder)
        await w.joinBills(f.id)
        let got = infos(f)
        #expect(got[0].join == BillJoin.new)
        #expect(got[1].join == BillJoin.same && got[1].rule == 1 && got[1].section == "medical" && got[1].creditor == "Praxis Dr. Muster" && got[1].into == 11)
    }

    @Test func theModelOnlyOffersCompareFromPointSixItAsksAndBelowItThePaperIsACaseOfItsOwn() async throws {
        var other = reminder; other.payee = "Praxis Dr. Muster"; other.number = ""; other.kind = ""; other.lines = []; other.amount = "50.00"
        var asked: [Int] = []
        for (p, want) in [(0.9, BillJoin.ask), (0.4, BillJoin.new), (nil, BillJoin.new)] as [(Double?, String)] {
            let store = try Store.temporary()
            let w = work(store) { c, _ in asked.append(c.count); return p.map { ["case_\(c[0].head.id)": $0, BillJoin.none: 1 - $0] } }
            let f = w.startBills()
            put(f, 1, 1_000, invoice); put(f, 2, 2_000, other)
            await w.joinBills(f.id)
            #expect(infos(f)[1].join == want, "\(String(describing: p))")
            if want == BillJoin.ask { #expect(infos(f)[1].rule == 5) }
        }
        #expect(asked == [1, 1, 1])
    }

    @Test func nothingIsAskedOfTheModelForTheFirstBill() async throws {
        var asked = 0
        let store = try Store.temporary(), w = work(store) { _, _ in asked += 1; return nil }, f = w.startBills()
        put(f, 1, 1_000, invoice)
        await w.joinBills(f.id)
        #expect(asked == 0 && infos(f).first?.join == BillJoin.new)
    }

    @Test func thePersonAnswersCompareUndoTakesItBackAndAPaperNeverAskedAboutStaysAsItIs() async throws {
        let store = try Store.temporary(), w = work(store), f = w.startBills()
        var a = invoice; a.join = BillJoin.new; a.creditor = "Praxis Dr. Muster"; a.section = "medical"; a.how = BillSections.model
        var b = reminder; b.number = ""; b.join = BillJoin.ask; b.ask = 11; b.rule = 4
        put(f, 1, 1_000, a); put(f, 2, 2_000, b)
        #expect(w.joinBill(f, step: 11, same: true).isEmpty)
        let old = w.joinBill(f, step: 12, same: true)
        #expect(old.count == 1)
        #expect(infos(f)[1].join == BillJoin.same && infos(f)[1].rule == 0 && infos(f)[1].section == "medical")
        await w.undo(f, entries: old)
        #expect(infos(f)[1].join == BillJoin.ask)
        w.joinBill(f, step: 12, same: false)
        #expect(infos(f)[1].join == BillJoin.new && infos(f)[1].ask == 0)
    }

    @Test func onlyAnAnswerOfThePersonTellsTwoAccountsApart() throws {
        let store = try Store.temporary(), w = work(store), f = w.startBills()
        let one = "DE89370400440532013000", two = "FR1420041010050500013M02606"
        // Both later papers ask about the first one, as an earlier version kept it.
        var a = invoice; a.account = one; a.join = BillJoin.new
        var b = a; b.amount = "190.00"; b.join = BillJoin.ask; b.ask = 11; b.rule = 1
        var c = b; c.amount = a.amount; c.account = two
        put(f, 1, 1_000, a); put(f, 2, 2_000, b); put(f, 3, 3_000, c)
        func apart() -> Bool { BillJoin.toldApart(one, two, BillJoin.groups(FolderState(f.mails, f.entries, zone: .init(identifier: "UTC")!).bills)) }
        #expect(!apart(), "nobody answered")
        w.joinBill(f, step: 13, same: false)
        #expect(apart() && infos(f)[2].refused == [one], "not the same bill")
    }

    @Test func aBillIsSaidThreeDaysAheadOnItsDayAndOnceOnTheDayAfterAndAReminderSaysWhatCame() throws {
        let zone = TimeZone(identifier: "UTC")!
        var i = invoice; i.due = "2026-12-30"
        var mail = FolderMail(); mail.id = 1; mail.subject = "Scan"; mail.text = "Bill"; mail.at = Date(milliseconds: 1_000); mail.place = .inside; mail.read = true; mail.paper = .camera
        var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(i), quote: "Bill", mail: 1, at: Date(milliseconds: 1_000)); e.id = 1; e.yours = true; e.due = i.due; e.plan = FolderBill.write(i)
        let s = FolderState([mail], [e], zone: zone)
        func words(_ t: String) throws -> [String] { let r = FolderRemind(s, .init(), seen: .distantFuture, now: try #require(Moment(t))); return r.lines(r.notice) }
        let who = "\(i.payee), \(FolderBill.sum(i) ?? "")"
        #expect(try words("2026-12-26T09:00") == [])
        #expect(try words("2026-12-27T09:00") == [], "three days ahead it only stands in the Timetable")
        #expect(try words("2026-12-30T09:00") == ["\(who), due today"])
        #expect(try words("2026-12-31T09:00") == ["\(who), was due yesterday"])
        #expect(try words("2027-01-01T09:00") == [])
        var r = FolderBill.Info(payee: "A", amount: "189.90", currency: "EUR", due: "2026-12-30", kind: BillJoin.reminder, lines: [.init(label: "claim", amount: "187.40 EUR"), .init(label: "fee", amount: "2.50 EUR")])
        let got = FolderRemind(s, .init(), seen: .distantPast, now: try #require(Moment("2026-12-19T09:00")))
        #expect(got.paperCame(r) == "A reminder came with a fee of 2.50 EUR")
        r.kind = ""
        #expect(got.paperCame(r) == nil)
    }

    @Test func aBillThatADirectDebitMayHavePaidIsSaidBeforeItsDayAndOnItAndNeverPlannedAsLate() throws {
        let zone = TimeZone(identifier: "UTC")!, now = try #require(Moment("2026-12-29T09:00"))
        var i = invoice; i.due = "2026-12-30"; i.number = ""
        var debit = i; debit.due = ""; debit.paper = BillPaper.debit; debit.kind = BillPaper.debit; debit.paid = "2026-12-28"
        var mail = FolderMail(); mail.id = 1; mail.subject = "Scan"; mail.text = "Bill"; mail.at = Date(milliseconds: 1_000); mail.place = .inside; mail.read = true; mail.paper = .camera
        func step(_ id: Int, _ i: FolderBill.Info) -> FolderEntry {
            var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(i), quote: "Bill", mail: 1, at: Date(milliseconds: id * 1_000)); e.id = id; e.yours = true; e.due = i.due; e.plan = FolderBill.write(i)
            return e
        }
        func planned(_ d: FolderBill.Info) -> [String] {
            FolderRemind(FolderState([mail], [step(1, i), step(2, d)], zone: zone, today: now.day), .init(), seen: .distantFuture, now: now).all.filter { $0.entry?.id == 1 }.map(\.at.day.iso)
        }
        #expect(planned(debit) == ["2026-12-27", "2026-12-30"])
        // The page asks only once the money was taken.
        var later = debit; later.paid = "2027-01-02"
        #expect(planned(later) == ["2026-12-27", "2026-12-30", "2026-12-31"])
        var other = debit; other.amount = "12.00"
        #expect(planned(other) == ["2026-12-27", "2026-12-30", "2026-12-31"])
    }
}
