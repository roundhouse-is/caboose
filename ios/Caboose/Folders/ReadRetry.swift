import Foundation

/// The automatic tries after a mailbox fault, and the causes that wait for something else instead of a clock.
nonisolated enum ReadRetry {
    private static let ladderMinutes = [1, 5, 15, 60, 360]
    private static let slowDownMin = 15
    private static let openingMs = 60_000.0
    private static let slowDownMs = Double(slowDownMin) * 60_000

    /// The kept try state of one folder and mailbox. `failures` counts tries since the last good step.
    struct TryState: Equatable, Sendable {
        var cause: ReadCause?
        var failures = 0
        var lastFailedAt = Date(timeIntervalSince1970: 0)
    }

    static func afterGood() -> TryState { TryState() }

    static func afterFailure(_ previous: TryState, cause: ReadCause, now: Date) -> TryState {
        TryState(cause: cause, failures: previous.failures + 1, lastFailedAt: now)
    }

    /// Minutes until the next try, or nil when only a sign-in, a fixed connection or the network starts it.
    static func minutes(_ cause: ReadCause, _ failures: Int) -> Int? {
        switch cause {
        case .noInternet, .signedOut, .cert: return nil
        case .askedToSlowDown: return max(slowDownMin, ladder(failures))
        case .slow, .unreachable, .server, .other: return ladder(failures)
        }
    }

    private static func ladder(_ failures: Int) -> Int {
        ladderMinutes[min(max(failures, 1), ladderMinutes.count) - 1]
    }

    static func waitSeconds(_ cause: ReadCause?, _ failures: Int) -> Double? {
        guard let cause, let m = minutes(cause, failures) else { return nil }
        return Double(m) * 60
    }

    static func nextAt(_ state: TryState, now: Date) -> Date? {
        waitSeconds(state.cause, state.failures).map { now.addingTimeInterval($0) }
    }

    /// True when a pass may start. Opening a folder starts one after the last try failed more than a minute ago (at least fifteen minutes
    /// after the server asked to slow down). `networkBack` starts a folder that waited for the network.
    static func due(_ state: TryState, now: Date, opening: Bool = false, networkBack: Bool = false) -> Bool {
        guard let cause = state.cause else { return false }
        if networkBack, cause == .noInternet { return true }
        guard minutes(cause, state.failures) != nil else { return false }
        let elapsed = now.timeIntervalSince(state.lastFailedAt) * 1_000
        if opening {
            let least = cause == .askedToSlowDown ? slowDownMs : openingMs
            return elapsed > least
        }
        guard let wait = waitSeconds(cause, state.failures) else { return false }
        return now.timeIntervalSince(state.lastFailedAt) >= wait
    }
}
