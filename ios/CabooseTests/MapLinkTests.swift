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
    @MainActor @Test func theApprovalSaysWhatOpens() throws {
        let t = try #require(Tools.named(MapLink.name))
        func asked(_ a: String) throws -> String { t.ask(try #require(Arguments(a))) }
        #expect(try asked(#"{"to":"Bern","by":"train"}"#) == "Show the way to Bern in Maps\nBy public transport" && t.usual == .ask)
        #expect(try asked(#"{"search":"pharmacy"}"#) == "Look for \"pharmacy\" in Maps")
    }
    @MainActor @Test func nothingToLookForIsSaid() async { await #expect(throws: ToolFault.self) { try await MapLink.open("", "walk", "") } }
}
