import CoreImage.CIFilterBuiltins
import Foundation
import Testing
import UIKit
@testable import Caboose

/// A bill to pay is kept with every way there is to pay it, an account or not (bills-ways.json, which both apps are held to), from the mail to its
/// case. The same as `BillWaysTest` of the Android app.
@MainActor struct BillWaysTests {
    private let zone = TimeZone(identifier: "UTC")!, now = When.date("2026-12-22T12:00:00Z")!

    /// The model's answer for the mail 1, made of what `c` says it said.
    private func answer(_ c: JSON) -> String {
        JSON.obj(("entries", .array((c["said"]?.fields ?? []).map { f in
            .obj(("mail", .string("1")), ("kind", .string("bill")), ("label", .string(f.key)), ("value", f.value), ("quote", c["quotes"]?[f.key] ?? .string("")))
        }))).encoded
    }
    private func work(_ store: Store, now: (() -> Date)? = nil, _ answer: @escaping (String) throws -> String) -> FolderWork {
        let desk = MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox here") })
        return FolderWork(store: store, mail: desk, model: { FolderModel(room: 8_000) { system, _ in try await MainActor.run { try answer(system) } } }, now: now ?? { self.now }, zone: zone, language: "English")
    }
    private func mail(_ f: Folder, _ text: String, sender: String, at: Date? = nil) -> FolderMail {
        let id = f.numbered(), at = at ?? now.addingTimeInterval(-86_400)
        var m = FolderMail(id: id, box: 1, uid: id, messageId: "<\(id)@tel.example>", sender: sender, name: "Billing", subject: "December", at: at, text: text, place: .inside)
        m.found = now
        return m
    }
    private func cases(_ f: Folder) -> [BillCase] { BillCases.of(FolderState(f.mails, f.entries, zone: zone), zone: zone, today: Day("2026-12-22")!) }

