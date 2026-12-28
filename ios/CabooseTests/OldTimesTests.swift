import Foundation
import Testing
@testable import Caboose

/// What a new day or time took the place of, from old-times.json, which the Android app reads too.
struct OldTimesTests {
    private let zone = TimeZone(identifier: "Europe/Berlin")!
    private func cases(_ k: String) throws -> [JSON] { try #require(try vectors("old-times")[k]?.items) }

    @Test func aBookingShowsOnlyWhatMoved() throws {
        for c in try cases("stops") {
            let id = c["id"]?.text ?? ""
            let entries = (c["entries"]?.items ?? []).map { row in
                var e = vectorEntry(row)
                if let was = c["was"]?.text { e.mail = 0; e.message = UUID(); e.fix = .mine; e.was = was }
                return e
            }
            let stop = try #require(FolderTrip.of(FolderState([], entries, zone: zone), zone, least: 1)?.stops.first, "\(id)")
            #expect(stop.before == c["before"]?.text, "\(id)")
            #expect(stop.endBefore == c["endBefore"]?.text, "\(id), the end")
        }
    }

    /// The card under an answer has the day and time of the chat.
    @Test @MainActor func aCardSaysMovedOnlyWhenItMoved() throws {
        for c in try cases("stops") where c["was"] == nil {
            let entries = (c["entries"]?.items ?? []).map { vectorEntry($0) }, first = try #require(entries.first)
            let state = FolderState([], entries, zone: zone)
            let now = BookingNow.of(first.id, first.value, state, AgreementTerms.of(entries, mails: [], zone: zone), Moment("2027-01-01T10:00")!.date(zone))
            #expect(now?.moved == (c["before"]?.text?.isEmpty == false), "\(c["id"]?.text ?? "")")
        }
    }

    @Test func aRowStrikesOutOnlyWhatMoved() throws {
        for c in try cases("rows") {
            let id = c["id"]?.text ?? "", old = vectorEntry(try #require(c["old"])), new = vectorEntry(try #require(c["new"]))
            #expect(FolderWords.struck(old, new) ?? "" == c["struck"]?.text, "\(id) struck")
            if let now = c["now"]?.text { #expect(FolderWords.now(new, old) == now, "\(id) now") }
            #expect(FolderWords.over(new, old) == c["over"]?.flag, "\(id) over")
        }
    }
}
