import Foundation
import Testing
@testable import Caboose

/// Tests for Slice 5 (#466): plain BillCategories shelves replacing "Power, phone, rent",
/// BillSubs kind_of expansion (`internet`, `cloud`, `domain`), masked payment method + honest proof wording,
/// unchecked past auto-pay never red Late, failed-debit bounce to To pay next, and delicate gate.
@MainActor struct BillCategoriesTests {
    private let today = Day("2026-12-30")!

    private func makeCase(
        _ id: Int,
        payee: String,
        section: String = BillSections.subscriptions,
        kindOf: String? = nil,
        paper: String = BillPaper.receipt,
        due: String = "",
        paid: String = "",
        method: String = "",
        how: String = BillSections.model
    ) -> BillCase {
        var info = FolderBill.Info(
            payee: payee,
            amount: "69.95",
            currency: "EUR",
            due: due,
            section: section,
            how: how,
            paper: paper,
            paid: paid
        )
        info.sub.kind = kindOf
        info.paymentMethod = method
        return BillCases.case(id, info, paid: Day(paid), today: today, open: paper == BillPaper.pay ? true : nil)
    }

    @Test func kindOfMapsToPlainShelvesAndMedicalStaysLocked() {
        #expect(BillCategories.fromKindOf("phone") == .phoneInternet)
        #expect(BillCategories.fromKindOf("internet") == .phoneInternet)
        #expect(BillCategories.fromKindOf("power") == .powerRent)
        #expect(BillCategories.fromKindOf("rent") == .powerRent)
        #expect(BillCategories.fromKindOf("software") == .softwareCloud)
        #expect(BillCategories.fromKindOf("cloud") == .softwareCloud)
        #expect(BillCategories.fromKindOf("domain") == .softwareCloud)
        #expect(BillCategories.fromKindOf("video") == .media)
        #expect(BillCategories.fromKindOf("car insurance") == .insurance)
        #expect(BillCategories.fromKindOf("gym") == .gymClubs)
        #expect(BillCategories.fromKindOf("other") == nil)

        let cases = [
            makeCase(1, payee: "Nordtel GmbH", kindOf: "internet", paid: "2026-12-27"),
            makeCase(2, payee: "Stadtwerk Auenfeld", kindOf: "power", paper: BillPaper.pay, due: "2027-01-02"),
            makeCase(3, payee: "Nameyard", kindOf: "domain", paid: "2026-12-12"),
            makeCase(4, payee: "Praxis Dr. Muster", section: BillSections.medical, paid: "2026-12-09"),
            makeCase(5, payee: "Finanzamt Auenfeld", section: "taxes", paid: "2026-12-05"),
            makeCase(6, payee: "Korsak Systems", kindOf: "other", paid: "2026-12-04"),
        ]
        let shelves = BillCategories.shelves(cases)
        #expect(shelves.map(\.key) == [.phoneInternet, .powerRent, .softwareCloud, .medical, .uncategorised, .taxesFines])
        #expect(shelves.first { $0.key == .medical }?.subtitle == "Papers locked")
        #expect(shelves.first { $0.key == .medical }?.locked == true)
        #expect(shelves.first { $0.key == .taxesFines }?.folded == true)
        // Medical stays locked even if an override exists.
        let overrides = ["praxisdrmuster": BillCategories.CategoryEntry(category: "software_cloud", source: BillCategories.sourceWeb, confidence: 0.99)]
        #expect(BillCategories.resolve(cases[3], overrides: overrides).shelf == .medical)
        // Owner override resolves uncategorised Korsak Systems.
        let ownerOverrides = ["korsaksystems": BillCategories.CategoryEntry(category: "software_cloud", source: BillCategories.sourceYou, confidence: 1.0)]
        #expect(BillCategories.resolve(cases[5], overrides: ownerOverrides).shelf == .softwareCloud)
        #expect(BillCategories.resolve(cases[5], overrides: ownerOverrides).source == "You set it")
        // Web cache enforces MerchantCategory.webThreshold (0.7) while local cache keeps 0.6.
        let webBelow = ["korsaksystems": BillCategories.CategoryEntry(category: "software_cloud", source: BillCategories.sourceWeb, confidence: 0.65)]
        #expect(BillCategories.resolve(cases[5], overrides: webBelow).shelf == .uncategorised)
        let webAbove = ["korsaksystems": BillCategories.CategoryEntry(category: "software_cloud", source: BillCategories.sourceWeb, confidence: 0.72)]
        #expect(BillCategories.resolve(cases[5], overrides: webAbove).shelf == .softwareCloud)
        #expect(BillCategories.resolve(cases[5], overrides: webAbove).source == BillCategories.sourceWeb)
        let negWeb = ["korsaksystems": BillCategories.CategoryEntry(category: "uncategorised", source: BillCategories.sourceWeb, confidence: 0)]
        #expect(BillCategories.resolve(cases[5], overrides: negWeb).shelf == .uncategorised)
        let localOk = ["korsaksystems": BillCategories.CategoryEntry(category: "software_cloud", source: BillCategories.sourceEarlier, confidence: 0.65)]
        #expect(BillCategories.resolve(cases[5], overrides: localOk).shelf == .softwareCloud)
        #expect(BillCategories.resolve(cases[5], overrides: localOk).source == BillCategories.sourceEarlier)
        let ownerUncat = ["nameyard": BillCategories.CategoryEntry(category: "uncategorised", source: BillCategories.sourceYou, confidence: 1.0)]
        #expect(BillCategories.resolve(cases[2], overrides: ownerUncat).shelf == .uncategorised)
        #expect(BillCategories.resolve(cases[2], overrides: ownerUncat).source == BillCategories.sourceYou)
    }

