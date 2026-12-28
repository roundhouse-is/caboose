import EventKit
import Foundation

/// What Undo needs to put an event back as it was. It is kept with the step, so it works after a restart too.
nonisolated struct EventBack: Codable, Equatable, Sendable {
    enum How: String, Codable { case changed, /** Taken out whole. */ out, /** One day of a series that was taken out. */ hidden, /** Put in as a new one, which Undo takes out. */ added }
    var how = How.changed
    /// The event as it is after the change. When it is another one by now, somebody changed it since, and it is left alone.
    var id = "", title = "", begin = Date.distantPast
    /// What it was, for an event of this iPhone, and which of it Caboose changed.
    var was: EventCopy?, fields: [String] = [], all = false
    /// What it was after the change, for an event of this iPhone. Nil on a card of an older version.
    var now: EventCopy?
    /// For an event of an account: where it is, and its text as the server had it.
    var account = 0, calendar = "", href = "", etag = "", uid = "", ics = ""
    /// Its ETag before the change, which says whether it was still as the step before left it. Nil on a card of an older version.
    var before: String?
    /// For all of a series of this iPhone: how many days belonged to it after a change, and whether some stood for themselves when it was taken out.
    var days: Int?, apart: Bool?
    /// One day of a series of this iPhone.
    var day: Bool { href.isEmpty && !all && was?.rules.isEmpty == false }
}

/// An event of this iPhone in a form that can be kept.
nonisolated struct EventCopy: Codable, Equatable, Sendable {
    struct Rule: Codable, Equatable, Sendable {
        var frequency = 0, interval = 1, until: Date?, count = 0, days: [[Int]] = [], monthDays: [Int] = [], months: [Int] = [], weeks: [Int] = [], yearDays: [Int] = [], positions: [Int] = []
    }
    var calendar = "", title = "", place = "", notes = "", begin = Date.distantPast, end = Date.distantPast, allDay = false, zone: String?, url: URL?, availability = 0
    /// Seconds before the start, and alarms at a time of their own.
    var alarms: [Double] = [], alarmsAt: [Date] = [], rules: [Rule] = []

    init(_ e: EKEvent) {
        calendar = e.calendar?.calendarIdentifier ?? ""; title = e.title ?? ""; place = e.location ?? ""; notes = e.notes ?? ""; begin = e.startDate; end = e.endDate; allDay = e.isAllDay
        zone = e.timeZone?.identifier; url = e.url; availability = e.availability.rawValue
        alarms = e.alarms?.filter { $0.absoluteDate == nil && $0.structuredLocation == nil }.map(\.relativeOffset) ?? []; alarmsAt = e.alarms?.compactMap(\.absoluteDate) ?? []
        rules = e.recurrenceRules?.map { r in
            func n(_ l: [NSNumber]?) -> [Int] { l?.map(\.intValue) ?? [] }
            return Rule(frequency: r.frequency.rawValue, interval: r.interval, until: r.recurrenceEnd?.endDate, count: r.recurrenceEnd?.occurrenceCount ?? 0, days: r.daysOfTheWeek?.map { [$0.dayOfTheWeek.rawValue, $0.weekNumber] } ?? [],
                        monthDays: n(r.daysOfTheMonth), months: n(r.monthsOfTheYear), weeks: n(r.weeksOfTheYear), yearDays: n(r.daysOfTheYear), positions: n(r.setPositions))
        } ?? []
    }
    /// Whether a person sees the same in both. The end of a whole day has another clock time once the calendar has it.
    func same(_ o: EventCopy) -> Bool {
        func plain(_ s: String) -> String { s.trimmingCharacters(in: .whitespacesAndNewlines) }
        func at(_ a: Date, _ b: Date) -> Bool { allDay ? Calendar.current.isDate(a, inSameDayAs: b) : abs(a.timeIntervalSince(b)) < 60 }
        return title == o.title && plain(place) == plain(o.place) && plain(notes) == plain(o.notes) && allDay == o.allDay && at(begin, o.begin) && at(end, o.end)
    }
    /// Writes it into a new event. `whole`: with its repeat.
    func fill(_ e: EKEvent, whole: Bool) {
        e.title = title; e.location = place.isEmpty ? nil : place; e.notes = notes.isEmpty ? nil : notes; e.isAllDay = allDay; e.timeZone = zone.flatMap(TimeZone.init(identifier:)); e.startDate = begin; e.endDate = end; e.url = url
        if let a = EKEventAvailability(rawValue: availability), a != .notSupported { e.availability = a }
        e.alarms = alarms.map { EKAlarm(relativeOffset: $0) } + alarmsAt.map { EKAlarm(absoluteDate: $0) }
        guard whole else { return }
        for r in rules {
            guard let f = EKRecurrenceFrequency(rawValue: r.frequency) else { continue }
            func n(_ l: [Int]) -> [NSNumber]? { l.isEmpty ? nil : l.map { NSNumber(value: $0) } }
            let days = r.days.compactMap { d in d.count == 2 ? EKWeekday(rawValue: d[0]).map { EKRecurrenceDayOfWeek($0, weekNumber: d[1]) } : nil }
            let end = r.until.map { EKRecurrenceEnd(end: $0) } ?? (r.count > 0 ? EKRecurrenceEnd(occurrenceCount: r.count) : nil)
            e.addRecurrenceRule(EKRecurrenceRule(recurrenceWith: f, interval: max(1, r.interval), daysOfTheWeek: days.isEmpty ? nil : days, daysOfTheMonth: n(r.monthDays), monthsOfTheYear: n(r.months), weeksOfTheYear: n(r.weeks), daysOfTheYear: n(r.yearDays), setPositions: n(r.positions), end: end))
        }
    }
}

