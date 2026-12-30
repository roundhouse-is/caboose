import Foundation

/// Several steps of a chat can be about the same event: it was added, moved and taken out again. Undo of one takes back what was done to its
/// events after it too, the last first, so that any order ends with the calendar as it was. An event that was added goes, and nothing puts it
/// back. When somebody changed an event since, or between two steps, all of it stays. The same rules as `UndoChain` on Android, see
/// docs/architecture/calendar-events.md.
@MainActor struct EventChain {
    /// What a step did to one event. `kind` tells where the step keeps it.
    private struct Act { enum Kind { case change, far, here }; let step: Int, kind: Kind, made: EventBack, key: String }
    /// The steps that are another now, and what the model reads in place of their results. `ok` is false when the step could not be taken back in full.
    /// `said` is for the person when part of it was: which events are out and which still stand.
    struct Outcome { var ok = false, steps: [Int: Step] = [:], told: [Int: String] = [:], said = "" }

    /// The steps of the chat in their order.
    let steps: [Step], reach: CalendarChange.Reach
    private let acts: [Act]

    init(_ steps: [Step], _ reach: CalendarChange.Reach) {
        self.steps = steps; self.reach = reach
        acts = Self.makeActs(steps)
    }
    private static func makeActs(_ steps: [Step]) -> [Act] {
        steps.enumerated().flatMap { i, s -> [Act] in
            let far = s.adds ?? []
            // The days of a series share one name in iOS, so each stands for itself.
            let changes = CalendarChange.decoded(s.undo).enumerated().map { n, b in Act(step: i, kind: .change, made: b, key: b.href.isEmpty && (b.all || b.was?.rules.isEmpty == false) ? "\(i) \(n)" : Self.key(b)) }
            let here = far.isEmpty ? Self.added(s) : []
            return changes + far.map { Act(step: i, kind: .far, made: $0, key: Self.key($0)) } + here.map { Act(step: i, kind: .here, made: $0, key: Self.key($0)) }
        }
    }
    /// The calendar lock keys for undoing the step at `at`, so unrelated calendars do not wait for each other.
    static func lockKeys(_ steps: [Step], at: Int) -> Set<String> {
        guard steps.indices.contains(at) else { return [] }
        let acts = makeActs(steps)
        let mine = acts.filter { $0.step == at }
        guard !mine.isEmpty else { return [] }
        let eventKeys = Set(mine.map(\.key))
        let touchedSteps = Set(acts.filter { eventKeys.contains($0.key) }.map(\.step))
        return Set(acts.filter { touchedSteps.contains($0.step) }.map { calendarKey($0.made) })
    }
    private static func calendarKey(_ b: EventBack) -> String {
        if b.href.isEmpty { return "phone" }
        if !b.calendar.isEmpty { return "remote:\(b.account):\(b.calendar)" }
        let dir = b.href.range(of: "/", options: .backwards).map { String(b.href[..<$0.lowerBound]) } ?? b.href
        return "remote:\(b.account):\(dir)"
    }
    private static func key(_ b: EventBack) -> String { b.href.isEmpty ? "phone:\(b.id)" : "\(b.account) \(b.href)" }
    /// The events of this iPhone that a step added. Only their ids are kept, and the call has the rest.
    static func added(_ s: Step) -> [EventBack] {
        let ids = s.events ?? []
        if let here = s.here { return ids.map { id in here.first { $0.id == id } ?? EventBack(how: .added, id: id) } }
        let names = Arguments(s.arguments).flatMap { try? EventPlan($0).events } ?? []
        return ids.enumerated().map { i, id in names.count == ids.count ? EventBack(how: .added, id: id, title: names[i].title, begin: names[i].span.start, seen: EventSeen(names[i])) : EventBack(how: .added, id: id) }
    }

