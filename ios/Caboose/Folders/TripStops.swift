import Foundation

/// What makes an address of the folder a planned stop, kept in `FolderEntry.plan`: the day it is `on`, the time it is `about` or blank, and
/// `turn`, the second of the day at which the person put one without a time. A stop of a plan that Caboose `made` also holds the minutes to
/// `stay` and what the checks of `DayMaker` need when a booking moves: the opening `hours` as the page of the place gives them, word by word,
/// the host of that page and the day it was `seen`. Version 0.20.0 and older read none of it and show the address in
/// Numbers. An entry of the kind `plan` with one more mark would ring there like a booking. The text is the one of the Android app.
nonisolated struct StopMark: Equatable, Sendable {
    var on = "", about = "", turn: Int?
    var made = false, stay: Int?, hours = "", site = "", seen = "", outside = false, meal = false
    /// As in `DayPlace.holiday`.
    var holiday = 0
    var text: String {
        var f: [JSON.Field] = [.init("on", .string(on))]
        if !about.isEmpty { f.append(.init("about", .string(about))) }
        if let turn { f.append(.init("turn", .int(turn))) }
        if made { f.append(.init("made", .bool(true))) }
        if let stay { f.append(.init("stay", .int(stay))) }
        for (k, v) in [("hours", hours), ("site", site), ("seen", seen)] where !v.isEmpty { f.append(.init(k, .string(v))) }
        for (k, v) in [("outside", outside), ("meal", meal)] where v { f.append(.init(k, .bool(true))) }
        if holiday > 0 { f.append(.init("holiday", .int(holiday))) }
        return JSON.object(f).encoded
    }
    static func of(_ e: FolderEntry) -> StopMark? {
        guard e.kind == .number, let t = e.plan, t.contains("\"on\""), let j = JSON.parse(t), let on = j["on"]?.text, FolderCheck.date(on) != nil else { return nil }
        return StopMark(on: on, about: j["about"]?.text ?? "", turn: j["turn"]?.count, made: j["made"]?.flag == true, stay: j["stay"]?.count,
                        hours: j["hours"]?.text ?? "", site: j["site"]?.text ?? "", seen: j["seen"]?.text ?? "", outside: j["outside"]?.flag == true, meal: j["meal"]?.flag == true, holiday: j["holiday"]?.count ?? 0)
    }
}

/// A place that the person wants to go to on a day of the trip. It is no booking: nothing rings for it, and nothing of the trip follows from it.
nonisolated struct PlannedStop: Identifiable, Sendable {
    let entry: FolderEntry, mark: StopMark
    var id: Int { entry.id }
    var day: Day { FolderCheck.date(mark.on)! }
    /// Minutes of the day.
    var about: Int? { FolderTrip.clock(mark.about) }
    var name: String { entry.words }
    /// Blank when the person gave the name alone.
    var address: String { entry.value == entry.words ? "" : entry.value }
}