/// Changes, moves and takes out events that are in a calendar of the iPhone or of an account, after one yes for all of them. Only what changes is
/// written, and what was there is kept for Undo. The words are those of the Android app.
enum CalendarChange {
    nonisolated static let name = "calendar_change"
    nonisolated private static let unknown = ToolFault("There is no such event now: it was changed, or the id is not one that calendar_read shows. Read the calendar and use the id it gives. Do not ask the user for an id.")
    nonisolated private static let failed = ToolFault("The calendar did not take it. Nothing was changed.")
    nonisolated static let unsure = ToolFault("I could not confirm it. The calendar of this iPhone did not answer in time, so it may be changed or not. Do not say that it was changed or that it failed. Read the calendar again.")
    nonisolated private static func quoted(_ o: Occurrence) -> String { let t = CalendarRead.flat(o.title, 80); return "\"\(t.isEmpty ? "an event" : t)\"" }

    /// The calendars that a call reaches.
    struct Reach {
        var desk: CalendarDesk?, off: Set<String> = [], alone = false
        /// What the calendars of the iPhone have. Nil when Caboose may not read them. A test puts its own here.
        var phone: EventPlan.Look?
        init(desk: CalendarDesk?, off: Set<String> = [], alone: Bool = false, phone: EventPlan.Look? = nil) { self.desk = desk; self.off = off; self.alone = alone; self.phone = phone ?? CalendarRead.there(off: off, readOnly: true) }
        init(_ c: ToolContext) { self.init(desk: c.calendars, off: c.calendarsOff, alone: c.scheduled) }
        func all(_ from: Date, _ to: Date) async -> [Occurrence] {
            let here = await phone?(from, to) ?? [], far = await desk?.occurrences(from: from, to: to, off: off, alone: alone).events ?? []
            return here + far
        }
    }

    // MARK: What the call comes to

    static func settle(_ given: Arguments, _ c: ToolContext) async throws -> Settled {
        let a = await MapPlaces.named(given)
        _ = try EventEdits.of(a)
        if !c.calendarAccess.allowed, c.calendars?.hasWritable(off: c.calendarsOff) != true, await !CalendarRead.ask(c.calendarAccess) {
            throw ToolFault("iOS does not let Caboose see the calendar, so nothing was changed. Allow full access in the Settings app under Caboose, Calendars.", settings: true)
        }
        let reach = Reach(c), steps = try await steps(a, reach)
        guard !steps.isEmpty else { throw NothingToDo(message: "Nothing to change: the calendar has it like that already.") }
        let p = EventPlan(steps: steps, there: reach.all)
        await p.look()
        return Settled(arguments: a, question: p.summary, plan: p)
    }

