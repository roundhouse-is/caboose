import Foundation
import Testing
@testable import Caboose

/// Tests for Slice 2 (#463, Decision 3): pure BillSeries grouping, small drift, variable recurring amounts,
/// large-jump flagging (>50% above median), currency isolation, distinct intra-month invoices, false-positive
/// guards, and persisted Split / Not recurring / Auto-pay overrides.
@MainActor struct BillSeriesTests {
    private let today = Day("2026-12-30")!

    private func makeCase(
        _ id: Int,
        payee: String,
        amount: String,
        currency: String,
        paid: String = "",
        due: String = "",
        paper: String = BillPaper.receipt,
        number: String = "",
        reference: String = "",
        billing: String = ""
    ) -> BillCase {
        var info = FolderBill.Info(
            payee: payee,
            amount: amount,
            currency: currency,
            due: due,
            reference: reference,
            number: number,
            paper: paper,
            paid: paid
        )
        info.sub.billing = billing
        return BillCases.case(id, info, paid: Day(paid), today: today)
    }

    @Test func nordtelGroupsMonthlyAbsorbsDriftAndKeepsTwoDecemberInvoicesSeparate() {
        let cases = [
            makeCase(1, payee: "Nordtel GmbH", amount: "69.95", currency: "EUR", paid: "2026-12-27", paper: BillPaper.debit, number: "NT-904", reference: "K-481"),
            makeCase(2, payee: "Nordtel GmbH", amount: "69.90", currency: "EUR", paid: "2026-12-25", number: "NT-872", reference: "K-119"),
            makeCase(3, payee: "Nordtel GmbH", amount: "69.90", currency: "EUR", paid: "2026-11-27", number: "NT-741", reference: "K-481"),
            makeCase(4, payee: "Nordtel GmbH", amount: "69.90", currency: "EUR", paid: "2026-11-25", number: "NT-718", reference: "K-119"),
        ]
        let res = BillSeries.group(cases, today: today)
        #expect(res.series.count == 1)
        let s = res.series[0]
        #expect(s.cadence == .monthly)
        #expect(s.steadyDrift == true)
        #expect(s.largeJumpPercent == nil)
        #expect(s.monthCount == 2)
        #expect(s.earlierCases.count == 2)
        #expect(s.historyLine == "2 in Dec")
        #expect(s.monthTotalText == "139.85 EUR")
        #expect(s.deltas[1] == "+0.05 EUR")
        #expect(s.planTags[1] == "Plan ··481")
        #expect(s.planTags[2] == "Plan ··119")
        #expect(s.rangeLine(today: today).contains("Usually 69.90 to 69.95 EUR"))
        #expect(s.rangeLine(today: today).contains("Next ~27 Jan 2027 (est.)"))
    }

    @Test func variableUtilityStaysOneSeriesAndFlagsOnlyLargeJump() {
        let normal = [
            makeCase(1, payee: "Stadtwerk Auenfeld", amount: "86.00", currency: "EUR", paid: "2026-12-02"),
            makeCase(2, payee: "Stadtwerk Auenfeld", amount: "69.00", currency: "EUR", paid: "2026-11-02"),
            makeCase(3, payee: "Stadtwerk Auenfeld", amount: "74.50", currency: "EUR", paid: "2026-10-02"),
        ]
        let resNormal = BillSeries.group(normal, today: today)
        #expect(resNormal.series.count == 1)
        #expect(resNormal.series[0].cases.count == 3)
        #expect(resNormal.series[0].steadyDrift == false)
        #expect(resNormal.series[0].largeJumpPercent == nil)
        #expect(resNormal.series[0].rangeLine(today: today).contains("Usually 69.00 to 86.00 EUR"))

        // Jump >50% above median (120 vs median 71.75) stays in same series and flags jumpLine.
        let jumped = [
            makeCase(10, payee: "Stadtwerk Auenfeld", amount: "120.00", currency: "EUR", paid: "2027-01-02"),
        ] + normal
        let resJump = BillSeries.group(jumped, today: Day("2027-01-03")!)
        #expect(resJump.series.count == 1)
        #expect(resJump.series[0].cases.count == 4)
        #expect(resJump.series[0].largeJumpPercent != nil)
        #expect(resJump.series[0].jumpLine?.hasPrefix("Higher than usual (+") == true)
    }

    @Test func currencyIsolationLegalSuffixMergingAndYearlyNameyard() {
        let cases = [
            makeCase(1, payee: "Vanta Telecom Limited", amount: "2036.69", currency: "INR", paid: "2026-12-18"),
            makeCase(2, payee: "Vanta Telecom Ltd.", amount: "2036.69", currency: "INR", paid: "2026-11-18"),
            makeCase(3, payee: "Vanta Telecom Ltd.", amount: "24.00", currency: "EUR", paid: "2026-12-18"),
            makeCase(4, payee: "Vanta Telecom Ltd.", amount: "24.00", currency: "EUR", paid: "2026-11-18"),
            makeCase(5, payee: "Nameyard", amount: "14.90", currency: "EUR", paid: "2026-12-12"),
            makeCase(6, payee: "Nameyard", amount: "14.90", currency: "EUR", paid: "2025-12-12"),
        ]
        let res = BillSeries.group(cases, today: today)
        #expect(res.series.count == 3)
        #expect(res.series.contains { $0.merchantKey == "vantatelecom" && $0.currency == "INR" && $0.cadence == .monthly })
        #expect(res.series.contains { $0.merchantKey == "vantatelecom" && $0.currency == "EUR" && $0.cadence == .monthly })
        #expect(res.series.contains { $0.merchantKey == "nameyard" && $0.currency == "EUR" && $0.cadence == .yearly })
    }

