import Foundation
import Testing
@testable import Caboose

/// The day plan, the phases and the close of a trip, from trips.json, which the Android app reads too.
struct TripPlanTests {
    let doc: JSON
    init() throws { doc = try #require(try vectors("trips")) }
    func s(_ j: JSON?, _ k: String) -> String { j?[k]?.word ?? "" }
    func list(_ j: JSON?, _ k: String) -> [JSON] { j?[k]?.items ?? [] }
    func all(_ j: JSON?, _ k: String) -> [String] { list(j, k).compactMap(\.word) }
    func bookings(_ c: JSON) -> [TripBooking] {
        list(c, "bookings").map { b in TripBooking(id: b["id"]?.count ?? 0, leg: Leg(text: b["leg"]?.encoded ?? "") ?? Leg(), start: s(b, "start"), mail: Day(s(b, "mail"))) }
    }
    func frame(_ c: JSON) throws -> TripFrame {
        let data = try JSONDecoder().decode(TripData.self, from: Data((c["stated"]?.encoded ?? "{}").utf8))
        return TripFrame.of(data, bookings(c), line: s(c, "line"), calendar: [], today: try #require(Day(s(c, "today"))))
    }

    @Test func theDaysGoUnderTheirStopWithTheGapsThatAreOpen() throws {
        let cases = list(doc, "gaps")
        #expect(cases.count >= 5)
        for c in cases {
            let id = s(c, "id"), e = c["expect"], plan = TripPlan.of(try frame(c), bookings(c), hidden: all(c, "hidden"))
            #expect(all(e, "gaps") == plan.gaps.map(\.words), "\(id) gaps")
            if list(e, "sections").isEmpty { continue }
            let want = list(e, "sections").map { sec in [s(sec, "title")] + list(sec, "days").map { d in [s(d, "day"), (d["bookings"]?.items ?? []).compactMap(\.word).joined(separator: ","), s(d, "hop"), all(d, "gaps").joined(separator: "|")].joined(separator: " ") } }
            let got = plan.sections.map { sec in [sec.title] + sec.days.map { d in [d.day.iso, d.bookings.map(String.init).joined(separator: ","), d.hop.map(String.init) ?? "", d.gaps.map(\.words).joined(separator: "|")].joined(separator: " ") } }
            #expect(want == got, "\(id) sections")
        }
    }

    @Test func aDayWithNothingBookedIsFree() throws {
        let c = try #require(list(doc, "gaps").first { s($0, "id") == "three-stops" }), plan = TripPlan.of(try frame(c), bookings(c), hidden: [])
        #expect(plan.sections.flatMap(\.days).filter(\.free).map(\.day.iso) == ["2026-12-24", "2026-12-25", "2026-12-27", "2026-12-29"])
        #expect(plan.gaps.map(\.canHide) == [false], "only a night can be hidden")
    }

    @Test func theFirstNightKeyNamesTheStopAndTheDay() throws {
        let c = try #require(list(doc, "gaps").first { s($0, "id") == "a-rental-has-no-stay" }), plan = TripPlan.of(try frame(c), bookings(c), hidden: [])
        #expect(plan.gaps.allSatisfy(\.canHide) && plan.gaps.first?.key == "night:Selvhaven|2026-12-23")
    }

    @Test func eachDayHasItsPhase() throws {
        for c in list(doc, "phases") {
            let f = try frame(c), plan = TripPlan.of(f, bookings(c), hidden: [])
            for a in list(c, "at") {
                let p = TripPlan.phase(f, plan, try #require(Day(s(a, "today")))), at = "\(s(c, "id")) \(s(a, "today"))"
                #expect(s(a, "phase") == p.name && s(a, "line") == p.line && s(a, "where") == p.place, "\(at)")
            }
        }
    }

    @Test func aFolderClosesFourteenDaysAfterWhenNothingIsOpen() throws {
        let cases = list(doc, "closes")
        #expect(cases.count >= 9)
        for c in cases {
            let open = list(c, "open").map { Day($0.word ?? "") }
            #expect(TripClose.due(last: Day(s(c, "last")), today: try #require(Day(s(c, "today"))), open: open, receipts: c["receipts"]?.flag ?? false) == (c["closes"]?.flag ?? false), "\(s(c, "about"))")
        }
    }
}
