import Foundation
import Testing
@testable import Caboose

/// The bounds on calls into iOS. Each stand-in stalls the way such a call does: it never answers and does not hear a stop.
@MainActor struct PatienceTests {
    @Test func firstLetsGoOfWorkThatNeverEnds() async throws {
        let stuck = Stuck(), start = ContinuousClock.now
        defer { stuck.free() }
        let got = try await done("first(within:)", within: .seconds(20)) { await first(within: .milliseconds(300)) { await stuck.here(); return 1 } }
        #expect(got == nil && ContinuousClock.now - start < .seconds(10))
    }
    @Test func firstGivesWhatComesInTime() async {
        #expect(await first(within: .seconds(20)) { 7 } == 7)
    }
    @Test func aStallIsToldWithItsOwnFault() async throws {
        let stuck = Stuck(), start = ContinuousClock.now
        defer { stuck.free() }
        let said = try await done("Patience.wait", within: .seconds(20)) { () async -> String in
            do { return try await Patience.wait(quiet: 0.3, stalled: DrawnPage.stalled) { _ in await stuck.here(); return "answer" } } catch { return error.told("") }
        }
        #expect(said == DrawnPage.stalled.errorDescription && ContinuousClock.now - start < .seconds(10))
    }
    /// A calendar that does not answer ends the turn with a fault, and does not hold it.
    @Test func aCalendarThatStallsIsTold() async throws {
        let held = DispatchSemaphore(value: 0)
        defer { held.signal() }
        let said = try await done("the calendar", within: .seconds(20)) { () async -> String in
            do { return try await CalendarRead.bounded(within: .milliseconds(300)) { held.wait(); return "read" } } catch { return error.told("") }
        }
        #expect(said == CalendarRead.stalled.errorDescription)
    }
}
