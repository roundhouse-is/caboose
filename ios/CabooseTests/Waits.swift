import Foundation
import Observation
import Testing

/// Waits until `what` holds. It looks again whenever a value that it read changes, as Observation sees it, and whenever a stand-in says
/// that something happened there. `within` only bounds a test that fails.
@MainActor func until(within: Duration = .seconds(5), _ what: @escaping @MainActor () -> Bool, sourceLocation: SourceLocation = #_sourceLocation) async throws {
    let end = ContinuousClock.now + within
    while !what() {
        guard await change(what, before: end) else { continue }
        // A value that holds now without a word that it changed would make every wait as long as the bound.
        Issue.record(what() ? "It came, but nothing said so." : "It did not come.", sourceLocation: sourceLocation)
        return
    }
}

/// True when the time was over first.
@MainActor private func change(_ what: @escaping @MainActor () -> Bool, before end: ContinuousClock.Instant) async -> Bool {
    let sign = Sign()
    return await withCheckedContinuation { c in
        sign.wait(c)
        withObservationTracking { _ = what() } onChange: { sign.give(false) }
        nonisolated(unsafe) let heard = NotificationCenter.default.addObserver(forName: StandIn.changed, object: nil, queue: nil) { _ in sign.give(false) }
        let late = Task { try? await Task.sleep(until: end); sign.give(true) }
        sign.after { NotificationCenter.default.removeObserver(heard); late.cancel() }
        // It may have changed on another thread before the watch was set.
        if what() { sign.give(false) }
    }
}

/// The first of several calls, once.
private nonisolated final class Sign: @unchecked Sendable {
    private let lock = NSLock()
    private var waiting: CheckedContinuation<Bool, Never>?, ends: [@Sendable () -> Void] = []
    func wait(_ c: CheckedContinuation<Bool, Never>) { lock.withLock { waiting = c } }
    func after(_ f: @escaping @Sendable () -> Void) {
        let now = lock.withLock { if waiting == nil { return true }; ends.append(f); return false }
        if now { f() }
    }
    func give(_ late: Bool) {
        guard let (c, all) = lock.withLock({ () -> (CheckedContinuation<Bool, Never>, [@Sendable () -> Void])? in
            guard let c = waiting else { return nil }
            defer { waiting = nil; ends = [] }
            return (c, ends)
        }) else { return }
        all.forEach { $0() }
        c.resume(returning: late)
    }
}

/// Says that a stand-in of a test changed something that Observation does not see.
nonisolated func changed() { NotificationCenter.default.post(name: StandIn.changed, object: nil) }

/// Never comes back, until its task is cancelled: a server, a voice or a page that hangs.
nonisolated func hang() async throws {
    let (never, kept) = AsyncStream<Never>.makeStream()
    for await _ in never {}
    withExtendedLifetime(kept) {}
    throw CancellationError()
}