    /// Takes back what the step at `at` did.
    func undo(_ at: Int) async -> Outcome {
        let s = steps[at], call = s.tool == EventPlan.name ? Arguments(s.arguments) : nil, mine = acts.indices.filter { acts[$0].step == at }
        guard !mine.isEmpty else { return Outcome(ok: s.events?.isEmpty == true && EventPlan.isBack(s.result)) }
        var done = Set<Int>(), changes: [Int] = [], far: [(at: [Int], made: EventBack)] = [], here: [Int] = [], again: [[Int]] = []
        for key in WordSearch.unique(mine.map { acts[$0].key }) {
            let l = Array(acts.indices.filter { acts[$0].key == key }.drop { acts[$0].step != at }), first = acts[l[0]], last = acts[l.last!]
            if l.allSatisfy({ acts[$0].step == at }) {
                switch first.kind { case .change: changes += l; case .far: far.append((l, first.made)); case .here: here += l }
            } else if await !unbroken(l) { continue } else if first.kind == .change { changes += l } else if last.made.how == .out { done.formUnion(l) } else if first.kind == .far {
                var b = first.made
                b.title = last.made.title; b.begin = last.made.begin; b.etag = last.made.etag
                far.append((l, b))
            } else { again.append(l) }
        }
        changes.sort()
        let back = await CalendarChange.back(changes.map { acts[$0].made }, reach)
        done.formUnion(back.done.map { changes[$0] })
        var asked = back.asked
        if mine.allSatisfy({ acts[$0].kind != .change || done.contains($0) }) {
            if !far.isEmpty {
                // The ones taken out before one that could not be asked are out, so the step does not hold them any more.
                if let r = await reach.desk?.takeOut(far.map(\.made)) { for f in far where r.out.contains(f.made) { done.formUnion(f.at) }; asked = r.asked } else { asked = false }
            }
            if !here.isEmpty, let gone = await Phone.takeBack(here.map { acts[$0].made.id }, call: call) { done.formUnion(here.filter { gone.contains(acts[$0].made.id) }) }
            for l in again where await CalendarChange.remove(acts[l.last!].made) { done.formUnion(l) }
        }
        return outcome(at, mine, done, (back.done, back.ids, back.tags), asked)
    }

    /// Whether nobody but Caboose changed the event of `l` from the first of these acts to the last, and since. A server says the last itself.
    private func unbroken(_ l: [Int]) async -> Bool {
        for (a, b) in zip(l, l.dropFirst()) where !follows(a, b) { return false }
        let last = acts[l.last!].made
        return !last.href.isEmpty || last.how != .changed ? true : await CalendarChange.stands(last)
    }
    /// Whether `b` found the event as `a` left it. A server without tags leaves only what a new event is known by.
    private func follows(_ a: Int, _ b: Int) -> Bool {
        let x = acts[a].made, y = acts[b].made
        if !y.href.isEmpty {
            if let before = y.before, !before.isEmpty, !x.etag.isEmpty { return before == x.etag }
            return x.how == .added && CalendarDesk.added(y.ics, x)
        }
        guard let was = y.was else { return false }
        if x.how == .added { return Arguments(steps[acts[a].step].arguments).map { !Phone.changed(was, $0) } ?? true }
        return x.now.map { $0.same(was) } ?? (x.title == was.title && x.begin == was.begin)
    }

