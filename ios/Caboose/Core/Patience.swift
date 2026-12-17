import Foundation

/// Waiting for a call into iOS that can stall: WebKit, the speech engine and the like. On a busy GitHub Mac each of them has stalled for
/// minutes at some time. A call into iOS that hangs cannot be stopped, so work that stalls is cancelled and left behind, and a stop of the
/// caller does not wait for it either.
enum Patience {
    /// What `work` gives, while it calls `moved` at least every `quiet` seconds, else `stalled`.
    static func wait<T: Sendable>(quiet: Double, stalled: any Error, _ work: @escaping (@escaping @Sendable () -> Void) async throws -> T) async throws -> T {
        let watch = Watch<T>(quiet: .seconds(quiet))
        return try await watch.run(stalled) { Task { do { watch.give(.success(try await work { watch.moved() })) } catch { watch.give(.failure(error)) } } }
    }
}

/// The answer, or nil when it takes longer. What is still under way is cancelled and left behind, also when it does not hear that.
nonisolated func first<T: Sendable>(within time: Duration, _ work: @escaping @Sendable () async -> T) async -> T? {
    let watch = Watch<T?>(quiet: time)
    return (try? await watch.run(CancellationError()) { Task { watch.give(.success(await work())) } }) ?? nil
}

/// The first of an answer, a stall and a stop.
nonisolated final class Watch<T: Sendable>: @unchecked Sendable {
    private let lock = NSLock(), quiet: Duration
    private var waiting: CheckedContinuation<T, Error>?, early: Result<T, Error>?, done = false, last = ContinuousClock.now, tasks: [Task<Void, Never>] = []
    init(quiet: Duration) { self.quiet = quiet }

    /// What the task from `start` gives, or `stalled` once `quiet` has passed since the last move.
    func run(_ stalled: any Error, _ start: () -> Task<Void, Never>) async throws -> T {
        try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { c in
                guard wait(c) else { return }
                held(start())
                held(Task.detached { [self] in
                    while let until = until() { try? await Task.sleep(until: until, clock: .continuous) }
                    give(.failure(stalled))
                })
            }
        } onCancel: { give(.failure(CancellationError())) }
    }
    /// The work and the clock, which end with the first.
    private func held(_ t: Task<Void, Never>) { if lock.withLock({ tasks.append(t); return done }) { t.cancel() } }
    /// False when it ended before it was waited for.
    private func wait(_ c: CheckedContinuation<T, Error>) -> Bool {
        guard let r = lock.withLock({ () -> Result<T, Error>? in if early == nil { waiting = c }; return early }) else { return true }
        c.resume(with: r)
        return false
    }
    func moved() { lock.withLock { last = .now } }
    /// When the work stalls, or nil when it did or has ended.
    private func until() -> ContinuousClock.Instant? { lock.withLock { let at = last + quiet; return done || at <= .now ? nil : at } }
    func give(_ r: Result<T, Error>) {
        let (c, ended) = lock.withLock { () -> (CheckedContinuation<T, Error>?, [Task<Void, Never>]) in
            if done { return (nil, []) }
            done = true
            if waiting == nil { early = r }
            defer { waiting = nil }
            return (waiting, tasks)
        }
        for t in ended { t.cancel() }
        c?.resume(with: r)
    }
}
