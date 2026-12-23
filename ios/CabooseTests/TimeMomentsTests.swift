import Foundation
import Testing
@testable import Caboose

/// The cases in time.json, which the Android app reads too.
struct TimeMomentsTests {
    private func row(_ e: JSON) -> Moments.Row {
        Moments.Row(from: e["from"]?.text ?? "", name: e["name"]?.text ?? "", kind: e["kind"]?.text ?? "event", what: e["what"]?.text ?? "",
                    role: e["role"]?.text ?? "", start: e["start"]?.text ?? "", end: e["end"]?.text ?? "",
                    zone: e["zone"]?.text ?? "", zoneFrom: e["zone_from"]?.text ?? "guessed", precision: e["precision"]?.text ?? "",
                    booking: e["booking"]?.text ?? "", leg: e["leg"]?.text ?? "", place: e["place"]?.text ?? "",
                    state: e["state"]?.text ?? "sure", doubt: e["doubt"]?.text ?? "", grounded: e["grounded"]?.flag ?? true,
                    saidAt: e["said_at"]?.text.flatMap(Int.init) ?? 0, secret: e["secret"]?.flag ?? false)
    }
    private func input(_ c: JSON) -> Moments.Input {
        let rows = (c["rows"]?.items ?? []).map(row)
        var unread: [String: String] = [:]
        for f in c["unread"]?.fields ?? [] { unread[f.key] = f.value.text ?? "" }
        var map: [String: Moments.Read] = [:]
        for s in Moments.sources {
            if let why = unread[s] { map[s] = .unread(why) } else { map[s] = .rows(rows.filter { $0.from == s }) }
        }
        return Moments.Input(bySource: map)
    }
    private func at(_ s: String, _ zone: TimeZone) -> Date {
        let d = Day(String(s.prefix(10))) ?? Day("2026-01-01")!
        var c = Calendar(identifier: .gregorian); c.timeZone = zone
        return c.date(from: DateComponents(year: d.year, month: d.month, day: d.day)) ?? .distantPast
    }
    private func date(_ s: String) -> Date { When.date(s) ?? .distantPast }

    @Test func zonesAndClocks() throws {
        let cases = try #require(vectors("time")["f"]?.items)
        #expect(cases.count == 14)
        for c in cases {
            let zone = try #require(TimeZone(identifier: c["zone"]?.text ?? ""))
            let got = Moments.between(at(c["from"]?.text ?? "", zone), at(c["to"]?.text ?? "", zone), zone: zone, input: input(c))
            #expect(Moments.text(got) == (c["lines"]?.items ?? []).compactMap(\.text).joined(separator: "\n"), "\(c["id"]?.text ?? "")")
        }
    }

    @Test func questionsByDate() throws {
        let cases = try #require(vectors("time")["g"]?.items)
        #expect(cases.count == 44)
        for c in cases {
            let zone = try #require(TimeZone(identifier: c["zone"]?.text ?? ""))
            let got = Moments.between(at(c["from"]?.text ?? "", zone), at(c["to"]?.text ?? "", zone), zone: zone, input: input(c))
            #expect(Moments.text(got) == (c["lines"]?.items ?? []).compactMap(\.text).joined(separator: "\n"), "\(c["id"]?.text ?? "")")
        }
    }

    @Test func allDayOccurrenceUsesThePhoneZone() throws {
        let zones = [try #require(TimeZone(identifier: "Europe/Berlin")), try #require(TimeZone(identifier: "Europe/London"))]
        var c = Calendar(identifier: .gregorian)
        for zone in zones {
            c.timeZone = zone
            let tue = try #require(c.date(from: DateComponents(year: 2026, month: 12, day: 15)))
            let wed = try #require(c.date(from: DateComponents(year: 2026, month: 12, day: 16)))
            let row = Moments.of(Occurrence(title: "Conference", begin: tue, end: wed, allDay: true, calendar: "Work"), zone: zone)
            let got = Moments.between(tue.addingTimeInterval(-86_400), wed, zone: zone, input: Moments.Input(bySource: [
                "calendar": .rows([row]), "folder": .rows([]), "letter": .rows([]), "order": .rows([]),
            ]))
            #expect(Moments.text(got) == "- Tue 15 Dec 2026: Conference [calendar:Work]", "\(zone.identifier): \(Moments.text(got))")
        }
    }

    @MainActor @Test func calendarToolCarriesMoments() async throws {
        let zone = try #require(TimeZone(identifier: "Europe/Berlin"))
        let now = try #require(When.date("2026-12-14T10:00", zone: zone))
        let w = try CalendarRead().window("2026-12-15", "", searching: false)
        let day = Day(w.from, zone)
        let entries = [DayLookup.Entry(folder: "Trip", kind: "plan", words: "Train R 41", value: "\(day.iso)T10:30", end: "\(day.iso)T12:10", shown: "\(day.full) at 10:30")]
        let got = try await CalendarRead.run("2026-12-15", "", "", off: [], desk: nil, askUser: false,
            access: CalendarAccess(status: { .denied }, consent: { false }, request: { false }),
            folders: { _, _ in .read(entries) }, mail: { _, _, _ in .empty },
            calendar: { _, _ in .empty("") }, now: now, zone: zone)
        #expect(got.contains("Also on these days, from folders, letters and orders:") || got.contains("Train R 41"), "tool: \(got)")
    }

    @Test func plainNothingOnlyWhenEverySourceWasRead() throws {
        let zone = try #require(TimeZone(identifier: "UTC"))
        let from = date("2026-12-15T00:00:00Z"), to = date("2026-12-16T00:00:00Z")
        #expect(Moments.text(Moments.between(from, to, zone: zone, input: Moments.Input())) == "nothing")
        let unread = Moments.Input(bySource: ["calendar": .unread("No calendar.")])
        #expect(Moments.text(Moments.between(from, to, zone: zone, input: unread)).contains("Not read: calendar: No calendar."))
    }
}
