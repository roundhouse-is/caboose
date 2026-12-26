import Foundation

/// What the person said of the day beside the places. `words` stands for the wish as they typed it.
nonisolated struct DayWish: Codable, Equatable, Sendable { var words = "", start = "", end = "", by = "", most = 0 }

/// A place that can go into a plan. `stay` is in minutes. `hours` stand word by word on the page `url` of `site`, read on `seen`. `must`: the
/// person named it. `own` is the entry of a stop that they put on the day without a time. `wish`: the search that brought it, one for
/// each thing that the person wants. `holiday`: 2 when the day is one in that country, 1 when it is next to one.
nonisolated struct DayPlace: Codable, Equatable, Sendable {
    var name: String, address = "", lat: Double, lon: Double, stay = 60, meal = false, outside = false, hours = "", site = "", url = "", seen = "", must = false, own = 0, wish = "", holiday = 0
    var spot: Spot { Spot(lat: lat, lon: lon) }
    func open(_ on: Day) -> OpenHours.Said { OpenHours.of(hours, on, holiday: holiday == 2) }
}

/// Makes the plan of a day out of places that were looked up: which of them fit, in which order and when. No model has a say in it, and `faults`
/// checks every plan again by other steps before anybody sees it. Pure. The Android app has the same rules, and both read day-maker.json. See
/// docs/design/day-plan.md.
nonisolated enum DayMaker {
    /// Something of the day that stays: a booking, or a stop with a time that the person put there. One has to be there at `at` and is free again
    /// at `until`, both in minutes of the day. `margin` is how long before it one is there. Not `hard`: one can come later, as to a check-in.
    /// `carTo` and `carOn`: the rental car is there on the way to it, and on the way on from it. `timed`: the booking says when.
    struct Fixed: Sendable { let name: String, at: Int, until: Int, into: Spot?, out: Spot?, hard: Bool, margin: Int; var carTo = false, carOn = false, table = false, booked = true, timed = true, moves = false }
    /// The day as code sees it. `notes` say what of it is not known. `car`: it is there before anything else. `wet` are the hours in which it
    /// rains, and `ways` what a travel service said, by `Leave.way`. `since`: why the day begins no earlier, as in "You land at 13:00".
    struct Frame: Sendable { let day: Day; var start: Int; let end: Int, begin: Spot?, fixed: [Fixed], sunset: Int?, last: Leave.By?, car: Bool; var notes: [String] = [], wet: Set<Int> = [], ways: [String: Leave.Go] = [:], since = "" }
    /// `place` is the index in the pool, and `about` and `way` are minutes.
    struct Placed: Equatable, Sendable { let place: Int, about: Int, way: Int, by: Leave.By }
    struct Left: Equatable, Sendable { let place: Int, why: String }
    struct Made: Sendable { let stops: [Placed], left: [Left] }
    /// A stop as it stands on the day, for `faults`.
    struct Stand: Sendable { let name: String, about: Int, stay: Int, spot: Spot?, hours: String, outside: Bool; var holiday = 0 }
    struct Fault: Equatable, Sendable { let stop: Int, words: String }

    private static let step = 5
    /// Between two stops, before a booking, and as long as one waits for a door to open.
    private static let slack = 15, before = 30, wait = 45
    /// A way that is not known, since a booking has no address that the phone finds.
    private static let unknown = 30
    private static let full = 24 * 60, first = 9 * 60 + 30, evening = 18 * 60 + 30
    /// From the landing to the street, with the bags, and from a boat or a train.
    private static func off(_ l: Leg) -> Int { l.type == Leg.flight ? 60 : l.type == Leg.boat ? 30 : 15 }
    private static let meals = [11 * 60 + 30...14 * 60, 17 * 60 + 30...20 * 60 + 30]
    /// Places that are looked at together, and those that go into a plan where the person says no number.
    static let pool = 8, most = 4
    private static let close = 300.0

    // MARK: the frame

    /// The day `d` with its bookings and the stops that stay. `now` are the minutes of today, or nil for another day. `kept` are stops of the plan
    /// that stay where they are.
    static func frame(_ d: TripStops.DayPlan, _ wish: DayWish, now: Int?, wet: Set<Int> = [], ways: [String: Leave.Go] = [:], kept: Set<Int> = []) -> Frame {
        var fixed: [Fixed] = [], notes: [String] = [], begin = d.begin, begins: Int?, car = d.driven.first == true
        for (i, x) in d.items.enumerated() where x.holds {
            let into = d.places.indices.contains(i) ? d.places[i].into : nil, out = d.places.indices.contains(i) ? d.places[i].out : nil, at = x.at / 60
            let on = d.driven.indices.contains(i + 1) && d.driven[i + 1], to = d.driven.indices.contains(i) && d.driven[i]
            guard let row = x.row else {
                // A plan that Caboose made is made anew, and a stop without a time goes into it.
                if let s = x.stop, s.about != nil, !s.mark.made || kept.contains(s.id) { fixed.append(Fixed(name: x.name, at: at, until: at + (s.mark.stay ?? 60), into: into, out: out, hard: true, margin: slack, carTo: to, carOn: on, booked: false)) }
                continue
            }
            let s = row.stop, l = s.leg, time = row.ends ? s.endTime : s.time
            if l.type == Leg.stay {
                // Who leaves a stay begins the day there, when they have to be out.
                if !row.ends { fixed.append(Fixed(name: x.name, at: at, until: at + 20, into: into, out: out, hard: false, margin: 0, carTo: to, carOn: on)) }
                else if fixed.isEmpty { begin = out ?? begin; begins = time.map { _ in at }; car = on }
                continue
            }
            guard time != nil else {
                notes.append("The time of \(called(x)) is not known.")
                fixed.append(Fixed(name: called(x), at: at, until: at + 60, into: into, out: out, hard: false, margin: 0, carTo: to, carOn: on, timed: false))
                continue
            }
            let end: Int? = row.ends || l.type == Leg.car ? nil : s.endTime.flatMap { e in (s.endDay ?? s.day) > d.day ? full : e > at ? e : nil }
            if l.moves, end == nil, !row.ends, s.endTime == nil { notes.append("When \(called(x)) arrives is not known, so the times after it are a guess.") }
            let until = end ?? at + (l.type == Leg.car ? 30 : l.moves ? 4 * 60 : 90)
            fixed.append(Fixed(name: called(x), at: at, until: min(l.moves ? until + off(l) : until, full), into: into, out: out, hard: true, margin: l.type == Leg.flight ? 120 : before, carTo: to, carOn: on, table: l.type == Leg.table, moves: l.moves))
        }
        var start = FolderTrip.clock(wish.start) ?? begins.flatMap { (7 * 60...13 * 60).contains($0) ? $0 : nil } ?? first
        // Nobody is there before the journey of the night comes in, or before the first journey of a trip.
        var since = ""
        func comes(_ words: String, _ from: Int) { if from > start { start = from; since = words; notes.append("\(words), so the day begins after that.") } }
        func lands(_ l: Leg, _ at: Int) -> String { "You \(l.type == Leg.flight ? "land" : "arrive") at \(FolderTrip.shown(at))" }
        if let l = d.landed { if l.at >= full { start = full; since = "You are still on the way" } else { comes(lands(l.leg, l.at), up(l.at + off(l.leg))) } }
        if d.home, let x = fixed.first(where: \.hard), x.moves, let s = d.items.first(where: { $0.holds && $0.row?.stop.leg.moves == true })?.row?.stop {
            let end: Int? = s.endTime
            comes(end == nil || x.until >= full ? "You leave at \(FolderTrip.shown(x.at))" : lands(s.leg, x.until - off(s.leg)), up(x.until))
        }
        if let now, now + slack > start { start = up(now + slack, 10) }
        // What is over by then only says where the person is.
        while let f = fixed.first, f.at < start {
            fixed.removeFirst(); begin = f.out; car = f.carOn
            if f.hard { start = max(start, f.until) }
        }
        let end = FolderTrip.clock(wish.end).flatMap { $0 > start ? $0 : nil } ?? evening
        return Frame(day: d.day, start: start, end: end, begin: begin, fixed: fixed, sunset: d.sunset(), last: Leave.By(rawValue: wish.by) ?? d.last, car: car, notes: notes, wet: wet, ways: ways, since: since)
    }
    private static func called(_ x: TripStops.Item) -> String {
        guard let l = x.row?.stop.leg else { return x.name }
        return l.type == Leg.table && !l.name.isEmpty ? l.name : x.name
    }
    /// Minutes of the day that nothing is booked in, at most, between the start and the end of `f`. **Plan this day** stands on a day with three
    /// hours of them.
    static func free(_ f: Frame) -> Int {
        rooms(f).max() ?? 0
    }
    /// The free minutes before each fixed booking, without the way to it and its margin, and those after the last one.
    private static func rooms(_ f: Frame) -> [Int] {
        var t = f.start, at = f.begin, car = f.car, out: [Int] = []
        for x in f.fixed where x.hard { out.append(min(x.at - x.margin - way(f, at, x.into, x.carTo).minutes, f.end) - t); t = max(t, x.until); at = x.out; car = x.carOn }
        return out + [f.end - t]
    }

    private static func up(_ m: Int, _ to: Int = step) -> Int { (m + to - 1) / to * to }
    /// A way. `metres` is 0 where it is not known. `said`: a travel service said it, in so many minutes. `words` are blank where there is nothing
    /// to say of it.
    struct To: Sendable { let minutes: Int, by: Leave.By; var metres = 0.0, said: Int?
        var words: String { metres <= DayMaker.close ? "" : (said == nil ? "About " : "") + "\(Leave.span(said ?? minutes)) \(by.words)" }
    }
    private static func way(_ f: Frame, _ a: Spot?, _ b: Spot?, _ car: Bool) -> To {
        guard let a, let b else { return To(minutes: unknown, by: car ? .car : f.last ?? .transit) }
        let m = PlaceText.distance(a, b)
        if m <= close { return To(minutes: step, by: .foot, metres: m) }
        let by = TripStops.by(m, driven: car, last: f.last)
        // A bus that goes early takes as long as its place in the timetable makes one wait.
        if let go = f.ways[Leave.way(a, b, by)] { return To(minutes: max(go.minutes, go.before), by: by, metres: m, said: go.minutes) }
        return To(minutes: Leave.estimate(m, by), by: by, metres: m)
    }

    // MARK: the plan

    /// The best plan of `f` out of `pool`, where an earlier place counts for more. Every order is tried, since there are few. `was` is the order
    /// that the person knows, by the index in the pool: a change of the plan keeps to it where it can.
    /// The places after the first `core` were left out before, and come in only where there is room beside the others.
    static func make(_ f: Frame, _ pool: [DayPlace], most: Int = most, was: [Int] = [], core: Int? = nil) -> Made {
        let use = Array(pool.prefix(Self.pool))
        var some = Array(use.prefix(core ?? use.count)), best = best(f, some, most, was)
        if some.count < use.count, best.count < most {
            let d = Self.best(f, use, most, was)
            if d.count > best.count, best.allSatisfy({ b in d.contains { $0.place == b.place } }) { best = d; some = use }
        }
        // Nobody stands in the rain where another order of as many places is dry.
        if !f.wet.isEmpty, rain(stands(Made(stops: best, left: []), use), f.wet) != nil {
            let d = Self.best(f, some, most, was, dry: true)
            if d.count >= best.count, best.allSatisfy({ b in !use[b.place].must || d.contains { $0.place == b.place } }) { best = d }
        }
        let got = Set(best.map(\.place))
        return Made(stops: best, left: use.indices.filter { !got.contains($0) }.map { Left(place: $0, why: why(f, use[$0], best.map { use[$0.place] }, most)) })
    }

    private static func best(_ f: Frame, _ pool: [DayPlace], _ most: Int, _ was: [Int], /* no place outside in the rain */ dry: Bool = false) -> [Placed] {
        let opens = pool.map { $0.open(f.day) }, turn = pool.indices.map { was.firstIndex(of: $0) ?? -1 }
        var best: [Placed] = [], top = Int.min, path: [Placed] = [], used = pool.map { _ in false }
        // The same few ways come up in every order.
        var known: [Int: To] = [:]
        /// `a` and `b` are places of the pool, and what is booked stands behind them.
        func way(_ a: Int, _ at: Spot?, _ b: Int, _ to: Spot?, _ car: Bool) -> To {
            let k = (a * 1_000 + b) * 2 + (car ? 1 : 0)
            if let w = known[k] { return w }
            let w = Self.way(f, at, to, car); known[k] = w
            return w
        }
        func wet(_ from: Int, _ stay: Int) -> Int { (from / 60...(from + stay - 1) / 60).count { f.wet.contains($0) } }
        /// `t` is when the person is free at `at`, the place `a`. `moved`: a stop came since the last booking. `eaten`: a meal is in it.
        func go(_ t: Int, _ a: Int, _ at: Spot?, _ car: Bool, _ next: Int, moved: Bool, fresh: Bool, _ worth: Int, eaten: Bool) {
            let fix = f.fixed.indices.contains(next) ? f.fixed[next] : nil
            if let fix {
                let w = way(a, at, 100 + next, fix.into, fix.carTo).minutes
                if !moved || !fix.hard || t + w + fix.margin <= fix.at { go(fix.hard ? max(fix.until, t) : max(t + w, fix.at) + 20, 100 + next, fix.out, fix.carOn, next + 1, moved: false, fresh: false, worth - w, eaten: eaten) }
            } else {
                // Of two that are about as good, the one that is done earlier.
                let all = worth - (path.last.map { ($0.about + pool[$0.place].stay - f.start) / 8 } ?? 0)
                if all > top { top = all; best = path }
            }
            if path.count >= most { return }
            for i in pool.indices where !used[i] {
                let p = pool[i], o = opens[i]
                if o.closed || o.shuts && !p.must || p.meal && eaten { continue }
                let w = way(a, at, i, p.spot, car), come = up(t + w.minutes + (fresh ? 0 : slack))
                var s = come
                if p.meal {
                    guard let m = meals.first(where: { m in come <= m.upperBound && !f.fixed.contains { $0.table && (m.lowerBound - 120...m.upperBound + 120).contains($0.at) } }) else { continue }
                    s = max(s, m.lowerBound)
                }
                guard let opened = o.first(s, p.stay) else { continue }
                s = opened
                // In the rain one can also go there when it is over.
                let after = p.outside && !f.wet.isEmpty ? stride(from: s, to: f.end, by: step).first { wet($0, p.stay) == 0 } : nil
                for s in after.map({ $0 == s ? [s] : [s, $0] }) ?? [s] {
                    // Before the first stop nobody waits: one leaves later.
                    let idle = s - come, leaves = fresh && next == 0
                    if !leaves && idle > wait || !o.holds(s, p.stay) || s + p.stay > f.end || fix.map({ s >= $0.at }) == true { continue }
                    if p.outside, let sun = f.sunset, s + p.stay > sun { continue }
                    let rain = p.outside ? wet(s, p.stay) : 0
                    if dry, rain > 0 { continue }
                    // One of each thing that they want counts before a second one of the same.
                    let first = turn[i] >= 0 || !p.wish.isEmpty && !path.contains { pool[$0.place].wish == p.wish }, turned = turn[i] < 0 ? 0 : path.count { turn[$0.place] > turn[i] }
                    used[i] = true; path.append(Placed(place: i, about: s, way: w.minutes, by: w.by))
                    let more = (p.must ? 2_000 : 260 - 12 * i) + (first ? 150 : 0) - w.minutes - idle / (leaves ? 8 : 2) - 40 * rain - 15 * turned
                    go(s + p.stay, i, p.spot, car, next, moved: true, fresh: false, worth + more, eaten: eaten || p.meal)
                    path.removeLast(); used[i] = false
                }
            }
        }
        go(f.start, 900, f.begin, f.car, 0, moved: false, fresh: true, 0, eaten: false)
        return best
    }

    /// Why the place `p` is not in the plan.
    private static func why(_ f: Frame, _ p: DayPlace, _ others: [DayPlace], _ most: Int) -> String {
        let o = p.open(f.day)
        let day = FolderTrip.on(f.day).prefix { $0 != " " }
        if o.closed { return "Closed on \(day)" }
        if o.shuts, !p.must { return "Its page speaks of \(day) as a closed day" }
        func fits(_ change: (inout DayPlace) -> Void) -> Bool { var q = p; change(&q); return !best(f, [q], 1, []).isEmpty }
        if fits({ _ in }) {
            if others.isEmpty { return "No time for it" }
            if p.meal, others.contains(where: \.meal) { return "One place to eat is in the plan already" }
            return others.count >= most ? "The plan has \(others.count == 1 ? "a place" : "\(others.count) places") already" : "No room for it beside the others"
        }
        if !p.hours.isEmpty, fits({ $0.hours = "" }) { return o.known ? "Open \(o.words), which does not fit" : "Its hours do not fit" }
        if p.outside, fits({ $0.outside = false }) { return "It is dark before you can be there" }
        if p.meal, fits({ $0.meal = false }) { return "No time to eat there that fits" }
        return f.fixed.first(where: \.hard).map { "Not enough time before \($0.name) at \(FolderTrip.shown($0.at))" } ?? "No time for it"
    }

    // MARK: the check

    /// What does not hold of `stops`, in the order of their times, on the day `f`. It goes along the clock and knows nothing of how the plan was
    /// made. `strict`: with the margins of a new plan. Without it only what cannot work any more counts, as after a booking moved.
    static func faults(_ f: Frame, _ stops: [Stand], strict: Bool) -> [Fault] {
        var out: [Fault] = []
        let sorted = stops.enumerated().sorted { ($0.element.about, $0.offset) < ($1.element.about, $1.offset) }
        for (n, x) in sorted.enumerated() {
            let s = x.element, end = s.about + s.stay
            func no(_ words: String) { if !out.contains(where: { $0.stop == x.offset }) { out.append(Fault(stop: x.offset, words: words)) } }
            // Along the clock from the stop before, or from where the day begins, over what is booked between.
            let prior = n > 0 ? sorted[n - 1].element : nil
            func between(_ b: Fixed) -> Bool { b.at <= s.about && prior.map { b.at >= $0.about } ?? true }
            var t = prior.map { $0.about + $0.stay } ?? (strict || !f.since.isEmpty ? f.start : 0), at = prior != nil ? prior?.spot : f.begin, name = prior?.name
            var car = f.fixed.last { $0.at <= prior?.about ?? -1 }?.carOn ?? f.car
            for b in f.fixed where between(b) && (b.hard || strict) {
                t = b.hard ? max(t, b.until) : max(t + way(f, at, b.into, b.carTo).minutes, b.at) + 20
                at = b.out; car = b.carOn; name = "\(b.name) at \(FolderTrip.shown(b.at))"
            }
            if name != nil || strict || !f.since.isEmpty, s.about < t + way(f, at, s.spot, car).minutes + (strict && name != nil ? slack : 0) { no(name.map { "Too soon after \($0)" } ?? (f.since.isEmpty ? "Earlier than the day begins" : f.since)) }
            let after = n + 1 < sorted.count ? sorted[n + 1].element : nil
            if let next = f.fixed.first(where: { $0.at >= s.about && !between($0) }), next.hard, after.map({ $0.about >= next.at }) ?? true,
               end + way(f, s.spot, next.into, next.carTo).minutes + (strict ? next.margin : 0) > next.at { no("Not enough time before \(next.name) at \(FolderTrip.shown(next.at))") }
            if let b = f.fixed.first(where: { $0.hard && $0.at < end && $0.until > s.about }) { no("\(b.name) is at \(FolderTrip.shown(b.at))") }
            if !OpenHours.of(s.hours, f.day, holiday: s.holiday == 2).holds(s.about, s.stay) { no("Not open then") }
            if strict, s.outside, let sun = f.sunset, end > sun { no("Dark by then") }
            if strict, end > f.end { no("Later than the day ends") }
        }
        return out
    }
    static func stands(_ made: Made, _ pool: [DayPlace]) -> [Stand] {
        made.stops.map { s in let p = pool[s.place]; return Stand(name: p.name, about: s.about, stay: p.stay, spot: p.spot, hours: p.hours, outside: p.outside, holiday: p.holiday) }
    }

    /// Hours of rain as a stop of `stops` outside meets them: its index and the hour.
    static func rain(_ stops: [Stand], _ wet: Set<Int>) -> (stop: Int, hour: Int)? {
        for (i, s) in stops.enumerated() where s.outside { if let h = (s.about / 60...(s.about + s.stay - 1) / 60).first(where: wet.contains) { return (i, h) } }
        return nil
    }

    /// A line of the day in its order: the index of a booking or of a stop of the plan, or -1, and the way to it.
    struct Step: Sendable { let fixed: Int, stop: Int, to: To, from: Spot?, into: Spot? }
    static func steps(_ f: Frame, _ made: Made, _ pool: [DayPlace]) -> [Step] {
        var out: [Step] = [], at = f.begin, car = f.car, n = 0
        func fixed() { let x = f.fixed[n]; out.append(Step(fixed: n, stop: -1, to: way(f, at, x.into, x.carTo), from: at, into: x.into)); n += 1; at = x.out; car = x.carOn }
        for (i, s) in made.stops.enumerated() {
            while n < f.fixed.count, f.fixed[n].at <= s.about { fixed() }
            let p = pool[s.place].spot
            out.append(Step(fixed: -1, stop: i, to: way(f, at, p, car), from: at, into: p)); at = p
        }
        while n < f.fixed.count { fixed() }
        return out
    }

    // MARK: a plan in use

    /// The stops of the day `d` that Caboose planned, with where they are.
    static func held(_ d: TripStops.DayPlan) -> [(stop: PlannedStop, stand: Stand)] {
        d.items.enumerated().compactMap { i, x in
            guard let s = x.stop, s.mark.made, s.about != nil else { return nil }
            return (s, Stand(name: s.name, about: x.at / 60, stay: s.mark.stay ?? 60, spot: d.places.indices.contains(i) ? d.places[i].into : nil, hours: s.mark.hours, outside: s.mark.outside, holiday: s.mark.holiday))
        }
    }
    /// What of the plan of `d` cannot work any more, as after a booking moved.
    static func broken(_ d: TripStops.DayPlan) -> [(stop: PlannedStop, why: String)] {
        let l = held(d)
        return faults(frame(d, DayWish(start: "00:00"), now: nil), l.map(\.stand), strict: false).map { (l[$0.stop].stop, $0.words) }
    }

    /// The rain that a stop outside of the plan of a day meets, and the times that keep all of its stops and miss the rain, by their entries.
    /// `times` is empty where there are none.
    struct Rain: Sendable { let stop: PlannedStop, hour: Int, times: [Int: String] }
    static func rain(_ d: TripStops.DayPlan, _ wet: Set<Int>, now: Int?) -> Rain? {
        let all = held(d), ahead = all.filter { x in now.map { x.stand.about > $0 } ?? true }
        guard let met = rain(ahead.map(\.stand), wet) else { return nil }
        let none = Rain(stop: ahead[met.stop].stop, hour: met.hour, times: [:])
        let pool = ahead.compactMap { s, x in x.spot.map { DayPlace(name: s.name, address: s.address, lat: $0.lat, lon: $0.lon, stay: x.stay, meal: s.mark.meal, outside: x.outside, hours: x.hours, holiday: x.holiday) } }
        guard pool.count == ahead.count, let n = d.items.firstIndex(where: { $0.stop?.id == ahead[0].stop.id }) else { return none }
        // The day goes on from where one is before the first of them, in time to be there as planned.
        let from = d.items[..<n].lastIndex(where: \.holds).map { d.places[$0].out } ?? d.begin, one = ahead[0].stand
        let start = max(one.about - way(frame(d, DayWish(), now: nil), from, one.spot, d.driven[n]).minutes, 0)
        let f = frame(d, DayWish(start: FolderTrip.shown(start)), now: now, wet: wet, kept: Set(all.map(\.stop.id)).subtracting(ahead.map(\.stop.id)))
        let made = make(f, pool, most: pool.count), stands = stands(made, pool)
        guard made.stops.count == pool.count, rain(stands, wet) == nil, faults(f, stands, strict: true).isEmpty else { return none }
        return Rain(stop: none.stop, hour: met.hour, times: Dictionary(uniqueKeysWithValues: made.stops.map { (ahead[$0.place].stop.id, FolderTrip.shown($0.about)) }))
    }

    /// The planned stop that is next on the day `d` at `now`, when it comes before the `booked` thing, which takes over an hour before its time.
    static func next(_ d: TripStops.DayPlan, _ now: Int, booked: Int?) -> TripStops.Item? {
        guard let i = d.items.first(where: { $0.stop?.about != nil && $0.at / 60 > now - slack }) else { return nil }
        return booked.map { i.at / 60 < $0 && now < $0 - 60 } ?? true ? i : nil
    }

    /// When a person sets off to the first place of the plan on the day `d`, for "an hour later". Empty without a plan.
    static func begun(_ d: TripStops.DayPlan) -> String {
        guard let i = d.items.first(where: { $0.stop?.mark.made == true }), let s = i.stop, let at = s.about else { return "" }
        return FolderTrip.shown(max(at - (i.way?.minutes ?? 0), 0))
    }
    /// The long drives of `d`: the name of where each leads, and about how many km. By the distance, since the estimate of the time is a careful
    /// one.
    static func drives(_ d: TripStops.DayPlan) -> [(name: String, km: Int)] {
        var at = d.begin, out: [(name: String, km: Int)] = []
        for (i, x) in d.items.enumerated() where x.holds && d.places.indices.contains(i) {
            let p = d.places[i]
            if d.driven[i], let a = at, let into = p.into { let m = PlaceText.distance(a, into); if m >= long { out.append((x.name, Int(m * 1.4 / 10_000 + 0.5) * 10)) } }
            at = p.out ?? at
        }
        return out
    }
    private static let long = 100_000.0
    /// True when the person has a car on `d` and its booking calls it electric. A hybrid is not: it goes on without a plug.
    static func electric(_ d: TripStops.DayPlan, _ stops: [Stop]) -> Bool {
        d.driven.contains(true) && stops.contains { s in
            let l = s.leg, words = "\(s.entry.words) \(l.name) \(l.number) \(s.entry.quote)"
            return l.type == Leg.car && !l.cancelled && d.day >= s.day && d.day <= s.endDay ?? s.day && !plug.all(words).isEmpty && hybrid.all(words).isEmpty
        }
    }
    private static let plug = OpenHours.Pattern(#"(?i)(?<!\p{L})(electric|elektro\p{L}*|elektrisch\p{L}*|elbil|el-bil|électrique|eléctrico|elettric[ao]|elétrico|EV|BEV)(?!\p{L})"#)
    private static let hybrid = OpenHours.Pattern("(?i)hybrid|híbrid|ibrid")

    /// What stands over **Plan this day**: "Nothing planned until 19:00". Blank where the day has no three hours in a row left, so nothing is
    /// offered.
    static func gap(_ f: Frame, booked: Bool = false) -> String {
        let rooms = rooms(f)
        if rooms.max()! < room { return "" }
        let hard = f.fixed.filter(\.hard)
        guard let one = hard.first, let last = hard.last else { return booked || !f.fixed.isEmpty ? "Nothing planned besides what is booked" : "Nothing planned yet" }
        return rooms[0] >= room ? "Nothing planned until \(FolderTrip.shown(one.at))" : rooms.last! >= room ? "Nothing planned after \(FolderTrip.shown(last.until))" : "Hours are free between the bookings"
    }
    private static let room = 180
}
