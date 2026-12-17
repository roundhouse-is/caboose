import Foundation
import Testing
@testable import Caboose

/// The bounds on calls into iOS. Each stand-in stalls the way such a call does: it never answers and does not hear a stop.
@MainActor struct PatienceTests {
    @Test func aStallIsToldWithItsOwnFault() async throws {
        let stuck = Stuck(), start = ContinuousClock.now
        defer { stuck.free() }
        let said = try await done("Patience.wait", within: .seconds(20)) { () async -> String in
            do { return try await Patience.wait(quiet: 0.3, stalled: DrawnPage.stalled) { _ in await stuck.here(); return "answer" } } catch { return error.told("") }
        }
        #expect(said == DrawnPage.stalled.errorDescription && ContinuousClock.now - start < .seconds(10))
    }
}
