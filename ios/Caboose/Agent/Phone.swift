import AlarmKit
import EventKit
import SwiftUI
import Synchronization

/// What Caboose may do on the phone. iOS asks its own question the first time, after the user approved the call.
enum Phone {
    nonisolated private static func refused(_ what: String) -> ToolFault {
        ToolFault("iOS does not let Caboose use \(what). Allow it in the Settings app under Caboose.", settings: true)
    }

    // MARK: Events

    /// What was added since the app started. Access that can only add finds nothing again, so the events are held here for Undo.
    nonisolated(unsafe) private static let events = EKEventStore()
    private static var added: [String: EKEvent] = [:]
    static var mayWriteEvents: Bool {
        let s = EKEventStore.authorizationStatus(for: .event)
        return s == .fullAccess || s == .writeOnly
    }
    /// The short name of an event that was just added, for the model.
    static func short(_ id: String, _ p: PlannedEvent) -> String { EventId.of("phone:\(id)", p.title, p.span.range(.current).lowerBound) }
    /// An event as EventKit made it, which crosses from the calendar's queue.
    private nonisolated struct Made: @unchecked Sendable, Hashable {
        let event: EKEvent, id: String
        init(_ e: EKEvent) { event = e; id = e.eventIdentifier ?? UUID().uuidString }
        static func == (a: Made, b: Made) -> Bool { a.event === b.event }
        func hash(into h: inout Hasher) { h.combine(ObjectIdentifier(event)) }
    }
    nonisolated static let unsureEvents = ToolFault("I could not confirm it was saved. The calendar of this iPhone did not answer in time, so it may be there or not. Do not say that it was added or that it failed. A new try looks first and does not add it twice.")
    private static let eventSaves = Unsure<Made>(unsureEvents)
    /// The calendar that takes new events, or "" where iOS does not tell.
    static func calendarName() async -> String {
        guard CalendarRead.allowed else { return "" }
        return (try? await CalendarRead.bounded { CalendarRead.flat(events.defaultCalendarForNewEvents?.title ?? "", 60) }) ?? ""
    }
    nonisolated private static func key(_ p: PlannedEvent) -> String { "\(p.title)|\(p.span.start.timeIntervalSince1970)|\(p.span.end.timeIntervalSince1970)|\(p.span.allDay)" }

