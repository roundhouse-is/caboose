import Foundation

/// The iPhone's side of the packing list: what `Packing` works from, read out of the trip, Your health, About me and what `PackSky` keeps. See
/// docs/design/packing-list.md.
@MainActor struct PackDesk {
    let app: AppModel
    init(_ app: AppModel) { self.app = app }

    /// The packing list of a trip.
    nonisolated struct Held: Sendable {
        let data: PackData, at: Packing.At, sheet: Packing.Sheet
        /// "Selvhaven and Kornmark, Mon 12 to Mon 19 Apr".
        let sub: String, first: Day?, closed: Bool
        fileprivate let terms: [Int: Int]
        /// The ticket to show, see `TicketDesk`, and Your health.
        let ticket: String?, health: UUID?
        let towns: [PackSky.Town], near: [PackSky.Town], open: [[String]]
        /// The mail that a line comes from, or nil.
        func mail(_ l: Packing.Line) -> Int? { l.key.hasPrefix(Packing.bring) ? Int(l.of).flatMap { terms[$0] } : nil }
    }
    /// What it is worked out from, read from the store at one time.
    private nonisolated struct Ask: Sendable {
        var mails: [FolderMail], entries: [FolderEntry], told: [CancelTold], trip: TripData, shown: String, state: Folder.State, events: [TripEvent]
        var own: (mails: [FolderMail], entries: [FolderEntry])?, health: UUID?, locked: Bool, region: String, things: [Packing.Thing], units: WeatherCard.Units, asks: PackSky.Asks, papers: URL, zone: TimeZone
    }

    var now: Date { DayDesk(app).now }

