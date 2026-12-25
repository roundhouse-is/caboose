import Foundation
import Testing
@testable import Caboose

/// Reminders join their invoice as the cases under `join` in bills.json say: the reading of a paper, the matching table, the cases and row 5.
/// The same as `BillJoinTest` of the Android app.
@MainActor struct BillJoinTests {
    private func all() throws -> JSON { try #require(vectors("bills")["join"]) }
    private func lines(_ j: JSON?) -> [BillJoin.Line] { (j?.items ?? []).map { BillJoin.Line(label: $0["label"]?.text ?? "", amount: $0["amount"]?.text ?? "") } }
    private func info(_ o: JSON) -> FolderBill.Info {
        FolderBill.Info(payee: o["payee"]?.text ?? "", amount: o["amount"]?.text ?? "", currency: o["currency"]?.text ?? "", due: o["due"]?.text ?? "", account: o["account"]?.text ?? "",
                        doctor: o["doctor"]?.text ?? "", treated: o["treated"]?.text ?? "", kind: o["kind"]?.text ?? "", number: o["number"]?.text ?? "", names: o["names"]?.text ?? "",
                        collector: o["collector"]?.text ?? "", lines: lines(o["lines"]), join: o["join"]?.text ?? "", into: o["into"]?.count ?? 0, ask: o["ask"]?.count ?? 0, rule: o["rule"]?.count ?? 0,
                        paper: o["paper"]?.text ?? "", paid: o["paid"]?.text ?? "")
    }
    private func step(_ id: Int, _ at: Int = 0, _ i: FolderBill.Info? = nil) -> FolderEntry {
        var e = FolderEntry(kind: .step, label: FolderBill.pay, words: i.map(FolderBill.words) ?? "", quote: "", mail: id, at: Date(milliseconds: at)); e.id = id
        if let i { e.plan = FolderBill.write(i); e.due = i.due; e.yours = true }
        return e
    }

    @Test func theModelSaysWhatAPaperIsAndTheChecksOfTheReadingKeepWhatThePaperSays() throws {
        for c in try #require(try all()["read"]?.items) {
            let id = c["id"]?.text ?? "", e = try #require(c["expect"])
            let text = (c["text"]?.items ?? []).compactMap(\.text).joined(separator: "\n")
            var paper = FolderPapers.added(.shared, "Bill.pdf", nil, now: Date(timeIntervalSince1970: 1_700_000_000), text: text)
            paper.id = 1
            let raw = c["answer"].flatMap { $0.fields == nil ? nil : $0.encoded } ?? ""
            let read = FolderRead.parsed(raw, [.init(mail: paper, text: text)], zone: TimeZone(identifier: "UTC")!) ?? []
            #expect(BillJoin.read(read, paper: paper.id) == BillJoin.Said(kind: e["kind"]?.text ?? "", word: e["word"]?.text ?? "", number: e["number"]?.text ?? "", names: e["names"]?.text ?? "",
                                                                         collector: e["collector"]?.text ?? "", lines: lines(e["lines"])), "\(id)")
        }
    }

    @Test func theModelSaysWhatAPaperIsAndCodeKeepsOnlyWhatThePaperSays() throws {
        for c in try #require(try all()["papers"]?.items) {
            let id = c["id"]?.text ?? "", e = try #require(c["expect"])
            let text = (c["text"]?.items ?? []).compactMap(\.text).joined(separator: "\n")
            var paper = FolderPapers.added(.shared, "Bill.pdf", nil, now: Date(timeIntervalSince1970: 1_700_000_000), text: text)
            paper.id = 1
            let raw = c["answer"].flatMap { $0.fields == nil ? nil : $0.encoded } ?? ""
            let read = FolderRead.parsed(raw, [.init(mail: paper, text: text)], zone: TimeZone(identifier: "UTC")!) ?? []
            let said = BillPaper.read(read, paper: paper.id)
            #expect([said.kind, said.word, said.day, said.payee.value, said.amount.value] == [e["kind"]?.text ?? "", e["word"]?.text ?? "", e["day"]?.text ?? "", e["payee"]?.text ?? "", e["amount"]?.text ?? ""], "\(id)")
            let bill = FolderBill.read(text, today: Day("2026-12-22")!, said: said)
            // A paper that the model called no bill gives no case; any other kind may, by what the paper says.
            let want = e["bill"]?.flag ?? (e["kind"]?.text != BillPaper.other)
            #expect((bill != nil) == want, "\(id)")
            guard want, let bill else { continue }
            let info = try #require(FolderBill.merge(paper, read, bill, said).compactMap(FolderBill.of).first)
            let money = BillMail.splitMoney(e["amount"]?.text ?? "")
            let kind = e["kind"]?.text ?? ""
            let day = [BillPaper.debit, BillPaper.receipt, BillPaper.paid].contains(kind) ? info.paid : info.due
            #expect([info.payee, info.amount, info.currency, day, info.paper, info.paperWord] == [e["payee"]?.text ?? "", money.amount, money.currency, e["day"]?.text ?? "", kind, e["word"]?.text ?? ""], "\(id)")
            if let a = e["account"]?.text { #expect(info.account == a, "\(id)") }
            if let n = e["number"]?.text { #expect(info.number == n, "\(id)") }
        }
    }

    @Test func theTableSaysWhichPapersAreOneCaseAndCompareIsOfferedWhereCodeIsNotSure() throws {        for c in try #require(try all()["match"]?.items) {
            let id = c["id"]?.text ?? "", e = try #require(c["expect"])
            let groups = BillJoin.groups((c["earlier"]?.items ?? []).map { x in let n = x["id"]?.count ?? 0; return (step(n, n), info(x)) })
            let paper = info(try #require(c["paper"]))
            let head = e["head"]?.count ?? 0, rule = e["rule"]?.count ?? 0
            let want: BillJoin.Verdict = switch e["verdict"]?.text { case "same": .same(head: head, rule: rule); case "ask": .ask(head: head, rule: rule); default: .none }
            #expect(BillJoin.match(paper, groups) == want, "\(id)")
            if let m = c["message"]?.text, !m.isEmpty, case .ask(let h, _) = want, let g = groups.first(where: { $0.head.id == h }) { #expect(BillJoin.sum(paper, g.newest.info)?.message == m, "\(id)") }
        }
    }

    @Test func thePapersOfACaseAreOneRowWithTheStateOfTheNewestItsStepsTheSumAndCompare() throws {
        let zone = TimeZone(identifier: "UTC")!
        for c in try #require(try all()["cases"]?.items) {
            let id = c["id"]?.text ?? "", today = try #require(Day(c["today"]?.text ?? ""))
            let papers = c["papers"]?.items ?? []
            var mails: [FolderMail] = [], steps: [FolderEntry] = []
            for p in papers {
                let n = p["id"]?.count ?? 0, at = Date(milliseconds: p["at"]?.count ?? 0), i = info(p)
                var m = FolderMail(); m.id = n; m.subject = "Scan"; m.text = "Bill"; m.at = at; m.place = .inside; m.read = true; m.paper = .camera
                mails.append(m)
                var s = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(i), quote: "Bill", mail: n, at: at); s.id = n; s.yours = true; s.due = i.due; s.plan = FolderBill.write(i)
                steps.append(s)
            }
            var done: [FolderEntry] = []
            for d in c["done"]?.items ?? [] {
                let s = try #require(steps.first { $0.id == d["step"]?.count })
                let at = Moment(try #require(Day(d["day"]?.text ?? "")), 720).date(zone)
                done.append(FolderEntry(id: 100 + s.id, kind: .event, label: FolderEntry.done, words: FolderState.did(s.words), quote: "Done", mail: 0, message: UUID(), at: at, fix: .mine, fixed: at))
            }
            let state = FolderState(mails, FolderState.settle(steps + done, mails, zone: zone, sameTask: { _, _ in true }), zone: zone)
            let got = BillCases.order(BillCases.of(state, zone: zone, today: today)).sorted { $0.id < $1.id }.map { k in
                JSON.obj(("id", .int(k.id)), ("name", .string(k.name)), ("amount", .string(k.amount)), ("payBy", .string(k.payBy)), ("state", .string(k.state)), ("lamp", .string(k.lamp.rawValue)),
                         ("papers", .array(k.papers.map { .string($0.label) })), ("sums", .string(k.sums)), ("again", .string(k.again)),
                         ("compare", k.compare.map { x in JSON.obj(("rule", .int(x.rule)), ("why", .string(x.why)), ("other", .int(x.other))) } ?? .null))
            }
            let want = (c["expect"]?.items ?? []).sorted { ($0["id"]?.count ?? 0) < ($1["id"]?.count ?? 0) }
            #expect(JSON.array(got) == JSON.array(want), "\(id)")
        }
    }

    @Test func theDecisionModelOnlyOffersCompareAndFromPointSixForOneCase() throws {
        for c in try #require(try all()["follows"]?.items) {
            let odds = c["odds"]?.fields.map { Dictionary(uniqueKeysWithValues: $0.map { ($0.key, $0.value.double ?? 0) }) }
            #expect(BillJoin.follows(odds) == c["expect"]?.count, "\(c["id"]?.text ?? "")")
        }
    }

    @Test func theQuestionHoldsTheFactsOfTheOpenCasesAndThePaperNeverThePicture() throws {
        let a = FolderBill.Info(payee: "Abrechnungsstelle Nord GmbH", amount: "187.40", currency: "EUR", due: "2026-12-30", number: "2026-118")
        let g = BillJoin.groups([(step(1), a)])
        let q = try #require(BillJoin.question(BillJoin.candidates(g)))
        #expect(q.options.map(\.0) == ["case_1", "none"])
        #expect(BillJoin.state(a).fields?.map(\.key) == ["payee", "amount", "kind", "invoice_number", "names_the_earlier_number", "lines"])
        #expect(BillJoin.question([]) == nil)
    }

    @Test func aStepOfAnOlderPaperIsTakenOverByTheNewestOfItsCase() {
        let i = FolderBill.Info(payee: "A", amount: "1.00", currency: "EUR")
        var joined = i; joined.join = BillJoin.same; joined.into = 1; joined.kind = BillJoin.reminder
        let g = BillJoin.groups([(step(1), i), (step(2), joined), (step(3), i)])
        #expect(BillJoin.superseded(g) == [1])
        #expect(g.map(\.newest.id) == [2, 3])
    }

    @Test func bothPromptsNameEveryKindOfPaperIncludingNotBill() {
        let kinds = ["invoice", "reminder", "final", "collector", "debit", "receipt", "paid_invoice", "not_bill"]
        for prompt in [BillJoin.reading, BillPaper.reading] {
            for k in kinds { #expect(prompt.contains(k), "missing \(k)") }
        }
    }

    @Test func aMonthlyDebitOrTheReceiptOfTheMonthBeforeStartsANewCaseAndAReceiptThatMayBeOfThisBillAsks() {
        let earlier = FolderBill.Info(payee: "StreamBox", amount: "12.99", currency: "EUR", due: "2026-11-15", number: "SB-1")
        let groups = BillJoin.groups([(step(1, 1), earlier)])
        func verdict(_ kind: String, _ paid: String) -> BillJoin.Verdict { BillJoin.match(FolderBill.Info(payee: "StreamBox", amount: "12.99", currency: "EUR", kind: kind, paper: kind, paid: paid), groups) }
        for day in ["", "2026-10-14", "2026-11-14"] { #expect(verdict(BillPaper.debit, day) == .none, "\(day)") }
        // 28 days before the day to pay by it is of the month before.
        #expect(verdict(BillPaper.receipt, "2026-10-18") == .none)
        for day in ["2026-10-19", "2026-12-01", ""] { #expect(verdict(BillPaper.receipt, day) == .ask(head: 1, rule: 7), "\(day)") }
        let reminder = FolderBill.Info(payee: "StreamBox", amount: "12.99", currency: "EUR", kind: BillJoin.reminder)
        #expect(BillJoin.match(reminder, groups) == .ask(head: 1, rule: 4))
    }

    @Test func aStepKeptBeforeTheJoinFieldsWereThereStillReads() throws {
        let old = #"{"payee":"Stromwerk Beispiel","amount":"84.00","currency":"EUR","due":"2026-12-21"}"#
        #expect(try JSONDecoder().decode(FolderBill.Info.self, from: Data(old.utf8)) == FolderBill.Info(payee: "Stromwerk Beispiel", amount: "84.00", currency: "EUR", due: "2026-12-21"))
        let i = FolderBill.Info(payee: "A", kind: "reminder", lines: [.init(label: "fee", amount: "2.50 EUR")], join: "same", into: 4)
        #expect(FolderBill.of(step(2, 0, i)) == i)
    }
}
