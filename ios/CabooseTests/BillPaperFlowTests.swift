import Foundation
import Testing
@testable import Caboose

/// From the model's shared answers in bills.json through the reading, FolderBill.merge, BillJoin.match and the month line:
/// what a paper gives, how a receipt joins its invoice, and that a paper that settles a case leaves no open step or reminder.
/// The same as `BillPaperFlowTest` of the Android app.
@MainActor struct BillPaperFlowTests {
    private let zone = TimeZone(identifier: "UTC")!
    private func papers() throws -> [JSON] { try #require(try vectors("bills")["join"]?["papers"]?.items) }
    private func paper(_ id: Int, _ at: Date, _ text: String) -> FolderMail {
        var p = FolderPapers.added(.camera, "Paper", nil, now: at, text: text)
        p.id = id; p.read = true
        return p
    }
    private func parsed(_ c: JSON, _ p: FolderMail) -> [FolderEntry] {
        let text = (c["text"]?.items ?? []).compactMap(\.text).joined(separator: "\n")
        let raw = c["answer"].flatMap { $0.fields == nil ? nil : $0.encoded } ?? ""
        return (FolderRead.parsed(raw, [.init(mail: p, text: text)], zone: zone) ?? []).map { var e = $0; e.mail = p.id; return e }
    }

    @Test func theModelsCheckedReadingGivesThePapersFieldsInTheFolder() throws {
        for c in try papers() {
            let id = c["id"]?.text ?? "", e = try #require(c["expect"])
            let text = (c["text"]?.items ?? []).compactMap(\.text).joined(separator: "\n")
            let p = paper(1, Date(timeIntervalSince1970: 1_700_000_000), text)
            let read = parsed(c, p)
            let said = BillPaper.read(read, paper: p.id)
            let bill = FolderBill.read(text, today: Day("2026-12-22")!, said: said)
            let want = e["bill"]?.flag ?? (e["kind"]?.text != BillPaper.other)
            #expect((bill != nil) == want, "\(id)")
            guard want, let bill else { #expect(FolderBill.merge(p, read, bill, said).compactMap(FolderBill.of).isEmpty, "\(id)"); continue }
            let info = try #require(FolderBill.merge(p, read, bill, said).compactMap(FolderBill.of).first)
            let money = BillMail.splitMoney(e["amount"]?.text ?? ""), kind = e["kind"]?.text ?? ""
            let day = [BillPaper.debit, BillPaper.receipt, BillPaper.paid].contains(kind) ? info.paid : info.due
            #expect([info.payee, info.amount, info.currency, day, info.paper, info.paperWord] == [e["payee"]?.text ?? "", money.amount, money.currency, e["day"]?.text ?? "", kind, e["word"]?.text ?? ""], "\(id)")
            if let a = e["account"]?.text { #expect(info.account == a, "\(id)") }
            if let n = e["number"]?.text { #expect(info.number == n, "\(id)") }
        }
    }

    @Test func aReceiptFromTheModelsAnswerJoinsItsInvoiceAndTheMonthCountsItOnce() throws {
        let all = try papers()
        let invoiceVector = try #require(all.first { $0["id"]?.text == "invoice-with-fields" })
        let receiptVector = try #require(all.first { $0["id"]?.text == "receipt-with-day" })
        let today = try #require(Day("2026-12-22"))
        let invoiceText = (invoiceVector["text"]?.items ?? []).compactMap(\.text).joined(separator: "\n")
        let receiptText = (receiptVector["text"]?.items ?? []).compactMap(\.text).joined(separator: "\n")
        let invoicePaper = paper(1, Date(milliseconds: 1_000), invoiceText)
        let receiptPaper = paper(2, Date(milliseconds: 2_000), receiptText)
        let invoiceRead = parsed(invoiceVector, invoicePaper), receiptRead = parsed(receiptVector, receiptPaper)
        let invoiceSaid = BillPaper.read(invoiceRead, paper: invoicePaper.id)
        let receiptSaid = BillPaper.read(receiptRead, paper: receiptPaper.id)
        let invoiceBill = try #require(FolderBill.read(invoiceText, today: today, said: invoiceSaid))
        let receiptBill = try #require(FolderBill.read(receiptText, today: today, said: receiptSaid))
        var invoiceStep = try #require(FolderBill.merge(invoicePaper, invoiceRead, invoiceBill, invoiceSaid).compactMap(FolderBill.of).first)
        var receiptStep = try #require(FolderBill.merge(receiptPaper, receiptRead, receiptBill, receiptSaid).compactMap(FolderBill.of).first)
        var invoiceEntry = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(invoiceStep), quote: "Paper", mail: invoicePaper.id, at: invoicePaper.at)
        invoiceEntry.id = 10; invoiceEntry.yours = true; invoiceEntry.due = invoiceStep.due; invoiceEntry.plan = FolderBill.write(invoiceStep)
        let invoiceInfo = invoiceStep
        #expect([invoiceInfo.payee, invoiceInfo.amount, invoiceInfo.currency, invoiceInfo.due, invoiceInfo.account, invoiceInfo.number, invoiceInfo.paper, invoiceInfo.paid] ==
                ["Stromwerk Beispiel", "84.00", "EUR", "2026-12-30", "DE89370400440532013000", "R-100", BillPaper.pay, ""])
        #expect([receiptStep.payee, receiptStep.amount, receiptStep.currency, receiptStep.paid, receiptStep.number, receiptStep.paper] ==
                ["", "84.00", "EUR", "2026-12-21", "R-100", BillPaper.receipt])
        let verdict = BillJoin.match(receiptStep, BillJoin.groups([(invoiceEntry, invoiceInfo)]))
        #expect(verdict == .same(head: 10, rule: 1))
        if case .same(let head, let rule) = verdict { receiptStep.join = BillJoin.same; receiptStep.into = head; receiptStep.rule = rule }
        var receiptEntry = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(receiptStep), quote: "Paper", mail: receiptPaper.id, at: receiptPaper.at)
        receiptEntry.id = 20; receiptEntry.yours = true; receiptEntry.due = receiptStep.due; receiptEntry.plan = FolderBill.write(receiptStep)
        let state = FolderState([invoicePaper, receiptPaper], [invoiceEntry, receiptEntry], zone: zone)
        let cases = BillCases.of(state, zone: zone, today: today)
        #expect(cases.count == 1)
        #expect(cases.first?.state == "Paid 21 Dec, by mail")
        #expect(cases.first?.amount == "84.00 EUR")
        #expect(cases.first?.open == false && cases.first?.info.paper == BillPaper.receipt)
        #expect(cases.first?.papers.map(\.label) == ["Invoice", "Receipt"])
        #expect(BillTotals.line(BillTotals.month(cases, today: today)) == "December: 84.00 EUR paid.")
    }

