import Foundation
import Testing
@testable import Caboose

/// Integration tests for Your bills mail reading and shared bank statements on iPhone.
/// Mirrors `BillMailWorkTest` on Android. No real mailbox, network, or fixed wait is used.
@MainActor struct BillMailWorkTests {
    private let zone = TimeZone(identifier: "UTC")!
    private let now = When.date("2026-12-22T12:00:00Z")!
    private let today = Day("2026-12-22")!
    private let owner = "lena@mail.example"

    private final class FakeBackend: MailBackend, @unchecked Sendable {
        let own: String
        let items: [Mail]
        init(own: String, items: [Mail]) { self.own = own; self.items = items }
        func list(all: Bool, _ c: String, _ limit: Int) async throws -> [Mail] { Array(items.prefix(limit)) }
        func get(all: Bool, _ uid: Int) async throws -> Mail? { items.first { $0.uid == uid } }
        func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? { nil }
        func saveDraft(_ raw: Data) async throws {}
        func send(_ to: [String], _ raw: Data) async throws { Issue.record("nothing is sent") }
        func mark() async throws -> String { "" }
        func replies(to messageId: String) async throws -> [Mail] { [] }
    }

    private func fakeMail(_ uid: Int, msgId: String, from: String, fromName: String, subject: String, at: Date, text: String) -> Mail {
        Mail(uid: uid, from: from, name: fromName, to: owner, subject: subject, date: at, id: msgId, unread: false, parsed: Parsed(text: text, links: []))
    }

