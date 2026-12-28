import Foundation

/// One booking of a journey, as it stands after all mails. `before` and `endBefore` are the times that a later mail changed, else blank.
nonisolated struct Stop: Sendable {
    let entry: FolderEntry, leg: Leg, start: String
    var before = "", endBefore = ""
    /// As it was booked at first.
    var firstStart = "", firstEnd = ""
    var day: Day { FolderCheck.date(start)! }
    /// Minutes of the day.
    var time: Int? { FolderCheck.time(start).map { $0.hour * 60 + $0.minute } }
    /// When boarding begins, while nothing says when it leaves.
    var boards: Int? { time == nil && leg.moves ? FolderTrip.clock(leg.boards) : nil }
    /// The day of `boards`. A pass has the day of the flight, and what boards just before midnight leaves after it: a day too late would miss it.
    var boardsDay: Day { (boards ?? 0) >= Self.eve ? day.plus(days: -1) : day }
    /// The minutes from `t` to the start of the same journey, over midnight when it is after it by the clock.
    private func wait(_ t: Int) -> Int { time.map { t <= $0 ? $0 - t : $0 - t + 1_440 } ?? 0 }
    /// True when `t` can be before the start: on its day, or just before midnight for one that leaves just after it.
    func ahead(_ t: Int) -> Bool { time.map { t <= $0 } ?? true || wait(t) <= 180 }
    /// What the person has to check when boarding or the gate is after the start. No line of the trip stands for such a time.
    var clash: String {
        guard leg.moves, let time else { return "" }
        for (words, t) in [("Boarding is at", leg.boards), ("The gate closes at", leg.closes)] {
            if let c = FolderTrip.clock(t), !ahead(c) { return "\(words) \(FolderTrip.shown(c)) and the \(leg.type == Leg.flight ? "flight" : "journey") leaves at \(FolderTrip.shown(time)). Check the times." }
        }
        return ""
    }
    /// What the person has to check when `boards` is so late that the flight can leave after midnight, else blank.
    var lateLine: String {
        guard let boards, boards >= Self.late else { return "" }
        return "The flight is on \(TripFrame.short(day))" + (boards >= Self.eve ? ", so boarding is the evening before." : ". When it leaves after midnight, boarding is the evening before.") + " Check the day on your pass."
    }
    /// This with what stands on the page of **Edit** and is not saved yet.
    func with(_ e: FolderEntry) -> Stop {
        guard let n = Leg.of(e), FolderCheck.date(e.value) != nil else { return self }
        return Stop(entry: e, leg: leg.with(n, sameStart: Bookings.sameStart(e.value, start)), start: e.value)
    }
    private static let late = 22 * 60 + 30, eve = 23 * 60 + 30
    var endDay: Day? { FolderCheck.date(leg.end) }
    var endTime: Int? { FolderCheck.time(leg.end).map { $0.hour * 60 + $0.minute } ?? FolderTrip.clock(leg.end) }
    /// Two lines on the page: a stay on the day it begins and on the day it ends.
    var returns: Bool { (leg.type == Leg.stay || leg.type == Leg.car) && endDay != nil }
    var doubtful: Bool { !entry.sure }
    /// "This ticket does not cover the 18:09 train to Tindvik. You need another one."
    var coverLine: String { leg.notCovered ? leg.coverLine(start) : "" }
    func with(_ leg: Leg) -> Stop { Stop(entry: entry, leg: leg, start: start, before: before, endBefore: endBefore, firstStart: firstStart, firstEnd: firstEnd) }
}

/// A line of a day. `ends`: the stay or the rental ends here.
nonisolated struct TripRow: Sendable { let stop: Stop, ends: Bool, at: Date }
nonisolated struct TripDay: Sendable { let day: Day, rows: [TripRow] }
/// Something that the person has to be in time for. `at` puts it in order, and after `until` it is over.
/// `ends`: the stay or the rental ends with it. `boards`: `time` is that of boarding, since nothing says when it leaves.
nonisolated struct TripMoment: Sendable { let stop: Stop, words: String, day: Day, at: Date, until: Date; var ends = false; var role = "start", time: String? = nil, boards = false }
/// A change that leaves less time between two parts of the journey. `gap` is in minutes, below zero when the second leaves first.
nonisolated struct Tight: Sendable { let words: String, arrives: Stop, leaves: Stop, gap: Int }