/// The planned stops of a trip among its bookings: their order, the ways between them, the sunset and what goes to the maps app. Pure: it asks
/// nobody. The Android app has the same rules, and both read stops.json. See docs/design/day-plan.md.
nonisolated enum TripStops {
    /// How to get to a stop from the one before. `from` is the stay where the day begins, or blank. `said`: a travel service said it.
    struct Way: Equatable, Sendable {
        let minutes: Int, by: Leave.By; var from = "", said = false
        var words: String { (said ? "" : "About ") + "\(Leave.span(minutes)) \(by.words)" + (from.isEmpty ? "" : " from \(from)") }
    }
    /// A line of the day: a booking or a planned stop. `at` is the second of the day that puts it in order.
    struct Item: Sendable {
        let row: TripRow?, stop: PlannedStop?, at: Int
        var way: Way?
        init(row: TripRow? = nil, stop: PlannedStop? = nil, at: Int) { self.row = row; self.stop = stop; self.at = at }
        var holds: Bool { row?.stop.leg.cancelled != true }
        /// As the menu of a stop beside it names it.
        var name: String {
            guard let row else { return stop?.name ?? "" }
            let s = row.stop
            if row.ends { return s.leg.type == Leg.stay ? "the check-out" : "the return of the car" }
            return s.leg.type == Leg.stay && !s.leg.name.isEmpty ? s.leg.name : s.leg.title(s.entry.words)
        }
    }
    /// Where a flight, a train or a boat of an earlier day comes in, and at which minute of the day. The whole day is gone while it is still
    /// under way.
    struct Landed: Sendable {
        let leg: Leg, at: Int, spot: Spot?
        var name: String { [leg.to.name, leg.to.code].first { !$0.isEmpty } ?? "where you arrive" }
    }
    /// A way for the maps app over `places`. The first of them is number `first` of the day. `from` is the place before it, or blank for where
    /// the person is.
    struct Route: Equatable, Sendable { let first: Int, places: [String], from: String, by: String
        /// The words on its button. `only`: the whole day is in it.
        func label(_ only: Bool) -> String {
            only ? "Open the day in Maps" : places.count == 1 ? "Open place \(first) in Maps" : "Open places \(first) to \(first + places.count - 1) in Maps"
        }
    }

    /// A day with its lines in order. `zone` is the one of the place, or blank. `car`: the person has a rental car for a part of the day.
    struct DayPlan: Sendable {
        let day: Day, items: [Item], zone: String
        fileprivate let spot: Spot?, car: Bool
        let last: Leave.By?
        /// The journey over night that ends on the day. `home`: no stay and no journey is before the day, so it begins at home.
        var landed: Landed?, home = false
        /// Where the day begins, and for each line where one comes to and where one leaves it.
        var begin: Spot?, places: [(into: Spot?, out: Spot?)] = []
        /// Whether the car is there on the way to a line, with one more for after the last.
        var driven: [Bool] = []
        var planned: Bool { items.contains { $0.stop != nil } }
        private func clocks(_ phone: TimeZone) -> TimeZone { Zones.of(zone) ?? phone }

        /// What the menu of a stop does one step `later` or earlier: the marks that change, by the id of the entry. Empty where there is no step
        /// left.
        func moved(_ id: Int, later: Bool) -> [Int: StopMark] {
            guard let i = items.firstIndex(where: { $0.stop?.id == id }), let s = items[i].stop else { return [:] }
            var mark = s.mark
            if let about = s.about {
                let m = about + (later ? TripStops.step : -TripStops.step)
                guard (0..<TripStops.day / 60).contains(m) else { return [:] }
                mark.about = FolderTrip.shown(m)
                return [id: mark]
            }
            let rest = items.enumerated().filter { $0.offset != i }.map(\.element)
            // Between two at the same time there is no room, so it goes on past both.
            for n in later ? Array(i + 1..<max(rest.count + 1, i + 1)) : Array((0..<i).reversed()) {
                let low = n > 0 ? rest[n - 1].at : -1, high = n < rest.count ? rest[n].at : TripStops.day
                if high - low < 2 { continue }
                // The others without a time keep the place that they have now.
                var out: [Int: StopMark] = [:]
                for x in items { if let o = x.stop, o.about == nil, o.mark.turn == nil { var m = o.mark; m.turn = x.at; out[o.id] = m } }
                mark.turn = (low + high) / 2
                out[id] = mark
                return out
            }
            return [:]
        }
        /// What the menu says of that step: "About 10:40", or "Before Hotel Brygga". Blank where there is none.
        func step(_ id: Int, later: Bool) -> String {
            guard let mark = moved(id, later: later)[id] else { return "" }
            if !mark.about.isEmpty { return "About \(mark.about)" }
            let rest = items.filter { $0.stop?.id != id }, turn = mark.turn ?? 0
            return later ? "After \(rest.last { $0.at < turn }?.name ?? "")" : "Before \(rest.first { $0.at > turn }?.name ?? "")"
        }

        /// True when the time of a line has passed. "About" gives it an hour, and one without a time has the whole day.
        func past(_ i: Item, _ now: Date, _ phone: TimeZone) -> Bool {
            let t = i.stop != nil ? i.stop?.about : i.row?.ends == true ? i.row?.stop.endTime : i.row?.stop.time, z = clocks(phone)
            return now > (t.map { Moment(day, $0).date(z) + TripStops.leeway } ?? Moment(day.plus(days: 1), 0).date(z))
        }

        /// What is left of the day for the maps app, which takes `most` places between the start and the end. A train or a flight ends one way,
        /// and the next begins after it.
        func routes(_ now: Date, _ phone: TimeZone, most: Int, town: String) -> [Route] {
            guard planned else { return [] }
            var legs: [[String]] = [[]]
            for (n, i) in items.filter({ $0.holds && !past($0, now, phone) }).enumerated() {
                let to: String
                if let s = i.stop { to = TripStops.search(s, town) } else if let r = i.row {
                    let l = r.stop.leg
                    if l.moves { legs.append([]); continue }
                    // The day begins at the stay that it leaves.
                    if n == 0, r.ends, l.type == Leg.stay { continue }
                    to = l.type == Leg.car ? l.directions(r.ends) : r.ends && !l.last.address.isEmpty ? l.last.address : l.from.address
                } else { continue }
                if !to.isBlank, legs[legs.count - 1].last != to { legs[legs.count - 1].append(to) }
            }
            guard legs.reduce(0, { $0 + $1.count }) >= 2 else { return [] }
            let ways = items.compactMap(\.way), by = car || last == .car ? "driving" : !ways.isEmpty && ways.allSatisfy { $0.by == .foot } ? "walking" : ""
            var n = 1, out: [Route] = []
            for leg in legs {
                for k in stride(from: 0, to: leg.count, by: most + 1) {
                    let places = Array(leg[k..<min(k + most + 1, leg.count)])
                    out.append(Route(first: n, places: places, from: k == 0 ? "" : leg[k - 1], by: by))
                    n += places.count
                }
            }
            return out
        }

        /// When the sun sets at the place where the day ends, in minutes of the day. Nil where no place or its zone is known, or where it does not
        /// set.
        func sunset() -> Int? { spot.flatMap { p in Zones.of(zone).flatMap { TripStops.sunset(day, p, $0) } } }
    }

    private static let day = 24 * 60 * 60
    /// Minutes that Earlier and Later move a time.
    private static let step = 30
    private static let leeway: TimeInterval = 3_600
    /// Nearer than this there is no way to speak of, and a way of more minutes is a journey of its own.
    private static let close = 300.0, walk = 1_500.0, longWalk = 60, most = 4 * 60

    /// The planned stops in `entries`, in the order they were added.
    static func of(_ entries: [FolderEntry]) -> [PlannedStop] {
        entries.filter { !$0.gone }.sorted { ($0.at, $0.id) < ($1.at, $1.id) }.compactMap { e in StopMark.of(e).map { PlannedStop(entry: e, mark: $0) } }
    }
    /// The planned stops among `all` by day and time, without those that are booked by now.
    static func planned(_ trip: FolderTrip?, _ all: [FolderEntry]) -> [PlannedStop] {
        let booked = trip?.stops ?? []
        func key(_ s: PlannedStop) -> (String, String) { (s.mark.on, s.mark.about.isEmpty ? "99" : s.mark.about) }
        return of(all).filter { s in !booked.contains { $0.day == s.day && same(s, $0.leg, $0.entry.words) } }.enumerated()
            .sorted { a, b in key(a.element) == key(b.element) ? a.offset < b.offset : key(a.element) < key(b.element) }.map(\.element)
    }
    /// A new stop, as **Add** on a day makes it. `address` can be blank.
    static func entry(_ name: String, _ address: String, _ day: Day, about: String, at: Date) -> FolderEntry {
        var e = FolderEntry(kind: .number, label: "address", words: name, value: address.isBlank ? name : address, quote: "", mail: 0, at: at)
        e.plan = StopMark(on: day.iso, about: about).text
        return e
    }
    /// `s` with what the form of the person says. `stands` is the second of its day at which it stands: there it stays without its time, and on
    /// another day it finds its place anew.
    static func changed(_ s: PlannedStop, _ name: String, _ address: String, _ day: Day, about: String, stands: Int?) -> FolderEntry {
        let turn = day != s.day || !about.isEmpty ? nil : s.mark.about.isEmpty ? s.mark.turn : stands
        var e = s.entry
        e.words = MailText.line(name); e.value = address.isBlank ? e.words : MailText.line(address); e.plan = StopMark(on: day.iso, about: about, turn: turn).text
        return e
    }
    /// What the page says of the change from `s` to `new`. Blank where nothing changed.
    static func said(_ s: PlannedStop, _ new: FolderEntry) -> String {
        if let day = StopMark.of(new).flatMap({ FolderCheck.date($0.on) }), day != s.day { return "Moved to \(FolderTrip.on(day))" }
        return new == s.entry ? "" : "Saved"
    }
    /// What the lookup and the maps app are asked for. A name alone is looked for in the town of that day.
    static func search(_ s: PlannedStop, _ town: String) -> String {
        s.address.isEmpty && !town.isEmpty && s.name.range(of: town, options: .caseInsensitive) == nil ? "\(s.name), \(town)" : s.entry.value
    }
    /// True when `leg`, booked as `words`, is the place that the person planned as `s`. Then it stands once, as the booking, and comes back when
    /// that is cancelled.
    static func same(_ s: PlannedStop, _ leg: Leg, _ words: String, _ known: Leave.Known = Leave.Known(), _ town: String = "") -> Bool {
        let says = booking(leg, words, known).says(s.name, s.address, known.spots[search(s, town)])
        // The person put it there and booked it later under another name. Of two places in one house that a plan has, both stay.
        return says >= .likely || says == .maybe && !s.mark.made && !s.address.isEmpty && Leg.plain(leg.from.address) == Leg.plain(s.address)
    }
    static func booking(_ leg: Leg, _ words: String, _ known: Leave.Known) -> PlaceAlike.Booking { PlaceAlike.Booking(leg: leg, words: words, at: Leave.point(leg.from.address, leg.from.lat, leg.from.lon, known)) }
    /// How one gets about over `metres`: by the rental car while it is there, else the way chosen `last`, else on foot when it is near. Nobody
    /// drives to the `desk` where the car waits.
    static func by(_ metres: Double, driven: Bool, last: Leave.By?, desk: Bool = false) -> Leave.By {
        if driven { return .car }
        if let last, !(desk && last == .car), last != .foot || Leave.estimate(metres, last) <= longWalk { return last }
        return metres <= walk ? .foot : .transit
    }

    /// The addresses of a day whose places and zones the ways and the sunset need.
    static func addresses(_ day: Day, _ rows: [TripRow], _ stops: [PlannedStop], _ trip: FolderTrip?, _ town: String) -> [String] {
        let (a, z) = stays(day, trip), l: [Leg] = [a, z, landing(day, trip)?.stop].compactMap { $0?.leg } + rows.map { $0.stop.leg }
        let places: [TripSpot] = l.flatMap { [$0.from, $0.to] }.filter { $0.lat == 0 && $0.lon == 0 || $0.zone.isEmpty }
        let mine: [String] = stops.filter { $0.day == day }.map { search($0, town) }
        let all: [String] = mine + places.map { $0.address } + [town]
        var seen = Set<String>()
        return all.filter { !$0.isBlank && seen.insert($0).inserted }
    }

    /// The stays of the night before `day` and of the night after it.
    private static func stays(_ day: Day, _ trip: FolderTrip?) -> (Stop?, Stop?) {
        let l = (trip?.stops ?? []).filter { $0.leg.type == Leg.stay && !$0.leg.cancelled }
        func end(_ s: Stop) -> Day { s.endDay ?? s.day.plus(days: 1) }
        return (l.last { $0.day < day && end($0) >= day }, l.last { $0.day <= day && end($0) > day })
    }

    /// The journey of an earlier day that comes in on `day`, and at which minute, or is under way all through it. An arrival without its day is
    /// the first such time after the start.
    private static func landing(_ day: Day, _ trip: FolderTrip?) -> (stop: Stop, at: Int)? {
        (trip?.stops ?? []).filter { $0.leg.moves && !$0.leg.cancelled && $0.day < day }.compactMap { s -> (stop: Stop, at: Int)? in
            let end: Int? = s.endTime, start: Int? = s.time
            guard let on = s.endDay ?? end.flatMap({ e in start.map { e < $0 ? s.day.plus(days: 1) : s.day } }), on >= day else { return nil }
            return (s, on > day ? 24 * 60 : end ?? 12 * 60)
        }.max { $0.at < $1.at }
    }

    /// The `rows` of `day` with its planned `stops`. A stop with a time stands at that time, and one that the person moved where they put it. One
    /// without either goes where it makes the way of the day the shortest, or to the end while its place is not known.
    static func day(_ day: Day, _ rows: [TripRow], _ stops: [PlannedStop], _ trip: FolderTrip?, _ known: Leave.Known, _ town: String) -> DayPlan {
        let last = known.last, (morning, night) = stays(day, trip)
        func looked(_ address: String) -> Located? { known.spots[address].map { Located(spot: $0, zone: known.zones[address] ?? "") } }
        func at(_ s: TripSpot) -> Located? { Leave.point(s.address, s.lat, s.lon, known).map { Located(spot: $0, zone: s.zone.isEmpty ? known.zones[s.address] ?? "" : s.zone) } }
        func stay(_ s: Stop?) -> Located? { s.flatMap { at($0.leg.from) ?? at($0.leg.last) } }
        /// Where the person is when they come to `i`, or with `out` when they leave it.
        func spot(_ i: Item, out: Bool) -> Located? {
            if let s = i.stop { return looked(search(s, town)) }
            guard let r = i.row else { return nil }
            let l = r.stop.leg
            return l.moves ? at(out ? l.to : l.from) : l.type == Leg.car ? at(l.branch(r.ends)) : (r.ends ? at(l.last) : nil) ?? at(l.from)
        }
        let landed = landing(day, trip).map { Landed(leg: $0.stop.leg, at: $0.at, spot: at($0.stop.leg.to)?.spot) }
        // Where the day begins: where a journey over night comes in, else at the stay.
        let first = landed != nil ? landed?.spot : stay(morning)?.spot
        var items: [Item] = [], top = 0
        // A booking without a time is at noon, as in the days of the trip, and a check-out begins the day.
        for r in rows {
            let time: Int? = r.ends ? r.stop.endTime : r.stop.time, open = r.ends && r.stop.leg.type == Leg.stay ? 0 : Self.day / 2
            top = max(top, time.map { $0 * 60 } ?? open)
            items.append(Item(row: r, at: top))
        }
        let mine = stops.filter { s in s.day == day && !rows.contains { same(s, $0.stop.leg, $0.stop.entry.words, known, town) } }
        var set: [Item] = []
        for s in mine {
            if let t = s.about { set.append(Item(stop: s, at: t * 60)) } else if let t = s.mark.turn { set.append(Item(stop: s, at: min(max(t, 0), Self.day - 1))) }
        }
        // The first added stands first at the same time.
        for i in set.enumerated().sorted(by: { ($0.element.at, $0.offset) < ($1.element.at, $1.offset) }).map(\.element) {
            let next = items.firstIndex { $0.at > i.at } ?? items.count
            items.insert(i, at: next)
        }
        for s in mine where s.about == nil && s.mark.turn == nil {
            var best = items.count, least = Double.greatestFiniteMagnitude
            if let p = looked(search(s, town))?.spot {
                for n in (0...items.count).reversed() {
                    let a = n == 0 ? first : spot(items[n - 1], out: true)?.spot, b = (n == items.count ? stay(night) : spot(items[n], out: false))?.spot, more: Double
                    if let a, let b { more = PlaceText.distance(a, p) + PlaceText.distance(p, b) - PlaceText.distance(a, b) } else if let one = a ?? b { more = PlaceText.distance(one, p) } else { continue }
                    if more < least - 1 { least = more; best = n }
                }
            }
            let low = best > 0 ? items[best - 1].at : 0, high = best < items.count ? items[best].at : Self.day - 1
            items.insert(Item(stop: s, at: (low + high) / 2), at: best)
        }
        let cars = (trip?.stops ?? []).filter { $0.leg.type == Leg.car && !$0.leg.cancelled }
        /// Whether the person has a rental car on the way to line `n`.
        func driven(_ n: Int) -> Bool {
            cars.contains { c in
                let end = c.endDay ?? c.day, got = items.firstIndex { $0.row?.stop.entry.id == c.entry.id && $0.row?.ends == false }, back = items.firstIndex { $0.row?.stop.entry.id == c.entry.id && $0.row?.ends == true }
                return (c.day < day || c.day == day && got.map { $0 < n } == true) && (end > day || end == day && back.map { $0 >= n } ?? true)
            }
        }
        func way(_ n: Int) -> Way? {
            let i = items[n], before = items[..<n].last { $0.holds }
            guard i.holds, let a = before != nil ? before.flatMap({ spot($0, out: true)?.spot }) : first, let b = spot(i, out: false)?.spot else { return nil }
            let metres = PlaceText.distance(a, b)
            guard metres > close else { return nil }
            // Nobody drives to the desk where the car waits.
            let desk = i.row.map { $0.stop.leg.type == Leg.car && !$0.ends } ?? false
            let by = by(metres, driven: driven(n), last: last, desk: desk), go = known.ways[Leave.way(a, b, by)], minutes = go?.minutes ?? Leave.estimate(metres, by)
            guard minutes <= most else { return nil }
            return Way(minutes: minutes, by: by, from: before != nil ? "" : landed?.name ?? morning.map { $0.leg.name.isEmpty ? "where you stay" : $0.leg.name } ?? "", said: go != nil)
        }
        let shown = items.contains { $0.stop != nil } ? items.enumerated().map { n, i in var i = i; i.way = way(n); return i } : items
        let held = shown.filter(\.holds), journey = held.lastIndex { $0.row?.stop.leg.moves == true }
        // After a flight nothing from before it says where the evening is, and a stay that was left says nothing of the next one.
        let here = held.dropFirst(journey ?? 0), stayed = journey == nil && (night == nil || night?.entry.id == morning?.entry.id)
        let end = here.reversed().lazy.compactMap { spot($0, out: true) }.first ?? stay(night) ?? (journey == nil ? stay(morning) : nil) ?? looked(town)
        let legs = here.compactMap(\.row).filter { !($0.ends && $0.stop.leg.type == Leg.stay) }.map(\.stop.leg), booked = legs.map { $0.moves ? $0.to.zone : $0.from.zone.isEmpty ? $0.last.zone : $0.from.zone }
        let said: [String?] = [booked.last, night?.leg.from.zone, end?.zone, booked.last { !$0.isEmpty }, stayed ? morning?.leg.from.zone : nil, trip?.zoneOn(day)]
        let zone = said.compactMap(\.self).first { !$0.isEmpty } ?? ""
        return DayPlan(day: day, items: shown, zone: zone, spot: end?.spot, car: items.indices.contains(where: driven), last: last, landed: landed,
                       home: morning == nil && landed == nil && !(trip?.stops ?? []).contains { $0.leg.moves && !$0.leg.cancelled && $0.day < day }, begin: first,
                       places: items.map { (spot($0, out: false)?.spot, spot($0, out: true)?.spot) }, driven: (0...items.count).map(driven))
    }

    /// When the sun sets on `day` at `p`, in minutes of the day on the clocks of `zone`, by the equations of the NOAA solar calculator. Nil where
    /// it does not set, and where `zone` cannot be the one of the place.
    static func sunset(_ day: Day, _ p: Spot, _ zone: TimeZone) -> Int? {
        func rad(_ x: Double) -> Double { x * .pi / 180 }
        func deg(_ x: Double) -> Double { x * 180 / .pi }
        let days = Double(Day("2000-01-01")!.days(to: day)) - 0.5
        /// In minutes after midnight UTC, with the sun as it stands at the minute `t`.
        func set(_ t: Double) -> Double? {
            let c = (days + t / 1_440) / 36_525
            let long = 280.46646 + c * (36_000.76983 + c * 0.0003032), m = rad(357.52911 + c * (35_999.05029 - 0.0001537 * c)), e = 0.016708634 - c * (0.000042037 + 0.0000001267 * c)
            let first = sin(m) * (1.914602 - c * (0.004817 + 0.000014 * c)), second = sin(2 * m) * (0.019993 - 0.000101 * c), centre = first + second + sin(3 * m) * 0.000289
            let node = rad(125.04 - 1_934.136 * c), seen = rad(long + centre - 0.00569 - 0.00478 * sin(node))
            let inner = 21.448 - c * (46.815 + c * (0.00059 - c * 0.001813)), tilt = rad(23 + (26 + inner / 60) / 60 + 0.00256 * cos(node))
            let high = asin(sin(tilt) * sin(seen)), half = tan(tilt / 2), y = half * half, l = rad(long)
            let one = y * sin(2 * l) - 2 * e * sin(m), two = 4 * e * y * sin(m) * cos(2 * l), three = 0.5 * y * y * sin(4 * l), four = 1.25 * e * e * sin(2 * m)
            let equation = 4 * deg(one + two - three - four)
            let angle = cos(rad(90.833)) / (cos(rad(p.lat)) * cos(high)) - tan(rad(p.lat)) * tan(high)
            guard (-1...1).contains(angle) else { return nil }
            return 720 - 4 * p.lon - equation + 4 * deg(acos(angle))
        }
        guard let once = set(1_080 - 4 * p.lon), let at = set(once) else { return nil }
        let then = Moment(day, 0).date(.gmt) + (at + 0.5).rounded(.down) * 60
        guard abs(Double(zone.secondsFromGMT(for: then)) / 3_600 - p.lon / 15) <= 3.5 else { return nil }
        return Moment(then, zone).minute
    }
}