    /// The events of the call with what becomes of them. One that is so already is left out.
    static func steps(_ a: Arguments, _ reach: Reach, _ calendar: Calendar = .current) async throws -> [EventStep] {
        /// The same event can be in two calendars. One that can be changed goes first.
        func find(_ id: String) async -> Occurrence? {
            guard let at = EventId.begin(id) else { return nil }
            let found = await reach.all(at - 86_400, at + 86_400).filter { EventId.of($0) == id }
            return found.first { $0.event.facts != nil } ?? found.first
        }
        var closed: [Occurrence] = [], out: [EventStep] = []
        for e in try EventEdits.of(a) {
            // An older answer of the chat can name it as it was before Caboose changed it.
            let id = EventId.plain(e.id), later = EventId.now(id)
            var hit = await find(id)
            if hit == nil, later != id { hit = await find(later) }
            guard let o = hit else { throw unknown }
            guard var f = o.event.facts else { closed.append(o); continue }
            let all = e.series && f.repeats
            if all, !o.event.id.isEmpty { f.changed = await alone(o) }
            if e.remove { out.append(EventStep(was: o, now: nil, facts: f, all: all)); continue }
            let now = try EventEdits.after(o, e, calendar)
            if all, !EventEdits.movable(o, now, f, calendar) { throw EventEdits.fixed }
            if now != o { out.append(EventStep(was: o, now: now, facts: f, all: all)) }
        }
        guard Set(out.map { EventId.of($0.was) }).count == out.count else { throw ToolFault("An event is in the call twice. Give all that changes of one event together.") }
        guard closed.isEmpty else {
            throw ToolFault("\(closed.map(quoted).joined(separator: ", ")) \(closed.count == 1 ? "is" : "are") in a calendar that can only be read (\(WordSearch.unique(closed.map { CalendarRead.flat($0.calendar, 40) }).joined(separator: ", "))), so nothing was changed. Tell the user so.")
        }
        return out
    }

    // MARK: Words

    nonisolated static func ask(_ steps: [EventStep]) -> String {
        let goes = steps.filter { $0.now == nil }, stays = steps.filter { $0.now != nil }, names = Set(steps.map { CalendarRead.flat($0.was.calendar, 60) })
        let into = names.count == 1 && names.first?.isEmpty == false ? names.first! : "your calendar"
        func what(_ l: [EventStep]) -> String { l.count == 1 ? quoted(l[0].was) : "\(l.count) events" }
        return goes.isEmpty ? "Change \(what(stays)) in \(into)?" : stays.isEmpty ? "Take \(what(goes)) out of \(into)?" : "Change \(what(stays)) in \(into) and take \(what(goes)) out?"
    }
    /// What was done, for the first line of the result and for the receipt: "Changed 2 events and took 1 out".
    nonisolated static func done(_ steps: [EventStep]) -> String {
        let out = steps.count { $0.now == nil }
        return done(steps.count - out, out: out)
    }
    nonisolated static func done(_ changed: Int, out: Int) -> String {
        func n(_ x: Int) -> String { x == 1 ? "1 event" : "\(x) events" }
        return out == 0 ? "Changed \(n(changed))" : changed == 0 ? "Took \(n(out)) out of the calendar" : "Changed \(n(changed)) and took \(out) out"
    }
    /// The receipt of a call that changed something, from its result.
    nonisolated static func receipt(_ result: String) -> String {
        let changed = result.split(separator: "\n").first { $0.hasPrefix("Changed ") || $0.hasPrefix("Took ") }.map { String($0.hasSuffix(".") ? $0.dropLast() : $0) } ?? "Calendar changed"
        guard result.hasPrefix("Added ") else { return changed }
        let n = result.dropFirst(6).prefix { $0.isNumber }
        return "Added \(n.isEmpty || n == "1" ? "1 event" : "\(n) events") and " + changed.prefix(1).lowercased() + changed.dropFirst()
    }
    /// Before and after, in plain words. What stays is said only where it tells which event is meant.
    nonisolated static func words(_ s: EventStep, _ time: (Occurrence) -> String) -> [String] {
        let was = s.was
        guard let now = s.now else { return [time(was), was.place.isEmpty ? "" : "At \(CalendarRead.flat(was.place, 300))", "Goes out of the calendar."].filter { !$0.isEmpty } }
        let same = was.begin == now.begin && was.end == now.end && was.allDay == now.allDay, note = now.notes.hasPrefix(was.notes) ? String(now.notes.dropFirst(was.notes.count)) : now.notes
        return [same ? time(was) : "Before: \(time(was))", same ? "" : "Now: \(time(now))", now.title == was.title ? "" : "New name: \(now.title)",
                now.place == was.place || was.place.isBlank ? "" : "Place before: \(CalendarRead.flat(was.place, 300))", now.place == was.place ? "" : "New place: \(now.place)",
                now.notes == was.notes ? "" : "New note: \(CalendarRead.flat(note, 300))"].filter { !$0.isEmpty }
    }
    /// What the person should look at. iOS cannot put a day back into its series.
    nonisolated static func checks(_ s: EventStep) -> [String] {
        EventEdits.checks(s.now, s.facts, all: s.all, kept: s.was.event.id.isEmpty) + (s.now == nil && !s.all && s.facts.repeats && !s.was.event.id.isEmpty ? ["Undo brings it back as an event of its own."] : [])
    }

