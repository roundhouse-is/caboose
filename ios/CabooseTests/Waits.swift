import Foundation
import Observation
import Testing

/// How long `until` and `done` wait before the test fails. It is no measure of the app: what takes 0.15 s took over 5 s on a hosted Mac that was
/// busy with itself. So no test gives a shorter one, and what has to be quick or side by side is shown by the order of events.
nonisolated let failureBound: Duration = .seconds(30)

/// Waits until `what` holds. It looks again whenever a value that it read changes, as Observation sees it, and whenever a stand-in says
/// that something happened there. `within` only bounds a test that fails.
@MainActor func until(within: Duration = failureBound, _ what: @escaping @MainActor () -> Bool, sourceLocation: SourceLocation = #_sourceLocation) async throws {
    let end = ContinuousClock.now + within
    while !what() {
        guard await change(what, before: end) else { continue }
        // A value that holds now without a word that it changed would make every wait as long as the bound.
        Issue.record(what() ? "It came, but nothing said so." : "It did not come.", sourceLocation: sourceLocation)
        return
    }
}

/// The answer of `work`. One that has not come within `within` fails the test with `what`, and the work is cancelled and left behind, also when
/// it never ends. `within` only bounds a test that fails.
@MainActor func done<T: Sendable>(_ what: String, within: Duration = failureBound, sourceLocation: SourceLocation = #_sourceLocation,
    _ work: @escaping @MainActor () async throws -> T) async throws -> T {
    let first = First<T>(), task = Task { @MainActor in
        do { first.give(.success(try await work())) } catch { first.give(.failure(error)) }
    }
    let late = Task {
        try await Task.sleep(for: within)
        guard first.give(.failure(Late(what: what, within: within))) else { return }
        Issue.record("\(what) did not end within \(within).", sourceLocation: sourceLocation)
        task.cancel()
    }
    defer { late.cancel() }
    return try await withCheckedThrowingContinuation { first.wait($0) }
}
private struct Late: Error, CustomStringConvertible {
    let what: String, within: Duration
    var description: String { "\(what) did not end within \(within)." }
}
/// The first of two answers, once.
private nonisolated final class First<T: Sendable>: @unchecked Sendable {
    private let lock = NSLock()
    private var waiting: CheckedContinuation<T, Error>?, early: Result<T, Error>?, over = false
    func wait(_ c: CheckedContinuation<T, Error>) {
        if let r = lock.withLock({ () -> Result<T, Error>? in if early == nil { waiting = c }; return early }) { c.resume(with: r) }
    }
    /// False when it was answered before.
    @discardableResult func give(_ r: Result<T, Error>) -> Bool {
        guard let c = lock.withLock({ () -> CheckedContinuation<T, Error>?? in
            if over { return nil }
            over = true
            if waiting == nil { early = r }
            defer { waiting = nil }
            return .some(waiting)
        }) else { return false }
        c?.resume(with: r)
        return true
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

/// Holds whoever comes until it is freed, and does not hear a stop.
nonisolated final class Stuck: @unchecked Sendable {
    private let lock = NSLock()
    private var held: [CheckedContinuation<Void, Never>] = [], freed = false
    func here() async {
        await withCheckedContinuation { c in
            let go = lock.withLock { () -> Bool in
                if !freed { held.append(c) }
                return freed
            }
            if go { c.resume() }
        }
    }
    func free() { for c in lock.withLock({ freed = true; defer { held = [] }; return held }) { c.resume() } }
}

/// How often something happened, from any thread.
nonisolated final class Count: @unchecked Sendable {
    private let lock = NSLock()
    private var count = 0
    var n: Int { lock.withLock { count } }
    func add() { lock.withLock { count += 1 } }
}

/// Two callers meet here: each waits until the other has come too.
actor Rendezvous {
    private var waiting: CheckedContinuation<Void, Never>?
    func meet() async {
        if let other = waiting { waiting = nil; other.resume() } else { await withCheckedContinuation { waiting = $0 } }
    }
}

/// How many times more work `read` does for an input four times as long: about 4 when it looks at each sign a few times, about 16 when it looks
/// at the rest again for each. It is the time that this thread was at work, the least of three, so what else the machine does is left out.
nonisolated func growth(of make: (Int) -> String, from n: Int, _ read: (String) -> Void) -> Double {
    func work(_ s: String) -> Double {
        (0..<3).map { _ in
            let start = clock_gettime_nsec_np(CLOCK_THREAD_CPUTIME_ID)
            read(s)
            return Double(clock_gettime_nsec_np(CLOCK_THREAD_CPUTIME_ID) - start)
        }.min()!
    }
    let small = make(n), large = make(4 * n)
    _ = work(small)
    return work(large) / work(small)
}
