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

    func row(_ c: JSON) -> FolderMail {
        let at = When.date(s(c, "at")) ?? .distantPast
        var m: FolderMail
        if b(c, "added") { m = FolderPapers.added(.camera, "Screenshot", nil, now: at, text: s(c, "text")) } else {
            m = FolderMail(); m.box = 1; m.uid = 1; m.sender = "trips@nordvind.example"; m.name = "Nordvind Air"; m.subject = "Your booking"; m.at = at; m.text = s(c, "text"); m.place = .inside; m.read = true
        }
        m.id = 1
        return m
    }
    @Test func aPaperGoesInWithTheDayItWasAddedAndNoOtherDay() {
        for c in list(doc, "papers") {
            let r = row(c), text = FolderRead.input("Trip", [.init(mail: r, text: r.text)], zone: zone)
            let head = text.components(separatedBy: "\n").prefix { $0 != "---" }
            #expect(head.contains(s(c, "header")), "\(s(c, "id")): \(head)")
            #expect(head.contains { $0.hasPrefix("date: ") } == !b(c, "added"), "\(s(c, "id"))")
        }
        #expect(FolderRead.entries("English").contains("The day on which the person added a paper is never the day of a booking, a journey or a stay."))
    }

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
