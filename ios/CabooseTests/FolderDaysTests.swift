import Foundation
import Testing
@testable import Caboose

/// What the folders have for the list by day: worked out once, beside the main thread, and again when a folder changes. Invented data.
@MainActor struct FolderDaysTests {
    private let store: Store, app: AppModel
    init() throws {
        store = try Store.temporary()
        app = AppModel(store: store, defaults: UserDefaults(suiteName: "days-\(UUID().uuidString)")!, lock: AppLock(evaluate: { _ in true }, canEvaluate: { true }))
    }
    private func at(_ s: String) throws -> Date { try #require(When.date(s, zone: .current)) }
    private func folder(_ n: Int, _ legs: [(value: String, leg: Leg)], fill: Int = 0, kind: String = Folder.tripKind) throws -> Folder {
        let old = try at("2027-03-01T09:00"), f = Folder(name: "Trip \(n)", at: old)
        f.state = .kept; f.kindName = kind; f.said = Folder.none
        store.context.insert(f); store.number(f)
        var m = FolderMail()
        m.id = f.numbered(); m.sender = "bookings@kestrel.example"; m.subject = "Booking"; m.at = old; m.text = "Your booking KC-7719."; m.place = .inside; m.read = true; m.readAt = old
        f.mails = [m]
        f.entries = legs.map { FolderEntry(id: f.numbered(), kind: .plan, words: "Booking", value: $0.value, quote: "Booking", mail: m.id, at: old, plan: $0.leg.text) }
            + (0..<fill).map { FolderEntry(id: f.numbered(), kind: .event, words: "Note \($0) of the trip", value: "\($0)", quote: "Note", mail: m.id, at: old) }
        return f
    }
    private let car = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-7719", from: TripSpot(name: "Kestrel Cars", address: "4 Harbour Road, Selvhaven"), end: "2027-03-20T17:00")

    @Test func aScreenDrawsWhatWasWorkedOutUntilAFolderChanges() async throws {
        let f = try folder(1, [("2027-03-16T11:30", car)]), days = app.folders.days
        try store.context.save()
        #expect(days.known == nil)
        await days.ready()
        #expect(days.known?.booked.map(\.card.title) == ["Pick up the car", "Return the car"])
        #expect(days.known?.booked == app.folders.moments(all: true))
        f.entries = []
        #expect(app.folders.moments(all: true).isEmpty, "who asks now gets what is there now")
        await days.ready()
        #expect(days.known?.booked.isEmpty == true)
    }

    /// Red while what was cancelled in Your health was named on the display of a locked iPhone.
    @Test func aCancelledBookingOfYourHealthIsHiddenByTheLock() async throws {
        var leg = Leg(type: Leg.table, name: "Praxis Linde"); leg.cancelled = true
        _ = try folder(1, [("2027-03-17T11:30", leg)], kind: Folder.healthKind)
        app.lock.isOn = { true }
        #expect(app.folders.days.lost(try at("2027-02-01T12:00")).map(DayList.title) == ["A cancelled appointment"])
    }

    /// 60 folders with 2,000 entries. Before, each letter typed into the search worked all of it out twice.
    @Test func theMainThreadDoesNotWorkOutManyFolders() async throws {
        for n in 0..<60 { _ = try folder(n, [("2027-03-16T11:30", car)], fill: n < 20 ? 33 : 32) }
        try store.context.save()
        let days = app.folders.days, clock = ContinuousClock(), whole = clock.measure { _ = app.store.folders.map { FolderDay($0.id, .init(mails: $0.mailData, entries: $0.entryData, told: [], ended: [], looked: [:], cancels: [], hidden: false, zone: .current, day: Day(.now, .current))) } }
        await days.ready()
        let again = clock.measure { _ = app.folders.moments(all: true) }, drawn = clock.measure { _ = days.known?.booked.count }
        print("DAYS worked out \(whole), asked again \(again), drawn \(drawn)")
        #expect(days.known?.booked.count == 120)
        #expect(again < whole / 4, "what did not change is worked out again")
    }
}
