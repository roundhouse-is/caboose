import Foundation
import Testing
@testable import Caboose

/// When a person is asked to look at the sum of a bill, and why (bills-check.json, which both apps are held to), for a new bill and for a kept one. The
/// same as `BillCheckTest` of the Android app.
@MainActor struct BillCheckTests {
    private let zone = TimeZone(identifier: "UTC")!, now = When.date("2026-12-22T12:00:00Z")!, today = Day("2026-12-22")!
    private func list(_ k: String) throws -> [JSON] { let l = try #require(vectors("bills-check")[k]?.items); #expect(!l.isEmpty); return l }
    private func s(_ c: JSON?, _ k: String) -> String { c?[k]?.text ?? "" }

    private func paper(_ c: JSON, _ id: Int = 1) -> FolderMail {
        var m = FolderMail(id: id, box: 0, uid: id, messageId: "", sender: "", name: "", subject: "Scan", at: now, text: s(c, "text"), place: .inside)
        m.paper = .camera; m.found = now; m.codes = c["codes"]?.items?.compactMap(\.text)
        return m
    }
    /// The step that the folder keeps of the paper of `c` when the server read `server`, blank for nothing.
    private func step(_ c: JSON, _ server: String, _ id: Int = 1) throws -> FolderEntry {
        let m = paper(c, id)
        var said = BillPaper.Read(); said.kind = BillPaper.pay; said.payee.value = "Riverside Energy"; said.amount.value = server; said.due.value = "2027-01-10"
        var e = try #require(FolderBill.merge(m, [], FolderBill.read(m.text, today: today, said: said, codes: FolderBill.codes(m)), said).first { FolderBill.of($0) != nil })
        e.id = id
        return e
    }
    private func info(_ e: FolderEntry?) throws -> FolderBill.Info { try #require(e.flatMap(FolderBill.of)) }
    /// `e` as version 0.18.1 kept it, which put this check on every sum that nothing else confirmed.
    private func old(_ e: FolderEntry, typed: Bool = false) throws -> FolderEntry {
        var x = e, i = try info(e); i.check = !typed; i.why = ""; i.noPay = ""; i.typed = typed ? [FolderBill.amount] : []
        x.plan = FolderBill.write(i); return x
    }
    private func again(_ e: FolderEntry, _ m: FolderMail) throws -> FolderEntry { try #require(FolderBill.rechecked([try old(e)], [m])?.first) }
    private func cases(_ m: FolderMail, _ e: FolderEntry) -> [BillCase] { BillCases.of(FolderState([m], [e], zone: zone), zone: zone, today: today) }

    @Test func theQuestionOnThePageFitsItsReason() throws {
        for c in try list("asks") {
            let why = s(c, "why"), i = FolderBill.Info(payee: "Riverside Energy", amount: "84.00", currency: "EUR", due: "2027-01-10", check: true, why: why, noPay: ["credit", "collected"].contains(why) ? why : "")
            #expect(BillsPage.ask(i).rawValue == s(c, "ask") && BillsPage.question(i) == s(c, "title") && BillsPage.need(BillCases.case(1, i, paid: nil, today: today)) == s(c, "need"), "\(why)")
        }
        // Whether it has to be paid comes before a sum that could not be read.
        var none = FolderBill.Info(payee: "Riverside Energy", due: "2027-01-10")
        #expect(BillsPage.question(none) == "What is the total?")
        none.check = true; none.why = "credit"; #expect(BillsPage.question(none) == "Do you have to pay this?")
        #expect(BillsPage.question(FolderBill.Info(payee: "Riverside Energy", amount: "84.00")) == "Until when do you have to pay?")
    }

    @Test func anAnswerEndsItsQuestionAndWhatElseIsInDoubtIsAskedNext() async throws {
        for c in try list("answers") {
            let name = s(c, "name"), want = try #require(c["want"]), store = try Store.temporary()
            let desk = MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox here") })
            let w = FolderWork(store: store, mail: desk, model: { throw ToolFault("no model here") }, now: { now }, zone: zone, language: "English"), f = w.startBills()
            let m = paper(c), e = try step(c, s(c, "server"))
            f.mails = [m]; f.entries = [e]
            func here() throws -> FolderBill.Info { try info(f.entries.first { $0.id == e.id }) }
            var whys = [try here().why], before: FolderEntry?
            for a in c["answers"]?.items?.compactMap(\.text) ?? [] {
                let both = FolderBill.accounts(m.text, FolderBill.codes(m))
                before = switch a {
                case "pay": w.fillBill(f, step: e.id, owed: true)
                case "taken": w.fillBill(f, step: e.id, taken: true)
                default: w.fillBill(f, step: e.id, account: (a == "print" ? both?.print : both?.code) ?? "")
                }
                whys.append(try here().why)
            }
            let i = try here(), x = try #require(BillCases.of(FolderState(f.mails, f.entries, zone: zone), zone: zone, today: today).first)
            #expect(whys == want["whys"]?.items?.compactMap(\.text), "\(name): \(whys)")
            #expect(i.account == s(want, "account") && i.paper == s(want, "paper") && i.check == !i.why.isEmpty && i.noPay.isEmpty, "\(name)")
            if let state = want["state"]?.text { #expect(x.state == state && !x.open, "\(name): \(x.state)") }
            // The code of another account is no way to pay any more.
            if x.open { #expect(BillsPage.code(i)?.account.value == i.account, "\(name)") }
            await w.undo(f, entries: [try #require(before)])
            #expect(try here().why == whys[whys.count - 2], "\(name), Undo")
            _ = w.fillBill(f, step: e.id, nothing: true)
            #expect(FolderState(f.mails, f.entries, zone: zone).openSteps.isEmpty, "\(name), nothing to pay")
        }
    }

    @Test func anAccountThatThePersonDidNotTakeOrHasNotTakenYetGoesToNoChatAndNoExport() async throws {
        let c = try #require(try list("answers").first { s($0, "name") == "the account in the code is the right one" }), m = paper(c), both = try #require(FolderBill.accounts(m.text, FolderBill.codes(m)))
        // What is kept is the account in print, or the one in the code.
        for kept in [both.print, both.code] { for taken in ["", both.print, both.code] {
            let store = try Store.temporary(), desk = MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox here") })
            let w = FolderWork(store: store, mail: desk, model: { throw ToolFault("no model here") }, now: { now }, zone: zone, language: "English"), f = w.startBills()
            var e = try step(c, "84.00 EUR"), i = try info(e)
            i.account = kept; e.plan = FolderBill.write(i)
            let shown = PaymentPicture.spaced(kept)
            f.mails = [m]; f.entries = [e, FolderEntry(id: e.id + 100, kind: .number, label: "account", words: "Account", value: shown, quote: "IBAN", mail: m.id, at: m.at)]
            if !taken.isEmpty { _ = w.fillBill(f, step: e.id, account: taken) }
            let state = FolderState(f.mails, f.entries, zone: zone), right = taken == kept, name = "kept \(kept), took \(taken)"
            #expect(state.numbers.contains { $0.value == shown } == right, "\(name)")
            let whole = FolderWhole(f, zone: zone)
            #expect(FolderAsk.card(whole, room: 4_000).contains(shown) == right && FolderAsk.page(whole, room: 8_000).contains("Account: \(shown)") == right, "\(name), chat: \(FolderAsk.page(whole, room: 8_000))")
            #expect(FolderBook("Your bills", said: "", state, parts: [.numbers], papers: [], now: now).text.contains(shown) == right, "\(name), export")
        } }
    }

    @Test func aPlainBillIsToPayNextAndOnlyAWrongSumIsAskedAbout() throws {
        for c in try list("plain") {
            let m = paper(c), money = "\(s(c, "amount")) \(s(c, "currency"))"
            // A sum that only the rules read is enough when the paper explains its other sums.
            let alone = try info(try step(c, ""))
            #expect("\(alone.amount) \(alone.currency)" == money && alone.why == s(c, "alone"), "\(s(c, "name")), alone: \(alone.amount) \(alone.currency) \(alone.why)")
            for server in s(c, "alone").isEmpty ? [money, ""] : [money] {
                let new = try step(c, server)
                for e in [new, try again(new, m)] {
                    let i = try info(e), x = cases(m, e), name = "\(s(c, "name")), server \"\(server)\": \(i.amount) \(i.currency) \(i.why)"
                    #expect("\(i.amount) \(i.currency)" == money && i.why.isEmpty && !i.check, "\(name)")
                    #expect(BillsPage.next(x).count == 1 && BillsPage.needs(x).isEmpty && BillsPage.notCounted(x).isEmpty, "\(name)")
                    let l = BillTotals.month(x, today: Day("2027-01-05")!)
                    #expect(l.due.map(\.cents) == [BillTotals.cents(s(c, "amount"))] && l.check.isEmpty, "\(name)")
                }
            }
            let wrong = try step(c, "\(s(c, "wrong")) \(s(c, "currency"))")
            for e in [wrong, try again(wrong, m)] { let why = try info(e).why; #expect(why == FolderBill.readings && BillsPage.needs(cases(m, e)).count == 1, "\(s(c, "name")), a wrong sum: \(why)") }
        }
    }

    @Test func aBillIsAskedAboutForATrueReasonWhichItsPageNames() throws {
        let says = try vectors("bills-check")["says"]
        for c in try list("cases") {
            let name = s(c, "name"), want = c["want"], m = paper(c), e = try step(c, s(c, "server")), i = try info(e)
            #expect(i.amount == s(want, "amount") && i.why == s(want, "why") && i.check == !i.why.isEmpty, "\(name): \(i.amount) \(i.why)")
            if i.check { #expect(BillsPage.checkWhy(i) == s(says, i.why), "\(name)") }
            let kept = try again(e, m), k = try info(kept)
            #expect(k.amount == s(want, "amount") && k.why == s(c, "kept") && k.check == !k.why.isEmpty, "\(name), kept: \(k.amount) \(k.why)")
            if k.check { #expect(BillsPage.checkWhy(k) == s(says, k.why), "\(name), kept") }
            #expect(FolderBill.rechecked([kept], [m]) == nil && FolderBill.rechecked([e], [m]) == nil, "\(name): looked at once")
            let typed = try old(e, typed: true)
            #expect(FolderBill.rechecked([typed], [m]) == nil, "\(name): a typed sum stays")
        }
    }

    @Test func theKeptBillsLoseAFalseQuestionOnceAlsoWithoutTheirPaperAndBehindTheWordsAboutTheBillOfTheMail() async throws {
        let store = try Store.temporary(), desk = MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox here") })
        let w = FolderWork(store: store, mail: desk, model: { FolderModel(room: 8_000) { _, _ in "" } }, now: { now }, zone: zone, language: "English"), f = w.startBills()
        let plain = try #require(try list("plain").first), two = try #require(try list("cases").first { s($0, "name").hasPrefix("all is paid,") })
        var ids: [Int] = []
        for (n, c) in [plain, two, two, plain].enumerated() {
            let id = f.numbered(); var m = paper(c, id), e = try old(try step(c, "", id))
            if n == 2 { m.text = "" }
            if n == 3 {
                var i = try info(e); let own = i
                i.amount = "50.00"; i.check = false; i.typed = [FolderBill.amount]; i.held = FolderBill.Held([FolderBill.amount], own, .init()); e.plan = FolderBill.write(i)
            }
            f.mails.append(m); f.entries.append(e); ids.append(id)
        }
        func all() throws -> [FolderBill.Info] { try ids.map { id in try info(f.entries.first { $0.id == id }) } }
        await w.recheckBills()
        var l = try all()
        #expect(l.map(\.why) == ["", FolderBill.sums, "", ""] && l.map(\.check) == [false, true, false, false])
        #expect(l[3].amount == "50.00" && !FolderBill.released(l[3]).check && FolderBill.released(l[3]).amount == "48.50")
        #expect(f.asks); let once = f.entries; await w.recheckBills(); #expect(f.entries == once)
        #expect(w.fillBill(f, step: ids[1], amount: "66,00", currency: "EUR") != nil); l = try all()
        #expect(l[1].amount == "66.00" && l[1].why.isEmpty && !l[1].check)
    }
}
