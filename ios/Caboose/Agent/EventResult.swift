import Foundation

/// An event as it stood at one moment, for its card.
nonisolated struct EventSeen: Codable, Equatable, Sendable {
    var title = "", begin = Date.distantPast, end = Date.distantPast, allDay = false, place = "", notes = "", calendar = ""
    /// Minutes before the start, `EventPlan.none`, or nil when nobody asked.
    var remind: Int?
    /// All days of a series.
    var series = false

    init(title: String, begin: Date, end: Date, allDay: Bool = false, place: String = "", notes: String = "", calendar: String = "", remind: Int? = nil, series: Bool = false) {
        self.title = title; self.begin = begin; self.end = end; self.allDay = allDay; self.place = place; self.notes = notes; self.calendar = calendar; self.remind = remind; self.series = series
    }
    init(_ o: Occurrence, remind: Int? = nil, series: Bool = false) { self.init(title: o.title, begin: o.begin, end: o.end, allDay: o.allDay, place: o.place, notes: o.notes, calendar: o.calendar, remind: remind, series: series) }
    init(_ p: PlannedEvent, _ calendar: Calendar = .current) {
        let r = p.span.range(calendar)
        self.init(title: p.title, begin: r.lowerBound, end: r.upperBound, allDay: p.span.allDay, place: p.place, notes: p.notes)
    }
    var event: Occurrence { Occurrence(title: title, begin: begin, end: end, allDay: allDay, place: place, notes: notes, calendar: calendar) }
    /// The same to a person: a reminder that nobody asked for says nothing.
    func same(_ o: EventSeen) -> Bool { title == o.title && begin == o.begin && end == o.end && allDay == o.allDay && place == o.place && notes == o.notes && remind == o.remind }
}

/// What was done to the calendar in one step, by the assistant or with a tap on the card.
nonisolated struct EventRow: Equatable, Sendable {
    var id: String, made: [EventBack], words = "", at = Date.distantPast
    /// The first row of the card on which the person tapped. Nil for what the assistant did.
    var on: String?
}

/// One event of a card: all that was done to it, the first act first.
nonisolated struct KeptEvent: Equatable, Sendable, Identifiable {
    struct Act: Equatable, Sendable { let row: EventRow, made: EventBack }
    var acts: [Act]
    /// The name of the event on the card. It stays when the event is put back under another number.
    let id: String
    var first: EventBack { acts[0].made }
    var last: EventBack { acts[acts.count - 1].made }
    var gone: Bool { last.how == .out || last.how == .hidden }
    /// What the source says and the model did not take. A later act settles it.
    var says: String? { last.says.flatMap { $0.isEmpty ? nil : $0 } }
    /// `says` on a card whose event a later answer wrote again: `later` is the last that the chat has of it, and the card before it says nothing.
    func says(later: EventBack?) -> String? { (later ?? last) == last ? says : nil }
}

/// What the calendar acts of one answer came to, for its one card, see docs/architecture/calendar-events.md. `at` is the answer that shows it, nil
/// while there is none. `rows` are in the order in which they were done: those of the answer, and then each tap on the card.
nonisolated struct EventGroup: Equatable, Sendable, Identifiable {
    let rows: [EventRow], at: String?
    /// The rows of an answer before, whose events this one only changed again.
    let before: Int
    let events: [KeptEvent]
    init(_ rows: [EventRow], at: String?, before: Int = 0) {
        self.rows = rows; self.at = at; self.before = before
        // What the answer added and took out again itself was never there.
        events = EventResults.events(rows).filter { !($0.first.how == .added && $0.gone && $0.acts.last?.row.on == nil) }
    }
    var id: String { rows[0].id }
    /// The answer that has the card, also where the turn was stopped.
    var home: String { at ?? String(rows[0].id.prefix { $0 != "#" }) }
    var tapped: Bool { rows[rows.count - 1].on != nil }
    /// The rows that one Undo takes back, the newest first: the last tap, or else all that the last answer did.
    var step: [EventRow] { tapped ? [rows[rows.count - 1]] : rows.dropFirst(before).reversed() }
    /// Whether one Undo ends with the calendar as it was before the first answer.
    var whole: Bool { !tapped && before == 0 }
}

