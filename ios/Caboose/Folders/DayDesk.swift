import Foundation

/// The iPhone's side of the plan of a day: what is on the day, what the person likes, the lookups, and what becomes of a plan. The rules are in
/// `DayMaker` and `DayFinder`. See docs/design/day-plan.md.
struct DayDesk {
    /// A day of a trip as the page shows it.
    struct Held {
        let folder: Folder, plan: TripStops.DayPlan, town: String, known: Leave.Known, stops: [PlannedStop], notes: [String]
        /// What is booked on the day, for `DayFinder`.
        let booked: [PlaceAlike.Booking]
        func spot(_ s: PlannedStop) -> Spot? { known.spots[TripStops.search(s, town)] }
        /// The stops of a plan that Caboose made, and is in use.
        var made: [PlannedStop] { stops.filter(\.mark.made) }
    }
    let app: AppModel, says: (String) -> Void
    init(_ app: AppModel, says: @escaping (String) -> Void = { _ in }) { self.app = app; self.says = says }

    /// The lookups, which a test or a debug build can answer itself.
    static var web: (AppModel, FolderWork, @escaping (String) -> Void) -> any DayFinder.Web = { Phone(desk: RentalDesk(app: $0, work: $1), says: $2) }
    private struct Phone: DayFinder.Web {
        let desk: RentalDesk, says: (String) -> Void
        func find(_ q: String) async throws -> [RentalBranch.Hit] { try DayDesk.answered(await Web.find(q)) }
        func sure(_ question: String, _ state: JSON) async -> Double? { await desk.app.decide([Question(name: "day_place", words: question)], state, seconds: FolderDesk.wait).chance("day_place") }
        func progress(_ line: String) async { says(line) }
        func search(_ q: String) async -> [RentalBranch.Hit] { await desk.search(q) }
        func page(_ url: String) async -> String? { await desk.page(url) }
        func ask(_ system: String, _ user: String) async -> String? { await desk.ask(system, user) }
        func country(_ town: String) async -> String? { await desk.country(town) }
        func listings(_ q: String) async -> [RentalBranch.Listing] { await desk.listings(q) }
        func coords(_ address: String) async -> (lat: Double, lon: Double)? { await desk.coords(address) }
    }

    /// The hits of the web search. Throws where it was refused and only Wikipedia answered: that knows no opening hours and few places, and would
    /// look like an answer.
    nonisolated static func answered(_ w: WebFound) throws -> [RentalBranch.Hit] { if w.wikipedia { throw SearchRefused() }; return w.hits.map { RentalBranch.Hit(url: $0.url, title: $0.title) } }

    /// The day and the time that a trip counts from. A debug build can set them.
    var now: Date {
        #if DEBUG
        if Debug.clock == nil, let day = Debug.today { return Moment(day, Debug.minute).date(.current) }
        #endif
        return app.folders.now()
    }
    private var today: Day { Day(now, .current) }
    private func state(_ f: Folder) -> FolderState { FolderState(f.mails, FolderPapers.counted(f.mails, f.entries), zone: app.folders.work.zone, cancels: f.told.cancels) }
    private func sections(_ f: Folder, _ s: FolderState) -> TripPlan? {
        s.frame(f.trip, line: f.shown, today: today).map { frame in let p = TripPlan.of(frame, s.dayTrip?.booked() ?? [], hidden: f.trip.hidden); return p.sections.isEmpty ? TripPlan.bare(frame) : p }
    }

    /// The days of the trip `f`.
    func days(_ f: Folder) -> [Day] {
        let s = state(f), plan = (sections(f, s)?.sections ?? []).flatMap { $0.days.map(\.day) }
        return Set(plan + (s.dayTrip?.days ?? []).map(\.day)).sorted()
    }
    /// The day that `arg` of a call means: "2027-04-13", or the name of a weekday, which is the next one of the trip.
    static func day(_ arg: String, _ days: [Day], _ today: Day) -> Day? {
        if let d = FolderCheck.date(arg.trimmingCharacters(in: .whitespaces)), days.contains(d) { return d }
        for w in arg.lowercased().split(whereSeparator: { !$0.isLetter }) where w.count >= 4 {
            let d = w == "today" ? today : w == "tomorrow" ? today.plus(days: 1) : OpenHours.weekday(String(w)).flatMap { n in days.first { $0 >= today && $0.weekday == n } }
            if let d { return days.contains(d) ? d : nil }
        }
        return nil
    }

