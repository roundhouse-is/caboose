import CoreLocation
import MapKit
import UserNotifications

/// What `Leave` needs from the iPhone and from Apple Maps. The position of the person is only in `here`, and goes nowhere but to Apple Maps for
/// the travel time, rounded to about 100 m. What is kept has none of it, see `Leave.Kept`. It is of this iPhone alone, so it is not in the backup.
@Observable final class LeaveDesk {
    enum Reply: Equatable { case found(minutes: Int, before: Int), nothing, failed }
    /// Where an address is, or that the lookup of iOS did not know it at `at`. `zone` is nil when it was looked up by a version that did not ask for
    /// it, and blank when the lookup has none.
    private struct Found: Codable, Equatable { var at: Date, lat: Double? = nil, lon: Double? = nil, zone: String? = nil }
    private struct Memory: Codable, Equatable {
        var kept: [String: Leave.Kept] = [:], spots: [String: Found] = [:], last: Leave.By? = nil, asked = false
        /// When a travel time was asked for a way and for a booking, and for which there is none.
        var tries: [String: Date] = [:], none: Set<String> = []
        /// What Apple Maps said of the ways of planned days, by `Leave.way`. Nil from a version before them.
        var ways: [String: Leave.Go]?
    }
    /// iOS shows notices without Caboose, so they are worked out for the next days.
    static let ahead: TimeInterval = 7 * 86_400
    private static let again: TimeInterval = 600, near: TimeInterval = 3 * 3_600
    /// Addresses looked up in one look.
    private static let lookups = 6
    /// Within this many metres of the place iOS says that the person is there.
    static let there = 200.0

    @ObservationIgnored private let app: AppModel
    /// Counts what is new, for a page that shows it.
    private(set) var news = 0
    @ObservationIgnored var here: Leave.Here?
    /// When the position was read last. It can be older than that.
    @ObservationIgnored private var looked: Date?
    /// Where the position was that an answer is for, by the name of the way. In memory only too: after a start of the app only the same reading is
    /// the same place.
    @ObservationIgnored private var asked: [String: Spot] = [:]
    /// False: no address is looked up and no travel time is asked by itself, and the estimate stands. The app that the person opened turns it on.
    @ObservationIgnored var live = false
    @ObservationIgnored var eta: (Spot, Spot, Date, Leave.By) async -> Reply = LeaveDesk.apple
    @ObservationIgnored private(set) var work: Task<Void, Never>?

    init(_ app: AppModel) { self.app = app }

    private var memory: Memory {
        get { app.defaults.data(forKey: "leave").flatMap { try? JSONDecoder().decode(Memory.self, from: $0) } ?? Memory() }
        set { if let d = try? JSONEncoder().encode(newValue) { app.defaults.set(d, forKey: "leave") } }
    }
    func known() -> Leave.Known {
        let m = memory
        return .init(spots: m.spots.compactMapValues { f in f.lat.flatMap { lat in f.lon.map { Spot(lat: lat, lon: $0) } } }, kept: m.kept, last: m.last, here: here, asked: asked, zones: m.spots.compactMapValues(\.zone), ways: m.ways ?? [:])
    }
    private func keep(_ id: String, _ now: Date, _ until: Date, _ change: (inout Leave.Kept) -> Void) {
        var m = memory
        m.kept = m.kept.filter { $0.value.until > now }; m.tries = m.tries.filter { $0.value > now - 14 * 86_400 }; m.none = m.none.filter { m.tries[$0] != nil }
        var k = m.kept[id] ?? .init(until: until + 3 * 86_400)
        change(&k)
        m.kept[id] = k; memory = m
    }

    // MARK: What is known

