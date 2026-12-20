import Foundation

/// What the mail search of a trip folder looks for and when, from its `TripFrame`. Pure, so both phones give the same from the cases in
/// `trips.json`. See "The mail search" in `docs/design/trip-folder.md`.
nonisolated enum TripSearch {
    /// Mails of the trip lie in `from` to `until`.
    struct Window: Equatable, Sendable {
        let from: Day, until: Day
        /// As stored in `TripData.searched`, so a changed frame is told from an unchanged one.
        var key: String { "\(from.iso)..\(until.iso)" }
    }

    private static let beforeMonths = 12, afterDays = 30
    /// A booking this close to the frame is part of the trip, not another one.
    private static let around = 3
    /// The most words one look searches for, so a long trip does not ask the mailbox for hundreds of things.
    private static let most = 16

    /// The span to search: 12 months before the first day to 30 days after the last. With nothing known of the days, the place alone from
    /// 12 months back to `today`. Nil when the frame has no place and no day.
    static func window(_ frame: TripFrame?, today: Day) -> Window? {
        guard let frame, !frame.empty else { return nil }
        guard let a = frame.first else { return Window(from: today.plus(months: -beforeMonths), until: today) }
        return Window(from: a.plus(months: -beforeMonths), until: (frame.last ?? a).plus(days: afterDays))
    }

    /// The words to search for: each stop as written, then, when the days are known, the towns, stations and airport codes that the
    /// bookings give and their booking numbers. The town the trip leaves from is left out.
    static func words(_ frame: TripFrame, _ bookings: [TripBooking]) -> [String] {
        var out: [String] = []
        func add(_ s: String) { let t = s.trimmingCharacters(in: .whitespacesAndNewlines); if !t.isEmpty, !out.contains(where: { Leg.plain($0) == Leg.plain(t) }) { out.append(t) } }
        frame.stops.forEach { add($0.place) }
        guard frame.first != nil else { return Array(out.prefix(most)) }
        let dated = bookings.filter { $0.day != nil }
        let origin = dated.filter { !$0.leg.cancelled && $0.leg.moves }.sorted { ($0.day!, $0.time ?? 720, $0.id) < ($1.day!, $1.time ?? 720, $1.id) }
            .first.map { TripFrame.town($0.leg.from) } ?? ""
        func away(_ s: TripSpot) -> Bool { s.known && !(!origin.isEmpty && TripFrame.same(TripFrame.town(s), origin) && !frame.stops.contains { TripFrame.same($0.place, origin) }) }
        for b in dated.sorted(by: { ($0.day!, $0.id) < ($1.day!, $1.id) }) {
            let l = b.leg
            for s in l.moves ? [l.from, l.to] : [l.from] where away(s) {
                add(TripFrame.town(s))
                if l.moves { add(s.name); add(s.code) }
            }
            add(l.booking)
        }
        return Array(out.prefix(most))
    }

    /// The days of the receipts: the frame's days and the day after, while the trip runs and for a week after.
    static func receipts(_ frame: TripFrame?, today: Day) -> (from: Day, until: Day)? {
        guard let frame, let a = frame.first, !frame.month else { return nil }
        let z = frame.last ?? a
        if today < a || today > z.plus(days: 7) { return nil }
        return (a, z.plus(days: 1))
    }

    /// True when the days from `from` to `to` lie wholly outside `first` to `last` and 3 days around them.
    static func apart(first: Day, last: Day, from: Day, to: Day) -> Bool {
        to < first.plus(days: -around) || from > last.plus(days: around)
    }

    /// True when the days from `from` to `to` lie wholly outside the frame and 3 days around it.
    static func apart(_ frame: TripFrame?, _ from: Day, _ to: Day) -> Bool {
        guard let a = frame?.first else { return false }
        return apart(first: a, last: frame?.last ?? a, from: from, to: to)
    }

    /// The question for a booking at `place` from `from` to `to` when the days lie wholly outside the frame and 3 days around it, as
    /// "Another trip to Selvhaven, 4 to 8 May?". Nil for days near the frame and while the frame has no days. The place need not be a stop
    /// of the trip: a booking of another town is asked about the same way.
    static func outside(_ frame: TripFrame?, place: String, from: Day, to: Day, today: Day) -> String? {
        guard frame?.first != nil, apart(frame, from, to) else { return nil }
        let town = place.trimmingCharacters(in: .whitespaces)
        if town.isEmpty { return nil }
        return "Another trip to \(town), \(spoken(from, to, today))?"
    }

    /// The question for a booking of `leg` at `start` when its days lie wholly outside the frame and 3 days around it.
    static func outside(_ frame: TripFrame?, leg: Leg, start: String, today: Day) -> String? {
        guard let a = FolderCheck.date(start) else { return nil }
        let z = FolderCheck.date(leg.end).flatMap { $0 >= a ? $0 : nil } ?? a
        return outside(frame, place: TripFrame.town(leg.moves ? leg.to : leg.from), from: a, to: z, today: today)
    }

    /// The line to start a folder with for a question of `outside`: "Trip to Selvhaven, 4 to 8 May 2027".
    static func startLine(_ question: String) -> String {
        var q = question
        if q.hasPrefix("Another trip to ") { q.removeFirst("Another trip to ".count) }
        if q.hasSuffix("?") { q.removeLast() }
        return "Trip to " + q
    }

    /// "4 to 8 May", "28 Apr to 2 May"; the year only when it is not that of `today`.
    static func spoken(_ a: Day, _ b: Day, _ today: Day) -> String {
        func dm(_ d: Day) -> String { "\(d.day) \(TripFrame.months[d.month - 1])" }
        let year = a.year == b.year && a.year != today.year ? " \(a.year)" : ""
        if a.year != b.year { return "\(dm(a)) \(a.year) to \(dm(b)) \(b.year)" }
        if a == b { return dm(a) + year }
        if a.month == b.month { return "\(a.day) to \(dm(b))\(year)" }
        return "\(dm(a)) to \(dm(b))\(year)"
    }
}
