import Foundation

/// Holds a booking that a model read against its mail. The day, the time, the number and the places have to stand there. The rest is left out
/// when it does not.
nonisolated enum PlanCheck {
    private static let longest = 20 * 60
    private static let blanks = Finder(#"\s+"#)
    private static func small(_ s: String) -> String { blanks.replacing(s) { _ in " " } }

    /// `e` with its checked `Leg`. `at` is where its sentence stands in `text`, and `sent` the day of the mail.
    /// True when the day of `value` stands in `text`. A booking whose day stands nowhere in its source can only be a guess, and nobody can say
    /// that it is right.
    static func dayIn(_ value: String, _ text: String) -> Bool { FolderCheck.date(value).map { d in FolderDates.find(text).contains { $0.names(d) } } ?? false }

    static func of(_ e: FolderEntry, _ text: String, _ at: NSRange, _ sent: Day, said: Bool = false, fixedDay: Day? = nil) -> FolderEntry {
        let told = PassRows.told(text)
        return check(rowed(e, told), told, text, at, sent, said, fixedDay)
    }

    /// `e` with the times that its pass has, where a model took one for another or left boarding out. A time that it does not have
    /// stays, and one that nobody read stays out: the text can speak of a second flight.
    private static func rowed(_ e: FolderEntry, _ told: PassRows.Told?) -> FolderEntry {
        guard let told, var l = Leg.raw(e), l.moves, let day = FolderCheck.date(e.value), let t = FolderCheck.time(e.value).map({ $0.hour * 60 + $0.minute }), t == told.leaves || told.other(t) else { return e }
        if let b = told.boards { l.boards = FolderTrip.shown(b) }
        if let c = told.closes { l.closes = FolderTrip.shown(c) }
        if let a = told.lands, endClock(l.end) != a { l.end = FolderTrip.shown(a) }
        var out = e
        out.value = day.iso + "T" + FolderTrip.shown(told.leaves); out.plan = l.text
        return out
    }

    private static func check(_ e: FolderEntry, _ told: PassRows.Told?, _ text: String, _ at: NSRange, _ sent: Day, _ said: Bool, _ fixedDay: Day?) -> FolderEntry {
        var doubtful = e
        doubtful.doubt = .compare
        guard let l = Leg.raw(e), let day = FolderCheck.date(e.value) else { return doubtful }
        let time = FolderCheck.time(e.value), all = small(text)
        // A boarding pass often has only the time of boarding, which a model takes for the departure.
        if l.moves, let t = time.map({ $0.hour * 60 + $0.minute }), !departs(text, t), l.boards == FolderTrip.shown(t) || boards(text, t) {
            // With two times of boarding it has to stand in the sentence, or it can be that of the other flight.
            if boardings(text).count > 1, !FolderCheck.clock(e.quote, (t / 60, t % 60)) { return doubtful }
            var day_ = e, leg = l
            leg.boards = FolderTrip.shown(t); day_.value = day.iso; day_.plan = leg.text
            return check(day_, told, text, at, sent, said, fixedDay)
        }
        if l.moves, let t = time.map({ $0.hour * 60 + $0.minute }), shuts(text, t), !departs(text, t) { return doubtful }
        func stands(_ s: String) -> Bool { !s.isEmpty && all.range(of: small(s), options: .caseInsensitive) != nil }
        // Longer ones are found by themselves. A short one could be anything, so it has to be in the sentence or follow its name, like
        // "Terminal 1" or "T1".
        let near = ([FolderCheck.around(text, at, 3)] + (l.moves ? PassRows.lines(text) : [])).joined(separator: "\n")
        func found(_ s: String) -> Bool {
            guard !s.isEmpty else { return false }
            if s.count > 2 { return FolderCheck.has(text, s) }
            return FolderCheck.has(e.quote, s) || Finder(#"(?<!\p{L})(?:\p{L}{4,}[ .:]{1,3}|\p{Lu})"# + NSRegularExpression.escapedPattern(for: s) + #"(?![\p{L}\p{N}])"#).hit(near)
        }
        func kept(_ s: String) -> String { found(s) ? s : "" }
        /// A pass prints it in capitals.
        func printed(_ s: String) -> String { found(s) || s.count > 2 && FolderCheck.has(text.uppercased(), s.uppercased()) ? s : "" }
        func spot(_ s: TripSpot) -> TripSpot {
            var s = s
            s.terminal = printed(s.terminal); s.gate = printed(s.gate)
            if l.moves, PassRows.otherTerminal(text, s.terminal) { s.terminal = "" }
            if l.moves, PassRows.otherGate(text, s.gate) { s.gate = "" }
            if !stands(s.address) { s.address = "" }
            if !FolderCheck.has(text, s.phone) { s.phone = "" }
            if !stands(s.hours) { s.hours = "" }
            return s
        }
        func there(_ s: TripSpot) -> Bool { !s.known || (s.code.isEmpty ? s.name.isEmpty || stands(s.name) : FolderCheck.has(text, s.code) || stands(s.name)) }
        let start = time.map { Moment(day, $0.hour * 60 + $0.minute) }
        let right = named(day, e.quote, text, at, sent, said: said, fixedDay: fixedDay) && (time.map { FolderCheck.clock(e.quote, $0) || l.moves && $0.hour * 60 + $0.minute == told?.leaves } ?? true) && !(l.moves && time.map { PassRows.loose(text, $0.hour * 60 + $0.minute) } == true)
            && (l.number.isEmpty || Leg.plain(all).contains(Leg.plain(l.number))) && there(l.from) && there(l.to) && (l.name.isEmpty || stands(l.name))
            && (start.map { Zones.real($0, l.from.zone) } ?? true)
        guard right, let end = end(l, day, start, text, at, sent) else { return doubtful }
        let endTime = endClock(l.end)
        let rows = tableRows(l, text)
        // The words are those of a timetable. In the mail of a rental or a room "an" and "ab" stand beside any time: "Abholung an der Station um 10:00".
        var startBad = l.moves && time.map { wrongRole(text, $0.hour * 60 + $0.minute, .depart) } == true
        var endBad = l.moves && endTime.map { wrongRole(text, $0, .arrive) } == true
        if let rows {
            let dep = rowTime(rows.fromLine, .depart), arr = rowTime(rows.toLine, .arrive)
            let fromDates = FolderDates.find(rows.fromLine), toDates = FolderDates.find(rows.toLine)
            let startMinute = time.map { $0.hour * 60 + $0.minute }
            switch dep {
            case .ambiguous: startBad = true
            case .one(let t): if let startMinute, t != startMinute { startBad = true }
            case .none: if let startMinute, !rolePrinted(text, startMinute, .depart) { startBad = true }
            }
            if let time, !fromDates.isEmpty, !FolderCheck.named(e.value, rows.fromLine, sent, said, fixedDay, paper: text) { startBad = true }
            switch arr {
            case .ambiguous: endBad = true
            case .one(let t): if let endTime, t != endTime { endBad = true }
            case .none: if let endTime, !rolePrinted(text, endTime, .arrive) { endBad = true }
            }
            let endDay = FolderCheck.date(l.end) ?? FolderCheck.date(end)
            if endTime != nil, let endDay, !toDates.isEmpty, !FolderDates.find(rows.toLine, text).contains(where: { $0.names(endDay) && !$0.unsure }) { endBad = true }
        }
        if startBad || endBad {
            var out = e
            out.doubt = .compare
            if startBad { out.value = day.iso }
            var leg = l
            if endBad { leg.end = FolderCheck.date(l.end)?.iso ?? "" }
            if FolderTrip.clock(l.boards).map({ boards(text, $0) }) != true { leg.boards = "" }
            leg.closes = ""
            out.plan = leg.text
            return out
        }
        var shut = ""
        if let c = FolderTrip.clock(l.closes), let s = start, FolderCheck.clock(text, (c / 60, c % 60)) {
            let before = (s.minute - c + 1_440) % 1_440
            if before <= 180 { shut = l.closes }
        }
        let boarding = Self.endClock(l.boards).flatMap { FolderCheck.clock(text, ($0 / 60, $0 % 60)) ? $0 : nil }
        if start == nil, let c = FolderTrip.clock(l.closes), let b = boarding, FolderCheck.clock(text, (c / 60, c % 60)), (c - b + 1_440) % 1_440 <= 180 { shut = l.closes }
        var checked = l
        checked.from = spot(l.from); checked.to = spot(l.to); checked.booking = kept(l.booking); checked.end = end; checked.boards = boarding.map(FolderTrip.shown) ?? ""; checked.closes = shut
        checked.people = l.people.filter { stands($0.name) }.map { Rider(name: $0.name, seat: kept($0.seat)) }
        var out = e
        out.doubt = nil
        if e.words.contains(where: \.isNumber) { out.words = "" }
        out.plan = checked.text
        return out
    }

    /// True when the text says that something leaves at the minute `t`.
    static func departs(_ text: String, _ t: Int) -> Bool { rolePrinted(text, t, .depart) && !boards(text, t) && !shuts(text, t) }
    /// True when `b` is at most three hours after `a`, also over midnight.
    static func soon(_ a: Int, _ b: Int) -> Bool { (b - a + 1440) % 1440 <= 180 }
    /// True when the text says only that something closes at the minute `t`, as "Departure gate closes 13:55".
    static func shuts(_ text: String, _ t: Int) -> Bool { let l = said(text, t); return !l.isEmpty && l.allSatisfy(ends) }
    /// What stands before each `t` on its line, from the time before it on.
    private static func said(_ text: String, _ t: Int) -> [String] {
        rows(text).flatMap { line in
            let l = timesIn(line), n = line as NSString
            return l.indices.filter { l[$0].minute == t }.map { i in let from = i == 0 ? 0 : l[i - 1].at.upperBound; return n.substring(with: NSRange(location: from, length: l[i].at.location - from)) }
        }
    }
    private static let closeWord = Finder(#"(?i)(?<!\p{L})(?:clos(?:es?|ed|ing)|schlie(?:ß|ss)\p{L}*|cierra|cierre|ferme|fermeture|chiude|chiusura|sluit\p{L}*|encerra\p{L}*|lukke\p{L}*)(?!\p{L})"#)
    /// Beside boarding these are its end too. Elsewhere they can be a place, as in "Berlin bis Wien".
    private static let endWord = Finder(#"(?i)(?<!\p{L})(?:ends?|until|last|endet|ende|bis|fin|hasta|jusqu|fine|fino|tot|einde|fim|slutter)(?!\p{L})"#)
    private static func ends(_ s: String) -> Bool { closeWord.hit(s) || endWord.hit(s) && boardWord.hit(s) }

    private static let short = Finder(#"(?i)\d[ap](?![\p{L}.])"#)
    /// "2:10P", or "2:10 1:30 3:25 PM": which half of the day a time is in is a guess.
    static func halves(_ text: String) -> Bool {
        var with = false, without = false
        for line in text.split(whereSeparator: \.isNewline).map(String.init) {
            let n = line as NSString
            for t in timesIn(line) {
                if short.hit(n.substring(with: NSRange(location: t.at.location, length: min(n.length, t.at.upperBound + 2) - t.at.location))) { return true }
                if n.substring(with: t.at).contains(where: \.isLetter) { with = true } else if t.minute / 60 <= 12 { without = true }
            }
        }
        return with && without
    }
    /// True when the text says that boarding is at the minute `t`.
    static func boards(_ text: String, _ t: Int) -> Bool {
        said(text, t).contains { !ends($0) } && rows(text).contains { line in
            let n = line as NSString
            return timesIn(line).contains { seen in
                guard seen.minute == t, let w = boardWord.places(n.substring(to: seen.at.location)).last, seen.at.location - w.upperBound < 30 else { return false }
                return timesIn(n.substring(with: NSRange(location: w.upperBound, length: seen.at.location - w.upperBound))).isEmpty
            }
        }
    }
    /// The time of boarding in `text`, when it has one and no other.
    static func boarding(_ text: String) -> Int? {
        let all = halves(text) ? [] : boardings(text)
        return all.count == 1 ? all.first : nil
    }
    private static func boardings(_ text: String) -> Set<Int> { Set(rows(text).flatMap { timesIn($0).map(\.minute) }).filter { boards(text, $0) } }
    /// True when the text says that something arrives at the minute `t`.
    static func arrives(_ text: String, _ t: Int) -> Bool { rolePrinted(text, t, .arrive) && !beThere(text, t) }
    /// True when `t` is when the person has to be there: "Please arrive at the gate by 13:20".
    static func beThere(_ text: String, _ t: Int) -> Bool { let l = said(text, t); return !l.isEmpty && l.allSatisfy(there.hit) }
    private static let there = Finder(#"(?i)\b(?:arrive|be)\b.*\b(?:gate|airport|check-in|security|station|platform)\b"#)
    /// The words for boarding, but not the pass or the group of it.
    private static let boardWord = Finder(#"(?i)\b(?:boarding(?! ?(?:pass|card|group|zone))(?: time| starts| from| at)?|board by|einstieg|einsteigen|embarque|embarquement|imbarco|instappen|ombordstig\w*)\b"#)

    /// The lines of `text`, and those of its columns.
    private static func rows(_ text: String) -> [String] { text.split(whereSeparator: \.isNewline).map(String.init) + PassRows.lines(text) }

    private enum Role { case depart, arrive }
    private enum RowTime { case none, ambiguous, one(Int) }
    private struct Rows { let fromLine: String, toLine: String }

    private static func endClock(_ s: String) -> Int? {
        if let t = FolderCheck.time(s) { return t.hour * 60 + t.minute }
        return FolderTrip.clock(s)
    }

    private static let markerWord = Finder(#"\p{L}+"#)
    private static let departWords: Set = ["ab", "abflug", "abfahrt", "dep", "depart", "departs", "departure", "vertrek", "vertrekt", "partenza", "partida", "salida", "avgang", "afgang", "lahtee", "odjazd", "wyjazd", "vyjezd", "odjezd", "出发"]
    private static let arriveWords: Set = ["an", "arr", "arrive", "arrives", "arrival", "arriva", "arrivee", "aankomst", "landt", "arrivo", "llegada", "ankomst", "ankunft", "per", "przyjazd", "dojazd", "prijezd", "到达"]

    static func plainWord(_ s: String) -> String { s.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: Locale(identifier: "en_US_POSIX")).lowercased() }

    /// Which end of a stop a time stands by, from the word beside it (ab, an, departs, arrives and their kin), or nil when it cannot say.
    private static func roleNear(_ line: String, _ at: NSRange) -> Role? {
        let markers = markerWord.all(in: line).compactMap { m -> (Role, NSRange)? in
            let w = plainWord(m.groups[0] ?? "")
            if departWords.contains(w) { return (.depart, m.at) }
            if arriveWords.contains(w) { return (.arrive, m.at) }
            return nil
        }
        if markers.isEmpty { return nil }
        let before = markers.filter { $0.1.location + $0.1.length <= at.location }.max { $0.1.upperBound < $1.1.upperBound }
        if let before, at.location - before.1.upperBound <= 30 { return before.0 }
        let after = markers.filter { $0.1.location >= at.location + at.length }.min { $0.1.location < $1.1.location }
        if let after, after.1.location - at.upperBound <= 16 { return after.0 }
        return nil
    }

    private static let clockAt = Finder(#"(?<![\d.,:])(\d{1,2})(?:[.:h](\d{2}))?\s*(am|pm|AM|PM|a\.m|p\.m|A\.M|P\.M)?(?![\d:])"#)

    /// The times on one line, with dates masked out so 17.12. is no time.
    static func timesIn(_ line: String) -> [(minute: Int, at: NSRange)] {
        var mask = Array(line.utf16)
        for d in FolderDates.find(line) {
            for i in max(0, d.at.location)..<min(mask.count, d.at.location + d.at.length) { mask[i] = 32 }
        }
        let clean = String(decoding: mask, as: UTF16.self)
        return clockAt.all(in: clean).compactMap { m in
            let g = m.groups, mins = g[2] ?? "", half = String((g[3] ?? "").lowercased().prefix(1))
            if mins.isEmpty && half.isEmpty { return nil }
            guard let h = Int(g[1] ?? ""), let min = Int(mins.isEmpty ? "0" : mins) else { return nil }
            let hour = half == "p" ? (h < 12 ? h + 12 : h) : half == "a" && h == 12 ? 0 : h
            guard (0...23).contains(hour), (0...59).contains(min) else { return nil }
            return (hour * 60 + min, m.at)
        }
    }

    /// Lines with the two stop names kept apart, one stop per row.
    private static func tableRows(_ l: Leg, _ text: String) -> Rows? {
        guard l.moves else { return nil }
        let lines = text.components(separatedBy: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        func has(_ line: String, _ s: TripSpot) -> Bool {
            (!s.code.isEmpty && FolderCheck.has(line, s.code)) || (!s.name.isEmpty && small(line).lowercased().contains(small(s.name).lowercased()))
        }
        func rowsOf(_ stop: TripSpot, _ other: TripSpot) -> [String] { lines.filter { has($0, stop) && !has($0, other) } }
        let from = rowsOf(l.from, l.to), to = rowsOf(l.to, l.from)
        if from.isEmpty || to.isEmpty { return nil }
        let fromTimed = from.filter { !timesIn($0).isEmpty }, toTimed = to.filter { !timesIn($0).isEmpty }
        let a: String
        if fromTimed.count == 1 { a = fromTimed[0] } else if from.count == 1 { a = from[0] } else { return nil }
        let b: String
        if toTimed.count == 1 { b = toTimed[0] } else if to.count == 1 { b = to[0] } else { return nil }
        return a != b ? Rows(fromLine: a, toLine: b) : nil
    }

    private static func rowTime(_ line: String, _ wanted: Role) -> RowTime {
        let times = timesIn(line)
        if times.isEmpty { return .none }
        let opposite: Role = wanted == .depart ? .arrive : .depart
        if times.count == 1 { return roleNear(line, times[0].at) == opposite ? .ambiguous : .one(times[0].minute) }
        let marked = times.filter { roleNear(line, $0.at) == wanted }
        return marked.count == 1 ? .one(marked[0].minute) : .ambiguous
    }

    /// True when the time stands only beside the opposite end at any place in the text.
    private static func wrongRole(_ text: String, _ minute: Int, _ wanted: Role) -> Bool {
        let opposite: Role = wanted == .depart ? .arrive : .depart
        let roles = rows(text).flatMap { line in timesIn(line).filter { $0.minute == minute }.map { roleNear(line, $0.at) } }
        return roles.contains { $0 == opposite } && !roles.contains { $0 == wanted }
    }

    /// True when a role word stands beside `minute` somewhere in the text, as "ab 23:17" in a column table.
    private static func rolePrinted(_ text: String, _ minute: Int, _ wanted: Role) -> Bool {
        rows(text).flatMap { line in timesIn(line).filter { $0.minute == minute }.map { roleNear(line, $0.at) } }.contains { $0 == wanted }
    }

    /// True when the sentence names `d`, or when it names no day and `d` is the one that stands nearest above it, as in a table.
    private static func named(_ d: Day, _ quote: String, _ text: String, _ at: NSRange, _ sent: Day, said: Bool = false, fixedDay: Day? = nil) -> Bool {
        if let fixedDay { return d == fixedDay }
        if !FolderDates.find(quote, text).isEmpty || !FolderDates.weekdays(quote).isEmpty || (said && !FolderDates.near(quote).isEmpty) { return FolderCheck.named(d.iso, quote, sent, said, paper: text) }
        let whole = text as NSString, above = whole.substring(to: at.location) as NSString
        guard let last = FolderDates.find(above as String, text).last else { return false }
        let from = above.range(of: "\n", options: .backwards, range: NSRange(location: 0, length: last.at.location)), lineStart = from.location == NSNotFound ? 0 : from.upperBound
        let to = above.range(of: "\n", range: NSRange(location: last.at.upperBound - 1, length: above.length - last.at.upperBound + 1)), lineEnd = to.location == NSNotFound ? above.length : to.location
        return FolderCheck.named(d.iso, above.substring(with: NSRange(location: lineStart, length: lineEnd - lineStart)), sent, false, paper: text)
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
        return landing(l, day, start, d, t, text, near: FolderCheck.around(text, at, 6), named: named)
    }

    /// When a way that begins on `day` at `start` ends at the minute `t`. `d` is the day that a model read for it, and `named` says that the text has it.
    static func landing(_ l: Leg, _ day: Day, _ start: Moment?, _ d: Day?, _ t: Int, _ text: String, near: String = "", named: Bool = false) -> String? {
        let alone = "T" + Leg.clock((t / 60, t % 60))
        guard let start else { return alone }
        func fits(_ x: Moment) -> Bool? { Zones.minutes(start, l.from.zone, x, l.to.zone).map { (1...longest).contains($0) } }
        let days = [-1, 0, 1, 2].map { Moment(day.plus(days: $0), t) }
        if fits(days[0]) != nil {
            if let d, d != day, FolderDates.find(near).contains(where: { $0.names(d) }), fits(Moment(d, t)) == false { return nil }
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
