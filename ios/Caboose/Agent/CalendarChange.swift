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
    /// How it stood after the act, and before it for a change, for the card when the calendar cannot be read. Nil on a card of an older version.
    var seen: EventSeen?, from: EventSeen?
    /// What the source says, when the model stayed with another time, see `ActCheck`, and the start and the end of it in minutes of the day.
    var says: String?, better: [Int]?
    /// The name on its card of an event that was put back in the place of another, see `KeptEvent.id`.
    var instead: String?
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

/// What the calendar says of an event that Caboose wrote.
nonisolated enum EventLook: Equatable, Sendable {
    /// Its `event.event.facts` are nil when its calendar can only be read. `clash`: the line about what is at the same time.
    struct There: Equatable, Sendable {
        var event: Occurrence, remind: Int?, clash: String? = nil
        var seen: EventSeen { EventSeen(event, remind: remind) }
        var facts: EventFacts? { event.event.facts }
    }
    case there(There), gone
    /// iOS does not let Caboose see the calendar.
    case blind
    /// It cannot be read now: no connection, no sign-in, or a calendar that is switched off.
    case away
    var there: There? { if case .there(let t) = self { t } else { nil } }
}

/// Changes, moves and takes out events that are in a calendar of the iPhone or of an account, after one yes for all of them. Only what changes is
/// written, and what was there is kept for Undo. The words are those of the Android app.
enum CalendarChange {
    nonisolated static let name = "calendar_change"
    nonisolated private static let unknown = ToolFault("There is no such event now: it was changed, or the id is not one that calendar_read shows. Read the calendar and use the id it gives. Do not ask the user for an id.")
    nonisolated private static let mixedRemove = ToolFault("Nothing was changed. Do not combine remove: true with a different title, start, end, location or notes. To move or edit an event, omit remove. To delete it and add another event, pass id with remove: true alone and call calendar_add for the new event.")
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
            if e.remove {
                let hasEdits = !e.title.isEmpty || !e.start.isEmpty || !e.end.isEmpty || !e.place.isEmpty || !e.notes.isEmpty
                if hasEdits, (try? EventEdits.after(o, e, calendar)) != o { throw mixedRemove }
                out.append(EventStep(was: o, now: nil, facts: f, all: all)); continue
            }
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
            + "\n\(seen)"
    }
    /// The end of what the tools say, so that the answer does not say all of the card once more. It is for the model only: a step does not show it.
    static let seen = StepText.modelMark + "The user sees the event on a card with its day, time and place and an Undo button. Do not say these again: one short sentence, and what the card cannot know."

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
            let into = await Phone.calendarName()
            func far(_ l: [EventBack]) { c.adds(noted(l, new, plan, "", c.misfit)) }
            func here(_ ids: [String]) {
                c.events(ids)
                if ids.count == new.count, ids.first?.hasPrefix("caldav:") != true { c.here(noted(zip(ids, new).map { EventBack(how: .added, id: $0, title: $1.title, begin: $1.span.range(.current).lowerBound) }, new, plan, into, c.misfit)) }
            }
            do {
                if let desk = c.calendars { said.append(try await desk.addEvents(call, off: c.calendarsOff, alone: c.scheduled, far: far, here)) } else { said.append(try await Phone.addEvents(call, here)) }
            } catch { _ = await undo(changed.back, reach); throw error }
        }
        if !steps.isEmpty { c.setUndo(encoded(changed.back)); said.append(told(steps, changed.ids)) } else { said.append(seen) }
        if !left.isEmpty { said.append("Not added again, because it was there: \(left.map(\.title).joined(separator: ", ")).") }
        let bare = new.filter { $0.place.isEmpty && !$0.span.allDay }
        if !bare.isEmpty { said.append(StepText.modelMark + "Without a place: \(bare.map(\.title).joined(separator: ", ")). If the source has one, add it with \(name). Else do not speak of it.") }
        return said.joined(separator: "\n")
    }

    /// What was added, with how it stands on its card. The one that does not fit its source has that there too.
    private static func noted(_ l: [EventBack], _ new: [PlannedEvent], _ plan: EventPlan, _ into: String, _ m: ActCheck.Wrong?) -> [EventBack] {
        guard l.count == new.count else { return l }
        return zip(l, new).map { b, e in
            var b = b
            let r = e.span.range(.current)
            b.seen = b.seen ?? EventSeen(title: e.title, begin: r.lowerBound, end: r.upperBound, allDay: e.span.allDay, place: e.place, notes: e.notes, calendar: into, remind: plan.alarm(e) ?? e.reminder)
            if let m, m.at == plan.events.firstIndex(where: { $0.id == e.id }) { b.says = ActCheck.card(m); b.better = [m.start, m.end].compactMap(\.self) }
            return b
        }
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
        return (steps.indices.compactMap { i in back[i].map { var b = $0; let s = steps[i]; b.seen = EventSeen(s.now ?? s.was, remind: s.remind ?? s.had, series: s.all); b.from = EventSeen(s.was, remind: s.had, series: s.all); return b } }, ids)
    }

    nonisolated static func encoded(_ l: [EventBack]) -> String? { (try? JSONEncoder().encode(l)).map { String(decoding: $0, as: UTF8.self) } }
    nonisolated static func decoded(_ s: String?) -> [EventBack] { s.flatMap { try? JSONDecoder().decode([EventBack].self, from: Data($0.utf8)) } ?? [] }

    /// Puts back what was, the last change first, and says how many. One that somebody changed since is left alone.
    static func undo(_ l: [EventBack], _ reach: Reach) async -> Int { await back(l, reach).done.count }
    /// The same with the places in `l` of those that worked, the new names of events that were put back, and the ETags of our last writes. Once an
    /// event could not be put back, what was done to it before stays as well. `asked` is false when a calendar of an account could not be reached: nobody
    /// changed the event since, it stays for a next try.
    static func back(_ l: [EventBack], _ reach: Reach) async -> (done: Set<Int>, ids: [String: String], tags: [String: String], asked: Bool) {
        var done = Set<Int>(), ids: [String: String] = [:], tags: [String: String] = [:], stuck = Set<String>(), asked = true
        for (i, b) in l.enumerated().reversed() {
            if b.href.isEmpty {
                var now = b
                now.id = ids[b.id] ?? b.id
                let put = now
                if let id = (try? await Patience.off(CalendarRead.queue, within: .seconds(20), stalled: unsure) { putBack(put) }) ?? nil { done.insert(i); if id != b.id { ids[b.id] = id } }
            // Two changes of one series are two versions of one text.
            } else if !stuck.contains(b.href) {
                let put: (tag: String?, reached: Bool) = await reach.desk?.putBack(b, tag: tags[b.href] ?? b.etag) ?? (nil, false)
                if let tag = put.tag { tags[b.href] = tag; done.insert(i) } else { stuck.insert(b.href); if !put.reached { asked = false } }
            }
        }
        return (done, ids, tags, asked)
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

    /// Writes an event that is not in the calendar any more once more: into the calendar of the account where it was, or the one for new events. The
    /// call is kept with it, by which Undo knows it again.
    static func again(_ b: EventBack, _ s: EventSeen, _ reach: Reach) async throws -> (Arguments, EventBack) {
        let zone = TimeZone.current, from = Moment(s.begin, zone), to = Moment(s.allDay ? max(s.begin, s.end - 43_200) : s.end, zone)
        var f: [JSON.Field] = [.init("title", .string(s.title)), .init("start", .string(s.allDay ? from.day.iso : from.iso)), .init("end", .string(s.allDay ? to.day.iso : to.iso)), .init("location", .string(s.place)), .init("notes", .string(s.notes))]
        if let m = s.remind { f.append(.init("reminder", .string(m == EventPlan.none ? "none" : "\(m)"))) }
        guard let a = Arguments(json: .obj(("events", .array([.object(f)])))) else { throw failed }
        if !b.href.isEmpty {
            guard let desk = reach.desk, let e = desk.entries.first(where: { $0.accountId == b.account && $0.calendar.id == b.calendar }) else { throw ToolFault("This calendar's mail account needs you to sign in again.") }
            return (a, try await desk.addRemote(EventPlan(a), in: e.calendar, account: b.account, calendarName: e.calendar.name)[0])
        }
        var ids: [String] = []
        _ = try await Phone.addEvents(a) { ids = $0 }
        guard let id = ids.first else { throw failed }
        return (a, EventBack(how: .added, id: id, title: s.title, begin: s.begin))
    }

    // MARK: How an event stands now

    /// How the event that `b` is about stands now.
    static func look(_ b: EventBack, _ reach: Reach) async -> EventLook {
        if !b.href.isEmpty { return await reach.desk?.look(b, off: reach.off) ?? .away }
        guard CalendarRead.allowed else { return .blind }
        let off = reach.off
        return (try? await CalendarRead.bounded(within: .seconds(10)) { () -> EventLook in
            store.reset()
            let begin = b.seen?.begin ?? b.begin
            // One day of a series, or all of them by the day that was named.
            if b.day || b.all {
                guard let e = find(b.id, b.title, begin) else { return store.event(withIdentifier: series(b.id)) == nil ? .gone : .away }
                return there(e, off)
            }
            // A calendar on the net can give an event another name when it has taken it.
            guard let e = store.event(withIdentifier: b.id) ?? store.events(matching: store.predicateForEvents(withStart: begin - 1, end: begin + 86_400, calendars: nil)).first(where: { !$0.hasRecurrenceRules && $0.title == b.title && abs($0.startDate.timeIntervalSince(begin)) < 60 }), e.status != .canceled else { return .gone }
            return there(e, off)
        }) ?? .away
    }
    nonisolated private static func there(_ e: EKEvent, _ off: Set<String>) -> EventLook {
        if let c = e.calendar, off.contains(c.calendarIdentifier) { return .away }
        let all = (e.alarms ?? []).filter { $0.structuredLocation == nil }.map { a in Int((a.absoluteDate.map { e.startDate.timeIntervalSince($0) } ?? -a.relativeOffset) / 60) }
        return .there(.init(event: CalendarRead().occurrence(e), remind: all.max() ?? EventPlan.none))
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
                    b.fields = change(e, s.was, now, all: s.all)
                    if let m = s.remind { e.alarms = m == EventPlan.none ? nil : [EKAlarm(relativeOffset: Double(-m) * 60)]; b.fields.append("alarms") }
                    b.title = now.title; b.begin = now.allDay ? now.begin : e.startDate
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
    /// Whether `e` matches an event removed in `was` so an Undo cut off before saving does not write it twice.
    nonisolated static func matches(_ was: EventCopy, _ e: EKEvent, whole: Bool) -> Bool {
        guard e.status != .canceled, was.same(EventCopy(e)), e.url == was.url else { return false }
        return whole ? (!e.isDetached && sameRules(was.rules, EventCopy(e).rules)) : (!e.hasRecurrenceRules && !e.isDetached)
    }
    nonisolated private static func sameRules(_ a: [EventCopy.Rule], _ b: [EventCopy.Rule]) -> Bool {
        guard a.count == b.count else { return false }
        for (x, y) in zip(a, b) {
            guard x.frequency == y.frequency, x.interval == y.interval, x.count == y.count,
                  x.days == y.days, x.monthDays == y.monthDays, x.months == y.months,
                  x.weeks == y.weeks, x.yearDays == y.yearDays, x.positions == y.positions else { return false }
            switch (x.until, y.until) {
            case (nil, nil): break
            case (let u?, let v?): guard abs(u.timeIntervalSince(v)) < 86_400 else { return false }
            default: return false
            }
        }
        return true
    }
    nonisolated private static func existing(_ was: EventCopy, in calendar: EKCalendar, whole: Bool) -> EKEvent? {
        store.events(matching: store.predicateForEvents(withStart: was.begin - 86_400, end: max(was.end, was.begin) + 86_400, calendars: [calendar]))
            .first { matches(was, $0, whole: whole) }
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
                if b.fields.contains("alarms") { e.alarms = was.alarms.map { EKAlarm(relativeOffset: $0) } + was.alarmsAt.map { EKAlarm(absoluteDate: $0) } }
                if b.fields.contains("time"), b.all { var old = was.rules.map(\.until)[...]; until(e) { old.popFirst() ?? $0 } }
                try store.save(e, span: b.all ? .futureEvents : .thisEvent, commit: true)
                return e.eventIdentifier ?? b.id
            } else {
                guard let calendar = store.calendar(withIdentifier: was.calendar) else { return nil }
                if let found = existing(was, in: calendar, whole: b.how == .out) { return found.eventIdentifier ?? b.id }
                let e = EKEvent(eventStore: store)
                e.calendar = calendar
                was.fill(e, whole: b.how == .out)
                try store.save(e, span: .futureEvents, commit: true)
                return e.eventIdentifier ?? b.id
            }
        } catch { store.reset(); return nil }
    }

    // MARK: The tool

    nonisolated static let description = "Change, move or remove events of the user's calendar by the id from calendar_read (pass words without from/to if no day is named). To move an event, set id and start without remove. When remove is true, omit title, start, end and location; use calendar_add for a different event. Never ask for an id or look up contacts for a name in an event title."
    nonisolated static let schema = schema(lean: false)
    /// For a small window.
    nonisolated static let lean = schema(lean: true)
    nonisolated private static func schema(lean: Bool) -> JSON {
        func p(_ type: String, _ words: String = "") -> JSON { lean || words.isEmpty ? .obj(("type", .string(type))) : .obj(("type", .string(type)), ("description", .string(words))) }
        var fields: [JSON.Field] = [.init("id", p("string", "As calendar_read shows it"))]
        if !lean { fields.append(.init("title", p("string", "New title to rename. Omit when remove is true"))) }
        fields += [.init("start", p("string", "New local start to move or edit, like 2026-12-19T21:40. Omit when remove is true")), .init("end", p("string", "New local end to move or edit. Omit when remove is true")), .init("location", p("string", "New place. Omit when remove is true"))]
        if !lean { fields.append(.init("notes", p("string", "Goes below the notes that are there"))) }
        fields.append(.init("remove", p("boolean", "True only to delete this event; omit title, start, end and location. To move it, omit remove and set start")))
        if !lean { fields.append(.init("series", p("string", "all: every day of an event that repeats, else only this one"))) }
        let item = JSON.obj(("type", .string("object")), ("properties", .object(fields)), ("required", .array([.string("id")])))
        return .obj(("type", .string("object")), ("properties", .obj(("changes", .obj(("type", .string("array")), ("items", item))))), ("required", .array([.string("changes")])))
    }
}
