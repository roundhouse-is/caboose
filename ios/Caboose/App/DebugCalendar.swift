#if DEBUG && targetEnvironment(simulator)
import EventKit

/// Empties one month of the simulator's calendar (`CABOOSE_EMPTY_CALENDAR=2027-03`), which outlives an app and its data, so a UI test does not
/// meet the events of an earlier run. iOS asks for full access first. The Darwin notice `is.roundhouse.caboose.debug.calendar.empty` says that
/// it is done. Not in a build for a real iPhone, whose calendar is a person's own.
enum DebugCalendar {
    static func empty() {
        guard let month = Debug.env["CABOOSE_EMPTY_CALENDAR"], let from = When.date("\(month)-01T00:00", zone: .current),
              let to = Calendar.current.date(byAdding: .month, value: 1, to: from) else { return }
        Task {
            let store = EKEventStore()
            guard (try? await store.requestFullAccessToEvents()) == true else { return }
            do {
                for e in store.events(matching: store.predicateForEvents(withStart: from, end: to, calendars: nil)) where e.calendar.allowsContentModifications {
                    try store.remove(e, span: .thisEvent, commit: false)
                }
                try store.commit()
            } catch { return }
            CFNotificationCenterPostNotification(CFNotificationCenterGetDarwinNotifyCenter(), CFNotificationName("is.roundhouse.caboose.debug.calendar.empty" as CFString), nil, nil, true)
        }
    }
}
#endif
