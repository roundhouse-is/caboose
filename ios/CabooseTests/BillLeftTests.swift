import Foundation
import Testing
@testable import Caboose

/// What is left of a bill, whatever was paid of it and however that became known: rows made from `left` in bills-pairs.json, which Android makes
/// too. An ordinary run does one row of `every`, spread over all of them. The same as `BillLeftTest`.
@MainActor struct BillLeftTests {
    private let zone = TimeZone(identifier: "UTC")!, today = Day("2026-12-31")!
    /// A reminder before the payment `at`, or after the last one, that knows the payments `knows` and adds `fee`.
    private struct Asks { let at: Int, knows: Set<Int>, fee: Int }
    private let papers = ["receipt": "part", "debit": "debit of 50", "paid invoice": "invoice paid for 50", "credit": "credit for 20", "dollars": "part of 20 in dollars"]

    private func paper(_ k: String, _ data: JSON) throws -> FolderBill.Info { try JSONDecoder().decode(FolderBill.Info.self, from: Data(try #require(data["papers"]?[k]).encoded.utf8)) }

    /// What is wrong in the row of the payments `sums`, each known in its way of `ways`.
    private func wrong(_ sums: [Int], _ ways: [String], _ asks: Asks?, _ whole: Int, _ kinds: [String: FolderBill.Info], _ store: Store) async -> String? {
        var at = When.date("2026-12-15T10:00:00Z")!, name = "", known = Set<Int>(), fee = 0, bill = 0, reminded = false
        /// What a reminder asks for again: the debit failed, or the credit note is not taken off.
        var again = Set<Int>()
        let w = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }), model: { FolderModel(room: 4_000) { _, _ in "" } }, now: { at }, zone: zone, language: "English")
        let f = w.startBills(); f.mails = []; f.entries = []
        func cases() -> [BillCase] { BillCases.of(FolderState(f.mails, f.entries, zone: zone, today: today), zone: zone, today: today) }
        func own() -> BillCase { cases().first { $0.papers.contains { $0.step == bill } }! }
        func put(_ i: FolderBill.Info) async -> Int {
            at += 86_400
            var m = FolderMail(); m.id = f.numbered(); m.subject = "Scan"; m.text = "Bill"; m.at = at; m.place = .inside; m.read = true; m.paper = .camera
            f.mails.append(m)
            var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(i), quote: "Bill", mail: m.id, at: at)
            e.id = f.numbered(); e.yours = true; e.due = i.due; e.plan = FolderBill.write(i)
            f.entries.append(e); await w.joinBills(f.id)
            return e.id
        }
        /// True when nothing is asked any more.
        func answer() -> Bool {
            for _ in 0..<4 {
                guard let q = cases().lazy.compactMap(\.compare).first else { return true }
                at += 60; w.joinBill(f, step: q.step, same: true, other: q.there.step)
            }
            return !cases().contains { $0.compare != nil }
        }
        func pay(_ n: Int, _ way: String) async {
            name += ", \(way) \(sums[n])"
            var i = kinds[papers[way]!]!; i.amount = BillJoin.money(sums[n])
            // Before the reminder came, or long after it.
            if !i.paid.isEmpty { i.paid = asks.map { n >= $0.at } == true ? "2026-12-2\(n + 7)" : "2026-12-0\(n + 1)" }
            _ = await put(i); if way != "dollars" { known.insert(n) }
        }
        /// Whether the word took: the whole of what is left is no part.
        func tell(_ n: Int) -> Bool {
            name += ", told \(sums[n])"; at += 86_400
            guard w.partBill(f, step: own().id, amount: BillJoin.money(sums[n])) != nil else { return false }
            known.insert(n); return true
        }
        /// The row so far is as it should be. What only the reminder knows, and what a paper of the same sum may be of, may leave more open and never less.
        func check() -> String? {
            let c = own(), sure = reminded ? known.union(asks!.knows) : known, total = whole + fee, want = max(0, total - sure.subtracting(again).reduce(0) { $0 + sums[$1] })
            let left = c.open ? BillTotals.cents(c.info.amount)! : 0
            let twin = Set(sums).count < sums.count && Set(ways) != ["receipt"] && Set(ways) != ["paid invoice"] || !sure.subtracting(known).isEmpty
            return left == want || twin && left >= want && left <= total ? nil : "bill \(whole)\(name): \(left) is left, and it should be \(want)"
        }
        let endless = " and the questions do not end"
        bill = await put({ var i = kinds["invoice"]!; i.amount = BillJoin.money(whole); return i }())
        for n in 0...sums.count {
            if let a = asks, a.at == n {
                let sum = whole + a.fee - a.knows.reduce(0) { $0 + sums[$1] }
                if sum <= 0 { return nil }
                name += ", reminder \(sum) that knows \(a.knows.sorted().map { sums[$0] })\(a.fee == 0 ? "" : " with a fee")"
                again = known.filter { !a.knows.contains($0) && ["debit", "credit"].contains(ways[$0]) }
                var r = kinds["reminder"]!; r.amount = BillJoin.money(sum); if a.fee == 0 { r.lines = [] }
                _ = await put(r); fee = a.fee; reminded = true
                if !answer() { return name + endless }
                if let s = check() { return s }
            }
            if n == sums.count { break }
            let way = ways[n]
            // A credit note for all that is left says it itself, and is asked about as one.
            if way == "credit", sums[n] >= BillTotals.cents(own().papers.last { !BillPaper.settled.contains($0.info.paper) && $0.info.noPay.isEmpty }!.info.amount)! { return nil }
            switch way {
            case "at the end": break
            case "receipt, told": await pay(n, "receipt"); if !tell(n) { return nil }
            case _ where way.hasPrefix("told"): if !tell(n) { return nil }; if way == "told, receipt" { await pay(n, "receipt") }
            default: await pay(n, way)
            }
            if !answer() { return name + endless }
            if let s = check() { return s }
        }
        for n in sums.indices where ways[n].hasSuffix("at the end") {
            await pay(n, "receipt")
            if !answer() { return name + endless }
            if let s = check() { return s }
        }
        return nil
    }

    @Test func eachPartOfABillCountsOnceAndNothingIsPaidWhileSomethingIsLeft() async throws {
        let data = try vectors("bills-pairs"), rule = try #require(data["left"]), store = try Store.temporary()
        func number(_ k: String) -> Int { rule[k]?.double.map { Int($0) } ?? 0 }
        func names(_ k: String) -> [String] { rule[k]?.items?.compactMap(\.text) ?? [] }
        let kinds = Dictionary(uniqueKeysWithValues: try (Array(papers.values) + ["invoice", "reminder"]).map { ($0, try paper($0, data)) })
        let step = every(rule)
        var count = 0, out: [String] = []
        for l in try #require(rule["sums"]?.items) {
            let sums = l.items?.compactMap(\.double).map { Int($0) } ?? [], all = names(sums.count < 3 ? "ways" : "few")
            var rows: [[String]] = [[]]
            for _ in sums { rows = rows.flatMap { r in all.map { r + [$0] } } }
            for ways in rows {
                var asks: [Asks?] = [nil]
                for at in 0...sums.count { for bits in 0..<(1 << at) {
                    let knows = Set((0..<at).filter { bits >> $0 & 1 == 1 })
                    if !knows.contains(where: { ways[$0] == "dollars" }) { for fee in [0, number("fee")] { asks.append(Asks(at: at, knows: knows, fee: fee)) } }
                } }
                for a in asks { count += 1; if count % step == 0, let s = await wrong(sums, ways, a, number("bill"), kinds, store) { out.append(s) } }
            }
        }
        #expect(out.isEmpty, "\(out.count) of \(count): \(out.sorted { $0.count < $1.count }.prefix(12).joined(separator: "\n"))")
        #expect(count == number("rows"))
    }

    @Test func theCardOfABillTakesTheSumThatIsToPayNowAndNobodyIsSaidToHaveTypedIt() throws {
        let info = try paper("invoice", try vectors("bills-pairs"))
        func bill(_ sum: String, _ rest: BillJoin.Rest?) -> BillCase { var i = info; i.amount = sum; var c = BillCases.case(1, i, paid: nil, today: today, open: true); c.rest = rest; return c }
        let part = bill("34.00", .init(paid: [.init(cents: 5000, day: "2026-12-02", at: 1, step: 0)], total: 8400)), whole = bill("84.00", nil)
        var card = BillsPage.details(info); card.left = .now
        #expect(BillsPage.changed(whole, "84.00", left: false) == nil && BillsPage.changed(nil, "34.00", left: true) == nil)
        let left = try #require(BillsPage.changed(part, card.amount.value, left: false))
        #expect(left.line == "50.00 of 84.00 paid, 34.00 EUR left." && left.left)
        let less = card.left(BillsPage.details(part.info), rest: left.left)
        #expect(less.amount.value == "34.00" && less.rest == true && less.left == nil && BillWords.mark(less.amount.mark) == nil)
        #expect(BillsPage.changed(part, less.amount.value, left: less.rest == true) == nil)
        // The part was taken back, so who pays the sum of this card does not pay the bill.
        let back = try #require(BillsPage.changed(whole, less.amount.value, left: less.rest == true))
        #expect(back.line == "The part you paid was taken back, so 84.00 EUR is to pay." && !back.left)
        let again = less.left(BillsPage.details(whole.info), rest: back.left)
        #expect(again.amount.value == "84.00" && again.rest == false)
        let made = BillsPage.details(info).with(BillsPage.said(part))
        #expect(made.rest == true && BillWords.mark(made.amount.mark) == nil, "a card made on the page")
        var typed = less; typed.setAmount("34.00", mark: .typed)
        #expect(BillsPage.changed(whole, "34.00", left: typed.rest == true) == nil, "a sum that the person typed")
    }
}
