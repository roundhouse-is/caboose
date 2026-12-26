import Foundation
import Testing
@testable import Caboose

/// Every three papers of one bill in every order, with and without its number, and what the person says after each of them: rows made from `three` in
/// bills-pairs.json. An ordinary run does every two papers in every order, with all that the person can say, and after half of these rows one third
/// paper, another each time. No row names its outcome. The same things hold in all of them, see `broken`. The same as `BillThreeTest` of the Android app.
@MainActor final class BillThreeTests {
    private let zone = TimeZone(identifier: "UTC")!, today = Day("2026-12-22")!
    private var time = When.date("2026-12-15T10:00:00Z")!, count = 0, step = 1, wrong: [String: [String]] = [:]
    private var work: FolderWork!, folder: Folder!

    /// The person said at `at` that the bill of the step `step` is paid.
    private struct Word { let step: Int, at: Date }

    /// A folder after some steps, with what the person said in it. `apart` are the papers that they said are not one bill, `answered` those that a question they answered was about.
    private struct Row {
        let mails: [FolderMail], entries: [FolderEntry], time: Date, name: String
        var words: [Word] = [], apart: Set<Set<Int>> = [], answered: Set<Int> = [], said = 0
        let bills: [(FolderEntry, FolderBill.Info)], cases: [BillCase], asking: [Int: Int], shown: Set<Set<Int>>
        @MainActor init(_ mails: [FolderMail], _ entries: [FolderEntry], _ time: Date, _ name: String, zone: TimeZone, today: Day) {
            self.mails = mails; self.entries = entries; self.time = time; self.name = name
            let state = FolderState(mails, entries, zone: zone, today: today), bills = state.bills, ids = Set(bills.map(\.0.id)), cases = BillCases.of(state, zone: zone, today: today)
            self.bills = bills; self.cases = cases
            asking = Dictionary(uniqueKeysWithValues: bills.filter { $0.1.join == BillJoin.ask && ids.contains($0.1.ask) }.map { ($0.0.id, $0.1.ask) })
            shown = Set(cases.compactMap(\.compare).map { q in Set([q.here.step, q.there.step].map { s in cases.first { $0.papers.contains { $0.step == s } }!.id }) })
        }
        func holder(_ step: Int) -> BillCase { cases.first { $0.papers.contains { $0.step == step } }! }
        var text: String {
            cases.sorted { $0.id < $1.id }.map { "\($0.info.amount)\($0.info.account == "DE02120300000000202051" ? " to the other account" : "") \($0.state)\($0.compare == nil ? "" : ", asked")\($0.again.isEmpty ? "" : ", again")" }.joined(separator: " + ")
        }
    }

