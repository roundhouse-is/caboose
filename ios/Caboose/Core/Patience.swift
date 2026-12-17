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
    /// What the synchronous `work` gives on `queue`, else `stalled` after `within`. The work is left behind on its queue.
    static func off<T: Sendable>(_ queue: DispatchQueue, within: Duration, stalled: any Error, _ work: @escaping @Sendable () throws -> T) async throws -> T {
        let got = await first(within: within) { await withCheckedContinuation { c in queue.async { c.resume(returning: Result(catching: work)) } } }
        guard let got else { throw stalled }
        return try got.get()
    }
    /// What the synchronous `work` gives on `queue`, however long it takes. For a write in `Unsure`, which bounds the wait and has to know
    /// how the write ended, also when that is late.
    static func on<T: Sendable>(_ queue: DispatchQueue, _ work: @escaping @Sendable () throws -> T) async throws -> T {
        try await withCheckedContinuation { c in queue.async { c.resume(returning: Result(catching: work)) } }.get()
    }
}

/// Writes into iOS that may not answer in time, such as an event or an alarm. Such a write cannot be stopped and may still land after the
/// bound, so it is told neither as done nor as failed but as `unconfirmed`. Before the same thing is written again, the earlier write is
/// waited for and looked at, so that a new try never makes it twice. A thing is known by its key, such as its title and time.
nonisolated final class Unsure<ID: Sendable & Hashable>: @unchecked Sendable {
    typealias Got = Result<[String: ID], any Error>
    let unconfirmed: ToolFault
    private let lock = NSLock()
    /// The writes by key, from their start until a try has looked at what they did.
    private var open: [String: Task<Got, Never>] = [:]
    init(_ unconfirmed: ToolFault) { self.unconfirmed = unconfirmed }

    /// The ids of `keys`. `before` holds those that an earlier try wrote after all and that `there` still finds, and `write` gets the others.
    /// `there` gives the ids it still finds, nil when it cannot tell. Each wait is bounded by `within`.
    func save(_ keys: [String], within: Duration = .seconds(20), there: @escaping @Sendable ([ID]) async -> Set<ID>?, write: @escaping @Sendable ([String]) async throws -> [String: ID]) async throws
        -> (new: [String: ID], before: [String: ID]) {
        var before: [String: ID] = [:]
        for t in Set(lock.withLock { keys.compactMap { open[$0] } }) {
            guard let got = await first(within: within, { await t.value }) else { throw unconfirmed }
            if case .success(let ids) = got {
                let mine = ids.filter { keys.contains($0.key) }
                guard let still = await first(within: within, { await there(Array(mine.values)) }) ?? nil else { throw unconfirmed }
                for (k, id) in mine where still.contains(id) { before[k] = id }
            }
            lock.withLock { for k in keys where open[k] == t { open[k] = nil } }
        }
        let rest = keys.filter { before[$0] == nil }
        guard !rest.isEmpty else { return ([:], before) }
        let t = Task.detached { () -> Got in do { return .success(try await write(rest)) } catch { return .failure(error) } }
        lock.withLock { for k in rest { open[k] = t } }
        guard let got = await first(within: within, { await t.value }) else { throw unconfirmed }
        lock.withLock { for k in rest where open[k] == t { open[k] = nil } }
        return (try got.get(), before)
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