    @Test func falsePositiveGuardsAndOverrides() {
        let cases = [
            // Single one-off bill never becomes recurring.
            makeCase(1, payee: "Keller Keys", amount: "24.00", currency: "EUR", paid: "2026-12-22"),
            // Two bills in the same month without an earlier month or billing frequency stay singles.
            makeCase(2, payee: "Bistro Linden", amount: "42.00", currency: "EUR", paid: "2026-12-26"),
            makeCase(3, payee: "Bistro Linden", amount: "18.00", currency: "EUR", paid: "2026-12-10"),
            // Kite Mobile INR monthly series.
            makeCase(4, payee: "Kite Mobile", amount: "1768.82", currency: "INR", paid: "2026-12-27"),
            makeCase(5, payee: "Kite Mobile", amount: "1768.82", currency: "INR", paid: "2026-11-27"),
        ]
        let base = BillSeries.group(cases, today: today)
        #expect(base.series.count == 1)
        #expect(base.series[0].merchantKey == "kitemobile")
        #expect(base.singles.count == 3)

        // Split one bill from Kite Mobile -> only 1 bill left so no longer recurring.
        let split = BillSeries.group(cases, today: today, splitSteps: [4])
        #expect(split.series.isEmpty)

        // Not recurring removes series even with both bills present.
        let dismissed = BillSeries.group(cases, today: today, notRecurring: [base.series[0].key])
        #expect(dismissed.series.isEmpty)

        // FolderTold round-trips new fields cleanly.
        var told = FolderTold()
        told.notRecurringSeries = [base.series[0].key]
        told.splitSeriesBills = [4]
        told.autoPaySeries = ["kitemobile|INR": true]
        #expect(FolderTold(told.text) == told)
        let auto = BillSeries.group(cases, today: today, autoPayOverrides: told.autoPaySeries)
        #expect(auto.series[0].autoPay == true)
        #expect(auto.series[0].autoPaySource == "You set it")
    }

    @Test func monthLinesKeepCurrenciesSeparateAndHaveALookGroupsDuplicates() {
        let eur = BillTotals.Money(currency: "EUR", cents: 8400)
        let eurPaid = BillTotals.Money(currency: "EUR", cents: 31285)
        let inrPaid = BillTotals.Money(currency: "INR", cents: 380551)
        let wait = makeCase(9, payee: "Looma AI", amount: "170.00", currency: "EUR", paid: "2026-12-28")
        let month = BillTotals.Month(name: "December", open: [], paid: [], check: [], waiting: [wait], due: [eur], settled: [eurPaid, inrPaid], unknown: [], coinless: [])
        let lines = BillSeries.monthLines(month)
        #expect(lines == ["84.00 EUR to pay", "312.85 EUR paid · 1 waiting", "3,805.51 INR paid", "0.00 INR to pay"])

        let legalA = FolderBill.Info(payee: "Looma AI Ltd", amount: "170.00", currency: "EUR", paper: BillPaper.receipt, paid: "2026-12-28")
        let legalB = FolderBill.Info(payee: "Looma AI Limited", amount: "170.00", currency: "EUR", paper: BillPaper.receipt, paid: "2026-12-28")
        var dup = BillCases.case(10, legalB, paid: Day("2026-12-28"), today: today)
        dup.compare = Compare(
            rule: BillJoin.paidTwice,
            why: "Names match",
            here: CasePaper(step: 10, mail: 2, label: "Receipt", day: Day("2026-12-28"), info: legalB),
            there: CasePaper(step: 9, mail: 1, label: "Receipt", day: Day("2026-12-28"), info: legalA),
            other: 9
        )
        let rows = BillSeries.groupHaveALook([dup], today: today)
        #expect(rows.map(\.title) == ["Looma AI: 2 receipts?"])
        #expect(dup.compare?.here.info.payee == "Looma AI Limited")

        var namedInfo = legalB
        namedInfo.named = "My AI Ltd"
        var namedDup = BillCases.case(11, namedInfo, paid: Day("2026-12-28"), today: today)
        namedDup.compare = dup.compare
        #expect(BillSeries.groupHaveALook([namedDup], today: today).map(\.title) == ["My AI Ltd: 2 receipts?"])

        var otherCmp = dup
        otherCmp.compare = Compare(
            rule: BillJoin.copy,
            why: "Names match",
            here: dup.compare!.here,
            there: dup.compare!.there,
            other: 9
        )
        #expect(BillSeries.groupHaveALook([otherCmp], today: today).map(\.title) == ["Looma AI"])
    }
}
