import Foundation
import Testing
@testable import Caboose

/// What an answer about one bill of a company does to its others, by bills-vendor.json. The same as `BillVendorTest` of the Android app.
@MainActor struct BillVendorTests {
    private let zone = TimeZone(identifier: "UTC")!, all: JSON, today: Day
    init() throws { all = try vectors("bills-vendor"); today = Day(all["today"]?.text ?? "")! }
    private func s(_ o: JSON?, _ k: String) -> String { o?[k]?.text ?? "" }
    private func bill(_ answer: String, _ over: [JSON.Field]) throws -> FolderBill.Info {
        var f = [String: JSON]()
        for x in (all["base"]?.fields ?? []) + (all["doubts"]?[answer]?.fields ?? []) + over { f[x.key] = x.value }
        return try JSONDecoder().decode(FolderBill.Info.self, from: Data(JSON.object(f.map { JSON.Field($0.key, $0.value) }).encoded.utf8))
    }
    private func at(_ n: Int) -> Date { Moment(today.plus(days: -5), 0).date(zone).addingTimeInterval(Double(n) / 1000) }
    private func step(_ n: Int, _ i: FolderBill.Info) -> FolderEntry {
        var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(i), quote: "Total", mail: n, at: at(n))
        e.id = n; e.yours = true; e.due = i.due; e.plan = FolderBill.write(i)
        return e
    }
    private func mail(_ n: Int, _ text: String) -> FolderMail {
        var m = FolderMail(id: n, box: 1, uid: n, sender: "bill@energy.example", name: "", subject: "Bill", at: at(n), text: text, place: .inside)
        m.read = true
        return m
    }
    /// The word of the person about `e`, as the folder keeps it.
    private func told(_ e: FolderEntry, _ a: String, alone: Bool = false) -> [FolderEntry] {
        var x = a == "paid" ? e : BillVendor.told(e, a)
        if alone, var i = FolderBill.of(x) { i.alone = true; x.plan = FolderBill.write(i) }
        guard a == "paid" else { return [x] }
        return [x, FolderEntry(id: e.id + 1000, kind: .event, label: FolderEntry.done, words: FolderState.did(BillVendor.free(e).words), quote: "Done", mail: 0, message: UUID(uuidString: "00000000-0000-0000-0000-000000000001"), at: at(2000), fix: .mine, fixed: at(2000),
                               plan: #"{"how":"you","undated":true,"step":\#(e.id)}"#)]
    }
    private func follow(_ mails: [FolderMail], _ l: [FolderEntry]) -> [FolderEntry] { BillVendor.follow(mails, l, zone: zone, today: today) }
    private func back(_ mails: [FolderMail], _ l: [FolderEntry], _ id: Int) -> [FolderEntry] { follow(mails, BillVendor.back(l, id)) }

    @Test func anAnswerCountsForTheNextBillOfTheCompanyOrItAsksAgain() throws {
        let rows = try #require(all["rows"]?.items)
        #expect(rows.count >= 40)
        for r in rows {
            let id = s(r, "id"), a = s(r, "answer"), expect = r["expect"]?.flag == true, said = r["said"]?.fields ?? []
            let one = step(1, try bill(a, said.filter { $0.key != "alone" })), two = step(2, try bill(a, r["next"]?.fields ?? []))
            let mails = [mail(1, s(all, "text")), mail(2, r["text"]?.text ?? s(all, "text"))]
            let before = told(one, a, alone: said.contains { $0.key == "alone" }) + [two], after = follow(mails, before), other = try #require(after.first { $0.id == 2 })
            #expect(FolderBill.of(other)?.follows == (expect ? a : ""), "\(id)")
            // What the person answered about is not touched, nor is a bill that does not follow.
            #expect(before.filter { $0.id != 2 || !expect } == after.filter { $0.id != 2 || !expect }, "\(id)")
            if expect {
                let c = BillCases.of(FolderState(mails, after, zone: zone, today: today), zone: zone, today: today).first { $0.id == 2 }
                #expect(c.flatMap(BillsPage.need) == nil && (c == nil) == (a == BillVendor.nothing) && (c?.open == true) == (a == BillVendor.noDay), "\(id)")
                #expect(BillVendor.others(after, 1, today: today)?.count == 1 && follow(mails, after) == after && c?.state.contains("mail") != true, "\(id)")
                let l = back(mails, after, 2)
                #expect(l.first { $0.id == 2 } == two && l.first { $0.id == 1 }.flatMap(FolderBill.of).map(BillVendor.answer) == a, "\(id)")
                #expect(back(mails, after, 1) == [one, two], "\(id)")
            } else { #expect(BillVendor.free(other) == two, "\(id)") }
            // Without the answer everything is as it was.
            #expect(follow(mails, after.filter { $0.id <= 2 }.map { $0.id == 1 ? one : $0 }) == [one, two], "\(id)")
        }
    }

    @Test func theReceiptSaysForHowManyOthersItCounts() throws {
        for r in try #require(all["receipts"]?.items) { #expect(BillVendor.receipt(s(r, "said"), r["others"]?.items?.compactMap(\.text), "Riverside Energy") == s(r, "text")) }
    }

    private struct Dice {
        var n: Int
        mutating func of(_ most: Int) -> Int { n = (n &* 1_103_515_245 &+ 12_345) & 0x7fff_ffff; return (n >> 8) % most }
        mutating func one<T>(_ l: [T]) -> T { l[of(l.count)] }
        mutating func mixed<T>(_ l: [T]) -> [T] { var o = l; for i in stride(from: o.count - 1, to: 0, by: -1) { o.swapAt(i, of(i + 1)) }; return o }
    }

    @Test func anyAnswersPapersAndOrderOfArrivalGiveTheSameBillsAndNoneThatHasAnotherReasonToBePaidOrHidden() throws {
        let asks = [BillVendor.noDay, BillVendor.taken, BillVendor.nothing]
        var followed = 0
        for seed in 1...400 {
            var d = Dice(n: seed * 7_919), bills: [Int: (i: FolderBill.Info, a: String)] = [:]
            let ids = Array(1...(4 + d.of(5))), two = [d.one(asks), d.one(asks)]
            for n in ids {
                let a = d.one(two)
                var over = [JSON.Field("payee", .string(d.one(["Riverside Energy", "Riverside Energy", "Riverside Energy", "Riverside Energy", "Quill Books", ""]))), JSON.Field("account", .string(d.one(["", "", "", "DE89370400440532013000", "FR1420041010050500013M02606"]))), JSON.Field("number", .string("N-\(n)")), JSON.Field("amount", .string(d.one(["\(20 + n).00", "\(20 + n).00", "\(20 + n).00", "240.00"]))), JSON.Field("paperWord", .string(d.one(["Credit note", "Credit note", "Credit note", ""])))]
                over += [JSON.Field("kind", .string(d.one(["", "", "", "reminder"]))), JSON.Field("section", .string(d.one(["subscriptions", "subscriptions", "subscriptions", "subscriptions", "medical", ""]))), JSON.Field("due", .string(a == BillVendor.noDay ? d.one(["", "", "2027-01-10"]) : ""))]
                var i = try bill(a, over)
                if d.of(5) == 0 { i.money = "open" }
                i.join = BillJoin.new; bills[n] = (i, a)
            }
            let mails = ids.map { mail($0, "\(bills[$0]!.i.payee)\nInvoice\nTotal \(bills[$0]!.i.amount) EUR") }, steps = ids.map { step($0, bills[$0]!.i) }
            let said = ids.filter { BillVendor.asks(bills[$0]!.i) == bills[$0]!.a && d.of(3) == 0 }
            func whole(_ gone: Int = 0) -> [FolderEntry] { follow(mails, steps.flatMap { said.contains($0.id) && $0.id != gone ? told($0, bills[$0.id]!.a) : [$0] }) }
            func answered(_ l: [FolderEntry], _ n: Int) -> [FolderEntry] { follow(mails, l.filter { $0.id != n } + told(l.first { $0.id == n }!, bills[n]!.a)) }
            func sorted(_ l: [FolderEntry]) -> [FolderEntry] { l.sorted { $0.id < $1.id } }
            let end = whole()
            // Bill by bill and answer by answer, in another order, with a look at the others after each.
            var now: [FolderEntry] = [], late: [Int] = []
            for n in d.mixed(ids) {
                now = follow(mails, now + [steps[n - 1]])
                if said.contains(n) { if d.of(2) == 0 { late.append(n) } else { now = answered(now, n) } }
            }
            for n in d.mixed(late) { now = answered(now, n) }
            #expect(sorted(end) == sorted(now), "seed \(seed)")
            for e in end where e.id <= ids.count {
                let (i, a) = bills[e.id]!, x = try #require(FolderBill.of(e))
                if x.follows.isEmpty { if !said.contains(e.id) { #expect(e == steps[e.id - 1], "seed \(seed)") }; continue }
                followed += 1
                let from = said.map { bills[$0]! }.filter { $0.a == a && $0.i.payee == i.payee && $0.i.kind.isEmpty }.map(\.i)
                #expect(x.follows == a && !said.contains(e.id) && !from.isEmpty && !i.payee.isEmpty && i.kind.isEmpty && i.due.isEmpty && (a == BillVendor.noDay || i.account.isEmpty || from.contains { $0.account == i.account }), "seed \(seed)")
                if a != BillVendor.noDay { #expect(try bill(a, []).money == i.money, "seed \(seed)") }
                if a == BillVendor.nothing { #expect(!["medical", ""].contains(i.section) && !i.paperWord.isEmpty, "seed \(seed)") }
                if a == BillVendor.taken { #expect(from.contains { BillTotals.cents(i.amount)! <= 2 * BillTotals.cents($0.amount)! }, "seed \(seed)") }
                #expect(BillVendor.free(e) == steps[e.id - 1], "seed \(seed)")
            }
            // Each answer taken away again, with Undo, leaves what the others say, and the last one leaves nothing.
            for n in said { #expect(whole(n) == follow(mails, end.filter { $0.id != n + 1000 }.map { $0.id == n ? steps[n - 1] : $0 }), "seed \(seed)") }
            #expect(follow(mails, end.filter { $0.id <= ids.count }.map { said.contains($0.id) ? steps[$0.id - 1] : $0 }) == steps, "seed \(seed)")
        }
        #expect(followed > 100)
    }

    private func one(_ o: JSON?) throws -> FolderBill.Info { try JSONDecoder().decode(FolderBill.Info.self, from: Data((o ?? .object([])).encoded.utf8)) }

    @Test func whatThePersonCalledNoBillStaysOutWhenItComesOnceMoreAndTheBillOfAnotherMonthDoesNot() throws {
        let rows = try #require(all["again"]?.items)
        #expect(rows.count >= 15)
        for r in rows {
            let id = s(r, "id"), expect = r["expect"]?.flag == true, said = step(1, try one(r["said"]))
            var next = step(2, try one(r["next"]))
            if r["sameDay"] == nil { next.at += Double(r["apart"]?.count ?? 2) * 86_400 }
            let mails = [mail(1, "Total"), mail(2, "Total")], after = follow(mails, [BillVendor.told(said, BillVendor.noBill), next]), x = try #require(after.first { $0.id == 2 })
            #expect(x.gone == expect && FolderBill.of(x)?.follows == (expect ? BillVendor.noBill : "") && follow(mails, after) == after && BillVendor.free(x) == next, "\(id)")
            // Taken back on the first one both are bills again, and on the second it alone is.
            #expect(back(mails, after, 1) == [said, next], "\(id)")
            if expect { let l = back(mails, after, 2); #expect(l.first { $0.id == 2 } == next && l.first { $0.id == 1 }?.gone == true, "\(id)") }
        }
    }

    @Test func twoPaidBillsOfNearlyOneNameMayBeOneWhicheverCameFirst() throws {
        let rows = try #require(all["twice"]?.items)
        #expect(rows.count >= 9)
        for r in rows {
            let a = try one(r["a"]), b = try one(r["b"]), expect = r["expect"]?.flag == true
            #expect(BillJoin.twice(a, b) == expect && BillJoin.twice(b, a) == expect, "\(s(r, "id"))")
        }
    }
}
