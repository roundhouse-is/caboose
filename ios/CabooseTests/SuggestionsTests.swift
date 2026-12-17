import Foundation
import Testing
@testable import Caboose

private struct OffersDoc: Decodable {
    struct OfferCase: Decodable {
        struct Context: Decodable {
            let suggestionsEnabled: Bool
            let relevant: Bool
            let alreadySetUp: Bool
            let canWork: Bool
            let isNewestAnswer: Bool
            let hasCompletedFirstAnswer: Bool
            let temporary: Bool
            let surface: String
            let answering: Bool
            let approvalWaiting: Bool
            let researchRunning: Bool
            let runGoing: Bool
            let composerTextNotEmpty: Bool
            let composerFocused: Bool
            let chatId: String
            let messageId: String
            let alreadyHasCardOnAnswer: Bool
        }
        struct Expect: Decodable {
            let shown: Bool
            let countsAsNewOffer: Bool
        }
        let id: String
        let kind: String
        let nowMs: Int64
        let ledger: SuggestionLedger
        let context: Context
        let expect: Expect
    }

    struct NotCountedCase: Decodable {
        let kind: String
        let counted: Bool
    }

    let cases: [OfferCase]
    let notCountedCases: [NotCountedCase]
}

private final class OffersBundleMarker {}

@MainActor struct SuggestionsTests {
    private let utc = TimeZone(identifier: "UTC")!

    private func loadVectors() throws -> OffersDoc {
        let url = try #require(
            Bundle(for: OffersBundleMarker.self).url(forResource: "offers", withExtension: "json")
                ?? Bundle.main.url(forResource: "offers", withExtension: "json")
        )
        return try JSONDecoder().decode(OffersDoc.self, from: Data(contentsOf: url))
    }

    @Test func sharedOfferRulesMatchVectors() throws {
        let doc = try loadVectors()
        #expect(!doc.cases.isEmpty)
        for c in doc.cases {
            let kind = try #require(SuggestionKind(rawValue: c.kind), "[\(c.id)] kind")
            let surface = try #require(SuggestionSurface(rawValue: c.context.surface), "[\(c.id)] surface")
            let ctx = SuggestionContext(
                suggestionsEnabled: c.context.suggestionsEnabled,
                relevant: c.context.relevant,
                alreadySetUp: c.context.alreadySetUp,
                canWork: c.context.canWork,
                isNewestAnswer: c.context.isNewestAnswer,
                hasCompletedFirstAnswer: c.context.hasCompletedFirstAnswer,
                temporary: c.context.temporary,
                surface: surface,
                answering: c.context.answering,
                approvalWaiting: c.context.approvalWaiting,
                researchRunning: c.context.researchRunning,
                runGoing: c.context.runGoing,
                composerTextNotEmpty: c.context.composerTextNotEmpty,
                composerFocused: c.context.composerFocused,
                chatId: c.context.chatId,
                messageId: c.context.messageId,
                alreadyHasCardOnAnswer: c.context.alreadyHasCardOnAnswer
            )
            let decision = SuggestionRules.evaluate(
                ledger: c.ledger,
                kind: kind,
                context: ctx,
                nowMs: c.nowMs,
                timeZone: utc
            )
            #expect(decision.shown == c.expect.shown, "[\(c.id)] shown")
            #expect(decision.countsAsNewOffer == c.expect.countsAsNewOffer, "[\(c.id)] countsAsNewOffer")
        }
    }

    @Test func notCountedItemsMatchVectors() throws {
        let doc = try loadVectors()
        for c in doc.notCountedCases {
            #expect(SuggestionRules.isCounted(c.kind) == c.counted, "[\(c.kind)] counted")
        }
    }

    @Test func ledgerRecordsShownAcceptAndDeclineIdempotently() throws {
        let t0: Int64 = 1_797_516_000_000
        let shown = SuggestionLedger().recordShown(kind: SuggestionKind.search.rawValue, offeredAt: t0, chatId: "c1", messageId: "m2")
        #expect(shown.records.count == 1)
        let dup = shown.recordShown(kind: SuggestionKind.search.rawValue, offeredAt: t0 + 1000, chatId: "c2", messageId: "m9")
        #expect(dup == shown)

        let declined = shown.decline(kind: SuggestionKind.search.rawValue, nowMs: t0 + 2000, chatId: "c1", messageId: "m2")
        #expect(declined.record(kind: SuggestionKind.search.rawValue)?.status == SuggestionStatus.declined.rawValue)
        #expect(declined.records.count == 1)

        let data = try JSONEncoder().encode(declined)
        let decoded = try JSONDecoder().decode(SuggestionLedger.self, from: data)
        #expect(decoded == declined)
    }

    @Test func settingsDefaultEnablesSuggestions() {
        let s = Settings()
        #expect(s.suggestionsOn)
        #expect(s.suggestionLedger.records.isEmpty)
    }
}
