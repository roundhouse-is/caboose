import EventKit
import Foundation

extension CalendarRead {
    /// The calendars this iPhone shows, with those holding yearly all-day events and the Birthdays calendar ticked by default.
    @concurrent static func giftCalendars() async -> [GiftCalendarInfo] {
        guard allowed else { return [] }
        let store = EKEventStore()
        let cals = store.calendars(for: .event).sorted { ($0.source?.title ?? "", $0.title) < ($1.source?.title ?? "", $1.title) }
        guard !cals.isEmpty else { return [] }
        let now = Date.now
        let to = Calendar.current.date(byAdding: .day, value: 400, to: now) ?? now
        let all = store.events(matching: store.predicateForEvents(withStart: now, end: to, calendars: cals))
        let yearlyCals = Set(all.filter { $0.isAllDay && (isYearly($0) || $0.calendar.type == .birthday) }.map(\.calendar.calendarIdentifier))
        return cals.map { c in
            let defaultOn = c.type == .birthday || yearlyCals.contains(c.calendarIdentifier)
            return GiftCalendarInfo(id: c.calendarIdentifier, name: c.title, account: c.source?.title ?? "", ticked: defaultOn)
        }
    }

    /// The yearly all-day events of the picked calendars.
    @concurrent static func giftEvents(for calendars: Set<String>) async -> [GiftDays.Event] {
        guard allowed, !calendars.isEmpty else { return [] }
        let store = EKEventStore()
        let cals = store.calendars(for: .event).filter { calendars.contains($0.calendarIdentifier) }
        guard !cals.isEmpty else { return [] }
        let now = Date.now
        let to = Calendar.current.date(byAdding: .day, value: 400, to: now) ?? now
        let events = store.events(matching: store.predicateForEvents(withStart: now, end: to, calendars: cals))
        return events.filter { $0.isAllDay && (isYearly($0) || $0.calendar.type == .birthday) }.map { e in
            let start = e.startDate ?? now
            let day = Day(start, .current).iso
            let id = e.eventIdentifier ?? e.calendarItemExternalIdentifier ?? "\(day)-\(e.title ?? "")"
            return GiftDays.Event(calendar: e.calendar.calendarIdentifier, id: id, title: e.title ?? "", day: day, yearly: true, allDay: true)
        }
    }

    nonisolated private static func isYearly(_ e: EKEvent) -> Bool {
        (e.recurrenceRules ?? []).contains { $0.frequency == .yearly }
    }
}
