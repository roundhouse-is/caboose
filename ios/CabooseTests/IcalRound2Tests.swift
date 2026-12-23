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
}
