import Foundation
import Testing
@testable import Caboose

/// The cases of SilenceTest on Android, on a short clock.
struct SilenceTests {
    nonisolated private final class Told: @unchecked Sendable {
        private let lock = NSLock(); private var all: [Bool] = []
        private var next: [(Int, CheckedContinuation<Void, Never>)] = []
        func add(_ b: Bool) { let w = lock.withLock { all.append(b); let n = all.count; let r = next.filter { $0.0 <= n }; next.removeAll { $0.0 <= n }; return r }; w.forEach { $0.1.resume() } }
        var said: [Bool] { lock.withLock { all } }
        /// Waits until `n` have been told.
        func reach(_ n: Int) async { await withCheckedContinuation { c in if lock.withLock({ if all.count >= n { return true }; next.append((n, c)); return false }) { c.resume() } } }
    }

    @Test func silenceIsToldOnceAndEndsWithTheNextByte() async {
        let told = Told(), s = Silence(after: .milliseconds(200)) { told.add($0) }
        let watch = Task { await s.watch() }
        await told.reach(1)
        #expect(told.said == [true])
        s.heard()
        #expect(told.said == [true, false])
        await told.reach(3)
        watch.cancel(); await watch.value
        #expect(told.said == [true, false, true, false], "a request that ends while silent clears it")
    }
    @Test func theLineSaysHowLong() {
        #expect(Silence.line == "Nothing from the server for 1 min 30 s")
        #expect(Silence.words(.seconds(45)) == "45 s" && Silence.words(.seconds(120)) == "2 min")
    }
}
