import Foundation

/// A stop that the person or the folder's line named. Days are ISO days, empty when nothing gave them yet.
nonisolated struct TripStated: Codable, Hashable, Sendable {
    static let line = "line", mine = "mine"
    var place: String, from = "", to = "", source = TripStated.mine
    init(place: String, from: String = "", to: String = "", source: String = TripStated.mine) { self.place = place; self.from = from; self.to = to; self.source = source }
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        place = try c.decode(String.self, forKey: .place)
        from = try c.decodeIfPresent(String.self, forKey: .from) ?? ""; to = try c.decodeIfPresent(String.self, forKey: .to) ?? ""
        source = try c.decodeIfPresent(String.self, forKey: .source) ?? Self.mine
    }
}

/// What is stored of a trip in `Folder.tripData`: what the person set and the stops of the line. The rest is worked out each time by
/// `TripFrame.of`. `hidden` are gaps and questions the person put away, `dropped` stops of bookings taken off the list as `place|first day`,
/// `seen` the towns the person had on the page. The keys are those of Android, so a backup carries it to either.
nonisolated struct TripData: Codable, Hashable, Sendable {
    var stops: [TripStated] = [], from = "", to = "", who: [String] = [], hidden: [String] = [], dropped: [String] = [], seen: [String] = []
    /// The person tapped Not a trip: no later reading makes it a trip again.
    var not = false
    /// The person turned Your calendar on for this folder: its events inside the frame are read.
    var calendar = false
    /// The person said Not sure yet to When?: the card asks no more.
    var unsure = false
    /// The card came back once with the days a booking gave, and the person kept or changed them.
    var returned = false
    /// The span the mail search last covered, as `TripSearch.Window.key`: a frame that changes it is searched once over the new span.
    var searched = ""
    /// The folder closed by itself after the trip once. Open again is for good: it does not close by itself again.
    var closed = false
    var pack = PackData()
    private enum CodingKeys: String, CodingKey { case stops, from, to, who, hidden, dropped, seen, not, calendar, unsure, returned, searched, closed, pack }
    init(stops: [TripStated] = [], from: String = "", to: String = "", who: [String] = [], hidden: [String] = [], dropped: [String] = [], seen: [String] = [], not: Bool = false, calendar: Bool = false, unsure: Bool = false, returned: Bool = false, searched: String = "", closed: Bool = false) {
        self.stops = stops; self.from = from; self.to = to; self.who = who; self.hidden = hidden; self.dropped = dropped; self.seen = seen; self.not = not
        self.calendar = calendar; self.unsure = unsure; self.returned = returned; self.searched = searched; self.closed = closed
    }
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        stops = try c.decodeIfPresent([TripStated].self, forKey: .stops) ?? []
        from = try c.decodeIfPresent(String.self, forKey: .from) ?? ""; to = try c.decodeIfPresent(String.self, forKey: .to) ?? ""
        who = try c.decodeIfPresent([String].self, forKey: .who) ?? []; hidden = try c.decodeIfPresent([String].self, forKey: .hidden) ?? []
        dropped = try c.decodeIfPresent([String].self, forKey: .dropped) ?? []; seen = try c.decodeIfPresent([String].self, forKey: .seen) ?? []
        not = try c.decodeIfPresent(Bool.self, forKey: .not) ?? false
        calendar = try c.decodeIfPresent(Bool.self, forKey: .calendar) ?? false; unsure = try c.decodeIfPresent(Bool.self, forKey: .unsure) ?? false
        returned = try c.decodeIfPresent(Bool.self, forKey: .returned) ?? false
        searched = try c.decodeIfPresent(String.self, forKey: .searched) ?? ""
        closed = try c.decodeIfPresent(Bool.self, forKey: .closed) ?? false
        pack = try c.decodeIfPresent(PackData.self, forKey: .pack) ?? PackData()
    }
    /// The new flags are written only when on, so a folder of before reads and writes the same.
    func encode(to e: Encoder) throws {
        var c = e.container(keyedBy: CodingKeys.self)
        try c.encode(stops, forKey: .stops); try c.encode(from, forKey: .from); try c.encode(to, forKey: .to); try c.encode(who, forKey: .who)
        try c.encode(hidden, forKey: .hidden); try c.encode(dropped, forKey: .dropped); try c.encode(seen, forKey: .seen)
        try c.encode(not, forKey: .not)
        if calendar { try c.encode(calendar, forKey: .calendar) }
        if unsure { try c.encode(unsure, forKey: .unsure) }
        if returned { try c.encode(returned, forKey: .returned) }
        if !searched.isEmpty { try c.encode(searched, forKey: .searched) }
        if closed { try c.encode(closed, forKey: .closed) }
        if pack != PackData() { try c.encode(pack, forKey: .pack) }
    }
    var text: String { self == TripData() ? "" : (try? JSONEncoder().encode(self)).flatMap { String(data: $0, encoding: .utf8) } ?? "" }
    static func of(_ s: String) -> TripData { s.isBlank ? TripData() : (try? JSONDecoder().decode(TripData.self, from: Data(s.utf8))) ?? TripData() }
}