    /// The day `day` of the folder `f`, with the places of its addresses.
    func read(_ f: Folder, _ day: Day) async -> Held {
        let s = state(f), trip = s.dayTrip, town = sections(f, s)?.section(day)?.stop.place ?? "", rows = trip?.days.first { $0.day == day }?.rows ?? [], stops = TripStops.of(f.entries)
        var known = app.leave.known()
        await app.leave.locate(TripStops.addresses(day, rows, stops, trip, town), LeaveDesk.Tried()) { known = $0 }
        let booked = rows.map { TripStops.booking($0.stop.leg, $0.stop.entry.words, known) }
        return Held(folder: f, plan: TripStops.day(day, rows, stops, trip, known, town), town: town, known: known, stops: stops.filter { s in s.day == day && !rows.contains { TripStops.same(s, $0.stop.leg, $0.stop.entry.words, known, town) } }, notes: Self.notes(f), booked: booked)
    }
    /// What the person said for the trip `f`, for the sheet too.
    static func notes(_ f: Folder) -> [String] { Array(f.entries.filter { $0.said && $0.current && $0.kind != .step }.sorted { $0.at > $1.at }.prefix(4).map(\.words)) }

    /// Lines of About me that a day of a trip can go by: what counts always, and of the rest what is about travel and food. Never what the person
    /// turned down. The person's own words come first, and of what Caboose counted only when they take their trains.
    static func goesBy(_ all: [AboutThing]) -> [AboutThing] {
        Array(all.filter { !$0.never && !AboutMe.packs($0) && (!$0.found || Insights.kind($0.key) == Insights.time) && ($0.pinned || ["travel", "food"].contains(AboutMe.topic($0.topic))) }
            .sorted { $0.found != $1.found ? $1.found : $0.pinned != $1.pinned ? $0.pinned : $0.created > $1.created }.prefix(20))
    }
    static func lines(_ app: AppModel) -> [AboutThing] { app.settings.aboutOff ? [] : goesBy(app.about.all.map(\.thing)) }
    static func words(_ m: AboutThing) -> String { AboutMe.atEnd(AboutMe.words(m)) }
    /// Keeps `text` in About me for every trip, in place of `old`.
    static func always(_ app: AppModel, _ old: AboutThing?, _ text: String) {
        let desk = app.about
        if let old { return desk.change(old.id, text, topic: old.topic) }
        desk.add(text)
        if let m = desk.all.first(where: { !$0.never && AboutMe.flat($0.text) == AboutMe.flat(text) && $0.topic.isEmpty }) { desk.change(m.id, m.text, topic: "travel") }
    }
    /// What counts for a kitchen: food in About me, and the diagnoses of Your health, also while it is locked. They go to the model that picks
    /// among the places of a page and nowhere else: not on the screen, not in a search, not into the chat.
    private func food(_ about: [AboutThing]) -> [String] {
        let ill = DoctorTool.healthFolders(app).filter { $0.state != .removed }.flatMap { f in f.entries.filter { $0.kind == .diagnosis && !$0.gone && $0.replaced == nil }.map { $0.words.isBlank ? $0.value : $0.words } }
        return about.filter { AboutMe.topic($0.topic) == "food" }.map { Self.words($0) } + ill.grouped { $0 }.map(\.key).prefix(12)
    }

    /// The minutes of the day `d` at `now`, or nil for another day.
    static func clock(_ d: TripStops.DayPlan, _ now: Date) -> Int? { let m = Moment(now, Zones.of(d.zone) ?? .current); return m.day == d.day ? m.minute : nil }

    /// The hours of rain on `day` where it is spent. Empty when nobody can say: too far off, no connection. Only for a page or a plan that the
    /// person looks at.
    func wet(_ p: Spot, _ clocks: String, _ day: Day) async -> Set<Int> {
        let zone = Zones.of(clocks) ?? .current
        guard (0...2).contains(Day(now, zone).days(to: day)), let data = try? await Self.forecast(p) else { return [] }
        return WeatherCard.wet(data, day, zone)
    }
    static var forecast: (Spot) async throws -> Data = { try await Met.shared.forecast(lat: $0.lat, lon: $0.lon) }