    /// `all` with the plans of the next days, as the notices need them.
    func filled(_ all: [Ahead.One], _ now: Date) -> [Ahead.One] { Leave.fill(all, known(), now, .current, near: Self.ahead, later: true) }
    /// The moment of a card on the page of `f`, with its plan, worked out over all folders.
    private func one(_ f: Folder, _ c: MomentCard.Card, _ now: Date) -> Ahead.One? { one(f, c, all(f, now)) }
    private func all(_ f: Folder, _ now: Date) -> [Ahead.One] { Leave.fill(app.folders.moments(page: f.id), known(), now, .current) }
    private func one(_ f: Folder, _ c: MomentCard.Card, _ all: [Ahead.One]) -> Ahead.One? {
        let role = ["boarding", "gate"].contains(c.role) ? "departure" : c.role
        return all.first { $0.folder == f.id && $0.card.legType == c.legType && $0.card.role == role && $0.card.sources.contains(where: c.sources.contains) }
    }
    func plan(_ f: Folder, _ c: MomentCard.Card, _ now: Date) -> Leave.Plan? { one(f, c, now)?.plan }
    /// The way of `c` that leads to no plan, so that another one can be chosen.
    func stuck(_ f: Folder, _ c: MomentCard.Card, _ now: Date) -> Leave.Stuck? { let all = all(f, now); return one(f, c, all).flatMap { Leave.stuck($0, all, known(), now, .current) } }

    // MARK: The position

    /// The first card that needs the location asks for it: it is timed, its place is known, it is near, and no start is. An answer is for good.
    func wants(_ f: Folder, _ c: MomentCard.Card, _ now: Date) -> Bool {
        guard !memory.asked, app.position.undecided() else { return false }
        let all = all(f, now), k = known()
        guard let o = one(f, c, all), o.plan == nil, !Leave.starts(o, all, k, now, .current), !o.card.closed, o.card.at > now, Leave.due(o.card, .current) != nil else { return false }
        return Moment(Day(o.card.at, .current).plus(days: -1), Ahead.evening).date(.current) <= now && Leave.to(o.card, k) != nil
    }
    func answered() { var m = memory; m.asked = true; memory = m; news += 1 }
    /// The person allows it, and iOS asks its question now.
    func allow(_ f: Folder, _ c: MomentCard.Card) async {
        answered()
        guard let got = try? await app.position.now() else { return }
        take(got)
        _ = started(f, c, app.folders.now())
    }
    private func take(_ got: Position.Got) { here = .init(spot: got.at.spot, within: got.at.within, read: app.folders.now() - max(0, got.at.age)); looked = app.folders.now() }

    /// Reads the position for `c` when it is of today, with Caboose on the screen and at most once in ten minutes, and keeps of it how far it was.
    func look(_ f: Folder, _ c: MomentCard.Card) async {
        let now = app.folders.now()
        guard c.timed, !c.address.isBlank, c.at > now, Day(c.at, .current) == Day(now, .current), app.position.allowed() else { return }
        if here == nil || looked.map({ (0..<Self.again).contains(now.timeIntervalSince($0)) }) != true {
            guard let got = try? await app.position.now() else { return }
            take(got)
        }
        _ = started(f, c, app.folders.now())
    }
    @discardableResult func started(_ f: Folder, _ c: MomentCard.Card, _ now: Date) -> Bool {
        guard let o = one(f, c, now), let p = o.plan, let to = Leave.to(o.card, known()) else { return false }
        let id = Leave.id(o, to), was = memory.kept[id], read = p.start.read, far = read == nil ? 0 : Leave.far(p.start.metres)
        // Only what is new is news, else a card on the screen would begin again and again. At a place with a name, the position of before is no start
        // any more.
        guard p.start.read == nil || p.start.spot != nil, was?.read != read || was?.far ?? 0 != far else { return true }
        keep(id, now, o.card.at) { [at = asked[id]] k in
            k.read = read; k.far = far
            if let a = k.answer, read != nil, a.from.isEmpty, Leave.fits(a, p.start, at) { k.answer?.read = read }
        }
        news += 1
        PlannedNotices.soon()
        return true
    }

    // MARK: The travel time

