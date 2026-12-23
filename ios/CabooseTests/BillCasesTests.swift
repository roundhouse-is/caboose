import Foundation
import Testing
@testable import Caboose

/// Your bills, one case per bill: the rows, their states and To pay next, as the cases of bills.json say. The same as `BillCasesTest` of the
/// Android app.
@MainActor struct BillCasesTests {
    @Test func eachBillIsOneCaseWithItsRowStateAndLamp() throws {
        let all = try #require(try vectors("bills")["cases"]?.items)
        #expect(!all.isEmpty)
        for c in all {
            let id = c["id"]?.text ?? "", today = try #require(Day(c["today"]?.text ?? ""))
            let cases = try (c["bills"]?.items ?? []).map { x in
                let info = FolderBill.Info(payee: x["payee"]?.text ?? "", amount: x["amount"]?.text ?? "", currency: x["currency"]?.text ?? "", due: x["due"]?.text ?? "", counted: x["counted"]?.flag ?? false,
                                          paper: x["paper"]?.text ?? "", paid: x["paidDay"]?.text ?? "")
                return BillCases.case(try #require(x["id"]?.count), info, paid: (x["paid"]?.text).flatMap(Day.init), today: today)
            }
            let rows = BillCases.order(cases).map { k in
                JSON.obj(("id", .int(k.id)), ("name", .string(k.name)), ("amount", .string(k.amount)), ("payBy", .string(k.payBy)), ("state", .string(k.state)),
                         ("lamp", .string(k.lamp.rawValue)), ("spoken", .string(k.spoken)))
            }
            #expect(JSON.array(rows) == c["rows"], "\(id)")
            #expect(BillCases.next(cases, 3).map(\.id) == (c["next"]?.items ?? []).compactMap(\.count), "\(id)")
        }
    }

    @Test func aBillThatWasMarkedDoneIsPaidOnThatDay() throws {
        let zone = TimeZone(identifier: "Europe/Berlin")!, today = try #require(Day("2026-12-19"))
        let at = Moment(today.plus(days: -5), 600).date(zone)
        var step = FolderEntry(kind: .step, label: FolderBill.pay, words: "Pay Stromwerk Beispiel, 84.00 EUR", quote: "Bitte zahlen", mail: 1, at: at)
        step.id = 2; step.yours = true; step.due = "2026-12-21"
        step.plan = String(decoding: try JSONEncoder().encode(FolderBill.Info(payee: "Stromwerk Beispiel", amount: "84.00", currency: "EUR", due: "2026-12-21")), as: UTF8.self)
        var paper = FolderMail(); paper.id = 1; paper.subject = "Scan"; paper.at = at; paper.place = .inside; paper.read = true; paper.paper = .camera
        let open = BillCases.of(FolderState([paper], [step], zone: zone), zone: zone, today: today)
        #expect(open.map(\.state) == ["Due Mon 21 Dec"])
        let paidAt = Moment(today.plus(days: -1), 900).date(zone)
        let done = FolderEntry(id: 3, kind: .event, label: FolderEntry.done, words: FolderState.did(step.words), quote: "Done", mail: 0, message: UUID(), at: paidAt, fix: .mine, fixed: paidAt)
        let paid = BillCases.of(FolderState([paper], [step, done], zone: zone), zone: zone, today: today)
        #expect(paid.map(\.state) == ["Paid 18 Dec, you said"])
        #expect(paid.map(\.open) == [false])
    }

    /// The same as Android's "a bill never takes the place of another": a newer bill that was paid leaves an older one open, also when a model calls both the same task.
    @Test func aBillNeverTakesThePlaceOfAnother() throws {
        let zone = TimeZone(identifier: "Europe/Berlin")!, today = try #require(Day("2026-12-19"))
        func bill(_ id: Int, _ mail: Int, _ at: Date, _ payee: String, _ amount: String, _ due: String) throws -> FolderEntry {
            var e = FolderEntry(kind: .step, label: FolderBill.pay, words: "Pay \(payee), \(amount) EUR", quote: "Bill", mail: mail, at: at)
            e.id = id; e.yours = true; e.due = due
            e.plan = String(decoding: try JSONEncoder().encode(FolderBill.Info(payee: payee, amount: amount, currency: "EUR", due: due)), as: UTF8.self)
            return e
        }
        func paper(_ id: Int, _ at: Date) -> FolderMail { var p = FolderMail(); p.id = id; p.subject = "Scan"; p.at = at; p.place = .inside; p.read = true; p.paper = .camera; return p }
        let a1 = Moment(today.plus(days: -6), 600).date(zone), a2 = Moment(today.plus(days: -4), 600).date(zone), paidAt = Moment(today.plus(days: -1), 900).date(zone)
        let first = try bill(1, 1, a1, "Stromwerk Beispiel", "84.00", "2026-12-21"), second = try bill(2, 2, a2, "Funkwelle Mobil", "44.99", "2026-12-28")
        let done = FolderEntry(id: 3, kind: .event, label: FolderEntry.done, words: FolderState.did(second.words), quote: "Done", mail: 0, message: UUID(), at: paidAt, fix: .mine, fixed: paidAt)
        let papers = [paper(1, a1), paper(2, a2)]
        let cases = BillCases.of(FolderState(papers, FolderState.settle([first, done, second], papers, zone: zone, sameTask: { _, _ in true }), zone: zone), zone: zone, today: today)
        #expect(Dictionary(uniqueKeysWithValues: cases.map { ($0.id, $0.state) }) == [1: "Due Mon 21 Dec", 2: "Paid 18 Dec, you said"])
    }

    @Test func theMailsAndPapersOfAMedicalBillAreUnderTheLock() throws {
        let zone = TimeZone(identifier: "Europe/Berlin")!, today = try #require(Day("2026-12-19"))
        func at(_ id: Int) -> Date { Moment(today.plus(days: -10), 500 + id).date(zone) }
        let all = try #require(try vectors("bills")["lock"]?.items)
        #expect(!all.isEmpty)
        for c in all {
            let mails = try (c["mails"]?.items ?? []).map { x in
                let id = try #require(x["id"]?.count), subject = x["subject"]?.text ?? ""
                var m = FolderMail(); m.id = id; m.subject = subject; m.at = at(id); m.text = "Bill"; m.place = .inside; m.read = true; m.readAt = at(id)
                // Here the name of a file is made from what is in it.
                if let file = x["file"]?.text { m.part = x["part"]?.count; m.paper = m.part == nil ? .camera : .mail; m.file = PaperFile(name: "\(file).pdf", kind: PaperFile.pdf, size: file.count) }
                else { m.messageId = "<\(id)@x.example>"; m.refs = (x["refs"]?.text).map { [$0] } ?? [] }
                return m
            }
            let steps = try (c["bills"]?.items ?? []).map { x in
                let id = try #require(x["id"]?.count), mail = try #require(x["mail"]?.count)
                let info = FolderBill.Info(payee: "Payee \(id)", amount: "\(id).00", currency: "EUR", due: "2026-12-28", section: x["section"]?.text ?? "", how: "model")
                var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(info), quote: "Bill", mail: mail, at: at(mail)); e.id = id; e.yours = true; e.due = info.due
                e.plan = String(decoding: try JSONEncoder().encode(info), as: UTF8.self); return e
            }
            let got = BillCases.medical(FolderState(mails, steps, zone: zone), zone: zone, today: today)
            #expect(got == Dictionary(uniqueKeysWithValues: (c["under"]?.fields ?? []).map { (Int($0.key) ?? 0, $0.value.text ?? "") }), "\(c["id"]?.text ?? "")")
        }
    }
}
