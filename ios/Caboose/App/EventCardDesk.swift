import Foundation

/// The result cards of one chat: reads their events again, saves what is tapped at once, and takes back one step at a time.
@Observable final class EventCardDesk {
    /// What was tapped and is not saved, by its event.
    struct Fault { var key: String, said: String, again: (() -> Void)? = nil }
    /// A change of an event with other people, that waits for a word of the person.
    struct Held: Equatable { var key: String, was: EventLook.There, now: Occurrence, remind: Int? }
    /// How one card stands now. `looked`: what the calendar says of each event, nothing while it was not asked.
    struct Now { var looked: [String: EventLook] = [:], saving = false, undoing = false, fault: Fault?, held: Held? }

    private(set) var now: [String: Now] = [:]
    /// What the last Undo of a card said when it did not go whole and the reason was not a change since: which events are out and which still stand, or that nothing is out because the calendar cannot be reached. Not there for a card that went whole.
    private(set) var parts: [String: String] = [:]
    @ObservationIgnored private unowned let chat: ChatModel
    @ObservationIgnored private let reach: () -> CalendarChange.Reach
    @ObservationIgnored private let read: (EventBack) async -> EventLook
    @ObservationIgnored private var queues: [String: (id: UUID, task: Task<Void, Never>)] = [:]
    @ObservationIgnored private var activeUndos: [String: Int] = [:]
    @ObservationIgnored var clock: () -> Date = { .now }
    static let noReach = "The calendar of your mail account cannot be reached.", out = "Taken out", again = "Added again"

    init(_ chat: ChatModel, reach: (() -> CalendarChange.Reach)? = nil, read: ((EventBack) async -> EventLook)? = nil) {
        self.chat = chat
        let reach = reach ?? { [unowned chat] in .init(desk: chat.app.calendars, off: chat.app.settings.calendarsOff) }
        self.reach = reach; self.read = read ?? { await CalendarChange.look($0, reach()) }
    }
    private func set(_ g: EventGroup, _ f: (inout Now) -> Void) { f(&now[g.id, default: Now()]) }
    /// One after the other per card, so unrelated cards do not wait for each other.
    private func one(_ g: EventGroup, _ what: @escaping () async -> Void) async {
        let before = queues[g.id]?.task, token = UUID()
        let now = Task { await before?.value; await what() }
        queues[g.id] = (token, now)
        await now.value
        if queues[g.id]?.id == token { queues[g.id] = nil }
    }

    /// Reads the events of `g` as they are now.
    func look(_ g: EventGroup) async {
        var all: [String: EventLook] = [:]
        for e in g.events { all[e.id] = e.gone ? .gone : await read(e.last) }
        // What stands at the same time matters while the event is new, and not each time an old chat is opened.
        if EventResults.fresh(g.rows[g.rows.count - 1], .now, .current) {
            let r = reach(), plan = EventPlan(steps: [])
            for (k, l) in all {
                guard case .there(var t) = l else { continue }
                guard let there = await (r.desk?.there(off: r.off) ?? r.phone)?(t.event.begin, t.event.end) else { continue }
                t.clash = plan.same(there.filter { EventPlan.clashes(t.event.allDay, t.event.begin..<max(t.event.end, t.event.begin + 1), $0) && EventId.key($0) != EventId.key(t.event) }.map(plan.clash)).first
                all[k] = .there(t)
            }
        }
        set(g) { $0.looked = all }
    }

    func change(_ g: EventGroup, _ keys: [String], _ c: EventChange) { Task { await save(g, keys, c) } }
    func takeOut(_ g: EventGroup, _ key: String) { Task { await save(g, [key], nil) } }
    func undo(_ g: EventGroup) { Task { await back(g) } }
    func leave(_ g: EventGroup) { set(g) { $0.held = nil } }
    func send(_ g: EventGroup) { Task { await sendNow(g) } }
    func sendNow(_ g: EventGroup) async {
        guard let h = now[g.id]?.held, let f = h.was.facts else { return }
        await one(g) { [self] in await put(g, [h.key], [EventStep(was: h.was.event, now: h.now, facts: f, all: false, remind: h.remind, had: h.was.remind)]) { [weak self] in self?.send(g) } }
    }

