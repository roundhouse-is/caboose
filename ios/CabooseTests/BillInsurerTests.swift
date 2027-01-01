import Foundation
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
}