    // MARK: The tools

    static func run(_ a: Arguments, _ c: ToolContext) async throws -> String {
        let reach = Reach(c), steps = try await steps(a, reach)
        guard !steps.isEmpty else { return "Nothing to change: the calendar has it like that already." }
        let done = try await write(steps, reach)
        c.setUndo(encoded(done.back))
        return told(steps, done.ids)
    }
    private static func told(_ steps: [EventStep], _ ids: [String]) -> String {
        let p = EventPlan(steps: steps)
        return "\(done(steps)).\n" + zip(steps, ids).map { s, id in "- \(CalendarRead.flat((s.now ?? s.was).title, 200)), \(p.time(s.now ?? s.was))" + (s.now.map { $0.place != s.was.place ? ", at \($0.place)" : "" } ?? "") + (id.isEmpty ? "" : " {id: \(id)}") }.joined(separator: "\n")
            + "\nThe user sees an Undo button for this."
    }

    /// `calendar_add`: new events, and what the call says of those that are there already.
    static func add(_ a: Arguments, _ c: ToolContext) async throws -> String {
        let plan = try EventPlan(a, there: c.calendars?.there(off: c.calendarsOff) ?? CalendarRead.there(off: c.calendarsOff))
        guard plan.open == 0 else { throw ToolFault("The day of an event is not clear. Nothing was added. Ask the user.") }
        await plan.look()
        let steps = plan.events.compactMap(\.change), left = plan.events.filter { $0.again && $0.change == nil }, new = plan.events.filter { !$0.again }
        guard !new.isEmpty || !steps.isEmpty else { return plan.nothing }
        // What is there already changes first. When the new ones cannot be written, it is put back.
        let reach = Reach(c), changed = try await write(steps, reach)
        var said: [String] = []
        if !new.isEmpty {
            let call = new.count == plan.events.count ? a : plan.call(new, a)
            do {
                if let desk = c.calendars { said.append(try await desk.addEvents(call, off: c.calendarsOff, alone: c.scheduled, far: c.adds, c.events)) } else { said.append(try await Phone.addEvents(call, c.events)) }
            } catch { _ = await undo(changed.back, reach); throw error }
        }
        if !steps.isEmpty { c.setUndo(encoded(changed.back)); said.append(told(steps, changed.ids)) } else { said.append("The user sees an Undo button for this.") }
        if !left.isEmpty { said.append("Not added again, because it was there: \(left.map(\.title).joined(separator: ", ")).") }
        let bare = new.filter { $0.place.isEmpty && !$0.span.allDay }
        if !bare.isEmpty { said.append("Without a place: \(bare.map(\.title).joined(separator: ", ")). If the source has one, add it with \(name). If not, say so in one short line and offer to add it.") }
        return said.joined(separator: "\n")
    }

    // MARK: Writing

