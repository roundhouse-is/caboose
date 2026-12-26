import Foundation

/// A night or a hop that nothing in the folder covers. The app names what is missing, never what to book.
nonisolated struct TripGap: Hashable, Sendable {
    static let night = "night", hop = "hop"
    let kind: String, day: Day, place: String, words: String
    /// What **I have a place** keeps in `TripData.hidden`.
    var key: String { "\(kind):\(place)|\(day.iso)" }
    /// Only a night can be hidden by the person; a hop waits for Plan the way there.
    var canHide: Bool { kind == Self.night }
}

/// A day of the page. `bookings` are the ids with a row that day, `hop` the way that makes it a hop day, when there is one.
nonisolated struct TripPlanDay: Sendable {
    let day: Day, bookings: [Int], hop: Int?, gaps: [TripGap]
    var free: Bool { bookings.isEmpty }
}

/// One stop with its days: "Selvhaven, Wed 23 to Sat 26 Dec".
nonisolated struct TripSection: Sendable { let stop: TripTown, title: String, days: [TripPlanDay] }

/// Where in the trip a day is: `name` is before, during or after, and `line` and `place` are what the page says.
nonisolated struct TripPhase: Sendable {
    static let before = "before", during = "during", after = "after"
    let name: String, line: String, place: String
}

/// The days of a trip by stop, with free days, hop days and gaps. Pure, so both phones give the same from the same cases in `trips.json`.
/// See "The day plan" and "Stops" in `docs/design/trip-folder.md`. Distances are not known to the app yet: two stops with other names are far
/// apart, and a way is near a stop when it names that town. No home town is set, so the way there and back is not asked about.
nonisolated struct TripPlan: Sendable {
    let sections: [TripSection], gaps: [TripGap]

    /// The days of `frame` while nothing is booked, so that they can be planned. Empty while its days are not known.
    static func bare(_ frame: TripFrame) -> TripPlan {
        guard !frame.month, let a = frame.first, let b = frame.last, b >= a else { return TripPlan(sections: [], gaps: []) }
        let known = frame.stops.filter { !$0.cancelled }, town = known.count == 1 ? known[0] : TripTown(place: "", from: a, to: b, source: "", bookings: [], cancelled: false)
        let days = (0...a.days(to: b)).map { TripPlanDay(day: a.plus(days: $0), bookings: [], hop: nil, gaps: []) }
        let title = [town.place, TripFrame.span(a, b, a)].filter { !$0.isEmpty }.joined(separator: ", ")
        return TripPlan(sections: [TripSection(stop: town, title: title, days: days)], gaps: [])
    }

    /// The section that holds `day`, or nil.
    func section(_ day: Day) -> TripSection? { sections.first { s in s.days.contains { $0.day == day } } }

    /// What the phase line says before the trip, during it and after. `today` is the date at the place of the trip.
    static func phase(_ frame: TripFrame, _ plan: TripPlan, _ today: Day) -> TripPhase {
        guard let a = frame.first, !frame.month else { return TripPhase(name: "", line: "", place: "") }
        let b = frame.last ?? a
        if today < a { let off = today.days(to: a); return TripPhase(name: TripPhase.before, line: off == 1 ? "Starts tomorrow" : "Starts in \(off) days", place: "") }
        if today > b { return TripPhase(name: TripPhase.after, line: "", place: "") }
        let n = a.days(to: today) + 1, all = a.days(to: b) + 1
        let i = plan.sections.firstIndex { s in s.days.contains { $0.day == today } }
        let place: String
        if let i, i > 0, plan.sections[i].stop.from == today, Leg.plain(plan.sections[i - 1].stop.place) != Leg.plain(plan.sections[i].stop.place) { place = "\(plan.sections[i - 1].stop.place) to \(plan.sections[i].stop.place) today" }
        else { place = i.map { plan.sections[$0].stop.place } ?? "" }
        return TripPhase(name: TripPhase.during, line: "Day \(n) of \(all), \(TripFrame.short(today))", place: place)
    }

    /// `bookings` of the folder under the stops of `frame`. `hidden` are the keys of gaps the person hid.
    static func of(_ frame: TripFrame, _ bookings: [TripBooking], hidden: [String]) -> TripPlan {
        let held = frame.stops.enumerated().filter { !$0.element.cancelled && $0.element.from != nil }
            .sorted { a, b in (a.element.from!, a.element.to ?? a.element.from!, a.offset) < (b.element.from!, b.element.to ?? b.element.from!, b.offset) }.map(\.element)
        if held.isEmpty { return TripPlan(sections: [], gaps: []) }
        let dated = bookings.filter { b in
            guard let a = b.day else { return false }
            let z = b.endDay.flatMap { $0 >= a ? $0 : nil } ?? a
            return !TripSearch.apart(frame, a, z)
        }
        var by: [Int: TripBooking] = [:]
        for b in dated { by[b.id] = b }
        func rows(_ b: TripBooking) -> [Day] {
            let a = b.day!
            return [a] + (b.endDay.map { ($0 > a && (b.leg.type == Leg.stay || b.leg.type == Leg.car)) ? [$0] : [] } ?? [])
        }
        var days: [Day] = []
        if !frame.month, let a = frame.first, let z = frame.last { var d = a; while d <= z { days.append(d); d = d.plus(days: 1) } }
        days += dated.flatMap(rows) + held.flatMap { [$0.from, $0.to].compactMap(\.self) }
        days = Array(Set(days)).sorted()
        func stopOf(_ d: Day) -> Int { held.lastIndex { $0.from! <= d } ?? 0 }
        func covers(_ b: TripBooking, _ d: Day) -> Bool { b.day! <= d && d < (b.endDay.flatMap { $0 > b.day! ? $0 : nil } ?? b.day!.plus(days: 1)) }
        let ways = dated.filter { !$0.leg.cancelled && $0.leg.moves }.sorted { a, b in (a.day!, a.time ?? -1, a.id) < (b.day!, b.time ?? -1, b.id) }
        let cars = dated.filter { !$0.leg.cancelled && $0.leg.type == Leg.car }

        /// The way from `a` to `b` on the hop day `d`: it leaves near the one and arrives near the other, on that day or the day `a` is left.
        func hopWay(_ a: TripTown, _ b: TripTown, _ d: Day) -> TripBooking? {
            ways.first { w in (w.day == d || w.day == a.to) && TripFrame.same(TripFrame.town(w.leg.from), a.place) && TripFrame.same(TripFrame.town(w.leg.to), b.place) }
        }
        var out: [TripGap] = []
        func gapsOf(_ i: Int, _ d: Day) -> [TripGap] {
            let s = held[i]
            var l: [TripGap] = []
            if let to = s.to, d >= s.from!, d < to, !s.bookings.contains(where: { id in by[id].map { !$0.leg.cancelled && $0.leg.type == Leg.stay && covers($0, d) } == true }) {
                l.append(TripGap(kind: TripGap.night, day: d, place: s.place, words: "No stay booked for \(TripFrame.short(d)) in \(s.place)"))
            }
            if i > 0, d == s.from, !TripFrame.same(held[i - 1].place, s.place) {
                let a = held[i - 1]
                if hopWay(a, s, d) == nil, !cars.contains(where: { $0.day! <= d && d <= ($0.endDay ?? $0.day!) }) {
                    l.append(TripGap(kind: TripGap.hop, day: d, place: "\(a.place)>\(s.place)", words: "No way from \(a.place) to \(s.place) yet, \(TripFrame.short(d))"))
                }
            }
            l = l.filter { !$0.canHide || !hidden.contains($0.key) }
            out += l
            return l
        }
        let sections = held.enumerated().map { i, s -> TripSection in
            let plan = days.filter { stopOf($0) == i }.map { d -> TripPlanDay in
                let hop = i > 0 && d == s.from ? hopWay(held[i - 1], s, d)?.id : nil
                return TripPlanDay(day: d, bookings: dated.filter { rows($0).contains(d) }.map(\.id).sorted(), hop: hop, gaps: gapsOf(i, d))
            }
            let span = s.from.map { f in TripFrame.span(f, s.to ?? f, frame.first ?? f) } ?? ""
            return TripSection(stop: s, title: [s.place, span].filter { !$0.isEmpty }.joined(separator: ", "), days: plan)
        }
        return TripPlan(sections: sections, gaps: out.enumerated().sorted { ($0.element.day, $0.offset) < ($1.element.day, $1.offset) }.map(\.element))
    }
}

