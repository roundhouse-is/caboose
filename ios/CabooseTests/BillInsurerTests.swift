import Foundation
import SwiftData
import Testing
@testable import Caboose

/// Insurer partial share, unstated share, rejected percentage/math, currency mismatch,
/// full-pay-then-refund, companion mail quote, medical lock gating, and legacy bill
/// compatibility from shared `bills-insurer.json` (#452, #486). The same as `BillInsurerTest` of the Android app.
@MainActor struct BillInsurerTests {
    private let zone = TimeZone(identifier: "UTC")!
    private func doc() throws -> JSON { try vectors("bills-insurer") }
    private func today(_ d: JSON) throws -> Day { try #require(Day(d["today"]?.text ?? "")) }

    private func paper(_ id: Int, _ text: String, part: Int? = nil, at: Date) -> FolderMail {
        var m = FolderPapers.added(part == nil ? .camera : .mail, "Paper \(id)", nil, now: at, text: text)
        m.id = id
        m.part = part
        m.read = true
        return m
    }

    private func parsedInfo(_ o: JSON, today: Day) throws -> FolderBill.Info {
        let sentAt = Moment(today, 720).date(zone)
        let text = (o["text"]?.items ?? []).compactMap(\.text).joined(separator: "\n")
        let p = paper(1, text, at: sentAt)
        let raw = try #require(o["answer"]).encoded
        let read = try #require(FolderRead.parsed(raw, [FolderRead.Piece(mail: p, text: text)], zone: zone))
        let said = BillPaper.read(read, paper: p.id, text: text)
        let bill = try #require(FolderBill.read(text, today: today, said: said))
        return try #require(FolderBill.merge(p, read, bill, said).compactMap(FolderBill.of).first)
    }

    @Test func insurerExtractionVectorsParseStatedSharesRejectMathIsolateRefundsAndKeepMismatches() throws {
        let d = try doc()
        let day = try today(d)
        let sentAt = Moment(day, 720).date(zone)
        for o in try #require(d["extractions"]?.items) {
            let id = o["id"]?.text ?? ""
            let want = try #require(o["expect"])
            let info = try parsedInfo(o, today: day)
            #expect(info.payee == (want["payee"]?.text ?? ""), "\(id) payee")
            #expect(info.amount == (want["amount"]?.text ?? ""), "\(id) amount")
            #expect(info.currency == (want["currency"]?.text ?? ""), "\(id) currency")
            #expect(info.totalAmount == (want["totalAmount"]?.text ?? ""), "\(id) totalAmount")
            #expect(info.insurerInvolved == (want["insurerInvolved"]?.flag ?? false), "\(id) insurerInvolved")
            #expect(info.insurerName == (want["insurerName"]?.text ?? ""), "\(id) insurerName")
            #expect(info.shareStated == (want["shareStated"]?.flag ?? false), "\(id) shareStated")
            #expect(info.ownerShare == (want["ownerShare"]?.text ?? ""), "\(id) ownerShare")
            #expect(info.ownerShareCurrency == (want["ownerShareCurrency"]?.text ?? ""), "\(id) ownerShareCurrency")
            #expect(info.shareQuote == (want["shareQuote"]?.text ?? ""), "\(id) shareQuote")
            #expect(info.unstatedShare == (want["unstatedShare"]?.flag ?? false), "\(id) unstatedShare")
            #expect(info.shareCurrencyMismatch == (want["shareCurrencyMismatch"]?.flag ?? false), "\(id) shareCurrencyMismatch")
            #expect(info.insurerRest == (want["insurerRest"]?.text ?? ""), "\(id) insurerRest")
            #expect(info.paidFull == (want["paidFull"]?.flag ?? false), "\(id) paidFull")
            #expect(info.cashPaid == (want["cashPaid"]?.text ?? ""), "\(id) cashPaid")
            #expect(info.cashPaidCurrency == (want["cashPaidCurrency"]?.text ?? ""), "\(id) cashPaidCurrency")
            #expect(info.refundExpected == (want["refundExpected"]?.text ?? ""), "\(id) refundExpected")
            #expect(info.refundCurrency == (want["refundCurrency"]?.text ?? ""), "\(id) refundCurrency")
            #expect(info.refundInsurer == (want["refundInsurer"]?.text ?? ""), "\(id) refundInsurer")
            #expect(info.refundState == (want["refundState"]?.text ?? ""), "\(id) refundState")
            if info.paidFull { #expect(info.paper == BillPaper.paid, "\(id) paid_invoice paper") }
            if info.shareStated { #expect(info.shareSourceMail == 1, "\(id) shareSourceMail") }
            if !info.refundState.isEmpty { #expect(info.refundSourceMail == 1, "\(id) refundSourceMail") }
            if want["lock"]?.flag == true {
                #expect(info.visibleShareQuote(locked: true).isEmpty, "\(id) hidden share quote when locked")
                #expect(info.visibleRefundQuote(locked: true).isEmpty, "\(id) hidden refund quote when locked")
                #expect(info.visibleShareQuote(locked: false) == info.shareQuote, "\(id) visible share quote when unlocked")
                #expect(info.visibleRefundQuote(locked: false) == info.refundQuote, "\(id) visible refund quote when unlocked")
                let section = want["section"]?.text ?? ""
                if section == BillSections.medical {
                    var medicalInfo = info
                    medicalInfo.section = section
                    medicalInfo.how = BillSections.model
                    let text = (o["text"]?.items ?? []).compactMap(\.text).joined(separator: "\n")
                    let p = paper(1, text, at: sentAt)
                    var step = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(medicalInfo), quote: info.shareQuote.isEmpty ? info.refundQuote : info.shareQuote, mail: p.id, at: p.at)
                    step.id = 1; step.yours = true; step.due = medicalInfo.due; step.plan = FolderBill.write(medicalInfo)
                    let locked = BillCases.medical(FolderState([p], [step], zone: zone), zone: zone, today: day)
                    #expect(locked[p.id] == info.payee, "\(id) medical lock preserved")
                }
            }
        }
    }

    @Test func verifyMoneyInQuoteHandlesAllowlistPercentTermsSingleNumberAndCurrencyLeakage() {
        #expect(BillPaper.verifyMoneyInQuote("150.00 EUR", "Your deductible is 150.00 EUR."))
        #expect(BillPaper.verifyMoneyInQuote("300,00 EUR", "Ihre Selbstbeteiligung beträgt 300,00 EUR."))
        #expect(BillPaper.verifyMoneyInQuote("300.00 EUR", "Ihre Selbstbeteiligung beträgt 300,00 €.", allowZero: true))
        #expect(BillPaper.verifyMoneyInQuote("0.00 EUR", "Your excess is 0.00 EUR.", allowZero: true))
        #expect(!BillPaper.verifyMoneyInQuote("0.00 EUR", "Your excess is 0.00 EUR.", allowZero: false))
        #expect(BillPaper.verifyMoneyInQuote("150 USD", "Your deductible is 150 USD."))
        #expect(BillPaper.verifyMoneyInQuote("150 GBP", "Your deductible is 150 GBP."))
        #expect(BillPaper.verifyMoneyInQuote("150.00 JPY", "Your deductible is 150.00 JPY."))
        #expect(BillPaper.verifyMoneyInQuote("150", "Your deductible is 150."))
        #expect(BillPaper.verifyMoneyInQuote("10.05", "Your co-pay is 10.05."))
        #expect(BillPaper.verifyMoneyInQuote("150.00 EUR.", "Your deductible is 150.00 EUR."))
        #expect(BillPaper.normalizeMoney("150.00 EUR.") == "150.00")
        #expect(BillPaper.normalizeMoney("150.00 Fr.") == "150.00")
        #expect(BillPaper.normalizeMoney("150.00 SFr.") == "150.00")
        #expect(BillPaper.normalizeMoney("150.00 Rs.") == "150.00")
        #expect(BillPaper.normalizeMoney("150.00.") == "150.00")
        #expect(BillPaper.verifyMoneyInQuote("Rs. 150.00", "Your co-pay is Rs. 150.00."))
        #expect(!BillPaper.verifyMoneyInQuote("20%", "ClearGuard Legal covers 80%, you pay 20%."))
        #expect(!BillPaper.verifyMoneyInQuote("20.00 EUR", "ClearGuard Legal covers 80%, you pay 20%."))
        #expect(!BillPaper.verifyMoneyInQuote("20.00 EUR", "You pay 20 per cent of the bill."))
        #expect(!BillPaper.verifyMoneyInQuote("20.00 EUR", "Ihr Anteil beträgt 20 v. H. der Summe."))
        #expect(!BillPaper.verifyMoneyInQuote("20.00 EUR", "Ihr Anteil beträgt 20 vom Hundert."))
        #expect(!BillPaper.verifyMoneyInQuote("150.00 + 50.00 EUR", "Your deductible is 150.00 EUR and fee is 50.00 EUR."))
        #expect(!BillPaper.verifyMoneyInQuote("-150.00 EUR", "Your deductible is 150.00 EUR."))
        #expect(!BillPaper.verifyMoneyInQuote("150.00 EUR", "Your deductible is 150.00 EUR.", currencyHint: "USD"))
        #expect(!BillPaper.verifyMoneyInQuote("150.00 EUR", "On this 1,840.00 EUR bill, your deductible in CHF is 150.00."))
        #expect(!BillPaper.verifyMoneyInQuote("150.00 TRY", "We will try to settle 150.00."))
        #expect(!BillPaper.verifyMoneyInQuote("150.00 CHF", "Please pay 150.00 Fr 12 Jan."))
        #expect(BillPaper.verifyMoneyInQuote("150.00 CHF", "Please pay 150.00 Fr. by 12 Jan."))
        #expect(!BillPaper.verifyMoneyInQuote("368.00 EUR", "ClearGuard Legal covers 80% of this 1,840.00 EUR bill."))
        #expect(!BillPaper.verifyMoneyInQuote("150.00 USD", "Your deductible is 150.00 EUR."))
        #expect(BillPaper.verifyMoneyInQuote("150.00 USD", "Your deductible is 150.00 USD on this 1,840.00 EUR bill."))
        #expect(!BillPaper.verifyMoneyInQuote("150.00 EUR", "Your deductible is 150.00."))
        #expect(BillPaper.currencyCode("for").isEmpty)
        #expect(BillPaper.currencyCode("and").isEmpty)
        #expect(BillPaper.currencyCode("try").isEmpty)
        #expect(BillPaper.currencyCode("TRY") == "TRY")
        #expect(BillPaper.currencyCode("Fr").isEmpty)
        #expect(BillPaper.currencyCode("FR").isEmpty)
        #expect(BillPaper.currencyCode("Fr.") == "CHF")
        #expect(BillPaper.currencyCode("SFr.") == "CHF")
        #expect(BillPaper.currencyCode("SFR").isEmpty)
        #expect(BillPaper.currencyCode("€") == "EUR")
        #expect(BillPaper.currencyCode("EUR.") == "EUR")
        #expect(BillPaper.currencyCode("Rs").isEmpty)
        #expect(BillPaper.currencyCode("RS").isEmpty)
        #expect(BillPaper.currencyCode("Rs.") == "INR")
        #expect(!BillPaper.verifyMoneyInQuote("150.00", "Please pay RS 150.00.", currencyHint: "INR"))
        #expect(!BillPaper.verifyMoneyInQuote("150.00", "Please pay SFR 150.00.", currencyHint: "CHF"))
    }

    @Test func companionMailShareQuoteWorksWithoutRelatedOrBillsFolder() throws {
        let day = Day("2026-12-30")!
        let sentAt = Moment(day, 720).date(zone)
        let mailQuote = "Your deductible for this matter is 150.00 EUR. We pay the remaining sum directly to Lantern Law."
        let cover = FolderMail(
            id: 10, box: 1, uid: 10, messageId: "<10@test.example>",
            sender: "claims@clearguard.example", name: "ClearGuard Legal", subject: "Claim 408-B",
            at: sentAt, text: "ClearGuard Legal: \(mailQuote)", place: .inside, read: true
        )
        let pdf = paper(11, "Lantern Law\nInvoice LL-408-B\nTotal due: 1,840.00 EUR\nDue date: 2027-01-15\nIBAN: DE89 3704 0044 0532 0130 00", part: 10, at: sentAt)
        let raw = """
        {"entries":[{"mail":"1","kind":"bill","label":"invoice","value":"Invoice","quote":"Total due: 1,840.00 EUR","payee":"Lantern Law","amount":"1840.00 EUR","currency":"EUR","due":"2027-01-15","number":"LL-408-B","account":"DE89 3704 0044 0532 0130 00","total_amount":"1840.00 EUR","insurer_involved":"true","insurer_name":"ClearGuard Legal","owner_share":"150.00 EUR","share_quote":"\(mailQuote)"}]}
        """
        let read = try #require(FolderRead.parsed(raw, [FolderRead.Piece(mail: cover, text: cover.text), FolderRead.Piece(mail: pdf, text: pdf.text)], zone: zone))
        let said = BillPaper.read(read, paper: pdf.id, text: pdf.text, mail: true)
        let bill = try #require(FolderBill.read(pdf.text, today: day, said: said))
        let info = try #require(FolderBill.merge(pdf, read, bill, said).compactMap(FolderBill.of).first)
        #expect(info.shareStated == true)
        #expect(info.insurerName == "ClearGuard Legal")
        #expect(info.ownerShare == "150.00")
        #expect(info.ownerShareCurrency == "EUR")
        #expect(info.insurerRest == "1690.00")
        #expect(info.shareQuote == mailQuote)
        #expect(info.shareSourceMail == 10)
    }

    @Test func unpaidInvoiceCannotEnterRefundFlowOrWipeOwnerShare() throws {
        let day = Day("2026-12-30")!
        let sentAt = Moment(day, 720).date(zone)
        let text = "Cedar Physio\nInvoice CP-900\nTotal due: 420.00 EUR\nDue date: 2027-01-15\nYour co-pay is 84.00 EUR. MediSafe Health reimburses 336.00 EUR after you pay."
        let p = paper(1, text, at: sentAt)
        let raw = """
        {"entries":[{"mail":"1","kind":"bill","label":"invoice","value":"Invoice","quote":"Total due: 420.00 EUR","payee":"Cedar Physio","amount":"420.00 EUR","currency":"EUR","due":"2027-01-15","insurer_involved":"true","owner_share":"84.00 EUR","share_quote":"Your co-pay is 84.00 EUR. MediSafe Health reimburses 336.00 EUR after you pay.","refund_expected":"336.00 EUR","refund_quote":"Your co-pay is 84.00 EUR. MediSafe Health reimburses 336.00 EUR after you pay.","refund_state":"expected"}]}
        """
        let read = try #require(FolderRead.parsed(raw, [FolderRead.Piece(mail: p, text: text)], zone: zone))
        let said = BillPaper.read(read, paper: p.id, text: text)
        let bill = try #require(FolderBill.read(text, today: day, said: said))
        let info = try #require(FolderBill.merge(p, read, bill, said).compactMap(FolderBill.of).first)
        #expect(info.paidFull == false)
        #expect(info.refundExpected.isEmpty)
        #expect(info.refundState.isEmpty)
        #expect(info.shareStated == true)
        #expect(info.ownerShare == "84.00")
        #expect(info.ownerShareCurrency == "EUR")

        // Unpaid invoice with verified refund_quote and no share_quote keeps insurer metadata matching Android.
        let refundOnlyText = "Harbour Clinic\nInvoice HC-99\nTotal due: 420.00 EUR\nDue date: 2027-01-20\nMediSafe Health reimburses 336.00 EUR after you pay."
        let refundOnlyQuote = "MediSafe Health reimburses 336.00 EUR after you pay."
        let refundOnlyPaper = paper(4, refundOnlyText, at: sentAt)
        let refundOnlyRaw = """
        {"entries":[{"mail":"1","kind":"bill","label":"invoice","value":"Invoice","quote":"Total due: 420.00 EUR","payee":"Harbour Clinic","amount":"420.00 EUR","currency":"EUR","due":"2027-01-20","insurer_involved":"true","insurer_name":"MediSafe Health","refund_expected":"336.00 EUR","refund_insurer":"MediSafe Health","refund_quote":"\(refundOnlyQuote)","refund_state":"expected"}]}
        """
        let refundOnlyRead = try #require(FolderRead.parsed(refundOnlyRaw, [FolderRead.Piece(mail: refundOnlyPaper, text: refundOnlyText)], zone: zone))
        let refundOnlySaid = BillPaper.read(refundOnlyRead, paper: refundOnlyPaper.id, text: refundOnlyText)
        let refundOnlyBill = try #require(FolderBill.read(refundOnlyText, today: day, said: refundOnlySaid))
        let refundOnlyInfo = try #require(FolderBill.merge(refundOnlyPaper, refundOnlyRead, refundOnlyBill, refundOnlySaid).compactMap(FolderBill.of).first)
        #expect(refundOnlyInfo.paidFull == false)
        #expect(refundOnlyInfo.cashPaid.isEmpty)
        #expect(refundOnlyInfo.refundExpected.isEmpty)
        #expect(refundOnlyInfo.refundCurrency.isEmpty)
        #expect(refundOnlyInfo.refundInsurer.isEmpty)
        #expect(refundOnlyInfo.refundQuote.isEmpty)
        #expect(refundOnlyInfo.refundSourceMail == 0)
        #expect(refundOnlyInfo.refundState.isEmpty)
        #expect(refundOnlyInfo.insurerInvolved == true)
        #expect(refundOnlyInfo.unstatedShare == true)
        #expect(refundOnlyInfo.insurerName == "MediSafe Health")
        #expect(refundOnlyInfo.totalAmount == "420.00")
        #expect(refundOnlyInfo.shareQuote == refundOnlyQuote)
        #expect(refundOnlyInfo.shareSourceMail == refundOnlyPaper.id)

        // Unpaid invoice with paid_full and hallucinated refund_quote must not emit cash_paid or refund_insurer.
        let badPaidFullRaw = """
        {"entries":[{"mail":"1","kind":"bill","label":"invoice","value":"Invoice","quote":"Total due: 420.00 EUR","payee":"Cedar Physio","amount":"420.00 EUR","currency":"EUR","due":"2027-01-15","paid_full":"true","refund_quote":"Not in text","cash_paid":"420.00 EUR","refund_insurer":"MediSafe Health","refund_state":"expected"}]}
        """
        let badPaidFullRead = try #require(FolderRead.parsed(badPaidFullRaw, [FolderRead.Piece(mail: p, text: text)], zone: zone))
        let badPaidFullSaid = BillPaper.read(badPaidFullRead, paper: p.id, text: text)
        #expect(!badPaidFullSaid.paidFull)
        #expect(badPaidFullSaid.cashPaid.value.isEmpty)
        #expect(badPaidFullSaid.refundInsurer.value.isEmpty)
        #expect(badPaidFullSaid.refundState.isEmpty)

        // Direct BillPaper.read rejects paid_full with a blank quote and hides refundInsurer on unpaid papers.
        let directEntries = [
            FolderEntry(kind: .bill, label: BillPaper.pay, words: "", value: "Invoice", quote: "Total due: 420.00 EUR", mail: p.id, at: sentAt),
            FolderEntry(kind: .bill, label: "paid_full", words: "", value: "true", quote: "   ", mail: p.id, at: sentAt),
            FolderEntry(kind: .bill, label: "refund_insurer", words: "", value: "MediSafe Health", quote: "MediSafe Health reimburses 336.00 EUR after you pay.", mail: p.id, at: sentAt),
            FolderEntry(kind: .bill, label: "refund_state", words: "", value: FolderBill.refundExpected, quote: "MediSafe Health reimburses 336.00 EUR after you pay.", mail: p.id, at: sentAt),
        ]
        let directSaid = BillPaper.read(directEntries, paper: p.id, text: text)
        #expect(!directSaid.paidFull)
        #expect(directSaid.refundInsurer.value.isEmpty)
        #expect(directSaid.refundState.isEmpty)

        // FolderBill.merge guards refundFlow on !doubted && (paidFull || (settled && !refundState.isEmpty)).
        var badDirectRead = directSaid
        badDirectRead.paidFull = false
        badDirectRead.refundState = FolderBill.refundExpected
        badDirectRead.refundExpected = BillPaper.Field(value: "336.00 EUR", quote: "MediSafe Health reimburses 336.00 EUR after you pay.")
        badDirectRead.refundInsurer = BillPaper.Field(value: "MediSafe Health", quote: "MediSafe Health reimburses 336.00 EUR after you pay.")
        let badMerged = try #require(FolderBill.merge(p, directEntries, bill, badDirectRead).compactMap(FolderBill.of).first)
        #expect(!badMerged.paidFull)
        #expect(badMerged.refundState.isEmpty)
        #expect(badMerged.refundExpected.isEmpty)
        #expect(badMerged.refundInsurer.isEmpty)

        // Downgraded paid_invoice (effectiveKind becomes invoice) cannot enter refund flow via raw label.
        let downText = "Cedar Physio\nInvoice CP-901\nTotal due: 420.00 EUR\nDue date: 2027-01-15\nMediSafe Health reimburses 336.00 EUR after you pay."
        let downPaper = paper(2, downText, at: sentAt)
        let downRaw = """
        {"entries":[{"mail":"1","kind":"bill","label":"paid_invoice","value":"Receipt","quote":"Total due: 420.00 EUR","payee":"Cedar Physio","amount":"420.00 EUR","currency":"EUR","due":"2027-01-15","cash_paid":"420.00 EUR","refund_expected":"336.00 EUR","refund_insurer":"MediSafe Health","refund_quote":"MediSafe Health reimburses 336.00 EUR after you pay.","refund_state":"expected"}]}
        """
        let downRead = try #require(FolderRead.parsed(downRaw, [FolderRead.Piece(mail: downPaper, text: downText)], zone: zone))
        let downSaid = BillPaper.read(downRead, paper: downPaper.id, text: downText)
        #expect(downSaid.kind == BillPaper.pay)
        #expect(downSaid.cashPaid.value.isEmpty)
        #expect(downSaid.refundExpected.value.isEmpty)
        #expect(downSaid.refundState.isEmpty)

        // Settled paper with refund_quote but no paid_full, refund_expected or refund_state emits no refund_state.
        let settledText = "Cedar Physio\nPaid invoice CP-902\nTotal paid: 420.00 EUR\nPaid on 2026-12-28\nSubmitted to MediSafe Health for review."
        let settledPaper = paper(3, settledText, at: sentAt)
        let settledRaw = """
        {"entries":[{"mail":"1","kind":"bill","label":"paid_invoice","value":"Paid invoice","quote":"Total paid: 420.00 EUR","payee":"Cedar Physio","amount":"420.00 EUR","currency":"EUR","paid_day":"2026-12-28","refund_quote":"Submitted to MediSafe Health for review."}]}
        """
        let settledRead = try #require(FolderRead.parsed(settledRaw, [FolderRead.Piece(mail: settledPaper, text: settledText)], zone: zone))
        let settledSaid = BillPaper.read(settledRead, paper: settledPaper.id, text: settledText)
        #expect(settledSaid.refundState.isEmpty)
    }

    @Test func parentMailBillAttributesShareAndRefundSourceMailToAttachedPaper() throws {
        let day = Day("2026-12-30")!
        let sentAt = Moment(day, 720).date(zone)
        let attQuote = "Your deductible for this matter is 150.00 EUR."
        let mail = FolderMail(
            id: 10, box: 1, uid: 10, messageId: "<10@test.example>",
            sender: "billing@lantern.example", name: "Lantern Law", subject: "Invoice LL-408-B",
            at: sentAt, text: "Lantern Law\nInvoice LL-408-B\nTotal due: 1,840.00 EUR\nDue date: 2027-01-15\nIBAN: DE89 3704 0044 0532 0130 00",
            place: .inside, read: true
        )
        let pdf = paper(11, "ClearGuard Legal coverage note\n\(attQuote)", part: 10, at: sentAt)
        let raw = """
        {"entries":[{"mail":"1","kind":"bill","label":"invoice","value":"Invoice","quote":"Total due: 1,840.00 EUR","payee":"Lantern Law","amount":"1840.00 EUR","currency":"EUR","due":"2027-01-15","number":"LL-408-B","account":"DE89 3704 0044 0532 0130 00","total_amount":"1840.00 EUR","insurer_involved":"true","insurer_name":"ClearGuard Legal","owner_share":"150.00 EUR","share_quote":"\(attQuote)"}]}
        """
        let read = try #require(FolderRead.parsed(raw, [FolderRead.Piece(mail: mail, text: mail.text), FolderRead.Piece(mail: pdf, text: pdf.text)], zone: zone))
        let said = BillPaper.read(read, paper: mail.id, text: mail.text)
        let bill = try #require(FolderBill.read(mail.text, today: day, said: said))
        let info = try #require(FolderBill.merge(mail, read, bill, said, mails: [mail, pdf]).compactMap(FolderBill.of).first)
        #expect(info.shareStated == true)
        #expect(info.shareSourceMail == 11)

        let refundQuote = "You paid 420.00 EUR in full. Expected refund from MediSafe Health: 336.00 EUR."
        var paidMail = mail
        paidMail.id = 20
        paidMail.text = "Cedar Physio\nPaid invoice CP-20\nTotal paid: 420.00 EUR\nPaid on 2026-12-28"
        let refundPdf = paper(21, refundQuote, part: 20, at: sentAt)
        let refundRaw = """
        {"entries":[{"mail":"1","kind":"bill","label":"paid_invoice","value":"Paid invoice","quote":"Total paid: 420.00 EUR","payee":"Cedar Physio","amount":"420.00 EUR","currency":"EUR","paid_day":"2026-12-28","paid_full":"true","cash_paid":"420.00 EUR","refund_expected":"336.00 EUR","refund_insurer":"MediSafe Health","refund_quote":"\(refundQuote)","refund_state":"expected"}]}
        """
        let refundRead = try #require(FolderRead.parsed(refundRaw, [FolderRead.Piece(mail: paidMail, text: paidMail.text), FolderRead.Piece(mail: refundPdf, text: refundPdf.text)], zone: zone))
        let refundSaid = BillPaper.read(refundRead, paper: paidMail.id, text: paidMail.text)
        let refundBill = try #require(FolderBill.read(paidMail.text, today: day, said: refundSaid))
        let refundInfo = try #require(FolderBill.merge(paidMail, refundRead, refundBill, refundSaid, mails: [paidMail, refundPdf]).compactMap(FolderBill.of).first)
        #expect(refundInfo.paidFull == true)
        #expect(refundInfo.refundSourceMail == 21)
    }

    @Test func mergeNormalizesDotTerminatedCurrenciesWithoutInflatingAmounts() throws {
        let day = Day("2026-12-30")!
        let sentAt = Moment(day, 720).date(zone)
        for (cur, quote, rawAmt) in [("CHF", "Please pay 150.00 Fr.", "150.00 Fr."), ("EUR", "Your deductible is 150.00 EUR.", "150.00 EUR.")] {
            let text = "Lantern Law\nInvoice LL-700\nTotal due: 1,840.00 \(cur)\nDue date: 2027-01-15\n\(quote)"
            let p = paper(1, text, at: sentAt)
            let raw = """
            {"entries":[{"mail":"1","kind":"bill","label":"invoice","value":"Invoice","quote":"Total due: 1,840.00 \(cur)","payee":"Lantern Law","amount":"1840.00 \(cur)","currency":"\(cur)","due":"2027-01-15","total_amount":"1840.00 \(cur)","insurer_involved":"true","owner_share":"\(rawAmt)","share_quote":"\(quote)"}]}
            """
            let read = try #require(FolderRead.parsed(raw, [FolderRead.Piece(mail: p, text: text)], zone: zone))
            let said = BillPaper.read(read, paper: p.id, text: text)
            let bill = try #require(FolderBill.read(text, today: day, said: said))
            let info = try #require(FolderBill.merge(p, read, bill, said).compactMap(FolderBill.of).first)
            #expect(info.ownerShare == "150.00", "\(cur)")
            #expect(info.ownerShareCurrency == cur, "\(cur)")
            #expect(info.insurerRest == "1690.00", "\(cur)")
        }
    }

    @Test func hallucinatedShareQuoteDoesNotFallBackAndStandaloneQuoteRequiresContainment() throws {
        let day = Day("2026-12-30")!
        let sentAt = Moment(day, 720).date(zone)
        let text = "Lantern Law\nInvoice LL-408-Z\nTotal due: 1,840.00 EUR\nDue date: 2027-01-15"
        let p = paper(1, text, at: sentAt)
        let raw = """
        {"entries":[{"mail":"1","kind":"bill","label":"invoice","value":"Invoice","quote":"Total due: 1,840.00 EUR","payee":"Lantern Law","amount":"1840.00 EUR","currency":"EUR","due":"2027-01-15","insurer_involved":"true","share_quote":"ClearGuard covers this"},{"mail":"1","kind":"bill","label":"share_quote","value":"Fabricated sentence","quote":"Total due: 1,840.00 EUR"}]}
        """
        let read = try #require(FolderRead.parsed(raw, [FolderRead.Piece(mail: p, text: text)], zone: zone))
        let said = BillPaper.read(read, paper: p.id, text: text)
        #expect(said.insurerInvolved == false)
        #expect(said.shareQuote.isEmpty)
        let badQuote = try #require(read.first { $0.label == "share_quote" })
        #expect(badQuote.doubt == .compare)

        // Direct BillPaper.read rejects unchecked standalone share_quote and refund_quote without containment.
        let mainLine = "Total due: 1,840.00 EUR"
        let fakeShareEntries = [
            FolderEntry(kind: .bill, label: BillPaper.pay, words: "", value: "Invoice", quote: mainLine, mail: p.id, at: sentAt),
            FolderEntry(kind: .bill, label: "share_quote", words: "", value: "Fabricated sentence", quote: mainLine, mail: p.id, at: sentAt),
        ]
        #expect(BillPaper.read(fakeShareEntries, paper: p.id, text: text).shareQuote.isEmpty)
        let goodShareEntries = [
            FolderEntry(kind: .bill, label: BillPaper.pay, words: "", value: "Invoice", quote: mainLine, mail: p.id, at: sentAt),
            FolderEntry(kind: .bill, label: "share_quote", words: "", value: mainLine, quote: mainLine, mail: p.id, at: sentAt),
        ]
        #expect(BillPaper.read(goodShareEntries, paper: p.id, text: text).shareQuote == mainLine)
        let paidLine = "Total paid: 1,840.00 EUR"
        let paidText = "Lantern Law\nPaid invoice LL-408-Z\n\(paidLine)\nPaid on 2026-12-28"
        let fakeRefundEntries = [
            FolderEntry(kind: .bill, label: BillPaper.paid, words: "", value: "Paid invoice", quote: paidLine, mail: p.id, at: sentAt),
            FolderEntry(kind: .bill, label: "refund_quote", words: "", value: "Fabricated sentence", quote: paidLine, mail: p.id, at: sentAt),
        ]
        #expect(BillPaper.read(fakeRefundEntries, paper: p.id, text: paidText).refundQuote.isEmpty)
        let goodRefundEntries = [
            FolderEntry(kind: .bill, label: BillPaper.paid, words: "", value: "Paid invoice", quote: paidLine, mail: p.id, at: sentAt),
            FolderEntry(kind: .bill, label: "refund_quote", words: "", value: paidLine, quote: paidLine, mail: p.id, at: sentAt),
        ]
        #expect(BillPaper.read(goodRefundEntries, paper: p.id, text: paidText).refundQuote == paidLine)
    }

    @Test func refundAmountIsVerifiedAgainstItsOwnQuote() throws {
        let day = Day("2026-12-30")!
        let sentAt = Moment(day, 720).date(zone)
        let coverText = "Expected refund from MediSafe Health: 336.00 EUR."
        let pdfText = "Cedar Physio\nPaid invoice CP-2026-42\nTotal paid: 420.00 EUR\nPaid on 2026-12-28\nYou paid 420.00 EUR in full."
        let pdf = paper(11, pdfText, part: 10, at: sentAt)
        let entries = [
            FolderEntry(kind: .bill, label: BillPaper.paid, words: "", value: "Paid invoice", quote: "Total paid: 420.00 EUR", mail: 11, at: sentAt),
            FolderEntry(kind: .bill, label: "paid_full", words: "", value: "true", quote: "You paid 420.00 EUR in full.", mail: 11, at: sentAt),
            FolderEntry(kind: .bill, label: "refund_expected", words: "", value: "336.00 EUR", quote: coverText, mail: 11, at: sentAt),
            FolderEntry(kind: .bill, label: "refund_currency", words: "", value: "EUR", quote: coverText, mail: 11, at: sentAt),
            FolderEntry(kind: .bill, label: "refund_state", words: "", value: FolderBill.refundExpected, quote: coverText, mail: 11, at: sentAt),
        ]
        let said = BillPaper.read(entries, paper: pdf.id, text: pdf.text, mail: true)
        #expect(said.refundExpected.value == "336.00 EUR")
        #expect(said.refundCurrency.value == "EUR")
        #expect(said.refundState == FolderBill.refundExpected)
    }

    @Test func legacyBillPayloadsDecodeCleanlyAndOmitNewInsurerKeysWhenReencoded() throws {
        let d = try doc()
        let insurerKeys = [
            "totalAmount", "ownerShare", "ownerShareCurrency", "shareQuote", "shareSourceMail",
            "insurerInvolved", "shareStated", "insurerName", "paidFull", "cashPaid", "cashPaidCurrency",
            "refundExpected", "refundCurrency", "refundInsurer", "refundQuote", "refundSourceMail", "refundState",
        ]
        for o in try #require(d["legacy"]?.items) {
            let id = o["id"]?.text ?? ""
            let want = try #require(o["expect"])
            let info = try JSONDecoder().decode(FolderBill.Info.self, from: Data(try #require(o["json"]).encoded.utf8))
            #expect(info.wholeBill == (want["wholeBill"]?.text ?? ""), "\(id) wholeBill")
            #expect(info.totalAmount == (want["totalAmount"]?.text ?? ""), "\(id) totalAmount")
            #expect(info.ownerShare == (want["ownerShare"]?.text ?? ""), "\(id) ownerShare")
            #expect(info.ownerShareCurrency == (want["ownerShareCurrency"]?.text ?? ""), "\(id) ownerShareCurrency")
            #expect(info.shareQuote == (want["shareQuote"]?.text ?? ""), "\(id) shareQuote")
            #expect(info.shareSourceMail == (want["shareSourceMail"]?.count ?? 0), "\(id) shareSourceMail")
            #expect(info.insurerInvolved == (want["insurerInvolved"]?.flag ?? false), "\(id) insurerInvolved")
            #expect(info.shareStated == (want["shareStated"]?.flag ?? false), "\(id) shareStated")
            #expect(info.insurerName == (want["insurerName"]?.text ?? ""), "\(id) insurerName")
            #expect(info.unstatedShare == (want["unstatedShare"]?.flag ?? false), "\(id) unstatedShare")
            #expect(info.shareCurrencyMismatch == (want["shareCurrencyMismatch"]?.flag ?? false), "\(id) shareCurrencyMismatch")
            #expect(info.insurerRest == (want["insurerRest"]?.text ?? ""), "\(id) insurerRest")
            #expect(info.paidFull == (want["paidFull"]?.flag ?? false), "\(id) paidFull")
            #expect(info.cashPaid == (want["cashPaid"]?.text ?? ""), "\(id) cashPaid")
            #expect(info.cashPaidCurrency == (want["cashPaidCurrency"]?.text ?? ""), "\(id) cashPaidCurrency")
            #expect(info.refundExpected == (want["refundExpected"]?.text ?? ""), "\(id) refundExpected")
            #expect(info.refundCurrency == (want["refundCurrency"]?.text ?? ""), "\(id) refundCurrency")
            #expect(info.refundInsurer == (want["refundInsurer"]?.text ?? ""), "\(id) refundInsurer")
            #expect(info.refundQuote == (want["refundQuote"]?.text ?? ""), "\(id) refundQuote")
            #expect(info.refundSourceMail == (want["refundSourceMail"]?.count ?? 0), "\(id) refundSourceMail")
            #expect(info.refundState == (want["refundState"]?.text ?? ""), "\(id) refundState")
            let reencoded = try #require(JSON.parse(FolderBill.write(info))?.fields)
            let keys = Set(reencoded.map(\.key))
            for k in insurerKeys {
                #expect(!keys.contains(k), "\(id) unexpected legacy key \(k)")
            }
        }
    }

    @Test func filledAndCarriedNeverMixShareStatedAndRefundState() {
        let base = FolderBill.Info(payee: "Lantern Law", amount: "1840.00", currency: "EUR")
        var withShare = base
        withShare.totalAmount = "1840.00"; withShare.ownerShare = "150.00"; withShare.ownerShareCurrency = "EUR"
        withShare.shareQuote = "Your deductible is 150.00 EUR."; withShare.shareSourceMail = 2
        withShare.insurerInvolved = true; withShare.shareStated = true; withShare.insurerName = "ClearGuard Legal"

        var withRefund = base
        withRefund.paidFull = true; withRefund.cashPaid = "420.00"; withRefund.cashPaidCurrency = "EUR"
        withRefund.refundExpected = "336.00"; withRefund.refundCurrency = "EUR"
        withRefund.refundInsurer = "MediSafe Health"; withRefund.refundQuote = "Expected refund: 336.00 EUR."
        withRefund.refundSourceMail = 3; withRefund.refundState = FolderBill.refundExpected

        let filledShare = FolderBill.filled(base, withShare)
        #expect(filledShare.shareStated && filledShare.ownerShare == "150.00" && filledShare.shareSourceMail == 2)
        #expect(!filledShare.paidFull && filledShare.refundState.isEmpty)

        let filledNoMix = FolderBill.filled(withShare, withRefund)
        #expect(filledNoMix.shareStated && filledNoMix.ownerShare == "150.00")
        #expect(!filledNoMix.paidFull && filledNoMix.refundExpected.isEmpty && filledNoMix.refundState.isEmpty)

        let carriedShare = FolderBill.carried(base, withShare)
        #expect(carriedShare.shareStated && carriedShare.ownerShare == "150.00" && carriedShare.shareSourceMail == 2)
        #expect(!carriedShare.paidFull && carriedShare.refundState.isEmpty)

        let carriedNoMix = FolderBill.carried(withShare, withRefund)
        #expect(carriedNoMix.shareStated && carriedNoMix.ownerShare == "150.00")
        #expect(!carriedNoMix.paidFull && carriedNoMix.refundExpected.isEmpty && carriedNoMix.refundState.isEmpty)

        let settled = FolderBill.Info(payee: "Cedar Physio", amount: "420.00", currency: "EUR", paper: BillPaper.paid, paid: "2026-12-28")
        let carriedRefund = FolderBill.carried(settled, withRefund)
        #expect(carriedRefund.paidFull && carriedRefund.refundExpected == "336.00" && carriedRefund.refundSourceMail == 3)
        #expect(!carriedRefund.shareStated && carriedRefund.ownerShare.isEmpty)

        var refundNoPaidFull = withRefund
        refundNoPaidFull.paidFull = false
        let pdfUnpaid = FolderBill.Info(payee: "Cedar Physio", amount: "420.00", currency: "EUR", paper: BillPaper.pay)
        let noUnpaidRefund = FolderBill.carried(pdfUnpaid, refundNoPaidFull)
        #expect(!noUnpaidRefund.paidFull && noUnpaidRefund.refundState.isEmpty && noUnpaidRefund.refundExpected.isEmpty)

        // Conflict guard stops insurerInvolved, insurerName, totalAmount, and shareQuote leaking across share/refund conflicts.
        var bareShare = base
        bareShare.shareStated = true; bareShare.ownerShare = "40.00"; bareShare.ownerShareCurrency = "EUR"
        var refundMeta = withRefund
        refundMeta.totalAmount = "420.00"; refundMeta.insurerInvolved = true; refundMeta.insurerName = "MediSafe Health"
        let conflictCarried = FolderBill.carried(bareShare, refundMeta)
        #expect(!conflictCarried.insurerInvolved && conflictCarried.insurerName.isEmpty && conflictCarried.totalAmount.isEmpty)
        let conflictFilled = FolderBill.filled(bareShare, refundMeta)
        #expect(!conflictFilled.insurerInvolved && conflictFilled.insurerName.isEmpty && conflictFilled.totalAmount.isEmpty)

        var refundWithEmptyShareQuote = refundMeta
        refundWithEmptyShareQuote.shareQuote = ""
        let reverseConflict = FolderBill.carried(refundWithEmptyShareQuote, withShare)
        #expect(reverseConflict.shareQuote.isEmpty && !reverseConflict.shareStated)
        var refundNoPaidFullWithShareQuote = refundNoPaidFull
        refundNoPaidFullWithShareQuote.shareQuote = "Ignored quote"
        let quoteNoRefundLeak = FolderBill.carried(base, refundNoPaidFullWithShareQuote)
        #expect(quoteNoRefundLeak.shareQuote.isEmpty)
        #expect(!noUnpaidRefund.insurerInvolved)
    }

    @Test func promptContractPlacesInsurerReadingAfterBillSubsAndNamesEveryField() throws {
        let prompt = FolderRead.entries("English")
        let subsRange = try #require(prompt.range(of: BillSubs.reading))
        let insurerRange = try #require(prompt.range(of: BillPaper.insurerReading))
        #expect(subsRange.upperBound <= insurerRange.lowerBound)
        #expect(!BillPaper.reading.contains(BillPaper.insurerReading))
        for k in BillPaper.insurerFields {
            #expect(BillPaper.insurerReading.contains(k), "missing \(k) in BillPaper.insurerReading")
            #expect(k.count <= 20, "label \(k) exceeds 20 chars")
        }
        #expect(!BillPaper.insurerReading.contains("\u{2014}"))
        #expect(!BillPaper.insurerReading.contains("\u{2013}"))
    }

    // MARK: - Wave 2 UI, state, totals, reminders, actions, and card linkage

    private static var phones: [AppModel] = []
    private func phone() throws -> AppModel {
        let a = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: "insurer-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
        Self.phones.append(a)
        return a
    }

    private func makePaper(_ id: Int, _ text: String, part: Int? = nil, at: Date, name: String = "", subject: String = "") -> FolderMail {
        var m = FolderPapers.added(part == nil ? .camera : .mail, subject.isEmpty ? "Paper \(id)" : subject, nil, now: at, text: text)
        m.id = id
        m.part = part
        m.name = name
        m.read = true
        m.found = at
        m.readAt = at
        return m
    }

    private func makeMail(_ id: Int, _ text: String, at: Date, name: String = "", subject: String = "") -> FolderMail {
        var m = FolderMail()
        m.id = id
        m.subject = subject.isEmpty ? "Mail \(id)" : subject
        m.at = at
        m.text = text
        m.name = name
        m.place = .inside
        m.read = true
        m.own = false
        m.found = at
        m.readAt = at
        return m
    }

    private func makeStep(_ id: Int, _ info: FolderBill.Info, mail: Int, at: Date) -> FolderEntry {
        var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(info), quote: info.shareQuote.isEmpty ? info.refundQuote : info.shareQuote, mail: mail, at: at)
        e.id = id
        e.yours = true
        e.due = info.due
        e.plan = FolderBill.write(info)
        return e
    }

    private func doneEntry(_ id: Int, step: Int, words: String, day: Day, at: Date) -> FolderEntry {
        var e = FolderEntry(id: id, kind: .event, label: FolderEntry.done, words: FolderState.did(words), quote: "Done", mail: 0, message: UUID(), at: at, fix: .mine, fixed: at)
        e.plan = BillMail.writePaid(.init(how: BillMail.howYou, day: day.iso, step: step))
        return e
    }

    private func splitInfo(payee: String = "Lantern Law", whole: String = "1840.00", share: String = "150.00", currency: String = "EUR", due: String = "2027-01-12", account: String = "DE89370400440532013000", number: String = "LL-408", section: String = "one_off", insurer: String = "ClearGuard Legal", quote: String = "Your deductible is 150.00 EUR.") -> FolderBill.Info {
        var i = FolderBill.Info(payee: payee, amount: whole, currency: currency, due: due, account: account, reference: number, section: section, how: BillSections.model, number: number)
        i.totalAmount = whole
        i.ownerShare = share
        i.ownerShareCurrency = currency
        i.insurerInvolved = true
        i.shareStated = true
        i.insurerName = insurer
        i.shareQuote = quote
        i.shareSourceMail = 1
        i.looked = true
        i.join = BillJoin.new
        return i
    }

    private func refundInfo(payee: String = "Cedar Physio", cash: String = "420.00", refund: String = "336.00", currency: String = "EUR", state: String = FolderBill.refundExpected, paid: String = "2027-01-01", section: String = "medical", quote: String = "Paid 420.00 EUR for rehab. MediSafe Health refunds 336.00 EUR.") -> FolderBill.Info {
        var i = FolderBill.Info(payee: payee, amount: cash, currency: currency, section: section, how: BillSections.model, number: "CP-2026-42", paper: BillPaper.paid, paid: paid)
        i.paidFull = true
        i.cashPaid = cash
        i.cashPaidCurrency = currency
        i.refundExpected = state == FolderBill.refundUnstated ? "" : refund
        i.refundCurrency = currency
        i.refundInsurer = "MediSafe Health"
        i.refundQuote = quote
        i.refundSourceMail = 1
        i.refundState = state
        i.looked = true
        i.join = BillJoin.new
        return i
    }

    @Test func splitShareShowsOwnerPayableOnlyRejectsFullSumQrAndClosesCleanly() throws {
        let day = Day("2027-01-01")!
        var i = splitInfo()
        i.codes = ["BCD\n002\n1\nSCT\n\nLantern Law\nDE89370400440532013000\nEUR1840.00\n\n\nLL-408"]
        let open = BillCases.case(1, i, paid: nil, today: day)
        #expect(open.amount == "150.00 EUR")
        #expect(BillsPage.splitLine(i) == "Your part 150.00 EUR of 1,840.00 EUR, the insurer pays the rest.")
        #expect(BillsPage.paidButton(open) == "I paid 150.00 EUR")
        #expect(BillsPage.payButton(open) == "Pay 150.00 EUR")
        #expect(BillsPage.details(i).amount.value == "150.00")
        #expect(BillsPage.code(i)?.amount.value == "150.00")
        #expect(BillsPage.code(i)?.code == nil)
        let said = BillsPage.said(open)
        #expect(said.insurer?.isSplitShare == true)
        #expect(said.typed?.amount.value == "150.00")
        #expect(!said.rest)

        let paid = BillCases.case(1, i, paid: Day("2026-12-29")!, today: day)
        #expect(!paid.open)
        #expect(paid.lamp == .green)
        #expect(paid.state == "Paid 29 Dec 2026 · nothing left open.")
        #expect(BillsPage.note(paid, day, shut: false) == "Insurer rest: 1,690.00 EUR (not your debt)")

        let month = BillTotals.month([open], today: day)
        #expect(month.due == [BillTotals.Money(currency: "EUR", cents: 15_000)])
        #expect(month.insurerRest == [BillTotals.Money(currency: "EUR", cents: 169_000)])
        let body = try #require(BillTotals.body(month))
        #expect(body.contains("Insurer rest (excluded): 1,690.00 EUR."))
    }

    @Test func unstatedShareAndCurrencyMismatchStayInHaveALookWithNoRemindersOrTotals() throws {
        let day = Day("2027-01-01")!
        let at = Moment(day.plus(days: -40), 600).date(zone)
        var unstated = FolderBill.Info(payee: "Roadway Cover", amount: "1840.00", currency: "EUR", due: "2027-01-04", account: "DE89370400440532013000", section: "one_off", how: BillSections.model, number: "RC-112")
        unstated.totalAmount = "1840.00"; unstated.insurerInvolved = true; unstated.shareStated = false; unstated.insurerName = "ClearGuard Legal"; unstated.looked = true; unstated.join = BillJoin.new
        var mismatch = splitInfo(payee: "Alpine Legal", whole: "1840.00", share: "150.00", currency: "EUR", due: "2027-01-04", number: "AL-9")
        mismatch.ownerShareCurrency = "CHF"
        #expect(mismatch.shareCurrencyMismatch)
        #expect(!mismatch.isSplitShare)
        #expect(Bill.Insurer(from: mismatch).shareCurrency == "CHF")

        let m1 = makeMail(1, "Invoice RC-112", at: at), m2 = makeMail(2, "Invoice AL-9", at: at)
        let s1 = makeStep(1, unstated, mail: 1, at: at), s2 = makeStep(2, mismatch, mail: 2, at: at)
        let st = FolderState([m1, m2], [s1, s2], zone: zone, today: day)
        #expect(st.openSteps.isEmpty)

        let cases = BillCases.of(st, zone: zone, today: day)
        #expect(cases.count == 2)
        for c in cases {
            #expect(c.state == "Check who pays")
            #expect(c.lamp == .amber)
            #expect(c.payBy.isEmpty)
            #expect(BillsPage.need(c) == "Check who pays")
            #expect(!BillsPage.asks(c))
            #expect(BillsPage.ways(c).isEmpty)
            #expect(!BillCases.unknown(c, found: day))
        }
        let month = BillTotals.month(cases, today: day)
        #expect(month.due.isEmpty && month.settled.isEmpty)
        #expect(month.check.count == 2)
        let remind = FolderRemind(st, .init(), seen: nil, now: Moment(day, 600))
        #expect(remind.all.isEmpty)
        let dueRemind = FolderRemind(st, .init(), seen: nil, now: Moment(Day("2027-01-04")!, 600))
        #expect(dueRemind.all.isEmpty && dueRemind.notice.isEmpty)

        let app = try phone()
        let f = app.folders.work.startBills()
        f.mails = [m1, m2]; f.entries = [s1, s2]; try app.store.context.save()
        let rows = ActionsDesk().board(store: app.store, folders: app.folders, timetable: nil, chats: [], today: day, zone: zone).rows
        #expect(rows.count == 2)
        #expect(rows.allSatisfy { $0.kind == .folderDecide && $0.title.hasPrefix("Check who pays ") })
        for r in rows {
            if case .billCase(let fid, _) = r.input.target { #expect(fid == f.id) } else { Issue.record("expected .billCase target") }
        }
    }

    @Test func answerSharePersistsCorrectionSupportsUndoAndRefusesInvalidOrRefundBills() async throws {
        let day = Day("2027-01-01")!
        let at = Moment(day, 600).date(zone)
        let app = try phone()
        let f = app.folders.work.startBills()
        var i = FolderBill.Info(payee: "Roadway Cover", amount: "1840.00", currency: "EUR", due: "2027-01-12", section: "one_off", how: BillSections.model, number: "RC-112")
        i.totalAmount = "1840.00"; i.insurerInvolved = true; i.shareStated = false; i.insurerName = "ClearGuard Legal"; i.shareQuote = "Coverage noted."; i.shareSourceMail = 1; i.looked = true; i.join = BillJoin.new
        let m = makePaper(1, "Invoice RC-112", at: at)
        let s = makeStep(1, i, mail: 1, at: at)
        f.mails = [m]; f.entries = [s]

        #expect(app.folders.work.answerShare(f, step: 1, choice: .part("1900.00")).isEmpty)
        let old = app.folders.work.answerShare(f, step: 1, choice: .part("150.00"))
        #expect(old.count == 1)
        let saved = try #require(FolderBill.of(f.entries[0]))
        #expect(saved.isSplitShare && saved.ownerShare == "150.00" && saved.shareAnsweredByUser)
        #expect(saved.shareQuote == "Coverage noted." && saved.shareSourceMail == 1 && saved.insurerName == "ClearGuard Legal")

        await app.folders.work.undo(f, entries: old)
        let undone = try #require(FolderBill.of(f.entries[0]))
        #expect(undone.unstatedShare && !undone.shareAnsweredByUser)

        _ = app.folders.work.answerShare(f, step: 1, choice: .nothing)
        #expect(try #require(FolderBill.of(f.entries[0])).insurerPaysAll)

        _ = app.folders.work.answerShare(f, step: 1, choice: .all)
        let all = try #require(FolderBill.of(f.entries[0]))
        #expect(all.shareStated && all.ownerShare == "1840.00" && !all.isSplitShare && !all.unstatedShare)

        let rf = refundInfo()
        let rm = makePaper(2, "Paid invoice CP-2026-42", at: at)
        let rs = makeStep(2, rf, mail: 2, at: at)
        f.mails.append(rm); f.entries.append(rs)
        #expect(app.folders.work.answerShare(f, step: 2, choice: .part("10.00")).isEmpty)
    }

    @Test func insurerPaysAllExcludesDebtAndRemindersWhileKeepingRest() throws {
        let day = Day("2027-01-01")!
        let at = Moment(day, 600).date(zone)
        let i = splitInfo(payee: "Northgate Glass", whole: "980.00", share: "0.00", due: "2027-01-12", number: "NG-91", insurer: "AutoShield", quote: "Your excess is 0.00 EUR.")
        let m = makeMail(1, "Invoice NG-91", at: at)
        let s = makeStep(1, i, mail: 1, at: at)
        let st = FolderState([m], [s], zone: zone, today: day)
        #expect(st.openSteps.isEmpty)
        let c = try #require(BillCases.of(st, zone: zone, today: day).first)
        #expect(!c.open && c.lamp == .off && c.amount == "0.00 EUR")
        #expect(c.state == "0.00 EUR yours · Insurer pays 980.00 EUR.")
        #expect(BillsPage.ways(c).isEmpty)
        let month = BillTotals.month([c], today: day)
        #expect(month.due.isEmpty && month.settled.isEmpty)
        #expect(month.insurerRest == [BillTotals.Money(currency: "EUR", cents: 98_000)])
        let remind = FolderRemind(st, .init(), seen: nil, now: Moment(day, 600))
        #expect(remind.all.isEmpty)
        let dueRemind = FolderRemind(st, .init(), seen: nil, now: Moment(Day("2027-01-12")!, 600))
        #expect(dueRemind.all.isEmpty && dueRemind.notice.isEmpty)
        #expect(!BillMail.insurerDraft(c, paid: nil, replyTo: "claims@autoshield.example", today: day).body.contains("0.00  mine"))

        let remAt = Moment(Day("2027-01-15")!, 600).date(zone)
        var rem = FolderBill.Info(payee: "Northgate Glass", amount: "980.00", currency: "EUR", due: "2027-01-25", account: "DE89370400440532013000", section: "one_off", how: BillSections.model, number: "NG-91")
        rem.kind = BillJoin.reminder; rem.join = BillJoin.same; rem.into = 1; rem.rule = 1; rem.looked = true
        let m2 = makeMail(2, "Reminder 1 NG-91", at: remAt)
        let s2 = makeStep(2, rem, mail: 2, at: remAt)
        let stWithRem = FolderState([m, m2], [s, s2], zone: zone, today: Day("2027-01-15")!)
        let remRemind = FolderRemind(stWithRem, .init(), seen: at, now: Moment(Day("2027-01-15")!, 600))
        let remLines = remRemind.lines(remRemind.notice)
        #expect(remLines.contains { $0.contains("Sender asks for the rest: 980.00 EUR.") })
        let initQuiet = FolderRemind(stWithRem, .init(), seen: nil, now: Moment(day, 600))
        #expect(initQuiet.all.allSatisfy { $0.entry?.id != 1 })
    }

    @Test func refundFlowSeparatesCashPaidFromWaitingRefundAndMarksReceived() throws {
        let day = Day("2027-01-01")!
        let at = Moment(day, 600).date(zone)
        let waiting = refundInfo()
        let unstated = refundInfo(payee: "Oak Physio", cash: "120.00", refund: "", state: FolderBill.refundUnstated)
        let c1 = BillCases.case(1, waiting, paid: day, today: day)
        let c2 = BillCases.case(2, unstated, paid: day, today: day)
        #expect(!c1.open && c1.lamp == .blue && c1.state == "Paid full - Refund expected" && c1.amount == "420.00 EUR")
        #expect(BillsPage.ways(c1).isEmpty)

        let month = BillTotals.month([c1, c2], today: day)
        #expect(month.settled == [BillTotals.Money(currency: "EUR", cents: 54_000)])
        #expect(month.refundWaiting == [BillTotals.Money(currency: "EUR", cents: 33_600)])
        #expect(month.refundUnstatedCount == 1)
        let body = try #require(BillTotals.body(month))
        #expect(body.contains("Refunds waiting (separate): 336.00 EUR."))
        #expect(body.contains("1 refund expected, sum not stated yet."))

        let app = try phone()
        let f = app.folders.work.startBills()
        f.mails = [makePaper(1, "Paid CP-2026-42", at: at)]
        f.entries = [makeStep(1, waiting, mail: 1, at: at)]
        let old = app.folders.work.markRefundReceived(f, step: 1)
        #expect(old.count == 1)
        let got = try #require(FolderBill.of(f.entries[0]))
        #expect(got.isRefundReceived && got.cashPaid == "420.00")
        let received = BillCases.case(1, got, paid: day, today: day)
        #expect(received.lamp == .green && received.state.contains("Refund received"))
        let after = BillTotals.month([received], today: day)
        #expect(after.settled == [BillTotals.Money(currency: "EUR", cents: 42_000)])
        #expect(after.refundWaiting.isEmpty)
    }

    @Test func laterFullSumReminderKeepsOwnerClosedFlagsUnexpectedFeeAndHidesMedicalQuotes() throws {
        let day = Day("2027-01-01")!
        let d1 = Moment(Day("2026-12-20")!, 600).date(zone)
        let paidAt = Moment(Day("2026-12-29")!, 600).date(zone)
        let d2 = Moment(day, 600).date(zone)
        let first = splitInfo(payee: "Bramwell Legal", whole: "1840.00", share: "150.00", due: "2026-12-29", number: "BL-302")
        var rem = FolderBill.Info(payee: "Bramwell Legal", amount: "1865.00", currency: "EUR", due: "2027-01-12", account: "DE89370400440532013000", section: "one_off", how: BillSections.model, number: "BL-302")
        rem.kind = BillJoin.reminder; rem.join = BillJoin.same; rem.into = 1; rem.rule = 1; rem.looked = true
        rem.lines = [BillJoin.Line(label: "claim", amount: "1840.00 EUR"), BillJoin.Line(label: "fee", amount: "25.00 EUR")]
        let m1 = makePaper(1, "Invoice BL-302", at: d1), m2 = makeMail(2, "Reminder 1 BL-302", at: d2)
        let s1 = makeStep(1, first, mail: 1, at: d1), s2 = makeStep(2, rem, mail: 2, at: d2)
        let done = doneEntry(3, step: 1, words: s1.words, day: Day("2026-12-29")!, at: paidAt)
        let st = FolderState([m1, m2], [s1, done, s2], zone: zone, today: day)
        #expect(st.openSteps.isEmpty)
        let c = try #require(BillCases.of(st, zone: zone, today: day).first)
        #expect(!c.open && c.lamp == .green && c.again.isEmpty)
        #expect(c.senderAsksRest == "1,690.00 EUR")
        #expect(c.reminderFeeFlag == "Fee not assigned yet - check reminder")
        #expect(c.reminderStep == 2)
        let remind = FolderRemind(st, .init(), seen: d1, now: Moment(day, 600))
        #expect(remind.lines(remind.notice).contains { $0.contains("Sender asks for the rest: 1,690.00 EUR.") })
        let draft = BillMail.insurerDraft(c, paid: Day("2026-12-29")!, replyTo: "claims@clearguard.example", today: day)
        #expect(draft.body.contains("Remaining share: 1,690.00 EUR"))
        #expect(draft.body.contains("new fee"))

        // Unexpected fee detected from amount > wholeBill even without parsed lines.
        var remNoLines = rem
        remNoLines.lines = []
        let stNoLines = FolderState([m1, m2], [s1, done, makeStep(2, remNoLines, mail: 2, at: d2)], zone: zone, today: day)
        let cNoLines = try #require(BillCases.of(stNoLines, zone: zone, today: day).first)
        #expect(cNoLines.reminderFeeFlag == "Fee not assigned yet - check reminder")

        // Medical lock hides quote in model and suppresses payee/quote in reminder text and insurer draft.
        let med = splitInfo(payee: "Harbour Clinic", whole: "420.00", share: "40.00", due: "2027-01-12", number: "HC-208", section: "medical", insurer: "MediSafe Health", quote: "Patient co-pay for physiotherapy (code PT-44) is 40.00 EUR.")
        let mm1 = makePaper(1, "Invoice HC-208", at: d1), mm2 = makeMail(2, "Reminder 1 HC-208", at: d2)
        let ms1 = makeStep(1, med, mail: 1, at: d1)
        var mrem = rem; mrem.payee = "Harbour Clinic"; mrem.number = "HC-208"; mrem.section = "medical"; mrem.amount = "420.00"; mrem.lines = []
        let ms2 = makeStep(2, mrem, mail: 2, at: d2)
        let mdone = doneEntry(3, step: 1, words: ms1.words, day: Day("2026-12-29")!, at: paidAt)
        let mst = FolderState([mm1, mm2], [ms1, mdone, ms2], zone: zone, today: day)
        #expect(med.visibleShareQuote(locked: true).isEmpty)
        let mLines = FolderRemind(mst, .init(), seen: d1, now: Moment(day, 600)).lines(FolderRemind(mst, .init(), seen: d1, now: Moment(day, 600)).notice)
        #expect(mLines.contains("A reminder came"))
        #expect(!mLines.joined(separator: " ").contains("PT-44"))
        let mc = try #require(BillCases.of(mst, zone: zone, today: day).first)
        let mDraft = BillMail.insurerDraft(mc, paid: Day("2026-12-29")!, replyTo: "claims@medisafe.example", today: day)
        #expect(!mDraft.body.contains("PT-44") && !mDraft.body.contains("physiotherapy"))
    }

    @Test func cardLinkageAndTellPaidCloseSplitShareWithoutLeavingPartialBalance() throws {
        let day = Day("2027-01-01")!
        let at = Moment(day, 600).date(zone)
        let i = splitInfo()
        let cardInfo = FolderBill.Info(payee: "Lantern Law", amount: "150.00", currency: "EUR", due: "2027-01-12", account: "DE89370400440532013000", reference: "LL-408", section: "one_off", how: BillSections.model, number: "LL-408")
        #expect(BillPaid.same(cardInfo, i))

        let c = BillCases.case(1, i, paid: nil, today: day)
        var card = Bill(payee: .init("Lantern Law", .printed), amount: .init("1840.00", .printed), due: .init("2027-01-12", .printed))
        card.currency = "EUR"; card.reference = .init("LL-408", .printed)
        card = card.with(BillsPage.said(c))
        #expect(card.amount.value == "150.00")
        #expect(card.amount.mark == .printed)
        #expect(card.insurer?.isSplitShare == true)
        let encoded = String(decoding: try JSONEncoder().encode(Bill(payee: .init("Plain", .printed))), as: UTF8.self)
        #expect(!encoded.contains("\"insurer\""))

        let app = try phone()
        let f = app.folders.work.startBills()
        f.mails = [makePaper(1, "Invoice LL-408", at: at)]
        f.entries = [makeStep(1, i, mail: 1, at: at)]
        try app.store.context.save()
        let undo = try #require(app.folders.work.tellPaid(card))
        let after = try #require(BillCases.of(FolderState(f.mails, f.entries, zone: zone, today: day), zone: zone, today: day).first)
        #expect(!after.open && after.rest == nil)
        undo()
        let reopened = try #require(BillCases.of(FolderState(f.mails, f.entries, zone: zone, today: day), zone: zone, today: day).first)
        #expect(reopened.open)

        #expect(BillLink.card(card).info.amount == "150.00")
    }

    @Test func splitShareReminderUsesOwnerPayableOnDueDayAndAcrossJoinedReminder() throws {
        let day = Day("2027-01-01")!
        let d1 = Moment(day, 600).date(zone)
        let due = Day("2027-01-12")!
        let split = splitInfo(due: due.iso)
        let m1 = makePaper(1, "Invoice LL-408", at: d1)
        let s1 = makeStep(1, split, mail: 1, at: d1)
        let st = FolderState([m1], [s1], zone: zone, today: day)
        let dueRemind = FolderRemind(st, .init(), seen: d1, now: Moment(due, 540))
        let lines = dueRemind.lines(dueRemind.notice)
        #expect(lines.contains { $0.contains("150.00 EUR") && $0.contains("due today") && $0.contains("Your part of 1,840.00 EUR. Insurer pays the rest.") })
        #expect(!lines.joined(separator: " ").contains("Lantern Law, 1,840.00"))

        let remDue = Day("2027-01-15")!
        var rem = FolderBill.Info(payee: "Lantern Law", amount: "1865.00", currency: "EUR", due: remDue.iso, account: "DE89370400440532013000", section: "one_off", how: BillSections.model, number: "LL-408")
        rem.kind = BillJoin.reminder; rem.join = BillJoin.same; rem.into = 1; rem.rule = 1; rem.looked = true
        rem.lines = [BillJoin.Line(label: "claim", amount: "1840.00 EUR"), BillJoin.Line(label: "fee", amount: "25.00 EUR")]
        let m2 = makeMail(2, "Reminder 1 LL-408", at: Moment(Day("2027-01-05")!, 600).date(zone))
        let s2 = makeStep(2, rem, mail: 2, at: m2.at)
        let st2 = FolderState([m1, m2], [s1, s2], zone: zone, today: day)
        let cardInfo = try #require(st2.stepCards.first.flatMap(FolderBill.of))
        #expect(cardInfo.isSplitShare && cardInfo.ownerPayable == "150.00")
        let topLine = try #require(FolderBill.line(boxes: [], said: "", st2, today: day))
        #expect(topLine.contains("150.00 EUR") && topLine.contains("1,840.00 EUR") && !topLine.contains("1,865.00"))
        let remRemind = FolderRemind(st2, .init(), seen: m2.at, now: Moment(remDue, 540))
        let remLines = remRemind.lines(remRemind.notice)
        #expect(remLines.contains { $0.contains("150.00 EUR") && $0.contains("Your part of 1,840.00 EUR. Insurer pays the rest.") })
        #expect(!remLines.joined(separator: " ").contains("1,865.00"))
    }

    @Test func unstatedAndMismatchGatesPersistAcrossReminderAndEmptyCurrencySplitWorks() throws {
        let day = Day("2027-01-01")!
        let d1 = Moment(Day("2026-12-20")!, 600).date(zone)
        let d2 = Moment(day, 600).date(zone)
        var unstated = FolderBill.Info(payee: "Roadway Cover", amount: "1840.00", currency: "EUR", due: "2027-01-04", account: "DE89370400440532013000", section: "one_off", how: BillSections.model, number: "RC-112")
        unstated.totalAmount = "1840.00"; unstated.insurerInvolved = true; unstated.shareStated = false; unstated.insurerName = "ClearGuard Legal"; unstated.shareQuote = "Coverage noted."; unstated.looked = true; unstated.join = BillJoin.new
        var rem = FolderBill.Info(payee: "Roadway Cover", amount: "1865.00", currency: "EUR", due: "2027-01-12", account: "DE89370400440532013000", section: "one_off", how: BillSections.model, number: "RC-112")
        rem.kind = BillJoin.reminder; rem.join = BillJoin.same; rem.into = 1; rem.rule = 1; rem.looked = true
        let m1 = makeMail(1, "Invoice RC-112", at: d1), m2 = makeMail(2, "Reminder 1 RC-112", at: d2)
        let st = FolderState([m1, m2], [makeStep(1, unstated, mail: 1, at: d1), makeStep(2, rem, mail: 2, at: d2)], zone: zone, today: day)
        #expect(st.openSteps.isEmpty)
        let c = try #require(BillCases.of(st, zone: zone, today: day).first)
        #expect(c.open && c.info.unstatedShare && c.state == "Check who pays")
        #expect(FolderRemind(st, .init(), seen: d1, now: Moment(Day("2027-01-12")!, 600)).all.isEmpty)
        #expect(FolderBill.line(boxes: [], said: "", st, today: day)?.contains("Check who pays") == true)

        var mismatch = splitInfo(payee: "Alpine Legal", whole: "1840.00", share: "150.00", currency: "EUR", due: "2027-01-04", number: "AL-9")
        mismatch.ownerShareCurrency = "CHF"
        var mrem = rem; mrem.payee = "Alpine Legal"; mrem.number = "AL-9"; mrem.currency = ""
        let mst = FolderState([makeMail(1, "Invoice AL-9", at: d1), makeMail(2, "Reminder 1 AL-9", at: d2)], [makeStep(1, mismatch, mail: 1, at: d1), makeStep(2, mrem, mail: 2, at: d2)], zone: zone, today: day)
        #expect(mst.openSteps.isEmpty)
        let mc = try #require(BillCases.of(mst, zone: zone, today: day).first)
        #expect(mc.open && mc.info.shareCurrencyMismatch && mc.state == "Check who pays")

        let app = try phone()
        let f = app.folders.work.startBills()
        var noCoin = FolderBill.Info(payee: "Coinless Law", amount: "1840.00", currency: "", due: "2027-01-12", account: "DE89370400440532013000", section: "one_off", how: BillSections.model, number: "CL-1")
        noCoin.totalAmount = "1840.00"; noCoin.insurerInvolved = true; noCoin.shareStated = false; noCoin.looked = true; noCoin.join = BillJoin.new
        f.mails = [makePaper(1, "Invoice CL-1", at: d2)]
        f.entries = [makeStep(1, noCoin, mail: 1, at: d2)]
        #expect(!app.folders.work.answerShare(f, step: 1, choice: .part("150.00")).isEmpty)
        let saved = try #require(FolderBill.of(f.entries[0]))
        #expect(saved.insurerRest == "1690.00" && saved.isSplitShare && saved.ownerPayable == "150.00")
    }

    @Test func actionsDeskAndBillBellRespectInsurerGatesAndSplitShares() throws {
        let day = Day("2027-01-01")!
        let at = Moment(day, 600).date(zone)
        let app = try phone()
        let f = app.folders.work.startBills()
        var unstated = FolderBill.Info(payee: "Roadway Cover", amount: "1840.00", currency: "EUR", due: "2027-01-12", account: "DE89370400440532013000", section: "one_off", how: BillSections.model, number: "RC-112")
        unstated.totalAmount = "1840.00"; unstated.insurerInvolved = true; unstated.shareStated = false; unstated.looked = true; unstated.join = BillJoin.new
        f.mails = [makePaper(1, "Invoice RC-112", at: at)]
        f.entries = [makeStep(1, unstated, mail: 1, at: at)]

        let chat = Chat(title: "Bills", system: "")
        app.store.context.insert(chat)
        var linkedCard = Bill(kind: .pay)
        linkedCard.payee = .init("Roadway Cover", .printed)
        linkedCard.amount = .init("1840.00", .printed)
        linkedCard.due = .init("2027-01-12", .printed)
        linkedCard.currency = "EUR"
        linkedCard.reference = .init("RC-112", .printed)
        linkedCard.keptIn = f.id
        linkedCard.keptPaper = 1
        linkedCard.reminder = Moment(Day("2027-01-10")!, 540).date(zone)
        let e1 = Entry(order: 0, role: .assistant, kind: .bill, text: "")
        e1.bill = linkedCard; e1.chat = chat
        app.store.context.insert(e1)

        var splitCard = Bill(kind: .pay)
        splitCard.payee = .init("Lantern Law", .printed)
        splitCard.amount = .init("1840.00", .printed)
        splitCard.due = .init("2027-01-12", .printed)
        splitCard.currency = "EUR"
        splitCard.insurer = Bill.Insurer(from: splitInfo())
        splitCard.reminder = Moment(Day("2027-01-10")!, 540).date(zone)
        let e2 = Entry(order: 1, role: .assistant, kind: .bill, text: "")
        e2.bill = splitCard; e2.chat = chat
        app.store.context.insert(e2)

        var unstatedCard = linkedCard
        unstatedCard.keptIn = nil; unstatedCard.keptPaper = nil
        unstatedCard.insurer = Bill.Insurer(from: unstated)
        let e3 = Entry(order: 2, role: .assistant, kind: .bill, text: "")
        e3.bill = unstatedCard; e3.chat = chat
        app.store.context.insert(e3)
        try app.store.context.save()

        let rows = ActionsDesk().board(store: app.store, folders: app.folders, timetable: nil, chats: [], today: day, zone: zone).rows
        #expect(!rows.contains { $0.title.contains("Roadway Cover") && $0.kind == .bill })
        #expect(rows.contains { $0.kind == .folderDecide && $0.title == "Check who pays Roadway Cover" })
        let splitRow = try #require(rows.first { $0.kind == .bill && $0.title.contains("Lantern Law") })
        #expect(splitRow.title == "Pay Lantern Law, 150.00 EUR")
        #expect(splitRow.detail == "Your part of 1,840.00 EUR. Insurer pays the rest.")

        let splitWords = BillBell.words(splitCard, Day("2027-01-12")!)
        #expect(splitWords.contains("150.00 EUR") && splitWords.contains("Your part of 1,840.00 EUR. Insurer pays the rest."))
        #expect(!splitWords.contains("1,840.00 EUR, due"))
        let hiddenWords = BillBell.words(splitCard, Day("2027-01-12")!, hides: true)
        #expect(!hiddenWords.contains("Lantern Law") && !hiddenWords.contains("1,840.00"))
        let unstatedWords = BillBell.words(unstatedCard, Day("2027-01-12")!)
        #expect(unstatedWords.contains("Check who pays") && !unstatedWords.contains("1,840.00"))
        #expect(app.folders.work.quietBills().contains(e1.id))
        #expect(app.folders.work.quietBills().contains(e3.id))
        let aheadIds = Set(BillBook(store: app.store).ahead(Date(timeIntervalSince1970: 0)).map(\.id))
        #expect(aheadIds.contains(BillBell.front + e2.id.uuidString))
        #expect(!aheadIds.contains(BillBell.front + e3.id.uuidString))
    }
}
