import Foundation
import Testing
@testable import Caboose

/// Model, extraction, quote verification and backward-compatible decoding tests for insurer shares and refunds (#452, #486).
/// Uses invented examples matching the approved proposal vectors.
@MainActor struct BillInsurerTests {
    private let zone = TimeZone(identifier: "UTC")!
    private let today = Day("2026-12-29")!

    private func paper(_ id: Int, _ text: String, part: Int? = nil, at: Date = Date(milliseconds: 1_000)) -> FolderMail {
        var m = FolderPapers.added(part == nil ? .camera : .mail, "Bill.pdf", nil, now: at, text: text)
        m.id = id
        m.part = part
        m.read = true
        return m
    }

    private func mail(_ id: Int, _ sender: String, _ name: String, _ subject: String, _ text: String, at: Date = Date(milliseconds: 500)) -> FolderMail {
        FolderMail(id: id, box: 1, uid: id, messageId: "<\(id)@test.example>", sender: sender, name: name, subject: subject, at: at, text: text, place: .inside, read: true)
    }

    private func mergeFrom(_ answer: JSON, _ pieces: [FolderMail], paperIdx: Int, related: Set<Int> = []) throws -> FolderBill.Info {
        let wrapped = pieces.map { FolderRead.Piece(mail: $0, text: $0.text) }
        let entries = try #require(FolderRead.parsed(answer.encoded, wrapped, zone: zone))
        let target = pieces[paperIdx]
        let said = BillPaper.read(entries, paper: target.id, text: target.text, mail: target.part != nil, related: related)
        let bill = try #require(FolderBill.read(target.text, today: today, said: said, alone: true))
        return try #require(FolderBill.merge(target, entries, bill, said).compactMap(FolderBill.of).first)
    }

    @Test func lanternLawLegalDeductibleOnOnePaper() throws {
        let quote = "Your deductible under policy 408-B is 150.00 EUR. ClearGuard Legal pays the remaining sum directly to Lantern Law."
        let text = "Lantern Law\nInvoice INV-408-B\nTotal fee: 1,840.00 EUR\n\(quote)\nPay by 2027-01-12"
        let p = paper(1, text)
        let answer = JSON.obj(("entries", .array([
            .obj(
                ("mail", .string("1")),
                ("kind", .string("bill")),
                ("label", .string("invoice")),
                ("value", .string("Invoice")),
                ("payee", .string("Lantern Law")),
                ("amount", .string("1840.00 EUR")),
                ("currency", .string("EUR")),
                ("due", .string("2027-01-12")),
                ("number", .string("INV-408-B")),
                ("quote", .string("Total fee: 1,840.00 EUR")),
                ("insurer_involved", .bool(true)),
                ("insurer_name", .string("ClearGuard Legal")),
                ("insurer_quote", .string(quote)),
                ("owner_share", .string("150.00 EUR")),
                ("share_kind", .string("deductible")),
                ("share_quote", .string(quote))
            ),
        ])))
        let info = try mergeFrom(answer, [p], paperIdx: 0)
        #expect(info.amount == "1840.00" && info.currency == "EUR")
        #expect(info.totalAmount == "1840.00" && info.totalCurrency == "EUR")
        #expect(info.insurerInvolved == true)
        #expect(info.insurerName == "ClearGuard Legal")
        #expect(info.shareStated == true)
        #expect(info.ownerShare == "150.00" && info.ownerShareCurrency == "EUR")
        #expect(info.ownerShareQuote == quote)
        #expect(info.ownerShareMail == 1)
        #expect(info.shareKind == BillInsurer.deductible)
        #expect(info.refundExpected == nil)
        #expect(BillInsurer.needsWhoPays(info) == false)
        #expect(BillInsurer.effectiveOwnerAmount(info).amount == "150.00")
        #expect(BillInsurer.effectiveOwnerAmount(info).currency == "EUR")
        #expect(BillInsurer.insurerRest(info) == BillTotals.Money(currency: "EUR", cents: 169_000))
        #expect(BillInsurer.hasValidShareEvidence(info, sourceText: text) == true)
    }

