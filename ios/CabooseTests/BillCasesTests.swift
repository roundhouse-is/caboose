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
                let info = FolderBill.Info(payee: x["payee"]?.text ?? "", amount: x["amount"]?.text ?? "", currency: x["currency"]?.text ?? "", due: x["due"]?.text ?? "", counted: x["counted"]?.flag ?? false)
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
}
