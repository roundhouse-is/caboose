import Foundation
import Testing
@testable import Caboose

/// Tests for Slice 1 (#462): legal-suffix merchant keys (grouping only), INR parsing/spoken wording,
/// removal of silent EUR defaults in ShopSpend/FoodRides, and duplicate hygiene across settled receipts.
@MainActor struct BillMerchantKeyTests {
    @Test func merchantKeyStripsLegalSuffixesWhilePayeeKeyStaysStrict() {
        #expect(BillSections.merchantKey("Vanta Telecom Limited") == "vantatelecom")
        #expect(BillSections.merchantKey("Vanta Telecom Ltd.") == "vantatelecom")
        #expect(BillSections.merchantKey("Nordtel GmbH") == "nordtel")
        #expect(BillSections.merchantKey("Looma AI Ireland Limited") == "loomaai")
        #expect(BillSections.merchantKey("Looma AI Ltd") == "loomaai")
        #expect(BillSections.merchantKey("Stadtwerk Auenfeld AG") == "stadtwerkauenfeld")
        #expect(BillSections.merchantKey("Nameyard B.V.") == "nameyard")
        #expect(BillSections.merchantKey("Toolforge Inc.") == "toolforge")
        #expect(BillSections.merchantKey("Keller Keys") == "kellerkeys")
        #expect(BillSections.merchantKey("GmbH") == "gmbh")
        // Strict payeeKey stays untouched for bank-transfer and statement checks.
        #expect(BillSections.payeeKey("Vanta Telecom Limited") != BillSections.payeeKey("Vanta Telecom Ltd."))
        #expect(BillSections.payeeKey("Nordtel GmbH") == "nordtelgmbh")

        // Display names strip trailing legal suffixes while preserving casing and internal punctuation.
        #expect(BillSections.shortDisplayName("Looma AI Limited") == "Looma AI")
        #expect(BillSections.shortDisplayName("Looma AI Ltd.") == "Looma AI")
        #expect(BillSections.shortDisplayName("Looma AI Ireland Limited") == "Looma AI")
        #expect(BillSections.shortDisplayName("Nordtel GmbH") == "Nordtel")
        #expect(BillSections.shortDisplayName("Nameyard B.V.") == "Nameyard")
        #expect(BillSections.shortDisplayName("Vanta Telecom Ltd.") == "Vanta Telecom")
        #expect(BillSections.shortDisplayName("Beispiel GmbH & Co. KG") == "Beispiel")
        #expect(BillSections.shortDisplayName("Toolforge, Inc.") == "Toolforge")
        #expect(BillSections.shortDisplayName("Dr. Müller GmbH") == "Dr. Müller")
        #expect(BillSections.shortDisplayName("Keller Keys") == "Keller Keys")
        #expect(BillSections.shortDisplayName("GmbH") == "GmbH")
    }

    @Test func amountEndAcceptsInrRupeeAndPrefixSymbols() {
        let paper = """
        Kite Mobile
        Plan charge ₹ 1,768.82
        Roaming fee INR 240.00
        Total due 2,008.82 INR
        Euro line € 69.90
        """
        let facts = BillSections.facts("Kite Mobile", paper)
        #expect(facts.lines.contains("Plan charge ₹ 1,768.82"))
        #expect(facts.lines.contains("Roaming fee INR 240.00"))
        #expect(facts.lines.contains("Total due 2,008.82 INR"))
        #expect(facts.lines.contains("Euro line € 69.90"))
    }

