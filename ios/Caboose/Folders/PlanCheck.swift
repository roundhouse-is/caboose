import Foundation

/// Holds a booking that a model read against its mail. The day, the time, the number and the places have to stand there. The rest is left out
/// when it does not.
nonisolated enum PlanCheck {
    private static let longest = 20 * 60
    private static let blanks = Finder(#"\s+"#)
    private static func small(_ s: String) -> String { blanks.replacing(s) { _ in " " } }

    /// `e` with its checked `Leg`. `at` is where its sentence stands in `text`, and `sent` the day of the mail.
    static func of(_ e: FolderEntry, _ text: String, _ at: NSRange, _ sent: Day, said: Bool = false) -> FolderEntry {
        var doubtful = e
        doubtful.doubt = .compare
        guard let l = Leg.of(e), let day = FolderCheck.date(e.value) else { return doubtful }
        let time = FolderCheck.time(e.value), all = small(text)
        func stands(_ s: String) -> Bool { !s.isEmpty && all.range(of: small(s), options: .caseInsensitive) != nil }
        // Longer ones are found by themselves. A short one could be anything, so it has to be in the sentence or follow its name, like
        // "Terminal 1" or "T1".
        let near = FolderCheck.around(text, at, 3)
        func found(_ s: String) -> Bool {
            guard !s.isEmpty else { return false }
            if s.count > 2 { return FolderCheck.has(text, s) }
            return FolderCheck.has(e.quote, s) || Finder(#"(?<!\p{L})(?:\p{L}{4,}[ .:]{1,3}|\p{Lu})"# + NSRegularExpression.escapedPattern(for: s) + #"(?![\p{L}\p{N}])"#).hit(near)
        }
        func kept(_ s: String) -> String { found(s) ? s : "" }
        func spot(_ s: TripSpot) -> TripSpot {
            var s = s
            s.terminal = kept(s.terminal); s.gate = kept(s.gate)
            if !stands(s.address) { s.address = "" }
            if !FolderCheck.has(text, s.phone) { s.phone = "" }
            return s
        }
        func there(_ s: TripSpot) -> Bool { !s.known || (s.code.isEmpty ? s.name.isEmpty || stands(s.name) : FolderCheck.has(text, s.code) || stands(s.name)) }
        let start = time.map { Moment(day, $0.hour * 60 + $0.minute) }
        let right = named(day, e.quote, text, at, sent, said: said) && (time.map { FolderCheck.clock(e.quote, $0) } ?? true)
            && (l.number.isEmpty || Leg.plain(all).contains(Leg.plain(l.number))) && there(l.from) && there(l.to) && (l.name.isEmpty || stands(l.name))
            && (start.map { Zones.real($0, l.from.zone) } ?? true)
        guard right, let end = end(l, day, start, text, at, sent) else { return doubtful }
        var shut = ""
        if let c = FolderTrip.clock(l.closes), let s = start, FolderCheck.clock(text, (c / 60, c % 60)) {
            let before = (s.minute - c + 1_440) % 1_440
            if before <= 180 { shut = l.closes }
        }
        var checked = l
        checked.from = spot(l.from); checked.to = spot(l.to); checked.booking = kept(l.booking); checked.end = end; checked.closes = shut
        checked.people = l.people.filter { stands($0.name) }.map { Rider(name: $0.name, seat: kept($0.seat)) }
        var out = e
        out.doubt = nil
        if e.words.contains(where: \.isNumber) { out.words = "" }
        out.plan = checked.text
        return out
    }

    /// True when the sentence names `d`, or when it names no day and `d` is the one that stands nearest above it, as in a table.
    private static func named(_ d: Day, _ quote: String, _ text: String, _ at: NSRange, _ sent: Day, said: Bool = false) -> Bool {
        if !FolderDates.find(quote).isEmpty || !FolderDates.weekdays(quote).isEmpty || (said && !FolderDates.near(quote).isEmpty) { return FolderCheck.named(d.iso, quote, sent, said) }
        let whole = text as NSString, above = whole.substring(to: at.location) as NSString
        guard let last = FolderDates.find(above as String).last else { return false }
        let from = above.range(of: "\n", options: .backwards, range: NSRange(location: 0, length: last.at.location)), lineStart = from.location == NSNotFound ? 0 : from.upperBound
        let to = above.range(of: "\n", range: NSRange(location: last.at.upperBound - 1, length: above.length - last.at.upperBound + 1)), lineEnd = to.location == NSNotFound ? above.length : to.location
        return FolderCheck.named(d.iso, above.substring(with: NSRange(location: lineStart, length: lineEnd - lineStart)), sent, false)
    }

    /// When it ends, as far as the mail says so. "" when it does not, and a time without a day when the day is not clear. Nil when the mail
    /// names a day on which it cannot end.
    private static func end(_ l: Leg, _ day: Day, _ start: Moment?, _ text: String, _ at: NSRange, _ sent: Day) -> String? {
        let t = FolderCheck.time(l.end).map { $0.hour * 60 + $0.minute } ?? FolderTrip.clock(l.end), d = FolderCheck.date(l.end)
        if let t, !FolderCheck.clock(text, (t / 60, t % 60)) { return "" }
        // A mail with the way out and the way back names more days than the one that is meant, so being named is needed but not enough.
        let named = d.map { d in d == day && t != nil || FolderDates.find(text).contains { $0.names(d) && !$0.unsure } } ?? false
        if !l.moves {
            guard let d, named, d >= day else { return "" }
            guard let t else { return d.iso }
            let m = Moment(d, t)
            return start.map { m > $0 } ?? true ? m.iso : ""
        }
        guard let t else { return "" }
        let alone = "T" + Leg.clock((t / 60, t % 60))
        guard let start else { return alone }
        func fits(_ x: Moment) -> Bool? { Zones.minutes(start, l.from.zone, x, l.to.zone).map { (1...longest).contains($0) } }
        let days = [-1, 0, 1, 2].map { Moment(day.plus(days: $0), t) }
        if fits(days[0]) != nil {
            if let d, d != day, FolderDates.find(FolderCheck.around(text, at, 6)).contains(where: { $0.names(d) }), fits(Moment(d, t)) == false { return nil }
            // Both clocks are known, so only one day leaves a journey of less than a day.
            let ok = days.filter { fits($0) == true }
            return ok.count == 1 ? ok[0].iso : alone
        }
        guard let d else { return t > start.minute && !text.contains("+1") ? Moment(day, t).iso : alone }
        if d == day { return t > start.minute ? Moment(d, t).iso : alone }
        return named ? Moment(d, t).iso : alone
    }
}

nonisolated extension FolderCheck {
    /// The lines of `text` from `by` before to `by` after the place `at`.
    static func around(_ text: String, _ at: NSRange, _ by: Int) -> String {
        let whole = text as NSString
        var a = at.location, b = max(at.location, at.upperBound - 1)
        for _ in 0...by {
            if a > 0 { let r = whole.range(of: "\n", options: .backwards, range: NSRange(location: 0, length: a)); a = r.location == NSNotFound ? 0 : r.location }
            if b < whole.length { let r = whole.range(of: "\n", range: NSRange(location: b + 1, length: whole.length - b - 1)); b = r.location == NSNotFound ? whole.length : r.location }
        }
        return whole.substring(with: NSRange(location: a, length: b - a))
    }
}