/// The journey in the bookings of a folder. Every time is the one on the clocks of its place and is shown as the mail has it. Where the zone is
/// not known it says "local time". Then the zone of the last place that is known serves to put things in order, and for nothing else.
nonisolated final class FolderTrip: @unchecked Sendable {
    let stops: [Stop]
    /// Set once, at the end of `init`.
    private(set) var days: [TripDay] = []
    let home: TimeZone
    let state: FolderState
    private let legs: [Stop]

    private init(_ state: FolderState, _ stops: [Stop], _ home: TimeZone) {
        self.state = state; self.stops = stops; self.home = home
        let held = stops.filter { !$0.leg.cancelled }
        legs = held.isEmpty ? stops : held
        days = Self.group(stops.flatMap { s in (s.leg.part == Leg.partEnd ? [] : [TripRow(stop: s, ends: false, at: begins(s))]) + (s.returns ? [TripRow(stop: s, ends: true, at: lands(s)!)] : []) })
    }
    /// In the order of the journey. Who flies across the date line can have the same day twice.
    private static func group(_ rows: [TripRow]) -> [TripDay] {
        let sorted = rows.enumerated().sorted { a, b in
            let x = a.element, y = b.element
            return (x.at, x.ends ? 1 : 0, x.stop.entry.id, a.offset) < (y.at, y.ends ? 1 : 0, y.stop.entry.id, b.offset)
        }.map(\.element)
        var out: [(Day, [TripRow])] = []
        for r in sorted {
            let d = r.ends ? r.stop.endDay! : r.stop.day
            if out.last?.0 == d { out[out.count - 1].1.append(r) } else { out.append((d, [r])) }
        }
        return out.map { TripDay(day: $0.0, rows: $0.1) }
    }

    private func guess(_ d: Day) -> TimeZone {
        let known = stops.filter { $0.leg.moves && !$0.leg.cancelled && !$0.leg.to.zone.isEmpty && ($0.endDay ?? $0.day) <= d }
        guard let last = known.max(by: { ($0.endDay ?? $0.day) < ($1.endDay ?? $1.day) }) else { return home }
        return Zones.of(last.leg.to.zone) ?? home
    }
    /// The zone of the place on `d`, or blank while no booking says it. A stay that was left says nothing, and of two on one day the one that says a
    /// zone counts.
    func zoneOn(_ d: Day) -> String {
        var best: (day: Day, zone: String)?
        for s in stops where s.day <= d && !s.leg.cancelled {
            let end = s.endDay.flatMap { $0 <= d ? $0 : nil }, zone = s.leg.moves ? s.leg.to.zone : s.leg.from.zone, day = end ?? s.day
            if s.leg.type == Leg.stay, end != nil { continue }
            if best.map({ day > $0.day || day == $0.day && $0.zone.isEmpty }) ?? true { best = (day, zone) }
        }
        return best?.zone ?? ""
    }
    private func at(_ t: Moment, _ zone: String) -> Date { t.date(Zones.of(zone) ?? guess(t.day)) }
    private static let noon = 720

    func begins(_ s: Stop) -> Date {
        let t = at(Moment(s.boardsDay, s.time ?? s.boards ?? Self.noon), s.leg.from.zone)
        guard s.leg.type == Leg.stay else { return t }
        // "From 15:00" does not mean before the landing of that day.
        return (legs.filter { $0.leg.moves && $0.endDay == s.day }.compactMap(lands) + [t]).max()!
    }
    private func lands(_ s: Stop) -> Date? { s.endDay.map { at(Moment($0, s.endTime ?? Self.noon), s.leg.last.zone) } }
    /// How long a ticket is still at hand after the arrival.
    private static let ticket: TimeInterval = 2 * 3_600
    /// When the ticket of `s` is over: two hours after it arrives, or without that time at the end of the day at the place.
    func ticketOver(_ s: Stop) -> Date {
        let zone = s.leg.last.zone
        guard let end = s.endTime, s.endDay != nil || s.time != nil else { return at(Moment((s.endDay ?? s.day).plus(days: 1), 0), zone) }
        if let a = lands(s) { return a + Self.ticket }
        // An arrival without its day is the first such time after the start.
        let same = at(Moment(s.day, end), zone)
        return (same < begins(s) ? at(Moment(s.day.plus(days: 1), end), zone) : same) + Self.ticket
    }

    private func place(_ s: TripSpot, _ way: Bool) -> String {
        [s.terminal.isEmpty ? nil : "terminal \(s.terminal)", s.gate.isEmpty ? nil : way ? "gate \(s.gate)" : "platform \(s.gate)"].compactMap(\.self).map { ", \($0)" }.joined()
    }

    private func moments(_ s: Stop) -> [TripMoment] {
        let l = s.leg, from = l.from.zone, start = begins(s), stop = s.time.map { " \(Self.shown($0))" } ?? ""
        func end(_ d: Day, _ zone: String) -> Date { at(Moment(d.plus(days: 1), 0), zone) }
        func one(_ words: String, _ day: Day, _ at: Date, _ until: Date, ends: Bool = false, role: String = "start", time: String? = nil) -> TripMoment {
            TripMoment(stop: s, words: words, day: day, at: at, until: until, ends: ends, role: role, time: time)
        }
        if l.moves {
            let where_ = place(l.from, l.type == Leg.flight)
            var out: [TripMoment] = []
            for (word, t, role) in [("Boarding", l.boards, "boarding"), ("Gate closes", l.closes, "gate")] {
                if let c = Self.clock(t), let m = early(s, c) { out.append(one("\(word) \(Self.shown(c))\(where_)", m.day, at(m, from), at(m, from), role: role, time: Self.shown(c))) }
            }
            out.append(one(([l.title(s.entry.words) + (s.time.map { " leaves \(Self.shown($0))" } ?? s.boards.map { ", boarding \(Self.shown($0))" } ?? "") + where_, l.notCovered ? l.coverLine(s.start) : ""].filter { !$0.isEmpty }).joined(separator: ". "), s.boardsDay, start, s.time == nil ? end(s.day, from) : start, role: "departure", time: (s.time ?? s.boards).map(Self.shown)))
            out[out.count - 1].boards = s.boards != nil
            if let t = s.endTime, let a = lands(s) {
                let to = l.to.name.isEmpty ? l.to.code : l.to.name
                out.append(one((l.type == Leg.flight ? "Lands " : "Arrives ") + Self.shown(t) + (to.isEmpty ? "" : " in \(to)"), s.endDay!, a, a, role: "arrival", time: Self.shown(t)))
            }
            return out
        }
        if l.type == Leg.stay || l.type == Leg.car {
            let name = l.name.isEmpty ? "your hotel" : l.name
            // Nobody picks a car up hours after the time without a word, so the return comes up by itself.
            let over = l.type == Leg.car && s.time != nil ? min(end(s.day, from), start + Self.late) : end(s.day, from)
            var out = l.part == Leg.partEnd ? [] : [one(l.type == Leg.car ? l.pickUp() + (s.time.map { ", \(Self.shown($0))" } ?? "") : "Check in at \(name)" + (s.time.map { " from \(Self.shown($0))" } ?? ""), s.day, start, over, role: "start", time: s.time.map(Self.shown))]
            if let d = s.endDay, let a = lands(s) {
                let t = s.endTime
                out.append(one((l.type == Leg.car ? l.giveBack() : "Check out of \(name)") + (t.map { " by \(Self.shown($0))" } ?? ""), d, a, t == nil ? end(d, l.last.zone) : a, ends: true, role: "end", time: t.map(Self.shown)))
            }
            return out
        }
        if s.time == nil { return [] }
        return [one(l.title(s.entry.words) + stop, s.day, start, visited(s, start), role: "start", time: s.time.map(Self.shown))]
    }

    private static let visit: TimeInterval = 2 * 3_600
    /// How long before a booking the notice of the day comes, and when it is time to look at it.
    static func lead(_ type: String) -> TimeInterval { type == Leg.flight ? 3 * 3_600 : 3_600 }
    /// When a visit is over: a table and most else two hours after it began, an event at its end or four hours later.
    private func visited(_ s: Stop, _ start: Date) -> Date {
        guard s.leg.type == Leg.event else { return start + Self.visit }
        return lands(s).flatMap { s.endTime != nil && $0 > start ? $0 : nil } ?? start + 2 * Self.visit
    }
    /// True when a visit that has begun gives way: the next booking of `others` is so near that it is time to go.
    func gives(_ m: TripMoment, _ others: [TripMoment], _ now: Date) -> Bool {
        Leg.visits.contains(m.stop.leg.type) && m.at <= now && others.contains { $0.stop.entry.id != m.stop.entry.id && $0.at > m.at && now >= $0.at - Self.lead($0.stop.leg.type) }
    }

    /// The bookings that were cancelled, at the time at which they were booked.
    func lost() -> [TripMoment] {
        stops.filter { $0.leg.cancelled && $0.leg.part != Leg.partEnd && !replaced($0) }.flatMap { s in
            let l = moments(s).filter { $0.role == "departure" || $0.role == "start" }
            return l.isEmpty ? [untimed(s)] : l
        }
    }
    /// Another booking of that kind on about that day stands for the one that was cancelled, unless it goes elsewhere.
    private func replaced(_ s: Stop) -> Bool {
        func other(_ a: TripSpot, _ b: TripSpot) -> Bool { a.known && b.known && !BookingTerms.near(a, b) }
        return stops.contains { o in !o.leg.cancelled && o.leg.kin == s.leg.kin && abs(o.day.days(to: s.day)) <= 1 && !(s.leg.moves && (other(s.leg.from, o.leg.from) || other(s.leg.to, o.leg.to))) }
    }
    private func untimed(_ s: Stop) -> TripMoment { TripMoment(stop: s, words: s.leg.title(s.entry.words), day: s.day, at: begins(s), until: at(Moment(s.day.plus(days: 1), 0), s.leg.from.zone)) }

    /// A longer stop between two journeys is no change.
    private static let longest = 180
    /// "7 minutes to change in Kornmark" with the minutes, when the next journey leaves from where `s` arrives.
    func change(_ s: Stop) -> (minutes: Int, words: String)? {
        guard s.leg.moves, !s.leg.cancelled else { return nil }
        let then = legs.filter { $0.leg.moves && $0.entry.id != s.entry.id && begins($0) > begins(s) && Self.here(s.leg.to, $0.leg.from) && Self.together(s.leg, $0.leg) }.min { begins($0) < begins($1) }
        guard let then, let gap = Self.gap(s.leg.end, then.start), (0...Self.longest).contains(gap) else { return nil }
        return (gap, "\(Self.spoken(gap)) to change in \(s.leg.to.name.isEmpty ? s.leg.to.code : s.leg.to.name)")
    }

    /// The moments of every booking that holds, also those that are over.
    func allMoments() -> [TripMoment] { stops.filter { !$0.leg.cancelled }.flatMap { moments($0) } }
    /// True when the person said that `m` is done.
    func closed(_ m: TripMoment) -> Bool {
        let role = Closing.role(m.role), s = m.stop
        if role.isEmpty || state.closings.isEmpty { return false }
        let ids = state.chain(s.entry).map(\.id)
        return state.closings.contains { $0.holds(role, s.leg, m.ends ? s.endDay ?? s.day : s.day, (m.ends ? s.endTime : s.time).map(Self.shown), s.entry.words, ids) }
    }
    /// The bookings of the kinds without a `TripMoment` when no mail gives a time: they still have a day.
    func timeless() -> [TripMoment] {
        stops.filter { !$0.leg.cancelled && $0.time == nil && !$0.leg.moves && $0.leg.type != Leg.stay && $0.leg.type != Leg.car }
            .map(untimed)
    }
    /// How long after its time a rental can still be picked up.
    private static let late: TimeInterval = 3 * 3_600
    /// When boarding of `s` begins, where it is also known when it leaves.
    func boarded(_ s: Stop) -> Date? { Self.clock(s.leg.boards).flatMap { b in early(s, b) ?? s.time.map { _ in Moment(s.day, b) } }.map { at($0, s.leg.from.zone) } }
    /// When `s` leaves, where that is known.
    func leaves(_ s: Stop) -> Date? { s.time.map { _ in begins(s) } }
    /// The last time the clocks show `t` before it leaves.
    private func early(_ s: Stop, _ t: Int) -> Moment? { s.time.flatMap { t <= $0 ? Moment(s.day, t) : s.ahead(t) ? Moment(s.day.plus(days: -1), t) : nil } }

    /// What comes next, and what comes after that for another booking. Two with the same day, time and place are one line.
    func next(_ now: Date) -> [TripMoment] {
        let l = lines(now)
        guard let first = l.first else { return [] }
        let n = first.stop.leg.number
        let then = l.first { $0.stop.entry.id != first.stop.entry.id && ($0.stop.leg.number.isEmpty || $0.stop.leg.number != n) }
        return [first] + (then.map { [$0] } ?? [])
    }
    func inOrder(_ l: [TripMoment]) -> [TripMoment] { l.enumerated().sorted { ($0.element.at, $0.offset) < ($1.element.at, $1.offset) }.map(\.element) }
    /// When the first of what is still to come is over, and what is next may be another thing.
    func changes(_ now: Date) -> Date? {
        // A visit gives way when the next one is near, so that is a change as well.
        allMoments().flatMap { [$0.until, $0.at - Self.lead($0.stop.leg.type)] }.filter { $0 > now }.min()
    }
    /// All that is still to come, in its order. Two with the same day, time and place are one line.
    func lines(_ now: Date) -> [TripMoment] {
        let open = allMoments().filter { $0.until > now && !closed($0) }, sorted = inOrder(open.filter { !gives($0, open, now) })
        func placeOf(_ m: TripMoment) -> TripSpot { let l = m.stop.leg, s = l.type == Leg.car && !m.ends ? l.branch(false) : l.from; return s.known ? s : { var x = s; x.name = l.name; return x }() }
        func samePlace(_ a: TripSpot, _ b: TripSpot) -> Bool {
            (!a.address.isEmpty && !b.address.isEmpty && Leg.plain(a.address) == Leg.plain(b.address)) ||
            (!a.name.isEmpty && !b.name.isEmpty && Leg.plain(a.name) == Leg.plain(b.name))
        }
        func same(_ m: TripMoment, _ o: TripMoment) -> Bool { m.day == o.day && m.at == o.at && (BookingTerms.oneVisit(m.stop.entry, o.stop.entry) || !BookingTerms.apart(m.stop.entry, o.stop.entry) &&
            (samePlace(placeOf(m), placeOf(o)) || samePlace(m.stop.leg.to, o.stop.leg.to))) }
        return sorted.enumerated().filter { i, m in !sorted[..<i].contains { same($0, m) } }.map(\.element)
    }

    /// The first of `days` that is not over yet.
    func current(_ now: Date) -> Int {
        days.firstIndex { d in
            d.rows.contains { r in
                let s = r.stop, z = r.ends ? s.leg.last.zone : s.leg.from.zone, today = Day(now, Zones.of(z) ?? guess(d.day))
                return today <= (r.ends || s.returns ? d.day : max(d.day, s.endDay ?? d.day))
            }
        } ?? days.count
    }

    /// True from the day after the last one.
    func over(_ now: Date) -> Bool {
        legs.allSatisfy { s in let d = max(s.day, s.endDay ?? s.day); return Day(now, Zones.of(s.leg.last.zone) ?? guess(d)) > d }
    }

    private static let tightest = 120, day = 1_440
    /// Two things that travel on from the same place, with less time between them than there was.
    func tight(_ now: Date) -> [Tight] {
        let ways = legs.filter { $0.leg.moves && !$0.leg.cancelled }.enumerated().sorted { (begins($0.element), $0.offset) < (begins($1.element), $1.offset) }.map(\.element)
        return ways.compactMap { a in
            guard let b = ways.first(where: { $0.entry.id != a.entry.id && begins($0) > begins(a) && Self.here(a.leg.to, $0.leg.from) && Self.together(a.leg, $0.leg) }),
                  let gap = Self.gap(a.leg.end, b.start) else { return nil }
            let first = Self.gap(a.firstEnd, b.firstStart)
            guard begins(b) > now, gap <= Self.day, gap < 0 || first.map { gap < $0 } == true && gap < Self.tightest else { return nil }
            let town = b.leg.from.name.isEmpty ? "" : " in \(b.leg.from.name)", next = b.leg.type == a.leg.type ? "next \(b.leg.type)" : b.leg.type
            let t = "Your \(a.leg.type) arrives\(town) at \(a.endTime.map(Self.shown) ?? ""), and the \(next) leaves at \(b.time.map(Self.shown) ?? "")."
            let more = gap < 0 ? " That is before you arrive." : " That leaves \(Self.spoken(gap))." + (first.flatMap { $0 > 0 ? " It was \(Self.spoken($0)) before the change." : nil } ?? "")
            return Tight(words: t + more, arrives: a, leaves: b, gap: gap)
        }
    }
    private static func here(_ a: TripSpot, _ b: TripSpot) -> Bool { !a.code.isEmpty && !b.code.isEmpty ? a.code == b.code : !a.name.isEmpty && Leg.plain(a.name) == Leg.plain(b.name) }
    private static func together(_ a: Leg, _ b: Leg) -> Bool {
        let x = a.people.map(\.name).filter { !$0.isBlank }, y = b.people.map(\.name).filter { !$0.isBlank }
        return x.isEmpty || y.isEmpty || x.contains { n in y.contains { Riders.same(n, $0) } }
    }
    /// Both are times of one place, so no zone is needed.
    private static func gap(_ end: String, _ start: String) -> Int? {
        guard let a = Moment(end), let b = Moment(start) else { return nil }
        return a.day.days(to: b.day) * day + b.minute - a.minute
    }

    /// Whose word it is, and that nobody looks at the board of the airport.
    func from(_ s: Stop) -> String {
        let board = s.leg.moves ? " Check the board." : ""
        if s.entry.added { return "You added this." + board }
        if s.entry.said { return "You said this in a chat on \(state.day(s.entry.at).short)." + board }
        if s.entry.mine, !MissingTime.wrote(s.entry) { return "You wrote this." + board }
        guard let m = state.mail(s.entry) else { return "" }
        if m.isPaper {
            let title = FolderPapers.title(m).map { "From the paper \"\($0)\"" } ?? "From a paper you added on \(TripFrame.monthDay(state.day(m.at)))"
            return title + "." + board
        }
        // A rental's mail often comes from a team name, so the company the booking names says better whose it is.
        let who = s.leg.type == Leg.car && !s.leg.name.isEmpty ? s.leg.name : m.name.isBlank ? Providers.domain(m.sender) : m.name
        return "From \(m.own ? "your own" : Self.whose(who)) mail of \(state.day(m.at).short)." + board
    }
    /// "Kestrel Cars' mail", "Casa Azulina's mail".
    static func whose(_ name: String) -> String { name.hasSuffix("s") || name.hasSuffix("S") ? "\(name)'" : "\(name)'s" }

    /// The bookings as `TripFrame` reads them, with the day of the mail each comes from.
    func booked() -> [TripBooking] {
        stops.map { s in TripBooking(id: s.entry.id, leg: s.leg, start: s.start, mail: s.entry.added || s.entry.said || s.entry.mine ? nil : state.mail(s.entry).map { state.day($0.at) }) }
    }

    /// True when the source of `s` is a paper rather than a mail.
    func paper(_ s: Stop) -> Bool { state.mail(s.entry)?.isPaper == true }

    /// The mails and papers that `s` comes from.
    func mails(_ s: Stop) -> Set<Int> { Set(state.chain(s.entry).filter { !$0.said && !$0.posted }.flatMap { e in [e.mail] + [state.mail(e)?.part].compactMap(\.self) }.filter { $0 > 0 }) }

    /// The tickets and passes of `s`: the papers it comes from, and those of its mails, as on Android.
    func papers(_ s: Stop) -> [FolderMail] {
        let from = mails(s)
        return state.papers.filter { p in p.file != nil && (from.contains(p.id) || p.part.map(from.contains) == true) }
    }

    func said(_ now: Date) -> String {
        if let n = next(now).first { return "Next: \(n.words), on \(n.day.full)." }
        return stops.allSatisfy(\.leg.cancelled) ? "All bookings of this trip are cancelled." : over(now) ? "This trip is over." : "Nothing more is booked for this trip."
    }

    /// "Friday 19 March".
    static func on(_ d: Day) -> String { String(d.full.dropLast(5)) }
    static func shown(_ minutes: Int) -> String { String(format: "%02d:%02d", minutes / 60, minutes % 60) }
    /// Minutes of the day in "06:15" or "T06:15".
    static func clock(_ s: String) -> Int? {
        let t = s.hasPrefix("T") ? String(s.dropFirst()) : s
        guard t.count == 5, let m = t.wholeMatch(of: /([0-9]{2}):([0-9]{2})/), let h = Int(m.1), let min = Int(m.2), h < 24, min < 60 else { return nil }
        return h * 60 + min
    }
    static func spoken(_ minutes: Int) -> String {
        let h = minutes / 60, m = minutes % 60
        return [h == 0 ? "" : h == 1 ? "1 hour" : "\(h) hours", m == 0 && h > 0 ? "" : m == 1 ? "1 minute" : "\(m) minutes"].filter { !$0.isEmpty }.joined(separator: " ")
    }

    /// True when the booking `o` covers the part that `s`'s ticket says it does not.
    private static func covers(_ o: Stop, _ s: Stop) -> Bool {
        guard o.entry.sure, !o.leg.cancelled, o.leg.moves, !o.leg.notCovered, s.leg.notCovered, o.day == s.day else { return false }
        if !o.leg.booking.isEmpty && !s.leg.booking.isEmpty && Leg.plain(o.leg.booking) == Leg.plain(s.leg.booking) { return false }
        func place(_ l: Leg, _ from: Bool) -> String { let p = from ? l.from : l.to; return Leg.plain(p.name.isEmpty ? p.code : p.name) }
        let of = place(o.leg, true), ot = place(o.leg, false), sf = place(s.leg, true), st = place(s.leg, false)
        return !of.isEmpty && !ot.isEmpty && of == sf && ot == st
    }
    private static func coverPart(_ part: CoverPart, _ start: String, _ l: Leg) -> Bool {
        guard FolderCheck.date(part.start) == FolderCheck.date(start) else { return false }
        func same(_ a: String, _ b: String) -> Bool { !a.isEmpty && !b.isEmpty && Leg.plain(a) == Leg.plain(b) }
        return same(part.from, l.from.name.isEmpty ? l.from.code : l.from.name) && same(part.to, l.to.name.isEmpty ? l.to.code : l.to.name)
    }

    /// Only appointments that the person wrote in: days at home, not a journey. One that a mail or a letter confirms counts, and so does one
    /// over several days. They make no trip of a folder by themselves, see `FolderState.journey`.
    var ownDays: Bool {
        stops.allSatisfy { Leg.visits.contains($0.leg.type) && ($0.leg.end.isEmpty || $0.leg.end.prefix(10) == $0.start.prefix(10)) } && stops.count { !$0.entry.added && !$0.entry.said } < 2
    }

    /// True when `old` names another day or another time than `new`. The same day that only got its time did not move. `day` stands for a `new` without one.
    private static func moved(_ old: String, _ new: String, day: Day? = nil) -> Bool {
        func time(_ s: String) -> Int? { FolderCheck.time(s).map { $0.hour * 60 + $0.minute } ?? clock(s) }
        if let d = FolderCheck.date(old), let on = FolderCheck.date(new) ?? day, d != on { return true }
        return time(old).map { $0 != time(new) } ?? false
    }

    /// The journey, when at least two bookings that hold have a day and a place. With `least` 1 also a single one, to know when it is.
    static func of(_ state: FolderState, _ home: TimeZone, least: Int = 2, doubts: Bool = true) -> FolderTrip? {
        let stops = (doubts ? state.planEntries : state.plans).compactMap { e -> Stop? in
            var steps: [(String, Leg)] = []
            for n in state.chain(e) {
                guard let l = Leg.of(n) else { if let last = steps.last { steps.append(last) }; continue }
                guard let old = steps.last else { steps.append((n.value, l)); continue }
                let held = FolderState.held(old.0, n.value)
                steps.append((held, old.1.with(l, sameStart: Bookings.sameStart(held, old.0))))
            }
            guard let last = steps.last, FolderCheck.date(last.0) != nil, last.1.from.known || last.1.to.known || !last.1.name.isEmpty else { return nil }
            let (start, leg) = last
            let before = steps.last { moved($0.0, start) }?.0 ?? e.was.flatMap { e.mine && FolderCheck.date($0) != nil && moved($0, start) ? $0 : nil } ?? ""
            let endBefore = steps.last { moved($0.1.end, leg.end, day: FolderCheck.date(start)) }?.1.end ?? ""
            return Stop(entry: e, leg: leg, start: start, before: before, endBefore: endBefore, firstStart: steps[0].0, firstEnd: steps.first { !$0.1.end.isEmpty }?.1.end ?? "")
        }
        guard stops.count >= least else { return nil }
        let known = stops.flatMap { [$0.leg.from, $0.leg.to] }.filter { !$0.zone.isEmpty && !$0.name.isEmpty }
        func zoned(_ s: TripSpot, _ more: String) -> TripSpot {
            if !s.zone.isEmpty || !s.known && more.isEmpty { return s }
            var s = s
            let zones = known.filter { k in names(k.name).contains { holds("\(s.name) \(s.address) \(more)", $0) } }.map(\.zone).reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }
            s.zone = zones.count == 1 ? zones[0] : ""
            return s
        }
        let fixed = stops.map { s in
            var l = returned(found(state, s.entry, s.leg))
            l.from = zoned(l.from, l.moves ? "" : l.name); l.to = zoned(l.to, "")
            if state.lost.contains(s.entry.id) { l.cancelled = true }
            return s.with(l)
        }
        let cleared = fixed.map { s -> Stop in
            guard s.leg.notCovered else { return s }
            let done = state.coverSteps.contains { e in state.stepDone(e) && CoverPart.parse(e.plan).map { coverPart($0, s.start, s.leg) } == true }
            guard done || fixed.contains(where: { $0.entry.id != s.entry.id && covers($0, s) }) else { return s }
            var l = s.leg; l.notCovered = false; l.coverQuote = ""; return s.with(l)
        }
        return FolderTrip(state, cleared, home)
    }
    /// A rental's branch with the address that `RentalBranch` found, while no mail gives one.
    private static func found(_ state: FolderState, _ e: FolderEntry, _ l: Leg) -> Leg {
        guard l.type == Leg.car, l.from.address.isEmpty, let p = state.place(e), !p.address.isEmpty else { return l }
        var l = l
        l.from.name = l.from.name.isEmpty ? p.at : l.from.name
        l.from.address = p.address; l.from.hours = l.from.hours.isEmpty ? p.hours : l.from.hours
        l.from.site = p.site; l.from.seen = p.on; l.from.lat = p.lat; l.from.lon = p.lon
        return l
    }
    /// A rental that goes back to the desk where it began: what is known of that desk counts for the return too. Hours that were looked up stay
    /// with the address that was looked up.
    private static func returned(_ l: Leg) -> Leg {
        guard l.type == Leg.car, BookingTerms.oneDesk(l.to, l.from) else { return l }
        var l = l
        if l.to.phone.isEmpty { l.to.phone = l.from.phone }
        if l.to.hours.isEmpty, l.from.site.isEmpty { l.to.hours = l.from.hours }
        if l.to.zone.isEmpty { l.to.zone = l.from.zone }
        return l
    }
    /// "Lisbon Airport" is in Lisbon, so a hotel with that town in its address has the same clocks.
    private static func names(_ s: String) -> [String] {
        let words = s.split { $0 == " " || $0 == "-" || $0 == "/" }.map(String.init)
        return (0..<words.count).map { words[..<(words.count - $0)].joined(separator: " ") }.filter { $0.count >= 4 }
    }
    private static func holds(_ text: String, _ name: String) -> Bool { Finder(#"(?i)(?<!\p{L})"# + NSRegularExpression.escapedPattern(for: name) + #"(?!\p{L})"#).hit(text) }
}
