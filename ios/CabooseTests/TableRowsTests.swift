import Foundation
import Testing
@testable import Caboose

/// A rail table read from an invented paper: its times belong to their own rows.
@MainActor struct TableRowsTests {
    let zone = TimeZone(identifier: "Europe/Berlin")!
    let table = "Harrowmere Hbf 17.12. ab 23:17 14 ICE 592\nBerlin Hbf 18.12. an 00:31 5"
    func date(_ s: String) -> Date { When.date(s) ?? .distantPast }

    func paper(_ text: String? = nil) -> FolderMail {
        var p = FolderMail()
        p.id = 1; p.subject = "Rail reservation.pdf"; p.at = date("2026-12-01T12:00:00+01:00"); p.text = text ?? table
        p.place = .inside; p.read = true; p.readAt = Date(milliseconds: 1); p.paper = .shared; p.byPerson = true; p.filed = Date(milliseconds: 1)
        return p
    }

    func parsed(_ m: FolderMail, start: String, end: String = "", from: String = "Harrowmere Hbf", to: String = "Berlin Hbf", quote: String? = nil) -> FolderEntry? {
        var fields: [JSON.Field] = [.init("mail", .string("1")), .init("kind", .string("plan")), .init("type", .string("train")), .init("start", .string(start))]
        if !end.isEmpty { fields.append(.init("until", .string(end))) }
        fields += [.init("from", .string(from)), .init("to", .string(to)), .init("number", .string("ICE 592")), .init("quote", .string(quote ?? table)), .init("words", .string("Train"))]
        let raw = JSON.obj(("entries", .array([.object(fields)]))).encoded
        return FolderRead.parsed(raw, [.init(mail: m, text: m.text)], zone: zone)?.first
    }

    @Test func aTableKeepsTheDepartureOfTheFirstStopAndTheArrivalOfTheLast() throws {
        let e = try #require(parsed(paper(), start: "2026-12-17T23:17", end: "2026-12-18T00:31", quote: "Harrowmere Hbf 17.12. ab 23:17 14 ICE 592"))
        let l = try #require(Leg.of(e))
        #expect(e.doubt == nil && e.value == "2026-12-17T23:17" && l.end == "2026-12-18T00:31" && l.from.name == "Harrowmere Hbf" && l.to.name == "Berlin Hbf")
    }

    @Test func theArrivalTimeNeverBecomesTheDeparture() throws {
        let e = try #require(parsed(paper(), start: "2026-12-18T00:31", end: "2026-12-18T00:31"))
        #expect(e.doubt == .compare && e.value == "2026-12-18" && FolderCheck.time(e.value) == nil)
        let trip = try #require(FolderTrip.of(FolderState([paper()], [e], zone: zone), zone, least: 1), "shown as doubtful in the folder, never vanished")
        #expect(trip.stops.first?.entry.sure == false)
    }

    @Test func aTimeIsNeverPairedWithAStationFromAnotherRow() throws {
        let e = try #require(parsed(paper(), start: "2026-12-17T23:17", end: "2026-12-17T23:17"))
        let leg = try #require(Leg.of(e))
        #expect(e.doubt == .compare && FolderCheck.time(leg.end) == nil, "the departure time is no arrival")
    }

    @Test func aRowWithTwoUnmarkedTimesLeavesTheTimeOutAndAsks() throws {
        let text = "Harrowmere Hbf 17.12. 23:17 00:31 ICE 592\nBerlin Hbf 18.12. 00:31 23:17 5"
        let e = try #require(parsed(paper(text), start: "2026-12-17T23:17", end: "2026-12-18T00:31", quote: text))
        let leg = try #require(Leg.of(e))
        #expect(e.doubt == .compare && FolderCheck.time(e.value) == nil && FolderCheck.time(leg.end) == nil)
    }
}