    /// Saves `c` for the events `keys` of the card, or takes them out when it is nil.
    func save(_ g: EventGroup, _ keys: [String], _ c: EventChange?) async { await one(g) { [self] in await saveNow(g, keys, c) } }
    private func saveNow(_ g: EventGroup, _ keys: [String], _ c: EventChange?) async {
        guard let s = now[g.id] else { return }
        let again: () -> Void = { [weak self] in if let c { self?.change(g, keys, c) } else { self?.takeOut(g, keys[0]) } }
        set(g) { $0.fault = nil }
        var steps: [EventStep] = [], which: [String] = []
        for key in keys {
            guard let e = g.events.first(where: { $0.id == key }), let shown = s.looked[key]?.there else { continue }
            let held = s.held?.key == key ? s.held : nil, fresh = await read(e.last)
            if fresh == .gone || fresh.there.map({ !$0.seen.same(shown.seen) }) == true {
                set(g) { $0.looked[key] = fresh; $0.held = nil; $0.fault = Fault(key: key, said: "It was changed in your calendar just now, so nothing is saved.") }
                return
            }
            var next: Occurrence?, remind: Int?
            if let c {
                do { let n = try EventResults.after(held?.now ?? shown.event, c, open: EventResults.open(e)); next = n.now; remind = n.remind } catch {
                    set(g) { $0.fault = Fault(key: key, said: error.told("That does not work.")) }
                    return
                }
            }
            guard let there = fresh.there else {
                fault(g, key, shown.seen, next.map { EventSeen($0, remind: remind) }, fresh == .blind ? "iOS does not let Caboose change your calendar." : Self.noReach, again)
                return
            }
            guard let f = there.facts else { return }
            let ring = remind ?? held?.remind
            if let next, f.guests > 0 {
                set(g) { $0.held = next == there.event && ring == nil ? nil : Held(key: key, was: there, now: next, remind: ring) }
                return
            }
            if let next, next == there.event, ring == nil || ring == there.remind { continue }
            steps.append(EventStep(was: there.event, now: next, facts: f, all: false, remind: ring, had: there.remind)); which.append(key)
        }
        if !steps.isEmpty { await put(g, which, steps, again) }
    }
    private func fault(_ g: EventGroup, _ key: String, _ was: EventSeen, _ next: EventSeen?, _ why: String, _ again: @escaping () -> Void) {
        let said = (next.map { EventResults.wanted(was, $0, clock(), .current) + " is not saved." } ?? "It is still there.") + " " + why
        set(g) { $0.saving = (activeUndos[g.id] ?? 0) > 0; $0.held = nil; $0.fault = Fault(key: key, said: said, again: again) }
    }

    private func put(_ g: EventGroup, _ keys: [String], _ steps: [EventStep], _ again: @escaping () -> Void) async {
        set(g) { $0.saving = true }
        let first = steps[0]
        do {
            let made = try await CalendarChange.write(steps, reach()).back
            let words = first.now == nil ? Self.out : EventResults.saved(made[0].from ?? EventSeen(first.was), made[0].seen ?? EventSeen(first.was), clock(), .current)
            // An event keeps its place on the card also when one day of a series became an event of its own.
            await write(g, words, zip(keys, made).map { k, b in var b = b; b.instead = k == b.key ? nil : k; return b })
        } catch {
            let why = error.told("The calendar did not take it."), lost = why == CalendarDesk.noAnswer
            fault(g, keys[0], EventSeen(first.was, remind: first.had), first.now.map { EventSeen($0, remind: first.remind ?? first.had) }, lost ? Self.noReach : why, again)
        }
    }

    /// The event is not in the calendar any more, and the person wants it back.
    func again(_ g: EventGroup, _ e: KeptEvent) { Task { await putAgain(g, e) } }
    func putAgain(_ g: EventGroup, _ e: KeptEvent) async {
        await one(g) { [self] in
            guard let s = e.last.seen else { return }
            set(g) { $0.saving = true; $0.fault = nil }
            do {
                let (args, made) = try await CalendarChange.again(e.last, s, reach())
                var b = made
                b.seen = s; b.instead = e.id == b.key ? nil : e.id
                await write(g, Self.again, [b], args)
            } catch {
                let why = error.told("The calendar did not take it.")
                set(g) { $0.saving = (activeUndos[g.id] ?? 0) > 0; $0.fault = Fault(key: e.id, said: "It is not added. \(why)", again: { [weak self] in self?.again(g, e) }) }
            }
        }
    }

