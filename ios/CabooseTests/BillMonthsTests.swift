import Foundation
import Testing
@testable import Caboose

/// Three bills of a contract, whose one number stands on each, and their receipts, on all the days and in all the orders of `months` in
/// bills-pairs.json, which Android makes too. The person answers what is asked, and always says what is true. An
/// ordinary run does one row of `every`, spread over all of them. The same as `BillMonthsTest`.
@MainActor struct BillMonthsTests {
    private let zone = TimeZone(identifier: "UTC")!, today = Day("2026-12-22")!
    /// The day of a payment, in days after the day to pay by, and whether its receipt comes after the next bill. Nil is a month without one.
    private struct Paid { let days: Int, late: Bool }

    /// What is wrong in the row of these payments. `together`: the person keeps the months as one bill, so that the newest one is to pay.
    private func wrong(_ row: [Paid?], _ due: [Day], _ store: Store, together: Bool) async -> String? {
        var steps: [(Int, Bool)] = []
        for m in due.indices {
            steps.append((m, false))
            if m > 0, row[m - 1]?.late == true { steps.append((m - 1, true)) }
            if row[m]?.late == false { steps.append((m, true)) }
        }
        if row[due.count - 1]?.late == true { steps.append((due.count - 1, true)) }
        var at = When.date("2026-12-10T10:00:00Z")!, month: [Int: Int] = [:], receipts = Set<Int>(), name = ""
        let w = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }), model: { FolderModel(room: 4_000) { _, _ in "" } }, now: { at }, zone: zone, language: "English")
        let f = w.startBills(); f.mails = []; f.entries = []
        for (m, receipt) in steps {
            at += 3_600; name += "\(receipt ? "receipt" : "bill") \(m + 1), "
            var i = FolderBill.Info(payee: "Muster Netz", amount: "30.00", currency: "EUR", number: "C-7")
            if receipt { i.paper = BillPaper.receipt; i.kind = BillPaper.receipt; i.paid = due[m].plus(days: row[m]!.days).iso } else { i.paper = "invoice"; i.due = due[m].iso; i.account = "DE89370400440532013000" }
            var mail = FolderMail(); mail.id = f.numbered(); mail.subject = "Scan"; mail.text = "Bill"; mail.at = at; mail.place = .inside; mail.read = true; mail.paper = .camera
            f.mails.append(mail)
            var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(i), quote: "Bill", mail: mail.id, at: at)
            e.id = f.numbered(); e.yours = true; e.due = i.due; e.plan = FolderBill.write(i)
            f.entries.append(e); month[e.id] = m; if receipt { receipts.insert(e.id) }
            await w.joinBills(f.id)
            for n in 0...6 {
                let cases = BillCases.of(FolderState(f.mails, f.entries, zone: zone, today: today), zone: zone, today: today)
                /// The month that a bill is about now: that of its newest invoice.
                func now(_ c: BillCase) -> Int? { c.papers.filter { !receipts.contains($0.step) }.map { month[$0.step]! }.max() }
                func any(_ c: BillCase) -> Int { now(c) ?? c.papers.map { month[$0.step]! }.max()! }
                let paid = Set(receipts.map { month[$0]! }), shut = Set(cases.filter { !$0.open }.compactMap(now))
                if let m = shut.first(where: { !paid.contains($0) }) { return "\(name): bill \(m + 1) is paid by the receipt of another month" }
                guard let asked = cases.lazy.compactMap(\.compare).first else {
                    var known = Set(month.filter { !receipts.contains($0.key) }.values); if together { known = [known.max()!] }
                    if known.subtracting(shut) != known.subtracting(paid) { return "\(name): open \(known.subtracting(shut)), and it should be \(known.subtracting(paid))" }
                    break
                }
                if n == 6 { return "\(name): the questions do not end" }
                let a = cases.first { $0.papers.contains { $0.step == asked.here.step } }!, b = cases.first { $0.papers.contains { $0.step == asked.there.step } }!
                at += 1; w.joinBill(f, step: asked.step, same: together && now(a) != nil && now(b) != nil || any(a) == any(b), other: asked.there.step)
            }
        }
        return nil
    }

    @Test func noReceiptPaysTheBillOfAnotherMonthWithoutAQuestionAndTrueAnswersEndInWhatIsTrue() async throws {
        let data = try #require(try vectors("bills-pairs")["months"]), due = (data["due"]?.items ?? []).compactMap { $0.text.flatMap { Day($0) } }, store = try Store.temporary()
        let paid = [nil] + (data["paid"]?.items ?? []).compactMap(\.double).map { Int($0) }.flatMap { [Paid(days: $0, late: false), Paid(days: $0, late: true)] }
        #expect(due.count == 3 && paid.count == 9)
        let step = every(data)
        var count = 0
        for together in [false, true] {
            var out: [String] = []
            for a in paid { for b in paid { for c in paid { count += 1; if count % step == 0, let s = await wrong([a, b, c], due, store, together: together) { out.append(s) } } } }
            #expect(out.isEmpty, "together \(together), \(out.count): \(out.prefix(12).joined(separator: "\n"))")
        }
    }
}
