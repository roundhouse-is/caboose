import Foundation
import Testing
@testable import Caboose

/// Every pair of papers of one bill in both orders, and some longer rows: what joins them and what the page says of it then, as `bills-pairs.json`
/// says, which both apps are held to. The same as `BillPairsTest` of the Android app.
@MainActor struct BillPairsTests {
    private let zone = TimeZone(identifier: "UTC")!, today = Day("2026-12-22")!, before = "joined before: "

    /// Puts in the papers and says the words of `steps`, each paper on a later day.
    private func folder(_ steps: [String], _ numbers: String, _ papers: JSON) async throws -> FolderState {
        var time = When.date("2026-12-15T10:00:00Z")!
        let store = try Store.temporary(), mail = MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") })
        let w = FolderWork(store: store, mail: mail, model: { FolderModel(room: 4_000) { _, _ in "" } }, now: { time }, zone: zone, language: "English"), f = w.startBills()
        var old: [FolderEntry] = []
        func state() -> FolderState { FolderState(f.mails, f.entries, zone: zone, today: today) }
        func bills() -> [FolderEntry] { f.entries.filter { FolderBill.of($0) != nil }.sorted { $0.id < $1.id } }
        for (at, step) in steps.enumerated() {
            time += 86_400
            switch step {
            case "marked paid":
                let last = try #require(state().bills.last).0.id
                w.done(f, step: try #require(BillCases.with(last, BillCases.of(state(), zone: zone, today: today))).id)
            case "same bill", "not the same":
                let asked = try #require(BillCases.of(state(), zone: zone, today: today).lazy.compactMap(\.compare).first)
                old = w.joinBill(f, step: asked.step, same: step == "same bill", other: asked.there.step)
            case "undo": await w.undo(f, entries: old)
            case "take back": old = w.partBack(f, step: try #require(BillCases.of(state(), zone: zone, today: today).first { !$0.said.isEmpty }).id)
            case _ where step.hasPrefix("paid "):
                let bill = try #require(BillCases.of(state(), zone: zone, today: today).last { $0.open })
                if let o = w.partBill(f, step: bill.id, amount: String(step.dropFirst(5))) { old = [o] }
            case _ where step.hasPrefix("move to "): old = w.moveBill(f, step: try #require(BillCases.of(state(), zone: zone, today: today).last).id, to: String(step.dropFirst(8)))
            default:
                let earlier = step.hasPrefix(before), paper = try #require(papers[earlier ? String(step.dropFirst(before.count)) : step])
                var i = try JSONDecoder().decode(FolderBill.Info.self, from: Data(paper.encoded.utf8))
                if numbers != "both", numbers != (at == 0 ? "first" : "second") { i.number = "" }
                if earlier { i.join = BillJoin.same; i.into = try #require(bills().first).id; i.rule = 1 }
                var m = FolderMail(); m.id = f.numbered(); m.subject = "Scan"; m.text = "Bill"; m.at = time; m.place = .inside; m.read = true; m.paper = .camera
                f.mails.append(m)
                var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(i), quote: "Bill", mail: m.id, at: time)
                e.id = f.numbered(); e.yours = true; e.due = i.due; e.plan = FolderBill.write(i)
                f.entries.append(e)
                await w.joinBills(f.id)
            }
        }
        return state()
    }

    /// "What the last paper became: each case, its sum, its state".
    private func after(_ steps: [String], _ numbers: String, _ papers: JSON) async throws -> String {
        let s = try await folder(steps, numbers, papers), quiet = s.unknownBills, last = try #require(s.bills.max { $0.0.id < $1.0.id }).1
        return last.join + ": " + BillCases.of(s, zone: zone, today: today).sorted { $0.id < $1.id }.map { c in
            "\(c.info.amount)\(c.info.account == "DE02120300000000202051" ? " to the other account" : "") \(c.state)\(c.compare != nil ? ", asked" : "")\(c.again.isEmpty ? "" : ", again")\(quiet.contains(c.id) ? ", no notice" : "")"
        }.joined(separator: " + ")
    }

    private func told(_ cases: [BillCase]) -> String {
        cases.sorted { $0.id < $1.id }.map { c in "\(c.info.amount) \(c.state)\(c.compare != nil ? ", asked" : "")\(c.again.isEmpty ? "" : ", again")\(c.partly.isEmpty ? "" : " (\(c.partly))")" }.joined(separator: " + ")
    }

    @Test func aBillKeepsWhatWasPaidOfItInPartsAndNoVersionTakesItAsPaidTooEarly() async throws {
        let data = try vectors("bills-pairs"), papers = try #require(data["papers"]), rows = try #require(data["parts"]?["rows"]?.items)
        #expect(rows.count > 25)
        for r in rows {
            let steps = try #require(r["steps"]?.text), s = try await folder(steps.components(separatedBy: " > "), "both", papers), cases = BillCases.of(s, zone: zone, today: today)
            // An earlier version reads the same entries and passes over the fields that it does not know.
            let before = FolderState(s.mails, s.given.map { e in
                guard FolderBill.of(e) != nil, let plan = e.plan, var o = try? JSONSerialization.jsonObject(with: Data(plan.utf8)) as? [String: Any] else { return e }
                o["part"] = nil; o["parts"] = nil
                var e = e; e.plan = (try? JSONSerialization.data(withJSONObject: o)).flatMap { String(data: $0, encoding: .utf8) }; return e
            }, zone: zone, today: today)
            #expect(told(cases) == r["expect"]?.text, "\(steps)")
            #expect((BillTotals.line(BillTotals.month(cases, today: today)) ?? "") == r["month"]?.text, "\(steps), month")
            #expect(told(BillCases.of(before, zone: zone, today: today)) == r["older"]?.text, "\(steps), older")
            if let says = r["says"]?.text { #expect(cases.map(\.sums).joined() == says, "\(steps), says") }
            if let back = r["back"]?.text { #expect(cases.contains { BillCases.word($0, s) != nil } == !back.isEmpty, "\(steps), back") }
            for c in cases where c.open { #expect(s.stepCards.first { $0.id == c.id }?.words == FolderBill.words(c.info), "\(steps), words") }
        }
    }

    @Test func everyPairOfPapersEndsAsTheSharedTableSaysAndNoDifferentBillIsTakenAsPaid() async throws {
        let data = try vectors("bills-pairs"), papers = try #require(data["papers"])
        var count = 0
        for g in try #require(data["pairs"]?.fields) { for row in g.value.fields ?? [] {
            count += 1
            #expect(try await after(row.key.components(separatedBy: " > "), g.key, papers) == row.value.text, "\(g.key), \(row.key)")
        } }
        #expect(count > 270)
    }

    @Test func correctedInvoicesNumbersOfContractsAndAnswersOfThePersonEndAsTheSharedRowsSay() async throws {
        let data = try vectors("bills-pairs"), papers = try #require(data["papers"]), rows = try #require(data["longer"]?.items)
        #expect(!rows.isEmpty)
        for o in rows { let steps = o["steps"]?.text ?? ""; #expect(try await after(steps.components(separatedBy: " > "), "both", papers) == o["expect"]?.text, "\(steps)") }
    }

    @Test func aBillWithAMedicalPaperIsMedicalWhicheverCameFirstAndThePersonCanMoveIt() async throws {
        let data = try vectors("bills-pairs"), papers = try #require(data["papers"]), rows = try #require(data["sections"]?["rows"]?.items)
        #expect(!rows.isEmpty)
        for r in rows {
            let steps = try #require(r["steps"]?.text), s = try await folder(steps.components(separatedBy: " > "), "both", papers), cases = BillCases.of(s, zone: zone, today: today)
            let got = "\(cases.sorted { $0.id < $1.id }.map(\.section).joined(separator: " + ")), \(BillCases.medical(s, zone: zone, today: today, cases: cases).count) locked"
            #expect(got == r["expect"]?.text, "\(steps)")
        }
    }

    @Test func theQuestionSaysWhatDiffersAndNoAccountIsPaidIntoBeforeTheAnswerOrInSilenceAfterIt() async throws {
        let data = try vectors("bills-pairs"), papers = try #require(data["papers"]), rows = try #require(data["pages"]?["rows"]?.items)
        #expect(rows.count > 10)
        for r in rows {
            let steps = try #require(r["steps"]?.text), cases = BillCases.of(try await folder(steps.components(separatedBy: " > "), "both", papers), zone: zone, today: today).sorted { $0.id < $1.id }
            let asked = cases.lazy.compactMap(\.compare).first
            #expect(asked?.why ?? "" == r["says"]?.text, "\(steps)")
            #expect((asked?.differs ?? []).map(\.rawValue) == r["marked"]?.items?.compactMap(\.text), "\(steps)")
            let pay = cases.filter(\.open).map { c in
                let ways = BillsPage.ways(c).map { $0.rawValue.lowercased() }.joined(separator: ", ")
                return "\(c.info.account.suffix(3)): \(ways.isEmpty ? "none" : ways)\(c.newAccount.isEmpty ? "" : ". \(c.newAccount)")"
            }
            #expect(pay == r["pay"]?.items?.compactMap(\.text), "\(steps)")
            if let want = r["locked"]?.items {
                let locked = cases.filter(\.medical).map { c in String((c.papers.map { BillJoin.payInto($0.info) }.first { !$0.isEmpty } ?? "").suffix(3)) }
                #expect(locked == want.compactMap(\.text), "\(steps)")
            }
        }
    }

    /// Each paper gives its account as an entry of the folder too, as its reading does.
    @Test func theFolderAnswerSaysThatAnAccountIsInQuestionInTheWordsOfTheCard() async throws {
        let papers = try #require(try vectors("bills-pairs")["papers"])
        for (steps, held) in [("invoice", 0), ("invoice > more", 0), ("invoice > account", 2), ("invoice > receipt > account", 1), ("invoice > account > same bill", 0)] {
            let s = try await folder(steps.components(separatedBy: " > "), "both", papers), bills = s.bills.filter { !$0.1.account.isEmpty }
            let accounts = bills.enumerated().map { n, b in FolderEntry(id: 900 + n, kind: .number, label: FolderBill.account, words: "Account", value: b.1.account, quote: "IBAN", mail: b.0.mail, at: b.0.at) }
            let f = Folder(name: "Your bills", at: .now); f.mails = s.mails; f.entries = s.bills.map(\.0) + accounts
            let whole = FolderWhole(f, zone: zone), page = FolderAsk.page(whole, room: 20_000)
            #expect(page.components(separatedBy: BillsPage.waits).count - 1 == held, "\(steps): \(page)")
            #expect(FolderAsk.label(whole).contains(try #require(accounts.last).value) == (held == 0), "\(steps), name")
            let card = FolderAsk.card(whole, room: 20_000)
            #expect(card.components(separatedBy: BillsPage.waits).count - 1 == held, "\(steps), card: \(card)")
        }
    }
}
