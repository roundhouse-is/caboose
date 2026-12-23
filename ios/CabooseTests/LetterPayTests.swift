import Foundation
import Testing
import UIKit
@testable import Caboose

/// A payment reminder and the chat tools that find the card pages of this chat, from the scan answer to the card and the tool answer.
@MainActor struct LetterPayTests {
    private let today = Day(.now, .current)
    private var last: Day { today.plus(days: 26) }
    private var appointment: Day { today.plus(days: 30) }
    private func printed(_ d: Day) -> String { String(format: "%02d.%02d.%d", d.day, d.month, d.year) }
    private var office: [String] {
        ["Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt", "Empfänger: Amt Beispielstadt", "Bitte zahlen Sie die Rechnung bis \(printed(last)).",
         "Gesamtbetrag 84,30 EUR", "Termin am \(printed(appointment)).", "IBAN DE89 3704 0044 0532 0130 00"]
    }
    private var said: String {
        #"{"sender":"Amt Beispielstadt","about":"It asks for 84.30 EUR and gives an appointment.","items":[{"kind":"do","words":"Pay the invoice","label":"pay","last_day":"\#(last.iso)","quote":"Bitte zahlen Sie die Rechnung bis \#(printed(last))."},{"kind":"appointment","words":"Talk at the office","value":"\#(appointment.iso)","quote":"Termin am \#(printed(appointment))."}]}"#
    }
    private func pdf(_ lines: [String], code: String? = nil) -> Data {
        UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: 595, height: 842)).pdfData { p in
            p.beginPage()
            for (i, l) in lines.enumerated() { (l as NSString).draw(at: CGPoint(x: 60, y: 60 + i * 22), withAttributes: [.font: UIFont.systemFont(ofSize: 11)]) }
            if let code { PaymentPicture.square(code, side: 840)?.draw(in: CGRect(x: 60, y: 400, width: 200, height: 200)) }
        }
    }
    private func settled(_ c: ChatModel) async { while c.scanning != nil { await c.scan?.value; await Task.yield() } }
    private func file(_ name: String, _ d: Data) throws -> URL {
        let f = URL.temporaryDirectory.appending(path: "\(UUID().uuidString)/\(name)")
        try FileManager.default.createDirectory(at: f.deletingLastPathComponent(), withIntermediateDirectories: true); try d.write(to: f)
        return f
    }
    private func scanned(_ s: StandIn, _ c: ChatModel) async {
        c.scan(pdf(office))
        await settled(c)
    }
    private func questionRequest(_ s: StandIn, _ words: String) -> (body: String, root: JSON)? {
        guard let chat = s.chats.first(where: { $0.body.contains(words) }), let root = JSON.parse(chat.body) else { return nil }
        return (chat.body, root)
    }

    @Test func aPaymentReminderHasItsAmountPayQuoteAndBillInTheChat() async throws {
        let s = try StandIn(.words(""), .words(said), .call("bill_read", "{}"), .words(#"{"payee":"Amt Beispielstadt","amount":"84.30","reference":"12345","due":"2026-12-28"}"#), .words("Here is the bill.")), (_, c) = try saved(s)
        await scanned(s, c)
        let note = try #require(c.entries.last?.letter)
        #expect(note.letter.owes && !note.letter.onlyPay && note.pays)
        let asked = try #require(note.letter.asked.first)
        #expect(asked.value == "" && asked.doubt == .compare && LetterSteps.options(asked) == ["84.30 EUR"])
        #expect(note.letter.main(today)?.quote == "Bitte zahlen Sie die Rechnung bis \(printed(last)).")
        // The tool finds this chat's letter card and shows the card of the bill from its pages.
        c.draft = "Show me the payment link"; c.send(); await c.wait()
        let b = try #require(c.entries.last?.bill)
        #expect(b.account.value == "DE89370400440532013000" && b.amount.value == "84.30")
        let q = try #require(questionRequest(s, "Show me the payment link"))
        let last = q.root["messages"]?.items?.last
        #expect(q.body.contains(PaperTail.letter) && q.body.components(separatedBy: PaperTail.letter).count == 2)
        #expect(!q.body.contains("Amt Beispielstadt") && !q.body.contains("DE89") && !q.body.contains("84,30"))
        #expect(last?["role"]?.text == "user" && last?["content"]?.text?.hasSuffix("\n\n" + PaperTail.letter) == true)
    }

    @Test func payItWaitsForTheUnconfirmedSumAndThenReadsTheBill() async throws {
        let s = try StandIn(.words(""), .words(said), .words(#"{"payee":"Amt Beispielstadt","amount":"84.30","reference":"12345"}"#), .words("Here is the bill.")), (_, c) = try saved(s)
        await scanned(s, c)
        let e = try #require(c.entries.last), n = try #require(e.letter)
        #expect(n.letter.asked.count == 1 && !n.letter.asked[0].sure)
        c.pay(e)
        #expect(c.scanning == nil && c.hint == "Confirm the amount first." && c.entries.count == 1)
        _ = c.fix(e) { $0.right($0.letter.asked[0], "84.30 EUR") }
        #expect(e.letter?.letter.asked[0].sure == true)
        c.pay(e)
        await settled(c)
        #expect(c.entries.count == 2 && c.entries.last?.bill?.amount.value == "84.30")
    }

    @Test func aLetterCardIsReadAgainByItsTool() async throws {
        let s = try StandIn(.words(""), .words(said), .call("letter_read", "{}"), .words(said), .words("It asks for payment.")), (_, c) = try saved(s)
        await scanned(s, c)
        #expect(c.entries.count == 1 && c.entries.last?.kind == .letter)
        c.draft = "What does this letter want?"; c.send(); await c.wait()
        #expect(c.entries.count(where: { $0.kind == .letter }) == 2)
        let asked = try #require(c.entries.last?.letter?.letter.asked.first)
        #expect(asked.value == "" && asked.doubt == .compare && LetterSteps.options(asked) == ["84.30 EUR"])
        #expect(c.entries.last?.letter?.here == false)
        let q = try #require(questionRequest(s, "What does this letter want?"))
        #expect(q.body.contains(PaperTail.letter) && q.body.components(separatedBy: PaperTail.letter).count == 2)
    }

    @Test func theCardLineOnlyChangesTheNewestMessage() throws {
        var turns = [Turn(role: .user, text: "Scan this"), Turn(role: .assistant, text: "The letter card is above."), Turn(role: .user, text: "Show me the payment link")]
        let plain = Prompt.replay(turns) { _ in nil }
        turns[2].tail = "\n\n" + PaperTail.letter
        let with = Prompt.replay(turns) { _ in nil }
        #expect(plain.dropLast().map { $0.encoded } == with.dropLast().map { $0.encoded })
        let lastPlain = plain.last, lastWith = with.last
        #expect(lastPlain?["content"]?.text == "Show me the payment link" && lastWith?["content"]?.text == "Show me the payment link\n\n" + PaperTail.letter)
    }

    @Test func theTailNamesTheNewestCardAndNothingOfIt() {
        let letter = Entry(order: 0, role: .system, kind: .letter, text: LetterNote(letter: Letter(sender: "Amt Beispielstadt")).text)
        letter.order = 1
        let bill = Entry(order: 0, role: .system, kind: .bill, text: Bill(payee: .init("Amt Beispielstadt", .compare), account: .init("DE89370400440532013000", .sum), amount: .init("84.30", .compare)).text)
        bill.order = 1
        let user = Entry(order: 2, role: .user, text: "Show me the payment link")
        #expect(PaperTail.line([letter, user], before: user, locked: false) == PaperTail.letter)
        #expect(PaperTail.line([bill, user], before: user, locked: false) == PaperTail.bill)
        #expect(PaperTail.line([letter, user], before: user, locked: true).isEmpty)
        let line = PaperTail.line([bill, user], before: user, locked: false)
        #expect(!line.contains("Amt Beispielstadt") && !line.contains("84.30") && !line.contains("DE89"))
        let empty = Entry(order: 1, role: .user, text: "Hello")
        #expect(PaperTail.line([empty], before: empty, locked: false).isEmpty)
    }

    @Test func theCardLineNeedsAPaperToolOfferedOnThePhone() async throws {
        let s = try StandIn(.words("Done.")), (a, c) = try saved(s)
        c.put(LetterNote(letter: Letter(sender: "Amt Beispielstadt", items: [])))
        a.settings.levels[LetterTool.name] = .off; a.settings.levels["bill_read"] = .off
        c.draft = "Show me the payment link"; c.send(); await c.wait()
        let q = try #require(questionRequest(s, "Show me the payment link"))
        #expect(!q.body.contains(PaperTail.letter) && !q.body.contains(PaperTail.bill))
    }

    @Test func aConfirmedSumIsTheBillAmountAndAsksToCompareWithAnotherPrintedSum() async throws {
        let last = today.plus(days: 26), pay = "Bitte zahlen Sie 78,50 EUR bis \(printed(last)), danach 84,30 EUR."
        let pages = ["Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt", pay, "Gebühr 50,00 EUR", "Betrag 34,30 EUR", "Gesamtbetrag 84,30 EUR", "IBAN DE89 3704 0044 0532 0130 00"]
        let quote = String(decoding: try JSONEncoder().encode(pay), as: UTF8.self)
        let said = "{\"sender\":\"Amt Beispielstadt\",\"about\":\"A payment is due.\",\"items\":[{\"kind\":\"do\",\"words\":\"Pay the invoice\",\"label\":\"pay\",\"last_day\":\"\(last.iso)\",\"quote\":\(quote)}]}"
        let s = try StandIn(.words(""), .words(said), .words(#"{"payee":"Amt Beispielstadt"}"#), .words("Here is the bill.")), (_, c) = try saved(s)
        c.scan(pdf(pages)); await settled(c)
        let e = try #require(c.entries.last), n = try #require(e.letter)
        let asked = try #require(n.letter.asked.first)
        #expect(LetterSteps.options(asked) == ["78.50 EUR", "84.30 EUR"])
        _ = c.fix(e) { $0.right(asked, "78.50 EUR") }
        #expect(e.letter?.letter.asked.first?.sure == true)
        c.pay(e); await settled(c)
        let b = try #require(c.entries.last?.bill)
        #expect(b.amount.value == "78.50" && b.amount.mark == .compare && b.currency == "EUR")
    }

    @Test func billReadOfALetterCardMarksTheUnconfirmedSumToCompare() async throws {
        let last = today.plus(days: 26)
        let pages = ["Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt", "Bitte zahlen Sie die Rechnung bis \(printed(last)).",
                     "Gebühr 50,00 EUR", "Betrag 34,30 EUR", "Gesamtbetrag 84,30 EUR", "IBAN DE89 3704 0044 0532 0130 00"]
        let said = #"{"sender":"Amt Beispielstadt","about":"A payment is due.","items":[{"kind":"do","words":"Pay the invoice","label":"pay","last_day":"\#(last.iso)","quote":"Bitte zahlen Sie die Rechnung bis \#(printed(last))."}]}"#
        let s = try StandIn(.words(""), .words(said), .call("bill_read", "{}"), .words(#"{"payee":"Amt Beispielstadt"}"#), .words("Here is the bill.")), (_, c) = try saved(s)
        c.scan(pdf(pages)); await settled(c)
        #expect(c.entries.last?.kind == .letter)
        c.draft = "Show me the bill"; c.send(); await c.wait()
        let b = try #require(c.entries.last?.bill)
        #expect(b.amount.value == "84.30" && b.amount.mark == .compare)
    }

    @Test func aSecondBillReadFromAnUnconfirmedBillCardKeepsTheCompareMark() async throws {
        let last = today.plus(days: 26)
        let pages = ["Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt", "Bitte zahlen Sie die Rechnung bis \(printed(last)).",
                     "Gebühr 50,00 EUR", "Betrag 34,30 EUR", "Gesamtbetrag 84,30 EUR", "IBAN DE89 3704 0044 0532 0130 00"]
        let said = #"{"sender":"Amt Beispielstadt","about":"A payment is due.","items":[{"kind":"do","words":"Pay the invoice","label":"pay","last_day":"\#(last.iso)","quote":"Bitte zahlen Sie die Rechnung bis \#(printed(last))."}]}"#
        let s = try StandIn(.words(""), .words(said), .call("bill_read", "{}"), .words(#"{"payee":"Amt Beispielstadt"}"#), .words("Here is the bill."),
                            .call("bill_read", "{}"), .words(#"{"payee":"Amt Beispielstadt"}"#), .words("Here is the bill again.")), (_, c) = try saved(s)
        c.scan(pdf(pages)); await settled(c)
        c.draft = "Show me the bill"; c.send(); await c.wait()
        #expect(c.entries.last?.bill?.amount.value == "84.30" && c.entries.last?.bill?.amount.mark == .compare)
        c.draft = "Show me the bill again"; c.send(); await c.wait()
        let again = try #require(c.entries.last?.bill)
        #expect(again.amount.value == "84.30" && again.amount.mark == .compare)
    }

    @Test func tryAgainKeepsTheConfirmedSumAndItsCompareMark() async throws {
        let last = today.plus(days: 26), pay = "Bitte zahlen Sie 78,50 EUR bis \(printed(last)), danach 84,30 EUR."
        let pages = ["Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt", pay, "Gebühr 50,00 EUR", "Betrag 34,30 EUR", "Gesamtbetrag 84,30 EUR", "IBAN DE89 3704 0044 0532 0130 00"]
        let quote = String(decoding: try JSONEncoder().encode(pay), as: UTF8.self)
        let said = "{\"sender\":\"Amt Beispielstadt\",\"about\":\"A payment is due.\",\"items\":[{\"kind\":\"do\",\"words\":\"Pay the invoice\",\"label\":\"pay\",\"last_day\":\"\(last.iso)\",\"quote\":\(quote)}]}"
        let s = try StandIn(.words(""), .words(said)), (_, c) = try saved(s)
        c.scan(pdf(pages)); await settled(c)
        let e = try #require(c.entries.last), n = try #require(e.letter)
        let asked = try #require(n.letter.asked.first)
        _ = c.fix(e) { $0.right(asked, "78.50 EUR") }
        s.sleep(true)
        c.pay(e); await settled(c)
        let billEntry = try #require(c.entries.last), bill = try #require(billEntry.bill)
        #expect(bill.amount.value == "78.50" && bill.amount.mark == .compare && bill.unread)
        c.again(billEntry); await settled(c)
        let again = try #require(c.entries.last?.bill)
        #expect(again.amount.value == "78.50" && again.amount.mark == .compare)
    }

    @Test func billReadOfALetterCardWithAConfirmedSumMatchingThePaperKeepsItsMark() async throws {
        let last = today.plus(days: 26)
        let pages = ["Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt", "Bitte zahlen Sie die Rechnung bis \(printed(last)).",
                     "Gebühr 50,00 EUR", "Betrag 34,30 EUR", "Gesamtbetrag 84,30 EUR", "IBAN DE89 3704 0044 0532 0130 00"]
        let said = #"{"sender":"Amt Beispielstadt","about":"A payment is due.","items":[{"kind":"do","words":"Pay the invoice","label":"pay","last_day":"\#(last.iso)","quote":"Bitte zahlen Sie die Rechnung bis \#(printed(last))."}]}"#
        let s = try StandIn(.words(""), .words(said), .call("bill_read", "{}"), .words(#"{"payee":"Amt Beispielstadt"}"#), .words("Here is the bill.")), (_, c) = try saved(s)
        c.scan(pdf(pages)); await settled(c)
        let e = try #require(c.entries.last)
        let asked = try #require(e.letter?.letter.asked.first)
        _ = c.fix(e) { $0.right(asked, "84.30 EUR") }
        c.draft = "Show me the bill"; c.send(); await c.wait()
        let b = try #require(c.entries.last?.bill)
        #expect(b.amount.value == "84.30" && b.amount.mark == .adds)
    }

    /// The paper prints 78.50 and its code says 84.30. The person scans it, asks what else it says, confirms 78.50 there, taps Pay it and picks one of the two.
    private func picked(print: Bool, then: (ChatModel, Entry) async throws -> Void) async throws {
        let pages = ["Musterstrom GmbH", "Bitte zahlen Sie 78,50 EUR.", "Gesamtbetrag 78,50 EUR", "IBAN DE71 1102 2033 0123 4567 89"]
        let said = #"{"sender":"Musterstrom GmbH","about":"A payment is due.","items":[{"kind":"do","words":"Pay the bill","label":"pay","quote":"Bitte zahlen Sie 78,50 EUR."}]}"#
        // The two empty answers are for the day to pay by, which the paper does not name.
        let s = try StandIn(.words(""), .words(said), .words("{}"), .call("bill_read", "{}"), .words("{}"), .words("Here is the bill.")), (_, c) = try saved(s)
        c.scan(pdf(pages, code: BillEyeTests.epc)); await settled(c)
        let scan = try #require(c.entries.last)
        #expect(scan.bill?.amount.value == "84.30")
        c.letter(of: scan); await settled(c)
        let letter = try #require(c.entries.last), asked = try #require(letter.letter?.letter.asked.first)
        _ = c.fix(letter) { $0.right(asked, "78.50 EUR") }
        c.pay(letter); await settled(c)
        let e = try #require(c.entries.last), open = try #require(e.bill)
        #expect(open.amount.value == "78.50" && open.differs == [.init(field: "amount", code: "84.30", print: "78.50")])
        c.settle(e, try #require(open.differs.first), print: print)
        try await then(c, e)
    }
    /// The bill, the code and the link that a bank app gets all say `sum`.
    private func pays(_ sum: String, _ b: Bill) throws {
        #expect(b.amount.value == sum && b.ready)
        let code = try #require(PaymentPicture.code(b))
        #expect(BillCode.read(code)?.amount == sum, "the code that is handed over")
        // Only a Slovak account has a link.
        var slovak = b; slovak.account.value = "SK6807200002891987426353"
        let link = try #require(PaymentPicture.link(slovak))
        #expect(BillCode.read(link.absoluteString)?.amount == sum, "the link that is handed over")
    }
    private func readAgain(_ c: ChatModel) async throws -> Entry {
        let before = c.entries.count(where: { $0.kind == .bill })
        c.draft = "Show me the bill"; c.send(); await c.wait()
        #expect(c.entries.count(where: { $0.kind == .bill }) == before + 1)
        return try #require(c.entries.last { $0.kind == .bill })
    }

    @Test func theSumOfTheCodeIsPaidWhenThePersonPicksTheCode() async throws {
        try await picked(print: false) { c, e in
            let b = try #require(e.bill)
            try pays("84.30", b)
            #expect(b.amount.mark == .code)
            #expect(try await readAgain(c).bill?.amount.value == "84.30", "a second bill_read keeps it")
        }
    }

    @Test func theSumOfThePrintIsPaidWhenThePersonPicksThePrint() async throws {
        try await picked(print: true) { c, e in
            try pays("78.50", try #require(e.bill))
            let again = try await readAgain(c)
            #expect(again.bill?.amount.value == "78.50", "a second bill_read keeps it")
            c.settle(again, try #require(again.bill?.differs.first), print: false)
            try pays("84.30", try #require(again.bill))
        }
    }

    @Test func aCodeWithoutASumStaysWithTheConfirmedSum() async throws {
        let upi = "upi://pay?pa=shop%40examplebank&pn=Example%20Shop&tn=Invoice%204711&cu=INR"
        let swiss = "SPC\n0200\n1\nCH5800791123000889012\nS\nMuster Krankenkasse\nMusterstrasse\n12\n3000\nBern\nCH\n\n\n\n\n\n\n\n\nCHF\n\n\n\n\n\n\n\nSCOR\nRF18539007547034\n\nEPD"
        for (code, coin) in [(upi, "INR"), (swiss, "CHF")] {
            let s = try StandIn(), (_, c) = try saved(s)
            var n = LetterNote(letter: Letter(sender: "Example Shop", items: [LetterItem(kind: .money, value: "78.50 \(coin)", quote: "Please pay 78.50 \(coin).", label: "asked")]), codes: [code], pays: true)
            n.words = try c.store.keep(FileText(pages: ["Example Shop\nPlease pay 78.50 \(coin).\nTotal 84.30 \(coin)"]).data, as: "txt")
            c.put(n)
            c.pay(try #require(c.entries.last)); await settled(c)
            let b = try #require(c.entries.last?.bill)
            #expect(b.amount.value == "78.50" && b.amount.mark == .compare && b.currency == coin)
            #expect(b.code?.text == code, "the \(coin) code stays on the bill")
            if coin == "INR" { #expect(PaymentPicture.code(b) == code, "and is handed over as it is") }
        }
    }

    /// One bill pays one sum. The same sum named twice is one, and with two of them the person looks at the one that the card has.
    @Test func twoConfirmedSumsAskForALook() async throws {
        for (second, mark) in [("84.30 EUR", Bill.Mark.adds), ("25.00 EUR", .compare)] {
            let s = try StandIn(.words("{}")), (_, c) = try saved(s)
            func asked(_ v: String) -> LetterItem { LetterItem(kind: .money, value: v, quote: v, label: "asked", confirmed: true) }
            var n = LetterNote(letter: Letter(sender: "Amt Beispielstadt", items: [asked("84.30 EUR"), asked(second)]), pays: true)
            n.words = try c.store.keep(FileText(pages: ["Empfänger: Amt Beispielstadt\nGebühr 50,00 EUR\nBetrag 34,30 EUR\nGesamtbetrag 84,30 EUR\nIBAN DE89 3704 0044 0532 0130 00\nVerwendungszweck: K-471199"]).data, as: "txt")
            c.put(n)
            c.pay(try #require(c.entries.last)); await settled(c)
            let b = try #require(c.entries.last?.bill)
            #expect(b.amount.value == "84.30" && b.amount.mark == mark, "\(second)")
        }
    }

    @Test func confirmingReadsAWholeSumWithItsCurrency() async throws {
        let last = today.plus(days: 26), appointment = today.plus(days: 30)
        let pages = ["Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt", "Bitte zahlen Sie den Betrag bis \(printed(last)).", "Betrag 240 EUR", "Termin am \(printed(appointment)).", "IBAN DE89 3704 0044 0532 0130 00"]
        let s = try StandIn(), (_, c) = try saved(s)
        let items = [LetterItem(kind: .todo, words: "Pay the bill", value: last.iso, quote: "Bitte zahlen Sie den Betrag bis \(printed(last)).", label: "pay"),
                     LetterItem(kind: .money, words: "", value: "240 EUR", quote: "Betrag 240 EUR", label: "asked"),
                     LetterItem(kind: .appointment, words: "Talk at the office", value: appointment.iso, quote: "Termin am \(printed(appointment)).")]
        var n = LetterNote(letter: Letter(sender: "Amt Beispielstadt", items: items), pays: true)
        let pdf = pdf(pages)
        n.files = [try c.store.keep(pdf, as: "pdf")]
        c.put(n)
        let e = try #require(c.entries.last)
        c.pay(e); await settled(c)
        let b = try #require(c.entries.last?.bill)
        #expect(b.amount.value == "240.00" && b.currency == "EUR")
    }

    @Test func aPayStepWithoutASumStaysALetter() async throws {
        let pages = ["Strom Beispiel GmbH", "Bitte zahlen Sie die Rechnung.", "Gesamtbetrag 84,30", "IBAN DE89 3704 0044 0532 0130 00"]
        let said = #"{"sender":"Strom Beispiel GmbH","about":"A payment is due.","items":[{"kind":"do","words":"Pay the invoice","label":"pay","quote":"Bitte zahlen Sie die Rechnung."}]}"#
        let s = try StandIn(.words(""), .words(said)), (_, c) = try saved(s)
        c.scan(pdf(pages)); await settled(c)
        let e = try #require(c.entries.last)
        #expect(e.kind == .letter && e.letter?.letter.asked.isEmpty == true)
    }

    @Test func aCompareAmountWithAnAccountKeepsTheLetterCard() async throws {
        let pages = ["Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt", "Bitte zahlen Sie 25,00 EUR Gebühr und 78,50 EUR Gesamtbetrag.", "IBAN DE89 3704 0044 0532 0130 00"]
        let quote = "Bitte zahlen Sie 25,00 EUR Gebühr und 78,50 EUR Gesamtbetrag."
        let said = #"{"sender":"Amt Beispielstadt","about":"A fee and a total are due.","items":[{"kind":"do","words":"Pay the invoice","label":"pay","quote":"\#(quote)"}]}"#
        let s = try StandIn(.words(""), .words(said)), (_, c) = try saved(s)
        c.scan(pdf(pages)); await settled(c)
        let e = try #require(c.entries.last)
        #expect(e.kind == .letter && e.letter?.letter.asked.first?.value == "" && e.letter?.letter.asked.first?.doubt == .compare)
    }

    @Test func aLockedHealthFolderKeepsItsLetterFromItsChat() async throws {
        let s = try StandIn()
        var now = Date(timeIntervalSince1970: 1_000)
        let lock = AppLock(now: { now }, evaluate: { _ in true }, canEvaluate: { true })
        let a = AppModel(store: try .saved(at: .temporaryDirectory.appending(path: UUID().uuidString)), defaults: UserDefaults(suiteName: UUID().uuidString)!, lock: lock)
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(StandIn.models.utf8), url: s.url), chatModel: "auto")
        let c = ChatModel(a)
        let f = Folder(name: "Your health", at: .now)
        f.kindName = Folder.healthKind; f.state = .kept
        a.store.context.insert(f); try a.store.context.save()
        var n = LetterNote(letter: Letter(sender: "Amt Beispielstadt", items: []))
        n.words = try c.store.keep(FileText(pages: ["Amt Beispielstadt"]).data, as: "txt")
        n.home = f.id; n.kept = true
        c.put(n)
        #expect(c.cardSources().isEmpty)
        #expect(await lock.unlock())
        #expect(c.cardSources().count == 1)
    }

    @Test func aMissingPaySentenceKeepsTheLetterCard() async throws {
        let pages = ["Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt", "Bitte zahlen Sie die Rechnung.", "IBAN DE89 3704 0044 0532 0130 00"]
        let said = #"{"about":"A payment is due.","items":[{"kind":"do","words":"Pay the invoice","label":"pay","last_day":"2027-01-09","quote":"Bitte zahlen Sie 99,00 EUR bis 09.01.2027."}]}"#
        let s = try StandIn(.words(""), .words(said)), (_, c) = try saved(s)
        c.scan(pdf(pages)); await settled(c)
        let e = try #require(c.entries.last)
        #expect(e.kind == .letter && e.letter?.letter.todo.first?.doubt == .missing)
        #expect(c.entries.allSatisfy { $0.kind != .bill })
    }

    @Test func billReadWithANameThatDoesNotMatchFallsBackToTheChatPaper() async throws {
        let pages = ["Musterstrom GmbH", "Rechnungsbetrag 84,30 EUR", "Verwendungszweck: RE-2026-0417", "IBAN DE89 3704 0044 0532 0130 00"]
        let s = try StandIn(.words("Here is my bill."), .call("bill_read", #"{"file":"photo"}"#), .words("{}"), .words("Here is the bill.")), (_, c) = try saved(s)
        c.attach([try file("Bill.pdf", pdf(pages))], mine: true)
        try await until { !c.files.all.isEmpty }
        try await until { c.files.reading == nil }
        c.draft = "Here is my bill."; c.send(); await c.wait()
        c.draft = "Show me the bill"; c.send(); await c.wait()
        let b = try #require(c.entries.last { $0.kind == .bill }?.bill)
        #expect(b.amount.value == "84.30" && c.entries.contains { $0.text == "Here is the bill." })
    }

    @Test func twoCardsAndAPhotoShareOneNewestLimit() async throws {
        let s = try StandIn(), (a, _) = try saved(s)
        let chat = Chat(title: "Letters", system: "")
        a.store.context.insert(chat); try a.store.context.save()
        let c = ChatModel(a, chat: chat)
        for i in 1...12 { let e = Entry(order: 0, role: .user, text: "typed paper \(i)"); c.add(e) }
        var n = LetterNote(letter: Letter(sender: "Amt Beispielstadt", items: []))
        n.words = try c.store.keep(FileText(pages: ["Bitte zahlen"]).data, as: "txt")
        c.put(n)
        var b = Bill(payee: .init("Amt Beispielstadt", .compare), account: .init("DE89370400440532013000", .sum), amount: .init("84.30", .compare))
        b.original = try c.store.keep(Data("invented".utf8), as: "pdf")
        _ = c.put(b)
        let photo = Entry(order: 0, role: .user, text: "photo words here"); c.add(photo)
        let all = c.paperSources { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
        #expect(all.count == 12)
        #expect(all.first?.here == true && all.dropFirst(3).allSatisfy { $0.here == true })
        #expect(all[1].here == false && all[2].here == false)
    }
}
