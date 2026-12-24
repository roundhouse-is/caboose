import Foundation
import Testing
@testable import Caboose

/// When to leave: start, way, estimate, margin and the time of the notice, in leave.json, which the Android app reads too.
struct LeaveTests {
    private func s(_ o: JSON, _ k: String) -> String { o[k]?.text ?? "" }

    @Test func eachLookSaysWhenToLeave() throws {
        let cases = try #require(try vectors("leave")["cases"]?.items)
        #expect(cases.count == 44)
        for c in cases {
            let zone = try #require(TimeZone(identifier: s(c, "zone")))
            func at(_ t: String) throws -> Date { try #require(When.date(t, zone: zone)) }
            let ones = Ahead.of(FolderState([], (c["entries"]?.items ?? []).map(vectorEntry), zone: zone), zone).map { o in var o = o; o.hidden = o.card.legType == s(c, "lock"); return o }
            func one(_ l: [Ahead.One], _ k: String) throws -> Ahead.One {
                let parts = k.split(separator: "#"), hits = l.filter { "\($0.card.legType):\($0.card.role)" == parts[0] }, n = parts.count > 1 ? Int(parts[1]) ?? 0 : 0
                return try #require(hits.indices.contains(n) ? hits[n] : nil, "\(s(c, "id")) \(k)")
            }
            var k = Leave.Known(last: Leave.By(rawValue: s(c, "last")))
            for f in c["spots"]?.fields ?? [] { let p = (f.value.text ?? "").split(separator: ",").compactMap { Double($0) }; k.spots[f.key] = Spot(lat: p[0], lon: p[1]) }
            // On the iPhone a booking of a mail has no position of its own: the address lookup of iOS gives it.
            for p in (c["entries"]?.items ?? []).compactMap({ $0["plan"] }).flatMap({ [$0["from"], $0["to"]] }).compactMap(\.self) { if let a = p["address"]?.text, let lat = p["lat"]?.double, let lon = p["lon"]?.double { k.spots[a] = Spot(lat: lat, lon: lon) } }
            if let h = c["here"] { k.here = .init(spot: Spot(lat: h["lat"]?.double ?? 0, lon: h["lon"]?.double ?? 0), within: h["within"]?.double ?? 0, read: try at(s(h, "read"))) }
            if let w = c["kept"] {
                let o = try one(ones, s(w, "of")), by = Leave.By(rawValue: s(w, "by"))
                let answer = w["minutes"]?.count.flatMap { m in by.map { Leave.Answer(by: $0, minutes: m, before: w["before"]?.count ?? 0, from: s(w, "from")) } }.map { a in var a = a; a.read = s(w, "asked").isEmpty ? nil : try? at(s(w, "asked")); return a }
                k.kept[Leave.id(o, try #require(Leave.to(o.card, k)))] = .init(until: .distantFuture, answer: answer, read: s(w, "read").isEmpty ? nil : try at(s(w, "read")), far: w["far"]?.count ?? 0, by: by)
            }
            for l in c["looks"]?.items ?? [] {
                let now = try at(s(l, "now")), all = Leave.fill(ones, k, now, zone), o = try one(all, s(l, "of")), name = "\(s(c, "id")) \(s(l, "now"))"
                #expect(o.plan.map { Leave.leave($0, zone) } == l["leave"]?.text, "\(name): \(o.plan.debugDescription)")
                #expect(o.plan.map { Leave.way($0, zone, now) } == l["way"]?.text, "\(name)")
                #expect(Leave.stuck(o, all, k, now, zone)?.words == l["stuck"]?.text, "\(name)")
                #expect(Moment(o.alert, zone).iso == s(l, "alert"), "\(name)")
                #expect(o.alert <= o.card.at - o.card.lead, "\(name): never later than without a way")
                #expect(Ahead.go(all, now, zone).map { [$0.title, $0.text, $0.locked, $0.leave].joined(separator: " | ") } == l["go"]?.text, "\(name): \(Ahead.go(all, now, zone)?.title ?? "none") | \(Ahead.go(all, now, zone)?.text ?? "")")
            }
        }
    }

    /// Of 20 ways between public places none takes longer than the estimate.
    @Test func theEstimateIsNeverShortOfAKnownWay() throws {
        let known = try #require(try vectors("leave")["known"]?.items)
        #expect(known.count == 20)
        for w in known {
            let m = try #require(w["minutes"]?.count), e = Leave.estimate(try #require(w["metres"]?.double), try #require(Leave.By(rawValue: s(w, "by"))))
            #expect(e >= m && e <= 3 * m, "\(s(w, "from")) to \(s(w, "to")): \(m) min, estimate \(e)")
        }
    }

    /// iOS shows a notice without Caboose, so a position that is too old by then is not in it.
    @Test func aNoticeOfLaterIsWorkedOutForItsTime() throws {
        let zone = try #require(TimeZone(identifier: "Europe/Berlin")), desk = TripSpot(name: "Kestrel Cars", address: "4 Harbour Road", zone: "Europe/Berlin")
        var e = FolderEntry(id: 1, kind: .plan, words: "Rental car", value: "2026-03-17T17:00", quote: "x", mail: 1, at: .now); e.plan = Leg(type: Leg.car, name: "Kestrel Cars", from: desk).text
        let all = Ahead.of(FolderState([], [e], zone: zone), zone), read = try #require(When.date("2026-03-17T09:00", zone: zone)), one = try #require(all.first)
        let k = Leave.Known(spots: ["4 Harbour Road": Spot(lat: 54.32, lon: 10.14)], kept: [Leave.id(one, Spot(lat: 54.32, lon: 10.14)): .init(until: .distantFuture, read: read, far: 6_700)], here: .init(spot: Spot(lat: 54.38, lon: 10.14), within: 10, read: read))
        #expect(Leave.fill(all, k, read, zone).first?.plan?.start.kind == .here)
        let later = try #require(Leave.fill(all, k, read, zone, later: true).first)
        #expect(later.plan == nil && later.alert == one.alert)
    }
}
