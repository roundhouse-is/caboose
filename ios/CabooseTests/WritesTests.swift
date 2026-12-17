import EventKit
import Foundation
import Testing
@testable import Caboose

/// Writes into iOS that do not answer in time: an event, a reminder, an alarm, a picture in Photos, and the start of the sound. Each stand-in
/// stalls the way such a call does: it never answers and does not hear a stop.
@MainActor struct WritesTests {
    nonisolated static let kinds = [Phone.unsureEvents, Phone.unsureReminder, Phone.unsureAlarm, BillFile.unsure]

    @Test(arguments: kinds) func aWriteThatStallsIsNotClaimedAndNotMadeTwice(_ fault: ToolFault) async throws {
        #expect(fault.errorDescription?.hasPrefix("I could not confirm it was saved.") == true)
        let saves = Unsure<String>(fault), stuck = Stuck(), writes = Count(), start = ContinuousClock.now
        defer { stuck.free() }
        func save() async -> String {
            do {
                let got = try await saves.save(["a"], within: .milliseconds(300), there: { Set($0) }) { keys in writes.add(); await stuck.here(); return [keys[0]: "id"] }
                return got.before["a"].map { "before \($0)" } ?? "new \(got.new["a"] ?? "")"
            } catch { return error.told("") }
        }
        #expect(try await done("a write that stalls", within: .seconds(20)) { await save() } == fault.errorDescription && ContinuousClock.now - start < .seconds(5))
        #expect(try await done("a try while it stalls", within: .seconds(20)) { await save() } == fault.errorDescription && writes.n == 1, "it waits for the first")
        stuck.free()
        #expect(try await done("a try after it landed", within: .seconds(20)) { await save() } == "before id" && writes.n == 1, "it is not written twice")
        #expect(try await done("a save after that", within: .seconds(20)) { await save() } == "new id" && writes.n == 2, "once it was looked at, the same can be saved again")
    }

