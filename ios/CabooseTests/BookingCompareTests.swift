import Foundation
import Testing
@testable import Caboose

/// What of a booking does not agree with its paper, from booking-compare.json, which the Android app reads too.
@MainActor struct BookingCompareTests {
    private func s(_ j: JSON?, _ k: String) -> String { j?[k]?.word ?? "" }

    @Test func bothValuesStandThereWithTheirSourceAndAChoice() throws {
        let doc = try vectors("booking-compare"), zone = try #require(TimeZone(identifier: s(doc, "zone"))), cases = doc["cases"]?.items ?? []
        #expect(cases.count == 11)
        for c in cases {
            let id = s(c, "id")
            let mails = try (c["mails"]?.items ?? []).map { o in
                var m = FolderMail(); m.id = o["id"]?.count ?? 0; m.box = 1; m.uid = m.id; m.sender = "post@nordbahn.example"; m.name = s(o, "name"); m.subject = s(o, "subject")
                m.at = try #require(ISO8601DateFormatter().date(from: s(o, "at"))); m.text = s(o, "text"); m.place = .inside
                if o["paper"]?.flag == true { m.paper = .mail }
                return m
            }
            let row = try #require(c["entry"])
            var e = vectorEntry(row)
            e.doubt = row["doubt"]?.text.flatMap(FolderEntry.Doubt.init); e.at = mails[0].at
            let state = FolderState(mails, [e], zone: zone), note = BookingCompare.of(try #require(state.planEntries.first), state)
            guard let x = c["expect"], x.fields != nil else { #expect(note == nil, "\(id)"); continue }
            #expect(note?.lines == x["lines"]?.items?.compactMap(\.text), "\(id) lines")
            #expect(note?.line == s(x, "line"), "\(id) line")
            let want = x["choices"]?.items ?? [], got = note?.choices ?? []
            #expect(got.map(\.label) == want.map { s($0, "label") }, "\(id) labels")
            for (g, w) in zip(got, want) {
                #expect(g.entry?.value ?? "" == s(w, "value"), "\(id) \(g.label) value")
                #expect(g.entry.flatMap(Leg.of) == w["plan"].flatMap { Leg(text: $0.encoded) }, "\(id) \(g.label) plan")
            }
        }
    }
}