    private func write(_ g: EventGroup, _ words: String, _ made: [EventBack], _ args: Arguments? = nil) async {
        if let e = chat.entries.first(where: { $0.id.uuidString == g.home }) {
            var s = Step(id: UUID().uuidString, tool: args == nil ? CalendarChange.name : EventPlan.name, arguments: args?.json.encoded ?? "{}", state: .done, result: words)
            if args == nil { s.undo = CalendarChange.encoded(made) } else if made[0].href.isEmpty { s.events = made.map(\.id); s.here = made } else { s.events = made.map(\.id); s.adds = made }
            s.tap = EventTap(on: g.id, at: .now)
            e.taps += [s]
            chat.saveCards()
        }
        for b in made {
            let l = b.how == .out || b.how == .hidden ? EventLook.gone : await read(b)
            set(g) { $0.looked[b.instead ?? b.key] = l }
        }
        set(g) { $0.saving = (activeUndos[g.id] ?? 0) > 0; $0.fault = nil; $0.held = nil }
    }

    /// Takes back the last step of `g`. What was tapped goes without a trace, and what the answer did leaves its words under it. False when some of it stays.
    @discardableResult func back(_ g: EventGroup) async -> Bool {
        var ok = true, part = ""
        activeUndos[g.id, default: 0] += 1
        set(g) { $0.saving = true; $0.undoing = true; $0.fault = nil; $0.held = nil }
        await one(g) { [self] in
            defer {
                let left = (activeUndos[g.id] ?? 1) - 1
                activeUndos[g.id] = left > 0 ? left : nil
                if left <= 0 { set(g) { $0.saving = false; $0.undoing = false } }
            }
            // The rows before one that stays are about the same events, and stay whole for the next try.
            for r in g.step where ok { let t = await chat.takeBackSaying(row: r.id); ok = t.ok; part = t.said }
            parts[g.id] = part.isEmpty ? nil : part
            // The card stays with what is left of it. The sentence hangs on the first event that is still on it: one that went with the Undo is not shown any more.
            let left = EventResults.of(EventResults.items(chat.entries)).first(where: { $0.id == g.id })
            if !ok, let e = left?.events.first ?? g.events.first { set(g) { $0.fault = Fault(key: e.id, said: part.isEmpty ? Self.stays : part) } }
            if let left { await look(left) }
        }
        return ok
    }
    static let stays = "Not all of it was taken back, because it was changed since. Look in the Calendar app."
}

/// Where a step of a chat is that wrote to the calendar: under its answer, or among the taps on the card there.
struct EventPlace { let entry: Entry, at: Int, tap: Bool, step: Step
    var id: String { tap ? step.id : "\(entry.id)#\(at)" }
}

extension EventResults {
    /// The steps of the chat in the order in which they were done: a tap can come after an answer that stands further down.
    static func places(_ entries: [Entry]) -> [EventPlace] {
        var taps = entries.flatMap { e in e.taps.enumerated().map { EventPlace(entry: e, at: $0, tap: true, step: $1) } }.sorted { ($0.step.tap?.at ?? .distantPast) < ($1.step.tap?.at ?? .distantPast) }[...]
        var out: [EventPlace] = []
        for e in entries where e.stepData != nil {
            while let t = taps.first, let at = t.step.tap?.at, at < e.created { out.append(t); taps.removeFirst() }
            out += e.steps.enumerated().map { EventPlace(entry: e, at: $0, tap: false, step: $1) }
        }
        return out + taps
    }
    static func row(_ s: Step, _ id: String, _ at: Date) -> EventRow? {
        guard [EventPlan.name, CalendarChange.name].contains(s.tool), s.state == .done else { return nil }
        let made = CalendarChange.decoded(s.undo) + (s.adds?.isEmpty == false ? s.adds! : EventChain.added(s))
        return made.isEmpty ? nil : EventRow(id: id, made: made, words: s.result, at: s.tap?.at ?? at, on: s.tap?.on)
    }
    static func items(_ entries: [Entry]) -> [Item] {
        var out: [Item] = [], places = places(entries)[...]
        for e in entries {
            if e.role == .user { out.append(.asked); continue }
            guard e.role == .assistant else { continue }
            while let p = places.first, p.tap || p.entry === e { places.removeFirst(); if let r = row(p.step, p.id, p.entry.created) { out.append(.act(r)) } }
            if e.kind == .text { out.append(.answered(e.id.uuidString)) } else if e.kind == .fault { out.append(.stopped) }
        }
        return out + places.compactMap { p in row(p.step, p.id, p.entry.created).map(Item.act) }
    }
    static func rows(_ entries: [Entry]) -> [EventRow] { places(entries).compactMap { p in row(p.step, p.id, p.entry.created) } }
    /// Cheap, for every answer that is drawn.
    static func may(_ e: Entry) -> Bool { e.tapData != nil || e.stepData?.range(of: mark) != nil }
    private static let mark = Data("\"calendar_".utf8)
}