    /// The list of the trip `f`, from what the iPhone has. Asks nobody. Nil when it is no trip.
    func view(_ f: Folder, net: Packing.Net = .fine, now: Date? = nil) async -> Held? {
        guard f.kindName == Folder.tripKind, !f.trip.not, f.state == .kept || f.state == .closed else { return nil }
        let now = now ?? self.now, zone = app.folders.work.zone, own = app.store.folders.first { $0.isHealth && FolderState($0.mails, $0.entries, zone: zone).patient.isEmpty }
        var events: [TripEvent] = []
        if f.trip.calendar, let b = FolderState(f.mails, f.entries, zone: zone).frame(f.trip, line: f.shown, today: Day(now, .current)), let a = b.first {
            events = await CalendarRead.trip(a, b.last ?? a, off: app.settings.calendarsOff, desk: app.calendars).events
        }
        let things = app.settings.aboutOff ? [] : app.memories.all.map(\.thing).filter { AboutMe.packs($0) && !$0.never }.sorted { $0.created < $1.created }.map { Packing.Thing(id: $0.id.uuidString, text: $0.text, always: $0.pinned) }
        let ask = Ask(mails: f.mails, entries: f.entries, told: f.told.cancels, trip: f.trip, shown: f.shown, state: f.state, events: events, own: own.map { ($0.mails, $0.entries) }, health: own?.id, locked: app.lock.isShut,
                      region: HealthRegion.current, things: things, units: Weather.units(), asks: PackSky.asks, papers: FolderFiles.folder(app.store), zone: zone)
        return await Self.work(ask, net, now)
    }
    @concurrent private static func work(_ a: Ask, _ net: Packing.Net, _ now: Date) async -> Held {
        let today = Day(now, .current), state = FolderState(a.mails, a.entries, zone: a.zone, today: today, cancels: a.told), frame = state.frame(a.trip, line: a.shown, today: today, calendar: a.events)
        let terms = AgreementTerms.of(state.given, mails: state.mails, zone: a.zone, told: a.told), trip = state.dayTrip
        let cards = (trip.map { MomentCard.all($0, terms) } ?? []).filter { !$0.cancelled }
        let first = frame.flatMap { $0.month ? nil : $0.first }, last = first.map { frame?.last ?? $0 }, dead = a.state != .kept || Self.dead(frame)

        var lines: [AgreementTerms.TermLine] = []
        for g in terms.agreements where !g.cancelled {
            for l in g.effective + g.conflicts.filter({ $0.topic == "bring" }).flatMap({ [$0.first, $0.second] }) where l.fact.topic == "bring" && !lines.contains(where: { $0.entry.id == l.entry.id }) { lines.append(l) }
        }
        let known = PackSky.kept(a.asks)
        var open: [[String]] = []
        let brings = cards.filter { $0.role != "end" && !$0.bring.isEmpty }.flatMap { c in
            one(c.bring, known.same, &open).compactMap { text -> Packing.Bring? in
                guard let l = lines.filter({ $0.fact.summary.trimmingCharacters(in: .whitespacesAndNewlines) == text }).max(by: { $0.entry.at < $1.entry.at }) else { return nil }
                let from = l.source.name.isBlank || l.mine ? "" : l.source.paper ? l.source.name : "\(FolderTrip.whose(l.source.name)) mail"
                return .init(entry: l.entry.id, booking: c.entryId, text: text, what: about(c), day: c.day, from: from)
            }
        }
        var codes: [Int: [DetectedCode]] = [:]
        for p in state.papers where p.place == .inside {
            if let file = p.file, FileManager.default.fileExists(atPath: a.papers.appending(path: file.name).path) { let k = TicketKept.codes(file); if !k.isEmpty { codes[p.id] = k } }
        }
        let tickets = trip.map { TicketDesk(state, codes: codes, trip: $0, frame: frame, terms: terms, now: now, today: today) } ?? .none
        let ways = cards.filter { Leg.ways.contains($0.legType) && $0.day >= today && !$0.closed }

        var towns: [PackSky.Town] = []
        for s in frame?.stops ?? [] where !s.cancelled && !towns.contains(where: { $0.name == s.place }) {
            let stay = s.bookings.lazy.compactMap { b in state.planEntries.first { $0.id == b }.flatMap(Leg.of) }.first { $0.type == Leg.stay && !$0.from.address.isBlank }
            towns.append(.init(name: s.place, address: stay?.from.address ?? ""))
        }
        let days = frame.map(Packing.days) ?? []
        var lands: [Packing.Land] = [], skies: [String: Packing.Sky] = [:]
        for t in towns {
            guard let w = PackSky.place(known, t) else { skies[t.name] = .init(found: nil); continue }
            if !w.code.isEmpty { lands.append(.init(code: w.code, name: w.land.isEmpty ? w.code : w.land)) }
            let k = PackSky.of(a.asks, w)
            skies[t.name] = .init(found: w.lat != nil, at: k.map { Date(milliseconds: $0.at) }, days: (k?.days ?? [:]).reduce(into: [:]) { l, d in if let on = Day(d.key) { l[on] = d.value } })
        }

        let own = a.own.map { FolderState($0.mails, $0.entries, zone: a.zone, today: today) }
        let meds = (own?.medicines ?? []).filter { $0.sure && !$0.gone }.map { e in Packing.Med(id: e.id, name: e.value.isBlank ? e.words : e.value, strength: e.value.isBlank ? "" : e.words, info: HealthOrders.parseInfo(e)) }
        var i = Packing.Input(today: today, first: first, last: last, data: a.trip.pack, home: a.region)
        i.lands = lands; i.flight = cards.contains { $0.legType == Leg.flight }; i.brings = brings
        i.cars = cards.filter { $0.legType == Leg.car && $0.role == "start" }.map { .init(entry: $0.entryId, day: $0.day) }
        i.ways = ways.map { .init(name: $0.way.isEmpty ? $0.title : $0.way, flight: $0.legType == Leg.flight, ticket: !tickets.on($0).isEmpty) }
        i.meds = meds; i.closed = HealthOrders.closed(own?.notices ?? []); i.locked = a.locked
        i.days = days; i.skies = skies; i.net = net; i.units = a.units; i.zone = .current; i.things = a.things
        return Held(data: a.trip.pack, at: Packing.at(a.trip.pack, first: first, last: last, today: today, dead: dead), sheet: Packing.of(i),
                    sub: frame.map { f in [Packing.and(towns.map(\.name)), f.spoken].filter { !$0.isEmpty }.joined(separator: ", ") } ?? "", first: first, closed: a.state != .kept,
                    terms: lines.reduce(into: [:]) { $0[$1.entry.id] = $1.source.id }, ticket: ways.lazy.compactMap { tickets.on($0).first?.id }.first, health: a.health,
                    towns: towns, near: towns.filter { Packing.near(days, $0.name, today) }, open: open)
    }
    private nonisolated static func dead(_ f: TripFrame?) -> Bool { f.map { !$0.stops.isEmpty && $0.stops.allSatisfy(\.cancelled) } ?? false }
    private nonisolated static func about(_ c: MomentCard.Card) -> String { c.legType == Leg.car ? "the car" : [c.way, c.company].first { !$0.isEmpty } ?? c.title }
    /// `lines` once each. Two that nobody could compare both stay, unlike on a card with little room: a paper that is missing costs the trip. Those
    /// go to `open`.
    private nonisolated static func one(_ lines: [String], _ same: [String: Bool], _ open: inout [[String]]) -> [String] {
        var kept: [String] = []
        for l in lines {
            var twin = false
            for k in kept { if let s = same[BringLines.key(k, l)] { if s { twin = true } } else { open.append([k, l]) } }
            if !twin { kept.append(l) }
        }
        return kept
    }

