import Foundation
import Testing
@testable import Caboose

/// Which section of Your bills a case is in, as the cases under `sections` in bills.json say. The same as `BillSectionsTest` of the Android app.
@MainActor struct BillSectionsTests {
    private func all() throws -> JSON { try #require(vectors("bills")["sections"]) }
    private func strings(_ j: JSON?) -> [String] { (j?.items ?? []).compactMap(\.text) }

    @Test func theFiveSectionsInTheOrderOfThePageEachWithItsSentence() throws {
        let want = try #require(try all()["order"]?.items).map { [$0["key"]?.text ?? "", $0["heading"]?.text ?? "", $0["means"]?.text ?? ""] }
        #expect(BillSections.all.map { [$0.key, $0.heading, $0.means] } == want)
        #expect(BillSections.question.options.map(\.0) == BillSections.all.map(\.key))
    }

    @Test func plainFactsAreReadFromAPaper() throws {
        for c in try #require(try all()["facts"]?.items) {
            let id = c["id"]?.text ?? "", e = try #require(c["expect"])
            let f = BillSections.facts(c["payee"]?.text ?? "", strings(c["text"]).joined(separator: "\n"))
            #expect(f.top == strings(e["top"]), "\(id)")
            #expect(f.contract == e["contract"]?.flag, "\(id)")
            #expect(f.period == e["period"]?.flag, "\(id)")
            #expect(f.authority == e["authority"]?.flag, "\(id)")
            #expect(f.lines == strings(e["lines"]), "\(id)")
            #expect(BillSections.rule(f) == c["rule"]?.text, "\(id)")
        }
    }