    /// Writes all of them or none. Those that an earlier try wrote late are not written again.
    static func addEvents(_ a: Arguments, within: Duration = .seconds(20), _ done: ([String]) -> Void) async throws -> String {
        let plan = try EventPlan(a)
        guard plan.open == 0 else { throw ToolFault("The day of an event is not clear. Nothing was added. Ask the user.") }
        guard try await events.requestWriteOnlyAccessToEvents() else { throw refused("the calendar") }
        let alarms = Dictionary(plan.events.compactMap { e in plan.alarm(e).map { (key(e), $0) } }, uniquingKeysWith: { a, _ in a })
        let all = plan.events, byKey = Dictionary(all.map { (key($0), $0) }, uniquingKeysWith: { a, _ in a })
        let got = try await eventSaves.save(all.map(key), within: within, there: { made in
            // Access that can only add cannot look, and what iOS took then is trusted.
            guard CalendarRead.allowed else { return Set(made) }
            return try? await CalendarRead.bounded { Set(made.filter { events.event(withIdentifier: $0.id) != nil }) }
        }) { keys in try await Patience.on(CalendarRead.queue) { try write(keys.compactMap { byKey[$0] }, alarms) } }
        let made = all.compactMap { got.new[key($0)] ?? got.before[key($0)] }
        for m in made { added[m.id] = m.event }
        done(made.map(\.id))
        let late = got.before.isEmpty ? "" : got.new.isEmpty ? " An earlier try had added it after all, so nothing was added twice." : " \(got.before.count) of them an earlier try had added after all, and they were not added twice."
        return (all.count == 1 ? "Added \"\(all[0].title)\" to the calendar for \(plan.when(all[0]))\(plan.more(all[0])) {id: \(short(made[0].id, all[0]))}." : "Added \(all.count) events to the calendar:\n" + zip(all, made).map { "- \($0.title), \(plan.when($0))\(plan.more($0)) {id: \(short($1.id, $0))}" }.joined(separator: "\n")) + late + plan.hides
    }
    /// On the calendar's queue.
    nonisolated private static func write(_ plan: [PlannedEvent], _ alarms: [String: Int]) throws -> [String: Made] {
        guard let calendar = events.defaultCalendarForNewEvents else { throw ToolFault("This iPhone has no calendar to add to.") }
        var new: [(String, EKEvent)] = []
        do {
            for p in plan {
                let e = EKEvent(eventStore: events)
                e.calendar = calendar
                e.title = p.title
                e.isAllDay = p.span.allDay
                // Without a zone the event would move along with the phone.
                e.timeZone = p.span.allDay ? nil : .current
                e.startDate = p.span.start
                e.endDate = p.span.end
                e.location = p.place.isEmpty ? nil : p.place
                e.notes = p.notes.isEmpty ? nil : p.notes
                // Only what the person chose. A reminder of the calendar itself is up to iOS.
                if let m = alarms[key(p)] { e.alarms = [EKAlarm(relativeOffset: Double(-m) * 60)] }
                try events.save(e, span: .thisEvent, commit: false)
                new.append((key(p), e))
            }
            try events.commit()
        } catch {
            events.reset()
            throw ToolFault("iOS did not take the events. Nothing was added.")
        }
        return Dictionary(new.map { ($0.0, Made($0.1)) }, uniquingKeysWith: { a, _ in a })
    }
    private static func find(_ id: String) -> EKEvent? { (CalendarRead.allowed ? events.event(withIdentifier: id) : nil) ?? added[id] }
    /// Whether any of them is known to be there. The look by identifier runs on the calendar's queue, without a bound: `TakeBacks` bounds it.
    static func canTakeBack(_ ids: [String]) async -> Bool {
        if ids.contains(where: { added[$0] != nil }) { return true }
        guard CalendarRead.allowed else { return false }
        return (try? await Patience.on(CalendarRead.queue) { ids.contains { events.event(withIdentifier: $0) != nil } }) ?? false
    }
    /// Whether none of them is in the calendar any more. False when nobody can say.
    static func deleted(_ ids: [String]) async -> Bool {
        guard CalendarRead.allowed else { return false }
        return (try? await CalendarRead.bounded { ids.allSatisfy { events.event(withIdentifier: $0)?.refresh() != true } }) ?? false
    }
    /// Takes them out of the calendar again and gives those that are out. Nil when none is, also when the calendar did not answer in time: then
    /// the person looks in Calendar. iOS is asked for full access only when it does not let go of them without. One that the person moved,
    /// renamed or made more of since the `call` that added them stays, and the others go.
    static func takeBack(_ ids: [String], call: Arguments? = nil) async -> Set<String>? {
        if let out = await remove(ids, call) { return out }
        guard !CalendarRead.allowed, await CalendarRead.ask() else { return nil }
        events.reset()
        return await remove(ids, call)
    }
    /// Whether an event with this `title` and `start` is none that `call` added. The times of the call are those of the `zone` that the event got.
    static func moved(_ title: String, _ start: Date, _ zone: TimeZone?, _ call: Arguments) -> Bool {
        var c = Calendar.current
        if let zone { c.timeZone = zone }
        // A call that was shortened to be kept says nothing about it.
        guard let plan = try? EventPlan(call, calendar: c) else { return false }
        return !plan.events.contains { $0.title == title && abs($0.span.start.timeIntervalSince(start)) < 60 }
    }
    /// Whether `e` is no longer what `call` added: moved, renamed, or with another place, note or end.
    static func changed(_ e: EventCopy, _ call: Arguments) -> Bool {
        let zone = e.allDay ? nil : e.zone.flatMap(TimeZone.init(identifier:))
        if moved(e.title, e.begin, zone, call) { return true }
        var c = Calendar.current
        if let zone { c.timeZone = zone }
        guard let plan = try? EventPlan(call, calendar: c) else { return false }
        func plain(_ s: String) -> String { s.split(whereSeparator: \.isWhitespace).joined(separator: " ") }
        return !plan.events.contains { $0.title == e.title && abs($0.span.start.timeIntervalSince(e.begin)) < 60 && plain($0.place) == plain(e.place) && plain($0.notes) == plain(e.notes) && (e.allDay || abs($0.span.end.timeIntervalSince(e.end)) < 60) }
    }
    /// The names in `call` of those of `ids` that are not `out`. Empty when the call does not tell them apart.
    static func stays(_ ids: [String], _ out: Set<String>, _ call: Arguments) -> [String] {
        guard let all = try? EventPlan(call).events, all.count == ids.count else { return [] }
        return zip(ids, all).filter { !out.contains($0.0) }.map(\.1.title)
    }
    private static func remove(_ ids: [String], _ call: Arguments?) async -> Set<String>? {
        let all = ids.compactMap { id in find(id).map { (id: id, made: Made($0)) } }
        guard !all.isEmpty else { return nil }
        let looks = CalendarRead.allowed
        let now = try? await CalendarRead.bounded { all.map { _, m in
            // What was held may be older than what stands there. Other people and repeats are never from Caboose, so such an event is the person's own by now.
            let there = m.event.refresh() || !looks
            let own = !there || m.event.hasRecurrenceRules || m.event.isDetached || m.event.attendees?.contains { !$0.isCurrentUser } == true
            return (event: m.event.startDate == nil ? nil : EventCopy(m.event), own: own)
        } }
        guard let now else { return nil }
        let go = zip(all, now).filter { _, n in !n.own && !(call.map { c in n.event.map { changed($0, c) } ?? false } ?? false) }.map(\.0)
        guard !go.isEmpty else { return nil }
        let gone = (try? await CalendarRead.bounded {
            do {
                for m in go { try events.remove(m.made.event, span: .thisEvent, commit: false) }
                try events.commit()
                return true
            } catch { events.reset(); return false }
        }) ?? false
        guard gone else { return nil }
        for m in go { added[m.id] = nil }
        return Set(go.map(\.id))
    }