    /// Finds out where the towns of `v` are, by the lookup of iOS, and which of its lines mean the same. True when the list has to be worked out
    /// again.
    func find(_ v: Held) async -> Bool {
        let asks = PackSky.asks, new = await PackSky.places(asks, v.towns, now)
        var said: [String: Bool] = [:]
        for p in v.open { if let s = await app.folders.sameBring(p[0], p[1]) { said[BringLines.key(p[0], p[1])] = s } }
        if !said.isEmpty { PackSky.same(asks, said) }
        return new || !said.isEmpty
    }
    /// Asks for the forecast of the towns of `v` that it reaches. Only while the list is open.
    func ask(_ v: Held) async -> Packing.Net {
        let asks = PackSky.asks, k = PackSky.kept(asks), base = app.settings.weatherAddress
        return await PackSky.ask(asks, v.near.compactMap { PackSky.place(k, $0) }, base: base.isEmpty ? Met.base : base, now)
    }

    /// Changes what the person did on the list of `f`. Gives what was there, for Undo. The notice of the evening
    /// before says what is open, so it is planned again.
    @discardableResult func change(_ f: Folder, _ act: (PackData) -> PackData) -> PackData {
        var t = f.trip
        let old = t.pack
        t.pack = act(old)
        if t.pack != old { f.trip = t; try? app.store.context.save(); PlannedNotices.soon() }
        return old
    }

    /// The trips that are still to come, for the order day of a medicine.
    var away: [HealthOrders.Away] { Self.away(app.store.folders, app.folders.work.zone, Day(now, .current)) }
    static func away(_ all: [Folder], _ zone: TimeZone, _ today: Day) -> [HealthOrders.Away] {
        all.compactMap { f in
            guard f.kindName == Folder.tripKind, f.state == .kept, !f.trip.not, let t = FolderState(f.mails, f.entries, zone: zone, today: today).frame(f.trip, line: f.shown, today: today),
                  !t.month, !dead(t), let a = t.first, a > today else { return nil }
            return .init(first: a, last: t.last ?? a)
        }
    }

    /// The trips that begin on `days`, each with the line for the notice of the evening before. None where nothing is open or the list is not there.
    func still(_ now: Date) async -> [Day: AheadBell.Pack] {
        var out: [Day: AheadBell.Pack] = [:]
        for f in app.store.folders where f.kindName == Folder.tripKind && f.state == .kept {
            guard let first = FolderState(f.mails, f.entries, zone: app.folders.work.zone).frame(f.trip, line: f.shown, today: Day(now, .current))?.first, first > Day(now, .current).plus(days: -1), out[first] == nil else { continue }
            let eve = max(now, Moment(first.plus(days: -1), Ahead.evening).date(.current))
            if let v = await view(f, now: eve), v.at == .above, v.first == first, !v.sheet.still.isEmpty { out[first] = .init(folder: f.id, line: v.sheet.still) }
        }
        return out
    }
}