    /// All or none: what was changed is put back on a fault. The ids are the new short names, empty for what went.
    static func write(_ steps: [EventStep], _ reach: Reach) async throws -> (back: [EventBack], ids: [String]) {
        guard !steps.isEmpty else { return ([], []) }
        let here = steps.filter { !$0.was.event.id.isEmpty }, far = steps.filter { $0.was.event.id.isEmpty }
        var back: [Int: EventBack] = [:]
        if !here.isEmpty {
            let got = try await Patience.off(CalendarRead.queue, within: .seconds(20), stalled: unsure) { try apply(here) }
            for (s, b) in zip(here, got) { back[steps.firstIndex(of: s)!] = b }
        }
        do {
            for s in far { guard let desk = reach.desk else { throw unknown }; back[steps.firstIndex(of: s)!] = try await desk.change(s, alone: reach.alone) }
        } catch { _ = await undo(back.sorted { $0.key < $1.key }.map(\.value), reach); throw error }
        let ids = steps.enumerated().map { i, s -> String in
            guard let now = s.now, let b = back[i] else { return "" }
            // All days of a series have one name in iOS, and the first of them is what was written.
            let id = EventId.of(b.id.isEmpty ? s.was.uid : "phone:\(b.id)", now.title, now.begin)
            EventId.changed(EventId.of(s.was), id)
            return id
        }
        return (steps.indices.compactMap { back[$0] }, ids)
    }

    nonisolated static func encoded(_ l: [EventBack]) -> String? { (try? JSONEncoder().encode(l)).map { String(decoding: $0, as: UTF8.self) } }
    nonisolated static func decoded(_ s: String?) -> [EventBack] { s.flatMap { try? JSONDecoder().decode([EventBack].self, from: Data($0.utf8)) } ?? [] }

    /// Puts back what was, the last change first, and says how many. One that somebody changed since is left alone.
    static func undo(_ l: [EventBack], _ reach: Reach) async -> Int { await back(l, reach).done.count }
    /// The same with the places in `l` of those that worked, the new names of events that were put back, and the ETags of our last writes. Once an
    /// event could not be put back, what was done to it before stays as well.
    static func back(_ l: [EventBack], _ reach: Reach) async -> (done: Set<Int>, ids: [String: String], tags: [String: String]) {
        var done = Set<Int>(), ids: [String: String] = [:], tags: [String: String] = [:], stuck = Set<String>()
        for (i, b) in l.enumerated().reversed() {
            if b.href.isEmpty {
                var now = b
                now.id = ids[b.id] ?? b.id
                let put = now
                if let id = (try? await Patience.off(CalendarRead.queue, within: .seconds(20), stalled: unsure) { putBack(put) }) ?? nil { done.insert(i); if id != b.id { ids[b.id] = id } }
            // Two changes of one series are two versions of one text.
            } else if !stuck.contains(b.href), let tag = await reach.desk?.putBack(b, tag: tags[b.href] ?? b.etag) { tags[b.href] = tag; done.insert(i) } else { stuck.insert(b.href) }
        }
        return (done, ids, tags)
    }
    /// Whether the event of this iPhone still stands as `b` left it.
    static func stands(_ b: EventBack) async -> Bool { (try? await CalendarRead.bounded { store.reset(); return find(b.id, b.title, b.begin).map { e in b.now?.same(EventCopy(e)) ?? true } ?? false }) ?? false }
    /// Takes an event out that Caboose added and changed, as `b` left it. Other people and repeats are never from Caboose.
    static func remove(_ b: EventBack) async -> Bool {
        (try? await CalendarRead.bounded {
            store.reset()
            guard let e = find(b.id, b.title, b.begin), !e.hasRecurrenceRules, !e.isDetached, e.attendees?.contains(where: { !$0.isCurrentUser }) != true else { return false }
            do { try store.remove(e, span: .thisEvent, commit: true); return true } catch { store.reset(); return false }
        }) ?? false
    }

    // MARK: EventKit, on the calendar's queue

