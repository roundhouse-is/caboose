import Foundation
import Testing
@testable import Caboose

/// The month line of Your bills, as the cases under `totals` in bills.json say. The same as `BillTotalsTest` of the Android app.
@MainActor struct BillTotalsTests {
    @Test func whatIsDueAndWhatWasPaidThisMonthPerCurrencyCheckedAmountsOnly() throws {
        for c in try #require(vectors("bills")["totals"]?.items) {
            let id = c["id"]?.text ?? "", today = try #require(Day(c["today"]?.text ?? ""))
            let cases = (c["bills"]?.items ?? []).map { x in
                var info = FolderBill.Info(payee: x["payee"]?.text ?? "", amount: x["amount"]?.text ?? "", currency: x["currency"]?.text ?? "", due: x["due"]?.text ?? "", check: x["check"]?.flag ?? false)
                info.paper = x["paper"]?.text ?? ""
                info.paid = x["paidDay"]?.text ?? ""
                var k = BillCases.case(x["id"]?.count ?? 0, info, paid: (x["paid"]?.text).flatMap(Day.init), today: today)
                // A paper that waits for Compare has a question open against the case of the bill with the id in `asks`.
                if let asks = x["asks"]?.count { let p = CasePaper(step: k.id, mail: 0, label: "Reminder 1", day: nil, info: k.info); k.compare = Compare(rule: 4, why: "", here: p, there: p, other: asks) }
                return k
            }
            let m = BillTotals.month(cases, today: today)
            #expect(BillTotals.line(m) == c["line"]?.text, "\(id)")
            #expect(BillTotals.body(m).map { "\(m.name): \($0)" } == c["line"]?.text, "\(id)")
            #expect(m.open.map(\.id) == (c["open"]?.items ?? []).compactMap(\.count), "\(id)")
            #expect(m.paid.map(\.id) == (c["paid"]?.items ?? []).compactMap(\.count), "\(id)")
            #expect(m.check.map(\.id) == (c["check"]?.items ?? []).compactMap(\.count), "\(id)")
            #expect(m.waiting.map(\.id) == (c["waiting"]?.items ?? []).compactMap(\.count), "\(id)")
            #expect(m.coinless.map { [BillTotals.coinless($0).sum, BillTotals.coinless($0).whose] } == (c["coinless"]?.items ?? []).map { $0.items?.compactMap(\.text) ?? [] }, "\(id)")
        }
    }

    @Test func anAmountIsReadInCentsOrNotAtAll() {
        #expect(BillTotals.cents("1,250.00") == 125_000); #expect(BillTotals.cents("84.5") == 8_450); #expect(BillTotals.cents("12") == 1_200)
        #expect(BillTotals.cents("12.345") == nil); #expect(BillTotals.cents("") == nil); #expect(BillTotals.cents("ca. 12") == nil)
    }
}