    @Test func inrSpokenWordingAndMissingCurrencyInFoodRides() {
        let kite = FolderBill.Info(payee: "Kite Mobile", amount: "1768.82", currency: "INR", paper: BillPaper.receipt, paid: "2026-12-27")
        #expect(BillCases.spokenAmount(kite) == "1768 rupees 82")
        let one = FolderBill.Info(payee: "Kite Mobile", amount: "1.00", currency: "INR", paper: BillPaper.receipt, paid: "2026-12-27")
        #expect(BillCases.spokenAmount(one) == "1 rupee")

        #expect(SpendSummary.currency("₹ 1,768.82") == "INR")
        #expect(SpendSummary.currency("INR 2,036.69") == "INR")
        #expect(SpendSummary.currency("Rs. 450.00") == "INR")
        #expect(SpendSummary.currency("29.50") == "")
        #expect(FoodRides.money(176882, "INR").replacingOccurrences(of: ShopMoney.nbsp, with: " ") == "1768.82 INR")
        #expect(FoodRides.money(2950, "") == "29.50, currency not read")
        #expect(FoodRides.total([
            FoodRides.Item(kind: Spend.food, day: Day("2026-12-28")!, cents: 176882, currency: "INR"),
            FoodRides.Item(kind: Spend.food, day: Day("2026-12-28")!, cents: 1913, currency: "EUR"),
        ]).replacingOccurrences(of: ShopMoney.nbsp, with: " ") == "19.13 €, 1768.82 INR")

        let months = FoodRides.months([
            FoodRides.Item(kind: Spend.ride, day: Day("2026-12-30")!, cents: 2950, currency: ""),
            FoodRides.Item(kind: Spend.food, day: Day("2026-12-28")!, cents: 1840, currency: "EUR"),
        ], today: Day("2026-12-30")!)
        #expect(months.first?.total.replacingOccurrences(of: ShopMoney.nbsp, with: " ") == "18.40 €, 29.50, currency not read")
    }

    @Test func settledPaperExactHashMatchMergesSilentlyAndAmbiguousPairCompares() throws {
        let zone = TimeZone(identifier: "Europe/Berlin")!, today = try #require(Day("2026-12-30"))
        let at1 = Moment("2026-12-28T10:00")!.date(zone), at2 = Moment("2026-12-28T10:05")!.date(zone)
        func paper(_ id: Int, _ isPdf: Bool, _ at: Date) -> FolderMail {
            var m = FolderMail(); m.id = id; m.at = at; m.place = .inside; m.read = true
            m.paper = isPdf ? .mail : nil
            if isPdf { m.file = PaperFile(name: "looma-\(id).pdf", kind: PaperFile.pdf, size: 120) }
            return m
        }
        func step(_ id: Int, _ mail: Int, _ at: Date, _ info: FolderBill.Info) -> FolderEntry {
            var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(info), quote: "Paid", mail: mail, at: at)
            e.id = id; e.yours = true; e.plan = FolderBill.write(info); return e
        }

        // Exact PDF hash match merges silently into 1 case with 2 papers.
        var h1 = FolderBill.Info(payee: "Looma AI Ltd", amount: "170.00", currency: "EUR", paper: BillPaper.receipt, paid: "2026-12-28")
        h1.pdfHash = "abc123deadbeef"
        var h2 = FolderBill.Info(payee: "Looma AI Limited", amount: "170.00", currency: "EUR", paper: BillPaper.receipt, paid: "2026-12-28")
        h2.pdfHash = "abc123deadbeef"; h2.paymentMethod = "Card ··4417"
        let merged = BillCases.of(FolderState([paper(1, true, at1), paper(2, true, at2)], [step(1, 1, at1, h1), step(2, 2, at2, h2)], zone: zone), zone: zone, today: today)
        #expect(merged.count == 1)
        #expect(merged[0].papers.count == 2)
        #expect(merged[0].compare == nil)
        #expect(merged[0].info.paymentMethod == "Card ··4417")

        // Exact invoice number match across settled receipts also merges silently.
        let n1 = FolderBill.Info(payee: "Vanta Telecom Ltd.", amount: "2036.69", currency: "INR", number: "VT-901", paper: BillPaper.receipt, paid: "2026-12-18")
        let n2 = FolderBill.Info(payee: "Vanta Telecom Limited", amount: "2036.69", currency: "INR", number: "VT-901", paper: BillPaper.paid, paid: "2026-12-18")
        let mergedById = BillCases.of(FolderState([paper(1, false, at1), paper(2, true, at2)], [step(1, 1, at1, n1), step(2, 2, at2, n2)], zone: zone), zone: zone, today: today)
        #expect(mergedById.count == 1)
        #expect(mergedById[0].compare == nil)

        // Ambiguous same-day same-sum pair without shared hash/ID goes to Have a look compare and counts once in December.
        var a1 = FolderBill.Info(payee: "Looma AI Ltd", amount: "170.00", currency: "EUR", paper: BillPaper.receipt, paid: "2026-12-28")
        a1.paymentMethod = "Card ··4417"
        let a2 = FolderBill.Info(payee: "Looma AI Limited", amount: "170.00", currency: "EUR", number: "LA-55091", paper: BillPaper.receipt, paid: "2026-12-28")
        let ambig = BillCases.of(FolderState([paper(1, false, at1), paper(2, true, at2)], [step(1, 1, at1, a1), step(2, 2, at2, a2)], zone: zone), zone: zone, today: today)
        #expect(ambig.count == 2)
        let flagged = try #require(ambig.first { $0.compare != nil })
        #expect(flagged.compare?.rule == BillJoin.paidTwice)
        #expect(flagged.compare?.why.contains("legal suffixes") == true)
        let month = BillTotals.month(ambig, today: today)
        #expect(month.settled == [BillTotals.Money(currency: "EUR", cents: 17000)])
        #expect(month.waiting.count == 1)
    }

    @Test func recurringContractNumberC7AndDirectDebitsStaySeparate() throws {
        let zone = TimeZone(identifier: "Europe/Berlin")!, today = try #require(Day("2026-12-30"))
        let at1 = Moment("2026-10-02T10:00")!.date(zone), at2 = Moment("2026-11-02T10:00")!.date(zone)
        func paper(_ id: Int, _ at: Date) -> FolderMail {
            var m = FolderMail(); m.id = id; m.at = at; m.place = .inside; m.read = true
            m.paper = .mail
            return m
        }
        func step(_ id: Int, _ mail: Int, _ at: Date, _ info: FolderBill.Info) -> FolderEntry {
            var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(info), quote: "Paid", mail: mail, at: at)
            e.id = id; e.yours = true; e.plan = FolderBill.write(info); return e
        }

        // Two monthly receipts sharing contract number C-7 with different paid dates MUST stay separate.
        let r1 = FolderBill.Info(payee: "Muster Netz", amount: "30.00", currency: "EUR", number: "C-7", paper: BillPaper.receipt, paid: "2026-10-02")
        let r2 = FolderBill.Info(payee: "Muster Netz", amount: "30.00", currency: "EUR", number: "C-7", paper: BillPaper.receipt, paid: "2026-11-02")
        #expect(!BillJoin.exactPaperDuplicate(r1, r2))
        let monthly = BillCases.of(FolderState([paper(1, at1), paper(2, at2)], [step(1, 1, at1, r1), step(2, 2, at2, r2)], zone: zone), zone: zone, today: today)
        #expect(monthly.count == 2)

        // Two receipts sharing C-7 with empty paid dates MUST NOT collapse either.
        let u1 = FolderBill.Info(payee: "Muster Netz", amount: "30.00", currency: "EUR", number: "C-7", paper: BillPaper.receipt, paid: "")
        let u2 = FolderBill.Info(payee: "Muster Netz", amount: "30.00", currency: "EUR", number: "C-7", paper: BillPaper.receipt, paid: "")
        #expect(!BillJoin.exactPaperDuplicate(u1, u2))

        // Direct debits sharing C-7 are excluded from number/txId dedupe and paidTwice even on the same paid date.
        let d1 = FolderBill.Info(payee: "Muster Netz", amount: "30.00", currency: "EUR", number: "C-7", paper: BillPaper.debit, paid: "2026-11-02")
        let d2 = FolderBill.Info(payee: "Muster Netz", amount: "30.00", currency: "EUR", number: "C-7", paper: BillPaper.debit, paid: "2026-11-02")
        #expect(!BillJoin.exactPaperDuplicate(d1, d2))
        let dn1 = FolderBill.Info(payee: "Muster Netz", amount: "30.00", currency: "EUR", paper: BillPaper.debit, paid: "2026-11-02")
        let dn2 = FolderBill.Info(payee: "Muster Netz", amount: "30.00", currency: "EUR", paper: BillPaper.debit, paid: "2026-11-02")
        #expect(!BillJoin.twice(dn1, dn2))
        let debits = BillCases.of(FolderState([paper(1, at2), paper(2, at2)], [step(1, 1, at2, dn1), step(2, 2, at2, dn2)], zone: zone), zone: zone, today: today)
        #expect(debits.count == 2)
        #expect(debits.allSatisfy { $0.compare == nil })

        // Distinct non-empty txIds stay separate without compare (case-insensitive).
        var t1 = FolderBill.Info(payee: "Looma AI Limited", amount: "170.00", currency: "EUR", paper: BillPaper.receipt, paid: "2026-12-28")
        t1.txId = "TXN-1"
        var t2 = FolderBill.Info(payee: "Looma AI Ltd.", amount: "170.00", currency: "EUR", paper: BillPaper.receipt, paid: "2026-12-28")
        t2.txId = "txn-2"
        #expect(!BillJoin.twice(t1, t2))
        let diffTxn = BillCases.of(FolderState([paper(1, at2), paper(2, at2)], [step(1, 1, at2, t1), step(2, 2, at2, t2)], zone: zone), zone: zone, today: today)
        #expect(diffTxn.count == 2)
        #expect(diffTxn.allSatisfy { $0.compare == nil })

        // Exact paper duplicates (same txId ignoring case, or same PDF hash) are excluded from BillJoin.twice.
        var tSame = t2; tSame.txId = "txn-1"
        #expect(BillJoin.exactPaperDuplicate(t1, tSame))
        #expect(!BillJoin.twice(t1, tSame))

        // Identical PDF hash still merges even on direct debits.
        var dh1 = d1; dh1.pdfHash = "samehash001"
        var dh2 = d2; dh2.pdfHash = "samehash001"
        #expect(BillJoin.exactPaperDuplicate(dh1, dh2))
        #expect(!BillJoin.twice(dh1, dh2))
    }

    @Test func paymentMethodMasksCardDigits() {
        #expect(BillMail.maskPaymentMethod("Paid via Google Pay") == "Google Pay")
        #expect(BillMail.maskPaymentMethod("Google Pay") == "Google Pay")
        #expect(BillMail.maskPaymentMethod("SEPA Lastschrift") == "SEPA debit")
        #expect(BillMail.maskPaymentMethod("Visa ending in 4417") == "Card ··4417")
        #expect(BillMail.maskPaymentMethod("Card 4111 2222 3333 4417") == "Card ··4417")
        #expect(BillMail.maskPaymentMethod("Visa 4111 2222 3333 4417") == "Card ··4417")
        #expect(BillMail.maskPaymentMethod("Visa 4111-2222-3333-4417") == "Card ··4417")
        #expect(BillMail.readPaymentMethod("Paid with Card 4111 2222 3333 4417 on 28 Dec") == "Card ··4417")
        #expect(BillMail.readPaymentMethod("Zahlung mit Google Pay 1,50 EUR") == "Google Pay")
        #expect(!BillMail.readPaymentMethod("Card 4111 2222 3333 4417").contains("4111"))
    }
}
