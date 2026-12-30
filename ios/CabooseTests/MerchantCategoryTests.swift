import Foundation
import Testing
@testable import Caboose

/// Tests for Slice 6 (#467, Owner Decision 4): PII-free query builder, local-first ladder,
/// delicate/medical hard block even in automatic mode, cache hit per normalized merchantKey,
/// >= 0.7 web threshold, offline fallback, auto-ON vs tap-only opt-out, and Settings default.
@MainActor struct MerchantCategoryTests {
    private let today = Day("2026-12-30")!

    private func makeCase(_ id: Int, payee: String, section: String = BillSections.subscriptions, kindOf: String? = nil) -> BillCase {
        var info = FolderBill.Info(payee: payee, amount: "29.00", currency: "EUR", due: "2026-12-04", section: section, how: BillSections.unsure)
        info.sub.kind = kindOf
        return BillCases.case(id, info, paid: Day("2026-12-04"), today: today)
    }

    @Test func queryStripsAllPiiAmountsIbansEmailsAndInvoiceNumbers() {
        let dirty = "Korsak Systems Inv #KS-99210 DE89 3704 0044 0532 0130 00 29.00 EUR billing@korsak.example\nBirkenallee 18 Max"
        let q = MerchantCategory.query(name: dirty, country: "DE")
        #expect(q == "Korsak Systems DE")
        #expect(!q.contains("29.00"))
        #expect(!q.contains("DE89"))
        #expect(!q.contains("KS-99210"))
        #expect(!q.contains("@"))
        #expect(!q.contains("Birkenallee"))
        #expect(!q.contains("Max"))
    }

    @Test func localSourcesWinWithoutCallingWebSearch() async {
        let bill = makeCase(1, payee: "Korsak Systems GmbH")
        var searched = 0
        let sources = MerchantCategory.LocalSources(
            earlierBills: [(merchant: "Korsak Systems Ltd.", category: .softwareCloud)],
            aboutMe: ["I pay Korsak Systems for cloud backup"]
        )
        let res = await MerchantCategory.resolve(
            bill,
            country: "DE",
            sources: sources,
            autoEnabled: true,
            search: { _ in searched += 1; return [] },
            classifyWeb: { _ in nil }
        )
        #expect(searched == 0)
        #expect(res.hit?.shelf == .softwareCloud)
        #expect(res.hit?.source == BillCategories.sourceEarlier)
        #expect(res.cached?.shelf == .softwareCloud)
        #expect(res.cached?.source == BillCategories.sourceEarlier)

        // Merged variant resolves owner correction locally too.
        let variantSources = MerchantCategory.LocalSources(
            ownerOverrides: ["korsak": .init(category: "software_cloud", source: BillCategories.sourceYou, confidence: 1.0)],
            variants: ["korsaksystems": "korsak"]
        )
        let resVar = await MerchantCategory.resolve(
            bill,
            country: "DE",
            sources: variantSources,
            autoEnabled: true,
            search: { _ in searched += 1; return [] },
            classifyWeb: { _ in nil }
        )
        #expect(searched == 0)
        #expect(resVar.hit?.source == BillCategories.sourceYou)
        #expect(resVar.cached == nil)

        // Local model reading of bill text runs at >= 0.6 and persists result.
        let resModel = await MerchantCategory.resolve(
            bill,
            billText: "Monthly cloud hosting seats",
            country: "DE",
            sources: .init(),
            autoEnabled: true,
            modelClassify: { _ in ["software_cloud": 0.65, "one_off": 0.35] },
            search: { _ in searched += 1; return [] },
            classifyWeb: { _ in nil }
        )
        #expect(searched == 0)
        #expect(resModel.hit?.shelf == .softwareCloud)
        #expect(resModel.hit?.source == BillCategories.sourceBill)
        #expect(resModel.cached?.source == BillCategories.sourceBill)

        // Local sources beat a negative cache entry without calling web search.
        let negCache = BillCategories.CategoryEntry(category: "uncategorised", source: BillCategories.sourceWeb, confidence: 0)
        let beatNeg = await MerchantCategory.resolve(
            bill,
            country: "DE",
            sources: .init(ownerOverrides: ["korsaksystems": negCache], aboutMe: ["I pay Korsak Systems for cloud backup"]),
            autoEnabled: true,
            search: { _ in searched += 1; return [] },
            classifyWeb: { _ in nil }
        )
        #expect(searched == 0)
        #expect(beatNeg.hit?.shelf == .softwareCloud)
        #expect(beatNeg.hit?.source == BillCategories.sourceAboutMe)
        #expect(beatNeg.cached?.source == BillCategories.sourceAboutMe)
    }