    nonisolated(unsafe) private static let store = EKEventStore()
    /// The series that a day belongs to. A day that was changed alone adds its date to the name.
    nonisolated static func series(_ id: String) -> String { id.range(of: "/RID=").map { String(id[..<$0.lowerBound]) } ?? id }
    nonisolated private static func find(_ id: String, _ title: String, _ begin: Date) -> EKEvent? {
        store.events(matching: store.predicateForEvents(withStart: begin - 86_400, end: begin + 2 * 86_400, calendars: nil))
            .first { series($0.eventIdentifier ?? "") == series(id) && ($0.title ?? "") == title && ($0.isAllDay ? Calendar.current.startOfDay(for: $0.startDate) : $0.startDate) == begin }
    }
    /// How many days from `begin` on belong to the series. One that was changed alone or taken out does not.
    nonisolated private static func days(_ id: String, _ begin: Date) -> Int {
        store.events(matching: store.predicateForEvents(withStart: begin, end: begin + 4 * 365 * 86_400, calendars: nil)).count { !$0.isDetached && series($0.eventIdentifier ?? "") == series(id) }
    }
    /// How many days of a series were changed alone. iOS does not tell which were taken out.
    private static func alone(_ o: Occurrence) async -> Int {
        (try? await CalendarRead.bounded {
            guard let first = store.event(withIdentifier: series(o.event.id)) else { return 0 }
            return store.events(matching: store.predicateForEvents(withStart: first.startDate, end: first.startDate + 4 * 365 * 86_400, calendars: [first.calendar])).count { $0.isDetached && series($0.eventIdentifier ?? "") == series(o.event.id) }
        }) ?? 0
    }

    nonisolated private static func apply(_ steps: [EventStep]) throws -> [EventBack] {
        store.reset()
        var did: [(EKEvent, EventBack)] = []
        do {
            for s in steps {
                guard let day = find(s.was.event.id, s.was.title, s.was.begin), let e = s.all ? store.event(withIdentifier: series(s.was.event.id)) : day else { throw unknown }
                let span: EKSpan = s.all ? .futureEvents : .thisEvent, repeats = e.hasRecurrenceRules || e.isDetached
                var b = EventBack(id: e.eventIdentifier ?? "", was: EventCopy(e), all: s.all)
                if let now = s.now {
                    b.fields = change(e, s.was, now, all: s.all); b.title = now.title; b.begin = now.allDay ? now.begin : e.startDate
                    try store.save(e, span: span, commit: false)
                } else {
                    b.how = repeats && !s.all ? .hidden : .out; b.title = s.was.title; b.begin = s.was.begin
                    if repeats, s.all { b.apart = s.facts.changed > 0 }
                    try store.remove(e, span: span, commit: false)
                }
                did.append((e, b))
            }
            try store.commit()
        } catch { store.reset(); throw error is ToolFault ? error : failed }
        // A day that got an event of its own has another name now.
        return did.map { e, b in var b = b; if b.how == .changed { b.id = e.eventIdentifier ?? b.id; b.now = EventCopy(e); if b.all, e.hasRecurrenceRules { b.days = days(b.id, b.begin) } }; return b }
    }
    /// Whether somebody wrote since over what Caboose changed. Undo would put its old place or note over theirs.
    nonisolated static func written(over b: EventBack, _ e: EKEvent) -> Bool {
        guard let now = b.now else { return false }
        func same(_ x: String?, _ y: String) -> Bool { (x ?? "").trimmingCharacters(in: .whitespacesAndNewlines) == y.trimmingCharacters(in: .whitespacesAndNewlines) }
        // The end of a whole day has another clock time once the calendar has it.
        func same(_ x: Date, _ y: Date) -> Bool { e.isAllDay ? Calendar.current.isDate(x, inSameDayAs: y) : abs(x.timeIntervalSince(y)) < 60 }
        return b.fields.contains("place") && !same(e.location, now.place) || b.fields.contains("notes") && !same(e.notes, now.notes)
            || b.fields.contains("time") && (e.isAllDay != now.allDay || !b.all && !same(e.endDate, now.end))
    }
    /// Sets what is not the same in `now`, and says what that was.
    nonisolated static func change(_ e: EKEvent, _ was: Occurrence, _ now: Occurrence, all: Bool) -> [String] {
        var f: [String] = []
        if now.title != was.title { e.title = now.title; f.append("title") }
        if now.place != was.place { e.location = now.place; f.append("place") }
        if now.notes != was.notes { e.notes = EventEdits.below(e.notes ?? "", was, now); f.append("notes") }
        guard was.begin != now.begin || was.end != now.end || was.allDay != now.allDay else { return f }
        f.append("time")
        // The first day of a series stands for all of them, and moves by its clock.
        var c = Calendar.current
        c.timeZone = e.timeZone ?? .current
        let t = c.dateComponents([.hour, .minute, .second], from: now.begin), begin = all ? c.date(bySettingHour: t.hour!, minute: t.minute!, second: t.second!, of: e.startDate) ?? now.begin : now.begin
        if was.allDay, !now.allDay { e.timeZone = .current }
        e.isAllDay = now.allDay
        // The last day a series may have moves along, or that day would be lost.
        if all { until(e) { $0.map { $0 + begin.timeIntervalSince(e.startDate) } } }
        e.startDate = begin
        // EventKit leaves out a day that the end only touches at midnight, so the last day ends at noon.
        e.endDate = begin + now.end.timeIntervalSince(now.begin) - (now.allDay ? 43_200 : 0)
        return f
    }
    /// Sets the date that each rule of a series ends by.
    nonisolated private static func until(_ e: EKEvent, _ new: (Date?) -> Date?) {
        guard let rules = e.recurrenceRules else { return }
        for r in rules { if let d = new(r.recurrenceEnd?.endDate), d != r.recurrenceEnd?.endDate { r.recurrenceEnd = EKRecurrenceEnd(end: d) } }
        e.recurrenceRules = rules
    }
    /// The name that the event has then. Nil when it stays.
    nonisolated private static func putBack(_ b: EventBack) -> String? {
        guard let was = b.was else { return nil }
        store.reset()
        // The series of a day went, or came back under another name and has that day itself.
        if b.day, store.event(withIdentifier: series(b.id)) == nil { return nil }
        do {
            if b.how == .changed {
                guard let e = find(b.id, b.title, b.begin), !written(over: b, e) else { return nil }
                // A day that was changed alone since would stay as it is, twice or with the new place.
                if let n = b.days, days(b.id, b.begin) != n { return nil }
                if b.fields.contains("title") { e.title = was.title }
                if b.fields.contains("place") { e.location = was.place.isEmpty ? nil : was.place }
                if b.fields.contains("notes") { e.notes = was.notes.isEmpty ? nil : was.notes }
                if b.fields.contains("time") { e.isAllDay = was.allDay; e.timeZone = was.zone.flatMap(TimeZone.init(identifier:)); e.startDate = was.begin; e.endDate = was.end }
                if b.fields.contains("time"), b.all { var old = was.rules.map(\.until)[...]; until(e) { old.popFirst() ?? $0 } }
                try store.save(e, span: b.all ? .futureEvents : .thisEvent, commit: true)
                return e.eventIdentifier ?? b.id
            } else {
                guard let calendar = store.calendar(withIdentifier: was.calendar) else { return nil }
                let e = EKEvent(eventStore: store)
                e.calendar = calendar
                was.fill(e, whole: b.how == .out)
                try store.save(e, span: .futureEvents, commit: true)
                return e.eventIdentifier ?? b.id
            }
        } catch { store.reset(); return nil }
    }

