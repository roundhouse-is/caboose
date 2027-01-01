import Foundation

/// The bring lines of one booking as a compact card shows them: same-meaning lines join, a missing answer keeps only the newest.
nonisolated enum BringLines {
    /// Stable key for an answer whether the pair is asked either way round.
    static func key(_ a: String, _ b: String) -> String { a <= b ? "\(a)\u{0}\(b)" : "\(b)\u{0}\(a)" }

    /// `lines` newest first. `same` answers whether two lines mean the same thing; true joins, false keeps both, nil (no answer) keeps
    /// the newest and leaves the rest for All terms.
    static func shown(_ lines: [String], same: (String, String) -> Bool?) -> [String] {
        var kept: [String] = [], seen = Set<String>()
        for line in BringSame.joined(lines.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }) {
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
        /// The places that the mails of one booking tell, when they are not one.
        var places: [String] = []
        /// The time that a later mail changed, with its day when that is another one.
        var before = ""
        /// The booking was cancelled and nothing took its place.
        var cancelled = false
        /// Who goes, with the seats, when that says more than that the person goes, and what was agreed for the desk or the door besides the deposit and the fuel.
        var people: [String] = [], agreed: [String] = []
        /// "Return it at Tindvik, not at Selvhaven".
        var elsewhere = ""
        /// "7 minutes to change in Kornmark", and whether that is `short`.
        var change = "", short = false
        /// What a chat can be asked when it is cancelled.
        var question = ""
        /// `time` is that of boarding, since nothing says when it leaves.
        var boarding = false
        /// When boarding is, where `time` is that of the departure.
        var boards: Date?
        /// When it leaves, where `time` is that of boarding or of the gate.
        var leaves: Date?
        /// The other time of a flight: "Leaves 11:30" beside boarding, "Boarding 11:00" beside the departure.
        var both = ""
        /// What is asked while the time is missing.
        var ask: MissingTime.Ask?
        /// What the person has to check about the day.
        var check = ""
        /// What the map looks for of a journey: the airport or the station that it leaves from.
        var stop = ""
        /// The town that a journey goes to.
        var goes = ""
        /// The word that closes it, blank when there is none.
        var closing: String { cancelled ? "Done" : asks ? "" : Closing.word(legType, role) }
        /// The time in large: "From 15:00" for a room, "By 17:00" for what has to be back.
        var clock: String {
            let t = time ?? times.joined(separator: " or ")
            return t.isEmpty ? "" : boarding ? "Boarding \(t)" : role == "end" && !asks ? "By \(t)" : legType == Leg.stay ? "From \(t)" : t
        }
        /// The button that asks for another one in place of what was cancelled.
        var others: String { question.isEmpty ? "" : "Other " + MomentCard.others(legType) }
        /// From when on it stands on top: 18:00 on the day before for a flight, a return and a check-out, else 07:00 of its day, and midnight
        /// before an early start.
        func comes(_ zone: TimeZone) -> Date {
            let z = Zones.of(zoneId) ?? zone
            if legType == Leg.flight || role == "end" { return Moment(day.plus(days: -1), 18 * 60).date(z) }
            return Moment(day, timed && at < Moment(day, 9 * 60).date(z) ? 0 : 7 * 60).date(z)
        }
        var timed: Bool { time != nil || !times.isEmpty }
        /// How long before it the notice of the day comes.
        var lead: TimeInterval { FolderTrip.lead(legType) }
        /// True from the day of the moment on, or from its notice: before that there is nothing to close.
        func closable(_ now: Date, _ today: Day) -> Bool { !closing.isEmpty && (cancelled || day <= today || timed && now >= at - lead) }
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
            if !address.isBlank { return "" }
            if !stop.isBlank { return stop }
            if place.isBlank { return "" }
            if company.isBlank { return place }
            // A company has many branches, so its name alone finds none of them.
            if MomentCard.plain(place) == MomentCard.plain(company) { return legType == Leg.car ? "" : place }
            return "\(company), \(place)"
        }
    }

    fileprivate static func others(_ type: String) -> String {
        switch type {
        case Leg.flight: "flights"
        case Leg.train: "trains"
        case Leg.bus: "buses"
        case Leg.boat: "boats"
        case Leg.stay: "places to stay"
        case Leg.car: "rental cars"
        case Leg.table: "tables"
        default: ""
        }
    }
    /// Less than this between two trains is little.
    private static let little = 10
    private static func named(_ s: TripSpot) -> String { s.name.isEmpty ? s.street : s.name }
    /// The time that a later mail changed, only for the moment that it was given for.
    private static func before(_ m: TripMoment) -> String {
        let old = m.ends ? m.stop.endBefore : ["departure", "start"].contains(m.role) ? m.stop.before : ""
        let time = FolderCheck.time(old).map { $0.hour * 60 + $0.minute } ?? FolderTrip.clock(old)
        return [FolderCheck.date(old).flatMap { $0 == m.day ? nil : $0.short }, time.map(FolderTrip.shown)].compactMap(\.self).joined(separator: ", ")
    }
    /// Who goes and where they sit. That one person goes says nothing new, so then only the seat stands.
    private static func people(_ stops: [Stop]) -> [String] {
        var all: [Rider] = []
        func one(_ a: Rider, _ b: Rider) -> Bool { a.name.isBlank || b.name.isBlank ? a.name.isBlank && b.name.isBlank && a.seat == b.seat : Riders.same(a.name, b.name) }
        for r in stops.flatMap(\.leg.people) {
            if let i = all.firstIndex(where: { one($0, r) }) { if all[i].seat.isEmpty { all[i].seat = r.seat } } else { all.append(r) }
        }
        if all.count < 2 { return all.filter { !$0.seat.isEmpty }.map { "Seat \($0.seat)" } }
        return all.map { [$0.name, $0.seat.isEmpty ? "" : "seat \($0.seat)"].filter { !$0.isEmpty }.joined(separator: ", ") }
    }
    /// What a chat is asked in place of a booking that was cancelled.
    private static func question(_ l: Leg, _ g: Group) -> String {
        let other = others(l.type)
        guard !other.isEmpty else { return "" }
        func place(_ s: TripSpot) -> String { s.name.isEmpty ? s.code : s.name }
        let at = [l.from.address, l.from.name].first { !$0.isEmpty && $0 != l.name }
        let what = l.moves ? l.type + (l.number.isEmpty ? "" : " \(l.number)") + (l.from.known ? " from \(place(l.from))" : "") + (l.to.known ? " to \(place(l.to))" : "")
            : "booking" + (l.name.isEmpty ? "" : " at \(l.name)") + (at.map { ", \($0)," } ?? "")
        return "My \(what) on \(g.first.day.short)\(g.times.first.map { " at \($0)" } ?? "") is cancelled. What other \(other) are there?"
    }

    fileprivate static func plain(_ s: String) -> String { String(s.lowercased().filter { $0.isLetter || $0.isNumber }) }
    private static func sameMoment(_ a: TripMoment, _ b: TripMoment) -> Bool {
        a.role == b.role && (BookingTerms.oneVisit(a.stop.entry, b.stop.entry) || !BookingTerms.apart(a.stop.entry, b.stop.entry) &&
            BookingTerms.sameMoment(a.stop.leg, a.day, a.time, a.stop.entry.words, b.stop.leg, b.day, b.time, b.stop.entry.words) || twoPlaces(a, b))
    }
    /// One booking for which two mails tell two places: only its number says that it is one, so nothing else may differ.
    private static func twoPlaces(_ a: TripMoment, _ b: TripMoment) -> Bool {
        let x = a.stop.leg, y = b.stop.leg, n = plain(x.name), m = plain(y.name)
        return !x.moves && x.type == y.type && a.day == b.day && (a.time == nil || b.time == nil || a.time == b.time) && a.stop.entry.mail != b.stop.entry.mail
            && !x.booking.isBlank && !y.booking.isBlank && BookingTerms.sameBooking(x.booking, y.booking) && (n.isEmpty || m.isEmpty || n == m) && BookingTerms.twoPlaces(spot(a), spot(b))
    }
    /// A place in one line: its street, or its name.
    static func desk(_ s: TripSpot) -> String { s.street.isEmpty ? s.shown : s.street }
    /// The places of `l` that contradict each other, in their order.
    private static func places(_ l: [TripMoment]) -> [String] {
        let all = l.sorted { $0.stop.entry.id < $1.stop.entry.id }.map(spot).filter { !$0.address.isBlank }.reduce(into: [TripSpot]()) { out, s in
            if out.isEmpty || out.contains(where: { BookingTerms.twoPlaces($0, s) }) && !out.contains(where: { BookingTerms.onePlace($0, s) }) { out.append(s) }
        }.map(desk)
        return Set(all).count > 1 ? all : []
    }
    private static func score(_ s: Stop) -> Int {
        [!s.entry.words.isEmpty, !s.leg.name.isEmpty, !s.leg.booking.isEmpty, !s.leg.number.isEmpty,
         !s.leg.from.name.isEmpty, !s.leg.from.address.isEmpty, !s.leg.from.phone.isEmpty, !s.leg.from.hours.isEmpty,
         !s.leg.to.name.isEmpty, !s.leg.from.zone.isEmpty, s.start.contains("T"), !s.leg.end.isEmpty].filter { $0 }.count
    }
    /// Where the person has to be for `m`, or where they arrive.
    private static func spot(_ m: TripMoment) -> TripSpot {
        m.role == "arrival" && m.stop.leg.type != Leg.car ? m.stop.leg.to : spot(m.stop.leg, m.ends)
    }
    static func spot(_ l: Leg, _ ends: Bool) -> TripSpot {
        if l.type == Leg.car { return l.branch(ends) }
        return ends && (!l.last.address.isEmpty || l.from.address.isEmpty) ? l.last : l.from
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
        let moments: [TripMoment], times: [String], open: Date?, begins: Date, ends: Date, boarding: Bool
        var first: TripMoment { moments[0] }
        var doubtful: Bool { moments.contains { $0.stop.doubtful } }
        init(_ all: [TripMoment], _ now: Date) {
            // A mail without the time stands at noon in the trip and lasts all day, and says nothing of the order or the end when another has the time.
            // When it leaves goes before when boarding is.
            let leaves = all.filter { $0.time != nil && !$0.boards }, timed = leaves.isEmpty ? all.filter { $0.time != nil } : leaves, counted = timed.isEmpty ? all : timed
            boarding = !timed.isEmpty && leaves.isEmpty
            open = counted.filter { $0.until > now }.map(\.at).min()
            begins = counted.map(\.at).min() ?? now; ends = counted.map(\.until).max() ?? now
            moments = all.sorted { (score($0.stop), $0.stop.entry.at, $0.stop.entry.id) > (score($1.stop), $1.stop.entry.at, $1.stop.entry.id) }
            times = Set(timed.compactMap(\.time)).sorted()
        }
    }

    /// One line about `g`: the words of the trip for a room or a car, which name the house and say from when, else its title and times.
    private static func said(_ g: Group) -> String {
        let type = g.first.stop.leg.type
        if g.times.count < 2, type == Leg.stay || type == Leg.car { return (g.moments.first { $0.time != nil } ?? g.first).words }
        return title(g.first) + (g.times.isEmpty ? "" : (g.boarding ? ", boarding " : " at ") + g.times.joined(separator: " or "))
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
        func hours(_ m: TripMoment) -> String { let s = spot(m); return at?.site == "" && !s.site.isEmpty && s.hours == trip.state.place(m.stop.entry)?.hours ? "" : s.hours }
        let (bring, deposit) = BookingTerms.termsFor(stops, trip, terms.agreements)
        let zone = g.first.role == "arrival" || g.first.ends ? Zones.shown(leg.last.zone) : MissingTime.zone(stop), way = leg.moves ? leg.title(stop.entry.words) : ""
        var sources: [Int] = []
        for id in stops.flatMap({ [$0.entry.id] + trip.state.parts($0.entry).sorted() + ($0.leg.type == Leg.car ? trip.state.chain($0.entry).map(\.id) : []) }) where !sources.contains(id) { sources.append(id) }
        var papers: [Int] = []
        for p in stops.flatMap({ trip.papers($0) }) where !papers.contains(p.id) { papers.append(p.id) }
        var card = Card(
            day: g.first.day, time: g.times.count == 1 ? g.times[0] : nil, times: g.times.count > 1 ? g.times : [], conflict: g.times.count > 1,
            title: title, way: way == title ? "" : way, zone: zone.prefix(1).uppercased() + zone.dropFirst(),
            company: company, place: places.first { plain($0) != plain(company) } ?? places.first ?? "", address: at?.address ?? "",
            lat: at?.lat ?? 0, lon: at?.lon ?? 0, found: at.map(RentalBranch.found) ?? "",
            booking: pick(g.moments) { $0.stop.leg.booking }, phone: pick(desk) { spot($0).phone }, hours: pick(desk, hours), deposit: deposit,
            // What to bring is for the desk where the car is picked up.
            bring: leg.type == Leg.car && g.first.ends ? [] : bring,
            gateLine: leg.moves ? details(spot(g.first), leg.type == Leg.flight) : "", coverLine: g.first.role == "departure" ? stop.coverLine : "",
            doubtful: g.doubtful, entryId: stop.entry.id, legType: leg.type, sources: sources, papers: papers,
            fuel: leg.type == Leg.car && g.first.ends ? BookingTerms.fuel(stops, trip, terms.agreements) : "",
            role: g.first.role, at: g.begins, past: past(trip, g), zoneId: (g.first.role == "arrival" || g.first.ends ? leg.last : leg.from).zone,
            gateCloses: g.first.role == "departure" ? FolderTrip.clock(pick(near) { $0.stop.leg.closes }).map(FolderTrip.shown) ?? "" : "", closed: g.moments.contains(where: trip.closed), arrives: leg.moves ? arrival(trip, stops) : nil)
        if !leg.moves { card.places = Self.places(g.moments) }
        card.boarding = g.boarding
        if !g.first.ends, g.first.role == "departure" || g.first.role == "start", g.times.isEmpty || g.boarding { card.ask = MissingTime.of(stop, trip.state) }
        if leg.moves { card.goes = pick(near) { $0.stop.leg.to.known ? TripFrame.town($0.stop.leg.to) : "" } }
        if leg.moves { card.stop = near.map { TripFrame.stop(leg.type, spot($0)) }.reduce("") { $1.count > $0.count ? $1 : $0 } }
        if leg.moves, !leg.cancelled {
            if g.first.role == "boarding" || g.first.role == "gate" {
                card.leaves = stops.lazy.compactMap(trip.leaves).first
                card.both = stops.lazy.compactMap(\.time).first.map { "Leaves \(FolderTrip.shown($0))" } ?? ""
            } else if g.first.role == "departure", !g.boarding {
                card.both = stops.lazy.compactMap { FolderTrip.clock($0.leg.boards) }.first.map { "Boarding \(FolderTrip.shown($0))" } ?? ""
            }
        }
        if g.first.role == "departure" {
            if !g.boarding { card.boards = stops.lazy.compactMap(trip.boarded).first }
            if !leg.cancelled { card.check = stops.map(g.boarding ? \.lateLine : \.clash).first { !$0.isEmpty } ?? "" }
        }
        if ["departure", "boarding", "gate"].contains(g.first.role), !leg.cancelled, card.check.isEmpty {
            card.check = stops.lazy.compactMap { s in trip.state.mail(s.entry).map { BoardingCode.differs($0, s.leg.number, s.day, trip.home) } }.first { !$0.isEmpty } ?? ""
        }
        card.before = before(g.first); card.people = people(stops)
        if !g.first.ends { card.agreed = BookingTerms.agreed(stops, trip, terms.agreements) }
        if let m = there.first(where: { $0.ends && elsewhere($0.stop.leg, stops) }), !named(m.stop.leg.from).isEmpty { card.elsewhere = "Return it at \(named(m.stop.leg.to)), not at \(named(m.stop.leg.from))" }
        if g.first.role == "departure", let c = trip.change(stop) { card.change = c.words; card.short = c.minutes < little }
        if leg.cancelled { card.cancelled = true; card.question = question(leg, g) }
        return card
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
        if leg.cancelled { return g.times.isEmpty ? g.ends : g.begins }
        if leg.moves { return trip.allMoments().filter { $0.role == "arrival" && ids.contains($0.stop.entry.id) }.map(\.at).max().map { $0 + 7_200 } ?? max(midnight, g.ends) }
        if g.times.isEmpty { return g.ends }
        if leg.type == Leg.car { return g.first.ends ? midnight : g.ends }
        return leg.type == Leg.stay && g.first.ends ? g.ends + 3_600 : g.ends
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

    /// What was cancelled and has nothing in its place, from the mail that says so until its old time or the word of the person. It stands over
    /// the card and never in place of it: what is next still has its ticket.
    static func cancelled(_ trip: FolderTrip, _ terms: AgreementTerms.Result, now: Date) -> [Card] {
        lost(trip, terms).filter { !$0.closed && now < $0.past }
    }

    /// Everything that was cancelled, also when it is past or closed: what a card under an answer says of it.
    static func lost(_ trip: FolderTrip, _ terms: AgreementTerms.Result) -> [Card] {
        inOrder(joined(trip, trip.lost()).map { cardOf(trip, terms, Group($0, .distantPast)) })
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
        // The time at which a cancelled booking was to begin is a change too.
        (trip.lost().map(\.at) + [trip.changes(now)] + trip.allMoments().map { comes(trip, $0) }).compactMap(\.self).filter { $0 > now }.min()
    }
    /// The return of the car or the check-out that `entry` books, for its row in the list of days.
    static func returns(_ trip: FolderTrip, _ terms: AgreementTerms.Result, entry: Int) -> Card? {
        all(trip, terms).first { lasting.contains($0.legType) && $0.role == "end" && $0.sources.contains(entry) }
    }

    static func of(_ trip: FolderTrip, _ terms: AgreementTerms.Result, now: Date, today: Day, same: (String, String) -> Bool? = { _, _ in nil }) -> Card? {
        let all = trip.allMoments().filter { $0.until > now && !trip.closed($0) }
        let open = joined(trip, trip.allMoments()).filter { !$0.contains(where: trip.closed) }.compactMap { l -> (at: Date, group: Group)? in let g = Group(l, now); return (comes(trip, g.first) ?? now) > now || trip.gives(g.first, all, now) ? nil : g.open.map { ($0, g) } }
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