    @Test func autoPayNeverTurnsRedLateAndFailedDebitBouncesToNext() {
        let upcoming = makeCase(1, payee: "Hofmann Hausverw.", kindOf: "rent", paper: BillPaper.pay, due: "2027-01-02", method: "SEPA debit")
        let upProof = BillCategories.proofLine(for: upcoming, autoPay: true, failedDebit: false, today: today)
        #expect(upProof.text == "Auto-pay on 2 Jan 2027 · SEPA debit")
        #expect(upProof.lamp == .off)
        #expect(upProof.bounceToNext == false)

        let pastUnchecked = makeCase(2, payee: "Nordtel GmbH", kindOf: "internet", paper: BillPaper.pay, due: "2026-12-27", method: "SEPA debit")
        let pastProof = BillCategories.proofLine(for: pastUnchecked, autoPay: true, failedDebit: false, today: today)
        #expect(pastProof.text == "Collected 27 Dec, not checked · SEPA debit")
        #expect(pastProof.lamp == .off)
        #expect(pastProof.bounceToNext == false)

        #expect(BillCategories.isFailedDebit("Ihre Rücklastschrift vom 28.12. konnte nicht eingelöst werden.") == true)
        #expect(BillCategories.isFailedDebit("Your auto-pay payment failed and needs attention.") == true)
        let failedProof = BillCategories.proofLine(for: pastUnchecked, autoPay: true, failedDebit: true, today: today)
        #expect(failedProof.text == "Auto-pay failed · SEPA debit")
        #expect(failedProof.lamp == .red)
        #expect(failedProof.bounceToNext == true)

        let paidCard = makeCase(3, payee: "Looma AI", kindOf: "software", paper: BillPaper.receipt, paid: "2026-12-28", method: "Card ··4417")
        let cardProof = BillCategories.proofLine(for: paidCard, autoPay: false, failedDebit: false, today: today)
        #expect(cardProof.text == "Paid 28 Dec, by mail · Card ··4417")
        #expect(cardProof.lamp == .green)
    }