    /// An earlier write that failed late, or whose result is gone again, is written once more. One that cannot be looked at is not.
    @Test func whatDidNotLandIsWrittenAgain() async throws {
        let saves = Unsure<String>(Phone.unsureEvents), stuck = Stuck(), writes = Count()
        defer { stuck.free() }
        func save(there: @escaping @Sendable ([String]) async -> Set<String>? = { Set($0) }, fails: Bool = false) async -> String {
            do {
                let got = try await saves.save(["a", "b"], within: .milliseconds(300), there: there) { keys in
                    writes.add(); await stuck.here()
                    if fails { throw ToolFault("no") }
                    return Dictionary(keys.map { ($0, "\($0)\(writes.n)") }, uniquingKeysWith: { a, _ in a })
                }
                return (got.before.values.sorted().map { "before \($0)" } + got.new.values.sorted().map { "new \($0)" }).joined(separator: ", ")
            } catch { return error.told("") }
        }
        #expect(try await done("a write that fails late", within: .seconds(20)) { await save(fails: true) } == Phone.unsureEvents.errorDescription)
        stuck.free()
        #expect(try await done("a try after it failed", within: .seconds(20)) { await save() } == "new a2, new b2" && writes.n == 2)

        let gone = Unsure<String>(Phone.unsureEvents), held = Stuck(), more = Count()
        defer { held.free() }
        func put(_ keys: [String], there: @escaping @Sendable ([String]) async -> Set<String>?) async -> String {
            do {
                let got = try await gone.save(keys, within: .milliseconds(300), there: there) { k in more.add(); await held.here(); return Dictionary(k.map { ($0, $0) }, uniquingKeysWith: { a, _ in a }) }
                return "before \(got.before.keys.sorted()), new \(got.new.keys.sorted())"
            } catch { return error.told("") }
        }
        #expect(try await done("a stall", within: .seconds(20)) { await put(["a", "b"]) { Set($0) } } == Phone.unsureEvents.errorDescription)
        held.free()
        #expect(try await done("a look that stalls", within: .seconds(20)) { await put(["a", "b"]) { _ in try? await hang(); return nil } } == Phone.unsureEvents.errorDescription && more.n == 1,
                "what cannot be looked at is not written")
        #expect(try await done("a try with one more", within: .seconds(20)) { await put(["a", "b", "c"]) { $0.contains("b") ? ["b"] : [] } } == "before [\"b\"], new [\"a\", \"c\"]" && more.n == 2,
                "only what is not there is written")
    }

    // MARK: The real calendar

    private func iso(_ d: Date) -> String { let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "yyyy-MM-dd'T'HH:mm"; return f.string(from: d) }

    /// Runs only where iOS has allowed it: `xcrun simctl privacy booted grant calendar is.roundhouse.caboose`.
    @Test(.enabled(if: CalendarRead.allowed)) func anAddThatStallsIsToldAndTheNextTryDoesNotAddItTwice() async throws {
        let name = "Stall \(UUID().uuidString.prefix(8))", at = Calendar.current.startOfDay(for: .now).addingTimeInterval(2 * 86_400 + 9 * 3_600)
        let call = try #require(Arguments(JSON.obj(("title", .string(name)), ("start", .string(iso(at)))).encoded))
        let held = DispatchSemaphore(value: 0), start = ContinuousClock.now
        CalendarRead.queue.async { held.wait() }
        defer { held.signal() }
        func add() async -> String { do { return try await Phone.addEvents(call, within: .milliseconds(500)) { _ in } } catch { return error.told("") } }
        #expect(try await done("an add that stalls", within: .seconds(20)) { await add() } == Phone.unsureEvents.errorDescription && ContinuousClock.now - start < .seconds(5))
        #expect(try await done("a try while it stalls", within: .seconds(20)) { await add() } == Phone.unsureEvents.errorDescription)
        held.signal()
        let late = try await done("a try after it landed", within: .seconds(20)) { await add() }
        #expect(late.hasPrefix("Added \"\(name)\"") && late.contains("after all"), "\(late)")
        let count = try await CalendarRead.bounded {
            let store = EKEventStore(), all = store.events(matching: store.predicateForEvents(withStart: at, end: at + 3_600, calendars: nil)).filter { $0.title == name }
            for e in all { try? store.remove(e, span: .thisEvent) }
            return all.count
        }
        #expect(count == 1, "the event is there once")
    }

    /// Runs only where iOS has allowed it: `xcrun simctl privacy booted grant reminders is.roundhouse.caboose`.
    @Test(.enabled(if: EKEventStore.authorizationStatus(for: .reminder) == .fullAccess)) func aReminderThatStallsIsToldAndNotAddedTwice() async throws {
        let name = "Stall \(UUID().uuidString.prefix(8))"
        let call = try #require(Arguments(JSON.obj(("title", .string(name))).encoded))
        let held = DispatchSemaphore(value: 0), start = ContinuousClock.now
        CalendarRead.queue.async { held.wait() }
        defer { held.signal() }
        func add() async -> String { do { return try await Phone.addReminder(call, within: .milliseconds(500)) } catch { return error.told("") } }
        #expect(try await done("a reminder that stalls", within: .seconds(20)) { await add() } == Phone.unsureReminder.errorDescription && ContinuousClock.now - start < .seconds(5))
        held.signal()
        let late = try await done("a try after it landed", within: .seconds(20)) { await add() }
        #expect(late.contains("after all"), "\(late)")
        #expect(await Self.takeOut(name) == 1, "the reminder is there once")
    }
    /// How many reminders have that title. They are taken out again. EventKit answers on a queue of its own.
    nonisolated private static func takeOut(_ name: String) async -> Int {
        let store = EKEventStore()
        return await withCheckedContinuation { c in
            store.fetchReminders(matching: store.predicateForReminders(in: nil)) { @Sendable all in
                let mine = (all ?? []).filter { $0.title == name }
                for r in mine { try? store.remove(r, commit: false) }
                try? store.commit()
                c.resume(returning: mine.count)
            }
        }
    }

    // MARK: Sound

    /// An audio session of iOS that does not answer is told in time. The queue is held only briefly: Live and the voice tests start it too.
    @Test func soundThatDoesNotStartIsTold() async throws {
        let held = DispatchSemaphore(value: 0), start = ContinuousClock.now
        AudioSession.queue.async { held.wait() }
        defer { held.signal() }
        let said = try await done("the sound", within: .seconds(20)) { () async -> String in
            do { try await AudioSession.start(.listen, within: .milliseconds(300)); return "started" } catch { return error.told("") }
        }
        #expect(said == AudioSession.stalled.errorDescription && ContinuousClock.now - start < .seconds(5))
    }
}
