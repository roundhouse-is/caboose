import Foundation

/// A stop of a plan: the index of its place, when, and how one gets there.
nonisolated struct DayStop: Codable, Equatable, Sendable { let place: Int, about: String, way: Int, by: String }
nonisolated struct DayLeft: Codable, Equatable, Sendable { let name: String, why: String }
/// A line of the plan as it is shown. `way` is how one gets there, and `said` the lines under the name.
nonisolated struct DayLine: Codable, Equatable, Sendable { let time: String, name: String; var way = "", said: [String] = [], booked = false, url = "", site = "" }

/// The plan of a day as a card of the chat holds it: open until the person uses it or leaves it. The words are made with it, so the card says
/// later what it said then. `added` and `old` are what **Undo** takes back. `changes` are what a change of a plan in use did, before and after.
/// `from` is when the day begins, for a change that says "later".
nonisolated struct PlanCard: Codable, Equatable, Sendable {
    enum State: String, Codable { case open, used, left, back
        /// A newer plan of the chat took its place.
        case newer }
    /// Why there is no plan.
    enum Missing: String, Codable { case search, places, room, closed }
    let folder: Int, day: String
    var wish = DayWish(), pool: [DayPlace] = [], stops: [DayStop] = [], left: [DayLeft] = [], lines: [DayLine] = [], sum = "", notes: [String] = [], changes: [String] = []
    var state = State.open, added: [Int] = [], old: [FolderEntry] = [], missing: Missing?, from = "", call = ""
    /// What the chat says of it. Code writes it, see `told`.
    var says = ""

    var on: Day { FolderCheck.date(day)! }
    var named: String { FolderTrip.on(on) }
    var weekday: String { String(named.prefix { $0 != " " }) }
    var text: String { (try? JSONEncoder().encode(self)).map { String(decoding: $0, as: UTF8.self) } ?? "" }
    /// This card once the plan `new` is on its day. It has nothing to take back any more, the new one has. Nil when nothing changes.
    func after(_ new: PlanCard) -> PlanCard? {
        guard state == .used, folder == new.folder, day == new.day else { return nil }
        var c = self
        c.state = .newer; c.added = []; c.old = []
        return c
    }
    /// Among `l` is a plan of the day that this card did not put there.
    func replaced(_ l: [FolderEntry]) -> Bool { TripStops.of(l).contains { $0.mark.made && $0.mark.on == day && !added.contains($0.id) } }
    var title: String { missing != nil ? "No plan for \(named)" : changes.isEmpty ? "A plan for \(named)" : "\(named), changed" }
    /// What the card says where there is no plan.
    var why: String {
        switch missing {
        case .search: "Caboose cannot look for places now, because the web search does not answer. Add the places you know. Caboose works out the order and the times."
        case .places: "No place was found that a page names and the map knows. Say it in other words, or add the places you know."
        case .closed: "What was found is closed on this day. Say in other words what you would like, or add the places you know."
        case .room: "Nothing fits between what is booked on this day."
        case nil: ""
        }
    }

    static func of(_ card: String) -> PlanCard? {
        guard let c = try? JSONDecoder().decode(PlanCard.self, from: Data(card.utf8)), FolderCheck.date(c.day) != nil else { return nil }
        return c
    }

    /// The card of `made`.
    static func of(_ folder: Int, _ f: DayMaker.Frame, _ wish: DayWish, _ pool: [DayPlace], _ made: DayMaker.Made, lost: [String] = []) -> PlanCard {
        var c = PlanCard(folder: folder, day: f.day.iso, wish: wish, pool: pool, left: made.left.map { DayLeft(name: pool[$0.place].name, why: $0.why) } + lost.map { DayLeft(name: $0, why: "The map does not know it") }, from: FolderTrip.shown(f.start))
        if made.stops.isEmpty { c.missing = pool.isEmpty ? .places : pool.allSatisfy { $0.open(f.day).away } ? .closed : .room; return c }
        let steps = DayMaker.steps(f, made, pool)
        c.lines = steps.map { x in
            if x.fixed >= 0 { let b = f.fixed[x.fixed]; return DayLine(time: b.timed ? FolderTrip.shown(b.at) : "", name: b.name, way: x.to.words, booked: b.booked) }
            let s = made.stops[x.stop], p = pool[s.place], meal = !made.stops.prefix(x.stop).contains { pool[$0.place].meal }
            return DayLine(time: "about \(FolderTrip.shown(s.about))", name: p.name, way: x.to.words, said: said(p, f.day, meal: meal), url: p.url, site: p.site)
        }
        c.stops = made.stops.map { DayStop(place: $0.place, about: FolderTrip.shown($0.about), way: $0.way, by: $0.by.rawValue) }
        c.sum = sum(f, pool, made, steps); c.notes = f.notes + near(made.stops.map { pool[$0.place] })
        return c
    }
    /// Said once, and only where hours were read that say nothing of the holiday.
    private static func near(_ l: [DayPlace]) -> [String] {
        let x = l.filter { $0.holiday > 0 && !$0.hours.isEmpty && !($0.holiday == 2 && OpenHours.holidays($0.hours)) }
        return x.isEmpty ? [] : [x.contains { $0.holiday == 2 } ? "This is a holiday there, so opening hours can differ." : "A holiday is near, so opening hours can differ."]
    }
    /// The things that the person wanted, places were found for, and none of them is in the plan.
    var unmet: [String] {
        var seen = Set<String>()
        return pool.map(\.wish).filter { w in !w.isEmpty && seen.insert(w).inserted && !stops.contains { pool[$0.place].wish == w } }.map { "Nothing for \"\($0)\" fits on this day, see Left out." }
    }

    static let same = "Nothing is changed.", silent = "The web search does not answer, so no new place was looked for."
    /// What the chat says of this card after the person asked for `ask` in their `words`. The model has no say in it: it would tell of changes that
    /// nobody made. `had` are the names of the places in the plan before, or nil where there was none.
    func told(_ ask: DayFinder.Ask, _ words: String, had: [String]?, _ fixed: [DayMaker.Fixed], silent: Bool) -> String {
        if missing != nil { return "No plan for \(named). \(why)" + (had == nil ? "" : " The plan that was there stays as it is.") }
        var out: [String] = []
        let plan = stops.map { pool[$0.place] }, changed = changes.filter { $0 != Self.same }, low = { (s: String) in s.prefix(1).lowercased() + s.dropFirst() }
        out.append(had == nil ? "A plan for \(named) is on the card." : changed.isEmpty ? "The plan for \(named) is as it was." : "The plan for \(named) is changed: \(changed.joined(separator: "; ")).")
        if had != nil, changed.isEmpty, !words.isBlank, ask == DayFinder.Ask() { out.append("It is not clear what should be different. Say a time, a place or a kind of place.") }
        // What was asked for and did not come about.
        let new = plan.filter { p in had.map { !$0.contains(p.name) } ?? true }
        out += notes.filter { $0.hasPrefix("Nothing was found for") || $0.hasPrefix("Nothing for") }
        if had != nil, !silent { for q in ask.search where !new.contains(where: { !$0.wish.isEmpty && q.hasPrefix($0.wish) }) && !notes.contains(where: { n in let l = n.split(separator: "\""); return l.count > 1 && q.hasPrefix(l[1]) }) { out.append("Nothing new was found for \"\(q)\".") } }
        if silent { out.append(Self.silent) }
        for n in ask.places where !plan.contains(where: { DayFinder.one($0.name, n) }) {
            let l = left.first { DayFinder.one($0.name, n) }
            out.append(fixed.contains { $0.booked && DayFinder.one($0.name, n) } ? "\(n) is booked already." : "\(n) is not in the plan" + (l.map { ": \(low($0.why))." } ?? "."))
        }
        for x in fixed where x.booked && x.hard && x.timed && ask.drop.contains(where: { DayFinder.one($0, x.name) || DayFinder.flat($0).contains(DayFinder.flat(x.name)) }) {
            out.append("\(x.name) stays at \(FolderTrip.shown(x.at)), because it is booked.")
        }
        if !ask.start.isEmpty || !ask.end.isEmpty || ask.later != 0, let first = stops.first, let last = stops.last {
            let end = FolderTrip.clock(ask.end), later = !ask.start.isEmpty || ask.later != 0
            if later { out.append("The first stop is \(pool[first.place].name), about \(first.about).") }
            if end != nil { out.append("The last stop is done about \(FolderTrip.shown((FolderTrip.clock(last.about) ?? 0) + pool[last.place].stay)).") }
            for b in fixed.filter({ b in b.booked && b.hard && b.timed && (later || end.map { b.until > $0 } ?? true) }).prefix(3) { out.append("\(b.name) stays at \(FolderTrip.shown(b.at)), because it is booked.") }
        }
        if state == .open { out.append(had == nil ? "Write what should be different, or tap Use this plan." : "Tap Use this plan to put it on the day.") }
        var seen = Set<String>()
        return out.filter { seen.insert($0).inserted }.joined(separator: " ")
    }

    /// The ways of the day up to the first booking after the plan, and when one is done.
    private static func sum(_ f: DayMaker.Frame, _ pool: [DayPlace], _ made: DayMaker.Made, _ steps: [DayMaker.Step]) -> String {
        guard let last = made.stops.last, let n = steps.lastIndex(where: { $0.stop >= 0 }) else { return "" }
        let next = steps.indices.contains(n + 1) ? steps[n + 1] : nil, on = steps.prefix(n + (next == nil ? 1 : 2)).map(\.to).filter { !$0.words.isEmpty }
        let km = Int(on.reduce(0) { $0 + $1.metres } * 1.4 / 1_000 + 0.5), ways = Set(on.map(\.by)), by = ways.count == 1 ? ways.first?.words ?? "" : "on the way"
        let way = on.isEmpty ? "All of it is close together" : "About \(Leave.span(on.reduce(0) { $0 + $1.minutes })) \(by)" + (km > 0 ? ", \(km) km" : "")
        let before = next.map { x in let b = f.fixed[x.fixed]; return ", before \(b.name)" + (b.hard ? " at \(FolderTrip.shown(b.at))" : "") } ?? ""
        return "\(way). Done about \(FolderTrip.shown(last.about + pool[last.place].stay))\(before)."
    }

    /// The lines under a place: how long, and when it is open with who says so. `meal`: no place to eat stands before it.
    static func said(_ p: DayPlace, _ day: Day, meal: Bool = true) -> [String] { ["\(Leave.span(p.stay)) there", hours(p.hours, p.site, day, p.holiday)] + (p.meal && meal ? [Self.meal] : []) }
    /// Said once, at the first place to eat. It names nothing of the person, so it can stand there under the lock too.
    static let meal = "Say there what you cannot eat."
    /// The words of the page on three lines at most. The rest is behind **Open its page**.
    private static func short(_ words: String) -> String {
        let s = words.split(whereSeparator: \.isWhitespace).joined(separator: " ")
        return s.count <= quote ? s.trimmingCharacters(in: CharacterSet(charactersIn: ". ")) : s.prefix(quote).split(separator: " ").dropLast().joined(separator: " ").trimmingCharacters(in: CharacterSet(charactersIn: ".,;: ")) + "…"
    }
    private static let quote = 140
    /// One line: when it is open, and the `site` that says so.
    static func hours(_ words: String, _ site: String, _ day: Day, _ holiday: Int = 0) -> String {
        if words.isEmpty { return "Opening hours not found. Look before you go." }
        let o = OpenHours.of(words, day, holiday: holiday == 2), by = site.isEmpty ? "" : ", \(site)"
        return !o.known ? "Its page says: \(short(words))\(by)" : o.closed ? "Closed on this day\(by)" : "Open \(o.words)\(by)"
    }

    /// What the model gets of a plan: its lines in few words.
    var brief: [String] { lines.map { "\($0.time) \($0.name)\($0.booked ? " (booked)" : "")".trimmingCharacters(in: .whitespaces) } }

    // MARK: what becomes of it

    /// The entries of the stops that Caboose found. Those that the person had put on the day only get their time, see `times`.
    func entries(at: Date) -> [FolderEntry] {
        stops.enumerated().compactMap { i, s in
            let p = pool[s.place]
            if p.own != 0 { return nil }
            var e = TripStops.entry(p.name, p.address, on, about: s.about, at: at + Double(i) / 1_000)
            e.plan = StopMark(on: day, about: s.about, made: true, stay: p.stay, hours: p.hours, site: p.site, seen: p.seen, outside: p.outside, meal: p.meal, holiday: p.holiday).text
            return e
        }
    }
    var times: [Int: String] { Dictionary(stops.filter { pool[$0.place].own != 0 }.map { (pool[$0.place].own, $0.about) }) { a, _ in a } }

    /// The places of the stops `all` that stand on a day: those of a plan, and those of the person without a time. `spot` is where the phone's
    /// lookup has them.
    static func places(_ all: [PlannedStop], _ spot: (PlannedStop) -> Spot?) -> [DayPlace] {
        all.filter { $0.mark.made || $0.about == nil }.enumerated().sorted { ($0.element.mark.about, $0.offset) < ($1.element.mark.about, $1.offset) }.compactMap { _, s in
            let m = s.mark
            return spot(s).map { DayPlace(name: s.name, address: s.address, lat: $0.lat, lon: $0.lon, stay: m.stay ?? 60, meal: m.meal, outside: m.outside, hours: m.hours, site: m.site, seen: m.seen, must: !m.made, own: m.made ? 0 : s.id, holiday: m.holiday) }
        }
    }

    /// `core`: so many of the first places are no leftovers, see `DayMaker.make`.
    struct Next: Sendable { let wish: DayWish, pool: [DayPlace], most: Int, was: [Int], core: Int }
    /// What to make a plan of after the person said `ask` about the plan with the places `now`, in their order, and `rest`, which were left out.
    /// `found` are new. `from` is when the plan begins.
    static func next(_ ask: DayFinder.Ask, _ words: String, _ wish: DayWish, now: [DayPlace], rest: [DayPlace], found: [DayPlace], from: String) -> Next {
        func out(_ p: DayPlace) -> Bool { ask.drop.contains { DayFinder.one($0, p.name) || DayFinder.flat(p.name).contains(DayFinder.flat($0)) } }
        let stay = now.filter { !out($0) }, wanted = rest.filter { p in ask.places.contains { DayFinder.one($0, p.name) } }.map { p in var p = p; p.must = true; return p }
        let new = found.filter { f in !now.contains { DayFinder.one($0.name, f.name) } }
        var seen = Set<String>()
        let core = Array((new.filter(\.must) + wanted + stay + new.filter { !$0.must }).filter { seen.insert($0.name).inserted }.prefix(DayMaker.pool))
        let pool = Array((core + rest.filter { !out($0) && seen.insert($0.name).inserted }).prefix(DayMaker.pool))
        var start = ask.start
        if start.isEmpty { start = ask.later == 0 ? wish.start : FolderTrip.clock(wish.start.isEmpty ? from : wish.start).map { FolderTrip.shown(min(max($0 + ask.later, 0), 23 * 60)) } ?? "" }
        let fresh = Set((new + wanted).map(\.name)), more = pool.contains { fresh.contains($0.name) }
        let most = ask.most > 0 ? ask.most : now.isEmpty ? DayMaker.most : min(max(stay.count + (more ? max(1, now.count - stay.count) : 0), 1), 6)
        let said = String([wish.words, words].filter { !$0.isBlank }.joined(separator: ". ").prefix(600))
        return Next(wish: DayWish(words: said, start: start, end: ask.end.isEmpty ? wish.end : ask.end, by: ask.by.isEmpty ? wish.by : ask.by, most: most), pool: pool, most: most,
                    was: pool.indices.filter { i in stay.contains { $0.name == pool[i].name } }, core: core.count)
    }

    /// Before and after, by the name of the place.
    static func changes(_ old: [(name: String, time: String)], _ new: [(name: String, time: String)]) -> [String] {
        old.filter { o in !new.contains { $0.name == o.name } }.map { "\($0.name): taken out" } + new.compactMap { n in
            guard let o = old.first(where: { $0.name == n.name }) else { return "\(n.name): new, about \(n.time)" }
            return o.time == n.time ? nil : "\(n.name): about \(n.time)" + (o.time.isEmpty ? ", it had no time" : " instead of \(o.time)")
        }
    }
}