    @Test func aPaperWithNoKindFromTheModelKeepsTheBillRuleAndACreditNoteStaysNoBill() throws {
        let today = try #require(Day("2026-12-22"))
        let credit = "Musterstrom GmbH\nGutschrift\nGesamtbetrag 30,00 EUR\nIBAN der Musterstrom GmbH: DE71 1102 2033 0123 4567 89"
        #expect(FolderBill.read(credit, today: today, said: BillPaper.Read()) == nil)
        let invoice = "Stromwerk Beispiel\nRechnung R-100\nGesamtbetrag 84,00 EUR\nIBAN: DE89 3704 0044 0532 0130 00"
        #expect(FolderBill.read(invoice, today: today, said: BillPaper.Read()) != nil)
    }

    @Test func aSettledPaperTakesNoAccountOrPayeeFromTheBillRules() throws {
        let today = try #require(Day("2026-12-22"))
        let text = "Telefon Beispiel GmbH\nRechnungsbetrag 19,99 EUR\nIBAN: DE89 3704 0044 0532 0130 00"
        let said = BillPaper.Read(kind: BillPaper.debit, amount: BillPaper.Field(value: "19.99", quote: "Rechnungsbetrag 19,99 EUR"))
        let bill = try #require(FolderBill.read(text, today: today, said: said))
        #expect(bill.account.value == nil)
    }