    @Test func lanternLawDeductibleFromCoveringMailTracksSourceMailId() throws {
        let quote = "Your deductible under policy 408-B is 150.00 EUR. We pay the remaining sum directly to Lantern Law."
        let cover = mail(10, "claims@clearguard.example", "ClearGuard Legal", "Claim 408-B: deductible", "ClearGuard Legal\n\(quote)")
        let pdf = paper(11, "Lantern Law\nInvoice INV-408-B\nTotal fee: 1,840.00 EUR\nPay by 2027-01-12", part: 10)
        let answer = JSON.obj(("entries", .array([
            .obj(
                ("mail", .string("1")),
                ("kind", .string("bill")),
                ("label", .string("invoice")),
                ("value", .string("Invoice")),
                ("payee", .string("Lantern Law")),
                ("amount", .string("1840.00 EUR")),
                ("due", .string("2027-01-12")),
                ("quote", .string("Total fee: 1,840.00 EUR")),
                ("insurer_involved", .string("true")),
                ("insurer_name", .string("ClearGuard Legal")),
                ("insurer_quote", .string(quote)),
                ("owner_share", .string("150.00 EUR")),
                ("share_kind", .string("deductible")),
                ("share_quote", .string(quote))
            ),
        ])))
        let info = try mergeFrom(answer, [cover, pdf], paperIdx: 1, related: [10])
        #expect(info.totalAmount == "1840.00" && info.totalCurrency == "EUR")
        #expect(info.ownerShare == "150.00" && info.ownerShareCurrency == "EUR")
        #expect(info.ownerShareMail == 10)
        #expect(info.insurerMail == 10)
        #expect(info.insurerName == "ClearGuard Legal")
        #expect(BillInsurer.insurerRest(info) == BillTotals.Money(currency: "EUR", cents: 169_000))
        #expect(BillInsurer.hasValidShareEvidence(info, sourceText: cover.text) == true)
    }