/// A booking as the frame needs it. `mail` is the day of the mail it comes from, nil when the person put it in.
nonisolated struct TripBooking: Sendable {
    let id: Int, leg: Leg, start: String, mail: Day?
    var day: Day? { FolderCheck.date(start) }
    /// Minutes of the day.
    var time: Int? { FolderCheck.time(start).map { $0.hour * 60 + $0.minute } }
    var endDay: Day? { FolderCheck.date(leg.end) }
    var endTime: Int? { FolderCheck.time(leg.end).map { $0.hour * 60 + $0.minute } ?? FolderTrip.clock(leg.end) }
}

/// An event of the person's calendar. `whole`: it lasts a whole day or more.
nonisolated struct TripEvent: Equatable, Sendable { let title: String, from: Day, to: Day, place: String; var whole = true }

/// A town of the trip with its days: the first night to the morning it is left. `bookings` are ids, those that hold first.
nonisolated struct TripTown: Hashable, Sendable {
    let place: String, from: Day?, to: Day?, source: String, bookings: [Int], cancelled: Bool
    /// Its index in `TripData.stops`, -1 for one from the bookings.
    var stated = -1
    var key: String { "\(place)|\(from?.iso ?? "")" }
}

nonisolated struct TripClash: Hashable, Sendable { let day: Day, words: String }

/// A booking outside the days the person set: the question, and the day the trip would then start or end.
nonisolated struct TripAsk: Hashable, Sendable {
    let words: String, day: Day, end: Bool
    var key: String { "ask:\(words)" }
}