    /// Learns what the plans of `all` lack, and puts the notices right when there is something new. One at a time.
    func learn(_ all: [Ahead.One]) {
        guard live, work == nil else { return }
        work = Task { [weak self] in
            guard let self else { return }
            let new = await places(all), times = await due(all)
            if new || times { news += 1; await PlannedNotices.fit() }
            work = nil
        }
    }
    /// Looks up on the iPhone where the addresses are, each of them once.
    private func places(_ all: [Ahead.One]) async -> Bool {
        let now = app.folders.now()
        let near = all.map(\.card).filter { c in (c.at > now - 12 * 3_600 || c.legType == Leg.stay && c.at > now - 60 * 86_400) && c.at <= now + Self.ahead }.sorted { $0.at < $1.at }
        var all: [String] = []
        for c in near {
            for (a, lat, lon) in [(c.address, c.lat, c.lon)] + (c.arrives.map { [($0.address, $0.lat, $0.lon)] } ?? []) where lat == 0 && lon == 0 { all.append(a) }
        }
        return !(await look(all).isEmpty)
    }
    /// The addresses that were asked for while a page is open.
    final class Tried { var addresses: Set<String> = [] }
    /// Looks up on the iPhone those of `addresses` that it does not know, a few at a time, and gives what is known after each time. None is asked
    /// twice while the page is open, also when more are looked up than are kept.
    func locate(_ addresses: [String], _ tried: Tried, found: (Leave.Known) -> Void) async {
        found(known())
        while !Task.isCancelled {
            let asked = await look(addresses.filter { !tried.addresses.contains($0) }, zones: true)
            if asked.isEmpty { return }
            tried.addresses.formUnion(asked); found(known())
        }
    }
    /// Looks up the first of `addresses` that are not known yet, with `zones` also those without an answer about their zone. Gives the ones it
    /// asked for.
    private func look(_ addresses: [String], zones: Bool = false) async -> [String] {
        guard live else { return [] }
        let now = app.folders.now(), had = memory.spots.filter { $0.value.lat != nil ? !zones || $0.value.zone != nil : (0...3_600).contains(now.timeIntervalSince($0.value.at)) }
        var new: [String] = []
        for a in addresses where !a.isBlank && had[a] == nil && !new.contains(a) { new.append(a) }
        for a in new.prefix(Self.lookups) {
            let s = await app.position.coords(a)
            var m = memory
            if let s { m.spots[a] = .init(at: now, lat: s.spot.lat, lon: s.spot.lon, zone: s.zone) } else if m.spots[a]?.lat == nil { m.spots[a] = .init(at: now) }
            if m.spots.count > 60, let old = m.spots.min(by: { $0.value.at < $1.value.at })?.key { m.spots[old] = nil }
            memory = m
        }
        return Array(new.prefix(Self.lookups))
    }
    private func due(_ all: [Ahead.One]) async -> Bool {
        var new = false
        for o in Leave.fill(all, known(), app.folders.now(), .current) where o.plan != nil { if await ask(o, tap: false) { new = true } }
        return new
    }
    /// The person taps the travel time.
    func ask(_ f: Folder, _ c: MomentCard.Card) async {
        if let o = one(f, c, app.folders.now()), await ask(o, tap: true) { news += 1; PlannedNotices.soon() }
    }
    /// One request for the way to `o`. By itself once, and once more in the last three hours, when the roads and the timetable of then are
    /// known. A tap asks again. Never twice in ten minutes for one booking. Without an answer the estimate stands.
    private func ask(_ o: Ahead.One, tap: Bool) async -> Bool {
        let now = app.folders.now(), k = known()
        guard let p = o.plan, !p.there, tap || now < p.leave, let from = p.start.spot, let to = Leave.to(o.card, k), let due = Leave.due(o.card, .current) else { return false }
        let mine = p.start.kind == .here
        if mine, here?.within ?? .infinity > Leave.sharp { return false }
        let id = Leave.id(o, to)
        var m = memory
        guard [id, o.key].allSatisfy({ m.tries[$0].map { abs(now.timeIntervalSince($0)) >= Self.again } ?? true }) else { return false }
        if !tap {
            if m.none.contains(id) { return false }
            if p.answered, let asked = m.kept[id]?.answer?.asked, asked >= o.card.at - Self.near || now < o.card.at - Self.near { return false }
        }
        m.tries[id] = now; m.tries[o.key] = now; memory = m
        switch await eta(Leave.rounded(from), Leave.rounded(to), due, p.by) {
        case .found(let minutes, let before):
            asked[id] = mine ? from : nil
            keep(id, now, o.card.at) { k in
                k.answer = .init(by: p.by, minutes: minutes, before: max(minutes, before), from: mine ? "" : Leave.place(from), asked: now, read: p.start.read)
                // The person can have been read at another place while the answer was on its way.
                if let read = p.start.read, read > k.read ?? .distantPast { k.read = read; k.far = Leave.far(p.start.metres) }
            }
            return true
        case .nothing: var m = memory; m.none.insert(id); memory = m; return false
        case .failed: return false
        }
    }
    /// The person chose how to go, and the choice holds for the next ones too.
    func choose(_ f: Folder, _ c: MomentCard.Card, _ by: Leave.By) async {
        let now = app.folders.now()
        guard let o = one(f, c, now), let to = Leave.to(o.card, known()) else { return }
        keep(Leave.id(o, to), now, o.card.at) { $0.by = by }
        var m = memory; m.last = by; memory = m
        news += 1
        PlannedNotices.soon()
        await ask(f, c)
    }