    @Test func delicateGateAndHarmlessExpansion() throws {
        #expect(BillSubs.harmless.contains("internet"))
        #expect(BillSubs.harmless.contains("cloud"))
        #expect(BillSubs.harmless.contains("domain"))
        let med = makeCase(1, payee: "Praxis Dr. Muster", section: BillSections.medical)
        let church = makeCase(2, payee: "Kirche Auenfeld", section: BillSections.oneOff)
        let normal = makeCase(3, payee: "Korsak Systems", section: BillSections.oneOff)
        #expect(BillCategories.isDelicate(med) == true)
        #expect(BillCategories.isDelicate(church) == true)
        #expect(BillCategories.isDelicate(normal) == false)

        // Model-detected delicate tag blocks even without a delicate word in merchant name.
        let delEntries = [
            FolderEntry(id: 1, kind: .subscription, label: "delicate", value: "health", quote: "Luna Cycle Pro", mail: 7, at: .distantPast),
            FolderEntry(id: 2, kind: .subscription, label: "kind_of", value: "other", quote: "Luna Cycle Pro", mail: 7, at: .distantPast),
        ]
        let parsedDel = BillSubs.read(delEntries, paper: 7)
        #expect(parsedDel.kind == BillSubs.other)
        #expect(parsedDel.delicate == "health")
        #expect(parsedDel.merged(BillSubs.Data()).delicate == "health")
        var cycleInfo = FolderBill.Info(payee: "Luna App", amount: "9.99", currency: "EUR", section: BillSections.oneOff, paper: BillPaper.receipt, paid: "2026-12-10")
        cycleInfo.sub = parsedDel
        let cycleCase = BillCases.case(4, cycleInfo, paid: Day("2026-12-10"), today: today)
        #expect(BillCategories.isDelicate(cycleCase) == true)

        // Backwards compatibility: older stored BillSubs.Data JSON without delicate decodes cleanly.
        let legacy = try JSONDecoder().decode(BillSubs.Data.self, from: Data(#"{"provider":"Nameyard","billing":"year","kind":"domain"}"#.utf8))
        #expect(legacy.delicate == nil)
        #expect(legacy.kind == "domain")

        var told = FolderTold()
        told.merchantCategories["korsaksystems"] = BillCategories.CategoryEntry(category: "software_cloud", source: BillCategories.sourceYou, confidence: 1.0)
        #expect(FolderTold(told.text) == told)
    }

    @Test func lineEvidenceFormatsShortBillLinesAndSkipsMedicalAndOverrides() {
        var nordtelInfo = FolderBill.Info(
            payee: "Nordtel GmbH", amount: "69.95", currency: "EUR", section: BillSections.subscriptions,
            how: BillSections.model, lines: [
                BillJoin.Line(label: "Mobilfunk", amount: "39.95 EUR"),
                BillJoin.Line(label: "DSL", amount: "30.00 EUR"),
                BillJoin.Line(label: "mobilfunk", amount: "0.00 EUR"),
            ],
            paper: BillPaper.debit, paid: "2026-12-27"
        )
        nordtelInfo.sub.kind = "internet"
        let nordtel = BillCases.case(1, nordtelInfo, paid: Day("2026-12-27"), today: today)
        #expect(BillCategories.lineEvidence(for: nordtel) == "Mobilfunk, DSL")
        #expect(BillCategories.sourceLabel(for: nordtel, source: BillCategories.sourceBill) == "From bill lines (\"Mobilfunk, DSL\")")
        #expect(BillCategories.sourceLabel(for: nordtel, source: BillCategories.sourceYou) == BillCategories.sourceYou)
        #expect(BillCategories.sourceLabel(for: nordtel, source: BillCategories.sourceWeb) == BillCategories.sourceWeb)

        var whatOnly = makeCase(2, payee: "Riverside Energy", kindOf: "power", paid: "2026-12-10").info
        whatOnly.sub.what = "Electricity, November"
        let riverside = BillCases.case(2, whatOnly, paid: Day("2026-12-10"), today: today)
        #expect(BillCategories.lineEvidence(for: riverside) == "Electricity, November")

        let plain = makeCase(3, payee: "Nameyard", kindOf: "domain", paid: "2026-12-12")
        #expect(BillCategories.lineEvidence(for: plain) == nil)
        #expect(BillCategories.sourceLabel(for: plain, source: BillCategories.sourceBill) == BillCategories.sourceBill)

        var medInfo = nordtelInfo
        medInfo.section = BillSections.medical
        let med = BillCases.case(4, medInfo, paid: Day("2026-12-27"), today: today)
        #expect(BillCategories.lineEvidence(for: med) == nil)
        #expect(BillCategories.lineEvidence(for: nordtel, hidden: true) == nil)
        #expect(BillCategories.sourceLabel(for: nordtel, source: BillCategories.sourceBill, hidden: true) == BillCategories.sourceBill)

        var delicateInfo = nordtelInfo
        delicateInfo.payee = "Kirche Auenfeld"
        delicateInfo.section = BillSections.oneOff
        let delicate = BillCases.case(6, delicateInfo, paid: Day("2026-12-27"), today: today)
        #expect(BillCategories.lineEvidence(for: delicate) == nil)
        #expect(BillCategories.sourceLabel(for: delicate, source: BillCategories.sourceBill) == BillCategories.sourceBill)

        var longInfo = nordtelInfo
        longInfo.lines = [BillJoin.Line(label: "Very long telecom service line description for monthly billing", amount: "69.95 EUR")]
        let longCase = BillCases.case(5, longInfo, paid: Day("2026-12-27"), today: today)
        let ev = BillCategories.lineEvidence(for: longCase) ?? ""
        #expect(ev.hasSuffix("…") && ev.count <= 36)
    }
}
