import AlarmKit
import EventKit
import SwiftUI

/// What Caboose may do on the phone. iOS asks its own question the first time, after the user approved the call.
enum Phone {
    private static func refused(_ what: String) -> ToolFault {
        ToolFault("iOS does not let Caboose use \(what). Allow it in the Settings app under Caboose.", settings: true)
    }

    // MARK: Events

    /// What was added since the app started. Access that can only add finds nothing again, so the events are held here for Undo.
    private static let events = EKEventStore()
    private static var added: [String: EKEvent] = [:]

    /// Writes all of them or none.
    static func addEvents(_ a: Arguments, _ done: ([String]) -> Void) async throws -> String {
        let plan = try EventPlan(a)
        guard plan.open == 0 else { throw ToolFault("The day of an event is not clear. Nothing was added. Ask the user.") }
        guard try await events.requestWriteOnlyAccessToEvents() else { throw refused("the calendar") }
        guard let calendar = events.defaultCalendarForNewEvents else { throw ToolFault("This iPhone has no calendar to add to.") }
        var new: [EKEvent] = []
        do {
            for p in plan.events {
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
                try events.save(e, span: .thisEvent, commit: false)
                new.append(e)
            }
            try events.commit()
        } catch {
            events.reset()
            throw ToolFault("iOS did not take the events. Nothing was added.")
        }
        let ids = new.map { $0.eventIdentifier ?? UUID().uuidString }
        for (id, e) in zip(ids, new) { added[id] = e }
        done(ids)
        let all = plan.events
        return all.count == 1 ? "Added \"\(all[0].title)\" to the calendar for \(plan.when(all[0]))." : "Added \(all.count) events to the calendar:\n" + all.map { "- \($0.title), \(plan.when($0))" }.joined(separator: "\n")
    }
    private static func find(_ id: String) -> EKEvent? { (CalendarRead.allowed ? events.event(withIdentifier: id) : nil) ?? added[id] }
    /// Whether any of them is known to be there.
    static func canTakeBack(_ ids: [String]) -> Bool { ids.contains { find($0) != nil } }
    /// Takes them out of the calendar again. iOS is asked for full access only when it does not let go of them without.
    static func takeBack(_ ids: [String]) async -> Bool {
        if remove(ids) { return true }
        guard !CalendarRead.allowed, await CalendarRead.ask() else { return false }
        events.reset()
        return remove(ids)
    }
    private static func remove(_ ids: [String]) -> Bool {
        let all = ids.compactMap(find)
        guard !all.isEmpty else { return false }
        do {
            for e in all { try events.remove(e, span: .thisEvent, commit: false) }
            try events.commit()
        } catch { events.reset(); return false }
        ids.forEach { added[$0] = nil }
        return true
    }

    static func addReminder(_ a: Arguments) async throws -> String {
        guard !a.text("title").isEmpty else { throw ToolFault("There was nothing to be reminded of.") }
        let due = When.date(a.text("due"))
        if !a.text("due").isEmpty, due == nil { throw ToolFault("I could not read the time \"\(a.text("due"))\". Use 2026-12-19T21:40.") }
        let store = EKEventStore()
        guard try await store.requestFullAccessToReminders() else { throw refused("Reminders") }
        guard let list = store.defaultCalendarForNewReminders() else { throw ToolFault("This iPhone has no reminder list to add to.") }
        let r = EKReminder(eventStore: store)
        r.title = a.text("title")
        r.calendar = list
        if let due {
            r.dueDateComponents = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: due)
            r.addAlarm(EKAlarm(absoluteDate: due))
        }
        try store.save(r, commit: true)
        return "Added the reminder \"\(a.text("title"))\"" + (due.map { " for \(When.full($0))" } ?? "") + "."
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
    /// A timer is an alarm at the moment it ends. A countdown on the Lock Screen needs a widget, which the app does not have yet.
    static func ring(at date: Date, title: String) async throws -> UUID {
        let manager = AlarmManager.shared
        let id = UUID()
        let look = AlarmAttributes<NoDetails>(presentation: AlarmPresentation(alert: .init(title: "\(title)")), tintColor: Color("Brand"))
        do { _ = try await manager.schedule(id: id, configuration: .alarm(schedule: .fixed(date), attributes: look)) } catch {
            throw manager.authorizationState == .denied ? refused("alarms") : ToolFault("iOS did not take it. Try again.")
        }
        return id
    }
    static func stillSet(_ id: UUID) -> Bool { (try? AlarmManager.shared.alarms.contains { $0.id == id }) ?? false }
    static func cancel(_ id: UUID) { try? AlarmManager.shared.cancel(id: id) }
}
