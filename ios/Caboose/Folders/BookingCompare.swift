import Foundation

/// What of a booking does not agree with its paper, or with a ticket of it: both values, where each comes from, and the bookings that a tap
/// would keep. Pure, so both phones give the same from the same cases in `booking-compare.json`.
nonisolated enum BookingCompare {
    /// `entry` is the booking as it then stands, or nil when it stays as it is.
    /// `also` are the others about it that change too. `part`: what a rental without a return is, see `FolderWork.rental`.
    struct Choice: Equatable, Sendable { let label: String, entry: FolderEntry?; var also: [FolderEntry] = [], part = "" }
    /// `lines` stand under one another, the first says what to compare. `line` says the same in one line, for a row without the choices.
    struct Note: Equatable, Sendable { let lines: [String], line: String, choices: [Choice] }

    private typealias Change = (Leg, String) -> (Leg, String)
    /// `read` is what the page has, `printed` what the source has as it stands there, and `uses` the bookings with the values of the source.
    private struct Point {
        let what: String, read: String, printed: String, uses: [(label: String, change: Change)]
        var open = false
        /// The value stands nowhere in the source, so nobody can say that it is right.
        var guess = false
    }

    static let out = "Leave it out", open = "Leave it open", right = "This is right", keepAll = "Keep what Caboose read", useAll = "Use the other values"
    private static let most = 3

    /// "Mail from Nordbahn, 4 Feb", or the name of the paper with its day.
    static func source(_ m: FolderMail, _ zone: TimeZone) -> String { (m.isPaper || SourceLabel.name(m) == SourceLabel.own ? "" : "Mail from ") + SourceLabel.of(m, zone: zone) }

    /// The two times or places that two mails tell for the one booking of `c`, with their mails. A choice puts right each entry that says
    /// otherwise. Nil when they agree.
    static func card(_ c: MomentCard.Card, _ s: FolderState) -> Note? {
        typealias Told = (value: String, entry: FolderEntry)
        func from(_ e: FolderEntry) -> String { s.mail(e).map { source($0, s.zone) } ?? "The \(s.from(e))" }
        func note(_ what: String, _ told: [Told], _ put: (FolderEntry, Told) -> FolderEntry) -> Note? {
            let l = once(told.map { "\(from($0.entry)): \($0.value)" }), each = once(told.map(\.value)).compactMap { v in told.first { $0.value == v } }
            guard each.count > 1 else { return nil }
            let choices = each.map { o in
                var seen = Set<Int>()
                let all = told.filter { $0.value != o.value && seen.insert($0.entry.id).inserted }.map { put($0.entry, o) }
                return Choice(label: o.value, entry: all.first, also: Array(all.dropFirst()))
            }
            return Note(lines: ["Compare the \(what)"] + l, line: "Compare the \(what): \(each.map(\.value).joined(separator: " or "))?", choices: choices)
        }
        let ends = c.role == "end", all = s.given.filter { c.sources.contains($0.id) }
        // Only the rental itself is put right: what the person says of it counts more than a mail about its end.
        if c.legType == Leg.car, ends, let end = s.rentalEnds.first(where: { c.sources.contains($0.rental) && !$0.asks }), let rental = s.given.first(where: { $0.id == end.rental }),
           let n = note("time", end.by.sorted { $0.time < $1.time }.compactMap { t in s.given.first { $0.id == t.entry }.map { (t.time, $0) } }, { timed($0.id == rental.id ? $0 : rental, c, $1.value) }) {
            return Note(lines: n.lines, line: n.line, choices: n.choices.map { Choice(label: $0.label, entry: $0.entry) })
        }
        if c.times.count > 1 {
            return note("time", all.compactMap { e in
                let t = ends ? Leg.of(e).flatMap { l in FolderCheck.time(l.end).map(Leg.clock) ?? FolderTrip.clock(l.end).map(FolderTrip.shown) } : FolderCheck.time(e.value).map(Leg.clock)
                return t.map { ($0, e) }
            }.sorted { $0.value < $1.value }) { timed($0, c, $1.value) }
        }
        guard c.places.count > 1 else { return nil }
        func order(_ v: String) -> Int { c.places.firstIndex(of: v) ?? c.places.count }
        return note("place", all.compactMap { e in
            guard let l = Leg.of(e) else { return nil }
            let spot = MomentCard.spot(l, ends)
            return spot.address.isBlank ? nil : (MomentCard.desk(spot), e)
        }.sorted { order($0.value) < order($1.value) }) { e, o in
            guard var leg = Leg.of(e), let right = Leg.of(o.entry).map({ MomentCard.spot($0, ends) }) else { return e }
            if ends, leg.to.known { leg.to = right } else { leg.from = right }
            var e = e; e.plan = leg.text; return e
        }
    }

    /// `e` with the time `t` for the moment of `c`.
    static func timed(_ e: FolderEntry, _ c: MomentCard.Card, _ t: String) -> FolderEntry {
        var e = e
        if c.role == "end", var leg = Leg.of(e) { leg.end = "\(c.day.iso)T\(t)"; e.plan = leg.text } else { e.value = at(e.value.isEmpty ? c.day.iso : e.value, t) }
        return e
    }

    /// What of the doubtful `e` is not in its mail.
    static func of(_ e: FolderEntry, _ state: FolderState) -> Note? {
        guard !e.sure, let leg = Leg.of(e) else { return nil }
        let m = state.mail(e), from = m.map { source($0, state.zone) } ?? "The \(state.from(e))"
        let read = m.map { FolderPapers.speaker($0, state.mails).text } ?? "", text = read.isBlank ? e.quote : read
        return note(e, leg, points(e, leg, text, Day(e.at, state.zone)), "Caboose read", from)
            ?? Note(lines: ["Compare it with its source", "\(from): Caboose could not check this booking."], line: "Compare it: Caboose could not check this booking.", choices: [Choice(label: right, entry: nil)])
    }

    /// What the ticket with the ride `r` has otherwise than the page has it by now for `s`.
    static func ticket(_ r: TicketMatch.Ride, _ s: Stop, _ state: FolderState) -> Note? {
        if s.doubtful { return of(s.entry, state) }
        var e = s.entry, l: [Point] = []
        guard let leg = Leg.of(e) else { return nil }
        if let day = FolderCheck.date(r.entry.value), day != s.day {
            l.append(Point(what: "day", read: TripFrame.short(s.day), printed: TripFrame.short(day), uses: [(TripFrame.short(day), { onDay($0, $1, day) })]))
        }
        if let time = FolderCheck.time(r.entry.value).map(Leg.clock), let now = s.time.map(FolderTrip.shown), time != now {
            l.append(Point(what: "time", read: now, printed: time, uses: [(time, { ($0, at($1, time)) })]))
        }
        let n = r.leg.number
        if !n.isEmpty, !s.leg.number.isEmpty, Leg.plain(n) != Leg.plain(s.leg.number) {
            l.append(Point(what: "number", read: s.leg.number, printed: n, uses: [(n, { x, v in var x = x; x.number = n; return (x, v) })]))
        }
        e.value = s.start
        return note(e, leg, l, state.mail(e).map { source($0, state.zone) } ?? "This page", "This ticket", keep: "Keep the other values")
    }

    /// The seat that a later mail has beside that of the ticket. Nobody can say for whom it is, so there is nothing to choose.
    static func seat(_ ride: [Rider], _ later: [Rider], _ from: String) -> Note {
        func seats(_ l: [Rider]) -> String { let s = once(l.map(\.seat).filter { !$0.isBlank }).joined(separator: " and "); return s.isEmpty ? "no seat" : s }
        return Note(lines: ["Compare the seat", "This ticket: \(seats(ride))", "\(from): \(seats(later))"], line: "Compare the seat: \(seats(ride)) or \(seats(later))?", choices: [])
    }

    private static func note(_ e: FolderEntry, _ leg: Leg, _ l: [Point], _ mine: String, _ theirs: String, keep: String = keepAll) -> Note? {
        if l.isEmpty { return nil }
        let w = once(l.map(\.what)), what = w.count == 1 ? w[0] : w.dropLast().joined(separator: ", ") + " and " + w[w.count - 1], head = "Compare the \(what)"
        func with(_ uses: [Change]) -> FolderEntry {
            let (x, v) = uses.reduce((leg, e.value)) { old, f in f(old.0, old.1) }
            var e = e; e.value = v; e.plan = x.text; return e
        }
        let one = l.count == 1 ? l[0] : nil
        let stay = l.contains(where: \.guess) ? [] : [Choice(label: one.map { $0.open ? open : "Keep \($0.read)" } ?? keep, entry: nil)]
        let use = one.map { p in p.uses.map { u in Choice(label: u.label == out ? out : "Use \(u.label)", entry: with([u.change])) } }
            ?? (l.allSatisfy { $0.uses.count == 1 } ? [Choice(label: useAll, entry: with(l.map { $0.uses[0].change }))] : [])
        func missing(_ p: Point) -> Bool { !p.open && (p.uses.isEmpty || p.uses.contains { $0.label == out }) }
        func say(_ p: Point) -> String { p.open ? "not sure of \(p.printed)" : missing(p) ? "\(p.read) is not in its source" : "\(p.read) or \(p.printed)" }
        let line: String
        if let one {
            line = "\(head): \(say(one))\(one.open || missing(one) ? "." : "?")"
        } else if l.allSatisfy(missing) {
            line = "\(head): \(l.map(\.read).joined(separator: ", ")) are not in its source."
        } else {
            line = "\(head): \(l.map(say).joined(separator: ", "))."
        }
        return Note(lines: [head] + l.flatMap { ["\(mine): \($0.read)", "\(theirs): \($0.printed)"] }, line: line, choices: stay + use)
    }

    private static func once<T: Hashable>(_ l: [T]) -> [T] { var seen = Set<T>(); return l.filter { seen.insert($0).inserted } }
    private static func at(_ v: String, _ t: String) -> String { "\(v.prefix(10))T\(t)" }
    /// The booking on `d`. A way ends as long after it as before, and an end that is over by then says nothing any more.
    private static func onDay(_ l: Leg, _ v: String, _ d: Day) -> (Leg, String) {
        var x = l
        if let end = FolderCheck.date(l.end), let old = FolderCheck.date(v) {
            if l.moves { x.end = end.plus(days: old.days(to: d)).iso + l.end.dropFirst(10) } else if end < d { x.end = "" }
        }
        return (x, d.iso + v.dropFirst(10))
    }

    private static func points(_ e: FolderEntry, _ l: Leg, _ text: String, _ sent: Day) -> [Point] {
        guard let day = FolderCheck.date(e.value) else { return [] }
        let at_ = FolderCheck.find(text, e.quote), near = at_ == nil ? text : e.quote, time = FolderCheck.time(e.value)
        var out: [Point] = []
        // The day of a row of a table stands above it.
        let own = FolderDates.find(near, text), above = own.isEmpty ? at_.map { (text as NSString).substring(to: $0.location) } : nil
        let head = above ?? near, seen = above.map { Array(FolderDates.find($0, text).suffix(1)) } ?? own
        if !seen.isEmpty, !(above == nil ? FolderCheck.named(day.iso, near, sent, false, paper: text) : seen.contains { $0.names(day) }) {
            func dated(_ y: Int?, _ m: Int, _ d: Int) -> Day? { Day(String(format: "%04d-%02d-%02d", y ?? day.year, m, d)) }
            let days = once(seen.flatMap { s in [dated(s.year, s.month, s.day), s.unsure ? dated(s.year, s.day, s.month) : nil].compactMap(\.self) }.filter { $0 != day }).prefix(most)
            if !days.isEmpty {
                out.append(Point(what: "day", read: TripFrame.short(day), printed: either(seen.map { (head as NSString).substring(with: $0.at).trimmingCharacters(in: .whitespacesAndNewlines) }),
                                 uses: days.map { d in (TripFrame.short(d), { onDay($0, $1, d) }) }, guess: !PlanCheck.dayIn(e.value, text)))
            }
        }
        func lines(_ s: String) -> [String] { s.split(whereSeparator: \.isNewline).map(String.init) }
        func times(_ s: [String]) -> [String] { once(s.flatMap { PlanCheck.timesIn($0) }.map { FolderTrip.shown($0.minute) }) }
        func rows(_ s: TripSpot) -> [String] { lines(text).filter { r in !s.name.isEmpty && r.range(of: s.name, options: .caseInsensitive) != nil || !s.code.isEmpty && FolderCheck.has(r, s.code) } }
        let start = time.map(Leg.clock), ends = (FolderCheck.time(l.end).map { $0.hour * 60 + $0.minute } ?? FolderTrip.clock(l.end.hasPrefix("T") ? String(l.end.dropFirst()) : l.end)).map(FolderTrip.shown)
        if time.map({ !FolderCheck.clock(near, $0) }) ?? true {
            var said = times(lines(near))
            if said.isEmpty, time == nil, l.moves { said = times(rows(l.from)) }
            said = Array(said.filter { $0 != start && $0 != ends }.prefix(most))
            if !said.isEmpty {
                out.append(Point(what: "time", read: start ?? "no sure time", printed: either(said), uses: said.map { t in (t, { ($0, at($1, t)) }) }, open: time == nil))
            } else if let start { out.append(Point(what: "time", read: start, printed: "not there", uses: [(Self.out, { ($0, String($1.prefix(10))) })])) }
        }
        func small(_ s: String) -> String { s.split(whereSeparator: \.isWhitespace).joined(separator: " ") }
        let all = small(text)
        func stands(_ s: String) -> Bool { all.range(of: small(s), options: .caseInsensitive) != nil }
        func there(_ s: TripSpot) -> Bool { !s.known || (s.code.isEmpty ? s.name.isEmpty || stands(s.name) : FolderCheck.has(text, s.code) || !s.name.isEmpty && stands(s.name)) }
        // A booking that has no place and no name left would vanish from the trip.
        func gone(_ what: String, _ read: String, _ drop: @escaping (inout Leg) -> Void) {
            var x = l
            drop(&x)
            let stays = x.from.known || x.to.known || !x.name.isEmpty
            out.append(Point(what: what, read: read, printed: "not there", uses: stays ? [(Self.out, { y, v in var y = y; drop(&y); return (y, v) })] : []))
        }
        if !l.number.isEmpty, !Leg.plain(all).contains(Leg.plain(l.number)) { gone("number", l.number) { $0.number = "" } }
        if !l.name.isEmpty, !stands(l.name) { gone(l.type == Leg.car ? "company" : "name", l.name) { $0.name = "" } }
        let both = !there(l.to)
        if !there(l.from) { gone("place", l.from.shown) { $0.from = TripSpot(); if both { $0.to = TripSpot() } } }
        if both, l.to.shown != l.from.shown { gone("place", l.to.shown) { $0.to = TripSpot() } }
        if out.isEmpty, ends == nil {
            let last = FolderCheck.date(l.end)
            let where_ = l.moves ? rows(l.to) : last.map { d in lines(text).filter { r in FolderDates.find(r, text).contains { $0.names(d) } } } ?? []
            let said = times(where_).filter { $0 != start }.prefix(most)
            if !said.isEmpty {
                out.append(Point(what: l.moves ? "arrival" : "time of the end", read: "no sure time", printed: either(Array(said)), uses: said.map { t in
                    (t, { x, v in var x = x; x.end = last.map { "\($0.iso)T\(t)" } ?? (start.map { t > $0 } == true ? "\(v.prefix(10))T\(t)" : "T\(t)"); return (x, v) })
                }, open: true))
            }
        }
        return out
    }
    private static func either(_ l: [String]) -> String { once(l).prefix(most).joined(separator: " or ") }
}
