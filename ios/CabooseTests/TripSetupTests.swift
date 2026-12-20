import Foundation
import Testing
@testable import Caboose

/// The setup cases in trips.json, which the Android app reads too: the steps of a new trip and the card after the first look.
struct TripSetupTests {
    let doc: JSON
    init() throws { doc = try vectors("trips") }
    func s(_ j: JSON?, _ k: String) -> String { j?[k]?.word ?? "" }

    @Test func theLastButtonSaysWhatItDoes() {
        #expect(TripSetup.go(mail: true) == "Find my bookings")
        #expect(TripSetup.go(mail: false) == "Make the folder")
    }

    @Test func eachCardIsWhatTheCaseSays() throws {
        let cases = try #require(doc["setup"]?.items)
        #expect(cases.count >= 8)
        for c in cases {
            let id = s(c, "id")
            let data = try JSONDecoder().decode(TripData.self, from: Data((c["stated"]?.encoded ?? "{}").utf8))
            let bookings = (c["bookings"]?.items ?? []).map { b in TripBooking(id: b["id"]?.count ?? 0, leg: Leg(text: b["leg"]?.encoded ?? "") ?? Leg(), start: s(b, "start"), mail: Day(s(b, "mail"))) }
            let frame = TripFrame.of(data, bookings, line: s(c, "line"), calendar: [], today: try #require(Day(s(c, "today"))))
            let card = TripSetup.card(data, frame, looked: c["looked"]?.flag ?? false)
            let kind: String, words: String
            switch card {
            case nil: kind = "none"; words = ""
            case .when?: kind = "when"; words = ""
            case .known(let w)?: kind = "known"; words = w
            }
            #expect(kind == s(c["expect"], "card"), "\(id) card")
            #expect(words == s(c["expect"], "words"), "\(id) words")
        }
    }

    @Test func aPlaceInTheLineSavesAStep() throws {
        for c in try #require(doc["steps"]?.items) { #expect(TripSetup.steps(s(c, "place")) == c["expect"]?.count, "\(s(c, "id"))") }
    }

    @Test func notSureYetAndItsOneReturnAreKept() {
        let d = TripData(calendar: true, unsure: true, returned: true)
        #expect(TripData.of(d.text) == d)
        #expect(TripData(stops: [TripStated(place: "Selvhaven")]).text.contains("calendar") == false)
    }
}