    @Test func eachBillIsKeptWithItsWaysToPayAndWithWhatIsMissing() async throws {
        let data = try vectors("bills-ways"), sender = data["sender"]?.text ?? "", all = data["cases"]?.items ?? []
        #expect(!all.isEmpty)
        for c in all {
            let name = c["name"]?.text ?? "", store = try Store.temporary(), w = work(store) { _ in answer(c) }, f = w.startBills()
            var m = mail(f, c["text"]?.text ?? "", sender: sender)
            m.codes = c["codes"]?.items?.compactMap(\.text)
            f.mails = [m]
            try await w.read(f.id)
            guard let want = c["want"], want.fields != nil else {
                #expect(cases(f).isEmpty, "\(name)")
                #expect(BillMail.mailLine(f.mails[0], entries: f.entries, today: Day("2026-12-22")!, papers: f.mails) == BillMail.noBill, "\(name)")
                continue
            }
            let got = try #require(cases(f).first, "\(name)"), i = got.info
            func text(_ k: String) -> String { want[k]?.text ?? "" }
            func list(_ k: String) -> [String] { want[k]?.items?.compactMap(\.text) ?? [] }
            #expect(cases(f).count == 1 && got.open, "\(name)")
            #expect([i.payee, i.amount, i.currency, i.due, i.account] == ["payee", "amount", "currency", "due", "account"].map(text), "\(name)")
            #expect(i.ways == list("ways") && i.missing == list("missing"), "\(name): \(i.ways) \(i.missing)")
            if let check = want["check"]?.flag { #expect(i.check == check, "\(name)") }
            #expect(got.noAccount == text("line"), "\(name)")
        }
    }

    @Test func aPaperThatIsPutInAfterItsPayByDayIsALateBillAndWhatIsPaidOrInAnotherFolderIsNotInWhateverOrderThePapersCome() async throws {
        let all = try #require(vectors("bills-ways")["late"]?.items), today = Day("2026-12-22")!
        for c in all {
            let name = c["name"]?.text ?? "", want = try #require(c["want"]), store = try Store.temporary()
            var says = "", time = now.addingTimeInterval(-60)
            let w = work(store, now: { time }) { _ in says }, f: Folder
            if c["other"]?.flag == true { f = Folder(name: "Papers", at: now); f.state = .kept; store.context.insert(f); try store.context.save() } else { f = w.startBills() }
            for (n, p) in (c["papers"]?.items ?? []).enumerated() {
                says = answer(p)
                put(f, FolderPapers.added(.camera, "Paper \(n)", nil, now: time, text: p["text"]?.text ?? ""))
                try await w.read(f.id); time += 1
                if p["then"]?.text == "paid" { let open = try #require(cases(f).last { $0.open }); #expect(w.done(f, step: open.id) != nil, "\(name)"); time += 1 }
            }
            let state = FolderState(f.mails, f.entries, zone: zone, today: today), l = cases(f), due = BillTotals.cents(want["due"]?.text ?? "")
            #expect(l.map(\.state) == want["states"]?.items?.compactMap(\.text), "\(name)")
            if let lines = want["lines"]?.items?.compactMap(\.text) { #expect(l.map(BillsPage.line) == lines, "\(name), page") }
            #expect(state.openSteps.count == want["turn"]?.count, "\(name), Your turn")
            #expect(BillTotals.month(l, today: today).due.map(\.cents) == (due.map { [$0] } ?? []), "\(name), the month")
            let remind = FolderRemind(state, .init(), seen: now, now: Moment(now, zone))
            #expect(remind.lines(remind.due, looked: true) == want["notices"]?.items?.compactMap(\.text), "\(name), notices")
        }
    }
    @discardableResult private func put(_ f: Folder, _ m: FolderMail) -> Int { var m = m; m.id = f.numbered(); f.mails.append(m); return m.id }

    /// Four bills of an earlier version, which has no kind on them, and a gift. The person corrected the third.
    private func old(_ f: Folder) {
        var told = f.told; told.billsAgain = true; f.told = told
        for n in 1...5 {
            var m = FolderPapers.added(.camera, "Paper \(n)", nil, now: now, text: n == 5 ? "Blumen Ahorn\nTotal 40.00 EUR" : "Tonwelle GmbH\nTonwelle Premium, 1 Monat\nGesamtbetrag 9,99 EUR, Rechnung \(n)")
            m.read = true; m.readAt = now
            var i = FolderBill.Info(); i.payee = n == 5 ? "Blumen Ahorn" : "Tonwelle"; i.amount = "9.99"; i.currency = "EUR"; i.section = n == 5 ? BillSections.oneOff : BillSections.subscriptions; i.how = "model"
            i.paper = BillPaper.debit; i.paid = "2026-0\(n)-03"; i.join = BillJoin.new; i.sub.what = "songs"
            var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(i), yours: true, quote: "x", mail: put(f, m), at: now, plan: FolderBill.write(i))
            e.id = f.numbered(); if n == 3 { e.fix = .mine }
            f.entries.append(e)
        }
    }
    @Test func theNewestTwoBillsOfEachProviderAreReadAgainOnceForWhatTheyAreForAndQuietly() async throws {
        let said = #"{"entries":[{"mail":"1","kind":"bill","label":"pay","words":"Pay","value":"9,99 EUR","quote":"Tonwelle Premium, 1 Monat","delicate":"no","kind_of":"music"},{"mail":"1","kind":"subscription","value":"Premium","quote":"Tonwelle Premium, 1 Monat","provider":"Tonwelle GmbH","what":"music streaming","billing":"month"}]}"#
        let store = try Store.temporary()
        var asked = 0, away = true
        let w = work(store) { if away { away = false; throw URLError(.timedOut) }; if $0.contains(BillSubs.reading) { asked += 1 }; return said }, f = w.startBills()
        old(f)
        let before = f.entries
        func subs() -> [BillSubs.Data] { f.entries.compactMap { FolderBill.of($0)?.sub } }
        try await w.read(f.id)
        #expect(f.entries == before && f.told.kinds == 1, "the server was away, and nothing is said of it")
        try await w.read(f.id)
        #expect(asked == 2 && subs().map(\.kind) == [nil, nil, "music", "music", nil])
        #expect(subs().map(\.provider) == ["", "", "", "Tonwelle GmbH", ""], "what the person corrected has only the kind")
        #expect(subs().allSatisfy { $0.what == "songs" }, "what was there stays")
        #expect(f.entries.map { var e = $0; e.plan = nil; return e } == before.map { var e = $0; e.plan = nil; return e }, "only the bills changed")
        try await w.read(f.id)
        #expect(asked == 2, "once")
    }
    @Test func withoutAnAnswerTheBillsAreAskedAboutThreeTimesAndThenNoMore() async throws {
        let store = try Store.temporary()
        var tries = 0
        let w = work(store) { _ in tries += 1; throw URLError(.timedOut) }, f = w.startBills()
        old(f)
        for _ in 0..<5 { try await w.read(f.id) }
        #expect(tries == 3)
    }

    /// What version 0.18.1 and 0.19.0 kept of the paper `p` that came after its day: the reading as any other folder still keeps it.
    private func turnedAway(_ p: JSON) async throws -> (FolderMail, [FolderEntry]) {
        let store = try Store.temporary(), f = Folder(name: "Papers", at: now)
        f.state = .kept; store.context.insert(f); try store.context.save()
        put(f, FolderPapers.added(.camera, "Paper", nil, now: now.addingTimeInterval(-60), text: p["text"]?.text ?? ""))
        try await work(store) { _ in answer(p) }.read(f.id)
        return (try #require(f.mails.first), f.entries)
    }
    private func put(_ f: Folder, _ paper: FolderMail, _ kept: [FolderEntry], _ change: (inout FolderEntry) -> Void = { _ in }) {
        let m = put(f, paper)
        f.entries += kept.map { var e = $0; e.id = f.numbered(); e.mail = m; change(&e); return e }
    }

    @Test func aLatePaperThatAnEarlierVersionTurnedAwayIsABillAgainAndNoPaperIsSent() async throws {
        for c in try #require(vectors("bills-ways")["late"]?.items) where c["papers"]?.items?.count == 1 && c["other"]?.flag != true && c["papers"]?.items?.first?["said"]?["due"] != nil { for (mark, start) in [(false, false), (true, false), (false, true), (true, true)] {
            let name = "\(c["name"]?.text ?? ""), mark \(mark), at the start \(start)", want = c["want"]?["states"]?.items?.compactMap(\.text), (paper, kept) = try await turnedAway(try #require(c["papers"]?.items?.first))
            #expect(!kept.contains { $0.kind == .step } && kept.contains { $0.kind == .event && $0.plan?.isEmpty == false }, "\(name)")
            var sent = 0
            let store = try Store.temporary(), w = work(store) { if $0.contains(BillPaper.reading) { sent += 1 }; return #"{"entries":[]}"# }, f = w.startBills()
            // 0.19.0 set the mark of its own second reading, 0.18.1 did not know it.
            if mark { var told = f.told; told.billsAgain = true; f.told = told }
            put(f, paper, kept)
            // Without a mailbox nothing is read when the folder is opened, so the start of the app brings it back.
            if start { await w.recheckBills() } else { try await w.read(f.id) }
            #expect(cases(f).map(\.state) == want, "\(name)")
            if mark || want?.isEmpty == false { #expect(sent == 0, "\(name)") }
            try await w.read(f.id)
            #expect(cases(f).map(\.state) == want, "\(name), after a reading")
            let once = f.entries
            try await w.read(f.id)
            #expect(f.entries == once, "\(name), once")
        } }
    }

    @Test func aMedicalBillThatComesBackAtTheStartOfTheAppHasItsSectionSoItsPaperIsUnderTheLock() async throws {
        let (paper, kept) = try await turnedAway(try #require(vectors("bills-ways")["late"]?.items?[1]["papers"]?.items?.first)), store = try Store.temporary()
        var asked = 0
        var w = work(store) { _ in Issue.record("no paper is sent"); return "" }
        w.section = { _ in asked += 1; return ["medical": 0.9] }
        let f = w.startBills()
        put(f, paper, kept)
        await w.recheckBills()
        #expect(cases(f).map(\.section) == ["medical"])
        #expect(Set(BillCases.medical(FolderState(f.mails, f.entries, zone: zone), zone: zone, today: Day("2026-12-22")!).keys) == Set(f.mails.map(\.id)))
        await w.recheckBills()
        #expect(asked == 1)
    }

    @Test func whatThePersonTouchedStaysHistoryAndABillThatIsListedDoesNotComeTwice() async throws {
        let (paper, kept) = try await turnedAway(try #require(vectors("bills-ways")["late"]?.items?[1]["papers"]?.items?.first))
        func after(listed: FolderBill.Info? = nil, _ change: (inout FolderEntry) -> Void = { _ in }) async throws -> [BillCase] {
            let store = try Store.temporary(), w = work(store) { _ in #"{"entries":[]}"# }, f = w.startBills()
            var told = f.told; told.billsAgain = true; f.told = told
            if let listed {
                var m = FolderPapers.added(.camera, "Again", nil, now: now.addingTimeInterval(-30), text: "x"); m.read = true; m.readAt = now
                let n = put(f, m)
                var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(listed), quote: "x", mail: n, at: m.at); e.id = f.numbered(); e.yours = true; e.due = listed.due; e.plan = FolderBill.write(listed)
                f.entries.append(e)
            }
            put(f, paper, kept, change)
            try await w.read(f.id)
            return cases(f)
        }
        #expect(try await after().count == 1)
        #expect(try await after { if $0.kind == .event { $0.fix = .gone; $0.fixed = self.now } }.isEmpty)
        #expect(try await after { if $0.kind == .event { $0.words = "Mine"; $0.fix = .mine; $0.fixed = self.now } }.isEmpty)
        #expect(try await after { $0.confirmed = true }.isEmpty)
        let bill = FolderBill.Info(payee: "Riverside Energy", amount: "84.00", currency: "EUR", due: "2026-11-17", number: "R-1", join: BillJoin.new, paper: BillPaper.pay)
        func with(_ change: (inout FolderBill.Info) -> Void) -> FolderBill.Info { var i = bill; change(&i); return i }
        #expect(try await after(listed: bill).count == 1, "the same number")
        #expect(try await after(listed: with { $0.paper = BillPaper.receipt; $0.due = ""; $0.paid = "2026-11-10" }).map(\.open) == [false], "the same number on a receipt")
        #expect(try await after(listed: with { $0.number = "" }).count == 1, "the same sum and day")
        #expect(try await after(listed: with { $0.amount = "80.00" }).map { $0.compare?.rule } == [nil, 1], "the same number, another sum")
        let settled = try await after(listed: with { $0.number = ""; $0.paper = BillPaper.receipt; $0.kind = BillPaper.receipt; $0.due = ""; $0.paid = "2026-11-10" })
        #expect(settled.map(\.state) == ["Paid? Not known", "Paid 10 Nov, by mail"] && settled.map { $0.compare?.rule } == [7, nil], "a receipt without a number")
        #expect(try await after(listed: with { $0.number = "R-2" }).count == 2, "another number")
        #expect(try await after(listed: with { $0.number = ""; $0.due = "2026-10-17" }).count == 2, "another day")
    }

    @Test func whatStaysHistoryIsNotLookedAtAgainAndAPaperThatWasAddedTwiceIsOneBillAtOnce() async throws {
        let (paper, kept) = try await turnedAway(try #require(vectors("bills-ways")["late"]?.items?[1]["papers"]?.items?.first)), store = try Store.temporary(), w = work(store) { _ in #"{"entries":[]}"# }, f = w.startBills()
        func put(_ ago: Double, _ change: (inout FolderEntry) -> Void = { _ in }) { var p = paper; p.at = now.addingTimeInterval(-ago); self.put(f, p, kept) { $0.at = p.at; change(&$0) } }
        put(60); put(50); put(40) { if $0.kind == .number { $0.words = "Mine"; $0.fix = .mine } }
        await w.recheckBills()
        #expect(cases(f).map(\.state) == ["Late, 35 days"] && cases(f).map(\.papers.count) == [2])
        #expect(!f.entries.contains { FolderBill.turnedAway($0) != nil })
        let once = f.entries, turns = f.turns
        await w.recheckBills()
        #expect(f.entries == once && f.turns == turns)
    }

    @Test func notPaidAfterAllTakesTheWordOffACopyTooAndUndoBringsBothBack() async throws {
        let p = try #require(vectors("bills-ways")["late"]?.items?[1]["papers"]?.items?.first), store = try Store.temporary()
        var time = now.addingTimeInterval(-60)
        let w = work(store, now: { time }) { _ in answer(p) }, f = w.startBills()
        for n in 0..<2 { put(f, FolderPapers.added(.camera, "Paper \(n)", nil, now: time, text: (p["text"]?.text ?? "") + String(repeating: " ", count: n))); try await w.read(f.id); time += 1 }
        // An earlier version let the person mark both, the copy too.
        let steps = FolderState(f.mails, f.entries, zone: zone).bills.map(\.0)
        #expect(steps.count == 2)
        f.entries += steps.map { FolderEntry(id: f.numbered(), kind: .event, label: FolderEntry.done, words: FolderState.did($0.words), quote: "Done", mail: 0, message: UUID(), at: time, fix: .mine, fixed: time, plan: BillMail.writePaid(.init(step: $0.id))) }
        let c = try #require(cases(f).first), state = FolderState(f.mails, f.entries, zone: zone)
        #expect(cases(f).count == 1 && !c.open)
        let step = try #require(state.bills.first { $0.0.id == c.id }?.0), done = try #require(state.paidBy(step)), old = await w.unpaid(f, c, done)
        #expect(cases(f).map(\.state) == ["Late, 35 days"])
        await w.undo(f, entries: old)
        #expect(cases(f).map(\.open) == [false])
    }

    private func seen(_ accounts: [String], _ payee: String, _ store: Store) throws -> BillBook {
        let chat = Chat(title: "Bills", system: "")
        store.context.insert(chat)
        for a in accounts {
            var old = Bill(); old.payee = .init(payee, .printed); old.account = .init(a, .printed); old.keep = .kept
            let e = Entry(order: 0, role: .assistant, kind: .bill, text: old.text)
            store.context.insert(e); e.chat = chat
        }
        try store.context.save()
        return BillBook(store: store)
    }

    @Test func whatIsCopiedOrShownAsACodeSaysWhatThePaymentCardSaysOfTheAccount() throws {
        for c in try #require(vectors("bills-ways")["warns"]?.items) {
            let i = try info(c["info"]), store = try Store.temporary(), book = try seen(c["seen"]?.items?.compactMap(\.text) ?? [], i.payee, store)
            var bill = BillCases.case(1, i, paid: nil, today: Day("2026-12-22")!)
            if let o = c["other"] { bill.otherAccount = .init(account: o["account"]?.text ?? "", first: o["first"]?.flag == true) }
            #expect(BillsPage.warn(bill, book) == c["warn"]?.text, "\(c["name"]?.text ?? "")")
        }
    }

    @Test func theAccountThatThePersonTookIsNotAskedAboutAgainAndTheWarningIsAboutIt() throws {
        let data = try vectors("bills-ways"), today = data["today"]?.text ?? ""
        for c in try #require(data["chosen"]?.items) {
            let name = c["name"]?.text ?? "", i = try info(c["info"]), want = try #require(c["want"]), store = try Store.temporary(), book = try seen(c["seen"]?.items?.compactMap(\.text) ?? [], i.payee, store)
            let read = BillRead.read([(c["text"]?.text ?? "").components(separatedBy: "\n")], codes: c["codes"]?.items?.compactMap(\.text) ?? [], today: today), card = read.with(BillsPage.said(i))
            #expect([card.account.value, card.differs.map(\.field).joined(separator: ","), book.other(than: card, UUID()) ?? "", card.amount.value] == ["account", "asks", "before", "amount"].map { want[$0]?.text }, "\(name)")
            #expect(card.paid == nil && card.left == nil, "\(name), nothing is paid by itself")
            if let w = c["differs"] {
                let d = try #require(card.differs.first, "\(name)")
                #expect([d.code, d.print] == [w["code"]?.text, w["print"]?.text], "\(name)")
                for print in [false, true] { var b = card; b.settle(d, print: print); #expect(b.account.value == (print ? d.print : d.code) && b.differs.isEmpty, "\(name), print \(print)") }
            }
            if card.differs.isEmpty { for code in [PaymentPicture.code(card), card.code?.text].compactMap(\.self) { #expect(BillCode.read(code)?.account == want["account"]?.text, "\(name), to the bank app") } }
        }
    }

    @Test func aLatePaperThatAnEarlierVersionTurnedAwayIsABillAfterItIsReadAgain() async throws {
        let c = try #require(vectors("bills-ways")["late"]?.items?[1]["papers"]?.items?.first), store = try Store.temporary(), w = work(store) { _ in answer(c) }, f = w.startBills()
        // The flag of the one reading after the update is spent, so nothing happens by itself.
        var told = f.told; told.billsAgain = true; f.told = told
        var m = FolderPapers.added(.camera, "Paper", nil, now: now.addingTimeInterval(-60), text: c["text"]?.text ?? "")
        m.id = f.numbered(); m.read = true; m.readAt = now.addingTimeInterval(-50); f.mails = [m]
        f.entries = [FolderEntry(id: f.numbered(), kind: .event, label: "", words: "Pay Riverside Energy, 84.00 EUR", quote: "Pay by 17 November 2026", mail: m.id, at: m.at)]
        try await w.read(f.id)
        #expect(cases(f).isEmpty && BillMail.mailLine(f.mails[0], entries: f.entries, today: Day("2026-12-22")!, papers: f.mails) == BillMail.noBill)
        w.readAgain(f.id, m.id)
        try await w.read(f.id)
        #expect(cases(f).map(\.state) == ["Late, 35 days"] && !f.entries.contains { $0.kind == .event })
    }

    /// A bill of the shared cases, which write only what is set.
    private func info(_ o: JSON?) throws -> FolderBill.Info { try JSONDecoder().decode(FolderBill.Info.self, from: Data(try #require(o).encoded.utf8)) }

    @Test func theSumThatThePersonTypedIsOnThePageOnThePaymentCardAndInWhatGoesToTheBankApp() throws {
        let data = try vectors("bills-ways"), all = try #require(data["typed"]?.items), today = Day(data["today"]?.text ?? "")!
        for c in all {
            let name = c["name"]?.text ?? "", i = try info(c["info"]), sum = c["sum"]?.text, page = BillCases.case(1, i, paid: nil, today: today), code = BillsPage.code(i)
            func fits(_ text: String?) -> Bool { text.flatMap(BillCode.read).map { $0.amount == nil || $0.amount == sum } ?? true }
            #expect(page.amount == "\(sum ?? "") \(i.currency)", "\(name)")
            #expect(BillsPage.ways(page).map(\.rawValue) == c["ways"]?.items?.compactMap(\.text), "\(name), ways")
            #expect(BillsPage.details(i).amount.value == sum, "\(name), copy")
            #expect(code.map { $0.amount.value ?? "" } == c["code"]?.text && fits(code.flatMap(PaymentPicture.code)) && fits(code?.code?.text), "\(name), code")
            let read = BillRead.read([(c["text"]?.text ?? "").components(separatedBy: "\n")], codes: c["codes"]?.items?.compactMap(\.text) ?? [], today: today.iso), own = BillsPage.own(i)
            guard let want = c["card"]?.text else { #expect(own == nil, "\(name), the card reads the paper"); continue }
            let card = read.yours(try #require(own))
            #expect(card.amount.value == want && card.currency == i.currency && card.kind == .pay, "\(name), card: \(card.amount) \(card.currency) \(card.kind)")
            #expect(card.amount.mark == .typed && !card.differs.contains { $0.field == "amount" }, "\(name), whose sum")
            #expect(fits(PaymentPicture.code(card)) && fits(card.code?.text), "\(name), to the bank app")
            #expect(PaymentPicture.link(card).map { $0.absoluteString.contains(want) } ?? true, "\(name), link")
        }
    }

    @Test func whatThePersonSaidOfTheBillInAMailHoldsForTheBillOfItsPaper() throws {
        for c in try #require(vectors("bills-ways")["carried"]?.items) { #expect(FolderBill.carried(try info(c["new"]), try info(c["old"])) == (try info(c["want"])), "\(c["name"]?.text ?? "")") }
    }

    @Test func theCodeOfAPaperIsKeptAlsoWhenNoWordsWereReadYet() async throws {
        let code = "upi://pay?pa=mueller.telecom@bank&pn=Mueller%20Telecom&am=799.00&cu=INR"
        let q = CIFilter.qrCodeGenerator(); q.message = Data(code.utf8); q.correctionLevel = "M"
        let big = try #require(q.outputImage).transformed(by: .init(scaleX: 8, y: 8)), qr = try #require(CIContext().createCGImage(big, from: big.extent))
        let pdf = UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: 595, height: 842)).pdfData { c in c.beginPage(); UIImage(cgImage: qr).draw(in: CGRect(x: 100, y: 100, width: 250, height: 250)) }
        let store = try Store.temporary(), w = work(store) { _ in #"{"entries":[]}"# }, f = w.startBills()
        var p = FolderPapers.added(.shared, "Bill.pdf", try FolderFiles.put(store, pdf, PaperFile.pdf, complete: false), now: now)
        p.id = f.numbered(); p.filed = now
        f.mails = [p]
        await w.codes(f.id)
        #expect(f.mails.first?.codes == [code] && FolderBill.codes(f.mails[0]) == [code])
    }

    @Test func aMailThatGaveNoBillBeforeTheUpdateIsReadOnceMore() async throws {
        let data = try vectors("bills-ways"), c = try #require(data["cases"]?.items?[1]), store = try Store.temporary()
        var asked = 0, away = true
        let w = work(store) { system in
            if away { throw ToolFault("server down") }
            if system.contains(BillPaper.reading) { asked += 1 }
            return answer(c)
        }
        let f = w.startBills()
        var old = mail(f, c["text"]?.text ?? "", sender: data["sender"]?.text ?? ""), out = old
        old.read = true; old.readAt = now.addingTimeInterval(-1)
        out.id = f.numbered(); out.uid = out.id; out.messageId = "<out@tel.example>"; out.read = true; out.readAt = old.readAt
        f.mails = [old, out]
        var gone = FolderEntry(id: f.numbered(), kind: .money, label: "", words: "A sum", quote: "Amount due USD 12.50", mail: out.id, at: now)
        gone.fix = .gone
        f.entries = [gone]
        // Without the server the mails wait, and their second reading is not used up.
        _ = try? await w.read(f.id)
        #expect(cases(f).isEmpty)
        away = false
        try await w.read(f.id)
        #expect(asked == 1 && cases(f).count == 1 && cases(f).first?.papers.map(\.mail) == [old.id], "what the person took out is not read again")
        try await w.read(f.id)
        #expect(asked == 1, "only once")
    }

    /// Your bills with a bill of March that was found today.
    private func one(_ store: Store, _ kind: String = "", _ change: (inout FolderMail) -> Void = { _ in }) -> Folder {
        let w = work(store) { _ in #"{"entries":[]}"# }, f = w.startBills()
        var m = mail(f, "Stromwerk Beispiel\nRechnung Nr. R-1", sender: "billing@stromwerk.example", at: When.date("2026-03-01T12:00:00Z")!)
        m.read = true; m.readAt = now
        change(&m)
        f.mails = [m]
        let i = FolderBill.Info(payee: "Stromwerk Beispiel", amount: "84.00", currency: "EUR", due: "2026-03-10", kind: kind)
        var step = FolderEntry(id: f.numbered(), kind: .step, label: FolderBill.pay, words: FolderBill.words(i), quote: "R-1", mail: m.id, at: m.at)
        step.yours = true; step.due = i.due; step.plan = FolderBill.write(i)
        f.entries = [step]
        return f
    }

    @Test func aBillFoundLongPastItsDayIsNotCalledLateAndGivesNoNotice() async throws {
        let store = try Store.temporary(), other = try Store.temporary()
        let f = one(store), c = try #require(cases(f).first)
        #expect(c.state == "Paid? Not known" && c.unknown && c.open && c.lamp == .off)
        #expect(c.spoken.contains("Paid? Not known.") && BillCases.next([c], 3).isEmpty)
        #expect(cases(one(other, BillJoin.reminder)).first?.unknown == false)
    }

    @Test func aBillOfWhichNobodyKnowsWhetherItIsPaidIsNobodysTurnAndCountsInNoSum() async throws {
        let store = try Store.temporary(), other = try Store.temporary(), today = Day("2026-12-22")!
        let f = one(store), state = FolderState(f.mails, f.entries, zone: zone)
        #expect(state.stepCards.count == 1 && state.openSteps.isEmpty && state.next == nil)
        #expect(!state.own(now).contains("Your turn"))
        let m = BillTotals.month(cases(f), today: today)
        #expect(m.due.isEmpty && m.unknown.count == 1 && BillTotals.line(m) == "December: 1 old bill may be paid already, so it is not in this total.")
        let page = FolderAsk.page(FolderWhole(f, zone: zone), room: 8_000)
        #expect(!page.contains("Whose turn") && page.contains("nobody knows whether it is paid"), "\(page)")
        let book = FolderBook("Your bills", said: "", state, parts: [.dates, .timeline], papers: [], now: now).text
        #expect(!book.contains("to do") && !book.contains("To do") && book.contains("not known if paid"), "\(book)")
        // A reminder says that it is not paid.
        let late = one(other, BillJoin.reminder)
        #expect(FolderState(late.mails, late.entries, zone: zone).openSteps.count == 1 && BillTotals.month(cases(late), today: today).due.map(\.cents) == [8_400])
    }

    @Test func anOldPaperThatThePersonPutsInIsLateAndNotUnknown() async throws {
        let store = try Store.temporary(), other = try Store.temporary()
        let c = try #require(cases(one(store) { $0.paper = .camera; $0.byPerson = true }).first)
        #expect(!c.unknown && c.state == "Late, 287 days")
        let f = one(other) { $0.paper = .mail; $0.part = 77 }
        var with = mail(f, "", sender: "billing@stromwerk.example"); with.id = 77
        f.mails += [with]
        #expect(cases(f).first?.unknown == true, "one that came with a mail is as old as that mail")
    }

    @Test func aBillOfWhichNobodyKnowsWhetherItIsPaidCanBeMarkedPaidAndUndoTakesItBack() async throws {
        let store = try Store.temporary(), f = one(store), w = work(store) { _ in #"{"entries":[]}"# }, step = try #require(cases(f).first).id
        let done = try #require(w.done(f, step: step), "nothing was kept")
        #expect(cases(f).first?.open == false)
        #expect(w.done(f, step: step) == nil, "it is paid already")
        w.untell(f, [done])
        #expect(cases(f).first?.unknown == true)
    }

    @Test func aBillThatThePersonSaysIsNotPaidYetIsOpenWithItsDayAndUndoTakesItBack() async throws {
        let store = try Store.temporary(), f = one(store), w = work(store) { _ in #"{"entries":[]}"# }, today = Day("2026-12-22")!
        let step = try #require(cases(f).first).id, old = try #require(w.notPaidYet(f, step: step), "nothing was kept")
        #expect(cases(f).first?.state == "Late, 287 days" && cases(f).first?.unknown == false)
        let state = FolderState(f.mails, f.entries, zone: zone)
        #expect(state.openSteps.map(\.id) == [step] && state.next?.yours == true && state.own(now).contains("Your turn"))
        let m = BillTotals.month(cases(f), today: today)
        #expect(m.due.map(\.cents) == [8_400] && m.unknown.isEmpty)
        #expect(w.notPaidYet(f, step: step) == nil, "it is open already")
        await w.undo(f, entries: [old])
        #expect(cases(f).first?.unknown == true && BillTotals.month(cases(f), today: today).due.isEmpty)
    }
}
