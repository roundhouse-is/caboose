import Foundation
import Testing
@testable import Caboose

/// Round 2 reader cases: repeat loops stop after the asked days and never walk the safety bound.
struct IcalRound2Tests {
    private let utc = TimeZone(identifier: "UTC")!
    private let from = ISO8601DateFormatter().date(from: "2026-01-01T00:00:00Z")!
    private let to = ISO8601DateFormatter().date(from: "2027-01-01T00:00:00Z")!

    private func never(_ rule: String) -> String {
        """
        BEGIN:VCALENDAR
        VERSION:2.0
        BEGIN:VEVENT
        UID:never@example.test
        DTSTAMP:20260101T080000Z
        DTSTART:20260101T090000Z
        DTEND:20260101T093000Z
        RRULE:\(rule)
        SUMMARY:Never
        END:VEVENT
        END:VCALENDAR
        """
    }

    @Test func aRuleThatNeverMatchesStopsAtTheAskedDaysForEveryFrequency() {
        let expected: [(String, Int)] = [
            ("FREQ=DAILY;BYDAY=MO;BYSETPOS=100", 368),
            ("FREQ=WEEKLY;BYDAY=MO;BYSETPOS=100", 53),
            ("FREQ=MONTHLY;BYDAY=MO;BYSETPOS=100", 13),
            ("FREQ=YEARLY;BYMONTH=1;BYDAY=MO;BYSETPOS=100", 2),
        ]
        for (rule, periods) in expected {
            let got = Ical.occurrencesCounted(never(rule), from: from, to: to, calendar: "Work", zone: utc)
            #expect(got.events.isEmpty, "\(rule) events")
            #expect(got.periods == periods, "\(rule) periods")
        }
    }

    private func rule(_ rule: String, _ from: String, start: String = "20260105T090000Z") -> [Bool] {
        let at = ISO8601DateFormatter().date(from: from)!
        let ics = never(rule).replacingOccurrences(of: "20260101T090000Z", with: start).replacingOccurrences(of: "DTEND:20260101T093000Z\n", with: "")
        return Ical.occurrences(ics, from: at, to: at.addingTimeInterval(86_400), calendar: "Work", zone: utc).map(\.repeatUnread)
    }

    /// An unread repeat is shown as a warning on each day. One whose count has run out is over.
    @Test func anUnreadRepeatWhoseCountHasRunOutIsGone() {
        let twice = "FREQ=DAILY;BYHOUR=9,15;COUNT=4"
        #expect(rule(twice, "2026-01-06T00:00:00Z") == [true])
        #expect(rule(twice, "2026-03-01T00:00:00Z").isEmpty)
        // Not each month has a 31st, so eight times last longer than four months.
        #expect(rule("FREQ=MONTHLY;BYMONTHDAY=31;BYHOUR=9,15;COUNT=8", "2026-07-31T00:00:00Z", start: "20260131T090000Z") == [true])
        // The first day has no eight o'clock left, so the second one is in 2027.
        #expect(rule("FREQ=YEARLY;BYHOUR=8;COUNT=2", "2027-06-01T00:00:00Z", start: "20250601T090000Z") == [true])
        // Hours that no count ends stay unread.
        #expect(rule("FREQ=DAILY;BYHOUR=9,15", "2026-03-01T00:00:00Z") == [true])
    }

    @Test func aPlaceInAListOfOneIsReadAsThePlainRepeat() {
        for r in ["FREQ=DAILY;BYHOUR=9;BYSETPOS=1", "FREQ=WEEKLY;BYMINUTE=0;BYSETPOS=-1", "FREQ=MONTHLY;BYMONTH=1,2,3,4,5,6,7,8,9,10,11,12;BYSETPOS=1"] {
            #expect(rule(r, r.contains("MONTHLY") ? "2026-02-05T00:00:00Z" : "2026-01-12T00:00:00Z") == [false], "\(r)")
        }
        for r in ["FREQ=DAILY;BYSETPOS=1", "FREQ=DAILY;BYHOUR=9;BYSETPOS=2", "FREQ=DAILY;BYHOUR=9,15;BYSETPOS=1"] {
            #expect(rule(r, "2026-01-12T00:00:00Z") == [true], "\(r)")
        }
    }

    /// In New York the day of a date is that date, not the evening before it.
    @Test func anAllDayEventWestOfGreenwichStaysOnItsDays() {
        let ny = TimeZone(identifier: "America/New_York")!
        var cal = Calendar(identifier: .gregorian); cal.timeZone = ny
        func day(_ d: Int) -> Date { cal.date(from: DateComponents(year: 2026, month: 3, day: d))! }
        let ics = """
        BEGIN:VCALENDAR
        VERSION:2.0
        BEGIN:VEVENT
        UID:fair@example.test
        DTSTART;VALUE=DATE:20260307
        DTEND;VALUE=DATE:20260309
        SUMMARY:Fair
        END:VEVENT
        BEGIN:VEVENT
        UID:holiday@example.test
        DTSTART;VALUE=DATE:20260310
        SUMMARY:Holiday
        END:VEVENT
        END:VCALENDAR
        """
        func on(_ d: Int) -> [Occurrence] { Ical.occurrences(ics, from: day(d), to: day(d + 1), calendar: "Work", zone: ny) }
        #expect((6...11).map { on($0).map(\.title) } == [[], ["Fair"], ["Fair"], [], ["Holiday"], []])
        #expect(on(8).first.map { [$0.begin, $0.end] } == [day(7), day(9)])
        #expect(on(10).first.map { [$0.begin, $0.end] } == [day(10), day(11)])
    }
}