    /// A way of a planned day. `due` is when one is there.
    struct Ask { let from: Spot, to: Spot, by: Leave.By, due: Date }
    /// Asks for each of `l` once and gives what is known then. Without an answer the estimate stands.
    func ways(_ l: [Ask]) async -> [String: Leave.Go] {
        for a in l where live && !Task.isCancelled {
            let k = Leave.way(a.from, a.to, a.by)
            if memory.ways?[k] != nil { continue }
            switch await eta(Leave.rounded(a.from), Leave.rounded(a.to), a.due, a.by) {
            case .found(let minutes, let before):
                var m = memory, all = m.ways ?? [:]
                all[k] = Leave.Go(minutes: minutes, before: max(minutes, before), at: app.folders.now().timeIntervalSince1970)
                if all.count > 60, let old = all.min(by: { $0.value.at < $1.value.at })?.key { all[old] = nil }
                m.ways = all; memory = m; news += 1
            case .nothing: continue
            case .failed: return memory.ways ?? [:]
            }
        }
        return memory.ways ?? [:]
    }
    /// Where `address` is, from a plan that looked it up already.
    func learn(_ address: String, _ p: Spot) {
        guard !address.isBlank, memory.spots[address]?.lat == nil else { return }
        var m = memory; m.spots[address] = .init(at: app.folders.now(), lat: p.lat, lon: p.lon); memory = m
    }

    /// The time alone, without the way: Apple Maps shows that itself after a tap on Directions.
    static func apple(_ from: Spot, _ to: Spot, _ due: Date, _ by: Leave.By) async -> Reply {
        await first(within: .seconds(8)) {
            func item(_ s: Spot) -> MKMapItem { MKMapItem(location: CLLocation(latitude: s.lat, longitude: s.lon), address: nil) }
            let r = MKDirections.Request()
            r.source = item(from); r.destination = item(to); r.arrivalDate = due
            r.transportType = switch by { case .foot: .walking; case .car: .automobile; case .transit: .transit }
            do {
                let e = try await MKDirections(request: r).calculateETA(), minutes = Int((e.expectedTravelTime / 60).rounded(.up))
                // The last bus can be there long before the time.
                return .found(minutes: minutes, before: by == .transit ? Int((due.timeIntervalSince(e.expectedDepartureDate) / 60).rounded(.up)) : minutes)
            } catch let e as MKError where e.code == .directionsNotFound { return .nothing } catch { return .failed }
        } ?? .failed
    }

    // MARK: Arrival

    /// Two hours after Directions, and not longer than half an hour after the booking began.
    private static func watched(_ c: MomentCard.Card, _ now: Date) -> Date { min(now + 2 * 3_600, c.at + 1_800) }

    /// The person is on the way to `c`. iOS says once when they are there, also with Caboose closed. It needs the precise location that was
    /// allowed before, and asks for nothing. Nothing is marked done by it. It is over at the end of `watched`, or when the booking is.
    func follow(_ f: Folder?, _ c: MomentCard.Card) async {
        let now = app.folders.now()
        guard let f, let o = one(f, c, now), !o.card.closed, now < Self.watched(o.card, now), app.near.phone.location() == .exact, let to = Leave.to(o.card, known()) else { return }
        if let h = here, now.timeIntervalSince(h.read) <= Leave.fresh, PlaceText.distance(h.spot, to) <= Self.there { return }
        await AheadBell.follow(o, to, until: Self.watched(o.card, now))
    }
}
