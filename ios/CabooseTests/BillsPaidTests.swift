import Foundation
import Testing
@testable import Caboose

/// The brief's example, from the cases under `paidCases` in bills-mail.json: a direct debit, receipt papers and an invoice
/// with its receipt. Each payment is one case, with its state, and a receipt that paid an invoice is no second row.
/// The join is decided by `BillJoin.match`, never set by hand. The same as `BillsPaidTest` of the Android app.
@MainActor struct BillsPaidTests {
    private let zone = TimeZone(identifier: "UTC")!

    @Test func eachPaymentIsOneCaseWithItsState() throws {
        let doc = try vectors("bills-mail")
        for c in doc["paidCases"]?.items ?? [] {
            let id = c["id"]?.text ?? "", today = try #require(Day(c["today"]?.text ?? ""))
            let papers = (c["bills"]?.items ?? []).map { x -> FolderMail in
                var m = FolderMail(); m.id = x["id"]?.count ?? 0; m.subject = "Paper"; m.text = "Paper"; m.at = Date(milliseconds: m.id); m.place = .inside; m.read = true; m.paper = .shared
                return m
            }
            var known: [(FolderEntry, FolderBill.Info)] = []
            var steps: [FolderEntry] = []
            for x in c["bills"]?.items ?? [] {
                let n = x["id"]?.count ?? 0
                var info = FolderBill.Info(payee: x["payee"]?.text ?? "", amount: x["amount"]?.text ?? "", currency: x["currency"]?.text ?? "", due: x["due"]?.text ?? "")
                info.number = x["number"]?.text ?? ""
                info.paper = x["paper"]?.text ?? ""
                info.paid = x["paid"]?.text ?? ""
                switch BillJoin.match(info, BillJoin.groups(known)) {
                case .same(let head, let rule): info.join = BillJoin.same; info.into = head; info.rule = rule
                case .ask(let head, let rule): info.join = BillJoin.ask; info.ask = head; info.rule = rule
                case .none: info.join = BillJoin.new
                }
                var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(info), quote: "Paper", mail: n, at: Date(milliseconds: n))
                e.id = n; e.yours = true; e.due = info.due; e.plan = FolderBill.write(info)
                known.append((e, info)); steps.append(e)
            }
            let state = FolderState(papers, FolderState.settle(steps, papers, zone: zone, sameTask: { _, _ in true }), zone: zone)
            let cases = BillCases.of(state, zone: zone, today: today)
            let rows = BillCases.order(cases).map { k in [String(k.id), k.name, k.amount, k.payBy, k.state, k.lamp.rawValue] }
            let want = (c["rows"]?.items ?? []).map { x in [x["id"]?.count.map(String.init) ?? "", x["name"]?.text ?? "", x["amount"]?.text ?? "", x["payBy"]?.text ?? "", x["state"]?.text ?? "", x["lamp"]?.text ?? ""] }
            #expect(rows == want, "\(id)")
            #expect(BillCases.next(cases, 3).map(\.id) == (c["next"]?.items ?? []).compactMap(\.count), "\(id)")
        }
    }
}