    nonisolated static let unsureReminder = ToolFault("I could not confirm it was saved. Reminders of this iPhone did not answer in time, so the reminder may be there or not. Do not say that it was added or that it failed. A new try looks first and does not add it twice.")
    private static let reminderSaves = Unsure<String>(unsureReminder)
    nonisolated(unsafe) private static let reminders = EKEventStore()

    /// A new reminder: its id, and whether an earlier try had added it after all.
    static func saveReminder(_ title: String, _ due: Date?, within: Duration = .seconds(20)) async throws -> (id: String, late: Bool) {
        guard try await openReminders() else { throw refused("Reminders") }
        let key = "\(title)|\(due?.timeIntervalSince1970 ?? 0)"
        let got = try await reminderSaves.save([key], within: within, there: { ids in
            try? await CalendarRead.bounded { Set(ids.filter { reminders.calendarItem(withIdentifier: $0) != nil }) }
        }) { keys in
            try await Patience.on(CalendarRead.queue) {
                guard let list = reminders.defaultCalendarForNewReminders() else { throw ToolFault("This iPhone has no reminder list to add to.") }
                let r = EKReminder(eventStore: reminders)
                r.calendar = list
                put(title, due, on: r)
                do { try reminders.save(r, commit: true) } catch { reminders.reset(); throw ToolFault("iOS did not take the reminder. Nothing was added.") }
                return [keys[0]: r.calendarItemIdentifier]
            }
        }
        guard let id = got.new[key] ?? got.before[key] else { throw unsureReminder }
        return (id, !got.before.isEmpty)
    }
    nonisolated private static func put(_ title: String, _ due: Date?, on r: EKReminder) {
        r.title = title
        r.alarms?.forEach(r.removeAlarm)
        r.dueDateComponents = due.map { Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: $0) }
        if let due { r.addAlarm(EKAlarm(absoluteDate: due)) }
    }
    /// After a yes iOS says for some seconds that nobody was asked, see `PhoneYes`.
    nonisolated static func mayReadReminders(_ s: EKAuthorizationStatus, _ yes: PhoneYes = .reminders) -> Bool { s == .fullAccess || s == .notDetermined && yes.said }
    /// Brings up the question of iOS and remembers a yes.
    static func openReminders() async throws -> Bool {
        guard try await reminders.requestFullAccessToReminders() else { return false }
        PhoneYes.reminders.keep()
        return true
    }
    /// The card of a reminder looks here and never brings up the question of iOS: only a call or a tap does.
    private static func mayRead(ask: Bool) async throws {
        if mayReadReminders(EKEventStore.authorizationStatus(for: .reminder)) { return }
        guard ask, try await openReminders() else { throw refused("Reminders") }
    }
    static func reminder(_ id: String) async throws -> PlainReminder? {
        try await mayRead(ask: false)
        return try await CalendarRead.bounded {
            // What the Reminders app changed meanwhile is not in the copy that this store holds.
            guard let r = reminders.calendarItem(withIdentifier: id) as? EKReminder, r.refresh() else { return nil }
            return PlainReminder(id: id, title: r.title ?? "", due: r.dueDateComponents.flatMap { Calendar.current.date(from: $0) }, done: r.isCompleted)
        }
    }
    /// The id of an open reminder with these words at this minute.
    static func sameReminder(_ title: String, _ due: Date?) async throws -> String? {
        try await mayRead(ask: false)
        return try await CalendarRead.bounded {
            let near = reminders.predicateForIncompleteReminders(withDueDateStarting: due.map { $0 - 60 }, ending: due.map { $0 + 60 }, calendars: nil)
            let came = DispatchSemaphore(value: 0), found = Mutex<String?>(nil)
            reminders.fetchReminders(matching: near) { all in
                let one = all?.first { r in
                    let at = r.dueDateComponents.flatMap { Calendar.current.date(from: $0) }
                    return r.title?.caseInsensitiveCompare(title) == .orderedSame && (due == nil) == (at == nil) && abs((at ?? .distantPast).timeIntervalSince(due ?? .distantPast)) < 60
                }
                found.withLock { $0 = one?.calendarItemIdentifier }
                came.signal()
            }
            _ = came.wait(timeout: .now() + 10)
            return found.withLock { $0 }
        }
    }
    static func changeReminder(_ id: String, title: String, due: Date?) async throws -> Bool {
        try await mayRead(ask: true)
        return try await CalendarRead.bounded {
            guard let r = reminders.calendarItem(withIdentifier: id) as? EKReminder, r.refresh() else { return false }
            put(title, due, on: r)
            do { try reminders.save(r, commit: true) } catch { reminders.reset(); throw ToolFault("iOS did not take the change. The reminder is as it was.") }
            return true
        }
    }
    static func removeReminder(_ id: String) async throws -> Bool {
        try await mayRead(ask: true)
        return try await CalendarRead.bounded {
            guard let r = reminders.calendarItem(withIdentifier: id) as? EKReminder, r.refresh() else { return false }
            do { try reminders.remove(r, commit: true) } catch { reminders.reset(); throw ToolFault("iOS did not take the reminder out. It is still set.") }
            return true
        }
    }

    // MARK: Alarms

    private nonisolated struct NoDetails: AlarmMetadata {}

    /// Lets iOS put its question the first time. Only a no is a refusal: a question that could not be put says nothing about the person, and
    /// iOS puts it again by itself when the alarm is set.
    static func mayRing() async throws {
        let manager = AlarmManager.shared
        var state = manager.authorizationState
        if state == .notDetermined, let said = try? await manager.requestAuthorization() { state = said }
        if state == .denied { throw refused("alarms") }
    }
    /// An alarm as it was set.
    nonisolated struct Rung: Hashable, Sendable { let id: UUID, at: Date }
    nonisolated static let unsureAlarm = ToolFault("I could not confirm it was saved. iOS did not answer in time, so the alarm may be set or not. Do not say that it was set or that it failed. A new try looks first and does not set it twice.")
    private static let alarmSaves = Unsure<Rung>(unsureAlarm)
    nonisolated static let setLate = " An earlier try had set it after all, so it was not set twice."

    /// A timer is an alarm at the moment it ends. A countdown on the Lock Screen needs a widget, which the app does not have yet. `key` names
    /// the alarm, for a new try after one that iOS did not confirm: `late` when that one was set after all, and it is not set twice.
    static func ring(at date: Date, title: String, key: String) async throws -> (Rung, late: Bool) {
        let look = AlarmAttributes<NoDetails>(presentation: AlarmPresentation(alert: .init(title: "\(title)")), tintColor: Color("Brand"))
        let got = try await alarmSaves.save([key], there: { all in Set(all.filter { stillSet($0.id) }) }) { keys in
            let manager = AlarmManager.shared, id = UUID()
            do { _ = try await manager.schedule(id: id, configuration: .alarm(schedule: .fixed(date), attributes: look)) } catch {
                throw manager.authorizationState == .denied ? refused("alarms") : ToolFault("iOS did not take it. Try again.")
            }
            return [keys[0]: Rung(id: id, at: date)]
        }
        if let r = got.before[key] { return (r, true) }
        guard let r = got.new[key] else { throw unsureAlarm }
        return (r, false)
    }
    nonisolated static func stillSet(_ id: UUID) -> Bool { (try? AlarmManager.shared.alarms.contains { $0.id == id }) ?? false }
    static func cancel(_ id: UUID) { try? AlarmManager.shared.cancel(id: id) }
}

/// Whether a receipt offers **Undo**, asked of the calendar once for each receipt and never while it is drawn. The calendar of iOS can stall,
/// and a receipt drawn on the main thread would hold the chat with it. Until it answers there is no **Undo**, which could only fail.
@Observable final class TakeBacks {
    enum Answer { case there, gone, stalled }
    static let shared = TakeBacks()
    /// By the events of a receipt. None while the calendar is asked.
    private(set) var answers: [[String]: Answer] = [:]
    @ObservationIgnored private var asked: Set<[String]> = []
    @ObservationIgnored private let within: Duration
    @ObservationIgnored private let look: @Sendable ([String]) async -> Bool
    init(within: Duration = .seconds(10), look: @escaping @Sendable ([String]) async -> Bool = { await Phone.canTakeBack($0) }) {
        self.within = within; self.look = look
    }
    /// Asks once. A look that stalls is left behind.
    func ask(_ ids: [String]) {
        guard asked.insert(ids).inserted else { return }
        let look = look, within = within
        Task {
            let there = await first(within: within) { await look(ids) }
            answers[ids] = there.map { $0 ? .there : .gone } ?? .stalled
        }
    }
    func taken(_ ids: [String]) { answers[ids] = .gone }
}
