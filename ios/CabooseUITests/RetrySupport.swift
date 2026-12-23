import Foundation
import XCTest

/// A small switch for the stand-in: it says whether the server answers, and counts its model looks.
final class RetryProbe: @unchecked Sendable {
    private let lock = NSLock()
    private var _up = true
    private var _checks = 0
    var up: Bool {
        get { lock.withLock { _up } }
        set { lock.withLock { _up = newValue } }
    }
    func checked() { lock.withLock { _checks += 1 } }
    var checks: Int { lock.withLock { _checks } }
}

extension ScreenTest {
    /// The chat server answers models and chat while up, and closes the connection without a word while away.
    func configureRetryServer() -> RetryProbe {
        let p = RetryProbe()
        server.on("/v1/models") { _ in
            p.checked()
            return p.up ? .json(200, StandIn.models) : .init(pieces: [], silent: true)
        }
        server.on("/v1/chat/completions") { _ in p.up ? .words("Back at once.") : .init(pieces: [], silent: true) }
        return p
    }

    /// Waits until `condition` is true, by the clock of the test runner and not a fixed pause.
    func waitTrue(_ what: String, timeout: TimeInterval = 10, _ condition: @escaping @Sendable () -> Bool) {
        let p = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in condition() }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [p], timeout: timeout), .completed, what)
    }
}
