import Foundation
import Testing
@testable import Caboose

/// First run: connected opens the chat with one green line, gone with the first answer.
@MainActor struct OnboardingTests {
    @Test func connectedFromSetupShowsTheGreenLineUntilTheFirstAnswer() async throws {
        let s = try StandIn(.words("Hello.")), a = try fresh()
        #expect(!a.settings.connectedLine)
        try a.connectFromSetup(Reached(url: s.url, key: "", list: ModelList(models: [ServerModel(id: "auto")], roundhouse: false, url: s.url), chat: "auto"))
        #expect(a.ready && a.settings.connectedLine)
        let c = ChatModel(a)
        c.submit("Hi"); await c.wait()
        #expect(!a.settings.connectedLine && c.entries.contains { $0.role == .assistant })
    }
    @Test func noticeOfferStandsAfterComingBackNotOnLeaving() async throws {
        let s = try StandIn(.words("Slow answer", gap: 0.03)), a = try fresh(), c = ChatModel(a)
        #expect(NoticeTiming.offer(leftDuringAnswer: true, alreadyAnswered: false))
        #expect(!NoticeTiming.offer(leftDuringAnswer: false, alreadyAnswered: false))
        #expect(!NoticeTiming.offer(leftDuringAnswer: true, alreadyAnswered: true))
        _ = s; _ = c
    }
    @Test func aSettingsValueFromBeforeTheLineHasItOff() throws {
        let old = Settings()
        #expect(!old.connectedLine)
        let a = try fresh()
        #expect(!a.settings.connectedLine)
    }
}
