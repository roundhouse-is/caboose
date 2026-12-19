import Foundation
import Testing
@testable import Caboose

/// The retry ladder and its causes in mail-reading.json, shared with the Android app.
@MainActor struct ReadRetryTests {
    private func doc() throws -> JSON { try vectors("mail-reading") }
    private func n(_ m: JSON, _ k: String) -> Int { m[k]?.count ?? 0 }

    @Test func followsTheSharedCases() throws {
        for c in try doc()["retry"]?.items ?? [] {
            let cause = try #require(ReadCause(rawValue: c["cause"]?.text ?? ""))
            let want: Int? = c["minutes"]?.count
            #expect(ReadRetry.minutes(cause, n(c, "failures")) == want, "\(c["cause"]?.text ?? "") \(n(c, "failures"))")
        }
        #expect(ReadRetry.afterGood().failures == 0)
        #expect(ReadRetry.afterFailure(ReadRetry.afterGood(), cause: .slow, now: Date(timeIntervalSince1970: 1)).failures == 1)
    }

    @Test func signedOutWaitsForSignIn() {
        #expect(ReadRetry.minutes(.signedOut, 1) == nil)
        let failed = ReadRetry.TryState(cause: .signedOut, failures: 4, lastFailedAt: Date(timeIntervalSince1970: 1))
        #expect(!ReadRetry.due(failed, now: Date(timeIntervalSince1970: 100_000), opening: true))
        #expect(ReadRetry.nextAt(failed, now: Date(timeIntervalSince1970: 1)) == nil)
    }

    @Test func slowDownWaitsFifteen() {
        let failed = ReadRetry.TryState(cause: .askedToSlowDown, failures: 1, lastFailedAt: Date(timeIntervalSince1970: 1))
        #expect(ReadRetry.nextAt(failed, now: Date(timeIntervalSince1970: 1)) == Date(timeIntervalSince1970: 901))
        #expect(!ReadRetry.due(failed, now: Date(timeIntervalSince1970: 1 + 14 * 60), opening: true))
        #expect(ReadRetry.due(failed, now: Date(timeIntervalSince1970: 1 + 15 * 60)))
    }

    @Test func openingAndNetworkBackStartAPass() {
        let failed = ReadRetry.TryState(cause: .slow, failures: 1, lastFailedAt: Date(timeIntervalSince1970: 100))
        #expect(!ReadRetry.due(failed, now: Date(timeIntervalSince1970: 150), opening: true))
        #expect(ReadRetry.due(failed, now: Date(timeIntervalSince1970: 161), opening: true))
        let net = ReadRetry.TryState(cause: .noInternet, failures: 2, lastFailedAt: Date(timeIntervalSince1970: 100))
        #expect(!ReadRetry.due(net, now: Date(timeIntervalSince1970: 100_000), opening: true))
        #expect(ReadRetry.due(net, now: Date(timeIntervalSince1970: 100_000), networkBack: true))
    }
}