    /// Makes a plan of `day` from the `words` of the person, or changes the one that is there: the `open` card of the chat, or the plan in use. A
    /// plan that does not pass `DayMaker.faults` is not shown.
    /// `before`: what the person asked for in this chat for a plan of this day that is gone.
    func make(_ f: Folder, _ day: Day, _ words: String, _ open: PlanCard?, before: String = "") async throws -> PlanCard {
        says("Looking at the day")
        let h = await read(f, day), about = Self.lines(app), used = open == nil && !h.made.isEmpty
        let near = h.known.spots[h.town] ?? h.plan.begin
        let d = DayFinder.On(day: day, town: h.town, near: near, far: h.plan.driven.contains(true) ? 80_000 : 25_000, about: about.map { Self.words($0) } + h.notes, food: food(about), today: today, booked: h.booked)
        let had = open.map { o in o.stops.map { o.pool[$0.place] }.filter { !d.has($0.name, $0.address, $0.spot) } } ?? PlanCard.places(h.stops, h.spot), rest = (open?.pool ?? []).filter { p in !had.contains { $0.name == p.name } && !d.has(p.name, p.address, p.spot) }
        let plan = open?.brief ?? (used ? h.made.map { "about \($0.mark.about) \($0.name)" } : [])
        let web = Self.web(app, app.folders.work, says)
        var ask = DayFinder.Ask()
        if plan.isEmpty || !words.isBlank {
            says("Reading what you want")
            let before = plan.isEmpty ? before : ""
            // Nothing in an answer about a change is most often an answer that went wrong, so it is asked for once more.
            for _ in 0..<2 where ask == DayFinder.Ask() {
                ask = DayFinder.ask(await web.ask(DayFinder.reading(d, plan), DayFinder.wish(words, d, plan, before: before)), before.isEmpty ? words : "\(words) \(before)", d, plan, again: !before.isEmpty)
            }
            ask = await DayFinder.named(ask, d, web)
        }
        try Task.checkCancellation()
        func look(_ ask: DayFinder.Ask, _ had: [DayPlace], fit: String = "") async throws -> DayFinder.Found? {
            do { return try await DayFinder.find(ask, d, web, had: had, fit: fit) } catch is CancellationError { throw CancellationError() } catch { return nil }
        }
        var found: DayFinder.Found? = DayFinder.Found(pool: [], lost: [])
        if !ask.search.isEmpty || ask.places.contains(where: { n in !(had + rest).contains { DayFinder.one($0.name, n) } }) {
            found = DoctorTool.searchOn(app) ? try await look(ask, had + rest.filter { p in !ask.places.contains { DayFinder.one($0, p.name) } }) : nil
        }
        var card = PlanCard(folder: f.code, day: day.iso)
        if found == nil, plan.isEmpty { card.missing = .search; card.wish = DayWish(words: words); card.says = card.told(ask, words, had: nil, [], silent: false); return card }
        says("Putting the day together")
        let wet = if let near { await wet(near, h.plan.zone, day) } else { Set<Int>() }, clock = Self.clock(h.plan, now), from = open?.from ?? DayMaker.begun(h.plan)
        var ways = h.known.ways, next = PlanCard.next(ask, words, open?.wish ?? DayWish(), now: had, rest: rest, found: found?.pool ?? [], from: from)
        func frame() -> DayMaker.Frame { DayMaker.frame(h.plan, next.wish, now: clock, wet: wet, ways: ways) }
        var fr = frame(), made = await Self.made(fr, next.pool, next.most, next.was, next.core)
        if made.stops.isEmpty, let first = found, !ask.search.isEmpty, next.pool.allSatisfy({ $0.open(day).away }), let more = try await look(DayFinder.again(d), next.pool, fit: next.pool.isEmpty ? words : DayFinder.open(d)) {
            found = DayFinder.Found(pool: more.pool + first.pool, lost: first.lost, none: first.none, silent: first.silent)
            next = PlanCard.next(ask, words, open?.wish ?? DayWish(), now: had, rest: rest, found: more.pool + first.pool, from: from)
            fr = frame(); made = await Self.made(fr, next.pool, next.most, next.was, next.core)
        }
        // Buses go when they go, so the plan asks for them, a few at most. By car and on foot the estimate does until the plan is used.
        let bus = DayMaker.steps(fr, made, next.pool).filter { $0.to.by == .transit && $0.to.metres > 0 && $0.to.said == nil }.prefix(4)
        if !bus.isEmpty, !made.stops.isEmpty {
            says("Looking for connections")
            ways = await app.leave.ways(bus.compactMap { s in
                guard let a = s.from, let b = s.into else { return nil }
                return LeaveDesk.Ask(from: a, to: b, by: s.to.by, due: Self.due(h.plan, s.stop >= 0 ? made.stops[s.stop].about : fr.fixed[s.fixed].at))
            })
            fr = frame(); made = await Self.made(fr, next.pool, next.most, made.stops.map(\.place), next.core)
        }
        try Task.checkCancellation()
        card = PlanCard.of(f.code, fr, next.wish, next.pool, made, lost: found?.lost ?? [])
        if let found, card.missing == nil {
            card.notes += found.none.map { "Nothing was found for \"\($0)\"." } + found.silent.map { "The web search did not answer for \"\($0)\"." }
                + card.unmet.filter { n in plan.isEmpty || found.pool.contains { n.contains("\"\($0.wish)\"") } }
        } else if found == nil { card.notes.append(PlanCard.silent) }
        var short = ask
        short.search = ask.search.map { $0.hasSuffix(d.town) ? String($0.dropLast(d.town.count)).trimmingCharacters(in: .whitespaces) : $0 }
        func said(_ c: PlanCard) -> PlanCard { var c = c; c.says = c.told(short, words, had: plan.isEmpty ? nil : had.map(\.name), fr.fixed, silent: found == nil); return c }
        guard DayMaker.faults(fr, DayMaker.stands(made, next.pool), strict: true).isEmpty else { throw ToolFault("The plan has a clash, so it is not shown.") }
        if plan.isEmpty || card.missing != nil { return said(card) }
        // Before and after stand on the card. The person's word changes a plan in use at once, with Undo.
        card.changes = PlanCard.changes(open.map { o in o.stops.map { (o.pool[$0.place].name, $0.about) } } ?? h.made.map { ($0.name, $0.mark.about) }, card.stops.map { (card.pool[$0.place].name, $0.about) })
        if card.changes.isEmpty { card.changes = [PlanCard.same] }
        return said(used ? use(f, card) : card)
    }
    /// Many orders are tried, so it is done beside the screen.
    @concurrent private static func made(_ f: DayMaker.Frame, _ pool: [DayPlace], _ most: Int, _ was: [Int], _ core: Int) async -> DayMaker.Made { DayMaker.make(f, pool, most: most, was: was, core: core) }
    private static func due(_ d: TripStops.DayPlan, _ minute: Int) -> Date { Moment(d.day, minute).date(Zones.of(d.zone) ?? .current) }