/// When a trip folder closes by itself. See "How it ends" in `docs/design/trip-folder.md`.
nonisolated enum TripClose {
    /// Days after the last day, with nothing open.
    static let after = 14
    /// Days after the day of something still open, such as a refund or a promise.
    static let open = 30

    /// The day the folder closes: 14 days after `last`, or 30 days after the latest day of what is still open, whichever is later. `open` are
    /// the days of what is open, nil for one that has no day: it stays open until it is answered, so there is no day. Nil too when `receipts`
    /// wait to be added or set aside.
    static func day(last: Day?, open days: [Day?], receipts: Bool) -> Day? {
        guard let last, !receipts, !days.contains(where: { $0 == nil }) else { return nil }
        return ([last.plus(days: after)] + days.compactMap(\.self).map { $0.plus(days: open) }).max()
    }
    /// True when the folder closes by `today`.
    static func due(last: Day?, today: Day, open: [Day?], receipts: Bool) -> Bool { day(last: last, open: open, receipts: receipts).map { today >= $0 } == true }
}

/// What the reminders of a trip folder know of the trip: its frame, and how many receipts wait.
nonisolated struct Journey: Sendable {
    let frame: TripFrame, receipts: Int
    /// The trip as a notice names it: "Selvhaven", or "Selvhaven to Tindvik" with several stops.
    var name: String { let l = frame.towns; return l.count > 1 ? "\(l[0]) to \(l[l.count - 1])" : frame.places }
}
