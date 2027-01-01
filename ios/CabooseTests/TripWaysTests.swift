import Foundation
import Testing
@testable import Caboose

/// Every train of a paper with a way out and a way back stays in the folder, from trip-ways.json, which the Android app reads too.
@MainActor struct TripWaysTests {
    private func s(_ j: JSON?, _ k: String) -> String { j?[k]?.word ?? "" }

    @Test func noTrainIsLost() throws {
        let doc = try vectors("trip-ways"), zone = try #require(TimeZone(identifier: s(doc, "zone"))), cases = doc["cases"]?.items ?? []
        #expect(cases.count == 10)
        for c in cases {
            for turn in c["orders"]?.flag == true ? [false, true] : [false] {
                let rows = c["mails"]?.items ?? [], days = rows.compactMap { ISO8601DateFormatter().date(from: s($0, "at")) }, at = turn ? days.reversed() : days
                var read: [FolderEntry] = [], mails: [FolderMail] = []
                for (i, o) in rows.enumerated() {
                    var m = FolderMail(); m.id = o["id"]?.count ?? 0; m.box = 1; m.uid = i + 1; m.sender = "post@rail.example"; m.name = "Beispielbahn"; m.subject = "Ticket"
                    m.at = at[i]; m.text = s(o, "text"); m.place = .inside
                    if o["paper"]?.flag == true { m.paper = .mail }
                    mails.append(m)
                    read += try #require(FolderRead.parsed(JSON.obj(("entries", .array(o["entries"]?.items ?? []))).encoded, [.init(mail: m, text: m.text)], zone: zone))
                }
                read = read.enumerated().map { i, e in var e = e; e.id = i + 1; return e }
                let state = FolderState(mails, FolderState.settle(Leg.once(read), mails, zone: zone), zone: zone), x = c["expect"], name = s(c, "id") + (turn ? ", turned" : "")
                let trip = try #require(FolderTrip.of(state, zone, least: 1), "\(name)"), now = try #require(When.date(s(c, "now"), zone: zone))
                let got = trip.stops.sorted { $0.start < $1.start }.map { "\($0.start) \($0.leg.from.name) \($0.leg.to.name)" + ($0.doubtful ? " ?" : "") }
                #expect(got == x?["trains"]?.items?.compactMap(\.text), "\(name)")
                #expect(trip.next(now).first?.words == s(x, "next"), "\(name)")
            }
        }
    }
}