    @Test func harbourClinicMedicalCoPayKeepsMedicalLock() throws {
        let quote = "Your co-pay is 40.00 EUR. MediSafe Health settles the rest."
        let text = "Harbour Clinic\nInvoice HC-902\nTreatment: Physiotherapy evaluation\nTotal: 420.00 EUR\n\(quote)\nPay by 2027-01-15"
        let p = paper(2, text)
        let answer = JSON.obj(("entries", .array([
            .obj(
                ("mail", .string("1")),
                ("kind", .string("bill")),
                ("label", .string("invoice")),
                ("value", .string("Invoice")),
                ("payee", .string("Harbour Clinic")),
                ("amount", .string("420.00 EUR")),
                ("due", .string("2027-01-15")),
                ("quote", .string("Total: 420.00 EUR")),
                ("insurer_involved", .string("true")),
                ("insurer_name", .string("MediSafe Health")),
                ("insurer_quote", .string(quote)),
                ("owner_share", .string("40.00 EUR")),
                ("share_kind", .string("co_pay")),
                ("share_quote", .string(quote))
            ),
        ])))
        var info = try mergeFrom(answer, [p], paperIdx: 0)
        info.section = BillSections.medical
        info.how = BillSections.model
        #expect(info.ownerShare == "40.00" && info.ownerShareCurrency == "EUR")
        #expect(info.totalAmount == "420.00" && info.totalCurrency == "EUR")
        #expect(info.shareKind == BillInsurer.coPay)
        #expect(BillInsurer.insurerRest(info) == BillTotals.Money(currency: "EUR", cents: 38_000))
        #expect(BillInsurer.visibleQuote(info, locked: true).isEmpty)
        #expect(BillInsurer.visibleQuote(info, locked: false) == quote)

        var step = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(info), quote: "Total: 420.00 EUR", mail: p.id, at: p.at)
        step.id = 1; step.yours = true; step.due = info.due; step.plan = FolderBill.write(info)
        let locked = BillCases.medical(FolderState([p], [step], zone: zone), zone: zone, today: today)
        #expect(locked[p.id] == "Harbour Clinic")
    }

    @Test func riverbendGermanCarExcessUsesCommaDecimal() throws {
        let quote = "Ihre Selbstbeteiligung beträgt 300,00 EUR. Roadway Cover übernimmt den Rest."
        let text = "Riverbend Garage\nRechnung RG-2027-19\nGesamtbetrag: 2.350,00 EUR\n\(quote)\nZahlbar bis 18.01.2027"
        let p = paper(3, text)
        let answer = JSON.obj(("entries", .array([
            .obj(
                ("mail", .string("1")),
                ("kind", .string("bill")),
                ("label", .string("invoice")),
                ("value", .string("Rechnung")),
                ("payee", .string("Riverbend Garage")),
                ("amount", .string("2.350,00 EUR")),
                ("due", .string("2027-01-18")),
                ("quote", .string("Gesamtbetrag: 2.350,00 EUR")),
                ("insurer_involved", .string("true")),
                ("insurer_name", .string("Roadway Cover")),
                ("insurer_quote", .string(quote)),
                ("owner_share", .string("300,00 EUR")),
                ("share_kind", .string("excess")),
                ("share_quote", .string(quote))
            ),
        ])))
        let info = try mergeFrom(answer, [p], paperIdx: 0)
        #expect(info.totalAmount == "2350.00" && info.totalCurrency == "EUR")
        #expect(info.ownerShare == "300.00" && info.ownerShareCurrency == "EUR")
        #expect(info.shareKind == BillInsurer.excess)
        #expect(info.insurerName == "Roadway Cover")
        #expect(info.shareStated == true)
        #expect(BillInsurer.insurerRest(info) == BillTotals.Money(currency: "EUR", cents: 205_000))
    }

    @Test func insurerInvolvedWithoutStatedShareFlagsWhoPaysCheck() throws {
        let quote = "We have sent a copy of this bill to ClearGuard Legal for review under your policy."
        let text = "Lantern Law\nInvoice INV-408-C\nTotal: 1,840.00 EUR\n\(quote)\nPay by 2027-01-12"
        let p = paper(4, text)
        let answer = JSON.obj(("entries", .array([
            .obj(
                ("mail", .string("1")),
                ("kind", .string("bill")),
                ("label", .string("invoice")),
                ("value", .string("Invoice")),
                ("payee", .string("Lantern Law")),
                ("amount", .string("1840.00 EUR")),
                ("due", .string("2027-01-12")),
                ("quote", .string("Total: 1,840.00 EUR")),
                ("insurer_involved", .bool(true)),
                ("insurer_name", .string("ClearGuard Legal")),
                ("insurer_quote", .string(quote))
            ),
        ])))
        let info = try mergeFrom(answer, [p], paperIdx: 0)
        #expect(info.insurerInvolved == true)
        #expect(info.insurerName == "ClearGuard Legal")
        #expect(info.insurerQuote == quote)
        #expect(info.insurerMail == 4)
        #expect(info.shareStated == false)
        #expect(info.ownerShare.isEmpty)
        #expect(info.refundExpected == nil)
        #expect(BillInsurer.needsWhoPays(info) == true)
        #expect(BillInsurer.insurerRest(info) == nil)
    }

    @Test func unstatedPercentageAndSilentMathAreRejected() throws {
        let quote = "MediSafe Health typically reimburses 80% of covered items depending on your deductible."
        let text = "Harbour Clinic\nInvoice HC-905\nTotal: 420.00 EUR\n\(quote)\nPay by 2027-01-15"
        let p = paper(5, text)
        let answer = JSON.obj(("entries", .array([
            .obj(
                ("mail", .string("1")),
                ("kind", .string("bill")),
                ("label", .string("invoice")),
                ("value", .string("Invoice")),
                ("payee", .string("Harbour Clinic")),
                ("amount", .string("420.00 EUR")),
                ("due", .string("2027-01-15")),
                ("quote", .string("Total: 420.00 EUR")),
                ("insurer_involved", .string("true")),
                ("insurer_name", .string("MediSafe Health")),
                ("insurer_quote", .string(quote)),
                ("owner_share", .string("84.00 EUR")),
                ("share_kind", .string("co_pay")),
                ("share_quote", .string(quote)),
                ("refund_expected", .string("336.00 EUR")),
                ("refund_quote", .string(quote))
            ),
        ])))
        let info = try mergeFrom(answer, [p], paperIdx: 0)
        #expect(info.insurerInvolved == true)
        #expect(info.shareStated == false)
        #expect(info.ownerShare.isEmpty)
        #expect(info.refundExpected == nil)
        #expect(BillInsurer.needsWhoPays(info) == true)
        #expect(BillInsurer.verifyAmount("80.00 EUR", currency: "EUR", in: quote) == nil)
        #expect(BillInsurer.verifyAmount("80%", currency: "", in: quote) == nil)
        #expect(BillInsurer.verifyAmount("80.00 EUR", currency: "EUR", in: "MediSafe Health covers 80.00 percent of items.") == nil)
    }

    @Test func standalonePercentageShareEntryGetsCompareDoubt() throws {
        let quote = "MediSafe Health reimburses 80% of covered items."
        let p = paper(6, "Harbour Clinic\nTotal: 420.00 EUR\n\(quote)")
        let raw = JSON.obj(("entries", .array([
            .obj(
                ("mail", .string("1")),
                ("kind", .string("bill")),
                ("label", .string("owner_share")),
                ("value", .string("84.00 EUR")),
                ("quote", .string(quote))
            ),
        ]))).encoded
        let entries = try #require(FolderRead.parsed(raw, [.init(mail: p, text: p.text)], zone: zone))
        let shareEntry = try #require(entries.first { $0.label == "owner_share" })
        #expect(shareEntry.doubt == .compare)
        #expect(BillInsurer.read(entries, paper: p.id).shareStated == false)
    }

    @Test func crossCurrencyNeverSubtractsOrSpoofsCurrency() throws {
        let quote = "Your deductible is 150.00 CHF. ClearGuard Legal handles the rest."
        let text = "Lantern Law\nInvoice INV-408-FX\nTotal fee: 1,840.00 EUR\n\(quote)\nPay by 2027-01-12"
        let p = paper(7, text)
        let answer = JSON.obj(("entries", .array([
            .obj(
                ("mail", .string("1")),
                ("kind", .string("bill")),
                ("label", .string("invoice")),
                ("value", .string("Invoice")),
                ("payee", .string("Lantern Law")),
                ("amount", .string("1840.00 EUR")),
                ("currency", .string("EUR")),
                ("due", .string("2027-01-12")),
                ("quote", .string("Total fee: 1,840.00 EUR")),
                ("insurer_involved", .string("true")),
                ("insurer_name", .string("ClearGuard Legal")),
                ("insurer_quote", .string(quote)),
                ("owner_share", .string("150.00 CHF")),
                ("share_kind", .string("deductible")),
                ("share_quote", .string(quote))
            ),
        ])))
        let info = try mergeFrom(answer, [p], paperIdx: 0)
        #expect(info.totalAmount == "1840.00" && info.totalCurrency == "EUR")
        #expect(info.ownerShare == "150.00" && info.ownerShareCurrency == "CHF")
        #expect(info.shareStated == true)
        #expect(BillInsurer.insurerRest(info) == nil)
        #expect(BillInsurer.verifyAmount("150.00 EUR", currency: "EUR", in: quote) == nil)
        #expect(BillInsurer.verifyAmount("150.00", currency: "EUR", in: "Your deductible is 150.00.") == nil)
    }

    @Test func cedarPhysioPaidFullWithRefundExpectedStaysSeparate() throws {
        let refundQuote = "MediSafe Health refund expected: 336.00 EUR."
        let text = "Cedar Physio\nReceipt CP-771\nPaid in full: 420.00 EUR on 2026-12-22\n\(refundQuote)"
        let p = paper(8, text)
        let answer = JSON.obj(("entries", .array([
            .obj(
                ("mail", .string("1")),
                ("kind", .string("bill")),
                ("label", .string("receipt")),
                ("value", .string("Receipt")),
                ("payee", .string("Cedar Physio")),
                ("amount", .string("420.00 EUR")),
                ("paid_day", .string("2026-12-22")),
                ("quote", .string("Paid in full: 420.00 EUR on 2026-12-22")),
                ("insurer_involved", .string("true")),
                ("insurer_name", .string("MediSafe Health")),
                ("cash_paid", .string("420.00 EUR")),
                ("refund_expected", .string("336.00 EUR")),
                ("refund_source", .string("MediSafe Health")),
                ("refund_quote", .string(refundQuote)),
                ("refund_state", .string("expected"))
            ),
        ])))
        let info = try mergeFrom(answer, [p], paperIdx: 0)
        #expect(info.paper == BillPaper.receipt)
        #expect(info.amount == "420.00" && info.currency == "EUR")
        #expect(info.insurerInvolved == true)
        #expect(info.shareStated == false)
        #expect(info.ownerShare.isEmpty)
        #expect(BillInsurer.needsWhoPays(info) == false)
        #expect(BillInsurer.isRefundExpected(info) == true)
        #expect(BillInsurer.hasSeparateRefundState(info) == true)
        #expect(BillInsurer.effectiveOwnerAmount(info).amount == "420.00")
        let refund = try #require(info.refundExpected)
        #expect(refund.cashPaid == "420.00" && refund.cashCurrency == "EUR")
        #expect(refund.amount == "336.00" && refund.currency == "EUR")
        #expect(refund.source == "MediSafe Health")
        #expect(refund.quote == refundQuote)
        #expect(refund.sourceMail == 8)
        #expect(refund.state == BillInsurer.refundStateExpected)
        #expect(BillInsurer.visibleRefundQuote(info, locked: true).isEmpty)
        #expect(BillInsurer.visibleRefundQuote(info, locked: false) == refundQuote)
    }

    @Test func cedarPhysioUnstatedOrPercentageRefundFallsBackToEmptyAmount() throws {
        let quote = "Submitted to MediSafe Health for reimbursement; 80% refund not confirmed yet."
        let text = "Cedar Physio\nReceipt CP-772\nPaid in full: 420.00 EUR on 2026-12-22\n\(quote)"
        let p = paper(9, text)
        let answer = JSON.obj(("entries", .array([
            .obj(
                ("mail", .string("1")),
                ("kind", .string("bill")),
                ("label", .string("receipt")),
                ("value", .string("Receipt")),
                ("payee", .string("Cedar Physio")),
                ("amount", .string("420.00 EUR")),
                ("paid_day", .string("2026-12-22")),
                ("quote", .string("Paid in full: 420.00 EUR on 2026-12-22")),
                ("insurer_involved", .string("true")),
                ("refund_expected", .string("336.00 EUR")),
                ("refund_source", .string("MediSafe Health")),
                ("refund_quote", .string(quote)),
                ("refund_state", .string("expected"))
            ),
        ])))
        let info = try mergeFrom(answer, [p], paperIdx: 0)
        let refund = try #require(info.refundExpected)
        #expect(refund.cashPaid == "420.00" && refund.cashCurrency == "EUR")
        #expect(refund.amount.isEmpty && refund.currency.isEmpty)
        #expect(refund.source == "MediSafe Health")
        #expect(refund.state == BillInsurer.refundStateExpected)
        #expect(info.ownerShare.isEmpty && info.shareStated == false)
    }

    @Test func northgateGlassInsurerPaysAllStatedZeroShare() throws {
        let quote = "You pay 0.00 EUR. Insurer pays 980.00 EUR."
        let text = "Northgate Glass\nInvoice NG-104\nTotal: 980.00 EUR\n\(quote)\nPay by 2027-01-20"
        let p = paper(12, text)
        let answer = JSON.obj(("entries", .array([
            .obj(
                ("mail", .string("1")),
                ("kind", .string("bill")),
                ("label", .string("invoice")),
                ("value", .string("Invoice")),
                ("payee", .string("Northgate Glass")),
                ("amount", .string("980.00 EUR")),
                ("due", .string("2027-01-20")),
                ("quote", .string("Total: 980.00 EUR")),
                ("insurer_involved", .string("true")),
                ("insurer_quote", .string(quote)),
                ("owner_share", .string("0.00 EUR")),
                ("share_kind", .string("insurer_all")),
                ("share_quote", .string(quote))
            ),
        ])))
        let info = try mergeFrom(answer, [p], paperIdx: 0)
        #expect(info.shareStated == true)
        #expect(info.ownerShare == "0.00" && info.ownerShareCurrency == "EUR")
        #expect(BillInsurer.isInsurerPaysAll(info) == true)
        #expect(BillInsurer.needsWhoPays(info) == false)
        #expect(BillInsurer.insurerRest(info) == BillTotals.Money(currency: "EUR", cents: 98_000))
    }

    @Test func legacyInfoDecodesUnchangedAndNewFieldsRoundTrip() throws {
        let legacy = #"{"payee":"Stromwerk Beispiel","amount":"84.00","currency":"EUR","due":"2026-12-21"}"#
        let decoded = try JSONDecoder().decode(FolderBill.Info.self, from: Data(legacy.utf8))
        #expect(decoded == FolderBill.Info(payee: "Stromwerk Beispiel", amount: "84.00", currency: "EUR", due: "2026-12-21"))
        #expect(decoded.totalAmount.isEmpty && decoded.totalCurrency.isEmpty)
        #expect(decoded.ownerShare.isEmpty && decoded.ownerShareCurrency.isEmpty && decoded.ownerShareQuote.isEmpty && decoded.ownerShareMail == 0)
        #expect(decoded.shareStated == false && decoded.insurerInvolved == false)
        #expect(decoded.insurerName.isEmpty && decoded.insurerQuote.isEmpty && decoded.insurerMail == 0 && decoded.shareKind.isEmpty)
        #expect(decoded.refundExpected == nil)
        #expect(BillInsurer.effectiveOwnerAmount(decoded).amount == "84.00")
        #expect(BillInsurer.needsWhoPays(decoded) == false)
        #expect(BillInsurer.insurerRest(decoded) == nil)

        var partial = FolderBill.Info(payee: "Lantern Law", amount: "1840.00", currency: "EUR", due: "2027-01-12")
        partial.totalAmount = "1840.00"; partial.totalCurrency = "EUR"
        partial.ownerShare = "150.00"; partial.ownerShareCurrency = "EUR"
        partial.ownerShareQuote = "Your deductible is 150.00 EUR."; partial.ownerShareMail = 10
        partial.shareStated = true; partial.insurerInvolved = true
        partial.insurerName = "ClearGuard Legal"; partial.insurerQuote = partial.ownerShareQuote; partial.insurerMail = 10
        partial.shareKind = BillInsurer.deductible
        let roundTripped = try JSONDecoder().decode(FolderBill.Info.self, from: Data(FolderBill.write(partial).utf8))
        #expect(roundTripped == partial)

        var refunded = FolderBill.Info(payee: "Cedar Physio", amount: "420.00", currency: "EUR", paper: BillPaper.receipt, paid: "2026-12-22")
        refunded.totalAmount = "420.00"; refunded.totalCurrency = "EUR"; refunded.insurerInvolved = true
        refunded.refundExpected = BillInsurer.Refund(
            cashPaid: "420.00", cashCurrency: "EUR", amount: "336.00", currency: "EUR",
            source: "MediSafe Health", quote: "MediSafe Health refund expected: 336.00 EUR.", sourceMail: 8, state: BillInsurer.refundStateExpected
        )
        let roundTrippedRefund = try JSONDecoder().decode(FolderBill.Info.self, from: Data(FolderBill.write(refunded).utf8))
        #expect(roundTrippedRefund == refunded)
    }

    @Test func promptListsEveryInsurerFieldAndRules() {
        let prompt = FolderRead.entries("English")
        #expect(prompt.contains(BillInsurer.reading))
        for field in BillInsurer.fields {
            #expect(BillInsurer.reading.contains(field), "missing \(field)")
            #expect(field.count <= 20, "\(field) exceeds FolderRead label cap")
        }
        for cue in ["deductible", "excess", "Selbstbeteiligung", "co-pay", "percentage", "convert currency"] {
            #expect(BillInsurer.reading.contains(cue), "missing \(cue)")
        }
    }

    @Test func carriedAndFilledPreserveSeparateInsurerAndRefundFields() {
        var mailInfo = FolderBill.Info(payee: "Lantern Law", amount: "1840.00", currency: "EUR")
        mailInfo.totalAmount = "1840.00"; mailInfo.totalCurrency = "EUR"
        mailInfo.insurerInvolved = true; mailInfo.insurerName = "ClearGuard Legal"
        mailInfo.ownerShare = "150.00"; mailInfo.ownerShareCurrency = "EUR"
        mailInfo.ownerShareQuote = "Your deductible is 150.00 EUR."; mailInfo.ownerShareMail = 1
        mailInfo.shareStated = true; mailInfo.shareKind = BillInsurer.deductible
        let pdfInfo = FolderBill.Info(payee: "Lantern Law", amount: "1840.00", currency: "EUR", due: "2027-01-12")
        let carried = FolderBill.carried(pdfInfo, mailInfo)
        #expect(carried.shareStated == true && carried.ownerShare == "150.00" && carried.ownerShareMail == 1)
        let filled = FolderBill.filled(pdfInfo, mailInfo)
        #expect(filled.shareStated == true && filled.ownerShare == "150.00" && filled.insurerName == "ClearGuard Legal")

        var refundMail = FolderBill.Info(payee: "Cedar Physio", amount: "420.00", currency: "EUR", paper: BillPaper.receipt, paid: "2026-12-22")
        refundMail.insurerInvolved = true
        refundMail.refundExpected = BillInsurer.Refund(cashPaid: "420.00", cashCurrency: "EUR", amount: "336.00", currency: "EUR", source: "MediSafe Health", quote: "MediSafe Health refund expected: 336.00 EUR.", sourceMail: 5, state: BillInsurer.refundStateExpected)
        let carriedRefund = FolderBill.carried(FolderBill.Info(payee: "Cedar Physio", amount: "420.00", currency: "EUR", paper: BillPaper.receipt, paid: "2026-12-22"), refundMail)
        #expect(carriedRefund.refundExpected == refundMail.refundExpected)
        #expect(carriedRefund.ownerShare.isEmpty && carriedRefund.shareStated == false)
    }

    @Test func tamperedShareEvidenceFailsVerification() {
        var info = FolderBill.Info(payee: "Lantern Law", amount: "1840.00", currency: "EUR")
        info.totalAmount = "1840.00"; info.totalCurrency = "EUR"
        info.insurerInvolved = true; info.shareStated = true
        info.ownerShare = "150.00"; info.ownerShareCurrency = "EUR"
        info.ownerShareQuote = "Your deductible is 150.00 EUR."
        #expect(BillInsurer.hasValidShareEvidence(info, sourceText: "Your deductible is 150.00 EUR.") == true)
        #expect(BillInsurer.hasValidShareEvidence(info, sourceText: "Your deductible is 250.00 EUR.") == false)
        info.ownerShare = "100.00"
        #expect(BillInsurer.hasValidShareEvidence(info, sourceText: "Your deductible is 150.00 EUR.") == false)
    }

    @Test func unprintedInsurerNameAndQuoteAreNotFabricated() throws {
        let text = "Lantern Law\nInvoice INV-408-Z\nTotal fee: 1,840.00 EUR\nPay by 2027-01-12"
        let p = paper(13, text)
        let answer = JSON.obj(("entries", .array([
            .obj(
                ("mail", .string("1")),
                ("kind", .string("bill")),
                ("label", .string("invoice")),
                ("value", .string("Invoice")),
                ("payee", .string("Lantern Law")),
                ("amount", .string("1840.00 EUR")),
                ("due", .string("2027-01-12")),
                ("quote", .string("Total fee: 1,840.00 EUR")),
                ("insurer_involved", .string("true")),
                ("insurer_name", .string("Phantom Cover")),
                ("owner_share", .string("150.00 EUR")),
                ("share_quote", .string("Your deductible is 150.00 EUR."))
            ),
        ])))
        let info = try mergeFrom(answer, [p], paperIdx: 0)
        #expect(info.insurerName.isEmpty)
        #expect(info.shareStated == false)
        #expect(info.ownerShare.isEmpty)
        #expect(BillInsurer.needsWhoPays(info) == true)
    }
}
