import Foundation
import Testing
@testable import Caboose

/// The kinds in trips.json, which the Android app reads too.
struct TripKindTests {
    let cases: [JSON]
    init() throws { cases = try #require(try vectors("trips")["kinds"]?.items) }
    func s(_ j: JSON?, _ k: String) -> String { j?[k]?.word ?? "" }
    let today = Day("2026-12-20")!

    @Test func eachKindIsWhatTheCaseSays() async throws {
        #expect(cases.count >= 5)
        for c in cases {
            let places = Set((c["places"]?.items ?? []).compactMap(\.word))
            let place = await TripKind.place(s(c, "line"), said: s(c, "said")) { places.contains($0) }
            let kind = TripKind.of(kind: s(c, "kind"), tapped: c["tapped"]?.flag ?? false, not: c["not"]?.flag ?? false, line: s(c, "line"),
                                   place: place, travel: c["travel"]?.double, held: c["held"]?.count ?? 0, today: today)
            #expect(kind == s(c["expect"], "kind"), "\(s(c, "id"))")
            #expect((place ?? "") == s(c["expect"], "place"), "\(s(c, "id"))")
        }
    }

    /// Red while an appointment typed by hand and the day of a letter made a trip page.
    @Test func appointmentsOfThePersonMakeNoTrip() {
        let zone = TimeZone(identifier: "UTC")!
        func day(_ id: Int, _ type: String, letter: Bool = false) -> FolderEntry {
            var leg = Leg(); leg.type = type; leg.name = "Pick up Harold"; leg.from = TripSpot(name: "Berlin Hauptbahnhof")
            return FolderEntry(id: id, kind: .plan, words: "Pick up Harold", value: "2027-01-1\(id)T14:00", quote: "Pick up Harold", mail: letter ? -1 : 0, at: Date(timeIntervalSince1970: Double(id)), plan: leg.text)
        }
        func trip(_ l: FolderEntry..., least: Int = 2) -> FolderTrip? { FolderTrip.of(FolderState([], l, zone: zone), zone, least: least) }
        let hand = day(1, Leg.other)
        #expect(trip(hand, day(2, Leg.other, letter: true)) == nil && trip(hand, day(2, Leg.event)) == nil)
        #expect(trip(day(2, Leg.other, letter: true), day(3, Leg.table, letter: true)) != nil, "two that were booked")
        for way in ["train", Leg.stay, Leg.car] { #expect(trip(hand, day(2, way)) != nil, "\(way)") }
        #expect(trip(hand, least: 1)?.stops.count == 1, "its day still counts")
    }

    @Test func aPlaceMustStandInTheLineSignBySign() {
        #expect(TripKind.stands("Selvhaven Trip December 2026", "selvhaven"))
        #expect(!TripKind.stands("Selvhavens Trip", "Selvhaven"))
        #expect(!TripKind.stands("My holiday", "Selvhaven"))
    }

    @Test func theCandidatesLeaveOutDatesAndNumbers() {
        #expect(TripKind.candidates("Selvhaven Trip December 2026") == ["Selvhaven Trip", "Selvhaven", "Trip"])
    }

    @Test func aStopThatLeavesBeforeItArrivesIsRefused() throws {
        let stops = try #require(try vectors("trips")["stops"]?.items)
        #expect(stops.count >= 8)
        for c in stops { #expect((TripKind.stopFault(from: s(c, "from"), to: s(c, "to")) ?? "") == s(c, "expect"), "\(s(c, "id"))") }
    }
}
