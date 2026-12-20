import Foundation
import Testing
@testable import Caboose

/// The search cases in trips.json, which the Android app reads too: the mail window, the words, the receipts and a booking of another trip.
struct TripSearchTests {
    let cases: [JSON]
    init() throws { cases = try #require(try vectors("trips")["search"]?.items) }
    func s(_ j: JSON?, _ k: String) -> String { j?[k]?.word ?? "" }
    func day(_ iso: String) -> Day? { Day(iso) }
    func bookings(_ c: JSON) -> [TripBooking] {
        (c["bookings"]?.items ?? []).map { b in TripBooking(id: b["id"]?.count ?? 0, leg: Leg(text: b["leg"]?.encoded ?? "") ?? Leg(), start: s(b, "start"), mail: Day(s(b, "mail"))) }
    }
    func frame(_ c: JSON) throws -> TripFrame? {
        let data = try JSONDecoder().decode(TripData.self, from: Data((c["stated"]?.encoded ?? "{}").utf8))
        let f = TripFrame.of(data, bookings(c), line: s(c, "line"), calendar: [], today: try #require(day(s(c, "today"))))
        return f.empty ? nil : f
    }

    @Test func theWindowIsTwelveMonthsBeforeAndThirtyDaysAfter() throws {
        #expect(cases.count >= 12)
        for c in cases where c["booked"] == nil {
            let w = TripSearch.window(try frame(c), today: try #require(day(s(c, "today")))), e = c["expect"]
            #expect(w?.from.iso ?? "" == s(e, "from"), "\(s(c, "id")) from")
            #expect(w?.until.iso ?? "" == s(e, "until"), "\(s(c, "id")) until")
        }
    }

    @Test func theWordsAreTheStopsAndWhatTheBookingsName() throws {
        for c in cases where c["booked"] == nil {
            let words = try frame(c).map { TripSearch.words($0, bookings(c)) } ?? []
            #expect(words == (c["expect"]?["words"]?.items ?? []).compactMap(\.word), "\(s(c, "id"))")
        }
    }

    @Test func receiptsFollowTheFramesDays() throws {
        for c in cases where c["booked"] == nil {
            let e = c["expect"], r = TripSearch.receipts(try frame(c), today: try #require(day(s(e, "receiptsOn"))))
            let want = (e?["receipts"]?.items ?? []).compactMap(\.word)
            #expect([r?.from.iso, r?.until.iso].compactMap(\.self) == want, "\(s(c, "id"))")
        }
    }

    @Test func aBookingOfTheSamePlaceFarFromTheFrameIsAnotherTrip() throws {
        let asked = cases.filter { $0["booked"] != nil }
        #expect(asked.count >= 6)
        for c in asked {
            let b = c["booked"], today = try #require(day(s(c, "today")))
            let q = TripSearch.outside(try frame(c), place: s(b, "place"), from: try #require(day(s(b, "from"))), to: try #require(day(s(b, "to"))), today: today)
            #expect(q ?? "" == s(c["expect"], "outside"), "\(s(c, "id"))")
            if let q { #expect(TripSearch.startLine(q) == s(c["expect"], "start"), "\(s(c, "id")) start") }
        }
    }

    @Test func aFrameWithoutDaysAsksNothingOfOtherTrips() throws {
        let c = try #require(cases.first { s($0, "id") == "not-sure-yet" })
        #expect(TripSearch.outside(try frame(c), place: "Selvhaven", from: try #require(day("2027-05-04")), to: try #require(day("2027-05-08")), today: try #require(day("2026-12-19"))) == nil)
    }

    @Test func aFolderOfBeforeReadsWithNothingSearched() {
        let d = TripData.of(#"{"stops":[{"place":"Selvhaven"}],"from":"","to":"","who":[],"hidden":[],"dropped":[],"seen":[],"not":false}"#)
        #expect(d.searched == "" && d.stops.count == 1)
        var n = d; n.searched = "2025-12-23..2027-01-29"
        #expect(TripData.of(n.text) == n)
    }

    @Test func aQuestionIsKeptAsTheReasonAMailWaits() {
        let q = "Another trip to Selvhaven, 4 to 8 May 2027?"
        let why = FolderMail.Why(rawValue: "other:" + q)
        #expect(why == .other(q) && why?.rawValue == "other:" + q)
        #expect(FolderMail.Why(rawValue: "sender") == .sender)
    }
}
