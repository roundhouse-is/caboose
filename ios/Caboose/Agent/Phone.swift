import AlarmKit
import EventKit
import SwiftUI

/// What Caboose may do on the phone. iOS asks its own question the first time, after the user approved the call.
enum Phone {
    private static func refused(_ what: String) -> ToolFault {
        ToolFault("iOS does not let Caboose use \(what). Allow it in the Settings app under Caboose.")
    }

    static func addEvent(_ a: Arguments) async throws -> String {
        guard !a.text("title").isEmpty, let start = When.date(a.text("start")) else { throw ToolFault("I could not read the time \"\(a.text("start"))\". Use 2026-12-19T21:40.") }
        let store = EKEventStore()
        guard try await store.requestWriteOnlyAccessToEvents() else { throw refused("the calendar") }
        let e = EKEvent(eventStore: store)
        e.title = a.text("title")
        e.startDate = start
        e.isAllDay = a.text("start").count == 10
        // The last day of an all-day event is meant whole, and EventKit leaves out a day that the end only touches at midnight.
        e.endDate = max(When.date(a.text("end")) ?? start.addingTimeInterval(3600), start).addingTimeInterval(e.isAllDay ? 12 * 3600 : 0)
        e.location = a.text("location").isEmpty ? nil : a.text("location")
        e.notes = a.text("notes").isEmpty ? nil : a.text("notes")
        guard let calendar = store.defaultCalendarForNewEvents else { throw ToolFault("This iPhone has no calendar to add to.") }
        e.calendar = calendar
        try store.save(e, span: .thisEvent)
        return "Added \"\(a.text("title"))\" to the calendar for \(When.full(start))."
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

    /// A timer is an alarm at the moment it ends. A countdown on the Lock Screen needs a widget, which the app does not have yet.
    static func ring(at date: Date, title: String) async throws -> UUID {
        let manager = AlarmManager.shared
        if manager.authorizationState == .notDetermined { _ = try? await manager.requestAuthorization() }
        guard manager.authorizationState == .authorized else { throw refused("alarms") }
        let id = UUID()
        let look = AlarmAttributes<NoDetails>(presentation: AlarmPresentation(alert: .init(title: "\(title)")), tintColor: Color("Brand"))
        _ = try await manager.schedule(id: id, configuration: .alarm(schedule: .fixed(date), attributes: look))
        return id
    }
    static func stillSet(_ id: UUID) -> Bool { (try? AlarmManager.shared.alarms.contains { $0.id == id }) ?? false }
    static func cancel(_ id: UUID) { try? AlarmManager.shared.cancel(id: id) }
}
