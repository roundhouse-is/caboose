import Foundation

/// The bring lines of one booking as a compact card shows them: same-meaning lines join, a missing answer keeps only the newest.
nonisolated enum BringLines {
    /// Stable key for an answer whether the pair is asked either way round.
    static func key(_ a: String, _ b: String) -> String { a <= b ? "\(a)\u{0}\(b)" : "\(b)\u{0}\(a)" }

    /// `lines` newest first. `same` answers whether two lines mean the same thing; true joins, false keeps both, nil (no answer) keeps
    /// the newest and leaves the rest for All terms.
    static func shown(_ lines: [String], same: (String, String) -> Bool?) -> [String] {
        var kept: [String] = [], seen = Set<String>()
        for raw in lines {
            let line = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !line.isEmpty, seen.insert(line).inserted else { continue }
            if kept.isEmpty { kept.append(line); continue }
            let answers = kept.map { same($0, line) }
            if answers.contains(true) || answers.contains(where: { $0 == nil }) { continue }
            kept.append(line)
        }
        return kept
    }
}

/// The next booking of a trip as the top card shows it. Which moments there are, their order and when one is over come from `FolderTrip`,
/// so the card names what the trip names. It adds the number, the hours, what to bring, the deposit and the phone, and joins the mails
/// about one booking: the fuller entry wins and takes what it lacks from the other. Two times for one moment stay a conflict until the
/// last of them.
nonisolated enum MomentCard {
    nonisolated struct Arrival: Equatable, Sendable { let name: String, address: String, lat: Double, lon: Double, at: Date, zoneId: String }

    nonisolated struct Card: Equatable, Sendable {
        var day: Day, time: String? = nil, times: [String] = [], conflict = false
        /// `way` is the flight or the train, when the title says only what happens with it. `zone` says whose clocks the time is on.
        var title: String, way = "", zone = "", company = "", place = "", address = "", lat = 0.0, lon = 0.0
        /// Where the address was found when no mail gives it.
        var found = ""
        var booking = "", phone = "", hours = "", deposit = ""
        var bring: [String] = [], gateLine = "", coverLine = ""
        var after = "", afterDoubtful = false, doubtful = false
        var entryId = 0, legType = ""
        /// The entries of what comes after.
        var afterSources: [Int] = []
        /// The entries that the card shows as one, and the tickets and passes of all their mails.
        var sources: [Int] = [], papers: [Int] = []
        /// The fuel rule of a rental, for its return.
        var fuel = ""
        /// The `TripMoment.role`.
        var role = "start"
        /// When it begins, the earliest that a mail names, and when it is past for one who said nothing.
        var at = Date.distantPast, past = Date.distantPast
        /// The name of the zone that `time` is in, blank when it is not known.
        var zoneId = "", gateCloses = ""
        /// The person said that it is done.
        var closed = false
        /// Where and when a journey ends, which is where the person is after it.
        var arrives: Arrival?
        /// In a notice: nobody knows yet whether the car goes back then or another one starts, see `RentalEnd`.
        var asks = false
        /// In a notice: the times that the mails tell for it, when they are not one.
        var told: [String] = []
        /// The word that closes it, blank when there is none.
        var closing: String { asks ? "" : Closing.word(legType, role) }
        var timed: Bool { time != nil || !times.isEmpty }
        /// How long before it the notice of the day comes.
        var lead: TimeInterval { legType == Leg.flight ? 3 * 3_600 : 3_600 }
        /// True from the day of the moment on, or from its notice: before that there is nothing to close.
        func closable(_ now: Date, _ today: Day) -> Bool { !closing.isEmpty && (day <= today || timed && now >= at - lead) }
        /// "Kestrel Cars, 4 Harbour Road": the place and address once, with no town alone claim.
        var placeLine: String {
            let a = address.trimmingCharacters(in: .whitespacesAndNewlines), p = (company.isBlank ? place : company).trimmingCharacters(in: .whitespacesAndNewlines)
            if a.isEmpty { return p }
            if p.isEmpty || MomentCard.plain(a).contains(MomentCard.plain(p)) { return a }
            return "\(p), \(a)"
        }
        /// The company or the house, when the title does not say it.
        var companyShown: String { MomentCard.plain(title).contains(MomentCard.plain(company)) ? "" : company }
        /// The branch, the town or the station as the trip names it, when no other line of the card says it.
        var placeShown: String {
            let p = MomentCard.plain(place)
            return p.isEmpty || p == MomentCard.plain(company) || [title, address].contains { MomentCard.plain($0).contains(p) } ? "" : place
        }
        /// Directions only when an address or a found position is known, never to a town alone.
        var directions: String {
            if address.isBlank { return "" }
            if lat != 0 || lon != 0 { return "\(lat),\(lon)" }
            return address
        }
        /// What the map can look for where no address is known: the airport or the station, or the house or company with its town or branch.
        var map: String {
            if !address.isBlank || place.isBlank { return "" }
            if company.isBlank { return place }
            // A company has many branches, so its name alone finds none of them.
            if MomentCard.plain(place) == MomentCard.plain(company) { return legType == Leg.car ? "" : place }
            return "\(company), \(place)"
        }
    }

    fileprivate static func plain(_ s: String) -> String { String(s.lowercased().filter { $0.isLetter || $0.isNumber }) }
    private static func sameMoment(_ a: TripMoment, _ b: TripMoment) -> Bool {
        a.role == b.role && (BookingTerms.oneVisit(a.stop.entry, b.stop.entry) || !BookingTerms.apart(a.stop.entry, b.stop.entry) &&
            BookingTerms.sameMoment(a.stop.leg, a.day, a.time, a.stop.entry.words, b.stop.leg, b.day, b.time, b.stop.entry.words))
    }
    private static func score(_ s: Stop) -> Int {
        [!s.entry.words.isEmpty, !s.leg.name.isEmpty, !s.leg.booking.isEmpty, !s.leg.number.isEmpty,
         !s.leg.from.name.isEmpty, !s.leg.from.address.isEmpty, !s.leg.from.phone.isEmpty, !s.leg.from.hours.isEmpty,
         !s.leg.to.name.isEmpty, !s.leg.from.zone.isEmpty, s.start.contains("T"), !s.leg.end.isEmpty].filter { $0 }.count
    }
    /// Where the person has to be for `m`, or where they arrive.
    private static func spot(_ m: TripMoment) -> TripSpot {
        let l = m.stop.leg
        if l.type == Leg.car { return l.branch(m.ends) }
        if m.role == "arrival" { return l.to }
        return m.ends && (!l.last.address.isEmpty || l.from.address.isEmpty) ? l.last : l.from
    }
    /// True when `l` says that a car goes back at another place than where any of `stops` picks it up.
    private static func elsewhere(_ l: Leg, _ stops: [Stop]) -> Bool {
        l.type == Leg.car && l.branch(true) == l.to && l.to != l.from && !stops.contains { BookingTerms.onePlace(l.to, $0.leg.from) }
    }
    private static func details(_ spot: TripSpot, _ flight: Bool) -> String {
        [spot.terminal.isEmpty ? nil : "Terminal \(spot.terminal)",
         spot.gate.isEmpty ? nil : (flight ? "Gate \(spot.gate)" : "Platform \(spot.gate)")].compactMap(\.self).joined(separator: ", ")
    }
    private static func title(_ m: TripMoment) -> String {
        let l = m.stop.leg
        if l.type == Leg.car { return m.ends ? "Return the car" : "Pick up the car" }
        if l.type == Leg.stay { return m.ends ? "Check out" : "Check in" }
        return switch m.role {
        case "boarding": "Boarding"
        case "gate": "Gate closes"
        case "arrival": l.type == Leg.flight ? "Lands" : "Arrives"
        default: l.title(m.stop.entry.words)
        }
    }

    /// What the mails say about one moment of one booking, the fullest first.
    private struct Group {
        /// `open` is when the first part of it that is not over begins, nil when all of it is over. `begins` and `ends` are the same at any time.
        let moments: [TripMoment], times: [String], open: Date?, begins: Date, ends: Date
        var first: TripMoment { moments[0] }
        var doubtful: Bool { moments.contains { $0.stop.doubtful } }
        init(_ all: [TripMoment], _ now: Date) {
            // A mail without the time stands at noon in the trip and lasts all day, and says nothing of the order or the end when another has the time.
            let timed = all.filter { $0.time != nil }, counted = timed.isEmpty ? all : timed
            open = counted.filter { $0.until > now }.map(\.at).min()
            begins = counted.map(\.at).min() ?? now; ends = counted.map(\.until).max() ?? now
            moments = all.sorted { (score($0.stop), $0.stop.entry.at, $0.stop.entry.id) > (score($1.stop), $1.stop.entry.at, $1.stop.entry.id) }
            times = Set(all.compactMap(\.time)).sorted()
        }
    }

    /// One line about `g`: the words of the trip for a room or a car, which name the house and say from when, else its title and times.
    private static func said(_ g: Group) -> String {
        let type = g.first.stop.leg.type
        if g.times.count < 2, type == Leg.stay || type == Leg.car { return (g.moments.first { $0.time != nil } ?? g.first).words }
        return title(g.first) + (g.times.isEmpty ? "" : " at " + g.times.joined(separator: " or "))
    }

    private static func cardOf(_ trip: FolderTrip, _ terms: AgreementTerms.Result, _ g: Group) -> Card {
        let stop = g.first.stop, leg = stop.leg, stops = g.moments.map(\.stop), title = title(g.first)
        func pick(_ from: [TripMoment], _ select: (TripMoment) -> String) -> String { from.lazy.map(select).first { !$0.isBlank } ?? "" }
        // Where a mail names another place for the return, only such mails give the place.
        let away = g.moments.filter { $0.ends && elsewhere($0.stop.leg, stops) }, there = away.isEmpty ? g.moments : away
        // The address, its position and where it was found belong together: first one that a mail names for the return of the car, then any
        // from a mail or a paper, else from a lookup.
        func back(_ m: TripMoment) -> Bool { leg.type == Leg.car && m.ends && spot(m) == m.stop.leg.to }
        let known = (there.filter(back) + there.filter { !back($0) }).map(spot).filter { !$0.address.isBlank }, at = known.first { $0.site.isEmpty } ?? known.first
        let near = there.filter { spot($0) == at } + there.filter { spot($0) != at }
        // The telephone and the hours are of the desk at the address on the card. A mail without an address, or with one that was only looked
        // up, speaks of that desk too, but for the return of a car only when the car was picked up there.
        let desk = near.filter { m in
            guard let at else { return true }
            let s = spot(m)
            if !s.address.isBlank, !at.site.isEmpty || s.site.isEmpty { return BookingTerms.oneDesk(at, s) }
            return leg.type != Leg.car || !g.first.ends || stops.contains { BookingTerms.oneDesk(at, $0.leg.from) }
        }
        let house = leg.type == Leg.stay || leg.type == Leg.car
        let company = leg.moves ? "" : pick(near) { $0.stop.leg.name.isEmpty && house ? spot($0).name : $0.stop.leg.name }
        let places = near.map { spot($0).shown }.filter { !$0.isBlank }
        // Opening hours that were looked up belong to the address that was looked up.
        func hours(_ m: TripMoment) -> String { let s = spot(m); return at?.site == "" && !s.site.isEmpty && s.hours == m.stop.entry.place?.hours ? "" : s.hours }
        let (bring, deposit) = BookingTerms.termsFor(stops, trip, terms.agreements)
        let zone = Zones.shown(g.first.role == "arrival" || g.first.ends ? leg.last.zone : leg.from.zone), way = leg.moves ? leg.title(stop.entry.words) : ""
        var papers: [Int] = []
        for p in stops.flatMap({ trip.papers($0) }) where !papers.contains(p.id) { papers.append(p.id) }
        return Card(
            day: g.first.day, time: g.times.count == 1 ? g.times[0] : nil, times: g.times.count > 1 ? g.times : [], conflict: g.times.count > 1,
            title: title, way: way == title ? "" : way, zone: zone.prefix(1).uppercased() + zone.dropFirst(),
            company: company, place: places.first { plain($0) != plain(company) } ?? places.first ?? "", address: at?.address ?? "",
            lat: at?.lat ?? 0, lon: at?.lon ?? 0, found: at.map(RentalBranch.found) ?? "",
            booking: pick(g.moments) { $0.stop.leg.booking }, phone: pick(desk) { spot($0).phone }, hours: pick(desk, hours), deposit: deposit,
            // What to bring is for the desk where the car is picked up.
            bring: leg.type == Leg.car && g.first.ends ? [] : bring,
            gateLine: leg.moves ? details(spot(g.first), leg.type == Leg.flight) : "", coverLine: g.first.role == "departure" ? stop.coverLine : "",
            doubtful: g.doubtful, entryId: stop.entry.id, legType: leg.type, sources: stops.map(\.entry.id), papers: papers,
            fuel: leg.type == Leg.car && g.first.ends ? BookingTerms.fuel(stops, trip, terms.agreements) : "",
            role: g.first.role, at: g.begins, past: past(trip, g), zoneId: (g.first.role == "arrival" || g.first.ends ? leg.last : leg.from).zone,
            gateCloses: g.first.role == "departure" ? FolderTrip.clock(pick(near) { $0.stop.leg.closes }).map(FolderTrip.shown) ?? "" : "", closed: g.moments.contains(where: trip.closed), arrives: leg.moves ? arrival(trip, stops) : nil)
    }
    private static func arrival(_ trip: FolderTrip, _ stops: [Stop]) -> Arrival? {
        let ids = Set(stops.map(\.entry.id)), all = trip.allMoments().filter { $0.role == "arrival" && ids.contains($0.stop.entry.id) }
        func fuller(_ a: TripMoment, _ b: TripMoment) -> Bool { a.at != b.at ? a.at < b.at : a.stop.leg.to.address.isBlank && !b.stop.leg.to.address.isBlank }
        return all.max(by: fuller).map { m in let to = m.stop.leg.to; return Arrival(name: to.name.isEmpty ? to.code : to.name, address: to.address, lat: to.lat, lon: to.lon, at: m.at, zoneId: to.zone) }
    }

    /// When a moment is past for one who said nothing about it.
    private static func past(_ trip: FolderTrip, _ g: Group) -> Date {
        let leg = g.first.stop.leg, ids = Set(g.moments.map(\.stop.entry.id))
        let midnight = Moment(g.first.day.plus(days: 1), 0).date(Zones.of((g.first.ends ? leg.last : leg.from).zone) ?? trip.home)
        if leg.moves { return trip.allMoments().filter { $0.role == "arrival" && ids.contains($0.stop.entry.id) }.map(\.at).max().map { $0 + 7_200 } ?? max(midnight, g.ends) }
        if g.times.isEmpty { return g.ends }
        if leg.type == Leg.car { return g.first.ends ? midnight : g.ends }
        if leg.type == Leg.stay { return g.first.ends ? g.ends + 3_600 : g.ends }
        return g.ends + 7_200
    }

    private static func joined(_ trip: FolderTrip, _ moments: [TripMoment]) -> [[TripMoment]] {
        trip.inOrder(moments).reduce(into: []) { out, m in
            if let i = out.firstIndex(where: { $0.contains { sameMoment($0, m) } }) { out[i].append(m) } else { out.append([m]) }
        }
    }
    /// The moments at which the person has to be somewhere. Boarding and the gate are parts of the departure.
    private static let there: Set = ["departure", "start", "end"]
    private static func inOrder(_ l: [Card]) -> [Card] { l.enumerated().sorted { ($0.element.at, $0.offset) < ($1.element.at, $1.offset) }.map(\.element) }

    /// Every moment of the trip at which the person has to be somewhere, in its order, also those that are past or closed: what the notices speak of.
    static func all(_ trip: FolderTrip, _ terms: AgreementTerms.Result) -> [Card] {
        inOrder(joined(trip, (trip.allMoments() + trip.timeless()).filter { there.contains($0.role) }).map { cardOf(trip, terms, Group($0, .distantPast)) })
    }

    /// What of `today` is no longer on the card and was not closed: the rows under Earlier today. A journey waits there until it has arrived.
    static func earlier(_ trip: FolderTrip, _ terms: AgreementTerms.Result, now: Date, today: Day) -> [Card] {
        let next = of(trip, terms, now: now, today: today), moments = trip.allMoments()
        let over = joined(trip, moments.filter { there.contains($0.role) }).filter { !$0.contains(where: trip.closed) }.map { Group($0, now) }.filter { g in
            guard g.open == nil, g.first.day == today, !Closing.word(g.first.stop.leg.type, g.first.role).isEmpty else { return false }
            let ids = g.moments.map(\.stop.entry.id)
            return !moments.contains { $0.role == "arrival" && $0.until > now && ids.contains($0.stop.entry.id) }
        }
        return inOrder(over.map { cardOf(trip, terms, $0) }.filter { c in next.map { n in c.role != n.role || !c.sources.contains(where: n.sources.contains) } ?? true })
    }

    /// When the page has to work out the card again: at `change`, when what is next is over, and at the latest at the next midnight.
    static func wakes(_ now: Date, _ change: Date?, _ calendar: Calendar = .current) -> Date {
        // The calendar's next day: the day on which the clocks go back is 25 hours long.
        let today = calendar.startOfDay(for: now), midnight = calendar.startOfDay(for: calendar.date(byAdding: .day, value: 1, to: today) ?? now + 86_400)
        return min(change ?? midnight, midnight)
    }

    /// What ends on a later day and is looked for before that.
    private static let lasting: Set = [Leg.car, Leg.stay]

    /// The return of a car and the check-out of a stay come up on the day before, by the clock of the place. Until then they stand only on their
    /// own day in the list of days. A rental of a day and a stay of one night have it at once. Nil for all else.
    private static func comes(_ trip: FolderTrip, _ m: TripMoment) -> Date? {
        let leg = m.stop.leg
        guard lasting.contains(leg.type), m.ends, m.day > m.stop.day.plus(days: 1) else { return nil }
        return Moment(m.day.plus(days: -1), 0).date(Zones.of(leg.last.zone) ?? trip.home)
    }
    /// When what is next changes: something is over, or a return or a check-out comes up.
    static func changes(_ trip: FolderTrip, _ now: Date) -> Date? {
        ([trip.changes(now)] + trip.allMoments().map { comes(trip, $0) }).compactMap(\.self).filter { $0 > now }.min()
    }
    /// The return of the car or the check-out that `entry` books, for its row in the list of days.
    static func returns(_ trip: FolderTrip, _ terms: AgreementTerms.Result, entry: Int) -> Card? {
        all(trip, terms).first { lasting.contains($0.legType) && $0.role == "end" && $0.sources.contains(entry) }
    }

    static func of(_ trip: FolderTrip, _ terms: AgreementTerms.Result, now: Date, today: Day, same: (String, String) -> Bool? = { _, _ in nil }) -> Card? {
        let open = joined(trip, trip.allMoments()).filter { !$0.contains(where: trip.closed) }.compactMap { l -> (at: Date, group: Group)? in let g = Group(l, now); return (comes(trip, g.first) ?? now) > now ? nil : g.open.map { ($0, g) } }
            .enumerated().sorted { ($0.element.at, $0.offset) < ($1.element.at, $1.offset) }.map(\.element.group)
        guard let group = open.first else { return nil }
        var card = cardOf(trip, terms, group)
        card.bring = BringLines.shown(card.bring, same: same)
        // As `FolderTrip.next`: another booking with another number, and not one that stands on the same line.
        let number = group.first.stop.leg.number, lines = trip.lines(now)
        let then = open.first { g in
            !g.moments.contains { card.sources.contains($0.stop.entry.id) } && g.moments.contains { m in lines.contains { $0.stop.entry.id == m.stop.entry.id && $0.role == m.role } } &&
                (g.first.stop.leg.number.isEmpty || g.first.stop.leg.number != number)
        }
        guard let then else { return card }
        let d = then.first.day, day = d == card.day ? "" : d == today ? ", today" : d == today.plus(days: 1) ? ", tomorrow" : ", " + FolderTrip.on(d)
        card.after = day + ": " + said(then)
        card.afterDoubtful = then.doubtful; card.afterSources = then.moments.map(\.stop.entry.id)
        return card
    }
}