    private func makeWork(
        _ store: Store,
        mails: [Mail] = [],
        model: @escaping () async throws -> FolderModel = { FolderModel(room: 4_000) { _, _ in #"{"entries":[]}"# } },
        billMail: @escaping (BillMail.MailFacts) async -> [String: Double]? = { _ in nil }
    ) -> FolderWork {
        var box = Mailbox(owner, Provider(name: "Gmail", imap: "imap.example.com", smtp: "smtp.example.com"))
        box.id = 1
        box.read = true
        let backend = FakeBackend(own: owner, items: mails)
        let desk = MailDesk(boxes: { mails.isEmpty ? [] : [box] }, works: { _ in !mails.isEmpty }, found: FoundAddresses(), open: { _ in backend })
        var w = FolderWork(store: store, mail: desk, model: model, now: { now }, zone: zone, language: "English")
        w.billMail = billMail
        return w
    }

    @Test func lookBillsDoesNothingWhenNoMailboxIsTurnedOn() async throws {
        let store = try Store.temporary()
        let m = fakeMail(1, msgId: "<m1@s.example>", from: "billing@s.example", fromName: "Stromwerk Beispiel", subject: "Invoice", at: now, text: "84.00 EUR")
        var asked = 0
        let w = makeWork(store, mails: [m], billMail: { _ in asked += 1; return ["bill": 0.9] })
        let f = w.startBills()
        let missed = try await w.look(f.id)
        #expect(missed.isEmpty)
        #expect(asked == 0)
        #expect(f.mails.isEmpty)
    }

    @Test func lookBillsKeepsBillAndPaidMailsAndLeavesOtherBare() async throws {
        let store = try Store.temporary()
        let inv = fakeMail(1, msgId: "<inv@stromwerk.example>", from: "billing@stromwerk.example", fromName: "Stromwerk Beispiel", subject: "Invoice R-100", at: now.addingTimeInterval(-86_400), text: "Amount 84.00 EUR")
        let rcpt = fakeMail(2, msgId: "<rcpt@stromwerk.example>", from: "billing@stromwerk.example", fromName: "Stromwerk Beispiel", subject: "Payment received", at: now, text: "Received 84.00 EUR")
        let news = fakeMail(3, msgId: "<news@shop.example>", from: "news@shop.example", fromName: "Example News", subject: "Weekly tips", at: now, text: "Hello")
        let w = makeWork(store, mails: [inv, rcpt, news], billMail: { facts in
            switch facts.subject {
            case "Invoice R-100": ["bill": 0.9, "paid": 0.05, "other": 0.05]
            case "Payment received": ["bill": 0.05, "paid": 0.9, "other": 0.05]
            default: ["bill": 0.05, "paid": 0.05, "other": 0.9]
            }
        })
        let f = w.startBills(boxes: [1], since: "2025-12-22")
        let missed = try await w.look(f.id)
        #expect(missed.isEmpty)
        #expect(f.mails.filter { $0.place == .inside }.count == 2)
        let out = try #require(f.mails.first { $0.place == .out })
        #expect(out.subject.isEmpty)
        #expect(out.text.isEmpty)
    }

    @Test func readMarksBillPaidFromCreditorMailWithoutExposingEmail() async throws {
        let store = try Store.temporary()
        let invAt = now.addingTimeInterval(-5 * 86_400)
        let rcptAt = now.addingTimeInterval(-86_400)
        let invText = "Stromwerk Beispiel\nRechnung Nr. R-100\nRechnungsbetrag 84,00 EUR\nZahlbar bis 30.12.2026\nIBAN: DE89 3704 0044 0532 0130 00"
        let rcptText = "Thank you for your payment of 84.00 EUR received on 21 Dec 2026 for invoice R-100."
        let w = makeWork(store, model: {
            FolderModel(room: 4_000) { _, user in
                let hasInv = user.contains("R-100") && user.contains("Rechnungsbetrag")
                let hasRcpt = user.contains("received on 21 Dec 2026")
                var parts: [String] = []
                if hasInv {
                    parts.append(#"{"mail":"1","kind":"bill","label":"number","words":"Invoice number","value":"R-100","quote":"Rechnung Nr. R-100"}"#)
                }
                if hasRcpt {
                    let mId = hasInv ? "2" : "1"
                    parts.append(#"{"mail":"\#(mId)","kind":"bill","label":"paid","words":"Paid","value":"84.00 EUR","quote":"payment of 84.00 EUR received on 21 Dec 2026"}"#)
                    parts.append(#"{"mail":"\#(mId)","kind":"bill","label":"paid_day","words":"Paid day","value":"2026-12-21","quote":"received on 21 Dec 2026"}"#)
                    parts.append(#"{"mail":"\#(mId)","kind":"bill","label":"number","words":"Invoice number","value":"R-100","quote":"for invoice R-100."}"#)
                }
                return #"{"entries":["# + parts.joined(separator: ",") + "]}"
            }
        })
        let f = w.startBills(boxes: [1])
        let m1 = FolderMail(id: f.numbered(), box: 1, uid: 1, messageId: "<inv@s.example>", sender: "billing@stromwerk.example", name: "Stromwerk Beispiel", subject: "Invoice R-100", at: invAt, text: invText, place: .inside)
        let m2 = FolderMail(id: f.numbered(), box: 1, uid: 2, messageId: "<rcpt@s.example>", sender: "billing@stromwerk.example", name: "Stromwerk Beispiel", subject: "Payment received", at: rcptAt, text: rcptText, place: .inside)
        f.mails = [m1, m2]
        try await w.read(f.id)
        let cases = BillCases.of(FolderState(f.mails, f.entries, zone: zone), zone: zone, today: today)
        #expect(cases.count == 1)
        #expect(!cases[0].open)
        #expect(cases[0].state == "Paid 21 Dec, by mail")
        #expect(!cases[0].state.contains("@"))
    }

    @Test func aReceiptPaperReadByTheModelKeepsItsCheckedFieldsAndIsPaidByMail() async throws {
        let store = try Store.temporary()
        let join: JSON = try #require(try vectors("bills")["join"])
        let vector: JSON = try #require((join["papers"]?.items ?? []).first { $0["id"]?.text == "receipt-with-day" })
        let text = (vector["text"]?.items ?? []).compactMap(\.text).joined(separator: "\n")
        let raw = vector["answer"].flatMap { $0.fields == nil ? nil : $0.encoded } ?? ""
        let w = makeWork(store, model: { FolderModel(room: 4_000) { _, _ in raw } })
        let f = w.startBills()
        var paper = FolderPapers.added(.camera, "Receipt.pdf", nil, now: now, text: text)
        paper.id = f.numbered()
        f.mails = [paper]
        try await w.read(f.id)
        let cases = BillCases.of(FolderState(f.mails, f.entries, zone: zone), zone: zone, today: today)
        #expect(cases.count == 1)
        let c = try #require(cases.first)
        #expect(c.info.paper == BillPaper.receipt)
        #expect(c.info.payee == "" && c.info.amount == "84.00" && c.info.currency == "EUR")
        #expect(c.info.paid == "2026-12-21" && c.info.number == "R-100")
        #expect(c.state == "Paid 21 Dec, by mail")
        #expect(!c.open)
    }

    @Test func aReceiptThatIsItsOwnCaseDoesNotAlsoSettleAnotherCase() async throws {
        let store = try Store.temporary()
        let invAt = now.addingTimeInterval(-5 * 86_400)
        let rcptAt = now.addingTimeInterval(-86_400)
        let invText = "Stromwerk Beispiel\nRechnung Nr. R-100\nRechnungsbetrag 84,00 EUR\nZahlbar bis 30.12.2026\nIBAN: DE89 3704 0044 0532 0130 00"
        let rcptText = "Stromwerk Beispiel\nThank you for your payment of 84.00 EUR received on 21 Dec 2026 for invoice Q-7."
        let w = makeWork(store, model: {
            FolderModel(room: 4_000) { _, user in
                let hasInv = user.contains("R-100") && user.contains("Rechnungsbetrag")
                let hasRcpt = user.contains("received on 21 Dec 2026")
                var parts: [String] = []
                if hasInv {
                    parts.append(#"{"mail":"1","kind":"bill","label":"invoice","value":"Rechnung","quote":"Rechnung Nr. R-100"}"#)
                    parts.append(#"{"mail":"1","kind":"bill","label":"payee","value":"Stromwerk Beispiel","quote":"Stromwerk Beispiel"}"#)
                    parts.append(#"{"mail":"1","kind":"bill","label":"amount","value":"84.00 EUR","quote":"Rechnungsbetrag 84,00 EUR"}"#)
                    parts.append(#"{"mail":"1","kind":"bill","label":"due","value":"2026-12-30","quote":"Zahlbar bis 30.12.2026"}"#)
                    parts.append(#"{"mail":"1","kind":"bill","label":"account","value":"DE89 3704 0044 0532 0130 00","quote":"IBAN: DE89 3704 0044 0532 0130 00"}"#)
                    parts.append(#"{"mail":"1","kind":"bill","label":"number","value":"R-100","quote":"Rechnung Nr. R-100"}"#)
                }
                if hasRcpt {
                    let mId = hasInv ? "2" : "1"
                    parts.append(#"{"mail":"\#(mId)","kind":"bill","label":"receipt","value":"payment","quote":"Thank you for your payment of 84.00 EUR received on 21 Dec 2026 for invoice Q-7."}"#)
                    parts.append(#"{"mail":"\#(mId)","kind":"bill","label":"payee","value":"Stromwerk Beispiel","quote":"Stromwerk Beispiel"}"#)
                    parts.append(#"{"mail":"\#(mId)","kind":"bill","label":"amount","value":"84.00 EUR","quote":"payment of 84.00 EUR received on 21 Dec 2026"}"#)
                    parts.append(#"{"mail":"\#(mId)","kind":"bill","label":"paid","value":"84.00 EUR","quote":"payment of 84.00 EUR received on 21 Dec 2026"}"#)
                    parts.append(#"{"mail":"\#(mId)","kind":"bill","label":"paid_day","value":"2026-12-21","quote":"received on 21 Dec 2026"}"#)
                    parts.append(#"{"mail":"\#(mId)","kind":"bill","label":"number","value":"Q-7","quote":"for invoice Q-7."}"#)
                }
                return #"{"entries":["# + parts.joined(separator: ",") + "]}"
            }
        })
        let f = w.startBills(boxes: [1])
        let m1 = FolderMail(id: f.numbered(), box: 1, uid: 1, messageId: "<inv@s.example>", sender: "billing@stromwerk.example", name: "Stromwerk Beispiel", subject: "Invoice R-100", at: invAt, text: invText, place: .inside)
        let m2 = FolderMail(id: f.numbered(), box: 1, uid: 2, messageId: "<rcpt@s.example>", sender: "billing@stromwerk.example", name: "Stromwerk Beispiel", subject: "Payment received", at: rcptAt, text: rcptText, place: .inside)
        f.mails = [m1, m2]
        try await w.read(f.id)
        let state = FolderState(f.mails, f.entries, zone: zone)
        let cases = BillCases.of(state, zone: zone, today: today)
        #expect(cases.count == 2)
        let invoice = try #require(cases.first { $0.info.number == "R-100" })
        let receipt = try #require(cases.first { $0.info.paper == BillPaper.receipt })
        #expect(invoice.open)
        #expect(!receipt.open)
        #expect(receipt.state == "Paid 21 Dec, by mail")
        let line = BillTotals.line(BillTotals.month(cases, today: today)) ?? ""
        #expect(line.contains("84.00 EUR paid"))
        #expect(!line.contains("168.00"))
    }

    @Test func readingAMailAgainBesideItsAttachedPdfBillMakesNoSecondBill() async throws {
        let store = try Store.temporary()
        let mailText = "Stromwerk Beispiel\nRechnung Nr. R-100\nRechnungsbetrag 84,00 EUR\nZahlbar bis 30.12.2026\nIBAN: DE89 3704 0044 0532 0130 00"
        let w = makeWork(store, model: {
            FolderModel(room: 4_000) { _, _ in
                #"{"entries":[{"mail":"1","kind":"bill","label":"number","words":"Invoice number","value":"R-100","quote":"Rechnung Nr. R-100"}]}"#
            }
        })
        let f = w.startBills(boxes: [1])
        let mailId = f.numbered()
        let m = FolderMail(id: mailId, box: 1, uid: 1, messageId: "<inv@s.example>", sender: "billing@stromwerk.example", name: "Stromwerk Beispiel", subject: "Invoice R-100", at: now.addingTimeInterval(-2), text: mailText, place: .inside)
        f.mails = [m]
        try await w.read(f.id)
        let paperId = f.numbered()
        let pdfPaper = FolderMail(id: paperId, box: 0, uid: 0, sender: "billing@stromwerk.example", name: "Stromwerk Beispiel", subject: "invoice-R-100.pdf", at: now.addingTimeInterval(-1), text: mailText, place: .inside, paper: .mail, part: mailId, filed: now.addingTimeInterval(-1))
        f.mails.append(pdfPaper)
        try await w.read(f.id)
        #expect(f.entries.filter { FolderBill.of($0) != nil && !$0.gone }.count == 1)
        w.readAgain(f.id, mailId)
        try await w.read(f.id)
        #expect(f.entries.filter { FolderBill.of($0) != nil && !$0.gone }.count == 1)
        #expect(BillCases.of(FolderState(f.mails, f.entries, zone: zone), zone: zone, today: today).count == 1)
    }

    @Test func attachedPdfBillReplacesPreliminaryMailBillStep() async throws {
        let store = try Store.temporary()
        let mailText = "Stromwerk Beispiel\nRechnung Nr. R-100\nRechnungsbetrag 84,00 EUR\nZahlbar bis 30.12.2026\nIBAN: DE89 3704 0044 0532 0130 00"
        let w = makeWork(store, model: {
            FolderModel(room: 4_000) { _, _ in
                #"{"entries":[{"mail":"1","kind":"bill","label":"number","words":"Invoice number","value":"R-100","quote":"Rechnung Nr. R-100"}]}"#
            }
        })
        let f = w.startBills(boxes: [1])
        let mailId = f.numbered()
        let m = FolderMail(id: mailId, box: 1, uid: 1, messageId: "<inv@s.example>", sender: "billing@stromwerk.example", name: "Stromwerk Beispiel", subject: "Invoice R-100", at: now.addingTimeInterval(-2), text: mailText, place: .inside)
        f.mails = [m]
        try await w.read(f.id)
        let paperId = f.numbered()
        let pdfPaper = FolderMail(id: paperId, box: 0, uid: 0, sender: "billing@stromwerk.example", name: "Stromwerk Beispiel", subject: "invoice-R-100.pdf", at: now.addingTimeInterval(-1), text: mailText, place: .inside, paper: .mail, part: mailId, filed: now.addingTimeInterval(-1))
        f.mails.append(pdfPaper)
        try await w.read(f.id)
        let cases = BillCases.of(FolderState(f.mails, f.entries, zone: zone), zone: zone, today: today)
        #expect(cases.count == 1)
        #expect(cases[0].papers.count == 1)
        #expect(cases[0].papers[0].mail == paperId)
    }

    @Test func whatThePersonSaidOfTheBillInAMailStaysWhenItsPdfIsReadAfterThat() async throws {
        let store = try Store.temporary(), text = "Stromwerk Beispiel\nRechnung Nr. R-100\nRechnungsbetrag 84,00 EUR\nZahlbar bis 30.12.2026\nIBAN: DE89 3704 0044 0532 0130 00"
        let w = makeWork(store, model: { FolderModel(room: 4_000) { _, _ in #"{"entries":[{"mail":"1","kind":"bill","label":"number","words":"Invoice number","value":"R-100","quote":"Rechnung Nr. R-100"}]}"# } })
        let f = w.startBills(boxes: [1]), mail = f.numbered()
        f.mails = [FolderMail(id: mail, box: 1, uid: 1, messageId: "<inv@s.example>", sender: "billing@stromwerk.example", name: "Stromwerk Beispiel", subject: "Invoice R-100", at: now.addingTimeInterval(-2), text: text, place: .inside)]
        try await w.read(f.id)
        let step = try #require(f.entries.first { FolderBill.of($0) != nil }).id
        _ = w.fillBill(f, step: step, amount: "86.50", currency: "EUR")
        let done = try #require(w.done(f, step: step)), paper = f.numbered()
        f.mails.append(FolderMail(id: paper, box: 0, uid: 0, sender: "billing@stromwerk.example", name: "Stromwerk Beispiel", subject: "invoice-R-100.pdf", at: now.addingTimeInterval(-1), text: text, place: .inside, paper: .mail, part: mail, filed: now.addingTimeInterval(-1)))
        try await w.read(f.id)
        func cases() -> [BillCase] { BillCases.of(FolderState(f.mails, f.entries, zone: zone), zone: zone, today: today) }
        #expect(cases().map { $0.papers.map(\.mail) } == [[paper]] && cases()[0].amount == "86.50 EUR" && cases()[0].info.typed == [FolderBill.amount] && !cases()[0].info.check)
        #expect(!cases()[0].open, "it stays paid")
        w.untell(f, [done])
        #expect(cases()[0].open, "and Undo opens it")
    }

    @Test func laterUnrelatedMailDoesNotCloseBillAndFailedBillMailIsExcluded() async throws {
        let store = try Store.temporary()
        let w = makeWork(store)
        let f = w.startBills(boxes: [1])
        let invText = "Stromwerk Beispiel\nRechnung Nr. R-200\nRechnungsbetrag 84,00 EUR\nZahlbar bis 10.12.2026\nIBAN: DE89 3704 0044 0532 0130 00"
        let forgedText = "Forged Beispiel\nRechnung Nr. R-999\nRechnungsbetrag 999,00 EUR\nZahlbar bis 30.12.2026\nIBAN: DE71 1102 2033 0123 4567 89"
        let m1 = FolderMail(id: f.numbered(), box: 1, uid: 1, messageId: "<inv2@s.example>", sender: "billing@stromwerk.example", name: "Stromwerk Beispiel", subject: "Invoice R-200", at: now.addingTimeInterval(-20 * 86_400), text: invText, place: .inside)
        let m2 = FolderMail(id: f.numbered(), box: 1, uid: 2, messageId: "<news2@s.example>", sender: "news@other.example", name: "Other Example", subject: "Update", at: now.addingTimeInterval(-86_400), text: "Hello there", place: .inside)
        let m3 = FolderMail(id: f.numbered(), box: 1, uid: 3, messageId: "<bad@s.example>", sender: "bad@forged.example", name: "Forged Beispiel", subject: "Invoice R-999", at: now.addingTimeInterval(-2 * 86_400), text: forgedText, failed: true, place: .inside)
        f.mails = [m1, m2, m3]
        try await w.read(f.id)
        let cases = BillCases.of(FolderState(f.mails, f.entries, zone: zone), zone: zone, today: today)
        #expect(cases.count == 1)
        #expect(cases[0].open)
        #expect(cases[0].state == "Late, 12 days")
    }

    @Test func checkStatementMatchesOpenBillAndNeverStoresStatement() async throws {
        let store = try Store.temporary()
        let stmt = "Account statement December 2026\n21.12.2026 SEPA Stromwerk Beispiel Ref KD 40021-7 -84,00 EUR"
        let w = makeWork(store, model: {
            FolderModel(room: 4_000) { _, _ in
                #"{"payments":[{"day":"2026-12-21","amount":"84.00 EUR","payee":"Stromwerk Beispiel","reference":"KD 40021-7","quote":"21.12.2026 SEPA Stromwerk Beispiel Ref KD 40021-7 -84,00 EUR"}]}"#
            }
        })
        let f = w.startBills()
        let info = FolderBill.Info(payee: "Stromwerk Beispiel", amount: "84.00", currency: "EUR", due: "2026-12-30", reference: "KD 40021-7")
        var paper = FolderPapers.added(.camera, "Scan", nil, now: now.addingTimeInterval(-86_400), text: "Bill")
        paper.id = f.numbered(); paper.read = true; paper.readAt = now.addingTimeInterval(-86_400)
        var step = FolderEntry(id: f.numbered(), kind: .step, label: FolderBill.pay, words: FolderBill.words(info), quote: "Bill", mail: paper.id, at: now.addingTimeInterval(-86_400))
        step.yours = true; step.due = info.due; step.plan = FolderBill.write(info)
        let otherInfo = FolderBill.Info(payee: "Kraftraum Studio", amount: "29.00", currency: "EUR", due: "2026-12-31", reference: "M-2211")
        var otherPaper = FolderPapers.added(.camera, "Scan 2", nil, now: now.addingTimeInterval(-2 * 86_400), text: "Other bill")
        otherPaper.id = f.numbered(); otherPaper.read = true; otherPaper.readAt = now.addingTimeInterval(-2 * 86_400)
        var otherStep = FolderEntry(id: f.numbered(), kind: .step, label: FolderBill.pay, words: FolderBill.words(otherInfo), quote: "Other bill", mail: otherPaper.id, at: now.addingTimeInterval(-2 * 86_400))
        otherStep.yours = true; otherStep.due = otherInfo.due; otherStep.plan = FolderBill.write(otherInfo)
        f.mails = [paper, otherPaper]
        f.entries = [step, otherStep]

        let res = await w.checkStatement(f.id, text: stmt)
        #expect(!res.serverError)
        #expect(res.matches.count == 1)
        #expect(f.mails.count == 2)

        let ids = w.applyStatementMatches(f.id, matches: res.matches)
        #expect(ids.count == 1)
        let cases = Dictionary(BillCases.of(FolderState(f.mails, f.entries, zone: zone), zone: zone, today: today).map { ($0.name, $0) }) { a, _ in a }
        #expect(cases["Stromwerk Beispiel"]?.open == false)
        #expect(cases["Stromwerk Beispiel"]?.state == "Paid 21 Dec, in your statement")
        #expect(cases["Kraftraum Studio"]?.open == true)
    }

    @Test func checkStatementReportsServerErrorWithoutFallback() async throws {
        let store = try Store.temporary()
        let w = makeWork(store, model: { throw ToolFault("server down") })
        let f = w.startBills()
        let res = await w.checkStatement(f.id, text: "21.12.2026 SEPA Stromwerk Beispiel Ref KD 40021-7 -84,00 EUR")
        #expect(res.serverError)
        #expect(res.matches.isEmpty)
    }

    @Test func labelPictureInYourBillsIsNoBillAndKeepsTheBillOfItsMail() async throws {
        let store = try Store.temporary()
        let w = makeWork(store)
        let f = w.startBills(boxes: [1])
        let mailText = "Stromwerk Beispiel\nRechnungsbetrag 84,00 EUR\nZahlbar bis 30.12.2026\nIBAN: DE89 3704 0044 0532 0130 00"
        var mail = FolderMail(id: f.numbered(), box: 1, uid: 1, messageId: "<inv@s.example>", sender: "billing@example.test", name: "Stromwerk Beispiel", subject: "Invoice R-100", at: now.addingTimeInterval(-200), text: mailText, place: .inside)
        f.mails = [mail]
        try await w.read(f.id)
        #expect(f.entries.filter { FolderBill.of($0) != nil && !$0.gone }.count == 1, "the mail made one bill")
        var label = FolderPapers.of(mail, "label.jpg", nil, nil, now: now.addingTimeInterval(-100))
        label.id = f.numbered()
        label.text = "Typenschild\nDE89 3704 0044 0532 0130 00\n84,00 EUR"
        label.reader = .server
        label.photoKind = PhotoLook.label
        label.shows = "A type plate."
        label.filed = now.addingTimeInterval(-100)
        label.lookedAt = now.addingTimeInterval(-100)
        label.read = false; label.readAt = nil
        let kept = try #require(f.mails.first { $0.id == mail.id })
        f.mails = [kept, label]
        try store.context.save()
        try await w.read(f.id)
        let bills = f.entries.filter { FolderBill.of($0) != nil && !$0.gone }
        #expect(bills.map(\.mail) == [mail.id], "only the bill of the mail remains")
        #expect(!f.entries.contains { $0.mail == label.id && $0.kind == .step }, "the label made no step")
    }

    @Test func syncBillsReadStatusLeavesNonBillsStatusAlone() throws {
        defer { FolderReadStatus.shared.clear() }
        let store = try Store.temporary()
        let app = AppModel(store: store)
        let shopping = Folder(name: "Your shopping", at: now)
        store.context.insert(shopping)
        let bills = Folder(name: "Your bills", at: now)
        bills.kindName = Folder.bills
        bills.state = .closed
        store.context.insert(bills)
        try store.context.save()

        let expected = ReadStatus(state: .someFailing, cause: .slow, name: "Gmail", time: "18:40", others: "Posteo is read.")
        FolderReadStatus.shared.set(shopping.id, expected)
        FolderReadStatus.shared.set(bills.id, ReadStatus(state: .allWell, time: "18:42"))

        app.folders.syncBillsReadStatus(shopping.id)
        #expect(FolderReadStatus.shared.one(shopping.id) == expected)

        app.folders.syncBillsReadStatus(bills.id)
        #expect(FolderReadStatus.shared.one(bills.id) == nil)
    }
}