    private func outcome(_ at: Int, _ mine: [Int], _ done: Set<Int>, _ back: (done: Set<Int>, ids: [String: String], tags: [String: String]), _ asked: Bool) -> Outcome {
        /// What a step still holds, as it is now: an event that was put back has another name or another tag.
        func left(_ i: Int) -> (changes: [EventBack], far: [EventBack], here: [EventBack]) {
            let l = acts.indices.filter { acts[$0].step == i && !done.contains($0) }.map { n -> (Act.Kind, EventBack) in
                var b = acts[n].made
                // A series that came back has the day itself.
                if !b.day { b.id = back.ids[b.id] ?? b.id }
                if !b.href.isEmpty, let next = acts.indices.first(where: { $0 > n && acts[$0].key == acts[n].key }), done.contains(next), follows(n, next), let tag = back.tags[b.href] { b.etag = tag }
                return (acts[n].kind, b)
            }
            return (l.filter { $0.0 == .change }.map(\.1), l.filter { $0.0 == .far }.map(\.1), l.filter { $0.0 == .here }.map(\.1))
        }
        var out = Outcome()
        for i in WordSearch.unique(acts.map { "\($0.step)" }).compactMap(Int.init) where i != at {
            let gone = acts.indices.filter { acts[$0].step == i && done.contains($0) }.map { acts[$0].made }, l = left(i)
            var s = steps[i]
            if gone.isEmpty { hold(&s, l) } else if l.changes.isEmpty && l.far.isEmpty && l.here.isEmpty {
                s.events = []; s.adds = nil; s.here = nil; s.undo = nil; s.result = EventPlan.before; out.told[i] = EventPlan.toldBefore
            } else {
                hold(&s, l)
                s.result = Self.without(s.result, gone, acts.filter { $0.step == i && $0.kind == .change }.map(\.made), l.changes)
                out.told[i] = "Done, but the user took it back for \(gone.map(\.title).joined(separator: ", ")). It still holds for \((l.changes + l.far).map(\.title).joined(separator: ", "))."
            }
            if s != steps[i] { out.steps[i] = s }
        }
        let changed = mine.filter { acts[$0].kind == .change }, new = mine.filter { acts[$0].kind != .change }, gone = new.filter(done.contains)
        var s = steps[at]
        guard asked, changed.allSatisfy(done.contains), new.isEmpty || !gone.isEmpty else {
            // What is taken back already is not tried again.
            hold(&s, left(at))
            if s != steps[at] { out.steps[at] = s }
            // Part of it went: the card and the model say which are out and which still stand, not that nothing could be done.
            // Nothing went because the calendar could not be reached: the card says so, and nothing is told of a change that was not made.
            let went = mine.filter(done.contains), stand = mine.filter { !done.contains($0) }
            if !stand.isEmpty, !went.isEmpty || !asked {
                out.said = Self.part(back: went.map { acts[$0].made.title }, stands: stand.map { acts[$0].made.title }, unreached: !asked)
                if !went.isEmpty { out.told[at] = "The user took it back, but only in part. " + out.said }
            }
            return out
        }
        // Something that was done before this step still stands, so the calendar is not as it was yet.
        let between = mine.contains { m in
            let b = acts[m].made, notes = steps[..<at].filter { $0.result.hasPrefix(EventPlan.out + ",") }
            return acts.contains { $0.step < at && ($0.key == acts[m].key || b.href.isEmpty && $0.made.href.isEmpty && CalendarChange.series($0.made.id) == CalendarChange.series(b.id)) }
                || !b.title.isEmpty && notes.contains { $0.result.contains(b.title) }
        }
        // iOS does not say which days of a series were taken out, but the steps of the chat do.
        let bare = done.contains { n in
            let b = acts[n].made
            return b.all && b.how == .out && (b.apart == true || acts.contains { $0.made.day && $0.step < acts[n].step && CalendarChange.series($0.made.id) == CalendarChange.series(b.id) })
        }
        let stays = new.filter { !done.contains($0) }.map { acts[$0].made.title }.filter { !$0.isEmpty }
        s.events = []; s.adds = nil; s.here = nil; s.undo = nil
        s.result = gone.count < new.count ? EventPlan.out(but: stays) : changed.isEmpty ? EventPlan.out : bare ? EventPlan.bare : between ? EventPlan.back(changed.map { acts[$0].made }) : EventPlan.before
        out.told[at] = gone.count < new.count ? EventPlan.out(gone.count, of: new.count, but: stays) : changed.isEmpty ? "Added, but the user took it out of the calendar again."
            : bare ? "Done, but the user took it back. \(EventPlan.bare)." : between ? "Done, but the user took it back: the calendar is as it was before this call." : EventPlan.toldBefore
        out.steps[at] = s; out.ok = true
        return out
    }
    /// What the person reads when only part of an Undo went through: the events taken back, those that still stand, and why. A title that is
    /// not known counts for one event. When nothing went, it says that and why. The same cases as on Android, see `event-result.json`.
    nonisolated static func part(back: [String], stands: [String], unreached: Bool) -> String {
        func names(_ l: [String]) -> String {
            let named = l.filter { !$0.isEmpty }
            return named.count == l.count ? l.formatted(.list(type: .and).locale(Locale(identifier: "en_GB"))) : l.count == 1 ? "1 event" : "\(l.count) events"
        }
        let why = unreached ? "The calendar of your mail account cannot be reached. Try Undo again when you are online."
            : "The rest was changed since, or could not be reached."
        return back.isEmpty ? "Nothing was taken back. \(why)" : "Taken back: \(names(back)). Not taken back: \(names(stands)). \(why)"
    }
    private func hold(_ s: inout Step, _ l: (changes: [EventBack], far: [EventBack], here: [EventBack])) {
        if s.undo != nil, CalendarChange.decoded(s.undo) != l.changes { s.undo = l.changes.isEmpty ? nil : CalendarChange.encoded(l.changes) }
        if s.adds?.isEmpty == false { if s.adds != l.far { s.adds = l.far; s.events = l.far.map(\.id) } } else if s.events?.isEmpty == false { s.events = l.here.map(\.id); if s.here != nil { s.here = l.here } }
    }
    /// The result of a step whose events of `gone` went with the Undo of another: their lines go, and the count is that of `left`.
    static func without(_ result: String, _ gone: [EventBack], _ all: [EventBack], _ left: [EventBack]) -> String {
        var l = result.components(separatedBy: "\n")
        guard let head = l.firstIndex(where: { $0.hasPrefix("Changed ") || $0.hasPrefix("Took ") }), l.count > head + all.count, l[(head + 1)...(head + all.count)].allSatisfy({ $0.hasPrefix("- ") }) else { return result }
        for i in all.indices.reversed() where gone.contains(all[i]) { l.remove(at: head + 1 + i) }
        l[head] = CalendarChange.done(left.count { $0.how == .changed }, out: left.count { $0.how != .changed }) + "."
        return l.joined(separator: "\n")
    }