    /// Puts `card` on the day, in place of an earlier plan. What the person put there stays. Then each way is asked for once, see
    /// `LeaveDesk.ways`.
    func use(_ f: Folder, _ card: PlanCard) -> PlanCard {
        for s in card.stops { let p = card.pool[s.place]; app.leave.learn(p.address, p.spot) }
        let was = app.folders.work.usePlan(f, card.on, card.entries(at: app.folders.now()), card.times), on = card.on, desk = DayDesk(app)
        Task { await desk.asked(f, on) }
        var card = card
        card.state = .used; card.added = was.added; card.old = was.entries
        return card
    }
    /// Takes `card` back. Where another plan took its place there is nothing left to take back, and the card says so.
    func back(_ f: Folder, _ card: PlanCard) -> PlanCard {
        var card = card
        if card.replaced(f.entries) { card.state = .newer; card.added = []; card.old = []; return card }
        app.folders.word(f) { $0.undoWas(f, FolderWork.Was(entries: card.old, added: card.added)) }
        card.state = .back; card.added = []; card.old = []
        return card
    }

    /// Each way of the day once.
    private func asked(_ f: Folder, _ day: Day) async {
        let p = await read(f, day).plan
        _ = await app.leave.ways(p.items.indices.compactMap { i in
            guard let way = p.items[i].way, !way.said, let to = p.places[i].into, let from = p.items[..<i].lastIndex(where: \.holds).map({ p.places[$0].out }) ?? p.begin else { return nil }
            return LeaveDesk.Ask(from: from, to: to, by: way.by, due: Self.due(p, p.items[i].at / 60))
        })
    }
}