/// The cards of a chat, without its calendar. The same rules as on Android, see `event-result.json`.
nonisolated enum EventResults {
    /// What a chat has in its order.
    enum Item { case asked, answered(String), stopped, act(EventRow) }

    /// The events of `rows` with what was done to each. The days of a series share one name in iOS, so a day is known by where the act before left it.
    static func events(_ rows: [EventRow]) -> [KeptEvent] {
        var out: [KeptEvent] = []
        for r in rows {
            for m in r.made {
                let days = m.href.isEmpty && (m.day || m.all)
                let i = out.firstIndex { e in
                    if let i = m.instead, !i.isEmpty { return e.id == i }
                    if days { return CalendarChange.series(e.last.id) == CalendarChange.series(m.id) && e.last.all == m.all && (m.all || e.last.begin == m.from?.begin) }
                    return e.id == m.key || e.last.key == m.key
                }
                if let i { out[i].acts.append(.init(row: r, made: m)) } else {
                    out.append(KeptEvent(acts: [.init(row: r, made: m)], id: days ? "\(m.key) \(Int(m.begin.timeIntervalSince1970))" : m.key))
                }
            }
        }
        return out
    }

    /// The acts in `all` put together to one card for each answer.
    static func of(_ all: [Item]) -> [EventGroup] {
        struct Open { var rows: [EventRow], at: String?, joined = 0, turn: Int }
        var out: [Open] = [], open: [EventRow] = [], taps: [(row: EventRow, order: Int)] = [], asked = false, answers = 0, began = 0
        func close(_ at: String?) {
            defer { asked = false }
            guard !open.isEmpty else { return }
            // "Added" and then "Changed" by the next answer is one result. A tap between them belongs to it as well.
            if let prev = out.last, prev.at != nil, prev.turn == answers - (at == nil ? 0 : 1), case let made = open.flatMap(\.made), !made.isEmpty, made.allSatisfy({ $0.how == .changed }) {
                let own = taps.filter { t in prev.rows.contains { $0.id == t.row.on } }, mine = own.filter { $0.order < began }.map(\.row), there = prev.rows + own.map(\.row)
                if events(there + open).count == events(there).count {
                    out[out.count - 1] = Open(rows: prev.rows + mine + open, at: at, joined: prev.rows.count + mine.count, turn: answers)
                    taps.removeAll { t in mine.contains { $0.id == t.row.id } }
                    open = []
                    return
                }
            }
            out.append(Open(rows: open, at: at, turn: answers)); open = []
        }
        for (i, x) in all.enumerated() {
            switch x {
            case .act(let r): if r.on != nil { taps.append((r, i)) } else { if open.isEmpty { began = i }; open.append(r) }
            // Live keeps the receipt before the words that asked for it, so the first message after an answer closes nothing.
            case .asked: if asked { close(nil) }; asked = true
            case .answered(let id): answers += 1; close(id)
            case .stopped: close(nil)
            }
        }
        close(nil)
        for t in taps {
            if let i = out.firstIndex(where: { $0.rows.contains { $0.id == t.row.on } }) { out[i].rows.append(t.row) } else { out.append(Open(rows: [t.row], at: nil, turn: answers)) }
        }
        return out.map { EventGroup($0.rows, at: $0.at, before: $0.joined) }
    }

    /// What `e` was called before the person made it private on the card, nil when it is not.
    static func open(_ e: KeptEvent) -> EventSeen? { e.last.title != EventWords.appointment ? nil : e.acts.compactMap(\.made.seen).last { $0.title != EventWords.appointment } }

    /// The last that Caboose wrote of each event, by its key.
    static func last(_ rows: [EventRow]) -> [String: EventBack] { Dictionary(rows.flatMap(\.made).map { ($0.key, $0) }, uniquingKeysWith: { $1 }) }

    // MARK: A change by a tap

    /// `o` after `c`, and the reminder that is written, nil when that stays. `open`: how it was called before it was made private.
    @MainActor static func after(_ o: Occurrence, _ c: EventChange, open: EventSeen? = nil, calendar: Calendar = .current) throws -> (now: Occurrence, remind: Int?) {
        let plan = EventPlan(steps: [], calendar: calendar)
        var p = PlannedEvent(o, calendar), n = o
        let was = p.span
        try plan.timed(&p, c)
        if p.span != was { let r = p.span.range(calendar); n.begin = r.lowerBound; n.end = r.upperBound; n.allDay = p.span.allDay }
        if let yes = c.hidden { n.title = yes ? EventWords.appointment : open?.title ?? o.title; n.notes = yes ? "" : open?.notes ?? o.notes } else if let t = c.title {
            n.title = CalendarRead.flat(t, 200)
            guard !n.title.isEmpty else { throw ToolFault("An event needs a title.") }
        }
        if let place = c.place { n.place = CalendarRead.flat(place, 300) }
        let remind: Int? = if let t = c.remindAt { plan.reminder(at: t, p) } else if let r = c.reminder { r == EventPlan.none ? r : plan.minutes(try plan.reminder(r, p), p) } else { nil }
        return (n, remind)
    }

    /// "Thu 7 Jan", with the year when it is another one.
    static func name(_ d: Day, _ now: Date, _ zone: TimeZone) -> String {
        let month = d.short.drop { $0 != " " }.dropFirst().prefix(3)
        return "\(Day.name(of: d.weekday).prefix(3)) \(d.day) \(month)" + (d.year == Day(now, zone).year ? "" : " \(d.year)")
    }
    static func first(_ s: EventSeen, _ zone: TimeZone) -> Day { Day(s.begin, zone) }
    private static func last(_ s: EventSeen, _ zone: TimeZone) -> Day { Day(s.allDay ? max(s.begin, s.end - 43_200) : s.end, zone) }
    static func clock(_ d: Date, _ zone: TimeZone) -> String { EventWords.clock(Moment(d, zone).minute) }
    /// "16:15 to 17:00", "All day, to Fri 8 Jan".
    static func span(_ s: EventSeen, _ now: Date, _ zone: TimeZone) -> String {
        let end = last(s, zone), over = end == first(s, zone) ? "" : name(end, now, zone)
        if s.allDay { return "All day" + (over.isEmpty ? "" : ", to \(over)") }
        return "\(clock(s.begin, zone)) to \(over.isEmpty ? "" : over + ", ")\(clock(s.end, zone))"
    }

    /// What `was` had in the place of what is `new` in it, in few words: "16:15", "Thu 7 Jan 2027", "\"Lesson\"".
    static func was(_ was: EventSeen, _ new: EventSeen, _ now: Date, _ zone: TimeZone) -> String {
        let a = first(was, zone), b = first(new, zone), day = name(a, now, zone)
        if was.allDay != new.allDay { return was.allDay ? (a == b ? "all day" : "\(day), all day") : (a == b ? "" : "\(day), ") + span(was, now, zone) }
        if a != b { return was.allDay || clock(was.begin, zone) == clock(new.begin, zone) ? day : "\(day), \(clock(was.begin, zone))" }
        if was.begin != new.begin { return clock(was.begin, zone) }
        if was.end != new.end { return EventWords.low(span(was, now, zone)) }
        if was.title != new.title { return "\"\(CalendarRead.flat(was.title, 60))\"" }
        if was.place != new.place { return was.place.isEmpty ? "without a place" : "at \(CalendarRead.flat(was.place, 60))" }
        return ""
    }
    /// The foot of the card after a tap.
    static func saved(_ from: EventSeen, _ to: EventSeen, _ now: Date, _ zone: TimeZone) -> String {
        let w = was(from, to, now, zone)
        if !w.isEmpty { return "Saved. It was \(w)" }
        guard from.remind != to.remind else { return "Saved" }
        guard let r = from.remind, r != EventPlan.none else { return "Saved. It had no reminder" }
        return "Saved. The reminder was \(EventWords.low(EventWords.before(r, allDay: from.allDay)))"
    }
    /// What a tap wanted, for the line that says it is not saved.
    static func wanted(_ from: EventSeen, _ to: EventSeen, _ now: Date, _ zone: TimeZone) -> String {
        let w = was(to, from, now, zone)
        if w.isEmpty { return "The reminder" }
        if w == "without a place" { return "The new place" }
        let s = w.hasPrefix("at ") ? String(w.dropFirst(3)) : w
        return s.prefix(1).uppercased() + s.dropFirst()
    }

    /// What the last answer did, for the foot: "Added, auto mode". `auto`: nobody was asked.
    static func did(_ g: EventGroup, auto: Bool, _ now: Date, _ zone: TimeZone) -> String {
        if g.tapped { return g.rows[g.rows.count - 1].words.split(separator: "\n").first.map(String.init) ?? "" }
        let rows = Set(g.step.map(\.id)), acts = g.events.map { $0.acts.filter { rows.contains($0.row.id) }.map(\.made) }.filter { !$0.isEmpty }
        let added = acts.count { $0[0].how == .added }, out = acts.count { $0[0].how != .added && [.out, .hidden].contains($0[$0.count - 1].how) }, changed = acts.count - added - out
        let words = [(added, "added"), (changed, "changed"), (out, "taken out")].filter { $0.0 > 0 }.map { $0.0 == acts.count ? $0.1 : "\($0.0) \($0.1)" }.joined(separator: ", ")
        var one = ""
        if acts.count == 1, changed == 1, let from = acts[0][0].from, let to = acts[0][acts[0].count - 1].seen { one = was(from, to, now, zone) }
        return words.prefix(1).uppercased() + words.dropFirst() + (auto ? ", auto mode" : "") + (one.isEmpty ? "" : ". It was \(one)")
    }

    /// Undo stands on the card on the day of the act. Later the event goes with a tap of its own.
    static func fresh(_ r: EventRow, _ now: Date, _ zone: TimeZone) -> Bool { now.timeIntervalSince(r.at) < 12 * 3_600 || Day(r.at, zone) == Day(now, zone) }

    /// What is the same in `l`, said once over a long list: "10 Thursdays, 15:30 to 16:15, from 14 Jan to 18 Mar 2027". Nil when they are not alike.
    static func alike(_ l: [EventSeen], _ now: Date, _ zone: TimeZone) -> String? {
        guard l.count > 3, let a = l.first else { return nil }
        let days = l.map { first($0, zone) }.sorted(), from = days[0], to = days[days.count - 1], time = span(a, now, zone)
        guard l.allSatisfy({ $0.title == a.title && $0.allDay == a.allDay && first($0, zone).weekday == from.weekday && span($0, now, zone) == time }) else { return nil }
        func short(_ d: Day, _ year: Bool) -> String { "\(d.day) \(d.short.drop { $0 != " " }.dropFirst().prefix(3))" + (year ? " \(d.year)" : "") }
        return "\(l.count) \(Day.name(of: from.weekday))s, \(EventWords.low(time)), from \(short(from, from.year != to.year)) to \(short(to, true))"
    }

    // MARK: What the model hears

    /// For the end of the newest message: how the events of `rows`, all of the chat, stand that the person changed on a card, or whose change they
    /// took back there. `told` are the ends of the messages before, so nothing is said twice.
    static func tail(_ rows: [EventRow], told: [String], _ now: Date = .now, _ zone: TimeZone = .current) -> String {
        let before = told.flatMap { $0.split(separator: "\n").map(String.init).filter { $0.hasPrefix(Self.told) } }
        guard !rows.isEmpty else { return "" }
        let lines = EventGroup(rows, at: nil).events.compactMap { e -> String? in
            let turn = e.acts.last { $0.row.on == nil }?.made ?? e.first, name = quoted(turn.title), w = e.last, had = before.last { $0.contains(mark + name) }
            guard e.acts.last?.row.on != nil || had != nil, let s = w.seen else { return nil }
            var line = "\(mark)\(name) is out of the calendar."
            if !e.gone {
                let called = w.title != turn.title ? " is now called \(quoted(w.title))," : " is"
                let place = s.place.isEmpty ? "" : ", at \(CalendarRead.flat(s.place, 80))"
                let remind = s.remind.map { ", reminder: \(EventWords.low(EventWords.remind($0, allDay: s.allDay)))" } ?? ""
                let id = EventId.of(w.href.isEmpty ? "phone:\(w.id)" : w.uid, w.title, s.begin)
                line = "\(mark)\(name)\(called) \(Self.name(first(s, zone), now, zone)), \(EventWords.low(span(s, now, zone)))\(place)\(remind). {id: \(id)}"
            }
            return had?.contains(line) == true ? nil : line
        }
        return lines.isEmpty ? "" : "\n\n\(Self.told) \(lines.joined(separator: " "))]"
    }
    private static func quoted(_ t: String) -> String { "\"\(CalendarRead.flat(t, 80))\"" }
    private static let told = "[On the event card in this chat the user changed:", mark = "The event "
}

nonisolated extension EventBack {
    /// The same for one event of the calendar, whatever was done to it.
    var key: String { href.isEmpty ? "phone:\(id)" : "\(account) \(href)" }
}

nonisolated extension PlannedEvent {
    /// An event that is there, to be changed as one that is planned.
    init(_ o: Occurrence, _ c: Calendar) {
        let from = Moment(o.begin, c.timeZone), to = Moment(o.allDay ? max(o.begin, o.end - 43_200) : o.end, c.timeZone)
        let a = o.allDay ? from.day.iso : from.iso, b = o.allDay ? to.day.iso : to.iso
        self.init(id: 0, fullTitle: o.title, place: o.place, fullNotes: o.notes, from: a, to: b, span: When.Span(a, b, calendar: c)!)
    }
}
