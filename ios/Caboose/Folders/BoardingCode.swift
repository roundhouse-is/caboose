import Foundation

/// One flight in the code of a boarding pass. It has no time. `cut`: `name` filled its field, so its end may be missing.
nonisolated struct CodedFlight: Hashable, Sendable { let name: String, cut: Bool, booking: String, from: String, to: String, number: String, day: Day, seat: String }

/// The code on a boarding pass, in the form that all airlines use (IATA Resolution 792, "BCBP"): flight, day, airports, seat and name. It was
/// written by the airline for a machine, so it is sure where the words of the pass were misread. It never goes to a model or a log.
/// The Android app has the same rules, and both read flight-card.json.
nonisolated enum BoardingCode {
    private static let head = 23, leg = 37, ahead = 60

    /// The flights in `value`, or none when it is no such code. The code has the day of the year and no year. That comes from the day the pass was
    /// made, which most codes have, else from the days with a year that the paper has `printed`, else from the day the paper came, `near`.
    static func of(_ value: String, near: Day, printed: [Day] = []) -> [CodedFlight] {
        let v = Array(value)
        guard v.count >= head + leg, v[0] == "M", let count = v[1].wholeNumberValue, (1...4).contains(count) else { return [] }
        func trim(_ s: ArraySlice<Character>) -> String { String(s).trimmingCharacters(in: .whitespaces) }
        let name = trim(v[2..<22]), cut = v[21] != " ", made = made(v, near)
        var out: [CodedFlight] = [], at = head
        for _ in 0..<count {
            guard v.count >= at + leg else { return out }
            func f(_ a: Int, _ b: Int) -> String { trim(v[(at + a)..<(at + b)]) }
            let from = f(7, 10), to = f(10, 13), line = f(13, 16), flight = bare(f(16, 21)), seat = bare(f(25, 29))
            guard airport(from), airport(to), (2...3).contains(line.count), flight.contains(where: \.isNumber), let n = Int(f(21, 24)), let day = day(n, near, made, printed), let more = Int(f(35, 37), radix: 16), more >= 0 else { return [] }
            out.append(CodedFlight(name: name, cut: cut, booking: f(0, 7), from: from, to: to, number: "\(line) \(flight)", day: day, seat: seat.contains(where: \.isNumber) ? seat : ""))
            at += leg + more
        }
        return out
    }
    private static func bare(_ s: String) -> String { String(s.drop { $0 == "0" }) }
    private static func airport(_ s: String) -> Bool { s.count == 3 && s.allSatisfy { $0.isASCII && $0.isUppercase } }
    private static func day(_ year: Int, _ n: Int) -> Day? {
        guard n >= 1, let d = Day(String(format: "%04d-01-01", year))?.plus(days: n - 1), d.year == year else { return nil }
        return d
    }
    /// The day on which the pass was made: the last digit of its year and the day of that. A pass is made before its paper comes.
    private static func made(_ v: [Character], _ near: Day) -> Day? {
        let at = head + leg
        func f(_ a: Int, _ b: Int) -> String { String(v[(at + a)..<(at + b)]) }
        guard let size = Int(f(-2, 0), radix: 16), size >= 11, v.count >= at + 11, v[at] == ">", let own = Int(f(2, 4), radix: 16), own >= 7, let year = v[at + 7].wholeNumberValue, let n = Int(f(8, 11)) else { return nil }
        return stride(from: near.year + 1, through: near.year - 9, by: -1).filter { $0 % 10 == year }.compactMap { day($0, n) }.first { $0 <= near.plus(days: 2) }
    }
    /// Nobody has a pass more than `ahead` days before the flight, so without another word it is the last such day until then.
    private static func day(_ n: Int, _ near: Day, _ made: Day?, _ printed: [Day]) -> Day? {
        if let made { return (made.year...(made.year + 8)).compactMap { day($0, n) }.first { $0 >= made.plus(days: -1) } }
        return printed.filter { day($0.year, n) == $0 }.min { abs(near.days(to: $0)) < abs(near.days(to: $1)) }
            ?? stride(from: near.year + 1, through: near.year - 8, by: -1).compactMap { day($0, n) }.first { $0 <= near.plus(days: ahead) }
    }

    /// What `FolderMail.codes` keeps when the codes `values` were found on a paper: what it `had` and the codes of boarding passes. Nil when that is no change.
    static func keep(_ had: [String]?, _ values: [String]) -> [String]? {
        let old = had ?? [], new = values.filter { !of($0, near: Day("1970-01-01")!).isEmpty && !old.contains($0) }
        return new.isEmpty ? nil : (old + new).grouped { $0 }.map(\.key)
    }
    private static func flights(_ m: FolderMail, _ zone: TimeZone) -> [CodedFlight] {
        guard let codes = m.codes, !codes.isEmpty else { return [] }
        let printed = FolderDates.find(m.text).compactMap { s in s.unsure ? nil : s.year.flatMap { Day(String(format: "%04d-%02d-%02d", $0, s.month, s.day)) } }
        return codes.flatMap { of($0, near: Day(m.at, zone), printed: printed) }.grouped { $0 }.map(\.key)
    }

    /// True when a code of a boarding pass was found on `m`.
    static func has(_ m: FolderMail) -> Bool { (m.codes ?? []).contains { !of($0, near: Day("1970-01-01")!).isEmpty } }

    /// True when a code of `m` has the flight `number` on `day`.
    static func on(_ m: FolderMail, _ number: String, _ day: Day, _ zone: TimeZone) -> Bool { flights(m, zone).contains { plain($0.number) == plain(number) && $0.day == day } }

    /// What to check when the words of the paper `m` have another day or seat than its code for the flight `number` on `day`, else blank.
    static func differs(_ m: FolderMail, _ number: String, _ day: Day, _ zone: TimeZone) -> String {
        guard m.isPaper, on(m, number, day, zone) else { return "" }
        let seen = FolderDates.find(m.text).filter { !$0.unsure }
        guard !seen.contains(where: { $0.names(day) }), let other = (1...3).flatMap({ [day.plus(days: -$0), day.plus(days: $0)] }).first(where: { d in seen.contains { $0.names(d) } }) else {
            let has = flights(m, zone).filter { plain($0.number) == plain(number) && $0.day == day && !$0.seat.isEmpty }.map(\.seat), words = PassRows.seats(m.text)
            return has.count != 1 || words.count != 1 || has == words ? "" : "The code of the pass has seat \(has[0]) and its words have seat \(words[0]). Check the seat."
        }
        return "The code of the pass has \(TripFrame.short(day)) and its words have \(TripFrame.short(other)). Check the day."
    }

    /// `all` with what the codes on the boarding passes among `mails` say. What the person wrote or confirmed stays.
    static func known(_ mails: [FolderMail], _ all: [FolderEntry], _ zone: TimeZone) -> [FolderEntry] {
        mails.filter { $0.codes?.isEmpty == false && $0.isPaper && $0.place == .inside }.reduce(all) { l, m in
            let f = flights(m, zone)
            return f.isEmpty ? l : with(m, l, f, fresh: false)
        }
    }

    /// `read`, what a model read on the paper `m`, with what its code says, and with a booking for a flight that nobody read. `beside` are the bookings the folder has.
    static func join(_ m: FolderMail, _ read: [FolderEntry], beside: [FolderEntry], _ zone: TimeZone) -> [FolderEntry] {
        let coded = flights(m, zone)
        guard !coded.isEmpty, m.isPaper else { return read }
        let out = with(m, read, coded, fresh: true), there = out + beside.filter { $0.mail == m.id || m.part != nil && $0.mail == m.part }
        let had = Set(there.compactMap { Leg.of($0) }.filter { $0.type == Leg.flight }.map { plain($0.number) })
        let flights: [[CodedFlight]] = coded.grouped { plain($0.number) + $0.day.iso }.map(\.all).filter { !had.contains(plain($0[0].number)) }
        let alone = Set(coded.map { plain($0.number) + $0.day.iso }).count == 1, told = alone ? PassRows.told(m.text) : nil
        let new = flights.map { l -> FolderEntry in
            let f = l[0]
            var leg = Leg(type: Leg.flight, number: f.number, booking: f.booking, from: spot(f.from), to: spot(f.to), people: Riders.once(l.map { Rider(name: $0.name, seat: $0.seat) }))
            // The times that the pass itself explains, when it is of one flight.
            if alone, let b = PlanCheck.boarding(m.text) { leg.boards = FolderTrip.shown(b) }
            if let told, let a = told.lands { leg.end = PlanCheck.landing(leg, f.day, Moment(f.day, told.leaves), nil, a, m.text) ?? "" }
            return FolderEntry(kind: .plan, words: leg.title(), value: f.day.iso + (told.map { "T" + FolderTrip.shown($0.leaves) } ?? ""), quote: "", mail: m.id, at: m.at, plan: leg.text)
        }
        return out + new
    }
    private static func spot(_ code: String) -> TripSpot { TripSpot(name: code, code: code, zone: Zones.airport(code)) }

    /// `fresh`: a doubt is only that of the check. Later it can also be that a mail has another time.
    private static func with(_ m: FolderMail, _ all: [FolderEntry], _ coded: [CodedFlight], fresh: Bool) -> [FolderEntry] {
        let own = all.indices.filter { all[$0].kind == .plan && !all[$0].said && all[$0].mail == m.id && Leg.of(all[$0])?.type == Leg.flight }
        let lone = own.count == 1 && Set(coded.map { plain($0.number) + $0.day.iso }).count == 1 ? own[0] : nil
        return all.enumerated().map { i, e in
            let part = m.part != nil && e.mail == m.part
            guard e.kind == .plan, !e.said, !e.mine, !e.confirmed, !e.gone, e.mail == m.id || part, let l = Leg.of(e), l.type == Leg.flight else { return e }
            // The mail of the pass may have more flights and other days, so there the number and the day have to agree.
            let day = FolderCheck.date(e.value), found = coded.filter { plain($0.number) == plain(l.number) && (!part || $0.day == day) }
            let mine = found.isEmpty && i == lone && !part ? coded : found
            guard let f = mine.first(where: { $0.day == day }) ?? mine.first else { return e }
            return one(m, e, l, mine.filter { $0.day == f.day }, fresh, alone: Set(coded.map { plain($0.number) + $0.day.iso }).count == 1)
        }
    }

    /// `alone`: the pass has no other flight.
    private static func one(_ m: FolderMail, _ e: FolderEntry, _ l: Leg, _ coded: [CodedFlight], _ fresh: Bool, alone: Bool) -> FolderEntry {
        let f = coded[0], was = FolderCheck.date(e.value), time = FolderCheck.time(e.value).map { $0.hour * 60 + $0.minute }, open = e.doubt != nil
        // The code makes the flight and its day sure, and no time. A time of a doubtful reading is sure only where the pass says what it is. Else it stays and asks.
        let told = alone ? PassRows.told(m.text) : nil
        let boarding = time.map { PlanCheck.boards(m.text, $0) } == true, landing = time.map { PlanCheck.arrives(m.text, $0) } == true
        let leaves = time.flatMap { !open || PlanCheck.departs(m.text, $0) ? $0 : nil } ?? (time == nil || time.map { told?.other($0) == true } == true ? told?.leaves : nil)
        let stays = leaves == nil && !boarding && !landing ? time : nil
        var asks = stays != nil || leaves == nil && time == nil && PassRows.unexplained(m.text)
        func at(_ s: TripSpot, _ code: String) -> TripSpot {
            if s.code == code { return s }
            var o = s; let zone = Zones.airport(code)
            if s.code.isEmpty, !s.name.isEmpty { o.code = code; o.zone = zone.isEmpty ? s.zone : zone; return o }
            return TripSpot(name: code, code: code, terminal: s.terminal, gate: s.gate, zone: zone)
        }
        // A cut name can fit two of one family: then the seat says who it is, and nobody is taken by two names.
        var taken: [Int: String] = [:]
        let people = coded.reduce(into: l.people) { p, c in
            let fit = p.indices.filter { (taken[$0] == nil || !c.cut && taken[$0] == c.name) && Riders.coded(p[$0].name, c.name, cut: c.cut) }
            guard let i = fit.first(where: { !c.seat.isEmpty && bare(p[$0].seat) == c.seat }) ?? fit.first ?? (p.count == 1 && p[0].name.isBlank ? 0 : nil) else { taken[p.count] = c.name; p.append(Rider(name: c.name, seat: c.seat)); return }
            taken[i] = c.name
            p[i] = Rider(name: p[i].name.isBlank ? c.name : p[i].name, seat: c.seat.isEmpty ? p[i].seat : c.seat)
        }
        var leg = l
        if plain(l.number) != plain(f.number) { leg.number = f.number }
        if l.booking.isEmpty { leg.booking = f.booking }
        leg.from = at(l.from, f.from); leg.to = at(l.to, f.to)
        let had = FolderTrip.clock(l.boards)
        if let b = had.flatMap({ !open || PlanCheck.boards(m.text, $0) ? $0 : nil }) ?? (boarding && leaves != time ? time : nil) ?? (alone ? PlanCheck.boarding(m.text).flatMap { b in leaves.map { PlanCheck.soon(b, $0) } == false ? nil : b } : nil) { leg.boards = FolderTrip.shown(b) } else if had != nil { asks = true }
        if FolderTrip.clock(l.closes).map({ FolderCheck.clock(m.text, ($0 / 60, $0 % 60)) }) == false || [l.from.gate, l.from.terminal].contains(where: { !$0.isEmpty && !FolderCheck.has(m.text.uppercased(), $0.uppercased()) }) || PassRows.otherGate(m.text, l.from.gate) || PassRows.otherTerminal(m.text, l.from.terminal) { asks = true }
        if open || was != f.day || l.end.isEmpty {
            let lands = FolderCheck.time(l.end).map { $0.hour * 60 + $0.minute } ?? FolderTrip.clock(l.end) ?? (landing && leaves != time ? time : nil) ?? told?.lands
            if let lands, !open || PlanCheck.arrives(m.text, lands) { leg.end = PlanCheck.landing(l, f.day, (leaves ?? stays).map { Moment(f.day, $0) }, nil, lands, m.text) ?? "" }
            else if let lands { asks = true; if was != f.day { leg.end = "T" + FolderTrip.shown(lands) } } else { leg.end = "" }
        }
        leg.people = Riders.once(people)
        var sure = e
        sure.value = f.day.iso + ((leaves ?? stays).map { "T" + FolderTrip.shown($0) } ?? ""); sure.words = leg.title(); sure.plan = leg.text
        if open, asks { sure.doubt = .compare } else if fresh || leaves == nil { sure.doubt = nil }
        return sure
    }

    /// "NV 0482" and "nv482" are one number.
    private static func plain(_ s: String) -> String {
        let p = Leg.plain(s)
        guard let i = p.dropFirst(2).firstIndex(where: \.isNumber) else { return p }
        return String(p[..<i]) + String(p[i...].drop { $0 == "0" })
    }
}
