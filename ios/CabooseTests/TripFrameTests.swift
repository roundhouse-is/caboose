import Foundation
import Testing
@testable import Caboose

/// The frames in trips.json, which the Android app reads too.
struct TripFrameTests {
    let cases: [JSON]
    init() throws { cases = try #require(try vectors("trips")["frames"]?.items) }
    func s(_ j: JSON?, _ k: String) -> String { j?[k]?.word ?? "" }
    func all(_ j: JSON?, _ k: String) -> [String] { (j?[k]?.items ?? []).compactMap(\.word) }
    func stated(_ c: JSON) throws -> TripData { try JSONDecoder().decode(TripData.self, from: Data((c["stated"]?.encoded ?? "{}").utf8)) }
    func bookings(_ c: JSON) -> [TripBooking] {
        (c["bookings"]?.items ?? []).map { b in TripBooking(id: b["id"]?.count ?? 0, leg: Leg(text: b["leg"]?.encoded ?? "") ?? Leg(), start: s(b, "start"), mail: Day(s(b, "mail"))) }
    }
    func frame(_ c: JSON, _ data: TripData? = nil) throws -> TripFrame {
        let events = (c["calendar"]?.items ?? []).compactMap { e in Day(s(e, "from")).flatMap { a in Day(s(e, "to")).map { TripEvent(title: s(e, "title"), from: a, to: $0, place: s(e, "place"), whole: e["whole"]?.flag ?? true) } } }
        return TripFrame.of(try data ?? stated(c), bookings(c), line: s(c, "line"), calendar: events, today: try #require(Day(s(c, "today"))), me: s(c, "me"))
    }

    @Test func eachFrameIsWhatTheCaseSays() throws {
        #expect(cases.count >= 10)
        for c in cases {
            let id = s(c, "id"), w = c["expect"], f = try frame(c)
            let want = (w?["stops"]?.items ?? []).map { t in [s(t, "place"), s(t, "from"), s(t, "to"), s(t, "source"), all(t, "bookings").joined(separator: ","), s(t, "cancelled")] }
            let got = f.stops.map { t in [t.place, t.from?.iso ?? "", t.to?.iso ?? "", t.source, t.bookings.map(String.init).joined(separator: ","), String(t.cancelled)] }
            #expect(want == got, "\(id)")
            #expect(s(w, "first") == (f.first?.iso ?? ""), "\(id) first")
            #expect(s(w, "last") == (f.last?.iso ?? ""), "\(id) last")
            #expect((w?["month"]?.flag ?? false) == f.month, "\(id) month")
            #expect(s(w, "days") == f.days, "\(id) days")
            #expect(s(w, "places") == f.places, "\(id) places")
            #expect(s(w, "when") == f.spoken, "\(id) when")
            #expect(s(w, "line") == f.line, "\(id) line")
            #expect(all(w, "who") == f.who, "\(id) who")
            if w?["whoLine"] != nil { #expect(s(w, "whoLine") == f.whoLine, "\(id) whoLine") }
            #expect((w?["compare"]?.items ?? []).map { [s($0, "day"), s($0, "words")] } == f.compare.map { [$0.day.iso, $0.words] }, "\(id) compare")
            #expect(all(w, "asks") == f.asks.map(\.words), "\(id) asks")
            #expect(all(w, "added") == f.added(try stated(c)).map(\.words), "\(id) added")
        }
    }

    @Test func aQuestionThePersonAnsweredComesNoMore() throws {
        let c = try #require(cases.first { s($0, "id") == "the-persons-days-and-a-later-booking" })
        let ask = try #require(try frame(c).asks.first)
        #expect(ask.day == Day("2027-01-01") && ask.end)
        var d = try stated(c); d.hidden = [ask.key]
        #expect(try frame(c, d).asks.isEmpty)
    }

    @Test func whatThePersonSetIsKeptAsText() throws {
        let d = TripData(stops: [TripStated(place: "Selvhaven", from: "2026-12-23", to: "2026-12-26", source: TripStated.mine)], from: "2026-12-23", to: "2026-12-30", who: ["Mia Berg"])
        #expect(TripData.of(d.text) == d)
        #expect(TripData().text == "")
        #expect(TripData.of("not json") == TripData())
        // Android writes the same keys, so a backup carries it either way.
        #expect(TripData.of(#"{"stops":[{"place":"Kornmark","source":"line"}],"seen":["Kornmark"]}"#).stops.first?.source == TripStated.line)
    }

    @Test func aTownComesFromTheAddressOrTheName() {
        #expect(TripFrame.town(TripSpot(name: "Hotel Brygga", address: "Strandgata 2, 8802 Selvhaven, Norland")) == "Selvhaven")
        #expect(TripFrame.town(TripSpot(name: "Pension Lind", address: "Lindveien 4, Kornmark")) == "Kornmark")
        #expect(TripFrame.town(TripSpot(name: "Selvhaven Airport", code: "SLV")) == "Selvhaven")
        #expect(TripFrame.town(TripSpot(name: "Tindvik")) == "Tindvik")
        #expect(TripFrame.town(TripSpot(code: "SLV")) == "SLV")
    }
}
