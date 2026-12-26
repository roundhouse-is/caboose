import Foundation
import Testing
@testable import Caboose

/// The end of a rental that a second mail or paper tells, from rental-end.json, which the Android app reads too.
@MainActor struct RentalEndTests {
    let doc: JSON, zone: TimeZone
    init() throws { doc = try vectors("rental-end"); zone = try #require(TimeZone(identifier: doc["zone"]?.text ?? "")) }
    private func s(_ j: JSON?, _ k: String) -> String { j?[k]?.word ?? "" }
    private func list(_ j: JSON?, _ k: String) -> [JSON] { j?[k]?.items ?? [] }

    private func mails(_ c: JSON) throws -> [FolderMail] {
        try list(c, "mails").map { o in
            var m = FolderMail(); m.id = o["id"]?.count ?? 0; m.box = 1; m.uid = m.id; m.sender = s(o, "sender"); m.name = s(o, "name"); m.subject = "Rental car"
            m.at = try #require(ISO8601DateFormatter().date(from: s(o, "at"))); m.text = s(o, "text"); m.place = .inside
            if o["paper"]?.flag == true { m.paper = .mail }
            return m
        }
    }

    private func entries(_ c: JSON, _ mails: [FolderMail]) throws -> [FolderEntry] {
        var read: [FolderEntry] = []
        if let stored = c["stored"]?.items {
            read = stored.map { o in var e = vectorEntry(o); e.doubt = o["doubt"]?.text.flatMap(FolderEntry.Doubt.init); e.at = mails.first { $0.id == e.mail }?.at ?? e.at; return e }
        } else {
            for (o, m) in zip(list(c, "mails"), mails) {
                read += try #require(FolderRead.parsed(JSON.obj(("entries", .array(list(o, "entries")))).encoded, [.init(mail: m, text: m.text)], zone: zone))
            }
            read = read.enumerated().map { i, e in var e = e; e.id = i + 1; return e }
        }
        if let said = c["answer"] {
            read = read.map { e in
                guard e.id == said["entry"]?.count, var l = Leg.of(e) else { return e }
                var e = e
                l.part = s(said, "part"); e.plan = l.text; e.confirmed = true
                return e
            }
        }
        return FolderState.settle(read, mails, zone: zone)
    }

    @Test func aRentalToldTwiceIsOne() throws {
        let cases = list(doc, "cases")
        #expect(cases.count == 25)
        for c in cases {
            let id = s(c, "id"), all = try mails(c), state = FolderState(all, try entries(c, all), zone: zone), x = c["expect"]
            let t = try #require(FolderTrip.of(state, zone, least: 1), "\(id)"), now = try #require(When.date(s(c, "now"), zone: zone))
            #expect(t.stops.sorted { $0.start < $1.start }.map { [$0.start, $0.leg.end, "\($0.doubtful)"] } == list(x, "rentals").map { [s($0, "start"), s($0, "end"), "\($0["doubtful"]?.flag ?? false)"] }, "\(id)")
            #expect(t.next(now).map(\.words) == list(x, "next").compactMap(\.text), "\(id)")
            #expect(state.rentalAsks.map { ["\($0.entry.id)", "\($0.rental.id)", $0.line] } == list(x, "asks").map { ["\($0["entry"]?.count ?? 0)", "\($0["rental"]?.count ?? 0)", s($0, "line")] }, "\(id)")
            let terms = AgreementTerms.of(state.given, mails: all, zone: zone)
            for k in list(c, "cards") {
                let entry = k["entry"]?.count ?? 0, b = BookingNow.of(entry, s(k, "start"), state, terms, try #require(When.date(s(k, "now"), zone: zone)))
                let compare = state.given.filter { b?.card.sources.contains($0.id) == true }.lazy.compactMap { BookingCompare.of($0, state) }.first?.lines.first ?? ""
                #expect([b?.card.title ?? "", b?.card.day.iso ?? "", b?.card.time ?? "", compare] == [s(k, "title"), s(k, "day"), s(k, "time"), s(k, "compare")], "\(id), card \(entry)")
                #expect((b?.moved ?? false) == (k["moved"]?.flag ?? false), "\(id), card \(entry)")
                #expect((b == nil && state.rentalAsks.contains { $0.entry.id == entry }) == (k["asks"]?.flag ?? false), "\(id), card \(entry)")
            }
            let ones = Ahead.of(state, zone)
            for l in list(c, "notices") {
                let at = try #require(When.date(s(l, "now"), zone: zone)), day = Day(at, zone).plus(days: 1)
                func told(_ k: String, _ got: Ahead.Say?) { if let w = l[k]?.items { #expect([got?.title, got?.text, got?.locked].compactMap(\.self) == w.compactMap(\.text), "\(id) \(k)") } }
                told("evening", Ahead.eveningOf(ones, day, zone)); told("go", Ahead.go(ones, at, zone))
            }
        }
    }

    /// A planned stop at the desk of the rental, at the time of its return: no car, no doubt, no question, nothing to compare.
    @Test func aPlannedStopIsNeverARental() throws {
        var stop = vectorEntry(try #require(doc["stop"]))
        stop.fix = .mine
        #expect(TripStops.of([stop]).count == 1)
        for c in list(doc, "cases") {
            let id = s(c, "id"), all = try mails(c), own = try entries(c, all)
            let a = FolderState(all, own, zone: zone), b = FolderState(all, FolderState.settle(own + [stop], all, zone: zone), zone: zone)
            #expect(a.given == b.given, "\(id)")
            #expect(a.dayTrip?.stops.map { [$0.start, $0.leg.end, "\($0.doubtful)"] } == b.dayTrip?.stops.map { [$0.start, $0.leg.end, "\($0.doubtful)"] }, "\(id)")
            #expect(a.rentalAsks.map(\.line) == b.rentalAsks.map(\.line) && a.rentalEnds.map(\.times) == b.rentalEnds.map(\.times), "\(id)")
            #expect(BookingCompare.of(stop, b) == nil, "\(id)")
        }
    }

    @Test func theAnswerIsKeptInTheText() throws {
        let l = Leg(type: Leg.car, name: "Kestrel Cars", part: Leg.partEnd)
        #expect(Leg(text: l.text) == l)
    }
}