/// Where and when a trip is, who travels, and where each part comes from. Pure, so both phones give the same from the same cases in
/// `trips.json`. See "Each part of the frame" and "Stops" in `docs/design/trip-folder.md`.
nonisolated struct TripFrame: Sendable {
    let stops: [TripTown], first: Day?, last: Day?
    /// Only a month is known, from the line: `first` and `last` are its first and last day.
    let month: Bool
    /// Where the days come from, as the page says it.
    let days: String
    let who: [String], whoLine: String, compare: [TripClash]
    /// Bookings that lie outside the days the person set, as a question for the card.
    let asks: [TripAsk]
    let today: Day

    private var held: [TripTown] { stops.filter { !$0.cancelled } }
    /// The places in their order. Two stops in a row in one place are one to the person, also where they set both.
    var towns: [String] { held.reduce(into: []) { l, s in if l.last.map(Self.plain) != Self.plain(s.place) { l.append(s.place) } } }
    var places: String { towns.joined(separator: ", ") }
    /// The days as the page shows them: "Wed 23 to Wed 30 Dec", or "December 2026".
    var spoken: String { first.map { month ? "\(Self.monthNames[$0.month - 1]) \($0.year)" : Self.span($0, last ?? $0, today) } ?? "" }
    /// The line under the folder's name. Several stops show their names, and the days go under them.
    var line: String { towns.count == 1 ? [places, spoken].filter { !$0.isEmpty }.joined(separator: ", ") : places.isEmpty ? spoken : places }
    var empty: Bool { stops.isEmpty && first == nil }

    /// Stops that bookings brought in since the person last had the page, each with its receipt: "Kornmark added, from Pension Lind's mail".
    func added(_ data: TripData) -> [(town: TripTown, words: String)] {
        guard !data.seen.isEmpty else { return [] }
        return held.filter { s in s.stated < 0 && !data.seen.contains { Self.same($0, s.place) } }.map { ($0, "\($0.place) added, \($0.source.prefix(1).lowercased() + String($0.source.dropFirst()))") }
    }

    /// How far off the trip is on `day`: "in 4 days", "tomorrow", "Day 2 of 8", or empty after it and for a month.
    func soon(_ day: Day) -> String {
        guard let a = first, !month else { return "" }
        let b = last ?? a, off = day.days(to: a)
        if off > 1 { return "in \(off) days" }
        if off == 1 { return "tomorrow" }
        return day <= b ? "Day \(-off + 1) of \(a.days(to: b) + 1)" : ""
    }

    /// The days as a screen reader says them: "Wednesday 23 to Wednesday 30 December".
    var heard: String {
        guard let a = first else { return "" }
        if month { return spoken }
        let b = last ?? a
        func long(_ d: Day) -> String { FolderTrip.on(d) }
        if a == b { return long(a) }
        return a.month == b.month && a.year == b.year ? "\(Self.weekdayNames[a.weekday - 1]) \(a.day) to \(long(b))" : "\(long(a)) to \(long(b))"
    }

    static let set = "You set this", fromLine = "From the folder name", fromCalendar = "From your calendar"
    /// A stop whose bookings are all cancelled leaves the list this long after, unless someone named it.
    private static let goneAfter = 7
    private static let weekdays = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]
    private static let weekdayNames = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]
    static let months = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]
    private static let monthNames = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"]
    /// "Sat 26 Dec".
    static func short(_ d: Day) -> String { "\(weekdays[d.weekday - 1]) \(d.day) \(months[d.month - 1])" }
    /// "12 Dec".
    static func monthDay(_ d: Day) -> String { "\(d.day) \(months[d.month - 1])" }
    /// "Wed 23 to Wed 30 Dec", with the year only when the whole span lies in another year than `today`.
    static func span(_ a: Day, _ b: Day, _ today: Day) -> String {
        let year = a.year != today.year && b.year != today.year ? " \(b.year)" : ""
        if a == b { return short(a) + year }
        if a.month == b.month && a.year == b.year { return "\(weekdays[a.weekday - 1]) \(a.day) to \(weekdays[b.weekday - 1]) \(b.day) \(months[b.month - 1])\(year)" }
        return "\(short(a)) to \(short(b))\(year)"
    }

    /// Words that name the way and not the town, in the names of airports and stations. A last resort, when there is no address.
    private static let ways = Pattern(#"(?i)[\s,-]+(airport|international|lufthavn|flughafen|flygplats|lentoasema|aeroporto|aeropuerto|a\x{00e9}roport|luchthaven|lotnisko|letiště|station|hbf|hauptbahnhof|bahnhof|central|centraal|stasjon|gare|stazione|estaci\x{00f3}n|terminal)$"#)
    private static let postal = Pattern(#"^[A-Za-z]{0,3}[- ]?\d[\dA-Za-z -]*?\s+(\p{L}[\p{L} .'-]*)$"#)

    private static let way = Pattern(#"(?i)(?<!\p{L})(airport|international|intl|aerodrome|lufthavn|flughafen|flygplats|lentoasema|aeroporto|aeropuerto|a\x{00e9}roport|luchthaven|lotnisko|letiště|station|hbf|hauptbahnhof|bahnhof|bhf|central|centraal|stasjon|gare|stazione|estación|estação|terminal)(?!\p{L})"#)
    /// What a map looks for to find where a journey leaves: the airport or the station itself, never only its town.
    static func stop(_ type: String, _ s: TripSpot) -> String {
        if !s.address.isEmpty { return s.address }
        let name = s.name == s.code ? "" : s.name, known = way.first(name) != nil
        if type == Leg.flight {
            guard s.known else { return "" }
            return (name.isEmpty ? [s.code, "airport"] : [name, known ? "" : "airport", s.code]).filter { !$0.isEmpty }.joined(separator: " ") + (s.terminal.isEmpty ? "" : " terminal \(s.terminal)")
        }
        return type == Leg.train && !name.isEmpty && !known ? "\(name) station" : name.isEmpty ? s.code : name
    }

    /// The town of a place: from its address when it has one, else its name without the words of an airport or station.
    static func town(_ s: TripSpot) -> String {
        let parts = s.address.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        if parts.count >= 2 {
            for p in parts.dropFirst() { if postal.isWhole(p), let g = postal.first(p)?.groups[1] { return g.trimmingCharacters(in: .whitespaces) } }
            return String(parts[1].drop { $0.isNumber || $0 == " " || $0 == "-" })
        }
        var n = s.name.trimmingCharacters(in: .whitespaces)
        while let m = ways.first(n) { n = (n as NSString).substring(to: m.range.location).trimmingCharacters(in: .whitespaces) }
        return n.isEmpty ? s.code : n
    }

    private static func plain(_ s: String) -> String { Leg.plain(s) }
    private static func holds(_ text: String, _ name: String) -> Bool {
        !name.isEmpty && Pattern("(?<!\\p{L})" + NSRegularExpression.escapedPattern(for: name) + "(?!\\p{L})", .caseInsensitive).matches(text)
    }
    /// The same town: the same name, or one that stands in the other as a whole word.
    static func same(_ a: String, _ b: String) -> Bool { !a.isEmpty && !b.isEmpty && (plain(a) == plain(b) || holds(a, b) || holds(b, a)) }

    private static func noun(_ l: Leg) -> String {
        switch l.type {
        case Leg.car: "the rental"
        case Leg.stay: l.name.isEmpty ? "the stay" : l.name
        case Leg.flight: "the flight"
        case Leg.train: "the train"
        case Leg.bus: "the bus"
        case Leg.boat: "the boat"
        case Leg.table: l.name.isEmpty ? "the table" : l.name
        case Leg.event: l.name.isEmpty ? "the event" : l.name
        default: "the booking"
        }
    }
    /// "From the rental's mail of 2 Dec".
    static func from(_ b: TripBooking) -> String { b.mail.map { "From \(noun(b.leg))'s mail of \($0.day) \(months[$0.month - 1])" } ?? "You added this" }

    private final class Part {
        let town: String, books: [TripBooking], source: String, cancelled: Bool, firstMail: Day?
        var from: Day, to: Day?
        init(_ town: String, _ from: Day, _ to: Day?, _ books: [TripBooking], _ source: String, _ cancelled: Bool, _ firstMail: Day?) {
            self.town = town; self.from = from; self.to = to; self.books = books; self.source = source; self.cancelled = cancelled; self.firstMail = firstMail
        }
    }
    private static func before(_ a: TripBooking, _ b: TripBooking) -> Bool { (a.day!, a.time ?? 720, a.id) < (b.day!, b.time ?? 720, b.id) }

    /// The frame of a trip. `stated` is what the person set and the stops of the line, `bookings` those of the folder, `line` the folder's
    /// line, `calendar` the person's events when the calendar is turned on for the folder, and `me` the person's own name when known.
    static func of(_ stated: TripData, _ bookings: [TripBooking], line: String, calendar: [TripEvent], today: Day, me: String = "") -> TripFrame {
        // A last day before the first (a typed one, an old save or a backup) is the first day alone: no range is made from the two.
        let setFrom = FolderCheck.date(stated.from), typedTo = FolderCheck.date(stated.to), setTo = setFrom.flatMap { f in typedTo.map { max($0, f) } } ?? typedTo
        func within(_ b: TripBooking) -> Bool {
            guard let setFrom else { return true }
            guard let a = b.day else { return false }
            let z = b.endDay.flatMap { $0 >= a ? $0 : nil } ?? a
            return !TripSearch.apart(first: setFrom, last: setTo ?? setFrom, from: a, to: z)
        }
        let dated = bookings.filter { $0.day != nil && within($0) }, held = dated.filter { !$0.leg.cancelled }
        let stays = dated.filter { $0.leg.type == Leg.stay }, heldStays = stays.filter { !$0.leg.cancelled }
        let ways = held.filter(\.leg.moves).sorted(by: before)
        let origin = ways.first.map { town($0.leg.from) } ?? ""
        func nights(_ b: TripBooking) -> (Day, Day) { let a = b.day!; if let e = b.endDay, e > a { return (a, e) }; return (a, a.plus(days: 1)) }

        var parts: [Part] = []
        for b in stays { let (a, z) = nights(b); parts.append(Part(town(b.leg.from), a, z, [b], from(b), b.leg.cancelled, b.mail)) }
        for b in dated where b.leg.type == Leg.car {
            let t = town(b.leg.from)
            if t.isEmpty || stays.contains(where: { same(town($0.leg.from), t) }) { continue }
            parts.append(Part(t, b.day!, b.endDay ?? b.day!, [b], from(b), b.leg.cancelled, b.mail))
        }
        // A way after which the night is spent where it arrives: a change of train has no night there.
        for w in ways {
            let t = town(w.leg.to), d = w.endDay ?? w.day!, at = w.endTime ?? 720
            if t.isEmpty || same(t, origin) || heldStays.contains(where: { let (a, z) = nights($0); return d >= a && d < z }) { continue }
            let on = ways.filter { $0.id != w.id && same(town($0.leg.from), t) && ($0.day! > d || $0.day! == d && ($0.time ?? Int.max) >= at) }
            if on.contains(where: { $0.day! == d }) { continue }
            // The way home after a stay, whose way out is in no mail: it ends where the person lives, and nobody stays there.
            if on.isEmpty, w.id == ways.last?.id, !ways.contains(where: { $0.day! < w.day! }), !heldStays.isEmpty, heldStays.allSatisfy({ nights($0).1 <= d }) { continue }
            parts.append(Part(t, d, on.first?.day, [w], from(w), false, w.mail))
        }

        // Bookings in one town whose nights touch are one stop, also a cancelled one and the booking that took its place.
        var joined: [Part] = []
        for p in parts.sorted(by: { ($0.from, $0.books[0].id) < ($1.from, $1.books[0].id) }) {
            guard let i = joined.firstIndex(where: { q in same(q.town, p.town) && p.from <= (q.to ?? q.from) && q.from <= (p.to ?? p.from) }) else { joined.append(p); continue }
            let q = joined[i], books = q.books + p.books
            if books.contains(where: { !$0.leg.cancelled }) {
                let ps = [q, p].filter { !$0.cancelled }
                let first = [q, p].min { ($0.firstMail ?? Day("9999-12-31")!) < ($1.firstMail ?? Day("9999-12-31")!) }!
                joined[i] = Part(q.town, ps.map(\.from).min()!, ps.compactMap(\.to).max(), books, first.source, false, [q.firstMail, p.firstMail].compactMap(\.self).min())
            } else {
                joined[i] = Part(q.town, min(q.from, p.from), [q.to, p.to].compactMap(\.self).max(), books, q.source, true, q.firstMail)
            }
        }

        // What the line or the person named takes the bookings of its town.
        var claimed = Set<ObjectIdentifier>()
        var named: [TripTown] = []
        for (i, s) in stated.stops.enumerated() {
            let a = FolderCheck.date(s.from), z = FolderCheck.date(s.to)
            let mine: [Part]
            if let a { mine = joined.filter { !claimed.contains(ObjectIdentifier($0)) && same($0.town, s.place) && $0.from <= (z ?? a) && a <= ($0.to ?? $0.from) } }
            else { mine = joined.first { !claimed.contains(ObjectIdentifier($0)) && same($0.town, s.place) }.map { [$0] } ?? [] }
            mine.forEach { claimed.insert(ObjectIdentifier($0)) }
            let books = mine.flatMap(\.books), cancelled = !books.isEmpty && books.allSatisfy(\.leg.cancelled)
            let source = s.source == TripStated.line ? fromLine : set
            named.append(a != nil ? TripTown(place: s.place, from: a, to: z, source: source, bookings: order(books), cancelled: cancelled, stated: i)
                : TripTown(place: s.place, from: mine.map(\.from).min(), to: mine.compactMap(\.to).max(), source: source, bookings: order(books), cancelled: cancelled, stated: i))
        }
        let fromBookings: [TripTown] = joined.filter { !claimed.contains(ObjectIdentifier($0)) }.compactMap { p in
            let cancelled = p.books.allSatisfy(\.leg.cancelled)
            if cancelled, let m = p.books.compactMap(\.mail).max(), !(today < m.plus(days: goneAfter)) { return nil }
            let t = TripTown(place: p.town, from: p.from, to: p.to, source: p.source, bookings: order(p.books), cancelled: cancelled)
            return stated.dropped.contains(t.key) ? nil : t
        }

        // Events of the calendar give days only to a stop that has none, at its town.
        let whole = calendar.filter { $0.whole && !($0.to < $0.from) }
        let withEvents = named.map { s -> TripTown in
            guard s.from == nil, let e = whole.first(where: { same($0.place, s.place) || holds($0.title, s.place) }) else { return s }
            return TripTown(place: s.place, from: e.from, to: e.to, source: s.source, bookings: s.bookings, cancelled: s.cancelled, stated: s.stated)
        }
        let stops = place(withEvents.filter { $0.from != nil } + fromBookings, withEvents.filter { $0.from == nil })

        // The first and last day: the person's, the bookings', the calendar's, the line's.
        let spanned = held.filter { $0.leg.moves || $0.leg.type == Leg.stay || $0.leg.type == Leg.car }.sorted(by: before)
        var month = false, first: Day?, last: Day?, days = ""
        if let setFrom { first = setFrom; last = setTo ?? setFrom; days = set }
        else if let b = spanned.first {
            first = b.day; last = spanned.map { s in s.endDay.flatMap { $0 > s.day! ? $0 : nil } ?? s.day! }.max(); days = from(b)
        } else {
            let events = whole.filter { e in stops.contains { same(e.place, $0.place) || holds(e.title, $0.place) } }
            if !events.isEmpty { first = events.map(\.from).min(); last = events.map(\.to).max(); days = fromCalendar }
            else if let l = lineDays(line, today) { first = l.from; last = l.to; month = l.month; days = fromLine }
        }

        var asks: [TripAsk] = []
        if let setFrom {
            for b in spanned {
                let end = b.endDay ?? b.day!, what = noun(b.leg).hasPrefix("the ") ? String(noun(b.leg).dropFirst(4)) : noun(b.leg)
                var a: TripAsk?
                if let setTo, end > setTo { a = TripAsk(words: "The \(what) now ends \(short(end)), after your trip. Make the trip end then?", day: end, end: true) }
                else if b.day! < setFrom { a = TripAsk(words: "The \(what) now starts \(short(b.day!)), before your trip. Make the trip start then?", day: b.day!, end: false) }
                if let a, !asks.contains(where: { $0.words == a.words }), !stated.hidden.contains(a.key) { asks.append(a) }
            }
        }

        let who = stated.who.isEmpty ? Riders.names(held.sorted(by: before).flatMap { $0.leg.people.map(\.name) }) : stated.who
        return TripFrame(stops: stops, first: first, last: last, month: month, days: days, who: who, whoLine: whoLine(who, me), compare: clashes(heldStays), asks: asks, today: today)
    }

    private static func order(_ books: [TripBooking]) -> [Int] {
        var out: [Int] = []
        for b in books.sorted(by: { ($0.leg.cancelled ? 1 : 0, $0.day!, $0.id) < ($1.leg.cancelled ? 1 : 0, $1.day!, $1.id) }) where !out.contains(b.id) { out.append(b.id) }
        return out
    }

    /// Stops with days in their order, and each named stop without days after the one named before it.
    private static func place(_ dated: [TripTown], _ undated: [TripTown]) -> [TripTown] {
        func rank(_ t: TripTown) -> Int { t.stated < 0 ? Int.max : t.stated }
        var out = dated.sorted { a, b in
            if a.from! != b.from! { return a.from! < b.from! }
            if rank(a) != rank(b) { return rank(a) < rank(b) }
            return (a.to ?? a.from!) < (b.to ?? b.from!)
        }
        for s in undated.sorted(by: { $0.stated < $1.stated }) {
            let before = out.lastIndex { $0.stated >= 0 && $0.stated < s.stated } ?? -1
            out.insert(s, at: before + 1)
        }
        return out
    }

    private static func clashes(_ stays: [TripBooking]) -> [TripClash] {
        var byNight: [Day: [TripBooking]] = [:]
        for b in stays {
            var d = b.day!; let end = b.endDay.flatMap { $0 > d ? $0 : nil } ?? d.plus(days: 1)
            while d < end { byNight[d, default: []].append(b); d = d.plus(days: 1) }
        }
        return byNight.filter { $0.value.count > 1 }.sorted { $0.key < $1.key }.map { d, l in
            let n = l.map { $0.leg.name.isEmpty ? "a stay" : $0.leg.name }
            return TripClash(day: d, words: "Two stays on \(short(d)): \(n.dropLast().joined(separator: ", ")) and \(n.last!).")
        }
    }

    /// "You and Mia Berg".
    static func whoLine(_ who: [String], _ me: String) -> String {
        let mine = { (n: String) in !me.isBlank && Riders.same(n, me) }
        let names = (who.filter(mine) + who.filter { !mine($0) }).map { mine($0) ? "You" : $0 }
        return names.count <= 1 ? names.joined() : names.dropLast().joined(separator: ", ") + " and " + names.last!
    }

    private static let range = Pattern(#"(?<![\d.])(\d{1,2})\.?\s*(?:-|\x{2013}|to|till|til|bis|au|al|tot|do)\s*(\d{1,2})\.?\s+(\p{L}{3,12})\.?(?:\s+(\d{4}))?(?!\p{L})"#, .caseInsensitive)
    private static let word = Pattern(#"\p{L}{3,12}"#)
    private static let year = Pattern(#"(?<!\d)(\d{4})(?!\d)"#)

    /// The days that the line names: a range, one or two days, or a month. A day without a year is the next one from `today`.
    static func lineDays(_ line: String, _ today: Day) -> (from: Day, to: Day, month: Bool)? {
        func next(_ m: Int, _ d: Int, _ y: Int?) -> Day? {
            if let y { return Day(String(format: "%04d-%02d-%02d", y, m, d)) }
            guard let here = Day(String(format: "%04d-%02d-%02d", today.year, m, d)) else { return nil }
            return here < today ? Day(String(format: "%04d-%02d-%02d", today.year + 1, m, d)) : here
        }
        if let r = range.first(line), let m = FolderDates.month(r.groups[3]), let z = next(m, Int(r.groups[2]) ?? 0, Int(r.groups[4])),
           let a = Day(String(format: "%04d-%02d-%02d", z.year, z.month, Int(r.groups[1]) ?? 0)), a <= z { return (a, z, false) }
        let seen = FolderDates.find(line).filter { !$0.unsure }
        if let f = seen.first, let l = seen.last, let a = next(f.month, f.day, f.year), let z = next(l.month, l.day, l.year ?? f.year) { return (a, z < a ? a : z, false) }
        guard let w = word.each(line).first(where: { FolderDates.month($0.groups[0]) != nil }), let m = FolderDates.month(w.groups[0]) else { return nil }
        let rest = (line as NSString).substring(from: w.range.upperBound)
        var y = year.first(rest).flatMap { Int($0.groups[1]) } ?? today.year
        if year.first(rest) == nil, (y, m) < (today.year, today.month) { y += 1 }
        guard let a = Day(String(format: "%04d-%02d-01", y, m)) else { return nil }
        return (a, a.plus(months: 1).plus(days: -1), true)
    }
}