    @Test func aReceiptWithoutModelFieldsTakesTheOneTotalOfItsPageAndNoName() throws {
        let today = try #require(Day("2026-12-22"))
        let text = "StreamBox\nIhre Monatsübersicht\nGesamtbetrag 12,99 EUR"
        let said = BillPaper.Read(kind: BillPaper.receipt)
        let bill = try #require(FolderBill.read(text, today: today, said: said))
        #expect(bill.amount.value == "12.99" && bill.payee.value == nil)
    }

    /// The cases of bill-differ.json, which the Android app runs too.
    @Test func anAmountThatTheModelAndTheRulesReadOtherwiseIsOneToCheck() throws {
        let d = try vectors("bill-differ"), today = try #require(Day(d["today"]?.text ?? ""))
        let p = paper(1, Date(milliseconds: 1_000), (d["text"]?.items ?? []).compactMap(\.text).joined(separator: "\n"))
        for c in try #require(d["cases"]?.items) {
            let said = BillPaper.Read(kind: BillPaper.pay, amount: BillPaper.Field(value: c["amount"]?.text ?? "", quote: "x"), currency: BillPaper.Field(value: c["money"]?.text ?? "", quote: "x"), due: BillPaper.Field(value: c["due"]?.text ?? "", quote: "x"))
            let i = try #require(FolderBill.merge(p, [], FolderBill.read(p.text, today: today, said: said), said).compactMap(FolderBill.of).first)
            let name = c["name"]?.text ?? "", want = c["want"]
            #expect([i.amount, i.currency, i.due] == ["amount", "currency", "due"].map { want?[$0]?.text ?? "" }, "\(name)")
            #expect(i.check == want?["check"]?.flag, "\(name)"); #expect(i.counted == want?["counted"]?.flag, "\(name)")
        }
    }

    private struct Settled { let kind: String, payee: String, amount: String, paid: String, line: String, state: String }

    @Test func aPaperThatSettlesACaseLeavesNoOpenStepReminderOrPayByLine() throws {
        let today = try #require(Day("2026-12-22"))
        let cases = [
            Settled(kind: BillPaper.receipt, payee: "StreamBox", amount: "12.99", paid: "2026-12-21", line: "A bill from StreamBox, 12.99 EUR, paid 21 Dec, by mail.", state: "Paid 21 Dec, by mail"),
            Settled(kind: BillPaper.debit, payee: "Telefon Beispiel GmbH", amount: "19.99", paid: "2026-12-22", line: "A bill from Telefon Beispiel GmbH, 19.99 EUR, collected on 22 Dec.", state: "Collected on 22 Dec"),
            Settled(kind: BillPaper.paid, payee: "Stromwerk Beispiel", amount: "84.00", paid: "2026-12-20", line: "A bill from Stromwerk Beispiel, 84.00 EUR, paid 20 Dec, by mail.", state: "Paid 20 Dec, by mail"),
            Settled(kind: BillPaper.paid, payee: "Stromwerk Beispiel", amount: "84.00", paid: "", line: "A bill from Stromwerk Beispiel, 84.00 EUR, paid, by mail.", state: "Paid, by mail"),
        ]
        for s in cases {
            let info = FolderBill.Info(payee: s.payee, amount: s.amount, currency: "EUR", due: "2026-12-26", paper: s.kind, paid: s.paid)
            let p = paper(1, Date(milliseconds: 1_000), "Paper")
            var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(info), quote: "Paper", mail: p.id, at: p.at)
            e.id = 1; e.yours = true; e.due = info.due; e.plan = FolderBill.write(info)
            let state = FolderState([p], [e], zone: zone)
            #expect(state.stepCards.isEmpty, "\(s.kind)")
            #expect(state.openSteps.isEmpty, "\(s.kind)")
            let remind = FolderRemind(state, .init(), seen: .distantFuture, now: try #require(Moment("2026-12-23T09:00")))
            #expect(remind.lines(remind.notice, looked: true).isEmpty, "\(s.kind)")
            #expect(FolderBill.line(boxes: [], said: "", state, today: today) == s.line)
            #expect(BillCases.of(state, zone: zone, today: today).first?.state == s.state)
        }
    }
}
