import Foundation
import Testing
@testable import Caboose

/// Bookings read from a paper or a mail, the papers, terminals and doubts of trips.json, which the Android app reads too.
struct TripPapersTests {
    let doc: JSON, zone = TimeZone(identifier: "Europe/Berlin")!
    init() throws { doc = try #require(try vectors("trips")) }
    func s(_ j: JSON?, _ k: String) -> String { j?[k]?.text ?? "" }
    func b(_ j: JSON?, _ k: String) -> Bool { j?[k]?.flag ?? false }
    func list(_ j: JSON?, _ k: String) -> [JSON] { j?[k]?.items ?? [] }

    @Test func aTerminalIsReadWithoutItsWord() throws {
        for pair in doc["terminals"]?.items ?? [] {
            let written = pair.items?[0].text ?? "", want = pair.items?[1].text ?? ""
            var e = FolderEntry(kind: .plan, quote: "", mail: 1, at: .now)
            e.plan = Leg(type: Leg.flight, from: TripSpot(name: "Kornmark", terminal: written)).text
            let leg = try #require(Leg.of(e))
            #expect(leg.from.terminal == want, "\(written)")
            if !want.isEmpty { #expect(leg.line("2026-12-21T11:15").contains("terminal \(want)"), "\(leg.line("2026-12-21T11:15"))") }
        }
    }
}
