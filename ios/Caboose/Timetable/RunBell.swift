import BackgroundTasks
import UserNotifications

/// What the timetable needs of iOS. A test puts its own here.
struct RunPhone {
    /// A notice that comes at its time, whether Caboose runs or not.
    struct Timed: Equatable { let id: String, thread: String, title: String, at: Date }
    var now: () -> Date = { .now }
    /// Puts these notices in the place of those that are still to come, and takes away what is shown and not in `keep`.
    var plan: @MainActor ([Timed], _ keep: Set<String>) async -> Void = RunBell.plan
    /// Shows how a run ended, in the place of the notice with the same name.
    var post: @MainActor (_ id: String, _ thread: String, _ title: String, _ text: String) async -> Void = RunBell.post
    /// Takes a notice back that is still to come, and one that is `shown` too.
    var drop: @MainActor (_ id: String, _ shown: Bool) -> Void = RunBell.drop
    /// Asks iOS to start Caboose at this time or later. Nil takes the wish back.
    var wake: @MainActor (Date?) -> Void = RunWake.ask
}

/// The notices of scheduled runs, as iOS keeps them.
enum RunBell {
    nonisolated static let front = "run:", due = "It is time. Tap to run it now."
    private static var center: UNUserNotificationCenter { .current() }

    static func plan(_ all: [RunPhone.Timed], keep: Set<String>) async {
        let ids = Set(all.map(\.id)), shown = await center.deliveredNotifications().map(\.request.identifier), coming = await center.pendingNotificationRequests().map(\.identifier)
        center.removeDeliveredNotifications(withIdentifiers: shown.filter { $0.hasPrefix(front) && !keep.contains($0) })
        center.removePendingNotificationRequests(withIdentifiers: coming.filter { $0.hasPrefix(front) && !ids.contains($0) })
        for t in all {
            let c = UNMutableNotificationContent()
            c.title = t.title; c.body = due; c.sound = .default; c.threadIdentifier = t.thread
            // The parts of a date and not a moment, so that 07:00 stays 07:00 in another time zone.
            let at = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute, .second], from: t.at)
            try? await center.add(UNNotificationRequest(identifier: t.id, content: c, trigger: UNCalendarNotificationTrigger(dateMatching: at, repeats: false)))
        }
    }
    /// iOS lights the screen and plays a sound again for a notice that takes the place of another. One that is still unread has done both, so
    /// the result then only stands in its place.
    static func post(_ id: String, _ thread: String, _ title: String, _ text: String) async {
        let c = UNMutableNotificationContent(), unread = await center.deliveredNotifications().contains { $0.request.identifier == id }
        c.title = title; c.body = text; c.threadIdentifier = thread
        if unread { c.interruptionLevel = .passive } else { c.sound = .default }
        try? await center.add(UNNotificationRequest(identifier: id, content: c, trigger: nil))
    }
    static func drop(_ id: String, shown: Bool) {
        center.removePendingNotificationRequests(withIdentifiers: [id])
        if shown { center.removeDeliveredNotifications(withIdentifiers: [id]) }
    }
}

/// What iOS starts in the background.
protocol Woken: AnyObject, Sendable {
    /// Returns when all of it has ended.
    func serve() async
    func timeUp()
}

/// The two ways in which iOS starts Caboose for a run: soon after the time for half a minute, and for longer while nobody uses the phone. iOS
/// chooses the moment and may leave it out.
enum RunWake {
    private static let short = "\(Bundle.main.bundleIdentifier ?? "").timetable", long = short + ".long"

    static func ask(_ at: Date?) {
        guard let at else { return [short, long].forEach(BGTaskScheduler.shared.cancel(taskRequestWithIdentifier:)) }
        let quick = BGAppRefreshTaskRequest(identifier: short), slow = BGProcessingTaskRequest(identifier: long)
        slow.requiresNetworkConnectivity = true
        for r in [quick, slow] { r.earliestBeginDate = at; try? BGTaskScheduler.shared.submit(r) }
    }
    /// Has to be called before the app has started.
    static func register(_ find: @escaping @MainActor @Sendable () -> Timetable?) { take([short, long], find) }
    /// Each name can be taken only once.
    static func take<W: Woken>(_ names: [String], _ find: @escaping @MainActor @Sendable () -> W?) {
        for name in names {
            BGTaskScheduler.shared.register(forTaskWithIdentifier: name, using: .main) { @Sendable t in
                nonisolated(unsafe) let given = t
                MainActor.assumeIsolated {
                    guard let it = find() else { return given.setTaskCompleted(success: false) }
                    given.expirationHandler = { @Sendable in Task { @MainActor in it.timeUp() } }
                    Task { await it.serve(); given.setTaskCompleted(success: true) }
                }
            }
        }
    }
}