    private func next(_ r: Row, _ name: String, _ change: () async -> Void) async -> Row {
        time = r.time + 86_400; folder.mails = r.mails; folder.entries = r.entries
        await change()
        var out = Row(folder.mails, folder.entries, time, r.name.isEmpty ? name : "\(r.name) > \(name)", zone: zone, today: today)
        out.words = r.words; out.apart = r.apart; out.answered = r.answered; out.said = r.said
        return out
    }
    private func put(_ r: Row, _ what: String, _ paper: FolderBill.Info, numbered: Bool, before: Bool) async -> Row {
        await next(r, what + (numbered ? "" : " without a number")) {
            var i = paper
            if !numbered { i.number = "" }
            if before, let first = r.bills.first { i.join = BillJoin.same; i.into = first.0.id; i.rule = 1 }
            var m = FolderMail(); m.id = folder.numbered(); m.subject = "Scan"; m.text = "Bill"; m.at = time; m.place = .inside; m.read = true; m.paper = .camera
            folder.mails.append(m)
            var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(i), quote: "Bill", mail: m.id, at: time)
            e.id = folder.numbered(); e.yours = true; e.due = i.due; e.plan = FolderBill.write(i)
            folder.entries.append(e)
            await work.joinBills(folder.id)
        }
    }
    /// What the person can say now, each as the row after it.
    private func says(_ r: Row, before: Bool) async -> [Row] {
        var out: [Row] = []
        if let asked = r.cases.lazy.compactMap(\.compare).first {
            let a = r.holder(asked.here.step).papers.map(\.step), b = r.holder(asked.there.step).papers.map(\.step)
            for same in [true, false] {
                var kept = false
                var n = await next(r, same ? "same bill" : "not the same") { kept = !work.joinBill(folder, step: asked.step, same: same, other: asked.there.step).isEmpty }
                if !same { n.apart.formUnion(a.flatMap { x in b.map { Set([x, $0]) } }) }
                n.answered.formUnion(a + b); n.said += 1
                if !kept { bad("an answer is kept", n) }
                out.append(n)
            }
        }
        // An earlier version named the paper that came last, and let the person mark an older one too.
        let open = before ? r.cases.contains(where: \.open) ? r.bills.map(\.0.id) : [] : r.cases.filter(\.open).map(\.id).sorted()
        for (i, step) in (open.count > 1 ? [open[open.count - 1], open[0]] : open).enumerated() {
            var n = await next(r, i == 0 ? "I paid it" : "I paid the first") {
                let words = FolderState.did(r.bills.first { $0.0.id == step }!.0.words), plan = BillMail.writePaid(BillMail.PaidProof(step: step))
                folder.entries.append(FolderEntry(id: folder.numbered(), kind: .event, label: FolderEntry.done, words: words, quote: "Done", mail: 0, message: UUID(), at: time, fix: .mine, fixed: time, plan: plan))
            }
            n.words.append(Word(step: step, at: time)); n.said += 1
            out.append(n)
        }
        return out
    }

    private func bad(_ rule: String, _ r: Row) { wrong[rule, default: []].append("\(r.name)\n    \(r.text)") }
    private func covers(_ a: FolderBill.Info, _ b: FolderBill.Info) -> Bool { BillTotals.cents(a.amount)! >= BillTotals.cents(b.amount)! }
    /// Days from the day `a` to the day `b`, 0 when one is not known.
    private func days(_ a: String, _ b: String) -> Int { Day(a).flatMap { x in Day(b).map { x.days(to: $0) } } ?? 0 }
    private func number(_ a: FolderBill.Info, _ b: FolderBill.Info) -> Bool { !a.number.isEmpty && a.number == b.number }
    private func into(_ c: BillCase) -> String { BillJoin.payInto(c.info) }
    /// The accounts on the papers of a bill, also of a paid one, whose receipt names none.
    private func named(_ c: BillCase) -> [String] { c.papers.map { BillJoin.payInto($0.info) }.filter { !$0.isEmpty } }
    private func other(_ c: BillCase, _ o: BillCase) -> Bool { !into(c).isEmpty && !named(o).isEmpty && !named(o).contains(into(c)) }

    /// Notes each rule that `r` breaks, which came after `last`. A paid bill never asks for its money without a question. Two papers with one number never
    /// both stand to pay without one. A question goes away only by an answer. No bill is to be paid into an account that differs from that of another
    /// paper with its number, before the person was asked, and then the page says that it is new.
    private func broken(_ r: Row, _ last: Row?, before: Bool) {
        count += 1
        let open = r.cases.filter { $0.open && !$0.unknown }
        func settled(_ p: CasePaper) -> Bool { BillPaper.settled.contains(p.info.paper) }
        func said(_ a: BillCase, _ b: BillCase) -> Bool { a.papers.contains { x in b.papers.contains { r.apart.contains([x.step, $0.step]) } } }
        func month(_ a: BillCase, _ b: BillCase) -> Bool { abs(days(a.info.due, b.info.due)) < 21 }
        // Who said that the number stands on the bills of two months said it of the others too.
        func apart(_ a: BillCase, _ b: BillCase) -> Bool { said(a, b) || !month(a, b) && open.contains { o in said(a, o) && !month(a, o) || said(b, o) && !month(b, o) } }
        func asked(_ c: BillCase) -> Bool { r.shown.contains { $0.contains(c.id) } || !c.again.isEmpty }
        for c in open where !asked(c) {
            // What its paper asks for, whatever was paid of it.
            let now = c.papers.first { $0.step == c.id }!.info
            func proves(_ from: BillCase, _ i: FolderBill.Info) -> Bool {
                let next = from.id == c.id && from.papers.contains { !settled($0) && days($0.info.due, now.due) >= 21 }
                if BillPaper.settled.contains(i.paper), !apart(from, c), days(i.paid, now.due) < 28, !next, from.id == c.id || !asked(from), number(i, now) { return covers(i, now) }
                guard BillPaper.settled.contains(i.paper), !apart(from, c), days(i.paid, now.due) < 28, !next, from.id == c.id || !asked(from) else { return false }
                return (i.number.isEmpty || now.number.isEmpty) && i.amount == now.amount && now.due < today.iso && !now.apart && (from.id == c.id || from.papers.allSatisfy(settled))
            }
            let proof = r.cases.contains { from in from.papers.contains { proves(from, $0.info) } }
            let word = r.words.contains { w in
                let from = r.holder(w.step), i = from.papers.first { $0.step == w.step }!.info
                return (from.id == c.id || number(i, now) && !apart(from, c) && !asked(from)) && covers(i, now) && days(i.due, now.due) < 28
            }
            if proof || word { bad("a paid bill asks for no money without a question", r) }
        }
        for (n, a) in open.enumerated() { for b in open.dropFirst(n + 1) where !apart(a, b) && !asked(a) && !asked(b) && a.papers.contains(where: { x in !settled(x) && b.papers.contains { !settled($0) && number(x.info, $0.info) } }) {
            bad("two papers of one number do not both stand to pay without a question", r)
        } }
        for c in r.cases where !c.open && !c.settledByPaper {
            // All its parts have a paper: each payment once, none of a month before.
            let parts = c.papers.map(\.info).filter { BillPaper.settled.contains($0.paper) && days($0.paid, c.info.due) < 28 }.reduce(into: [String: Int]()) { $0[$1.amount] = BillTotals.cents($1.amount) }.values.reduce(0, +)
            if parts < BillTotals.cents(c.info.amount)!, !r.words.contains(where: { w in c.papers.first { $0.step == w.step }.map { covers($0.info, c.info) && abs(days($0.info.due, c.info.due)) < 28 } ?? false }) { bad("what paid one bill pays none for more or of another month", r) }
        }
        let lost = r.asking.contains { from, to in let s = Set([r.holder(from).id, r.holder(to).id]); return s.count == 2 && !r.shown.contains(s) }
        if lost || last.map({ l in l.said == r.said && l.asking.keys.contains { r.asking[$0] == nil } }) ?? false { bad("a question goes away only by an answer", r) }
        // An account that another paper of the bill does not name is asked about, and said after the answer. The papers of a paid bill count too.
        func pays(_ c: BillCase) -> Bool { !BillsPage.ways(c).isEmpty }
        for (from, to) in r.asking { for (a, b) in [(from, to), (to, from)] {
            let c = r.holder(a), o = r.holder(b)
            if c.id != o.id, c.open, other(c, o), pays(c) { bad("no way to pay while the account is asked about", r) }
        } }
        for c in r.cases where c.open && !into(c).isEmpty {
            if named(c).contains(where: { $0 != into(c) }) == c.newAccount.isEmpty { bad("the bill says that its papers name two accounts", r) }
            if c.newAccount.hasPrefix("New account"), named(c).first == into(c) { bad("the first account of a bill is not called new", r) }
        }
        // Who answered about a bill with this account has seen it.
        let seen = r.cases.flatMap(\.papers).filter { r.answered.contains($0.step) }.map { BillJoin.payInto($0.info) }
        if !before { for c in open where pays(c) && !seen.contains(into(c)) {
            if r.cases.contains(where: { o in o.id != c.id && other(c, o) && o.papers.contains { number($0.info, c.info) } }) { bad("no other account without a question", r) }
        } }
        if !before { for c in open where !into(c).isEmpty && !seen.contains(into(c)) && named(c).contains(where: { $0 != into(c) }) { bad("no paper with another account joins a bill without a question", r) } }
        // Two accounts that the person told apart are not held against each other once more.
        let accounts = Dictionary(uniqueKeysWithValues: r.bills.map { ($0.0.id, BillJoin.payInto($0.1)) }), told = Set(r.apart.map { Set($0.map { accounts[$0] ?? "" }) })
        for c in r.cases where c.held?.accounts == false {
            if !r.cases.contains(where: { o in o.id != c.id && o.papers.contains { number($0.info, c.info) } && named(o).contains { $0 != into(c) && !told.contains([$0, into(c)]) } }) { bad("no account waits for an answer that the person gave", r) }
        }
    }

    private func grow(_ r: Row, _ kinds: [(String, FolderBill.Info)], _ numbers: ArraySlice<Bool>, place: Int = 0, answers: Int, before: Bool) async {
        let said = r.said < answers ? await says(r, before: before) : []
        for s in said { broken(s, r, before: before) }
        guard let numbered = numbers.first else { return }
        for (n, from) in ([r] + said).enumerated() { for (k, (what, paper)) in kinds.enumerated() where numbers.count > 1 || (k + n + place) % step == 0 {
            let next = await put(from, what, paper, numbered: numbered, before: before)
            broken(next, from, before: before)
            await grow(next, kinds, numbers.dropFirst(), place: place * 3 + k, answers: answers, before: before)
        } }
    }

    @Test func whateverThreePapersOfABillComeAndWhateverThePersonSaysAPaidBillAsksForNoMoneyAndNoQuestionGetsLost() async throws {
        let data = try vectors("bills-pairs"), three = try #require(data["three"]), answers = (three["answers"]?.items ?? []).compactMap(\.count)
        step = every(three)
        let kinds = try (three["papers"]?.items ?? []).compactMap(\.text).map { ($0, try JSONDecoder().decode(FolderBill.Info.self, from: Data(try #require(data["papers"]?[$0]).encoded.utf8))) }
        let mail = MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") })
        work = FolderWork(store: try .temporary(), mail: mail, model: { FolderModel(room: 4_000) { _, _ in "" } }, now: { [unowned self] in time }, zone: zone, language: "English")
        folder = work.startBills()
        let start = time
        func empty(_ name: String) -> Row { Row([], [], start, name, zone: zone, today: today) }
        for (numbers, answers) in zip(three["numbers"]?.items ?? [], answers) { await grow(empty(""), kinds, (numbers.items ?? []).map { $0.flag ?? false }[...], answers: answers, before: false) }
        await grow(empty("joined before"), kinds, [true, true, true], answers: 1, before: true)
        #expect(wrong.isEmpty, "\(wrong.map { "\($0.key): \($0.value.count) rows\n" + $0.value.sorted { $0.count < $1.count }.prefix(20).joined(separator: "\n") }.joined(separator: "\n"))")
        #expect(count == three[step == 1 ? "rows" : "some"]?.count, "\(count) rows")
    }
}
