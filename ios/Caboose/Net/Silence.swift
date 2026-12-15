import Foundation

/// Tells when a request to the server has had no byte for `after`, and again when one comes. It travels with the task of a turn. The request
/// goes on all the same: a long prompt can be read in silence for minutes, so silence is never a fault. The rules are those of `Silence` on
/// Android.
nonisolated final class Silence: @unchecked Sendable {
    static let after: Duration = .seconds(90)
    /// What the screen says while it is silent.
    static let line = "Nothing from the server for \(words(after))"
    @TaskLocal static var current: Silence?

    static func words(_ d: Duration) -> String {
        let s = Int(d.components.seconds), m = s / 60, r = s % 60
        return [m > 0 ? "\(m) min" : nil, r > 0 || m == 0 ? "\(r) s" : nil].compactMap(\.self).joined(separator: " ")
    }

    private let wait: Duration, told: @Sendable (Bool) -> Void, clock = ContinuousClock()
    private let lock = NSLock()
    private var last: ContinuousClock.Instant, silent = false, waiting: CheckedContinuation<Void, Never>?

    init(after: Duration = Silence.after, _ told: @escaping @Sendable (Bool) -> Void) { wait = after; self.told = told; last = clock.now }

    /// A byte came.
    func heard() {
        let (was, w): (Bool, CheckedContinuation<Void, Never>?) = lock.withLock {
            last = clock.now
            defer { silent = false; waiting = nil }
            return (silent, waiting)
        }
        if was { told(false) }
        w?.resume()
    }

    /// Runs until its task is cancelled, which is when the request ends.
    func watch() async {
        while !Task.isCancelled {
            let left = lock.withLock { last + wait - clock.now }
            if left > .zero { try? await Task.sleep(for: left); continue }
            lock.withLock { silent = true }
            told(true)
            await withTaskCancellationHandler {
                await withCheckedContinuation { c in
                    let now = lock.withLock { () -> Bool in if silent && !Task.isCancelled { waiting = c; return false }; return true }
                    if now { c.resume() }
                }
            } onCancel: { lock.withLock { let w = waiting; waiting = nil; return w }?.resume() }
        }
        if lock.withLock({ let s = silent; silent = false; return s }) { told(false) }
    }
}