    // MARK: Lists from before

    /// The events that the steps took out and that are still out, for the lists that were read before.
    static func gone(_ steps: [Step], _ zone: TimeZone = .current) -> [FactCards.Gone] {
        var out: [FactCards.Gone] = [], there = Set<String>(), refs = Set<String>()
        func add(_ title: String, _ begin: Date, ref: String = "") {
            let start = FactCards.iso(begin, zone)
            // A whole day begins at midnight here.
            out += [start].map { FactCards.Gone(ref: ref, title: Moments.flat(title), start: $0) } + (start.hasSuffix("T00:00") ? [FactCards.Gone(ref: ref, title: Moments.flat(title), start: String(start.prefix(10)))] : [])
        }
        for s in steps where s.state == .done {
            for b in CalendarChange.decoded(s.undo) where b.how == .out || b.how == .hidden { add(b.title, b.begin, ref: b.how == .out ? b.id : ""); if b.how == .out { refs.insert(b.href.isEmpty ? b.id : "caldav:\(b.account):\(b.href)") } }
            guard s.tool == EventPlan.name, let plan = Arguments(s.arguments).flatMap({ try? EventPlan($0).events }) else { continue }
            if s.events?.isEmpty == true, s.result.hasPrefix(EventPlan.out) { for p in plan where !s.result.dropFirst(EventPlan.out.count).contains(p.title) { add(p.title, p.span.start) } }
            else if let ids = s.events, ids.count == plan.count { for (id, p) in zip(ids, plan) { there.insert("\(id)\n\(Moments.flat(p.title)) \(FactCards.iso(p.span.start, zone).prefix(16))") } }
        }
        // It was added again since, under another name.
        let again = Set(there.filter { t in !refs.contains(String(t.prefix { $0 != "\n" })) }.map { String($0.drop { $0 != "\n" }.dropFirst()) })
        return out.filter { !$0.ref.isEmpty || !again.contains("\($0.title) \($0.start)") }
    }
}
