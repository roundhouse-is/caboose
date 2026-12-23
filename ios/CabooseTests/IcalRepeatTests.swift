import Foundation
import Testing
@testable import Caboose

private final class IcalRepeatBundle {}

/// The shared calendar repeats in caldav.json: BYSETPOS and the marker for an unreadable repeat.
struct IcalRepeatTests {
    private func json() throws -> [String: Any] {
        let url = try #require(Bundle(for: IcalRepeatBundle.self).url(forResource: "caldav", withExtension: "json"))
        return try #require(JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
    }
    private func ics(_ file: String) throws -> String {
        let name = file.hasSuffix(".ics") ? String(file.dropLast(4)) : file
        let url = try #require(Bundle(for: IcalRepeatBundle.self).url(forResource: name, withExtension: "ics"))
        return try String(contentsOf: url, encoding: .utf8)
    }
    private func date(_ s: String) -> Date { ISO8601DateFormatter().date(from: s)! }

    @Test func everyRepeatIsShownMarkedInTheModelResultAndToAPerson() throws {
        let all = try #require(try json()["ics"] as? [[String: Any]])
        let marker = "repeat could not be read"
        var unreadSeen = 0
        for v in all {
            let name = try #require(v["name"] as? String), file = try #require(v["file"] as? String)
            let calendar = try #require(v["calendar"] as? String), zone = TimeZone(identifier: try #require(v["zone"] as? String))!
            let from = date(try #require(v["from"] as? String)), to = date(try #require(v["to"] as? String))
            let got = Ical.occurrences(try ics(file), from: from, to: to, calendar: calendar, zone: zone)
            let want = try #require(v["expect"] as? [[String: Any]])
            #expect(got.count == want.count, "\(name) count")
            let unread = want.count { ($0["repeatUnread"] as? Bool) == true }
            unreadSeen += unread
            var c = Calendar(identifier: .gregorian); c.timeZone = zone
            let r = CalendarRead(now: from.addingTimeInterval(1), calendar: c)
            let text = r.text(got, CalendarRead.Window(from: from, to: to), words: "")
            let lines = text.components(separatedBy: "\n")
            #expect(lines.count { $0.contains(marker) } == unread, "\(name) marked lines")
            #expect(unread == 0 || CalendarText.shown(text).contains(marker), "\(name) marker reaches a person")
            for (i, e) in want.enumerated() where (e["repeatUnread"] as? Bool) == true {
                let title = try #require(e["title"] as? String)
                let line = try #require(lines.first { $0.hasPrefix("- ") && $0.contains(title) }, "\(name)[\(i)] line for \(title)")
                #expect(line.contains("(\(marker))"), "\(name)[\(i)] marked: \(line)")
                #expect(CalendarText.shown(text).components(separatedBy: "\n").contains { $0.hasPrefix("- ") && $0.contains(title) && $0.contains("(\(marker))") }, "\(name)[\(i)] shown to a person")
            }
        }
        #expect(unreadSeen >= 5)
    }

    @MainActor @Test func aClashOnTheAddCardMarksTheUnreadRepeat() async throws {
        let zone = TimeZone(identifier: "Europe/Berlin")!
        let got = Ical.occurrences(try ics("caldav-repeat-unread.ics"), from: date("2026-01-05T00:00:00Z"), to: date("2026-01-06T00:00:00Z"), calendar: "Work", zone: zone)
            .filter { $0.title == "Hours" }
        #expect(got.count == 1)
        var c = Calendar(identifier: .gregorian); c.timeZone = zone
        let p = try EventPlan(try #require(Arguments(#"{"events":[{"title":"Call","start":"2026-01-05T10:15","end":"2026-01-05T10:45"}]}"#)),
                              now: date("2026-01-05T08:00:00Z"), calendar: c, there: { _, _ in got })
        await p.look()
        let notes = p.notes(try #require(p.events.first))
        let clash = try EventPlan(try #require(Arguments(#"{"title":"Hours","start":"2026-01-05T10:00","end":"2026-01-05T10:30"}"#)),
                                  now: date("2026-01-05T08:00:00Z"), calendar: c)
        let event = try #require(clash.events.first)
        let times = try #require(clash.when(event).components(separatedBy: ", ").last)
        #expect(notes.contains { $0.contains("Hours (repeat could not be read), \(times)") }, "\(notes)")
    }
}
