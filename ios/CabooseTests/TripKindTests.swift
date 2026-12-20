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

    @Test func aPlaceMustStandInTheLineSignBySign() {
        #expect(TripKind.stands("Selvhaven Trip December 2026", "selvhaven"))
        #expect(!TripKind.stands("Selvhavens Trip", "Selvhaven"))
        #expect(!TripKind.stands("My holiday", "Selvhaven"))
    }

    @Test func theCandidatesLeaveOutDatesAndNumbers() {
        #expect(TripKind.candidates("Selvhaven Trip December 2026") == ["Selvhaven Trip", "Selvhaven", "Trip"])
    }

    @Test func aStopThatLeavesBeforeItArrivesIsRefused() {
        #expect(TripKind.stopFault(from: "2026-12-23", to: "2026-12-20") != nil)
        #expect(TripKind.stopFault(from: "2026-12-23", to: "2026-12-23") == nil)
        #expect(TripKind.stopFault(from: "2026-12-23", to: "2026-12-26") == nil)
        #expect(TripKind.stopFault(from: "", to: "2026-12-20") == nil)
        #expect(TripKind.stopFault(from: "2026-12-23", to: "") == nil)
    }
}