    // MARK: The tool

    nonisolated static let description = "Change, move or remove events of the user's calendar, all in one call, by the id from calendar_read. Never ask the user for an id."
    nonisolated static let schema = schema(lean: false)
    /// For a small window.
    nonisolated static let lean = schema(lean: true)
    nonisolated private static func schema(lean: Bool) -> JSON {
        func p(_ type: String, _ words: String = "") -> JSON { lean || words.isEmpty ? .obj(("type", .string(type))) : .obj(("type", .string(type)), ("description", .string(words))) }
        var fields: [JSON.Field] = [.init("id", p("string", "As calendar_read shows it"))]
        if !lean { fields.append(.init("title", p("string"))) }
        fields += [.init("start", p("string", "Local, like 2026-12-19T21:40")), .init("end", p("string")), .init("location", p("string"))]
        if !lean { fields.append(.init("notes", p("string", "Goes below the notes that are there"))) }
        fields.append(.init("remove", p("boolean", "Take it out")))
        if !lean { fields.append(.init("series", p("string", "all: every day of an event that repeats, else only this one"))) }
        let item = JSON.obj(("type", .string("object")), ("properties", .object(fields)), ("required", .array([.string("id")])))
        return .obj(("type", .string("object")), ("properties", .obj(("changes", .obj(("type", .string("array")), ("items", item))))), ("required", .array([.string("changes")])))
    }
}
