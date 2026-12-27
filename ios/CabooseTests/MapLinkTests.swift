import Foundation
import Testing
@testable import Caboose

struct MapLinkTests {
    @Test func anAddressHoldsTheGoalAndNotThePerson() {
        func way(_ to: String, _ by: String) -> String? { MapLink.directions(to, by)?.absoluteString }
        #expect(way("Bern & Co", "walk") == "https://maps.apple.com/directions?destination=Bern%20%26%20Co&mode=walking")
        #expect(way("Bern", "teleport") == "https://maps.apple.com/directions?destination=Bern")
        #expect(way("47.3769, 8.5417", "Bike") == "https://maps.apple.com/directions?destination=47.3769,%208.5417&mode=cycling")
        #expect(["bus", "car", ""].map(MapLink.by) == [.transit, .driving, nil])
        #expect(MapLink.search("café + bar")?.absoluteString == "https://maps.apple.com/search?query=caf%C3%A9%20%2B%20bar")
    }
    /// The app the person chose in iOS, else Google Maps, else Apple Maps, and the page only when none of them is there.
    @Test func everyMapOpensInThePersonsOwnApp() throws {
        func opened(_ u: URL?, _ there: [String]) throws -> String { MapLink.app(try #require(u)) { there.contains($0.scheme ?? "") }.absoluteString }
        let map = MapLink.search("Bergen airport BGO"), way = MapLink.directions("Kai 4, Bergen", "transit"), stops = MapLink.route(["Kai 4", "Torg 1", "Museum"], from: "Hotel", "walk"), page = "https://maps.apple.com/search?query=Bergen%20airport%20BGO"
        #expect(try opened(map, ["geo-navigation", "comgooglemaps", "maps"]) == "geo-navigation:///place?address=Bergen%20airport%20BGO")
        #expect(try opened(map, ["comgooglemaps", "maps"]) == "comgooglemaps://?q=Bergen%20airport%20BGO")
        #expect(try opened(map, ["maps"]) == "maps://?q=Bergen%20airport%20BGO")
        #expect(try opened(map, []) == page)
        #expect(try opened(way, ["geo-navigation"]) == "geo-navigation:///directions?destination=Kai%204,%20Bergen")
        #expect(try opened(way, ["comgooglemaps", "maps"]) == "comgooglemaps://?daddr=Kai%204,%20Bergen&directionsmode=transit")
        #expect(try opened(way, ["maps"]) == "maps://?daddr=Kai%204,%20Bergen&dirflg=r")
        #expect(try opened(stops, ["geo-navigation"]) == "geo-navigation:///directions?source=Hotel&waypoint=Kai%204&waypoint=Torg%201&destination=Museum")
        #expect(try opened(stops, ["comgooglemaps", "maps"]) == "https://www.google.com/maps/dir/?api=1&origin=Hotel&destination=Museum&waypoints=Kai%204%7CTorg%201&travelmode=walking")
        #expect(try opened(stops, ["maps"]) == stops?.absoluteString)
        #expect(try opened(URL(string: "tel:12"), ["geo-navigation"]) == "tel:12")
    }
    @MainActor @Test func theApprovalSaysWhatOpens() throws {
        let t = try #require(Tools.named(MapLink.name))
        func asked(_ a: String) throws -> String { t.ask(try #require(Arguments(a))) }
        #expect(try asked(#"{"to":"Bern","by":"train"}"#) == "Show the way to Bern in Maps\nBy public transport" && t.usual == .ask)
        #expect(try asked(#"{"search":"pharmacy"}"#) == "Look for \"pharmacy\" in Maps")
    }
    @MainActor @Test func nothingToLookForIsSaid() async { await #expect(throws: ToolFault.self) { try await MapLink.open("", "walk", "") } }
}