    @Test func theChancesOfTheDecisionModelPickASectionFromPointSix() throws {
        for c in try #require(try all()["pick"]?.items) {
            let id = c["id"]?.text ?? ""
            let odds = c["odds"]?.fields.map { Dictionary(uniqueKeysWithValues: $0.map { ($0.key, $0.value.double ?? 0) }) }
            let got = BillSections.pick(odds)
            if let e = c["expect"], e.fields != nil { #expect(got == BillSections.Pick(section: e["section"]?.text ?? "", how: e["how"]?.text ?? ""), "\(id)") }
            else { #expect(got == nil, "\(id)") }
        }
    }

    @Test func aLaterBillOfAPayeeThatThePersonMovedFollowsTheMove() throws {
        for c in try #require(try all()["follow"]?.items) {
            let id = c["id"]?.text ?? ""
            let earlier = (c["earlier"]?.items ?? []).map { FolderBill.Info(payee: $0["payee"]?.text ?? "", section: $0["section"]?.text ?? "", how: $0["how"]?.text ?? "") }
            let got = BillSections.follow(c["payee"]?.text ?? "", earlier)
            if let e = c["expect"], e.fields != nil { #expect(got == BillSections.Pick(section: e["section"]?.text ?? "", how: e["how"]?.text ?? ""), "\(id)") }
            else { #expect(got == nil, "\(id)") }
        }
    }

    @Test func aBillWithNoSectionKeptIsDrawnInTheSectionOfTheRuleAndAKeptOneWhereItWasPut() {
        let power = "Vertragsnummer: V-48151\nAbschlag 84,00 EUR"
        #expect(BillSections.of(.init(payee: "Stromwerk Beispiel"), power) == .init(section: "subscriptions", how: "rule"))
        #expect(BillSections.of(.init(payee: "Stromwerk Beispiel"), "Rechnung 84,00 EUR") == .init(section: "one_off", how: "rule"))
        #expect(BillSections.of(.init(payee: "Stromwerk Beispiel", section: "taxes", how: "person"), power) == .init(section: "taxes", how: "person"))
        #expect(BillSections.of(.init(payee: "X", section: "hobby", how: "model"), "") == .init(section: "one_off", how: "rule"))
    }

    @Test func aStepKeptBeforeTheFieldsWereThereStillReads() throws {
        let old = #"{"payee":"Stromwerk Beispiel","amount":"84.00","currency":"EUR","due":"2026-12-21"}"#
        let i = try JSONDecoder().decode(FolderBill.Info.self, from: Data(old.utf8))
        #expect(i == FolderBill.Info(payee: "Stromwerk Beispiel", amount: "84.00", currency: "EUR", due: "2026-12-21"))
    }

    // MARK: The work

    private func work(_ store: Store, section: @escaping (BillSections.Facts) async -> [String: Double]? = { _ in nil }) -> FolderWork {
        var w = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }), model: { FolderModel(room: 4_000) { _, _ in "" } },
                           now: { Date(milliseconds: 100_000) }, zone: .init(identifier: "UTC")!, language: "English")
        w.section = section
        return w
    }
    /// Two bills of two payees as papers of Your bills.
    private func two(_ w: FolderWork, _ store: Store) -> Folder {
        let f = w.startBills()
        func put(_ id: Int, _ at: Int, _ payee: String, _ text: String) {
            var paper = FolderMail(); paper.id = id; paper.subject = "Scan"; paper.text = text; paper.at = Date(milliseconds: at); paper.place = .inside; paper.read = true; paper.paper = .camera
            f.mails += [paper]
            var step = FolderEntry(kind: .step, label: FolderBill.pay, words: "Pay \(payee), 84.00 EUR", quote: "Bill", mail: id, at: Date(milliseconds: at))
            step.id = id + 10; step.yours = true; step.due = "2026-12-21"
            step.plan = FolderBill.write(.init(payee: payee, amount: "84.00", currency: "EUR", due: "2026-12-21"))
            f.entries += [step]
        }
        put(1, 1_000, "Stromwerk Beispiel", "Stromwerk Beispiel\nVertragsnummer: V-48151\nAbschlag 84,00 EUR")
        put(2, 2_000, "Malerbetrieb Lindner", "Malerbetrieb Lindner\nRechnung 84,00 EUR")
        return f
    }
    private func sections(_ f: Folder) -> [String: [String]] { Dictionary(uniqueKeysWithValues: f.entries.compactMap(FolderBill.of).map { ($0.payee, [$0.section, $0.how]) }) }

    @Test func theDecisionModelsAnswerIsKeptOnEachBillAndAMissingAnswerKeepsNothing() async throws {
        let store = try Store.temporary()
        let w = work(store) { f in f.creditor.hasPrefix("Strom") ? ["subscriptions": 0.9, "one_off": 0.1] : ["medical": 0.4, "one_off": 0.35] }
        let f = two(w, store)
        await w.sectionBills(f.id)
        #expect(sections(f) == ["Stromwerk Beispiel": ["subscriptions", "model"], "Malerbetrieb Lindner": ["one_off", "unsure"]])
        let silent = try Store.temporary(), s = work(silent), g = two(s, silent)
        await s.sectionBills(g.id)
        #expect(Set(sections(g).values) == [["", ""]])
        let cases = BillCases.of(FolderState(g.mails, g.entries), zone: .init(identifier: "UTC")!, today: Day("2026-12-19")!)
        #expect(cases.map { [$0.name, $0.section, $0.how] } == [["Stromwerk Beispiel", "subscriptions", "rule"], ["Malerbetrieb Lindner", "one_off", "rule"]])
    }

    @Test func aBillPutBackWithoutItsWordsTakesTheSectionOfThePaperThatSpeaksForIt() async throws {
        let store = try Store.temporary()
        var asked: [BillSections.Facts] = []
        let w = work(store) { f in
            asked.append(f)
            return f.contract ? ["subscriptions": 0.9] : ["one_off": 0.9]
        }
        let f = w.startBills()
        let file = PaperFile(name: "invoice.pdf", kind: PaperFile.pdf, size: 10)
        var parent1 = FolderMail(); parent1.id = f.numbered(); parent1.place = .inside; parent1.sender = "office@example.test"; parent1.subject = "Scan"; parent1.at = Date(milliseconds: 1_000)
        var parent2 = FolderMail(); parent2.id = f.numbered(); parent2.place = .inside; parent2.sender = "office@example.test"; parent2.subject = "Scan"; parent2.at = Date(milliseconds: 2_000)
        var putBack = FolderPapers.of(parent1, "invoice.pdf", file, nil, now: Date(milliseconds: 1_000)); putBack.id = f.numbered()
        putBack.text = ""; putBack.reader = nil; putBack.title = nil; putBack.photoKind = ""; putBack.shows = ""; putBack.lookedAt = nil
        putBack.filed = Date(milliseconds: 50); putBack.read = true; putBack.readAt = Date(milliseconds: 60)
        var speaker = FolderPapers.of(parent2, "invoice.pdf", file, nil, now: Date(milliseconds: 2_000)); speaker.id = f.numbered()
        speaker.text = "Stromwerk Beispiel\nVertragsnummer: V-48151\nAbschlag 84,00 EUR"; speaker.reader = .server
        speaker.photoKind = PhotoLook.paper; speaker.shows = ""; speaker.lookedAt = Date(milliseconds: 80)
        speaker.filed = Date(milliseconds: 70); speaker.read = true; speaker.readAt = Date(milliseconds: 70)
        f.mails += [parent1, parent2, putBack, speaker]
        let info = FolderBill.Info(payee: "Stromwerk Beispiel", amount: "84.00", currency: "EUR", due: "2026-12-21")
        var step = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(info), quote: "Abschlag 84,00 EUR", mail: putBack.id, at: Date(milliseconds: 1_000), plan: FolderBill.write(info))
        step.id = f.numbered(); step.yours = true
        f.entries += [step]
        try store.context.save()
        await w.sectionBills(f.id)
        #expect(asked.count == 1)
        #expect(asked.first?.contract == true)
        #expect(f.entries.first { $0.id == step.id }.flatMap(FolderBill.of)?.section == "subscriptions")
    }

    @Test func aMoveOfThePersonStandsUndoesExactlyAndLaterBillsOfThatPayeeFollowIt() async throws {
        let store = try Store.temporary()
        let w = work(store) { _ in ["one_off": 0.9] }
        let f = two(w, store)
        await w.sectionBills(f.id)
        let step = try #require(f.entries.first { FolderBill.of($0)?.payee == "Malerbetrieb Lindner" })
        let old = try #require(w.moveBill(f, step: step.id, to: "taxes"))
        #expect(sections(f)["Malerbetrieb Lindner"] == ["taxes", "person"])
        await w.undo(f, entries: [old])
        #expect(sections(f)["Malerbetrieb Lindner"] == ["one_off", "model"])
        #expect(w.moveBill(f, step: step.id, to: "hobby") == nil)
        w.moveBill(f, step: step.id, to: "taxes")
        var paper = FolderMail(); paper.id = 3; paper.text = "Malerbetrieb  Lindner"; paper.at = Date(milliseconds: 5_000); paper.place = .inside; paper.read = true; paper.paper = .camera
        f.mails += [paper]
        var later = FolderEntry(kind: .step, label: FolderBill.pay, words: "Pay", quote: "Bill", mail: 3, at: Date(milliseconds: 5_000))
        later.id = 30; later.yours = true
        later.plan = FolderBill.write(.init(payee: "MALERBETRIEB LINDNER", amount: "10.00", currency: "EUR", due: "2026-12-28"))
        f.entries += [later]
        await w.sectionBills(f.id)
        #expect(sections(f)["MALERBETRIEB LINDNER"] == ["taxes", "person"])
    }
}
