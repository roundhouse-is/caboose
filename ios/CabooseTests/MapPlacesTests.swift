import Foundation
import Testing
@testable import Caboose

private final class MapPlacesBundle {}

/// What a shared map link says, by the cases that both apps share.
struct MapPlacesTests {
    @Test func aLinkGivesTheNameTheAddressAndThePoint() async throws {
        let url = try #require(Bundle(for: MapPlacesBundle.self).url(forResource: "map-links", withExtension: "json"))
        let all = try #require(JSON.parse(String(contentsOf: url, encoding: .utf8))?["links"]?.items)
        #expect(all.count > 20)
        for c in all {
            let hops = c["hops"], at = c["at"]?.items?.compactMap { Double($0.encoded) }
            let want = c["none"] != nil ? nil : MapPlaces.Found(name: c["name"]?.text ?? "", address: c["address"]?.text ?? "", spot: at.map { Spot(lat: $0[0], lon: $0[1]) })
            #expect(await MapPlaces.find(c["url"]?.text ?? "", next: { hops?[$0]?.text }) == want, "\(c["say"]?.text ?? "")")
        }
    }

    @Test func aLinkAsThePlaceOfAnEventBecomesItsWords() async throws {
        let url = try #require(Bundle(for: MapPlacesBundle.self).url(forResource: "map-links", withExtension: "json"))
        let first = try #require(JSON.parse(String(contentsOf: url, encoding: .utf8))?["links"]?.items?.first), hops = first["hops"]
        func call(_ l: String...) -> JSON { .obj(("events", .array(l.map { .obj(("title", .string("Coffee")), ("location", .string($0))) }))) }
        let got = await MapPlaces.named(call(first["url"]?.text ?? "", "geo:52.51627,13.3777", "Room 4", "https://meet.example/abc"), next: { hops?[$0]?.text }, near: { _ in Place(line: "Hafenstraße 3, Kornmark", area: "Kornmark") })
        #expect(got == call("Café Müller, Straße am Markt 5, 31785 Kornmark", "Hafenstraße 3, Kornmark", "Room 4", "https://meet.example/abc"))
        #expect(await MapPlaces.named(call("geo:52.51627,13.3777"), near: { _ in nil }) == call("geo:52.51627,13.3777"), "what says no place stays")
    }

    @Test func aBarePointGetsTheNearestAddress() async throws {
        let p = try #require(await MapPlaces.page("geo:52.51627,13.3777", near: { _ in Place(line: "Hafenstraße 3, Kornmark", area: "Kornmark") }))
        #expect(p.text == "This link is a place on a map.\nNearest address: Hafenstraße 3, Kornmark\nPoint: 52.51627, 13.37770" && p.title == "Hafenstraße 3, Kornmark")
    }
}