    @Test func delicateAndMedicalBillsNeverLeavePhoneEvenWhenAutoOn() async {
        var searched = 0
        let med = makeCase(1, payee: "Praxis Dr. Muster", section: BillSections.medical)
        let church = makeCase(2, payee: "Kirche Auenfeld", section: BillSections.oneOff)
        var modelDelicateInfo = FolderBill.Info(payee: "Sparkle App", amount: "9.99", currency: "EUR", section: BillSections.oneOff, how: BillSections.unsure)
        modelDelicateInfo.sub.delicate = "love"
        let modelDelicate = BillCases.case(3, modelDelicateInfo, paid: Day("2026-12-04"), today: today)
        for bill in [med, church, modelDelicate] {
            let res = await MerchantCategory.resolve(
                bill,
                country: "DE",
                sources: .init(),
                autoEnabled: true,
                manualTap: true,
                search: { _ in searched += 1; return [WebHit(title: "x", url: "https://example.test", snippet: "y")] },
                classifyWeb: { _ in ["software_cloud": 0.99] }
            )
            #expect(searched == 0)
            if !bill.medical { #expect(res.blockedDelicate == true) }
        }
    }

    @Test func autoWebLookupCachesPerMerchantEnforcesThresholdAndRespectsOptOut() async {
        let bill1 = makeCase(1, payee: "Korsak Systems Limited")
        let bill2 = makeCase(2, payee: "Korsak Systems Ltd.")
        var queries: [String] = []

        // Auto ON: sends bare merchant name + country once, classifies >= 0.7 -> From the web.
        let res1 = await MerchantCategory.resolve(
            bill1,
            country: "DE",
            sources: .init(),
            autoEnabled: true,
            now: 1234,
            search: { q in queries.append(q); return [WebHit(title: "Korsak Systems", url: "https://korsak.example", snippet: "Cloud backup and SaaS tools")] },
            classifyWeb: { _ in ["software_cloud": 0.85, "one_off": 0.15] }
        )
        #expect(queries == ["Korsak Systems Limited DE"])
        #expect(res1.hit?.shelf == .softwareCloud)
        #expect(res1.hit?.source == BillCategories.sourceWeb)
        let cached = res1.cached!

        // Second bill with legal suffix variant hits cache and does NOT search again.
        let res2 = await MerchantCategory.resolve(
            bill2,
            country: "DE",
            sources: .init(ownerOverrides: ["korsaksystems": cached]),
            autoEnabled: true,
            search: { q in queries.append(q); return [] },
            classifyWeb: { _ in nil }
        )
        #expect(queries.count == 1)
        #expect(res2.hit?.shelf == .softwareCloud)
        #expect(res2.hit?.source == BillCategories.sourceWeb)

        // Low confidence (< 0.7) leaves Uncategorised.
        let unsure = await MerchantCategory.resolve(
            bill1,
            country: "DE",
            sources: .init(),
            autoEnabled: true,
            search: { _ in [WebHit(title: "Korsak", url: "https://korsak.example", snippet: "Services")] },
            classifyWeb: { _ in ["software_cloud": 0.65, "one_off": 0.35] }
        )
        #expect(unsure.hit == nil)
        #expect(unsure.cached == nil)

        // Offline / empty search leaves Uncategorised.
        let offline = await MerchantCategory.resolve(
            bill1,
            country: "DE",
            sources: .init(),
            autoEnabled: true,
            search: { _ in [] },
            classifyWeb: { _ in ["software_cloud": 0.99] }
        )
        #expect(offline.hit == nil)

        // Opt-out (autoEnabled: false) skips search automatically, allows manual tap.
        var optOutCalls = 0
        let skipped = await MerchantCategory.resolve(
            bill1,
            country: "DE",
            sources: .init(),
            autoEnabled: false,
            manualTap: false,
            search: { _ in optOutCalls += 1; return [] },
            classifyWeb: { _ in nil }
        )
        #expect(optOutCalls == 0)
        #expect(skipped.hit == nil)

        // Tool-off (webSearchEnabled: false) skips web lookup even on manual tap.
        let toolOff = await MerchantCategory.resolve(
            bill1,
            country: "DE",
            sources: .init(),
            autoEnabled: true,
            manualTap: true,
            webSearchEnabled: false,
            search: { _ in optOutCalls += 1; return [] },
            classifyWeb: { _ in nil }
        )
        #expect(optOutCalls == 0)
        #expect(toolOff.hit == nil)
        #expect(toolOff.blockedDelicate == false)

        // Negative cache entry blocks auto retries until manual tap.
        let negEntry = BillCategories.CategoryEntry(category: "uncategorised", source: BillCategories.sourceWeb, confidence: 0)
        let negSkipped = await MerchantCategory.resolve(
            bill1,
            country: "DE",
            sources: .init(ownerOverrides: ["korsaksystems": negEntry]),
            autoEnabled: true,
            manualTap: false,
            search: { _ in optOutCalls += 1; return [] },
            classifyWeb: { _ in nil }
        )
        #expect(optOutCalls == 0)
        #expect(negSkipped.hit == nil)
    }

    @Test func settingsDefaultAutoLookupOnForOlderStores() throws {
        let decoded = try JSONDecoder().decode(Settings.self, from: Data("{}".utf8))
        #expect(decoded.resolveMerchantsAutomatically == true)
        #expect(decoded.merchantLookupNoticeSeen == false)
    }
}
